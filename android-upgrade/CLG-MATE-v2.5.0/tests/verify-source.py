from pathlib import Path
import sys

root = Path(__file__).resolve().parents[1]
required = [
    "settings.gradle", "build.gradle", "app/build.gradle",
    "app/src/main/AndroidManifest.xml",
    "app/src/main/java/com/clgmate/app/MainActivity.java",
    "app/src/main/java/com/clgmate/app/AppDb.java",
    "app/src/main/java/com/clgmate/app/RoutineAiClient.java",
    "app/src/main/java/com/clgmate/app/GeminiAssistantClient.java",
    "app/src/main/java/com/clgmate/app/GeminiApi.java",
    "app/src/main/java/com/clgmate/app/GeminiKeyVault.java",
    "app/src/main/java/com/clgmate/app/AlarmScheduler.java",
    "app/src/main/java/com/clgmate/app/ReminderReceiver.java",
    "app/src/main/java/com/clgmate/app/BootReceiver.java",
    "app/src/main/java/com/clgmate/app/AttendanceActionReceiver.java",
    "app/src/main/java/com/clgmate/app/BackupCrypto.java",
    "app/src/main/java/com/clgmate/app/BackupArchive.java",
    "app/src/main/java/com/clgmate/app/DriveCloudClient.java",
    "app/src/main/java/com/clgmate/app/DriveBackupWorker.java",
    "app/src/main/java/com/clgmate/app/BackupWorkScheduler.java",
    "app/src/main/java/com/clgmate/app/ProfilePhotoStore.java",
    "app/src/main/res/xml/backup_rules.xml",
    "app/src/main/res/xml/data_extraction_rules.xml",
    "CLOUD-BACKUP-SETUP-BN.txt",
    "app/src/main/res/drawable-nodpi/clg_mate_logo.png",
    "app/src/main/res/xml/file_paths.xml",
]
missing = [x for x in required if not (root / x).is_file()]
if missing:
    print("Missing files:", ", ".join(missing))
    sys.exit(1)
main = (root / "app/src/main/java/com/clgmate/app/MainActivity.java").read_text(encoding="utf-8")
db = (root / "app/src/main/java/com/clgmate/app/AppDb.java").read_text(encoding="utf-8")
manifest = (root / "app/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
checks = {
    "3 attendance states": all(x in db for x in ["ATTENDED = 1", "MISSED = 2", "OFF = 3"]),
    "date-specific schedule": "specific_date" in db and "Only selected date" in main,
    "weekly class schedule": "Repeat every week" in main,
    "holiday date range": "Apply to every date in this range" in main,
    "class teacher and subject fields": "Teacher / Sir / Madam" in main and "Subject name" in main,
    "class reminders": "ReminderReceiver" in manifest and "SCHEDULE_EXACT_ALARM" in manifest,
    "notes": "CREATE TABLE notes" in db and "renderNotes" in main,
    "boot rescheduling": "BOOT_COMPLETED" in manifest,
    "attendance rate excludes off": "attended + missed" in main and "OFF" in main,
    "student profile and avatar": "student_name" in main and "profileInitials" in main,
    "attendance goal tracking": "attendance_goal" in main and "addGoalCard" in main,
    "editable class templates": "openTemplateDialog" in main and "Lecture class" in main,
    "20-minute reminder option": "20 minutes before" in main and "default_reminder_minutes" in main,
    "attendance prompt toggle": "attendance_prompt_enabled" in main,
    "notification attendance actions": "AttendanceActionReceiver" in manifest and "Attended" in (root / "app/src/main/java/com/clgmate/app/ReminderReceiver.java").read_text(encoding="utf-8"),
    "mobile-friendly editable weekly routine": "My weekly routine" in main and "routineRowsContainer" in main and "routineCell" in main and "mobile-friendly list" in main,
    "date and time validation in routine sheet": "isValidTime" in main and "dayFromIso" in main,
    "Gemini image routine scan": "RoutineAiClient.readRoutine" in main and "Scan routine photo" in main,
    "Gemini current Flash model": "Gemini 3.8 Flash" in main and "gemini-3.8-flash" in (root / "app/src/main/java/com/clgmate/app/RoutineAiClient.java").read_text(encoding="utf-8"),
    "Gemini key encrypted by Android Keystore": "AndroidKeyStore" in (root / "app/src/main/java/com/clgmate/app/GeminiKeyVault.java").read_text(encoding="utf-8"),
    "network permission for Gemini": "android.permission.INTERNET" in manifest,
    "subject-wise attendance": "getSubjectAttendance" in db and "SUBJECT-WISE ATTENDANCE" in main,
    "Excel-compatible CSV export": "Export to Excel / WPS" in main and "text/csv" in main,
    "Six-section bottom navigation": all(x in main for x in ["Home", "Routine", "Gemini", "Dates", "Stats", "Notes"]),
    "Gemini workspace and fixed prompt composer": "renderGemini" in main and "buildAssistantComposer" in main and "Write a command for Gemini" in main,
    "Gemini assistant request layer": "GeminiAssistantClient.ask" in main and "gemini-3.8-flash" in (root / "app/src/main/java/com/clgmate/app/GeminiAssistantClient.java").read_text(encoding="utf-8"),
    "AI period-duration action": "set_period_duration" in (root / "app/src/main/java/com/clgmate/app/GeminiAssistantClient.java").read_text(encoding="utf-8") and "set_period_duration" in main,
    "AI changes require explicit confirmation": "Review & apply changes" in main and "Apply changes" in main,
    "Gemini has routine and attendance context": "subject_attendance" in main and "attendance_goal_percent" in main,
    "Camera capture with FileProvider": "launchRoutineCamera" in main and "FileProvider.getUriForFile" in main and "androidx.core:core:1.16.0" in (root / "app/build.gradle").read_text(encoding="utf-8"),
    "AI actions are confirmed and attendance is not guessed": "only after the user reviews and confirms" in (root / "app/src/main/java/com/clgmate/app/GeminiAssistantClient.java").read_text(encoding="utf-8") and "Never mark attendance from guesses" in (root / "app/src/main/java/com/clgmate/app/GeminiAssistantClient.java").read_text(encoding="utf-8"),
    "Startup logo animation": "showStartupAnimation" in main and "OvershootInterpolator" in main,
    "Major version 2.5.0 release": "versionName '2.5.0'" in (root / "app/build.gradle").read_text(encoding="utf-8") and "versionCode 12" in (root / "app/build.gradle").read_text(encoding="utf-8"),
    "Android Back overridden": "@Override public void onBackPressed()" in main,
    "Predictive Android back gesture callback": "registerOnBackInvokedCallback" in main and "unregisterOnBackInvokedCallback" in main,
    "Back hides keyboard before navigation": "if (hideKeyboardIfVisible()) return;" in main and "hideKeyboardIfVisible()" in main,
    "Back navigates tab history": "tabHistory.addLast(lastRenderedTab)" in main and "tabHistory.removeLast()" in main,
    "Home Back asks before exit": "showExitConfirmation();" in main and 'setTitle("Exit CLG MATE?")' in main and 'setNegativeButton("Stay in app"' in main,
    "Exit confirmation preserves local data message": "Your saved routine and attendance data will remain on this device." in main,
    "Gemini transient-error retry": "sleepBeforeRetry" in (root / "app/src/main/java/com/clgmate/app/GeminiApi.java").read_text(encoding="utf-8") and "status == 503" in (root / "app/src/main/java/com/clgmate/app/GeminiApi.java").read_text(encoding="utf-8"),
    "Gemini Flash-Lite fallback": "gemini-3.5-flash-lite" in (root / "app/src/main/java/com/clgmate/app/GeminiApi.java").read_text(encoding="utf-8"),
    "Status bar and keyboard insets": "WindowCompat.setDecorFitsSystemWindows" in main and "WindowInsetsCompat.Type.ime()" in main,
    "Gemini composer stays separate from scroll content": "root.addView(assistantComposer" in main and "setMinHeight(dp(58))" in main,
    "Larger six-tab navigation": "bottomNav" in main and "dp(78)" in main and "text(labels[i], 12" in main,
    "Retry failed prompt control": "Retry last command" in main and "lastFailedAssistantPrompt" in main,
    "AI can mark attendance with confirmation": "mark_attendance" in main and "mark_attendance" in (root / "app/src/main/java/com/clgmate/app/GeminiAssistantClient.java").read_text(encoding="utf-8"),
    "AI can manage holidays": "set_holiday" in main and "clear_holiday" in main,
    "AI can manage date ranges for holidays": "set_holiday_range" in main and "clear_holiday_range" in main and "dayCount > 90" in main,
    "AI can cancel and restore an individual class": "cancel_class" in main and "restore_class" in main,
    "AI can add notes and set attendance goal": "add_note" in main and "set_attendance_goal" in main,
    "AI can configure class reminders": "set_reminder_minutes" in main and "set_reminder_minutes" in (root / "app/src/main/java/com/clgmate/app/GeminiAssistantClient.java").read_text(encoding="utf-8"),
    "AI can enable reminders and attendance prompts": "set_reminders_enabled" in main and "set_attendance_prompt_enabled" in main,
    "AI can change practical subgroup": "set_student_group" in main and "set_student_group" in (root / "app/src/main/java/com/clgmate/app/GeminiAssistantClient.java").read_text(encoding="utf-8"),
    "Profile stores practical subgroup": "student_group" in main and "Practical group (A / B / C / D)" in main,
    "AI can move a uniquely matched class": "move_class" in main and "move_class" in (root / "app/src/main/java/com/clgmate/app/GeminiAssistantClient.java").read_text(encoding="utf-8"),
    "AI attendance cannot be marked in the future": 'date.compareTo(formatIso(Calendar.getInstance())) > 0' in main,
    "AI class add/edit checks time conflicts": "hasClassTimeConflict" in main,
    "Gemini structured requests use supported low thinking configuration": ("thinkingLevel" in (root / "app/src/main/java/com/clgmate/app/GeminiAssistantClient.java").read_text(encoding="utf-8") and "LOW" in (root / "app/src/main/java/com/clgmate/app/GeminiAssistantClient.java").read_text(encoding="utf-8") and "thinkingLevel" in (root / "app/src/main/java/com/clgmate/app/RoutineAiClient.java").read_text(encoding="utf-8") and '"temperature"' not in (root / "app/src/main/java/com/clgmate/app/GeminiAssistantClient.java").read_text(encoding="utf-8") and '"temperature"' not in (root / "app/src/main/java/com/clgmate/app/RoutineAiClient.java").read_text(encoding="utf-8")),
    "Keyboard resize mode and larger navigation": 'android:windowSoftInputMode="adjustResize|stateAlwaysHidden"' in manifest and "dp(78)" in main and "text(labels[i], 12" in main,
    "Routine photo extraction filters practicals by student group": "PRACTICAL GROUP" in (root / "app/src/main/java/com/clgmate/app/RoutineAiClient.java").read_text(encoding="utf-8") and "ONLY Grp." in (root / "app/src/main/java/com/clgmate/app/RoutineAiClient.java").read_text(encoding="utf-8"),
}
# CLG MATE 2.2.0 usability regression checks
checks.update({
    "light/dark/system themes": all(x in main for x in ["appearance_theme", "Light theme", "Dark theme", "Use device theme", "applyThemePalette"]),
    "12/24-hour time preference": all(x in main for x in ["time_format_24", "12-hour clock (AM / PM)", "24-hour clock", "formatTime", "use24HourTime"]),
    "profile photo picker and persistent URI": "REQUEST_PROFILE_IMAGE" in main and "ACTION_OPEN_DOCUMENT" in main and "profile_photo_uri" in main,
    "attendance can be unmarked": "Unmark attendance" in main and "clearStatus" in db and "Status 0" in db,
    "attendance notes survive marking and unmarking": "Update only the status column" in db and "keeps any saved note intact" in db,
    "Gemini uses class IDs for precise edits": "match_class_id" in (root / "app/src/main/java/com/clgmate/app/GeminiAssistantClient.java").read_text(encoding="utf-8") and "row.put(\"class_id\", item.id)" in main,
    "Gemini can clear an attendance mark": "clear_attendance" in main and "clear_attendance" in (root / "app/src/main/java/com/clgmate/app/GeminiAssistantClient.java").read_text(encoding="utf-8"),
})

# CLG MATE 2.4.0 backup and recovery checks
crypto = (root / "app/src/main/java/com/clgmate/app/BackupCrypto.java").read_text(encoding="utf-8")
archive = (root / "app/src/main/java/com/clgmate/app/BackupArchive.java").read_text(encoding="utf-8")
drive = (root / "app/src/main/java/com/clgmate/app/DriveCloudClient.java").read_text(encoding="utf-8")
worker = (root / "app/src/main/java/com/clgmate/app/DriveBackupWorker.java").read_text(encoding="utf-8")
scheduler = (root / "app/src/main/java/com/clgmate/app/BackupWorkScheduler.java").read_text(encoding="utf-8")
profile = (root / "app/src/main/java/com/clgmate/app/ProfilePhotoStore.java").read_text(encoding="utf-8")
gradle = (root / "app/build.gradle").read_text(encoding="utf-8")
backup_rules = (root / "app/src/main/res/xml/backup_rules.xml").read_text(encoding="utf-8")
extraction_rules = (root / "app/src/main/res/xml/data_extraction_rules.xml").read_text(encoding="utf-8")
setup_guide = (root / "CLOUD-BACKUP-SETUP-BN.txt").read_text(encoding="utf-8")
checks.update({
    "version 2.4.0 dependencies and sdk compatibility": all(x in gradle for x in ["minSdk 24", "compileSdk 36", "work-runtime:2.12.0", "play-services-auth:22.0.0"]),
    "backup authenticated encryption uses AES-256-GCM": "AES/GCM/NoPadding" in crypto and 'new SecretKeySpec(keyBytes, "AES")' in crypto and "GCMParameterSpec(128" in crypto,
    "backup password KDF and salt": "PBKDF2WithHmacSHA1" in crypto and "KDF_ITERATIONS = 230000" in crypto and "SALT_BYTES = 16" in crypto,
    "device-local remembered password encrypted with Android Keystore": "AndroidKeyStore" in crypto and "getNoBackupFilesDir" in crypto and "setKeySize(256)" in crypto,
    "no OAuth tokens or Gemini key in backup allowlist": all(x not in archive for x in ["gemini_api_key", "access_token", "refresh_token"]),
    "backup allowlist contains selected database tables, excludes Notes": all(x in db[db.index("public JSONObject exportBackupSnapshot"):db.index("private JSONArray exportRows")] for x in ['"classes"', '"attendance"', '"holidays"', '"cancelled"']) and '"notes"' not in db[db.index("public JSONObject exportBackupSnapshot"):db.index("private JSONArray exportRows")] and "Notes are deliberately excluded" in db,
    "settings allowlist is explicit": all(x in archive for x in ["student_name", "student_group", "attendance_goal", "appearance_theme", "time_format_24", "reminders_enabled"]),
    "encrypted archive includes profile photo": "profile/profile-picture.jpg" in archive and "includesProfilePhoto" in archive,
    "profile image copied to app-private storage": "getFilesDir()" in profile and "profile-picture.jpg" in profile and "Bitmap.CompressFormat.JPEG" in profile,
    "profile file helper declares no unnecessary checked exception": "public static File profileFile(Context context) {" in profile and "public static File profileFile(Context context) throws Exception" not in profile,
    "restore validates archive entries and prevents zip traversal": 'name.contains("..")' in archive and "seen.add(name)" in archive and "unsupported file" in archive,
    "restore validates SQLite data before mutation": "db.validateBackupSnapshot(database)" in archive and "restoreBackupSnapshotSilently" in archive,
    "restore checks profile metadata and actual photo payload agree": "photoExpected != (profileBytes != null)" in archive,
    "restore has database/profile/settings rollback": "previousDb" in archive and "previousSettings" in archive and "previousPhoto" in archive and "failure.addSuppressed" in archive,
    "Android Auto Backup includes only allowlisted snapshot/profile files": 'path="backup/"' in backup_rules and 'path="profile/"' in backup_rules and 'path="backup/"' in extraction_rules and 'path="profile/"' in extraction_rules,
    "Android backup excludes SQLite and preferences by include-only rules": '<include domain="file"' in backup_rules and "<exclude" not in backup_rules,
    "Auto Backup snapshot contains selected data, not full database": "system-auto-backup.json" in archive and "db.exportBackupSnapshot()" in archive and "includesProfilePhoto" in archive,
    "system restore applies only to empty database": "db.hasAnyBackupData()" in archive and "restoreSystemSnapshotIfPresent" in archive,
    "failed Android restore does not overwrite the source snapshot": "hasSystemBackupSnapshot" in main and "systemSnapshotRestored" in main and "original backup snapshot was kept" in main,
    "Drive stores encrypted backups in appDataFolder": 'parents.put("appDataFolder")' in drive and "spaces=appDataFolder" in drive,
    "Drive query restricted to named app backups": "name contains '" in drive and "trashed=false" in drive,
    "Drive backup history and older-version restore": "getBackupHistory" in drive and "downloadBackup" in drive and "Backup history / Restore older version" in main,
    "Drive keeps at most five versions after confirmed upload": "pruneOldBackups" in drive and "kept < 5" in drive,
    "Drive OAuth scope limited to appDataFolder": "https://www.googleapis.com/auth/drive.appdata" in worker and "drive.file" not in worker,
    "OAuth token is used in memory and not stored": "getAccessToken()" in worker and 'putString("access_token"' not in main and 'putString("refresh_token"' not in main,
    "background worker retries and reports reauthorization": "Result.retry()" in worker and "REAUTHORIZE" in worker,
    "automatic backup after change is debounced": "setInitialDelay(30, TimeUnit.SECONDS)" in scheduler and "ExistingWorkPolicy.REPLACE" in scheduler,
    "daily automatic backup is scheduled with network constraint": "PeriodicWorkRequest.Builder(DriveBackupWorker.class, 24, TimeUnit.HOURS)" in scheduler and "NetworkType.CONNECTED" in scheduler,
    "manual backup survives pausing automatic backup": "MANUAL" in scheduler and "cancelAutomatic" in scheduler and "cancelUniqueWork(MANUAL)" in scheduler and 'putBoolean(DriveBackupWorker.KEY_MANUAL, true)' in scheduler,
    "automatic worker honors pause while manual worker remains allowed": "KEY_MANUAL" in worker and "!manual && !preferences.getBoolean(\"drive_backup_auto\", true)" in worker,
    "manual export and import use Android document picker": "ACTION_CREATE_DOCUMENT" in main and "ACTION_OPEN_DOCUMENT" in main and "Export encrypted backup file" in main,
    "cloud connect and restore are integrated into settings UI": all(x in main for x in ["Connect Drive", "Backup now", "Restore latest backup from Google Drive", "Set / change Backup Password"]),
    "restore warns that current selected data will be replaced": "Restore will replace the current Routine, Attendance, Profile" in main and "Notes will remain unchanged" in main,
    "OAuth Android setup instructions included": "Clients → Create client → Android" in setup_guide and "com.clgmate.app" in setup_guide and "SHA-1" in setup_guide,
    "backup size limit is explicit": "4 MB" in setup_guide and "MAX_ZIP_BYTES = 4 * 1024 * 1024" in archive,
    "backup crypto syncs the underlying file stream": "fileStream.getFD().sync()" in crypto and "stream.getFD().sync()" not in crypto and "out.getFD().sync()" not in crypto,
    "existing Drive backup defaults to keeping local guest data": "setPositiveButton(\"Keep this phone's data & upload\"" in main and "setNegativeButton(\"Review cloud restore\"" in main,
    "empty phone does not overwrite an existing Drive backup by default": "boolean localHasData = db.hasAnyBackupData();" in main and "if (localHasData)" in main and "Restore existing cloud data" in main and "will not upload an empty database by default" in main,
    "Drive restore creates local safety copy before changing data": main.index("BackupArchive.createRestoreSafetyCopy(this, db, password)") < main.index("BackupArchive.restoreEncryptedArchive(this, db, downloaded, password)"),
    "manual import also creates a local safety copy": "BackupArchive.createRestoreSafetyCopy(this, db, password);" in main and "BackupArchive.restoreEncryptedArchive(this, db, encrypted, password);" in main,
    "restore safety copy is persistent under app-private files": 'new File(context.getFilesDir(), "recovery")' in archive and "before-last-restore.clgm" in archive,
    "restore safety copy can be recovered from settings": "Recover data saved before the last restore" in main and "BackupArchive.getRestoreSafetyCopy(this)" in main,
    "current database is snapshotted before first Drive upload": "Local SQLite remains the source of truth" in main and "refreshAutoBackupSnapshot();" in main[main.index("private void enableDriveAndBackup"):main.index("private void promptDriveRestorePassword")],
    "backup archive filenames are unique per operation": '"clgmate-backup-" + unique' in archive and "UUID.randomUUID()" in archive,
    "Termux build pins compatible Gradle 8.13": 'GRADLE_VERSION="8.13"' in (root / "scripts/build-termux.sh").read_text(encoding="utf-8") and "20f1b1176237254a6fc204d8434196fa11a4cfb387567519c61556e8710aed78" in (root / "scripts/build-termux.sh").read_text(encoding="utf-8"),
    "Termux build supplies native AAPT2 only on Termux": '-Pandroid.aapt2FromMavenOverride="$TERMUX_AAPT2"' in (root / "scripts/build-termux.sh").read_text(encoding="utf-8") and "android.aapt2FromMavenOverride" not in (root / "gradle.properties").read_text(encoding="utf-8"),
    "Termux build exposes Android platform and build tools on PATH": "$ANDROID_HOME/platform-tools:$ANDROID_HOME/build-tools/36.0.0:$PATH" in (root / "scripts/build-termux.sh").read_text(encoding="utf-8"),
    "reproducible GitHub Android build workflow included": (root / ".github/workflows/android-build.yml").is_file() and "gradle-version: '8.13'" in (root / ".github/workflows/android-build.yml").read_text(encoding="utf-8"),
    "backup worker and restore share one data lock": "BackupArchive.CLOUD_DATA_LOCK" in worker and "public static final Object CLOUD_DATA_LOCK" in archive and "synchronized (BackupArchive.CLOUD_DATA_LOCK)" in main,
    "restore safety copy is password encrypted before restore": "BackupCrypto.encryptZip(zip, encrypted, password)" in archive and "createRestoreSafetyCopy(Context context, AppDb db, char[] password)" in archive,
    "database schema stays compatible with previous app data": "private static final int DB_VERSION = 2;" in db and 'private static final String DB_NAME = "clg_mate.db";' in db and "applicationId 'com.clgmate.app'" in gradle and "if (oldVersion < 2)" in db and "DROP TABLE" not in db,
    "backup recovery is explained in release documentation": "app-private files/recovery" in (root / "RELEASE-NOTES-v2.4.0-BN.txt").read_text(encoding="utf-8"),
    "Firebase Android modules present": all((root / f"app/src/main/java/com/clgmate/app/{cls}.java").is_file() for cls in ["FirebaseConfig", "FirebaseAuthManager", "GuestMigrationManager", "FirestoreSyncManager", "FirestoreSyncWorker", "AppCheckHelper"]),
    "Firebase Auth sign-out preserves local data": "signOutPreservingLocalData" in (root / "app/src/main/java/com/clgmate/app/FirebaseAuthManager.java").read_text(encoding="utf-8") and "Never deletes SQLite" in (root / "app/src/main/java/com/clgmate/app/FirebaseAuthManager.java").read_text(encoding="utf-8"),
    "Guest migration creates encrypted snapshot and verifies cloud counts": "createEncryptedPreMigrationSnapshot" in (root / "app/src/main/java/com/clgmate/app/GuestMigrationManager.java").read_text(encoding="utf-8") and "VERIFIED_COMPLETE" in (root / "app/src/main/java/com/clgmate/app/GuestMigrationManager.java").read_text(encoding="utf-8"),
    "Firestore rules isolate per-user data and block notes": (root / "firestore.rules").is_file() and "request.auth.uid == userId" in (root / "firestore.rules").read_text(encoding="utf-8") and "allow read, write: if false;" in (root / "firestore.rules").read_text(encoding="utf-8"),
    "Migration and update safety docs included": (root / "MIGRATION-AND-RECOVERY.md").is_file() and (root / "BUILD-AND-UPDATE-GUIDE.md").is_file(),
})

failed = [name for name, ok in checks.items() if not ok]
for name, ok in checks.items():
    print(("PASS" if ok else "FAIL") + " - " + name)
if failed:
    sys.exit(1)
print(f"Source verification passed: {len(checks)} checks.")

