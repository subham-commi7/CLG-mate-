package com.clgmate.app;

import android.content.Context;

import com.google.firebase.appcheck.FirebaseAppCheck;
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory;

/**
 * Safely initializes Firebase App Check with Play Integrity when supported.
 * Never blocks offline startup if Google Play services or Firebase configuration is unavailable.
 */
public final class AppCheckHelper {
    private static volatile boolean initialized = false;

    private AppCheckHelper() { }

    public static void init(Context context) {
        if (initialized || context == null) return;
        try {
            if (!FirebaseConfig.isFirebaseReady(context)) return;
            FirebaseAppCheck appCheck = FirebaseAppCheck.getInstance();
            appCheck.installAppCheckProviderFactory(PlayIntegrityAppCheckProviderFactory.getInstance());
            initialized = true;
        } catch (Throwable ignored) {
            // App Check must never prevent offline local SQLite usage.
        }
    }
}
