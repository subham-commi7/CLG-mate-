package com.clgmate.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/** Gemini image-to-routine extraction. The model only proposes rows; the user confirms them. */
public final class RoutineAiClient {
    private static final String MODEL = "gemini-3.8-flash";

    private RoutineAiClient() { }

    public static JSONArray readRoutine(Context context, Uri imageUri, String apiKey) throws Exception {
        byte[] imageBytes = compressImage(context, imageUri);
        String encoded = Base64.encodeToString(imageBytes, Base64.NO_WRAP);

        String studentGroup = context.getSharedPreferences("clg_mate_preferences", Context.MODE_PRIVATE).getString("student_group", "D");
        if (studentGroup == null || studentGroup.trim().isEmpty()) studentGroup = "D";
        studentGroup = studentGroup.trim().toUpperCase(java.util.Locale.ROOT);
        String prompt = "Read this college class timetable/routine image for a student in PRACTICAL GROUP " + studentGroup + ". " +
                "Extract all common theory/tutorial/library/mentorship classes applicable to the student, but for practical/lab classes include ONLY the row or sub-row explicitly assigned to Group " + studentGroup + ". " +
                "If the timetable has separate entries for Grp.A, Grp.B, Grp.C and Grp.D inside one time cell, select ONLY Grp." + studentGroup + " and ignore every other group's practical entry. " +
                "Do not copy another group's practical class even if it shares the same day. If group ownership cannot be read, mark the row as uncertain by omitting it rather than guessing. " +
                "Return ONLY valid JSON in exactly this shape: {\"classes\":[{\"day\":\"Monday\",\"date\":\"\",\"start_time\":\"09:00\",\"end_time\":\"10:00\",\"subject\":\"Pharmaceutics\",\"teacher\":\"\",\"room\":\"\"}]}. " +
                "day must be one of Sunday, Monday, Tuesday, Wednesday, Thursday, Friday, Saturday. Use 24-hour HH:mm time. " +
                "If the image clearly gives a calendar date for a class, use date YYYY-MM-DD; otherwise date must be an empty string. " +
                "Translate Bengali or other-language day labels into the required English day names. If a day cell is visibly merged across multiple class rows, apply that day to each covered row. " +
                "Convert AM/PM times to 24-hour HH:mm. Leave unreadable or absent teacher/room/date fields empty. Do not guess or invent text. Ignore breaks, lunch, recess, exam notices, and headings. " +
                "Split merged cells into separate class rows only when the day and time are clear. If a time or subject cannot be read confidently, omit that row. " +
                "Do not include markdown fences or explanation.";

        JSONObject partsText = new JSONObject().put("text", prompt);
        JSONObject inline = new JSONObject().put("mimeType", "image/jpeg").put("data", encoded);
        JSONObject partsImage = new JSONObject().put("inlineData", inline);
        JSONArray parts = new JSONArray().put(partsText).put(partsImage);
        JSONObject content = new JSONObject().put("role", "user").put("parts", parts);
        JSONObject config = new JSONObject().put("responseMimeType", "application/json").put("maxOutputTokens", 8192)
                .put("thinkingConfig", new JSONObject().put("thinkingLevel", "LOW"));
        JSONObject request = new JSONObject().put("contents", new JSONArray().put(content)).put("generationConfig", config);

        String response = GeminiApi.generate(apiKey, request, MODEL);
        JSONObject root = new JSONObject(response);
            JSONArray candidates = root.optJSONArray("candidates");
            if (candidates == null || candidates.length() == 0) throw new Exception("Gemini returned no timetable result. Try a clearer, straight photo.");
            JSONObject candidate = candidates.getJSONObject(0);
            JSONObject responseContent = candidate.optJSONObject("content");
            JSONArray responseParts = responseContent == null ? null : responseContent.optJSONArray("parts");
            if (responseParts == null || responseParts.length() == 0) throw new Exception("Gemini returned an empty result.");
            StringBuilder responseText = new StringBuilder();
            for (int i = 0; i < responseParts.length(); i++) {
                String partText = responseParts.getJSONObject(i).optString("text", "");
                if (!partText.isEmpty()) responseText.append(partText);
            }
            String text = responseText.toString().trim();
            if (text.isEmpty()) throw new Exception("Gemini could not read the timetable. Try a sharper photo.");
            text = stripJsonFence(text);
            JSONObject extracted = new JSONObject(text);
            JSONArray rows = extracted.optJSONArray("classes");
            if (rows == null || rows.length() == 0) throw new Exception("No readable class rows were found in this image.");
            return rows;
    }

    private static byte[] compressImage(Context context, Uri uri) throws Exception {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new Exception("Could not open selected image.");
            BitmapFactory.decodeStream(in, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new Exception("Selected file is not a readable image.");
        int sample = 1;
        while (Math.max(bounds.outWidth / sample, bounds.outHeight / sample) > 1800) sample *= 2;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        Bitmap bitmap;
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new Exception("Could not read selected image.");
            bitmap = BitmapFactory.decodeStream(in, null, options);
        }
        if (bitmap == null) throw new Exception("Could not decode the selected image.");
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.JPEG, 86, output);
            return output.toByteArray();
        } finally {
            bitmap.recycle();
        }
    }

    private static String stripJsonFence(String value) {
        String s = value.trim();
        if (s.startsWith("```")) {
            int first = s.indexOf('\n');
            int last = s.lastIndexOf("```");
            if (first >= 0 && last > first) s = s.substring(first + 1, last).trim();
        }
        int start = s.indexOf('{');
        int end = s.lastIndexOf('}');
        if (start >= 0 && end > start) return s.substring(start, end + 1);
        return s;
    }

}
