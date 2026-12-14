package com.clgmate.app;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.work.BackoffPolicy;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import java.util.concurrent.TimeUnit;

/**
 * Background WorkManager worker for offline-first automatic Cloud Firestore sync.
 * Runs only when network is connected and retries with exponential backoff on transient failures.
 */
public final class FirestoreSyncWorker extends Worker {
    private static final String UNIQUE_DEBOUNCED = "clg_mate_firestore_sync_debounced";
    private static final String UNIQUE_PERIODIC = "clg_mate_firestore_sync_periodic";

    public FirestoreSyncWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        Context app = getApplicationContext();
        if (!FirebaseAuthManager.isSignedIn(app)) {
            return Result.success();
        }
        AppDb db = new AppDb(app);
        try {
            FirestoreSyncManager.syncNowBlocking(app, db, false);
            return Result.success();
        } catch (Exception e) {
            return Result.retry();
        } finally {
            db.close();
        }
    }

    public static void enqueueAfterChange(Context context) {
        Context app = context.getApplicationContext();
        if (!FirebaseAuthManager.isSignedIn(app)) return;
        try {
            Constraints constraints = new Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build();
            OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(FirestoreSyncWorker.class)
                    .setConstraints(constraints)
                    .setInitialDelay(12, TimeUnit.SECONDS)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                    .build();
            WorkManager.getInstance(app).enqueueUniqueWork(UNIQUE_DEBOUNCED, ExistingWorkPolicy.REPLACE, request);
        } catch (Throwable ignored) { }
    }

    public static void schedulePeriodic(Context context) {
        Context app = context.getApplicationContext();
        if (!FirebaseAuthManager.isSignedIn(app)) return;
        try {
            Constraints constraints = new Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build();
            PeriodicWorkRequest request = new PeriodicWorkRequest.Builder(FirestoreSyncWorker.class, 6, TimeUnit.HOURS)
                    .setConstraints(constraints)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
                    .build();
            WorkManager.getInstance(app).enqueueUniquePeriodicWork(UNIQUE_PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request);
        } catch (Throwable ignored) { }
    }

    public static void cancelAll(Context context) {
        try {
            WorkManager wm = WorkManager.getInstance(context.getApplicationContext());
            wm.cancelUniqueWork(UNIQUE_DEBOUNCED);
            wm.cancelUniqueWork(UNIQUE_PERIODIC);
        } catch (Throwable ignored) { }
    }
}
