package com.clgmate.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Small Drive API v3 client. It stores versioned encrypted backups in appDataFolder. */
public final class DriveCloudClient {
    private static final String API = "https://www.googleapis.com/drive/v3/files";
    private static final String UPLOAD = "https://www.googleapis.com/upload/drive/v3/files";
    private static final String PREFIX = "CLG-MATE-Backup-";
    private static final int MAX_FILE_BYTES = 4 * 1024 * 1024 + 128;

    private DriveCloudClient() { }

    public static String uploadLatest(String accessToken, File backupFile) throws Exception {
        if (!backupFile.isFile() || backupFile.length() <= 0 || backupFile.length() > MAX_FILE_BYTES) throw new IllegalArgumentException("Encrypted backup file has an invalid size.");
        String boundary = "clgm" + Long.toHexString(System.nanoTime());
        String filename = PREFIX + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss-SSS", java.util.Locale.US).format(new java.util.Date()) + ".clgm";
        JSONObject metadata = new JSONObject();
        metadata.put("name", filename);
        JSONArray parents = new JSONArray(); parents.put("appDataFolder"); metadata.put("parents", parents);
        byte[] metadataBytes = metadata.toString().getBytes(StandardCharsets.UTF_8);
        byte[] fileBytes = readFile(backupFile, MAX_FILE_BYTES);
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(("--" + boundary + "\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(metadataBytes);
        body.write(("\r\n--" + boundary + "\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(fileBytes);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        byte[] requestBody = body.toByteArray();
        try {
            String url = UPLOAD + "?uploadType=multipart&fields=id,name,modifiedTime";
            JSONObject created = requestJson("POST", url, accessToken, "multipart/related; boundary=" + boundary, requestBody);
            String id = created.optString("id", "");
            if (id.isEmpty()) throw new IllegalStateException("Google Drive did not confirm the uploaded file.");
            pruneOldBackups(accessToken, id);
            return filename;
        } finally {
            java.util.Arrays.fill(fileBytes, (byte) 0);
            java.util.Arrays.fill(requestBody, (byte) 0);
        }
    }

    public static List<BackupInfo> getBackupHistory(String accessToken) throws Exception {
        List<DriveFile> files = listBackups(accessToken);
        List<BackupInfo> result = new ArrayList<>();
        for (DriveFile file : files) result.add(new BackupInfo(file.id, file.name, file.modifiedTime, file.size));
        return result;
    }

    public static File downloadLatest(String accessToken, File destination) throws Exception {
        List<DriveFile> files = listBackups(accessToken);
        if (files.isEmpty()) throw new IllegalStateException("No CLG MATE backup was found in this Google account.");
        return downloadBackup(accessToken, files.get(0).id, destination);
    }

    public static File downloadBackup(String accessToken, String fileId, File destination) throws Exception {
        if (fileId == null || !fileId.matches("[A-Za-z0-9_-]{5,256}")) throw new IllegalArgumentException("The selected Drive backup ID is invalid.");
        URL url = new URL(API + "/" + URLEncoder.encode(fileId, "UTF-8") + "?alt=media");
        HttpURLConnection connection = open(url, "GET", accessToken);
        int code = connection.getResponseCode();
        if (code < 200 || code >= 300) throw httpError(connection, code);
        try (InputStream input = connection.getInputStream(); FileOutputStream output = new FileOutputStream(destination)) {
            byte[] buffer = new byte[8192]; int n; long total = 0;
            while ((n = input.read(buffer)) != -1) { total += n; if (total > MAX_FILE_BYTES) throw new IllegalArgumentException("Cloud backup exceeds the supported size."); output.write(buffer, 0, n); }
        } finally { connection.disconnect(); }
        return destination;
    }

    public static String getLatestName(String accessToken) throws Exception {
        List<DriveFile> files = listBackups(accessToken);
        return files.isEmpty() ? "No cloud backup found" : files.get(0).name;
    }

    private static List<DriveFile> listBackups(String token) throws Exception {
        String query = "name contains '" + PREFIX + "' and trashed=false";
        String url = API + "?spaces=appDataFolder&q=" + enc(query) + "&orderBy=modifiedTime%20desc&pageSize=100&fields=files(id,name,modifiedTime,size)";
        JSONObject response = requestJson("GET", url, token, null, null);
        JSONArray rows = response.optJSONArray("files");
        List<DriveFile> files = new ArrayList<>();
        if (rows != null) for (int i=0;i<rows.length();i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row != null && row.optString("name", "").startsWith(PREFIX)) files.add(new DriveFile(row.optString("id"), row.optString("name"), row.optString("modifiedTime", ""), row.optLong("size", 0L)));
        }
        return files;
    }

    private static void pruneOldBackups(String token, String newestId) {
        try {
            List<DriveFile> files = listBackups(token);
            int kept = 0;
            for (DriveFile file : files) {
                if (file.id.equals(newestId)) { kept++; continue; }
                if (kept < 5) { kept++; continue; }
                HttpURLConnection connection = open(new URL(API + "/" + file.id), "DELETE", token);
                int code = connection.getResponseCode(); connection.disconnect();
                if (code >= 200 && code < 300) { /* old snapshot pruned only after confirmed new upload */ }
            }
        } catch (Exception ignored) { }
    }

    private static JSONObject requestJson(String method, String address, String token, String contentType, byte[] body) throws Exception {
        HttpURLConnection connection = open(new URL(address), method, token);
        if (contentType != null) connection.setRequestProperty("Content-Type", contentType);
        if (body != null) {
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(body.length);
            try (OutputStream out = connection.getOutputStream()) { out.write(body); out.flush(); }
        }
        int code = connection.getResponseCode();
        byte[] response;
        try (InputStream in = code >= 400 ? connection.getErrorStream() : connection.getInputStream()) {
            response = in == null ? new byte[0] : readLimited(in, 64 * 1024);
        } finally { connection.disconnect(); }
        if (code < 200 || code >= 300) throw new DriveApiException(code, new String(response, StandardCharsets.UTF_8));
        return response.length == 0 ? new JSONObject() : new JSONObject(new String(response, StandardCharsets.UTF_8));
    }

    private static HttpURLConnection open(URL url, String method, String token) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setRequestMethod(method);
        connection.setConnectTimeout(20000);
        connection.setReadTimeout(30000);
        connection.setUseCaches(false);
        connection.setRequestProperty("Authorization", "Bearer " + token);
        connection.setRequestProperty("Accept", "application/json");
        return connection;
    }

    private static DriveApiException httpError(HttpURLConnection connection, int code) throws Exception {
        InputStream input = connection.getErrorStream();
        String message = "";
        if (input != null) try { message = new String(readLimited(input, 16 * 1024), StandardCharsets.UTF_8); } finally { input.close(); }
        connection.disconnect();
        return new DriveApiException(code, message);
    }

    private static byte[] readFile(File file, int max) throws Exception {
        if (file.length() < 1 || file.length() > max) throw new IllegalArgumentException("Backup file is too large.");
        try (InputStream in = new FileInputStream(file)) { return readLimited(in, max); }
    }
    private static byte[] readLimited(InputStream input, int max) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] buffer = new byte[8192]; int n;
        while ((n=input.read(buffer))!=-1) { if (out.size()+n>max) throw new IllegalArgumentException("Drive response exceeds the supported size."); out.write(buffer,0,n); }
        return out.toByteArray();
    }
    private static String enc(String value) throws Exception { return URLEncoder.encode(value, "UTF-8"); }

    public static final class BackupInfo {
        public final String id;
        public final String name;
        public final String modifiedTime;
        public final long sizeBytes;
        BackupInfo(String id, String name, String modifiedTime, long sizeBytes) {
            this.id = id; this.name = name; this.modifiedTime = modifiedTime; this.sizeBytes = sizeBytes;
        }
    }

    private static final class DriveFile {
        final String id, name, modifiedTime;
        final long size;
        DriveFile(String id, String name, String modifiedTime, long size) {
            this.id=id; this.name=name; this.modifiedTime=modifiedTime; this.size=size;
        }
    }

    public static final class DriveApiException extends Exception {
        public final int statusCode;
        DriveApiException(int statusCode, String message) {
            super("Google Drive returned HTTP " + statusCode + (message == null || message.isEmpty() ? "." : ". " + safeMessage(message)));
            this.statusCode = statusCode;
        }
        private static String safeMessage(String message) { return message.length() > 500 ? message.substring(0, 500) : message; }
    }
}
