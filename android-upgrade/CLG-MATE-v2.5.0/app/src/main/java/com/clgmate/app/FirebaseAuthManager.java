package com.clgmate.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import com.google.android.gms.auth.api.signin.GoogleSignIn;
import com.google.android.gms.auth.api.signin.GoogleSignInAccount;
import com.google.android.gms.auth.api.signin.GoogleSignInClient;
import com.google.android.gms.auth.api.signin.GoogleSignInOptions;
import com.google.android.gms.common.api.ApiException;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.AuthCredential;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.auth.GoogleAuthProvider;

/**
 * Manages Firebase Authentication with Google Sign-In while keeping Guest Mode and local SQLite safe.
 * - Cancelling sign-in returns cleanly without altering local data.
 * - Sign-out NEVER deletes local SQLite attendance, routine, notes, profile, or settings.
 * - Switching accounts isolates per-UID cloud sync metadata to prevent cross-account data leaks.
 */
public final class FirebaseAuthManager {
    private static final String PREFS = "clg_mate_preferences";
    public static final String PREF_ACTIVE_UID = "firebase_active_uid";
    public static final String PREF_LAST_SIGNED_IN_EMAIL = "firebase_last_email";

    public static final class AuthOutcome {
        public final boolean cancelled;
        public final boolean success;
        public final String uid;
        public final String email;
        public final String displayName;
        public final String errorMessage;

        private AuthOutcome(boolean cancelled, boolean success, String uid, String email, String displayName, String errorMessage) {
            this.cancelled = cancelled;
            this.success = success;
            this.uid = uid;
            this.email = email;
            this.displayName = displayName;
            this.errorMessage = errorMessage;
        }

        public static AuthOutcome cancelled() {
            return new AuthOutcome(true, false, null, null, null, null);
        }

        public static AuthOutcome ok(FirebaseUser user) {
            return new AuthOutcome(false, true, user.getUid(),
                    user.getEmail() == null ? "" : user.getEmail(),
                    user.getDisplayName() == null ? "" : user.getDisplayName(),
                    null);
        }

        public static AuthOutcome error(String message) {
            return new AuthOutcome(false, false, null, null, null, message);
        }
    }

    private FirebaseAuthManager() { }

    public static GoogleSignInClient buildGoogleSignInClient(Context context) {
        GoogleSignInOptions gso = new GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
                .requestIdToken(FirebaseConfig.WEB_CLIENT_ID)
                .requestEmail()
                .build();
        return GoogleSignIn.getClient(context.getApplicationContext(), gso);
    }

    public static Intent getSignInIntent(Activity activity) {
        return buildGoogleSignInClient(activity).getSignInIntent();
    }

    public static FirebaseUser getCurrentUser(Context context) {
        try {
            if (!FirebaseConfig.isFirebaseReady(context)) return null;
            return FirebaseAuth.getInstance().getCurrentUser();
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static boolean isSignedIn(Context context) {
        return getCurrentUser(context) != null;
    }

    public static String getCurrentUid(Context context) {
        FirebaseUser user = getCurrentUser(context);
        return user == null ? "" : user.getUid();
    }

    public static String getCurrentEmail(Context context) {
        FirebaseUser user = getCurrentUser(context);
        return user == null || user.getEmail() == null ? "" : user.getEmail();
    }

    public static String getCurrentDisplayName(Context context) {
        FirebaseUser user = getCurrentUser(context);
        return user == null || user.getDisplayName() == null ? "" : user.getDisplayName();
    }

    /**
     * Completes Firebase Google Sign-In on a background thread.
     * Cancelling the Google chooser returns AuthOutcome.cancelled() safely.
     */
    public static AuthOutcome handleSignInResultBlocking(Context context, int resultCode, Intent data) {
        if (resultCode != Activity.RESULT_OK || data == null) {
            return AuthOutcome.cancelled();
        }
        try {
            if (!FirebaseConfig.isFirebaseReady(context)) {
                return AuthOutcome.error("Firebase configuration (app/google-services.json) is missing in this build.");
            }
            Task<GoogleSignInAccount> task = GoogleSignIn.getSignedInAccountFromIntent(data);
            GoogleSignInAccount account = task.getResult(ApiException.class);
            if (account == null || account.getIdToken() == null || account.getIdToken().trim().isEmpty()) {
                return AuthOutcome.error("Google Sign-In did not return a valid ID token. Check SHA-1 and Web Client ID in Firebase Console.");
            }
            AuthCredential credential = GoogleAuthProvider.getCredential(account.getIdToken(), null);
            Tasks.await(FirebaseAuth.getInstance().signInWithCredential(credential));
            FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
            if (user == null) {
                return AuthOutcome.error("Firebase Authentication did not establish a signed-in user.");
            }
            SharedPreferences prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String previousUid = prefs.getString(PREF_ACTIVE_UID, "");
            if (!previousUid.isEmpty() && !previousUid.equals(user.getUid())) {
                // Account switch isolation: reset transient sync cursors so prior account cloud state never leaks.
                prefs.edit()
                        .remove("firebase_last_sync_at")
                        .putString("firebase_sync_status", "ACCOUNT_SWITCHED")
                        .apply();
            }
            prefs.edit()
                    .putString(PREF_ACTIVE_UID, user.getUid())
                    .putString(PREF_LAST_SIGNED_IN_EMAIL, user.getEmail() == null ? "" : user.getEmail())
                    .apply();
            return AuthOutcome.ok(user);
        } catch (ApiException e) {
            // Status code 12501 = user cancelled sign-in dialog
            if (e.getStatusCode() == 12501) {
                return AuthOutcome.cancelled();
            }
            return AuthOutcome.error("Google Sign-In failed (code " + e.getStatusCode() + "): " + e.getMessage());
        } catch (Exception e) {
            return AuthOutcome.error("Sign-in failed: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    /**
     * Signs out from Firebase Auth and Google Sign-In.
     * CRITICAL: Never deletes SQLite attendance, routine, holidays, notes, profile, or local settings.
     */
    public static void signOutPreservingLocalData(Context context) {
        Context app = context.getApplicationContext();
        try {
            FirestoreSyncWorker.cancelAll(app);
        } catch (Throwable ignored) { }
        try {
            if (FirebaseConfig.isFirebaseReady(app)) {
                FirebaseAuth.getInstance().signOut();
            }
        } catch (Throwable ignored) { }
        try {
            buildGoogleSignInClient(app).signOut();
        } catch (Throwable ignored) { }
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString("firebase_sync_status", "GUEST_MODE")
                .remove("firebase_last_error")
                .apply();
    }
}
