# CLG MATE v2.5.0 — Safe Update, Signing & Build Guide

## CRITICAL: Signing Key & In-Place Update Safety

Android only permits installing an updated APK directly over your existing `CLG MATE v2.4.0` (`com.clgmate.app`, `versionCode 11`) when **both APKs are signed with the exact same signing certificate**.

- Your existing phone installation was signed with your local Termux `~/.android/debug.keystore` (or your own release keystore).
- Because private keystores are never uploaded into cloud source ZIPs, **any APK built on a different machine or managed CI key will have a different SHA-1 certificate and CANNOT update v2.4.0 in place** (Android will show `App not installed as package conflicts with an existing package`).
- **NEVER uninstall CLG MATE v2.4.0** until you have created and verified an encrypted `.clgm` backup (or verified cloud sync).

## Exact Zero-Data-Loss Update Steps (Recommended: Build on the Same Termux Device)

### Step 1 — Safety Backup in Existing CLG MATE v2.4.0
1. Open your currently installed **CLG MATE v2.4.0**.
2. Go to **Profile (avatar) → Cloud backup & restore**.
3. Tap **Export encrypted backup file** and save a `.clgm` copy to Downloads or Google Drive.

### Step 2 — Register Android App & Download `google-services.json`
1. Find your existing Termux keystore SHA-1:
   ```bash
   keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android -keypass android | grep SHA1
   ```
2. Open Firebase Console for the provisioned project **`boreal-antonym-5xtlg`**:
   `https://console.firebase.google.com/project/boreal-antonym-5xtlg/settings/general`
3. Click **Add app → Android**:
   - Package name: `com.clgmate.app`
   - Debug signing certificate SHA-1: paste the SHA-1 from Step 2.1
4. Download `google-services.json` and place it at:
   `CLG-MATE-v2.5.0/app/google-services.json`
5. Confirm **Google** sign-in provider is enabled under **Authentication → Sign-in method** in Firebase Console.

### Step 3 — Verify & Build v2.5.0 on Your Same Termux Environment
Because this uses your existing `~/.android/debug.keystore`, the generated APK (`versionCode 12`, `versionName 2.5.0`) shares the exact same signing identity as v2.4.0:
```bash
cd CLG-MATE-v2.5.0
bash scripts/verify-source.sh
bash scripts/build-termux.sh
```
The signed APK will be generated at:
`output/CLG-MATE-v2.5.0-debug.apk`

### Step 4 — In-Place Install Over v2.4.0
1. Install `CLG-MATE-v2.5.0-debug.apk` **directly over v2.4.0** (do NOT uninstall first).
2. Open CLG MATE v2.5.0 and confirm all existing routines, attendance records, holidays, and notes are present immediately.
3. Open **Profile & Settings → Sign in with Google (Safe Sync)** and sign in with your Google account.
4. Confirm the **Cloud Migration Verified** dialog shows your expected counts for routines, attendance, holidays, and cancelled classes.

### Release APK / AAB (Optional, for Play Store)
To build a Play Store Release APK or Android App Bundle (`.aab`), configure your release `signingConfigs` in `app/build.gradle` with your release `.jks` keystore (and add its SHA-1 to Firebase Console), then run:
```bash
./gradlew assembleRelease   # Release APK
./gradlew bundleRelease     # Play Store .aab
```
