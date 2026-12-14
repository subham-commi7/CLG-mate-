package com.clgmate.app;

import android.content.Context;

import com.google.android.gms.auth.api.identity.AuthorizationRequest;
import com.google.android.gms.auth.api.identity.AuthorizationResult;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.common.api.Scope;
import com.google.android.gms.tasks.Tasks;

import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import java.io.File;
import java.util.Collections;
import java.util.concurrent.TimeUnit;

/** Background Drive backup. It never persists OAuth access or refresh tokens. */
public class DriveBackupWorker extends Worker {
    static final String KEY_MANUAL = "manual_backup";
    static final String DRIVE_SCOPE = "https://www.googleapis.com/auth/drive.appdata";
    public DriveBackupWorker(@NonNull Context context, @NonNull WorkerParameters params) { super(context, params); }

    @NonNull @Override public Result doWork() {
        synchronized (BackupArchive.CLOUD_DATA_LOCK) { return performBackup(); }
    }

    private Result performBackup() {
        Context context = getApplicationContext();
        if (isStopped()) return Result.failure();
        android.content.SharedPreferences preferences = context.getSharedPreferences("clg_mate_preferences", Context.MODE_PRIVATE);
        boolean manual = getInputData().getBoolean(KEY_MANUAL, false);
        if (!BackupCrypto.hasStoredPassword(context) || !preferences.getBoolean("drive_backup_enabled", false)) return Result.failure();
        if (!manual && !preferences.getBoolean("drive_backup_auto", true)) return Result.failure();
        File archive = null;
        try {
            AuthorizationRequest request = AuthorizationRequest.builder()
                    .setRequestedScopes(Collections.singletonList(new Scope(DRIVE_SCOPE)))
                    .build();
            AuthorizationResult authorization = Tasks.await(Identity.getAuthorizationClient(context).authorize(request), 35, TimeUnit.SECONDS);
            if (authorization == null || authorization.hasResolution() || authorization.getAccessToken() == null || authorization.getAccessToken().isEmpty()) {
                setStatus(context, "REAUTHORIZE", "Open Cloud Backup settings and reconnect Google Drive.");
                return Result.failure();
            }
            AppDb db = new AppDb(context);
            try { archive = BackupArchive.createEncryptedArchive(context, db); }
            finally { db.close(); }
            if (isStopped() || (!manual && !preferences.getBoolean("drive_backup_auto", true))) return Result.failure();
            String name = DriveCloudClient.uploadLatest(authorization.getAccessToken(), archive);
            context.getSharedPreferences("clg_mate_preferences", Context.MODE_PRIVATE).edit()
                    .putLong("drive_backup_last_success", System.currentTimeMillis())
                    .putString("drive_backup_last_file", name)
                    .putString("drive_backup_status", "OK")
                    .putString("drive_backup_message", "Backup completed successfully.")
                    .commit();
            return Result.success();
        } catch (Exception e) {
            int status = e instanceof DriveCloudClient.DriveApiException ? ((DriveCloudClient.DriveApiException) e).statusCode : 0;
            if (status == 401 || status == 403) {
                setStatus(context, "REAUTHORIZE", "Google Drive permission needs to be renewed. Open Cloud Backup settings.");
                return Result.failure();
            }
            setStatus(context, "ERROR", e.getMessage() == null ? "Backup failed. It will retry when possible." : e.getMessage());
            return getRunAttemptCount() < 4 ? Result.retry() : Result.failure();
        } finally { if (archive != null) archive.delete(); }
    }

    private static void setStatus(Context context, String status, String message) {
        context.getSharedPreferences("clg_mate_preferences", Context.MODE_PRIVATE).edit()
                .putString("drive_backup_status", status)
                .putString("drive_backup_message", message == null ? "Backup failed." : message.substring(0, Math.min(400, message.length())))
                .commit();
    }
}
