package com.clgmate.app;

import android.content.Context;

import androidx.work.Constraints;
import androidx.work.Data;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import java.util.concurrent.TimeUnit;

/** Debounces change-triggered cloud backups and maintains one daily backup schedule. */
public final class BackupWorkScheduler {
    private static final String AUTO_CHANGE = "clg_mate_drive_backup_after_change";
    private static final String MANUAL = "clg_mate_drive_backup_manual";
    private static final String DAILY = "clg_mate_drive_backup_daily";
    private BackupWorkScheduler() { }

    public static void configure(Context context) {
        if (!isEnabled(context) || !BackupCrypto.hasStoredPassword(context)) {
            cancel(context);
            return;
        }
        if (isAutoEnabled(context)) scheduleDaily(context);
        else cancelAutomatic(context);
    }

    public static void enqueueAfterChange(Context context) {
        if (!isEnabled(context) || !isAutoEnabled(context) || !BackupCrypto.hasStoredPassword(context)) return;
        Constraints constraints = new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
        OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(DriveBackupWorker.class)
                .setInputData(new Data.Builder().putBoolean(DriveBackupWorker.KEY_MANUAL, false).build())
                .setConstraints(constraints)
                .setInitialDelay(30, TimeUnit.SECONDS)
                .addTag("clg_mate_cloud_backup")
                .build();
        WorkManager.getInstance(context).enqueueUniqueWork(AUTO_CHANGE, ExistingWorkPolicy.REPLACE, request);
    }

    public static void enqueueNow(Context context) {
        if (!isEnabled(context) || !BackupCrypto.hasStoredPassword(context)) return;
        Constraints constraints = new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
        OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(DriveBackupWorker.class)
                .setInputData(new Data.Builder().putBoolean(DriveBackupWorker.KEY_MANUAL, true).build())
                .setConstraints(constraints)
                .addTag("clg_mate_cloud_backup")
                .build();
        WorkManager.getInstance(context).enqueueUniqueWork(MANUAL, ExistingWorkPolicy.REPLACE, request);
    }

    public static void scheduleDaily(Context context) {
        if (!isEnabled(context) || !isAutoEnabled(context) || !BackupCrypto.hasStoredPassword(context)) return;
        Constraints constraints = new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
        PeriodicWorkRequest request = new PeriodicWorkRequest.Builder(DriveBackupWorker.class, 24, TimeUnit.HOURS)
                .setInputData(new Data.Builder().putBoolean(DriveBackupWorker.KEY_MANUAL, false).build())
                .setConstraints(constraints)
                .addTag("clg_mate_cloud_backup")
                .build();
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(DAILY, ExistingPeriodicWorkPolicy.KEEP, request);
    }

    public static void cancel(Context context) {
        cancelAutomatic(context);
        WorkManager.getInstance(context).cancelUniqueWork(MANUAL);
    }

    public static void cancelAutomatic(Context context) {
        WorkManager.getInstance(context).cancelUniqueWork(DAILY);
        WorkManager.getInstance(context).cancelUniqueWork(AUTO_CHANGE);
    }

    public static void cancelDaily(Context context) {
        cancelAutomatic(context);
    }

    private static boolean isAutoEnabled(Context context) {
        return context.getSharedPreferences("clg_mate_preferences", Context.MODE_PRIVATE).getBoolean("drive_backup_auto", true);
    }

    private static boolean isEnabled(Context context) {
        return context.getSharedPreferences("clg_mate_preferences", Context.MODE_PRIVATE).getBoolean("drive_backup_enabled", false);
    }
}
