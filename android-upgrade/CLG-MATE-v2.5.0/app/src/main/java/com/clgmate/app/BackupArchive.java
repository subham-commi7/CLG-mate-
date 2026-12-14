package com.clgmate.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.BitmapFactory;
import android.net.Uri;

import androidx.core.content.FileProvider;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** Creates and restores encrypted, versioned backups for the selected CLG MATE data. */
public final class BackupArchive {
    private static final String FORMAT = "CLG_MATE_BACKUP";
    /** Serializes backup uploads and restore commits so a worker cannot upload half-restored state. */
    public static final Object CLOUD_DATA_LOCK = new Object();
    private static final int FORMAT_VERSION = 1;
    private static final int MAX_ZIP_BYTES = 4 * 1024 * 1024;
    private static final int MAX_PROFILE_BYTES = 2 * 1024 * 1024;
    private static final String RESTORE_SAFETY_FILE = "before-last-restore.clgm";
    private static final String PREFS = "clg_mate_preferences";
    private static final String[] BACKED_UP_PREFS = {
            "student_name", "student_group", "attendance_goal", "appearance_theme",
            "default_reminder_minutes", "time_format_24", "attendance_prompt_enabled",
            "reminders_enabled", "reminder_vibration"
    };

    private BackupArchive() { }

    /** The Android Auto Backup snapshot is deliberately separate from SQLite so Notes and secrets are excluded. */
    public static void refreshAutoBackupSnapshot(Context context, AppDb db) throws Exception {
        File folder = new File(context.getFilesDir(), "backup");
        if (!folder.exists() && !folder.mkdirs()) throw new IllegalStateException("Cannot create Android backup snapshot folder.");
        JSONObject root = new JSONObject();
        JSONObject metadata = new JSONObject();
        metadata.put("format", FORMAT);
        metadata.put("formatVersion", FORMAT_VERSION);
        metadata.put("createdAt", System.currentTimeMillis());
        metadata.put("appVersion", "2.4.0");
        root.put("metadata", metadata);
        root.put("database", db.exportBackupSnapshot());
        root.put("settings", exportAllowedSettings(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)));
        File profile = ProfilePhotoStore.ensurePrivateCopy(context, context.getSharedPreferences(PREFS, Context.MODE_PRIVATE));
        root.put("includesProfilePhoto", profile != null && profile.isFile() && profile.length() > 0);
        byte[] bytes = root.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (bytes.length > MAX_ZIP_BYTES) throw new IllegalArgumentException("Android backup snapshot exceeds the safe size limit.");
        File target = new File(folder, "system-auto-backup.json");
        File temporary = new File(folder, "system-auto-backup.tmp");
        try (FileOutputStream output = new FileOutputStream(temporary)) {
            output.write(bytes); output.flush(); output.getFD().sync();
        }
        replaceSnapshotFile(temporary, target);
        Arrays.fill(bytes, (byte) 0);
    }

    public static boolean hasSystemBackupSnapshot(Context context) {
        return new File(new File(context.getFilesDir(), "backup"), "system-auto-backup.json").isFile();
    }

    public static boolean wasSystemSnapshotApplied(Context context) {
        return new File(context.getNoBackupFilesDir(), "clgmate-auto-snapshot-applied").isFile();
    }

    /** Apply a system-restored snapshot only to a fresh/empty local database, never over live user data. */
    public static boolean restoreSystemSnapshotIfPresent(Context context, AppDb db) {
        File marker = new File(context.getNoBackupFilesDir(), "clgmate-auto-snapshot-applied");
        File snapshotFile = new File(new File(context.getFilesDir(), "backup"), "system-auto-backup.json");
        if (marker.exists() || !snapshotFile.isFile() || db.hasAnyBackupData()) return false;
        JSONObject previousDb = null;
        JSONObject previousSettings = null;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        boolean dbChanged = false;
        String previousPhotoUri = prefs.getString("profile_photo_uri", "");
        File profile = ProfilePhotoStore.profileFile(context);
        byte[] previousPhoto = null;
        byte[] snapshotBytes = null;
        try { if (profile.isFile()) previousPhoto = readFile(profile, MAX_PROFILE_BYTES); } catch (Exception ignored) { }
        try {
            snapshotBytes = readFile(snapshotFile, MAX_ZIP_BYTES);
            JSONObject root = new JSONObject(new String(snapshotBytes, java.nio.charset.StandardCharsets.UTF_8));
            JSONObject metadata = root.optJSONObject("metadata");
            JSONObject database = root.optJSONObject("database");
            JSONObject settings = root.optJSONObject("settings");
            if (metadata == null || database == null || settings == null || !FORMAT.equals(metadata.optString("format")) || metadata.optInt("formatVersion", -1) != FORMAT_VERSION) throw new IllegalArgumentException("Auto Backup snapshot format is invalid.");
            validateSettings(settings);
            db.validateBackupSnapshot(database);
            boolean expectedPhoto = root.optBoolean("includesProfilePhoto", false);
            if (expectedPhoto) {
                if (!profile.isFile() || profile.length() <= 0) throw new IllegalArgumentException("Auto Backup profile photo is missing or incomplete.");
                validateJpeg(readFile(profile, MAX_PROFILE_BYTES));
            }

            previousDb = db.exportBackupSnapshot();
            previousSettings = exportAllowedSettings(prefs);
            db.restoreBackupSnapshotSilently(database);
            dbChanged = true;
            SharedPreferences.Editor editor = prefs.edit();
            for (String key : BACKED_UP_PREFS) editor.remove(key);
            copySettingsToEditor(settings, editor);
            if (expectedPhoto && profile.isFile() && profile.length() > 0) {
                Uri uri = FileProvider.getUriForFile(context, context.getPackageName() + ".fileprovider", profile);
                editor.putString("profile_photo_uri", uri.toString());
            } else {
                if (profile.exists()) profile.delete();
                editor.remove("profile_photo_uri");
            }
            if (!editor.commit()) throw new IllegalStateException("Could not restore backed-up settings.");
            refreshAutoBackupSnapshot(context, db);
            BackupWorkScheduler.enqueueAfterChange(context);
            try { marker.createNewFile(); } catch (Exception ignored) { }
            return true;
        } catch (Exception e) {
            if (dbChanged && previousDb != null) {
                try { db.restoreBackupSnapshotSilently(previousDb); } catch (Exception ignored) { }
            }
            if (previousSettings != null) {
                try {
                    SharedPreferences.Editor rollback = prefs.edit();
                    for (String key : BACKED_UP_PREFS) rollback.remove(key);
                    copySettingsToEditor(previousSettings, rollback);
                    if (previousPhotoUri != null && !previousPhotoUri.isEmpty()) rollback.putString("profile_photo_uri", previousPhotoUri); else rollback.remove("profile_photo_uri");
                    rollback.commit();
                    if (previousPhoto != null) {
                        File restorePhoto = new File(profile.getParentFile(), "system-restore-profile.tmp");
                        try (FileOutputStream output = new FileOutputStream(restorePhoto)) { output.write(previousPhoto); output.flush(); output.getFD().sync(); }
                        replaceSnapshotFile(restorePhoto, profile);
                    } else if (!previousPhotoUri.isEmpty() && !profile.exists()) {
                        // The URI is restored only when the corresponding previous file is still available.
                        rollback.remove("profile_photo_uri").commit();
                    }
                    refreshAutoBackupSnapshot(context, db);
                } catch (Exception ignored) { }
            }
            // Keep the snapshot eligible for another launch after a transient restore failure.
            marker.delete();
            if (previousPhoto != null) Arrays.fill(previousPhoto, (byte) 0);
            return false;
        } finally {
            if (previousPhoto != null) Arrays.fill(previousPhoto, (byte) 0);
            if (snapshotBytes != null) Arrays.fill(snapshotBytes, (byte) 0);
        }
    }

    public static File createEncryptedArchive(Context context, AppDb db) throws Exception {
        return createEncryptedArchiveInternal(context, db, null);
    }

    /** Creates an archive using a caller-supplied password, used for a pre-restore safety copy. */
    public static File createEncryptedArchive(Context context, AppDb db, char[] password) throws Exception {
        if (password == null || password.length < 10 || password.length > 128) throw new IllegalArgumentException("Backup Password must contain 10 to 128 characters.");
        return createEncryptedArchiveInternal(context, db, password);
    }

    private static synchronized File createEncryptedArchiveInternal(Context context, AppDb db, char[] password) throws Exception {
        String unique = java.util.UUID.randomUUID().toString();
        File zip = new File(context.getCacheDir(), "clgmate-backup-" + unique + ".zip");
        File encrypted = new File(context.getCacheDir(), "clgmate-backup-" + unique + ".clgm");
        File profile = ProfilePhotoStore.ensurePrivateCopy(context, context.getSharedPreferences(PREFS, Context.MODE_PRIVATE));
        JSONObject metadata = new JSONObject();
        metadata.put("format", FORMAT);
        metadata.put("formatVersion", FORMAT_VERSION);
        metadata.put("createdAt", System.currentTimeMillis());
        metadata.put("appVersion", "2.4.0");
        metadata.put("databaseSchemaVersion", 1);
        metadata.put("includes", new org.json.JSONArray(Arrays.asList("attendance", "routine", "profile", "settings")));
        metadata.put("includesProfilePhoto", profile != null && profile.isFile() && profile.length() > 0);

        JSONObject settings = exportAllowedSettings(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE));
        JSONObject database = db.exportBackupSnapshot();
        try {
            try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
                writeZipEntry(out, "metadata.json", metadata.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                writeZipEntry(out, "database.json", database.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                writeZipEntry(out, "settings.json", settings.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                if (profile != null && profile.isFile() && profile.length() > 0) {
                    if (profile.length() > MAX_PROFILE_BYTES) throw new IllegalArgumentException("Profile photo is larger than the supported backup limit.");
                    writeZipEntryFromFile(out, "profile/profile-picture.jpg", profile);
                }
            }
            if (zip.length() > MAX_ZIP_BYTES) throw new IllegalArgumentException("Your backup exceeds 4 MB. Reduce the amount of backed-up data and try again.");
            if (password == null) BackupCrypto.encryptZip(context, zip, encrypted);
            else BackupCrypto.encryptZip(zip, encrypted, password);
            return encrypted;
        } finally { zip.delete(); }
    }

    /**
     * Saves the current local data in durable app-private storage before a restore can replace it.
     * The user-entered restore password protects this safety copy, so it can be recovered later
     * even on a new/guest installation that did not yet have a locally remembered password.
     */
    public static synchronized File createRestoreSafetyCopy(Context context, AppDb db, char[] password) throws Exception {
        File generated = createEncryptedArchive(context, db, password);
        File temporary = null;
        try {
            File folder = new File(context.getFilesDir(), "recovery");
            if (!folder.exists() && !folder.mkdirs()) throw new IllegalStateException("Cannot create local recovery folder; restore was stopped to protect current data.");
            File target = new File(folder, RESTORE_SAFETY_FILE);
            temporary = new File(folder, RESTORE_SAFETY_FILE + ".tmp");
            if (generated.length() <= 0 || generated.length() > MAX_ZIP_BYTES + 128) throw new IllegalArgumentException("Local recovery copy exceeds the supported size; restore was stopped.");
            try (FileInputStream input = new FileInputStream(generated); FileOutputStream fileOutput = new FileOutputStream(temporary)) {
                byte[] buffer = new byte[8192]; int n; long total = 0;
                while ((n = input.read(buffer)) != -1) { total += n; if (total > MAX_ZIP_BYTES + 128) throw new IllegalArgumentException("Local recovery copy exceeds the supported size; restore was stopped."); fileOutput.write(buffer, 0, n); }
                fileOutput.flush(); fileOutput.getFD().sync();
            }
            replaceSnapshotFile(temporary, target);
            return target;
        } finally {
            generated.delete();
            if (temporary != null) temporary.delete();
        }
    }

    public static boolean hasRestoreSafetyCopy(Context context) {
        File file = new File(new File(context.getFilesDir(), "recovery"), RESTORE_SAFETY_FILE);
        return file.isFile() && file.length() >= 64 && file.length() <= MAX_ZIP_BYTES + 128;
    }

    public static File getRestoreSafetyCopy(Context context) {
        if (!hasRestoreSafetyCopy(context)) throw new IllegalStateException("No valid pre-restore safety copy is available on this phone.");
        return new File(new File(context.getFilesDir(), "recovery"), RESTORE_SAFETY_FILE);
    }

    public static void restoreEncryptedArchive(Context context, AppDb db, File encryptedFile, char[] password) throws Exception {
        String restoreId = java.util.UUID.randomUUID().toString();
        File zip = new File(context.getCacheDir(), "clgmate-restore-" + restoreId + ".zip");
        try {
            BackupCrypto.decryptArchive(encryptedFile, zip, password);
            JSONObject metadata = null;
            JSONObject database = null;
            JSONObject settings = null;
            byte[] profileBytes = null;
            Set<String> seen = new HashSet<>();
            int totalExpanded = 0;
            try (ZipInputStream input = new ZipInputStream(new FileInputStream(zip))) {
                ZipEntry entry;
                byte[] buffer = new byte[8192];
                while ((entry = input.getNextEntry()) != null) {
                    String name = entry.getName();
                    if (entry.isDirectory() || name == null || name.startsWith("/") || name.contains("..") || name.contains("\\") || !seen.add(name)) throw new IllegalArgumentException("Backup contains an unsafe or duplicate file entry.");
                    if (!(name.equals("metadata.json") || name.equals("database.json") || name.equals("settings.json") || name.equals("profile/profile-picture.jpg"))) throw new IllegalArgumentException("Backup contains an unsupported file: " + name);
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                    int n;
                    while ((n = input.read(buffer)) != -1) {
                        totalExpanded += n;
                        if (totalExpanded > MAX_ZIP_BYTES || (name.startsWith("profile/") && bytes.size() + n > MAX_PROFILE_BYTES)) throw new IllegalArgumentException("Backup expands beyond the supported size.");
                        bytes.write(buffer, 0, n);
                    }
                    byte[] content = bytes.toByteArray();
                    if (name.equals("metadata.json")) metadata = new JSONObject(new String(content, java.nio.charset.StandardCharsets.UTF_8));
                    else if (name.equals("database.json")) database = new JSONObject(new String(content, java.nio.charset.StandardCharsets.UTF_8));
                    else if (name.equals("settings.json")) settings = new JSONObject(new String(content, java.nio.charset.StandardCharsets.UTF_8));
                    else profileBytes = content;
                    input.closeEntry();
                }
            }
            if (metadata == null || database == null || settings == null) throw new IllegalArgumentException("Backup is missing required records.");
            if (!FORMAT.equals(metadata.optString("format")) || metadata.optInt("formatVersion", -1) != FORMAT_VERSION) throw new IllegalArgumentException("This backup format is not supported by this CLG MATE version.");
            validateSettings(settings);
            db.validateBackupSnapshot(database);
            boolean photoExpected = metadata.optBoolean("includesProfilePhoto", false);
            if (photoExpected != (profileBytes != null)) throw new IllegalArgumentException("Backup profile-photo data is incomplete or inconsistent.");
            if (profileBytes != null) validateJpeg(profileBytes);
            applyRestore(context, db, database, settings, profileBytes, password);
        } finally {
            zip.delete();
        }
    }

    private static void applyRestore(Context context, AppDb db, JSONObject database, JSONObject settings, byte[] profileBytes, char[] password) throws Exception {
        JSONObject previousDb = db.exportBackupSnapshot();
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        JSONObject previousSettings = exportAllowedSettings(prefs);
        String previousPhotoUri = prefs.getString("profile_photo_uri", "");
        File profile = ProfilePhotoStore.profileFile(context);
        byte[] previousPhoto = profile.isFile() ? readFile(profile, MAX_PROFILE_BYTES) : null;
        char[] previousPassword = null;
        try { previousPassword = BackupCrypto.getStoredPassword(context); } catch (Exception ignored) { }
        File staged = new File(profile.getParentFile(), "profile-restore.tmp");
        if (profileBytes != null) try (FileOutputStream out = new FileOutputStream(staged)) { out.write(profileBytes); out.flush(); }
        boolean dbChanged = false;
        boolean profileChanged = false;
        try {
            db.restoreBackupSnapshotSilently(database);
            dbChanged = true;
            if (profileBytes != null) {
                if (profile.exists() && !profile.delete()) throw new IllegalStateException("Cannot replace the existing profile photo.");
                if (!staged.renameTo(profile)) throw new IllegalStateException("Could not install the restored profile photo.");
            } else if (profile.exists() && !profile.delete()) {
                throw new IllegalStateException("Could not remove the previous profile photo.");
            }
            profileChanged = true;
            SharedPreferences.Editor editor = prefs.edit();
            for (String key : BACKED_UP_PREFS) editor.remove(key);
            copySettingsToEditor(settings, editor);
            if (profileBytes != null) {
                Uri uri = FileProvider.getUriForFile(context, context.getPackageName() + ".fileprovider", profile);
                editor.putString("profile_photo_uri", uri.toString());
            } else editor.remove("profile_photo_uri");
            if (!editor.commit()) throw new IllegalStateException("Could not save restored app settings.");
            refreshAutoBackupSnapshot(context, db);
            BackupCrypto.storePassword(context, password);
            BackupWorkScheduler.enqueueAfterChange(context);
        } catch (Exception failure) {
            try { if (dbChanged) db.restoreBackupSnapshotSilently(previousDb); } catch (Exception rollback) { failure.addSuppressed(rollback); }
            try {
                if (profileChanged || staged.exists()) {
                    if (profile.exists()) profile.delete();
                    if (previousPhoto != null) try (FileOutputStream out = new FileOutputStream(profile)) { out.write(previousPhoto); }
                }
                SharedPreferences.Editor rollbackPrefs = prefs.edit();
                for (String key : BACKED_UP_PREFS) rollbackPrefs.remove(key);
                copySettingsToEditor(previousSettings, rollbackPrefs);
                if (previousPhotoUri != null && !previousPhotoUri.isEmpty()) rollbackPrefs.putString("profile_photo_uri", previousPhotoUri); else rollbackPrefs.remove("profile_photo_uri");
                rollbackPrefs.commit();
                refreshAutoBackupSnapshot(context, db);
            } catch (Exception rollback) { failure.addSuppressed(rollback); }
            try {
                if (previousPassword != null) BackupCrypto.storePassword(context, previousPassword);
                else BackupCrypto.forgetPassword(context);
            } catch (Exception rollback) { failure.addSuppressed(rollback); }
            throw failure;
        } finally {
            staged.delete();
            if (previousPhoto != null) Arrays.fill(previousPhoto, (byte) 0);
            if (previousPassword != null) Arrays.fill(previousPassword, '\0');
            if (profileBytes != null) Arrays.fill(profileBytes, (byte) 0);
        }
    }

    private static void replaceSnapshotFile(File temporary, File target) throws Exception {
        File previous = new File(target.getParentFile(), target.getName() + ".old");
        if (previous.exists() && !previous.delete()) throw new IllegalStateException("Cannot clean previous Android backup snapshot.");
        boolean movedOld = false;
        if (target.exists()) {
            if (!target.renameTo(previous)) throw new IllegalStateException("Cannot preserve previous Android backup snapshot.");
            movedOld = true;
        }
        if (!temporary.renameTo(target)) {
            if (movedOld) previous.renameTo(target);
            throw new IllegalStateException("Cannot finalize Android backup snapshot.");
        }
        if (previous.exists()) previous.delete();
    }

    private static JSONObject exportAllowedSettings(SharedPreferences prefs) throws JSONException {
        JSONObject out = new JSONObject();
        for (String key : BACKED_UP_PREFS) {
            if (!prefs.contains(key)) continue;
            Object value = prefs.getAll().get(key);
            if (value instanceof String || value instanceof Boolean || value instanceof Integer || value instanceof Long || value instanceof Float) out.put(key, value);
        }
        return out;
    }

    private static void validateSettings(JSONObject settings) throws JSONException {
        Set<String> allowed = new HashSet<>(Arrays.asList(BACKED_UP_PREFS));
        Iterator<String> iterator = settings.keys();
        while (iterator.hasNext()) {
            String key = iterator.next();
            if (!allowed.contains(key)) throw new JSONException("Backup contains an unknown setting.");
            Object value = settings.get(key);
            if ("student_name".equals(key) || "student_group".equals(key) || "appearance_theme".equals(key)) {
                if (!(value instanceof String)) throw new JSONException("Backup settings are invalid.");
            } else if ("attendance_goal".equals(key) || "default_reminder_minutes".equals(key)) {
                if (!(value instanceof Number)) throw new JSONException("Backup settings are invalid.");
            } else if (!(value instanceof Boolean)) throw new JSONException("Backup settings are invalid.");
            if ("student_name".equals(key) && ((String) value).length() > 120) throw new JSONException("Backup student name is too long.");
            if ("student_group".equals(key) && !Arrays.asList("A", "B", "C", "D").contains(((String) value).toUpperCase(java.util.Locale.ROOT))) throw new JSONException("Backup practical group is invalid.");
            if ("default_reminder_minutes".equals(key)) {
                int minutes = ((Number) value).intValue();
                if (!(minutes == 0 || minutes == 5 || minutes == 10 || minutes == 15 || minutes == 20 || minutes == 30 || minutes == 60)) throw new JSONException("Backup reminder setting is invalid.");
            }
        }
        if (settings.has("attendance_goal")) {
            int goal = settings.optInt("attendance_goal");
            if (goal < 1 || goal > 100) throw new JSONException("Backup attendance goal is invalid.");
        }
        if (settings.has("appearance_theme")) {
            String theme = settings.optString("appearance_theme");
            if (!theme.equals("light") && !theme.equals("dark") && !theme.equals("system")) throw new JSONException("Backup theme setting is invalid.");
        }
    }

    private static void copySettingsToEditor(JSONObject settings, SharedPreferences.Editor editor) throws JSONException {
        Iterator<String> iterator = settings.keys();
        while (iterator.hasNext()) {
            String key = iterator.next();
            Object value = settings.get(key);
            if (value instanceof String) editor.putString(key, (String) value);
            else if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
            else if (value instanceof Number) editor.putInt(key, ((Number) value).intValue());
        }
    }

    private static void validateJpeg(byte[] bytes) throws Exception {
        if (bytes.length < 4 || (bytes[0] & 0xff) != 0xff || (bytes[1] & 0xff) != 0xd8) throw new IllegalArgumentException("Backup profile photo is not a valid JPEG.");
        BitmapFactory.Options bounds = new BitmapFactory.Options(); bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth > 1600 || bounds.outHeight > 1600) throw new IllegalArgumentException("Backup profile photo cannot be decoded safely.");
    }

    private static void writeZipEntry(ZipOutputStream out, String name, byte[] bytes) throws Exception {
        ZipEntry entry = new ZipEntry(name); out.putNextEntry(entry); out.write(bytes); out.closeEntry();
    }
    private static void writeZipEntryFromFile(ZipOutputStream out, String name, File file) throws Exception {
        ZipEntry entry = new ZipEntry(name); out.putNextEntry(entry);
        try (InputStream input = new FileInputStream(file)) { byte[] buffer = new byte[8192]; int n; while ((n = input.read(buffer)) != -1) out.write(buffer, 0, n); }
        out.closeEntry();
    }
    private static byte[] readFile(File file, int max) throws Exception {
        if (file.length() > max) throw new IllegalArgumentException("Existing profile photo exceeds the backup limit.");
        try (InputStream in = new FileInputStream(file); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192]; int n; while ((n = in.read(buffer)) != -1) { if (out.size() + n > max) throw new IllegalArgumentException("Profile image is too large."); out.write(buffer,0,n); }
            return out.toByteArray();
        }
    }
    private static void deleteRecursively(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) { File[] children = file.listFiles(); if (children != null) for (File child : children) deleteRecursively(child); }
        file.delete();
    }
}
