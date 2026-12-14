package com.clgmate.app;

import android.content.Context;

import com.google.firebase.FirebaseApp;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.FirebaseFirestoreSettings;
import com.google.firebase.firestore.PersistentCacheSettings;

/**
 * Provisioned Firebase project identifiers for CLG MATE v2.5.0.
 * Never stores private service-account credentials, refresh tokens, or Gemini API keys.
 */
public final class FirebaseConfig {
    public static final String PROJECT_ID = "boreal-antonym-5xtlg";
    public static final String FIRESTORE_DATABASE_ID = "ai-studio-clgmate-9c288ad5-3693-49aa-abb7-1fbac9778350";
    public static final String WEB_CLIENT_ID = "1023028305522-fmbgu6ovpv71g6mosfpajtvhcnj01ce9.apps.googleusercontent.com";
    public static final int CLOUD_SCHEMA_VERSION = 2;

    private FirebaseConfig() { }

    public static boolean isFirebaseReady(Context context) {
        try {
            if (FirebaseApp.getApps(context.getApplicationContext()).isEmpty()) {
                FirebaseApp initialized = FirebaseApp.initializeApp(context.getApplicationContext());
                return initialized != null;
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static FirebaseFirestore getFirestore(Context context) {
        if (!isFirebaseReady(context)) {
            throw new IllegalStateException("Firebase is not configured yet. Add app/google-services.json and rebuild.");
        }
        FirebaseFirestore firestore = FirebaseFirestore.getInstance(FirebaseApp.getInstance(), FIRESTORE_DATABASE_ID);
        try {
            FirebaseFirestoreSettings settings = new FirebaseFirestoreSettings.Builder()
                    .setLocalCacheSettings(PersistentCacheSettings.newBuilder().build())
                    .build();
            firestore.setFirestoreSettings(settings);
        } catch (IllegalStateException ignored) {
            // Already initialized; safe to reuse existing offline-persistent instance.
        }
        return firestore;
    }
}
