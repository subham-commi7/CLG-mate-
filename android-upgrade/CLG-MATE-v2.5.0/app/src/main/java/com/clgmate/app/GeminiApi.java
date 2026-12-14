package com.clgmate.app;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ThreadLocalRandom;

/** Shared Gemini transport with bounded retry and a lighter-model fallback. */
public final class GeminiApi {
    private static final String FALLBACK_MODEL = "gemini-3.5-flash-lite";
    private static final int CONNECT_TIMEOUT_MS = 25000;
    private static final int READ_TIMEOUT_MS = 90000;

    private GeminiApi() { }

    public static String generate(String apiKey, JSONObject request, String preferredModel) throws Exception {
        String primary = preferredModel == null || preferredModel.trim().isEmpty()
                ? "gemini-3.8-flash" : preferredModel.trim();
        String[] models = primary.equals(FALLBACK_MODEL)
                ? new String[]{primary}
                : new String[]{primary, FALLBACK_MODEL};
        Exception lastError = null;
        int lastStatus = -1;

        for (int modelIndex = 0; modelIndex < models.length; modelIndex++) {
            String model = models[modelIndex];
            int maxAttempts = modelIndex == 0 ? 3 : 2;
            for (int attempt = 0; attempt < maxAttempts; attempt++) {
                HttpURLConnection connection = null;
                try {
                    URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models/"
                            + model + ":generateContent");
                    connection = (HttpURLConnection) url.openConnection();
                    connection.setRequestMethod("POST");
                    connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
                    connection.setReadTimeout(READ_TIMEOUT_MS);
                    connection.setDoOutput(true);
                    connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                    connection.setRequestProperty("x-goog-api-key", apiKey);
                    byte[] body = request.toString().getBytes("UTF-8");
                    connection.setFixedLengthStreamingMode(body.length);
                    try (OutputStream out = connection.getOutputStream()) { out.write(body); }

                    int status = connection.getResponseCode();
                    InputStream stream = status >= 200 && status < 300
                            ? connection.getInputStream() : connection.getErrorStream();
                    String response = readAll(stream);
                    if (status >= 200 && status < 300) return response;

                    String detail = errorMessage(response);
                    lastStatus = status;
                    lastError = new Exception(formatError(status, detail, model));

                    // 429 is a quota/rate-limit condition, not a capacity spike. Do not
                    // burn retries or switch models against the same project quota.
                    if (status == 429 || status == 400 || status == 401 || status == 403) {
                        throw lastError;
                    }

                    boolean retryable = status == 500 || status == 502 || status == 503 || status == 504;
                    boolean canFallback = status == 404 || status == 500 || status == 502 || status == 503 || status == 504;
                    if (!retryable && !canFallback) throw lastError;
                    if (attempt + 1 < maxAttempts && retryable) {
                        sleepBeforeRetry(attempt, connection.getHeaderField("Retry-After"));
                        continue;
                    }
                    if (modelIndex + 1 < models.length && canFallback) break;
                    if (modelIndex + 1 == models.length && canFallback) break;
                    throw lastError;
                } catch (java.io.IOException io) {
                    lastError = new Exception("Network or timeout error while contacting Gemini: " + safeMessage(io), io);
                    lastStatus = -1;
                    if (attempt + 1 < maxAttempts) {
                        sleepBeforeRetry(attempt, null);
                        continue;
                    }
                    if (modelIndex + 1 < models.length) break;
                    throw lastError;
                } finally {
                    if (connection != null) connection.disconnect();
                }
            }
        }

        if (lastStatus == 503 || lastStatus == 502 || lastStatus == 504 || lastStatus == 500) {
            throw new Exception("Gemini is temporarily overloaded or unavailable. CLG MATE retried the main model and tried the backup model. Your prompt remains in this chat; tap Retry in a moment. This does not by itself mean your API key is wrong.", lastError);
        }
        if (lastError != null) throw lastError;
        throw new Exception("Gemini could not complete the request. Check your internet connection and try again.");
    }

    private static void sleepBeforeRetry(int attempt, String retryAfter) throws InterruptedException {
        long base = 900L * (1L << Math.min(attempt, 2));
        if (retryAfter != null) {
            try { base = Math.max(base, Math.min(6000L, Long.parseLong(retryAfter.trim()) * 1000L)); }
            catch (NumberFormatException ignored) { }
        }
        long jitter = ThreadLocalRandom.current().nextLong(100L, 451L);
        Thread.sleep(Math.min(6500L, base + jitter));
    }

    private static String errorMessage(String response) {
        try {
            JSONObject root = new JSONObject(response);
            JSONObject error = root.optJSONObject("error");
            if (error != null) return error.optString("message", response);
        } catch (Exception ignored) { }
        return response == null || response.trim().isEmpty() ? "No error details returned by Google." : response;
    }

    private static String formatError(int status, String detail, String model) {
        if (status == 503) return "Gemini service overload (HTTP 503) on " + model + ": " + detail;
        if (status == 429) return "Gemini API quota or rate limit (HTTP 429): " + detail;
        if (status == 403 || status == 401) return "Gemini API key or project permission error (HTTP " + status + "): " + detail;
        if (status == 404) return "Gemini model is unavailable for this API project (HTTP 404): " + detail;
        return "Gemini API error (HTTP " + status + "): " + detail;
    }

    private static String safeMessage(Exception e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    private static String readAll(InputStream input) throws Exception {
        if (input == null) return "";
        try (InputStream in = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            return out.toString("UTF-8");
        }
    }
}
