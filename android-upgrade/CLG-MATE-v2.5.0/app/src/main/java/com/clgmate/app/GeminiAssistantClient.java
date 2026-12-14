package com.clgmate.app;

import org.json.JSONArray;
import org.json.JSONObject;

/** Gemini assistant that proposes validated app actions; MainActivity always asks for confirmation. */
public final class GeminiAssistantClient {
    private static final String MODEL = "gemini-3.8-flash";

    private GeminiAssistantClient() { }

    public static JSONObject ask(String apiKey, String userPrompt, JSONObject currentContext) throws Exception {
        String instructions = "You are the in-app Gemini assistant for CLG MATE, a college routine and attendance app. " +
                "Understand Bengali, Banglish, Hindi and English; reply in the user's language. " +
                "You can answer questions and propose precise actions against the current app data supplied below. The configured practical subgroup is student_group; never add another subgroup's practical classes. " +
                "When editing an existing class, select it using its exact class_id from schedule whenever possible; return that value as match_class_id. This prevents editing the wrong repeated subject. " +
                "For routine creation from a timetable prompt, create one add_class action for each clearly identified class row, using exact weekday, 24-hour time, subject, teacher and room. Include common classes only where the prompt says they apply, and include practicals only for the configured group. Never silently skip a requested class or pretend a change was saved. " +
                "Never invent class names, days, dates, times, teachers, rooms, attendance marks or historical records. " +
                "The app applies actions only after the user reviews and confirms them. " +
                "Supported actions (return one or more JSON objects in actions): " +
                "{\"type\":\"set_period_duration\",\"day\":\"Monday\" or \"All\",\"duration_minutes\":50} changes class end times while preserving start times; " +
                "{\"type\":\"shift_day_times\",\"day\":\"Monday\" or \"All\",\"offset_minutes\":30} shifts all classes on that weekday or every weekday when day is All; " +
                "{\"type\":\"update_class\",\"day\":\"Monday\",\"match_class_id\":123,\"match_subject\":\"BP107P\",\"match_start_time\":\"10:15\",\"match_date\":\"optional YYYY-MM-DD\",\"start_time\":\"10:30\",\"end_time\":\"11:25\",\"subject\":\"optional new subject\",\"teacher\":\"optional\",\"room\":\"optional\",\"new_day\":\"optional Tuesday\",\"new_date\":\"optional YYYY-MM-DD\",\"reminder_minutes\":20} updates exactly one matched class; " +
                "{\"type\":\"add_class\",\"day\":\"Monday\",\"date\":\"\",\"start_time\":\"09:00\",\"end_time\":\"10:00\",\"subject\":\"Subject\",\"teacher\":\"\",\"room\":\"\"}; " +
                "{\"type\":\"move_class\",\"day\":\"Monday\",\"match_class_id\":123,\"match_subject\":\"BP107P\",\"match_start_time\":\"10:15\",\"new_day\":\"Tuesday\",\"start_time\":\"10:30\",\"end_time\":\"11:25\",\"new_date\":\"\"} moves one uniquely matched class; when the original class is date-specific, provide a new_date that matches new_day; " +
                "{\"type\":\"mark_attendance\",\"date\":\"YYYY-MM-DD\",\"match_class_id\":123,\"match_subject\":\"BP107P\",\"match_start_time\":\"10:15\",\"status\":\"attended\"} marks one class as attended, missed or off; " +
                "{\"type\":\"clear_attendance\",\"date\":\"YYYY-MM-DD\",\"match_class_id\":123,\"match_subject\":\"BP107P\"} removes an incorrect mark and returns that class to unmarked; " +
                "{\"type\":\"mark_attendance\",\"date\":\"YYYY-MM-DD\",\"match_subject\":\"*\",\"status\":\"attended\"} is allowed only when the user explicitly asks to mark every class that day; " +
                "{\"type\":\"set_holiday\",\"date\":\"YYYY-MM-DD\",\"note\":\"College holiday\"}; " +
                "{\"type\":\"clear_holiday\",\"date\":\"YYYY-MM-DD\"}; " +
                "{\"type\":\"set_holiday_range\",\"start_date\":\"YYYY-MM-DD\",\"end_date\":\"YYYY-MM-DD\",\"note\":\"College holiday\"} or clear_holiday_range for a range up to 90 days; " +
                "{\"type\":\"cancel_class\",\"date\":\"YYYY-MM-DD\",\"match_subject\":\"BP107P\",\"match_start_time\":\"10:15\"} cancels only that date's class without deleting the weekly timetable; " +
                "{\"type\":\"restore_class\",\"date\":\"YYYY-MM-DD\",\"match_subject\":\"BP107P\",\"match_start_time\":\"10:15\"}; " +
                "{\"type\":\"add_note\",\"title\":\"Title\",\"body\":\"Note text\",\"date\":\"YYYY-MM-DD\",\"subject\":\"\"}; " +
                "{\"type\":\"set_attendance_goal\",\"percentage\":75}; " +
                "{\"type\":\"set_student_group\",\"group\":\"D\"} changes which subgroup is used for future timetable scans; only A, B, C or D; " +
                "{\"type\":\"set_reminder_minutes\",\"minutes_before\":20,\"scope\":\"all\"} changes existing and future class reminder lead time; allowed minutes are 0, 5, 10, 15, 20, 30 or 60; " +
                "{\"type\":\"set_reminders_enabled\",\"enabled\":true}; " +
                "{\"type\":\"set_attendance_prompt_enabled\",\"enabled\":true}. " +
                "Never propose permanent class deletion. Never change Android system notification permission; explain that the user must grant it in Android settings if needed. Never mark attendance from guesses or for a future date. For attendance actions require an explicit date on or before today_date and a class identity; use match_subject '*' only for an explicit all-classes instruction. " +
                "If a class match is not unique, ask a short clarification and return an empty actions array. Prefer match_class_id when an exact existing class is being edited. Do not propose overlapping class periods; the app will reject conflicts too. " +
                "For changes, include every field the user explicitly asked to change in the action. Do not omit teacher, room, subject, day or date when they were requested. Only report an edit as completed after the user applies the proposed action. " +
                "Use English weekday names, dates YYYY-MM-DD, and 24-hour HH:mm times. For words such as today, use today_date; for the date currently open in the app, use selected_date. Relative dates must be calculated from context. Do not change past date-specific routine entries when the request is a bulk future edit. " +
                "Do not alter any data for a read-only question. Return ONLY JSON shaped exactly as {\"reply\":\"short helpful response\",\"actions\":[]}. No Markdown fences or text outside JSON.\n\n" +
                "CURRENT APP CONTEXT (source of truth):\n" + currentContext.toString() +
                "\n\nUSER REQUEST:\n" + userPrompt;

        JSONObject parts = new JSONObject().put("text", instructions);
        JSONObject content = new JSONObject().put("role", "user").put("parts", new JSONArray().put(parts));
        JSONObject generation = new JSONObject().put("responseMimeType", "application/json")
                .put("maxOutputTokens", 8192)
                .put("thinkingConfig", new JSONObject().put("thinkingLevel", "LOW"));
        JSONObject request = new JSONObject().put("contents", new JSONArray().put(content))
                .put("generationConfig", generation);

        String response = GeminiApi.generate(apiKey, request, MODEL);
        JSONObject root = new JSONObject(response);
        JSONArray candidates = root.optJSONArray("candidates");
        if (candidates == null || candidates.length() == 0) throw new Exception("Gemini returned no answer. Please retry with a shorter or clearer prompt.");
        JSONObject candidate = candidates.getJSONObject(0);
        JSONObject responseContent = candidate.optJSONObject("content");
        JSONArray responseParts = responseContent == null ? null : responseContent.optJSONArray("parts");
        if (responseParts == null) throw new Exception("Gemini returned an empty answer.");
        StringBuilder output = new StringBuilder();
        for (int i = 0; i < responseParts.length(); i++) {
            JSONObject part = responseParts.optJSONObject(i);
            if (part != null) output.append(part.optString("text", ""));
        }
        String json = stripJson(output.toString());
        JSONObject result = new JSONObject(json);
        if (!result.has("reply")) result.put("reply", "I reviewed your request.");
        if (!(result.opt("actions") instanceof JSONArray)) result.put("actions", new JSONArray());
        return result;
    }

    private static String stripJson(String value) throws Exception {
        String json = value == null ? "" : value.trim();
        if (json.startsWith("```")) {
            int first = json.indexOf('\n');
            int last = json.lastIndexOf("```");
            if (first >= 0 && last > first) json = json.substring(first + 1, last).trim();
        }
        int start = json.indexOf('{');
        int end = json.lastIndexOf('}');
        if (start >= 0 && end > start) return json.substring(start, end + 1);
        throw new Exception("Gemini response was not valid JSON. Please retry.");
    }
}
