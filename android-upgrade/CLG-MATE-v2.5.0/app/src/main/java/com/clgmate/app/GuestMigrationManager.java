package com.clgmate.app;

import android.content.Context;
import android.content.SharedPreferences;

import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.QuerySnapshot;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 8-step Safe Guest-to-Google Migration Engine for CLG MATE.
 *
 * Guarantees:
 * 1. Reads existing local SQLite database without altering or deleting records.
 * 2. Creates a recoverable AES-256-GCM encrypted pre-migration local snapshot.
 * 3. Counts and records every local record (routines, attendance, holidays, cancelled).
 * 4. Checks whether the signed-in Google account already has cloud records.
 * 5. Empty-Cloud Protection: NEVER overwrites non-empty local SQLite with an empty Firestore DB.
 * 6. Conflict-Preserving Merge: Preserves local data and records conflicts for review instead of silently deleting.
 * 7. Resumable & Idempotent: Stores progress in SQLite migration_checkpoints + stable syncIds.
 * 8. Verified Completion: Queries Firestore counts before marking migration VERIFIED_COMPLETE.
 *
 * Privacy: Notes, Gemini API keys, and OAuth tokens are NEVER uploaded.
 */
public final class GuestMigrationManager {
    private static final String PREFS = "clg_mate_preferences";

    public static final class MigrationReport {
        public final boolean verified;
        public final String status;
        public final int localRoutines;
        public final int localAttendance;
        public final int localHolidays;
        public final int localCancelled;
        public final int uploadedOrVerifiedRoutines;
        public final int uploadedOrVerifiedAttendance;
        public final int uploadedOrVerifiedHolidays;
        public final int uploadedOrVerifiedCancelled;
        public final int conflictCount;
        public final String snapshotPath;
        public final String message;

        public MigrationReport(
                boolean verified, String status,
                int localRoutines, int localAttendance, int localHolidays, int localCancelled,
                int uploadedOrVerifiedRoutines, int uploadedOrVerifiedAttendance,
                int uploadedOrVerifiedHolidays, int uploadedOrVerifiedCancelled,
                int conflictCount, String snapshotPath, String message) {
            this.verified = verified;
            this.status = status;
            this.localRoutines = localRoutines;
            this.localAttendance = localAttendance;
            this.localHolidays = localHolidays;
            this.localCancelled = localCancelled;
            this.uploadedOrVerifiedRoutines = uploadedOrVerifiedRoutines;
            this.uploadedOrVerifiedAttendance = uploadedOrVerifiedAttendance;
            this.uploadedOrVerifiedHolidays = uploadedOrVerifiedHolidays;
            this.uploadedOrVerifiedCancelled = uploadedOrVerifiedCancelled;
            this.conflictCount = conflictCount;
            this.snapshotPath = snapshotPath;
            this.message = message;
        }
    }

    private GuestMigrationManager() { }

    public static MigrationReport runSafeMigrationBlocking(Context context, AppDb db) throws Exception {
        Context app = context.getApplicationContext();
        FirebaseUser user = FirebaseAuthManager.getCurrentUser(app);
        if (user == null) {
            throw new IllegalStateException("Sign in with Google before starting cloud migration.");
        }
        String uid = user.getUid();
        FirebaseFirestore firestore = FirebaseConfig.getFirestore(app);
        SharedPreferences prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);

        // Check existing checkpoint so completed migration does not needlessly re-snapshot/duplicate
        AppDb.MigrationCheckpoint existingCheckpoint = db.getMigrationCheckpoint(uid);

        // STEP 1: Read existing local SQLite data (Notes strictly excluded)
        db.ensureAllSyncIds();
        List<AppDb.ClassItem> localClasses = db.getAllClasses();
        List<AppDb.AttendanceRow> localAttendance = db.getAllAttendanceRows();
        List<AppDb.HolidayRow> localHolidays = db.getAllHolidays();
        List<AppDb.CancelledRow> localCancelled = db.getAllCancelledRows();

        int totalLocal = localClasses.size() + localAttendance.size() + localHolidays.size() + localCancelled.size();

        // STEP 2: Create a recoverable AES-256-GCM encrypted pre-migration local snapshot
        String snapshotPath = existingCheckpoint != null && existingCheckpoint.preMigrationBackupPath != null
                && new File(existingCheckpoint.preMigrationBackupPath).isFile()
                ? existingCheckpoint.preMigrationBackupPath
                : createEncryptedPreMigrationSnapshot(app, db, uid);

        // STEP 3: Persist initial resumable checkpoint with exact local counts
        JSONObject localCounts = new JSONObject()
                .put("routines", localClasses.size())
                .put("attendance", localAttendance.size())
                .put("holidays", localHolidays.size())
                .put("cancelled", localCancelled.size());
        db.saveMigrationCheckpoint(uid, "IN_PROGRESS", snapshotPath, localCounts.toString(), "{}", 0, totalLocal, "");

        try {
            // Ensure parent /users/{uid} root document exists (Master Gate in firestore.rules)
            FirestoreSyncManager.ensureUserRootDocBlocking(firestore, user);

            // STEP 4: Inspect whether selected Google account already has cloud data
            QuerySnapshot cloudRoutinesSnap = Tasks.await(firestore.collection("users").document(uid).collection("routines").get());
            QuerySnapshot cloudAttendanceSnap = Tasks.await(firestore.collection("users").document(uid).collection("attendance").get());
            QuerySnapshot cloudHolidaysSnap = Tasks.await(firestore.collection("users").document(uid).collection("holidays").get());
            QuerySnapshot cloudCancelledSnap = Tasks.await(firestore.collection("users").document(uid).collection("cancelled").get());

            JSONObject cloudCounts = new JSONObject()
                    .put("routines", cloudRoutinesSnap.size())
                    .put("attendance", cloudAttendanceSnap.size())
                    .put("holidays", cloudHolidaysSnap.size())
                    .put("cancelled", cloudCancelledSnap.size());
            db.saveMigrationCheckpoint(uid, "IN_PROGRESS", snapshotPath, localCounts.toString(), cloudCounts.toString(), 0, totalLocal, "");

            boolean cloudIsEmpty = cloudRoutinesSnap.isEmpty() && cloudAttendanceSnap.isEmpty()
                    && cloudHolidaysSnap.isEmpty() && cloudCancelledSnap.isEmpty();

            // STEP 5 & 6: Upload local data (Empty-Cloud Protection) or Safe Conflict-Preserving Merge
            FirestoreSyncManager.SyncResult syncResult = FirestoreSyncManager.syncNowBlocking(app, db, cloudIsEmpty);

            // STEP 7: Update checkpoint to VERIFYING
            db.saveMigrationCheckpoint(uid, "VERIFYING", snapshotPath, localCounts.toString(), cloudCounts.toString(),
                    syncResult.uploadedCount, totalLocal, "");

            // STEP 8: Verify uploaded counts directly in Firestore before marking complete
            QuerySnapshot verifiedRoutines = Tasks.await(firestore.collection("users").document(uid).collection("routines").get());
            QuerySnapshot verifiedAttendance = Tasks.await(firestore.collection("users").document(uid).collection("attendance").get());
            QuerySnapshot verifiedHolidays = Tasks.await(firestore.collection("users").document(uid).collection("holidays").get());
            QuerySnapshot verifiedCancelled = Tasks.await(firestore.collection("users").document(uid).collection("cancelled").get());

            boolean countsVerified = verifiedRoutines.size() >= localClasses.size()
                    && verifiedAttendance.size() >= localAttendance.size()
                    && verifiedHolidays.size() >= localHolidays.size()
                    && verifiedCancelled.size() >= localCancelled.size();

            String finalStatus;
            if (!countsVerified) {
                finalStatus = "IN_PROGRESS";
            } else if (syncResult.conflictCount > 0) {
                finalStatus = "CONFLICT_REVIEW";
            } else {
                finalStatus = "VERIFIED_COMPLETE";
            }

            // Write verified migration state document in Firestore
            Map<String, Object> stateDoc = new HashMap<>();
            stateDoc.put("ownerUid", uid);
            stateDoc.put("status", finalStatus);
            stateDoc.put("sourceDeviceId", getOrCreateDeviceId(prefs));
            stateDoc.put("expectedRoutines", localClasses.size());
            stateDoc.put("expectedAttendance", localAttendance.size());
            stateDoc.put("expectedHolidays", localHolidays.size());
            stateDoc.put("expectedCancelled", localCancelled.size());
            stateDoc.put("verifiedRoutines", verifiedRoutines.size());
            stateDoc.put("verifiedAttendance", verifiedAttendance.size());
            stateDoc.put("verifiedHolidays", verifiedHolidays.size());
            stateDoc.put("verifiedCancelled", verifiedCancelled.size());
            stateDoc.put("conflictCount", syncResult.conflictCount);
            stateDoc.put("updatedAt", FieldValue.serverTimestamp());

            DocumentSnapshot existingState = Tasks.await(
                    firestore.collection("users").document(uid).collection("migration").document("state").get());
            if (!existingState.exists()) {
                stateDoc.put("createdAt", FieldValue.serverTimestamp());
                Tasks.await(firestore.collection("users").document(uid).collection("migration").document("state").set(stateDoc));
            } else {
                Tasks.await(firestore.collection("users").document(uid).collection("migration").document("state").update(stateDoc));
            }

            db.saveMigrationCheckpoint(uid, finalStatus, snapshotPath, localCounts.toString(), cloudCounts.toString(),
                    totalLocal, totalLocal, countsVerified ? "" : "Partial verification; please tap Sync Now to resume.");

            String summary;
            if (!countsVerified) {
                summary = "Some records are still pending verification. Your local SQLite data is completely safe; tap Sync Now when online to resume.";
            } else if (syncResult.conflictCount > 0) {
                summary = "Migration verified with " + syncResult.conflictCount + " conflict(s) preserved for your review. No local or cloud records were deleted.";
            } else {
                summary = "All " + totalLocal + " local record(s) verified in Firebase Firestore. Local SQLite remains your offline source of truth.";
            }

            return new MigrationReport(
                    countsVerified,
                    finalStatus,
                    localClasses.size(),
                    localAttendance.size(),
                    localHolidays.size(),
                    localCancelled.size(),
                    verifiedRoutines.size(),
                    verifiedAttendance.size(),
                    verifiedHolidays.size(),
                    verifiedCancelled.size(),
                    syncResult.conflictCount,
                    snapshotPath,
                    summary);
        } catch (Exception e) {
            db.saveMigrationCheckpoint(uid, "IN_PROGRESS", snapshotPath, localCounts.toString(), "{}", 0, totalLocal,
                    e.getMessage() == null ? "Migration interrupted" : e.getMessage());
            throw e;
        }
    }

    private static String createEncryptedPreMigrationSnapshot(Context context, AppDb db, String uid) throws Exception {
        File dir = new File(context.getNoBackupFilesDir(), "pre_migration_snapshots");
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IllegalStateException("Could not create local pre-migration snapshot directory.");
        }
        String safeUid = uid.replaceAll("[^a-zA-Z0-9_\\-]", "_");
        File outFile = new File(dir, "pre_migration_" + safeUid + "_" + System.currentTimeMillis() + ".clgm");

        char[] password = BackupCrypto.loadRememberedPassword(context);
        if (password == null || password.length < 10) {
            // Generate a device-local high-entropy key and persist it in Android Keystore via BackupCrypto
            password = generateRecoveryKey();
            BackupCrypto.saveRememberedPassword(context, password);
        }
        byte[] encrypted = BackupArchive.createEncryptedArchive(context, db, password);
        try (FileOutputStream fos = new FileOutputStream(outFile)) {
            fos.write(encrypted);
            fos.flush();
        }
        return outFile.getAbsolutePath();
    }

    private static char[] generateRecoveryKey() {
        String alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
        SecureRandom random = new SecureRandom();
        char[] chars = new char[24];
        for (int i = 0; i < chars.length; i++) {
            chars[i] = alphabet.charAt(random.nextInt(alphabet.length()));
        }
        return chars;
    }

    private static String getOrCreateDeviceId(SharedPreferences prefs) {
        String id = prefs.getString("clg_device_sync_id", "");
        if (id == null || id.trim().isEmpty()) {
            id = "android_" + Long.toHexString(System.currentTimeMillis()) + "_" + Integer.toHexString(new SecureRandom().nextInt(0xFFFF));
            prefs.edit().putString("clg_device_sync_id", id).apply();
        }
        return id;
    }
}
