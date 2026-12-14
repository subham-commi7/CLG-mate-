package com.clgmate.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.List;

public class AppDb extends SQLiteOpenHelper {
    private static final String DB_NAME = "clg_mate.db";
    private static final int DB_VERSION = 2;
    private final Context applicationContext;

    public static final int ATTENDED = 1;
    public static final int MISSED = 2;
    public static final int OFF = 3;

    public static class ClassItem {
        public long id;
        public int dayOfWeek;
        public String specificDate;
        public String subject;
        public String teacher;
        public String room;
        public String startTime;
        public String endTime;
        public int reminderMinutes;
    }

    public static class SubjectStats {
        public String subject;
        public int attended;
        public int missed;
        public int off;
        public int counted() { return attended + missed; }
        public int percentage() { return counted() == 0 ? 0 : Math.round(attended * 100f / counted()); }
    }

    public static class NoteItem {
        public long id;
        public String title;
        public String body;
        public String date;
        public String subject;
    }

    public static class AttendanceRow {
        public String date;
        public long classId;
        public int status;
        public String note;
    }

    public static class HolidayRow {
        public String date;
        public String kind;
        public String note;
    }

    public static class CancelledRow {
        public String date;
        public long classId;
    }

    public static class SyncConflictItem {
        public long id;
        public String entityType;
        public String syncId;
        public String localJson;
        public String cloudJson;
        public long detectedAt;
        public int resolved;
    }

    public static class MigrationCheckpoint {
        public String uid;
        public String status;
        public String preMigrationBackupPath;
        public String localCountsJson;
        public String cloudCountsJson;
        public int uploadedCount;
        public int totalCount;
        public long startedAt;
        public long updatedAt;
        public long completedAt;
        public String lastError;
    }

    public AppDb(Context context) { super(context, DB_NAME, null, DB_VERSION); applicationContext = context.getApplicationContext(); }

    private void requestBackup() {
        try { BackupArchive.refreshAutoBackupSnapshot(applicationContext, this); } catch (Exception ignored) { }
        BackupWorkScheduler.enqueueAfterChange(applicationContext);
        try { FirestoreSyncWorker.enqueueAfterChange(applicationContext); } catch (Throwable ignored) { }
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE classes (id INTEGER PRIMARY KEY AUTOINCREMENT, day_of_week INTEGER NOT NULL DEFAULT 0, specific_date TEXT, subject TEXT NOT NULL, teacher TEXT, room TEXT, start_time TEXT NOT NULL, end_time TEXT NOT NULL, reminder INTEGER NOT NULL DEFAULT 15)");
        db.execSQL("CREATE TABLE attendance (date TEXT NOT NULL, class_id INTEGER NOT NULL, status INTEGER NOT NULL, note TEXT, PRIMARY KEY(date,class_id))");
        db.execSQL("CREATE TABLE holidays (date TEXT PRIMARY KEY, kind TEXT NOT NULL, note TEXT)");
        db.execSQL("CREATE TABLE cancelled (date TEXT NOT NULL, class_id INTEGER NOT NULL, PRIMARY KEY(date,class_id))");
        db.execSQL("CREATE TABLE notes (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, body TEXT NOT NULL, date TEXT, subject TEXT)");
        createSyncTables(db);
    }

    private void createSyncTables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS sync_meta (entity_type TEXT NOT NULL, local_key TEXT NOT NULL, sync_id TEXT NOT NULL, updated_at INTEGER NOT NULL, synced_at INTEGER NOT NULL DEFAULT 0, pending_upload INTEGER NOT NULL DEFAULT 1, deleted INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(entity_type, local_key))");
        db.execSQL("CREATE TABLE IF NOT EXISTS sync_conflicts (id INTEGER PRIMARY KEY AUTOINCREMENT, entity_type TEXT NOT NULL, sync_id TEXT NOT NULL, local_json TEXT NOT NULL, cloud_json TEXT NOT NULL, detected_at INTEGER NOT NULL, resolved INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE TABLE IF NOT EXISTS migration_checkpoints (uid TEXT PRIMARY KEY, status TEXT NOT NULL, pre_migration_backup_path TEXT, local_counts_json TEXT, cloud_counts_json TEXT, uploaded_count INTEGER NOT NULL DEFAULT 0, total_count INTEGER NOT NULL DEFAULT 0, started_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, completed_at INTEGER NOT NULL DEFAULT 0, last_error TEXT)");
    }

    /**
     * Strictly additive, non-destructive schema migration.
     * Existing v1 tables (classes, attendance, holidays, cancelled, notes) and records are NEVER dropped or cleared.
     */
    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            db.beginTransaction();
            try {
                createSyncTables(db);
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
        }
    }

    public long saveClass(ClassItem item) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("day_of_week", item.dayOfWeek);
        if (item.specificDate == null || item.specificDate.trim().isEmpty()) v.putNull("specific_date"); else v.put("specific_date", item.specificDate);
        v.put("subject", item.subject);
        v.put("teacher", item.teacher);
        v.put("room", item.room);
        v.put("start_time", item.startTime);
        v.put("end_time", item.endTime);
        v.put("reminder", item.reminderMinutes);
        if (item.id > 0) {
            db.update("classes", v, "id=?", new String[]{String.valueOf(item.id)});
            requestBackup();
            return item.id;
        }
        long id = db.insertOrThrow("classes", null, v);
        requestBackup();
        return id;
    }

    public void deleteClass(long id) {
        SQLiteDatabase db = getWritableDatabase();
        db.delete("classes", "id=?", new String[]{String.valueOf(id)});
        db.delete("attendance", "class_id=?", new String[]{String.valueOf(id)});
        db.delete("cancelled", "class_id=?", new String[]{String.valueOf(id)});
        requestBackup();
    }

    private ClassItem readClass(Cursor c) {
        ClassItem x = new ClassItem();
        x.id = c.getLong(c.getColumnIndexOrThrow("id"));
        x.dayOfWeek = c.getInt(c.getColumnIndexOrThrow("day_of_week"));
        x.specificDate = c.isNull(c.getColumnIndexOrThrow("specific_date")) ? null : c.getString(c.getColumnIndexOrThrow("specific_date"));
        x.subject = c.getString(c.getColumnIndexOrThrow("subject"));
        x.teacher = c.getString(c.getColumnIndexOrThrow("teacher"));
        x.room = c.getString(c.getColumnIndexOrThrow("room"));
        x.startTime = c.getString(c.getColumnIndexOrThrow("start_time"));
        x.endTime = c.getString(c.getColumnIndexOrThrow("end_time"));
        x.reminderMinutes = c.getInt(c.getColumnIndexOrThrow("reminder"));
        return x;
    }

    public ClassItem getClassById(long id) {
        try (Cursor c = getReadableDatabase().query("classes", null, "id=?", new String[]{String.valueOf(id)}, null, null, null)) {
            return c.moveToFirst() ? readClass(c) : null;
        }
    }

    public List<ClassItem> getClassesForDate(String date, int dayOfWeek) {
        List<ClassItem> result = new ArrayList<>();
        String sql = "SELECT * FROM classes WHERE specific_date=? OR (specific_date IS NULL AND day_of_week=?) ORDER BY start_time";
        try (Cursor c = getReadableDatabase().rawQuery(sql, new String[]{date, String.valueOf(dayOfWeek)})) {
            while (c.moveToNext()) result.add(readClass(c));
        }
        return result;
    }

    public List<ClassItem> getWeeklyClasses() {
        List<ClassItem> result = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("classes", null, "specific_date IS NULL", null, null, null, "day_of_week,start_time")) {
            while (c.moveToNext()) result.add(readClass(c));
        }
        return result;
    }

    public List<ClassItem> getAllClasses() {
        List<ClassItem> result = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("classes", null, null, null, null, null, "day_of_week,start_time")) {
            while (c.moveToNext()) result.add(readClass(c));
        }
        return result;
    }

    public void setStatus(String date, long classId, int status) {
        // Update only the status column so an existing class note is never overwritten.
        ContentValues v = new ContentValues();
        v.put("status", status);
        SQLiteDatabase db = getWritableDatabase();
        int changed = db.update("attendance", v, "date=? AND class_id=?", new String[]{date, String.valueOf(classId)});
        if (changed == 0) {
            ContentValues row = new ContentValues();
            row.put("date", date); row.put("class_id", classId); row.put("status", status);
            db.insertWithOnConflict("attendance", null, row, SQLiteDatabase.CONFLICT_REPLACE);
        }
        requestBackup();
    }

    public void clearStatus(String date, long classId) {
        // Status 0 means pending/unmarked; retaining the row keeps any saved note intact.
        ContentValues v = new ContentValues();
        v.put("status", 0);
        getWritableDatabase().update("attendance", v, "date=? AND class_id=?", new String[]{date, String.valueOf(classId)});
        requestBackup();
    }

    public int getStatus(String date, long classId) {
        try (Cursor c = getReadableDatabase().query("attendance", new String[]{"status"}, "date=? AND class_id=?", new String[]{date, String.valueOf(classId)}, null, null, null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    public void setAttendanceNote(String date, long classId, String note) {
        ContentValues v = new ContentValues(); v.put("date", date); v.put("class_id", classId); v.put("status", getStatus(date, classId)); v.put("note", note);
        getWritableDatabase().insertWithOnConflict("attendance", null, v, SQLiteDatabase.CONFLICT_REPLACE);
        requestBackup();
    }

    public String getAttendanceNote(String date, long classId) {
        try (Cursor c = getReadableDatabase().query("attendance", new String[]{"note"}, "date=? AND class_id=?", new String[]{date, String.valueOf(classId)}, null, null, null)) {
            return c.moveToFirst() && !c.isNull(0) ? c.getString(0) : "";
        }
    }

    public void setHoliday(String date, String kind, String note) {
        ContentValues v = new ContentValues(); v.put("date", date); v.put("kind", kind); v.put("note", note);
        getWritableDatabase().insertWithOnConflict("holidays", null, v, SQLiteDatabase.CONFLICT_REPLACE);
        requestBackup();
    }

    public String getHolidayKind(String date) {
        try (Cursor c = getReadableDatabase().query("holidays", new String[]{"kind"}, "date=?", new String[]{date}, null, null, null)) {
            return c.moveToFirst() ? c.getString(0) : null;
        }
    }

    public void clearHoliday(String date) { getWritableDatabase().delete("holidays", "date=?", new String[]{date}); requestBackup(); }

    public void cancelClassOnDate(String date, long classId) {
        ContentValues v = new ContentValues(); v.put("date", date); v.put("class_id", classId);
        getWritableDatabase().insertWithOnConflict("cancelled", null, v, SQLiteDatabase.CONFLICT_REPLACE);
        requestBackup();
    }

    public void restoreClassOnDate(String date, long classId) { getWritableDatabase().delete("cancelled", "date=? AND class_id=?", new String[]{date, String.valueOf(classId)}); requestBackup(); }

    public boolean isClassCancelled(String date, long classId) {
        try (Cursor c = getReadableDatabase().query("cancelled", new String[]{"class_id"}, "date=? AND class_id=?", new String[]{date, String.valueOf(classId)}, null, null, null)) { return c.moveToFirst(); }
    }

    public void addNote(String title, String body, String date, String subject) {
        ContentValues v = new ContentValues(); v.put("title", title); v.put("body", body); v.put("date", date); v.put("subject", subject);
        getWritableDatabase().insert("notes", null, v);
    }

    public List<NoteItem> getNotes() {
        List<NoteItem> result = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("notes", null, null, null, null, null, "date DESC,id DESC")) {
            while (c.moveToNext()) {
                NoteItem n = new NoteItem(); n.id = c.getLong(c.getColumnIndexOrThrow("id")); n.title = c.getString(c.getColumnIndexOrThrow("title"));
                n.body = c.getString(c.getColumnIndexOrThrow("body")); n.date = c.getString(c.getColumnIndexOrThrow("date")); n.subject = c.getString(c.getColumnIndexOrThrow("subject")); result.add(n);
            }
        }
        return result;
    }

    public void deleteNote(long id) { getWritableDatabase().delete("notes", "id=?", new String[]{String.valueOf(id)}); }

    public List<SubjectStats> getSubjectAttendance() {
        List<SubjectStats> result = new ArrayList<>();
        String sql = "SELECT c.subject, " +
                "SUM(CASE WHEN a.status=1 THEN 1 ELSE 0 END), " +
                "SUM(CASE WHEN a.status=2 THEN 1 ELSE 0 END), " +
                "SUM(CASE WHEN a.status=3 THEN 1 ELSE 0 END) " +
                "FROM attendance a INNER JOIN classes c ON c.id=a.class_id " +
                "GROUP BY c.subject ORDER BY c.subject COLLATE NOCASE";
        try (Cursor c = getReadableDatabase().rawQuery(sql, null)) {
            while (c.moveToNext()) {
                SubjectStats item = new SubjectStats();
                item.subject = c.getString(0);
                item.attended = c.getInt(1);
                item.missed = c.getInt(2);
                item.off = c.getInt(3);
                result.add(item);
            }
        }
        return result;
    }

    public int[] getAttendanceCounts() {
        int[] counts = new int[3];
        try (Cursor c = getReadableDatabase().rawQuery("SELECT status,COUNT(*) FROM attendance GROUP BY status", null)) {
            while (c.moveToNext()) { int s = c.getInt(0); int n = c.getInt(1); if (s >= 1 && s <= 3) counts[s - 1] = n; }
        }
        return counts;
    }

    public boolean hasAnyBackupData() {
        SQLiteDatabase sql = getReadableDatabase();
        try (Cursor c = sql.rawQuery("SELECT (SELECT COUNT(*) FROM classes)+(SELECT COUNT(*) FROM attendance)+(SELECT COUNT(*) FROM holidays)+(SELECT COUNT(*) FROM cancelled)", null)) {
            return c.moveToFirst() && c.getLong(0) > 0;
        }
    }

    /** Export only the user-selected backup groups; Notes are deliberately excluded. */
    public JSONObject exportBackupSnapshot() throws JSONException {
        SQLiteDatabase sql = getWritableDatabase();
        JSONObject snapshot = new JSONObject();
        sql.beginTransactionNonExclusive();
        try {
            snapshot.put("schemaVersion", DB_VERSION);
            snapshot.put("classes", exportRows(sql, "classes", new String[]{"id","day_of_week","specific_date","subject","teacher","room","start_time","end_time","reminder"}));
            snapshot.put("attendance", exportRows(sql, "attendance", new String[]{"date","class_id","status","note"}));
            snapshot.put("holidays", exportRows(sql, "holidays", new String[]{"date","kind","note"}));
            snapshot.put("cancelled", exportRows(sql, "cancelled", new String[]{"date","class_id"}));
            sql.setTransactionSuccessful();
        } finally { sql.endTransaction(); }
        return snapshot;
    }

    private JSONArray exportRows(SQLiteDatabase sql, String table, String[] columns) throws JSONException {
        JSONArray rows = new JSONArray();
        try (Cursor cursor = sql.query(table, columns, null, null, null, null, null)) {
            while (cursor.moveToNext()) {
                JSONObject row = new JSONObject();
                for (int i = 0; i < columns.length; i++) {
                    if (cursor.isNull(i)) row.put(columns[i], JSONObject.NULL);
                    else {
                        switch (cursor.getType(i)) {
                            case Cursor.FIELD_TYPE_INTEGER: row.put(columns[i], cursor.getLong(i)); break;
                            case Cursor.FIELD_TYPE_FLOAT: row.put(columns[i], cursor.getDouble(i)); break;
                            case Cursor.FIELD_TYPE_BLOB: throw new JSONException("Unexpected binary data in backup table " + table);
                            default: row.put(columns[i], cursor.getString(i)); break;
                        }
                    }
                }
                rows.put(row);
            }
        }
        return rows;
    }

    /** Validate a backup without changing the current database. Accepts v1 (2.4.0) and v2 (2.5.0) snapshots. */
    public void validateBackupSnapshot(JSONObject snapshot) throws JSONException {
        int schemaVersion = snapshot == null ? -1 : snapshot.optInt("schemaVersion", -1);
        if (schemaVersion < 1 || schemaVersion > DB_VERSION) throw new JSONException("This backup uses an unsupported database version.");
        JSONArray classes = requiredArray(snapshot, "classes");
        JSONArray attendance = requiredArray(snapshot, "attendance");
        JSONArray holidays = requiredArray(snapshot, "holidays");
        JSONArray cancelled = requiredArray(snapshot, "cancelled");
        java.util.HashSet<Long> classIds = new java.util.HashSet<>();
        for (int i = 0; i < classes.length(); i++) {
            JSONObject row = requiredObject(classes, i, "class");
            long id = requiredLong(row, "id");
            int day = row.optInt("day_of_week", -1);
            String specificDate = nullableString(row, "specific_date");
            String subject = requiredString(row, "subject");
            String start = requiredString(row, "start_time");
            String end = requiredString(row, "end_time");
            if (id <= 0 || !classIds.add(id)) throw new JSONException("Backup contains duplicate or invalid class IDs.");
            if (day < 0 || day > 7 || (specificDate == null && day == 0) || (specificDate != null && !isIsoDate(specificDate))) throw new JSONException("Backup contains an invalid class day/date.");
            if (subject.trim().isEmpty() || !isClockTime(start) || !isClockTime(end) || start.compareTo(end) >= 0) throw new JSONException("Backup contains an invalid class subject or time.");
            int reminder = row.optInt("reminder", 15);
            if (reminder < 0 || reminder > 180) throw new JSONException("Backup contains an invalid reminder value.");
        }
        java.util.HashSet<String> attendanceKeys = new java.util.HashSet<>();
        for (int i = 0; i < attendance.length(); i++) {
            JSONObject row = requiredObject(attendance, i, "attendance record");
            String date = requiredString(row, "date");
            long classId = requiredLong(row, "class_id");
            int status = row.optInt("status", -1);
            if (!isIsoDate(date) || !classIds.contains(classId) || status < 0 || status > 3) throw new JSONException("Backup contains an invalid attendance record.");
            if (!attendanceKeys.add(date + "#" + classId)) throw new JSONException("Backup contains duplicate attendance records.");
        }
        java.util.HashSet<String> holidayDates = new java.util.HashSet<>();
        for (int i = 0; i < holidays.length(); i++) {
            JSONObject row = requiredObject(holidays, i, "holiday");
            String date = requiredString(row, "date");
            String kind = requiredString(row, "kind");
            if (!isIsoDate(date) || kind.trim().isEmpty() || !holidayDates.add(date)) throw new JSONException("Backup contains an invalid holiday record.");
        }
        java.util.HashSet<String> cancelledKeys = new java.util.HashSet<>();
        for (int i = 0; i < cancelled.length(); i++) {
            JSONObject row = requiredObject(cancelled, i, "cancelled class");
            String date = requiredString(row, "date");
            long classId = requiredLong(row, "class_id");
            if (!isIsoDate(date) || !classIds.contains(classId) || !cancelledKeys.add(date + "#" + classId)) throw new JSONException("Backup contains an invalid cancelled-class record.");
        }
    }

    /** Restore the selected tables atomically. Existing Notes are not modified. */
    public void restoreBackupSnapshot(JSONObject snapshot) throws JSONException {
        restoreBackupSnapshotInternal(snapshot, true);
    }

    /** Internal rollback/restore path; caller refreshes backup only after all related state commits. */
    void restoreBackupSnapshotSilently(JSONObject snapshot) throws JSONException {
        restoreBackupSnapshotInternal(snapshot, false);
    }

    private void restoreBackupSnapshotInternal(JSONObject snapshot, boolean scheduleBackup) throws JSONException {
        validateBackupSnapshot(snapshot);
        SQLiteDatabase sql = getWritableDatabase();
        sql.beginTransaction();
        try {
            sql.delete("attendance", null, null);
            sql.delete("cancelled", null, null);
            sql.delete("holidays", null, null);
            sql.delete("classes", null, null);
            insertBackupRows(sql, "classes", requiredArray(snapshot, "classes"), new String[]{"id","day_of_week","specific_date","subject","teacher","room","start_time","end_time","reminder"});
            insertBackupRows(sql, "attendance", requiredArray(snapshot, "attendance"), new String[]{"date","class_id","status","note"});
            insertBackupRows(sql, "holidays", requiredArray(snapshot, "holidays"), new String[]{"date","kind","note"});
            insertBackupRows(sql, "cancelled", requiredArray(snapshot, "cancelled"), new String[]{"date","class_id"});
            try (Cursor integrity = sql.rawQuery("PRAGMA integrity_check", null)) {
                if (!integrity.moveToFirst() || !"ok".equalsIgnoreCase(integrity.getString(0))) throw new JSONException("Restored database failed its integrity check.");
            }
            sql.setTransactionSuccessful();
        } catch (RuntimeException e) {
            throw new JSONException("Could not restore backup database: " + e.getMessage());
        } finally { sql.endTransaction(); }
        if (scheduleBackup) requestBackup();
    }

    private void insertBackupRows(SQLiteDatabase sql, String table, JSONArray rows, String[] columns) throws JSONException {
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = requiredObject(rows, i, table + " row");
            ContentValues values = new ContentValues();
            for (String column : columns) {
                if (!row.has(column) || row.isNull(column)) values.putNull(column);
                else if (row.opt(column) instanceof Number) values.put(column, row.optLong(column));
                else values.put(column, row.optString(column));
            }
            sql.insertOrThrow(table, null, values);
        }
    }

    private static JSONArray requiredArray(JSONObject object, String name) throws JSONException {
        JSONArray array = object.optJSONArray(name);
        if (array == null || array.length() > 50000) throw new JSONException("Backup is missing a valid " + name + " list.");
        return array;
    }
    private static JSONObject requiredObject(JSONArray array, int index, String label) throws JSONException {
        JSONObject row = array.optJSONObject(index);
        if (row == null) throw new JSONException("Backup contains an invalid " + label + ".");
        return row;
    }
    private static long requiredLong(JSONObject object, String key) throws JSONException {
        Object value = object.opt(key);
        if (!(value instanceof Number)) throw new JSONException("Backup field " + key + " is invalid.");
        return ((Number) value).longValue();
    }
    private static String requiredString(JSONObject object, String key) throws JSONException {
        Object value = object.opt(key);
        if (!(value instanceof String)) throw new JSONException("Backup field " + key + " is invalid.");
        return (String) value;
    }
    private static String nullableString(JSONObject object, String key) throws JSONException {
        Object value = object.opt(key);
        if (value == null || value == JSONObject.NULL) return null;
        if (!(value instanceof String)) throw new JSONException("Backup field " + key + " is invalid.");
        return (String) value;
    }
    private static boolean isIsoDate(String value) { return value != null && value.matches("\\d{4}-\\d{2}-\\d{2}"); }
    private static boolean isClockTime(String value) { return value != null && value.matches("(?:[01]\\d|2[0-3]):[0-5]\\d"); }

    // --- v2.5.0 Additive Offline-First Sync & Migration Helpers ---

    public List<AttendanceRow> getAllAttendanceRows() {
        List<AttendanceRow> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("attendance", new String[]{"date", "class_id", "status", "note"}, null, null, null, null, "date,class_id")) {
            while (c.moveToNext()) {
                AttendanceRow row = new AttendanceRow();
                row.date = c.getString(0);
                row.classId = c.getLong(1);
                row.status = c.getInt(2);
                row.note = c.isNull(3) ? "" : c.getString(3);
                list.add(row);
            }
        }
        return list;
    }

    public List<HolidayRow> getAllHolidays() {
        List<HolidayRow> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("holidays", new String[]{"date", "kind", "note"}, null, null, null, null, "date")) {
            while (c.moveToNext()) {
                HolidayRow row = new HolidayRow();
                row.date = c.getString(0);
                row.kind = c.getString(1);
                row.note = c.isNull(2) ? "" : c.getString(2);
                list.add(row);
            }
        }
        return list;
    }

    public List<CancelledRow> getAllCancelledRows() {
        List<CancelledRow> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("cancelled", new String[]{"date", "class_id"}, null, null, null, null, "date,class_id")) {
            while (c.moveToNext()) {
                CancelledRow row = new CancelledRow();
                row.date = c.getString(0);
                row.classId = c.getLong(1);
                list.add(row);
            }
        }
        return list;
    }

    public void ensureAllSyncIds() {
        for (ClassItem item : getAllClasses()) {
            getOrCreateSyncId("routine", String.valueOf(item.id));
        }
        for (AttendanceRow row : getAllAttendanceRows()) {
            getOrCreateSyncId("attendance", row.date + "#" + row.classId);
        }
        for (HolidayRow h : getAllHolidays()) {
            getOrCreateSyncId("holiday", h.date);
        }
        for (CancelledRow c : getAllCancelledRows()) {
            getOrCreateSyncId("cancelled", c.date + "#" + c.classId);
        }
    }

    public String getOrCreateSyncId(String entityType, String localKey) {
        SQLiteDatabase sql = getWritableDatabase();
        try (Cursor c = sql.query("sync_meta", new String[]{"sync_id"}, "entity_type=? AND local_key=?", new String[]{entityType, localKey}, null, null, null)) {
            if (c.moveToFirst()) return c.getString(0);
        }
        String sanitized = localKey.replaceAll("[^a-zA-Z0-9_\\-]", "_");
        String syncId = ("routine".equals(entityType) ? "cls_" : entityType + "_") + sanitized;
        if (syncId.length() > 120) syncId = syncId.substring(0, 120);
        ContentValues cv = new ContentValues();
        cv.put("entity_type", entityType);
        cv.put("local_key", localKey);
        cv.put("sync_id", syncId);
        cv.put("updated_at", System.currentTimeMillis());
        cv.put("synced_at", 0L);
        cv.put("pending_upload", 1);
        cv.put("deleted", 0);
        sql.insertWithOnConflict("sync_meta", null, cv, SQLiteDatabase.CONFLICT_IGNORE);
        return syncId;
    }

    public void markSynced(String entityType, String localKey, long syncedAtMs) {
        SQLiteDatabase sql = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("synced_at", syncedAtMs);
        cv.put("pending_upload", 0);
        sql.update("sync_meta", cv, "entity_type=? AND local_key=?", new String[]{entityType, localKey});
    }

    public int getPendingUploadCount() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM sync_meta WHERE pending_upload=1", null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    public long saveClassFromSync(ClassItem item, String syncId, long syncedAtMs) {
        SQLiteDatabase sql = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("day_of_week", item.dayOfWeek);
        if (item.specificDate == null || item.specificDate.trim().isEmpty()) v.putNull("specific_date"); else v.put("specific_date", item.specificDate);
        v.put("subject", item.subject);
        v.put("teacher", item.teacher);
        v.put("room", item.room);
        v.put("start_time", item.startTime);
        v.put("end_time", item.endTime);
        v.put("reminder", item.reminderMinutes);
        long id = sql.insertOrThrow("classes", null, v);
        ContentValues meta = new ContentValues();
        meta.put("entity_type", "routine");
        meta.put("local_key", String.valueOf(id));
        meta.put("sync_id", syncId);
        meta.put("updated_at", syncedAtMs);
        meta.put("synced_at", syncedAtMs);
        meta.put("pending_upload", 0);
        meta.put("deleted", 0);
        sql.insertWithOnConflict("sync_meta", null, meta, SQLiteDatabase.CONFLICT_REPLACE);
        return id;
    }

    public void saveAttendanceFromSync(String date, long classId, int status, String note, String syncId, long syncedAtMs) {
        SQLiteDatabase sql = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("date", date);
        v.put("class_id", classId);
        v.put("status", status);
        v.put("note", note == null ? "" : note);
        sql.insertWithOnConflict("attendance", null, v, SQLiteDatabase.CONFLICT_REPLACE);
        ContentValues meta = new ContentValues();
        meta.put("entity_type", "attendance");
        meta.put("local_key", date + "#" + classId);
        meta.put("sync_id", syncId);
        meta.put("updated_at", syncedAtMs);
        meta.put("synced_at", syncedAtMs);
        meta.put("pending_upload", 0);
        meta.put("deleted", 0);
        sql.insertWithOnConflict("sync_meta", null, meta, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public void saveHolidayFromSync(String date, String kind, String note, long syncedAtMs) {
        SQLiteDatabase sql = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("date", date);
        v.put("kind", kind);
        v.put("note", note == null ? "" : note);
        sql.insertWithOnConflict("holidays", null, v, SQLiteDatabase.CONFLICT_REPLACE);
        ContentValues meta = new ContentValues();
        meta.put("entity_type", "holiday");
        meta.put("local_key", date);
        meta.put("sync_id", date);
        meta.put("updated_at", syncedAtMs);
        meta.put("synced_at", syncedAtMs);
        meta.put("pending_upload", 0);
        meta.put("deleted", 0);
        sql.insertWithOnConflict("sync_meta", null, meta, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public void saveCancelledFromSync(String date, long classId, String syncId, long syncedAtMs) {
        SQLiteDatabase sql = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("date", date);
        v.put("class_id", classId);
        sql.insertWithOnConflict("cancelled", null, v, SQLiteDatabase.CONFLICT_REPLACE);
        ContentValues meta = new ContentValues();
        meta.put("entity_type", "cancelled");
        meta.put("local_key", date + "#" + classId);
        meta.put("sync_id", syncId);
        meta.put("updated_at", syncedAtMs);
        meta.put("synced_at", syncedAtMs);
        meta.put("pending_upload", 0);
        meta.put("deleted", 0);
        sql.insertWithOnConflict("sync_meta", null, meta, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public void recordSyncConflict(String entityType, String syncId, String localJson, String cloudJson) {
        SQLiteDatabase sql = getWritableDatabase();
        try (Cursor c = sql.query("sync_conflicts", new String[]{"id"}, "entity_type=? AND sync_id=? AND resolved=0", new String[]{entityType, syncId}, null, null, null)) {
            if (c.moveToFirst()) return;
        }
        ContentValues cv = new ContentValues();
        cv.put("entity_type", entityType);
        cv.put("sync_id", syncId);
        cv.put("local_json", localJson);
        cv.put("cloud_json", cloudJson);
        cv.put("detected_at", System.currentTimeMillis());
        cv.put("resolved", 0);
        sql.insert("sync_conflicts", null, cv);
    }

    public List<SyncConflictItem> getPendingConflicts() {
        List<SyncConflictItem> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("sync_conflicts",
                new String[]{"id", "entity_type", "sync_id", "local_json", "cloud_json", "detected_at", "resolved"},
                "resolved=0", null, null, null, "detected_at DESC")) {
            while (c.moveToNext()) {
                SyncConflictItem item = new SyncConflictItem();
                item.id = c.getLong(0);
                item.entityType = c.getString(1);
                item.syncId = c.getString(2);
                item.localJson = c.getString(3);
                item.cloudJson = c.getString(4);
                item.detectedAt = c.getLong(5);
                item.resolved = c.getInt(6);
                list.add(item);
            }
        }
        return list;
    }

    public void resolveSyncConflict(long conflictId) {
        ContentValues cv = new ContentValues();
        cv.put("resolved", 1);
        getWritableDatabase().update("sync_conflicts", cv, "id=?", new String[]{String.valueOf(conflictId)});
    }

    public void saveMigrationCheckpoint(
            String uid, String status, String preMigrationBackupPath,
            String localCountsJson, String cloudCountsJson,
            int uploadedCount, int totalCount, String lastError) {
        SQLiteDatabase sql = getWritableDatabase();
        long now = System.currentTimeMillis();
        MigrationCheckpoint existing = getMigrationCheckpoint(uid);
        ContentValues cv = new ContentValues();
        cv.put("uid", uid);
        cv.put("status", status);
        cv.put("pre_migration_backup_path", preMigrationBackupPath);
        cv.put("local_counts_json", localCountsJson);
        cv.put("cloud_counts_json", cloudCountsJson);
        cv.put("uploaded_count", uploadedCount);
        cv.put("total_count", totalCount);
        cv.put("started_at", existing == null ? now : existing.startedAt);
        cv.put("updated_at", now);
        cv.put("completed_at", "VERIFIED_COMPLETE".equals(status) ? now : (existing == null ? 0L : existing.completedAt));
        cv.put("last_error", lastError == null ? "" : lastError);
        sql.insertWithOnConflict("migration_checkpoints", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public MigrationCheckpoint getMigrationCheckpoint(String uid) {
        if (uid == null || uid.trim().isEmpty()) return null;
        try (Cursor c = getReadableDatabase().query("migration_checkpoints",
                new String[]{"uid", "status", "pre_migration_backup_path", "local_counts_json", "cloud_counts_json",
                        "uploaded_count", "total_count", "started_at", "updated_at", "completed_at", "last_error"},
                "uid=?", new String[]{uid}, null, null, null)) {
            if (!c.moveToFirst()) return null;
            MigrationCheckpoint cp = new MigrationCheckpoint();
            cp.uid = c.getString(0);
            cp.status = c.getString(1);
            cp.preMigrationBackupPath = c.getString(2);
            cp.localCountsJson = c.getString(3);
            cp.cloudCountsJson = c.getString(4);
            cp.uploadedCount = c.getInt(5);
            cp.totalCount = c.getInt(6);
            cp.startedAt = c.getLong(7);
            cp.updatedAt = c.getLong(8);
            cp.completedAt = c.getLong(9);
            cp.lastError = c.getString(10);
            return cp;
        }
    }
}

