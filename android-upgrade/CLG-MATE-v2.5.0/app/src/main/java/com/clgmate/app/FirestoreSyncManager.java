package com.clgmate.app;

import android.content.Context;
import android.content.SharedPreferences;

import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.QuerySnapshot;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Offline-first Cloud Firestore Synchronization Engine for CLG MATE v2.5.0.
 *
 * Rules:
 * - Local SQLite (clg_mate.db) is ALWAYS the primary offline source of truth.
 * - Empty cloud database NEVER overwrites non-empty local SQLite data.
 * - Conflicts are preserved in SQLite sync_conflicts and Firestore users/{uid}/conflicts (never silently deleted).
 * - Notes, Gemini API keys, OAuth tokens, and passwords are NEVER uploaded.
 * - All writes conform strictly to deployed firestore.rules (ownerUid, FieldValue.serverTimestamp(), bounded fields).
 */
public final class FirestoreSyncManager {
    private static final String PREFS = "clg_mate_preferences";

    public static final class SyncResult {
        public final int uploadedCount;
        public final int downloadedCount;
        public final int conflictCount;
        public final long syncedAtMs;

        public SyncResult(int uploadedCount, int downloadedCount, int conflictCount, long syncedAtMs) {
            this.uploadedCount = uploadedCount;
            this.downloadedCount = downloadedCount;
            this.conflictCount = conflictCount;
            this.syncedAtMs = syncedAtMs;
        }
    }

    private FirestoreSyncManager() { }

    public static void ensureUserRootDocBlocking(FirebaseFirestore firestore, FirebaseUser user) throws Exception {
        String uid = user.getUid();
        DocumentReference ref = firestore.collection("users").document(uid);
        DocumentSnapshot snap = Tasks.await(ref.get());
        Map<String, Object> data = new HashMap<>();
        data.put("ownerUid", uid);
        data.put("email", clamp(user.getEmail(), 254));
        data.put("displayName", clamp(user.getDisplayName(), 120));
        data.put("schemaVersion", FirebaseConfig.CLOUD_SCHEMA_VERSION);
        data.put("updatedAt", FieldValue.serverTimestamp());
        if (!snap.exists()) {
            data.put("createdAt", FieldValue.serverTimestamp());
            Tasks.await(ref.set(data));
        } else {
            Map<String, Object> update = new HashMap<>();
            update.put("email", clamp(user.getEmail(), 254));
            update.put("displayName", clamp(user.getDisplayName(), 120));
            update.put("schemaVersion", FirebaseConfig.CLOUD_SCHEMA_VERSION);
            update.put("updatedAt", FieldValue.serverTimestamp());
            Tasks.await(ref.update(update));
        }
    }

    public static SyncResult syncNowBlocking(Context context, AppDb db, boolean skipDownloadIfEmptyCloud) throws Exception {
        Context app = context.getApplicationContext();
        SharedPreferences prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        FirebaseUser user = FirebaseAuthManager.getCurrentUser(app);
        if (user == null) {
            throw new IllegalStateException("Not signed in to Google.");
        }
        String uid = user.getUid();
        FirebaseFirestore firestore = FirebaseConfig.getFirestore(app);
        prefs.edit().putString("firebase_sync_status", "SYNCING").remove("firebase_last_error").apply();

        int uploaded = 0;
        int downloaded = 0;
        int conflicts = 0;
        long nowMs = System.currentTimeMillis();

        try {
            ensureUserRootDocBlocking(firestore, user);
            db.ensureAllSyncIds();

            // 1. Sync Profile & Settings (excluding Gemini API keys, OAuth tokens, Notes)
            uploaded += syncProfileAndSettingsBlocking(firestore, prefs, uid, nowMs);

            // 2. Fetch existing remote routines, attendance, holidays, cancelled
            Map<String, DocumentSnapshot> remoteRoutines = indexById(
                    Tasks.await(firestore.collection("users").document(uid).collection("routines").get()));
            Map<String, DocumentSnapshot> remoteAttendance = indexById(
                    Tasks.await(firestore.collection("users").document(uid).collection("attendance").get()));
            Map<String, DocumentSnapshot> remoteHolidays = indexById(
                    Tasks.await(firestore.collection("users").document(uid).collection("holidays").get()));
            Map<String, DocumentSnapshot> remoteCancelled = indexById(
                    Tasks.await(firestore.collection("users").document(uid).collection("cancelled").get()));

            // 3. Push & Merge Routines + Subjects + Per-Class Reminders
            List<AppDb.ClassItem> localClasses = db.getAllClasses();
            Map<Long, String> classIdToSyncId = new HashMap<>();
            Map<String, Long> syncIdToClassId = new HashMap<>();
            Set<String> syncedSubjects = new HashSet<>();

            for (AppDb.ClassItem item : localClasses) {
                String localKey = String.valueOf(item.id);
                String syncId = db.getOrCreateSyncId("routine", localKey);
                classIdToSyncId.put(item.id, syncId);
                syncIdToClassId.put(syncId, item.id);

                DocumentSnapshot remote = remoteRoutines.get(syncId);
                if (remote != null && remote.exists() && isRoutineConflicting(item, remote)) {
                    conflicts++;
                    recordConflictBlocking(firestore, db, uid, "routine", syncId,
                            item.subject + " (" + item.startTime + "-" + item.endTime + ")",
                            safeStr(remote.getString("subject")) + " (" + safeStr(remote.getString("startTime")) + "-" + safeStr(remote.getString("endTime")) + ")");
                    continue;
                }

                DocumentReference ref = firestore.collection("users").document(uid).collection("routines").document(syncId);
                Map<String, Object> doc = new HashMap<>();
                doc.put("ownerUid", uid);
                doc.put("syncId", syncId);
                doc.put("localId", item.id);
                doc.put("dayOfWeek", item.dayOfWeek);
                doc.put("specificDate", item.specificDate == null ? "" : item.specificDate);
                doc.put("subject", clamp(item.subject, 160));
                doc.put("teacher", clamp(item.teacher, 120));
                doc.put("room", clamp(item.room, 80));
                doc.put("startTime", item.startTime);
                doc.put("endTime", item.endTime);
                doc.put("reminderMinutes", Math.max(0, Math.min(180, item.reminderMinutes)));
                doc.put("deleted", false);
                doc.put("clientUpdatedAt", nowMs);
                doc.put("updatedAt", FieldValue.serverTimestamp());
                if (remote == null || !remote.exists()) {
                    doc.put("createdAt", FieldValue.serverTimestamp());
                    Tasks.await(ref.set(doc));
                } else {
                    doc.remove("ownerUid");
                    doc.remove("syncId");
                    Tasks.await(ref.update(doc));
                }
                db.markSynced("routine", localKey, nowMs);
                uploaded++;

                // Sync per-class reminder doc
                syncReminderDocBlocking(firestore, uid, syncId, item.reminderMinutes, nowMs);
                // Sync subject catalog entry
                String subjectSlug = slugify(item.subject);
                if (syncedSubjects.add(subjectSlug)) {
                    syncSubjectDocBlocking(firestore, uid, subjectSlug, item.subject, item.teacher, item.room, nowMs);
                }
            }

            // Pull non-conflicting remote routines not present locally (NEVER if cloud is empty)
            if (!skipDownloadIfEmptyCloud && !remoteRoutines.isEmpty()) {
                for (Map.Entry<String, DocumentSnapshot> entry : remoteRoutines.entrySet()) {
                    String syncId = entry.getKey();
                    DocumentSnapshot remote = entry.getValue();
                    if (Boolean.TRUE.equals(remote.getBoolean("deleted"))) continue;
                    if (!syncIdToClassId.containsKey(syncId)) {
                        AppDb.ClassItem incoming = new AppDb.ClassItem();
                        incoming.dayOfWeek = safeInt(remote.getLong("dayOfWeek"), 0);
                        String spec = safeStr(remote.getString("specificDate"));
                        incoming.specificDate = spec.isEmpty() ? null : spec;
                        incoming.subject = safeStr(remote.getString("subject"));
                        incoming.teacher = safeStr(remote.getString("teacher"));
                        incoming.room = safeStr(remote.getString("room"));
                        incoming.startTime = safeStr(remote.getString("startTime"));
                        incoming.endTime = safeStr(remote.getString("endTime"));
                        incoming.reminderMinutes = safeInt(remote.getLong("reminderMinutes"), 15);
                        if (!incoming.subject.isEmpty() && !incoming.startTime.isEmpty() && !incoming.endTime.isEmpty()) {
                            long newLocalId = db.saveClassFromSync(incoming, syncId, nowMs);
                            classIdToSyncId.put(newLocalId, syncId);
                            syncIdToClassId.put(syncId, newLocalId);
                            downloaded++;
                        }
                    }
                }
            }

            // 4. Push & Merge Attendance Records (keyed by date__routineSyncId for idempotency)
            List<AppDb.AttendanceRow> localAttendance = db.getAllAttendanceRows();
            Set<String> localAttendanceKeys = new HashSet<>();
            for (AppDb.AttendanceRow row : localAttendance) {
                String routineSyncId = classIdToSyncId.get(row.classId);
                if (routineSyncId == null) continue;
                String syncId = row.date + "__" + routineSyncId;
                localAttendanceKeys.add(syncId);

                DocumentSnapshot remote = remoteAttendance.get(syncId);
                if (remote != null && remote.exists()) {
                    int remoteStatus = safeInt(remote.getLong("status"), 0);
                    String remoteNote = safeStr(remote.getString("classNote"));
                    if (remoteStatus != row.status || !remoteNote.equals(safeStr(row.note))) {
                        conflicts++;
                        recordConflictBlocking(firestore, db, uid, "attendance", syncId,
                                row.date + " status=" + row.status + " note=" + safeStr(row.note),
                                row.date + " status=" + remoteStatus + " note=" + remoteNote);
                        continue;
                    }
                }

                DocumentReference ref = firestore.collection("users").document(uid).collection("attendance").document(syncId);
                Map<String, Object> doc = new HashMap<>();
                doc.put("ownerUid", uid);
                doc.put("syncId", syncId);
                doc.put("date", row.date);
                doc.put("routineSyncId", routineSyncId);
                doc.put("localClassId", row.classId);
                doc.put("status", row.status);
                doc.put("classNote", clamp(row.note, 500));
                doc.put("clientUpdatedAt", nowMs);
                doc.put("updatedAt", FieldValue.serverTimestamp());
                if (remote == null || !remote.exists()) {
                    doc.put("createdAt", FieldValue.serverTimestamp());
                    Tasks.await(ref.set(doc));
                } else {
                    Map<String, Object> upd = new HashMap<>();
                    upd.put("status", row.status);
                    upd.put("classNote", clamp(row.note, 500));
                    upd.put("localClassId", row.classId);
                    upd.put("clientUpdatedAt", nowMs);
                    upd.put("updatedAt", FieldValue.serverTimestamp());
                    Tasks.await(ref.update(upd));
                }
                db.markSynced("attendance", row.date + "#" + row.classId, nowMs);
                uploaded++;
            }

            if (!skipDownloadIfEmptyCloud && !remoteAttendance.isEmpty()) {
                for (Map.Entry<String, DocumentSnapshot> entry : remoteAttendance.entrySet()) {
                    if (localAttendanceKeys.contains(entry.getKey())) continue;
                    DocumentSnapshot remote = entry.getValue();
                    String routineSyncId = safeStr(remote.getString("routineSyncId"));
                    Long localClassId = syncIdToClassId.get(routineSyncId);
                    String date = safeStr(remote.getString("date"));
                    int status = safeInt(remote.getLong("status"), 0);
                    String note = safeStr(remote.getString("classNote"));
                    if (localClassId != null && !date.isEmpty()) {
                        db.saveAttendanceFromSync(date, localClassId, status, note, entry.getKey(), nowMs);
                        downloaded++;
                    }
                }
            }

            // 5. Push & Merge Holidays (keyed by ISO date)
            List<AppDb.HolidayRow> localHolidays = db.getAllHolidays();
            Set<String> localHolidayDates = new HashSet<>();
            for (AppDb.HolidayRow h : localHolidays) {
                localHolidayDates.add(h.date);
                DocumentSnapshot remote = remoteHolidays.get(h.date);
                DocumentReference ref = firestore.collection("users").document(uid).collection("holidays").document(h.date);
                Map<String, Object> doc = new HashMap<>();
                doc.put("ownerUid", uid);
                doc.put("date", h.date);
                doc.put("kind", "OFFICIAL".equals(h.kind) ? "OFFICIAL" : "CLOSED");
                doc.put("note", clamp(h.note, 300));
                doc.put("deleted", false);
                doc.put("clientUpdatedAt", nowMs);
                doc.put("updatedAt", FieldValue.serverTimestamp());
                if (remote == null || !remote.exists()) {
                    doc.put("createdAt", FieldValue.serverTimestamp());
                    Tasks.await(ref.set(doc));
                } else {
                    Map<String, Object> upd = new HashMap<>();
                    upd.put("kind", "OFFICIAL".equals(h.kind) ? "OFFICIAL" : "CLOSED");
                    upd.put("note", clamp(h.note, 300));
                    upd.put("deleted", false);
                    upd.put("clientUpdatedAt", nowMs);
                    upd.put("updatedAt", FieldValue.serverTimestamp());
                    Tasks.await(ref.update(upd));
                }
                db.markSynced("holiday", h.date, nowMs);
                uploaded++;
            }

            if (!skipDownloadIfEmptyCloud && !remoteHolidays.isEmpty()) {
                for (Map.Entry<String, DocumentSnapshot> entry : remoteHolidays.entrySet()) {
                    if (localHolidayDates.contains(entry.getKey())) continue;
                    DocumentSnapshot remote = entry.getValue();
                    if (Boolean.TRUE.equals(remote.getBoolean("deleted"))) continue;
                    String date = safeStr(remote.getString("date"));
                    String kind = safeStr(remote.getString("kind"));
                    String note = safeStr(remote.getString("note"));
                    if (!date.isEmpty()) {
                        db.saveHolidayFromSync(date, kind.isEmpty() ? "OFFICIAL" : kind, note, nowMs);
                        downloaded++;
                    }
                }
            }

            // 6. Push & Merge Cancelled Classes
            List<AppDb.CancelledRow> localCancelled = db.getAllCancelledRows();
            Set<String> localCancelledKeys = new HashSet<>();
            for (AppDb.CancelledRow c : localCancelled) {
                String routineSyncId = classIdToSyncId.get(c.classId);
                if (routineSyncId == null) continue;
                String syncId = c.date + "__" + routineSyncId;
                localCancelledKeys.add(syncId);
                DocumentSnapshot remote = remoteCancelled.get(syncId);
                DocumentReference ref = firestore.collection("users").document(uid).collection("cancelled").document(syncId);
                if (remote == null || !remote.exists()) {
                    Map<String, Object> doc = new HashMap<>();
                    doc.put("ownerUid", uid);
                    doc.put("syncId", syncId);
                    doc.put("date", c.date);
                    doc.put("routineSyncId", routineSyncId);
                    doc.put("cancelled", true);
                    doc.put("clientUpdatedAt", nowMs);
                    doc.put("createdAt", FieldValue.serverTimestamp());
                    doc.put("updatedAt", FieldValue.serverTimestamp());
                    Tasks.await(ref.set(doc));
                } else {
                    Map<String, Object> upd = new HashMap<>();
                    upd.put("cancelled", true);
                    upd.put("clientUpdatedAt", nowMs);
                    upd.put("updatedAt", FieldValue.serverTimestamp());
                    Tasks.await(ref.update(upd));
                }
                db.markSynced("cancelled", c.date + "#" + c.classId, nowMs);
                uploaded++;
            }

            if (!skipDownloadIfEmptyCloud && !remoteCancelled.isEmpty()) {
                for (Map.Entry<String, DocumentSnapshot> entry : remoteCancelled.entrySet()) {
                    if (localCancelledKeys.contains(entry.getKey())) continue;
                    DocumentSnapshot remote = entry.getValue();
                    if (!Boolean.TRUE.equals(remote.getBoolean("cancelled"))) continue;
                    String routineSyncId = safeStr(remote.getString("routineSyncId"));
                    Long localClassId = syncIdToClassId.get(routineSyncId);
                    String date = safeStr(remote.getString("date"));
                    if (localClassId != null && !date.isEmpty()) {
                        db.saveCancelledFromSync(date, localClassId, entry.getKey(), nowMs);
                        downloaded++;
                    }
                }
            }

            prefs.edit()
                    .putString("firebase_sync_status", conflicts > 0 ? "CONFLICT_REVIEW" : "SYNCED")
                    .putLong("firebase_last_sync_at", nowMs)
                    .putInt("firebase_pending_count", db.getPendingUploadCount())
                    .remove("firebase_last_error")
                    .apply();

            return new SyncResult(uploaded, downloaded, conflicts, nowMs);
        } catch (Exception e) {
            prefs.edit()
                    .putString("firebase_sync_status", "PENDING_RETRY")
                    .putInt("firebase_pending_count", db.getPendingUploadCount())
                    .putString("firebase_last_error", e.getMessage() == null ? "Network or Firestore sync error" : e.getMessage())
                    .apply();
            throw e;
        }
    }

    private static int syncProfileAndSettingsBlocking(
            FirebaseFirestore firestore, SharedPreferences prefs, String uid, long nowMs) throws Exception {
        int count = 0;
        String group = prefs.getString("student_group", "D");
        if (group == null || !(group.equals("A") || group.equals("B") || group.equals("C") || group.equals("D"))) {
            group = "D";
        }
        DocumentReference profileRef = firestore.collection("users").document(uid).collection("profile").document("main");
        DocumentSnapshot profileSnap = Tasks.await(profileRef.get());
        Map<String, Object> profileDoc = new HashMap<>();
        profileDoc.put("studentName", clamp(prefs.getString("student_name", ""), 120));
        profileDoc.put("studentGroup", group);
        profileDoc.put("attendanceGoal", Math.max(1, Math.min(100, prefs.getInt("attendance_goal", 75))));
        profileDoc.put("clientUpdatedAt", nowMs);
        profileDoc.put("updatedAt", FieldValue.serverTimestamp());
        if (!profileSnap.exists()) {
            profileDoc.put("ownerUid", uid);
            profileDoc.put("createdAt", FieldValue.serverTimestamp());
            Tasks.await(profileRef.set(profileDoc));
        } else {
            Tasks.await(profileRef.update(profileDoc));
        }
        count++;

        String theme = prefs.getString("appearance_theme", "light");
        if (theme == null || !(theme.equals("light") || theme.equals("dark") || theme.equals("system"))) {
            theme = "light";
        }
        int lead = prefs.getInt("default_reminder_minutes", 20);
        if (lead != 0 && lead != 5 && lead != 10 && lead != 15 && lead != 20 && lead != 30 && lead != 60) {
            lead = 20;
        }
        DocumentReference settingsRef = firestore.collection("users").document(uid).collection("settings").document("main");
        DocumentSnapshot settingsSnap = Tasks.await(settingsRef.get());
        Map<String, Object> settingsDoc = new HashMap<>();
        settingsDoc.put("appearanceTheme", theme);
        settingsDoc.put("timeFormat24", prefs.getBoolean("time_format_24", true));
        settingsDoc.put("defaultReminderMinutes", lead);
        settingsDoc.put("remindersEnabled", prefs.getBoolean("reminders_enabled", true));
        settingsDoc.put("attendancePromptEnabled", prefs.getBoolean("attendance_prompt_enabled", true));
        settingsDoc.put("reminderVibration", prefs.getBoolean("reminder_vibration", true));
        settingsDoc.put("clientUpdatedAt", nowMs);
        settingsDoc.put("updatedAt", FieldValue.serverTimestamp());
        if (!settingsSnap.exists()) {
            settingsDoc.put("ownerUid", uid);
            settingsDoc.put("createdAt", FieldValue.serverTimestamp());
            Tasks.await(settingsRef.set(settingsDoc));
        } else {
            Tasks.await(settingsRef.update(settingsDoc));
        }
        count++;
        return count;
    }

    private static void syncReminderDocBlocking(
            FirebaseFirestore firestore, String uid, String routineSyncId, int minutesBefore, long nowMs) throws Exception {
        DocumentReference ref = firestore.collection("users").document(uid).collection("reminders").document(routineSyncId);
        DocumentSnapshot snap = Tasks.await(ref.get());
        int clampedMinutes = Math.max(0, Math.min(180, minutesBefore));
        if (!snap.exists()) {
            Map<String, Object> doc = new HashMap<>();
            doc.put("ownerUid", uid);
            doc.put("routineSyncId", routineSyncId);
            doc.put("minutesBefore", clampedMinutes);
            doc.put("enabled", clampedMinutes > 0);
            doc.put("clientUpdatedAt", nowMs);
            doc.put("createdAt", FieldValue.serverTimestamp());
            doc.put("updatedAt", FieldValue.serverTimestamp());
            Tasks.await(ref.set(doc));
        } else {
            Map<String, Object> upd = new HashMap<>();
            upd.put("minutesBefore", clampedMinutes);
            upd.put("enabled", clampedMinutes > 0);
            upd.put("clientUpdatedAt", nowMs);
            upd.put("updatedAt", FieldValue.serverTimestamp());
            Tasks.await(ref.update(upd));
        }
    }

    private static void syncSubjectDocBlocking(
            FirebaseFirestore firestore, String uid, String subjectId, String name, String teacher, String room, long nowMs) throws Exception {
        DocumentReference ref = firestore.collection("users").document(uid).collection("subjects").document(subjectId);
        DocumentSnapshot snap = Tasks.await(ref.get());
        if (!snap.exists()) {
            Map<String, Object> doc = new HashMap<>();
            doc.put("ownerUid", uid);
            doc.put("subjectId", subjectId);
            doc.put("name", clamp(name, 160));
            doc.put("teacher", clamp(teacher, 120));
            doc.put("room", clamp(room, 80));
            doc.put("clientUpdatedAt", nowMs);
            doc.put("createdAt", FieldValue.serverTimestamp());
            doc.put("updatedAt", FieldValue.serverTimestamp());
            Tasks.await(ref.set(doc));
        } else {
            Map<String, Object> upd = new HashMap<>();
            upd.put("name", clamp(name, 160));
            upd.put("teacher", clamp(teacher, 120));
            upd.put("room", clamp(room, 80));
            upd.put("clientUpdatedAt", nowMs);
            upd.put("updatedAt", FieldValue.serverTimestamp());
            Tasks.await(ref.update(upd));
        }
    }

    private static void recordConflictBlocking(
            FirebaseFirestore firestore, AppDb db, String uid,
            String entityType, String targetSyncId, String localSummary, String cloudSummary) throws Exception {
        String conflictId = "conf_" + entityType + "_" + targetSyncId.replaceAll("[^a-zA-Z0-9_\\-]", "_");
        if (conflictId.length() > 120) conflictId = conflictId.substring(0, 120);
        JSONObject localJson = new JSONObject().put("summary", localSummary);
        JSONObject cloudJson = new JSONObject().put("summary", cloudSummary);
        db.recordSyncConflict(entityType, targetSyncId, localJson.toString(), cloudJson.toString());

        DocumentReference ref = firestore.collection("users").document(uid).collection("conflicts").document(conflictId);
        DocumentSnapshot existing = Tasks.await(ref.get());
        if (!existing.exists()) {
            Map<String, Object> doc = new HashMap<>();
            doc.put("ownerUid", uid);
            doc.put("conflictId", conflictId);
            doc.put("entityType", entityType);
            doc.put("targetSyncId", targetSyncId);
            doc.put("localSummary", clamp(localSummary, 1000));
            doc.put("cloudSummary", clamp(cloudSummary, 1000));
            doc.put("resolution", "PENDING");
            doc.put("createdAt", FieldValue.serverTimestamp());
            doc.put("updatedAt", FieldValue.serverTimestamp());
            Tasks.await(ref.set(doc));
        }
    }

    private static boolean isRoutineConflicting(AppDb.ClassItem local, DocumentSnapshot remote) {
        if (Boolean.TRUE.equals(remote.getBoolean("deleted"))) return false;
        String rSub = safeStr(remote.getString("subject"));
        String rStart = safeStr(remote.getString("startTime"));
        String rEnd = safeStr(remote.getString("endTime"));
        int rDay = safeInt(remote.getLong("dayOfWeek"), 0);
        return !rSub.equals(safeStr(local.subject)) || !rStart.equals(safeStr(local.startTime))
                || !rEnd.equals(safeStr(local.endTime)) || rDay != local.dayOfWeek;
    }

    private static Map<String, DocumentSnapshot> indexById(QuerySnapshot snap) {
        Map<String, DocumentSnapshot> map = new HashMap<>();
        if (snap != null) {
            for (DocumentSnapshot d : snap.getDocuments()) {
                map.put(d.getId(), d);
            }
        }
        return map;
    }

    public static String slugify(String raw) {
        String base = raw == null ? "subject" : raw.trim().toLowerCase(Locale.US).replaceAll("[^a-z0-9]+", "_");
        base = base.replaceAll("^_+|_+$", "");
        if (base.isEmpty()) base = "subject";
        String id = "subj_" + base;
        return id.length() > 120 ? id.substring(0, 120) : id;
    }

    private static String clamp(String val, int max) {
        if (val == null) return "";
        String t = val.trim();
        return t.length() <= max ? t : t.substring(0, max);
    }

    private static String safeStr(String v) {
        return v == null ? "" : v;
    }

    private static int safeInt(Long v, int fallback) {
        return v == null ? fallback : v.intValue();
    }
}
