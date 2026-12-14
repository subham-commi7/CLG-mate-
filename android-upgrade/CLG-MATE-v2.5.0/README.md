# CLG MATE 2.4.0 — Routine, Attendance & Gemini Assistant

CLG MATE 2.4.0 is an offline-first Android college planner. It keeps classes, attendance, holidays and notes in a local SQLite database. Gemini is optional and is only called after the user adds their own API key and chooses to send a prompt or scan a timetable image.

## CLG MATE 2.0 redesign

- Light, dark and device-following appearance modes, with contrast-adjusted system bars and controls.
- Selectable 12-hour (AM/PM) or 24-hour clock display. Times remain stored internally in a consistent 24-hour format.
- Redesigned home dashboard with date card, attendance goal, today's classes and quick actions.
- Six bottom sections: Home, Routine, Gemini, Dates, Stats and Notes.
- Startup animation with the CLG MATE logo, short intro and animated transition into the app.
- Dedicated Gemini workspace with chat-style conversation, fixed bottom prompt composer, send button, image attachment and API settings.
- Preset prompts for common timetable tasks.
- Gemini understands Bengali, Banglish, Hindi and English prompts and receives the timetable plus attendance summary as context.
- Gemini can propose routine actions: change period duration, shift a day's or all periods, update a uniquely matched class, move a class to another weekday/date, and add a class.
- Gemini can also propose attendance marks for an explicitly identified date/class, add or clear holidays and date ranges, cancel/restore one dated class, add notes, change the attendance target, change the practical subgroup, and configure reminder preferences.
- All AI actions are validated by the app, conflicts are rejected, and changes require the user's explicit review and confirmation. Attendance is never marked from an inferred or ambiguous class.
- Routine photo scanner supports both direct camera capture and gallery/file selection. It extracts class rows and displays a review before import.
- Mobile-first, day-by-day routine editor with large editable subject, start/end time, date, teacher and room fields. It avoids the old wide spreadsheet layout.
- Blank Date means weekly repeat. A filled Date means a date-specific class and must match the fixed weekday.
- Export routine as a CSV compatible with Excel and WPS Office.
- Profile photo selection from the phone gallery, student details and group settings.
- Attendance marks can be cleared to return a class to unmarked; adding or clearing a mark preserves its saved class note.
- Subject-wise attendance analytics, attendance goal, class notes, holiday ranges, class cancellation/restoration, reminders and reboot rescheduling are retained.

## Gemini API setup

1. Open https://aistudio.google.com/apikey and create a Gemini API key.
2. In CLG MATE → Gemini, open Settings and paste the key.
3. The key is encrypted using Android Keystore and saved locally on this device.
4. Use the prompt box to ask a question or request a timetable change. Use the plus button to choose a timetable image.
5. Review the proposed changes and tap Apply only when the preview is correct.

The app uses the Gemini `gemini-3.8-flash` `generateContent` endpoint. A network connection is required for Gemini. Routine, attendance, dates, reminders and notes otherwise work offline. The selected routine image, user's prompt and schedule/attendance context are sent to Google when the user asks Gemini to process them.

**Security note:** Android Keystore encrypts the saved key at rest, but a user-managed key in a mobile app is not equivalent to a server-side secret. Do not distribute an APK with your personal key embedded. Each user should enter their own key. For a public multi-user release, a private backend proxy with abuse and quota controls is safer.

## Build with Termux

The project uses Android Gradle Plugin 8.10.1, AndroidX Core 1.16.0 (FileProvider and edge-to-edge window insets), compile SDK 36, target SDK 35, Java 17 source compatibility and minimum Android 7.0 (API 24). An Android SDK with platform 36/build tools and a compatible JDK/Gradle are required.

```bash
termux-setup-storage
cd ~/storage/downloads
unzip -o CLG-MATE-v2.4.0-SOURCE.zip
cd CLG-MATE-v2.4.0
pkg update -y
pkg install -y openjdk-21 gradle python unzip aapt2
bash scripts/verify-source.sh
bash scripts/build-termux.sh
```

Build output: `output/CLG-MATE-v2.4.0-debug.apk`

The build script expects an installed Android SDK. Set `ANDROID_HOME` and `ANDROID_SDK_ROOT` if your SDK is in a custom location. The build script uses Termux-native AAPT2 because Google's Maven AAPT2 executable is a Linux binary and cannot run directly under Android/Termux Bionic.

## Attendance calculation

`Attendance % = Attended / (Attended + Not attended) × 100`

Officially off and unmarked classes are excluded. Subject percentages use the same rule.

## Verification note

`bash scripts/verify-source.sh` performs static source checks; it does not prove that the APK compiles or runs. An APK is considered built only after Gradle completes and the script finds the generated APK file.


## v2.0.2 reliability and usability update

- Added bounded retry with exponential backoff and jitter for temporary Gemini 5xx/service-capacity failures.
- Added Gemini 3.5 Flash-Lite as a fallback model after the primary Gemini 3.8 Flash is unavailable. A 429 quota/rate-limit response is surfaced directly instead of repeatedly retrying.
- Applied edge-to-edge system-bar and IME insets so the app header stays below Android status icons and the Gemini composer stays above the keyboard. Bottom navigation hides while typing in Gemini; the activity uses adjustResize.
- Increased bottom-navigation height, glyph size, labels and touch targets; increased the composer input and buttons.
- Removed custom temperature settings for Gemini 3.x and set a low thinking level with a bounded output size for predictable structured responses.
- Added a unique-match move-class action and rejected new/edit class actions that overlap another class in the same schedule occurrence.
- Expanded confirmed Gemini actions to include attendance marks, holidays, one-date class cancellation/restoration, notes and attendance-goal updates, in addition to routine edits. Actions require user review before they are applied.
- Failed prompts remain in chat with a Retry action.

Note: Gemini API availability depends on Google's service capacity and the API project's quota/permissions. Retry and fallback improve resilience but cannot guarantee 100% availability.

## Important Gemini action limits

- The assistant can read the app's current routine and attendance summary, then propose supported changes from a natural-language prompt.
- Routine actions include add, update, move, shift and period-duration changes. Attendance actions require an explicit date that is not in the future and an unambiguous class match.
- The app deliberately does not expose arbitrary Java execution or unrestricted Android/device control to Gemini. Android notification permission and other OS-level permissions remain under Android and the user's control.
- The app rejects overlapping add/edit/move requests. Past date-specific routine entries are excluded from bulk future edits, and historical attendance is not automatically rewritten.
- A user must review and confirm every generated action before the local database is changed.


## v2.1.0 navigation and stability update

- Android Back now dismisses the soft keyboard first when it is open.
- Back navigates through previously visited app sections and returns to Home instead of immediately closing the Activity.
- Pressing Back on Home opens an explicit Exit confirmation; the app closes only after tapping Exit.
- The six-section bottom navigation keeps its selected state and tab history while navigating.
- Gemini chat text, pending action preview and in-memory conversation remain available while switching between sections during the same app session.
- Existing local SQLite data, class scheduling, Gemini integration, reminders, attendance and routine editing remain in place. No Firebase setup was added.

## Back button behaviour

1. With the keyboard open: Back hides the keyboard.
2. From a non-Home tab: Back returns to the previously visited tab, or Home if no previous tab remains.
3. From Home: Back opens an Exit confirmation. Choose Stay in app or Exit.


## CLG MATE 2.1.0 — navigation fix

- The Android Back button now hides the soft keyboard first when it is open.
- From Gemini, Routine, Dates, Stats or Notes, Back returns to the previous visited section. If no previous section is available, it returns to Home.
- Back on Home opens an exit confirmation. The app closes only after the user chooses Exit.
- Android 13+ predictive/system back is handled through `OnBackInvokedDispatcher`; older Android versions use the Activity Back callback.
- The package/application ID remains `com.clgmate.app`, and the version code is increased to 8. Build and install as an app update over the existing CLG MATE installation. Do not uninstall the old app first if you need to retain its local database.

This release keeps all features from 2.0.2 and does not add Firebase or require a new account setup.


## v2.2.0 usability update

- Added Light, Dark and Use device theme options under the profile/settings screen.
- Added 12-hour (AM/PM) and 24-hour clock display options. All timetable edits and Gemini actions are normalized to internal 24-hour time values.
- Replaced the wide spreadsheet routine editor with day-by-day editable class cards designed for phone screens.
- Added profile photo selection and removal using Android's document picker; the selected URI permission is persisted locally.
- Added an Unmark attendance action. Clearing an attendance mark sets it back to pending without deleting the class note. Marking attendance now updates only the status field, so notes are preserved.
- Improved Gemini action precision by providing local class IDs in its context and preferring those IDs when updating a specific class. Gemini can also propose clearing an attendance mark.
- Added a clear result message when Gemini actions cannot be safely matched or validated; no unsupported change is reported as saved.

The app database schema and application ID remain unchanged. Install the new build over the existing app to retain local data. Do not uninstall the old app first.


## v2.4.0 — encrypted backup and recovery

- Added a validated, transaction-based JSON snapshot for Routine, Attendance, holidays and class-cancellation records. The Notes table is deliberately excluded and remains unchanged when a backup is restored.
- Added AES-256-GCM encrypted `.clgm` backup archives. A 10–128 character Backup Password is key-derived with PBKDF2; the device remembers it only as Android-Keystore-encrypted bytes in `noBackupFilesDir`. The password and any OAuth token are never included in the backup archive.
- Added Google Drive API v3 cloud backups in the private `appDataFolder` using only the `drive.appdata` scope. Automatic backup is debounced after important changes and scheduled approximately every 24 hours with WorkManager when network connectivity is available. Five recent cloud snapshots are retained.
- Added manual encrypted file Export/Import using Android's document picker. The destination can be a visible Google Drive folder or another document provider.
- Added restore validation: password authentication, archive format/version, path/duplicate-entry checks, size limits, allowed-setting validation, routine/attendance reference validation and SQLite integrity check before restoring the data tables in a transaction.
- Added Android Auto Backup snapshot generation for only the chosen data groups. The app does not include its full SQLite database or all shared preferences in system Auto Backup; this avoids accidentally backing up Notes or Gemini/Google credentials. On a fresh install, a valid system-restored snapshot is applied only if the selected local data tables are empty.
- Profile photos are copied from the selected Gallery URI into app-private `files/profile/` storage so they remain available to the app and can be restored on another device.
- Cloud backup can be disconnected without deleting existing remote files. Access tokens are requested transiently through Google Play services and are not saved in app preferences/database.

### Google Drive setup required

The source includes the Drive integration, but Google Drive access will not work until the app owner configures a Google Cloud project: enable Drive API, configure OAuth consent, add the Gmail account as a test user when the consent screen is in Testing, and create an Android OAuth client for package `com.clgmate.app` plus the SHA-1 of the APK signing certificate. There is no Firebase dependency and no `google-services.json` requirement. Follow `CLOUD-BACKUP-SETUP-BN.txt` for the Termux SHA-1 command and full setup instructions.

The automatic cloud copy is stored in Drive's hidden app-specific `appDataFolder`, not the normal Drive file list. The app also supports exporting a separately encrypted `.clgm` archive into a visible Drive folder. The appDataFolder is designed for app-specific data and can be deleted if the user removes the app's data/authorization from Google Drive, so keep a manual visible copy for important records.

### Backup and restore limits

- Encrypted archive size limit: 4 MB. Profile photo is compressed to JPEG and limited to 2 MB.
- Notes in the separate Notes section are not included; current Notes remain unchanged after restore.
- The same Backup Password is required to restore a Drive/manual backup on a new phone. It is not recoverable by the app if forgotten.
- Android Auto Backup is controlled by the Android backup service and is not immediate. Enable the device's Google/Android Backup setting. The system generally waits at least 24 hours after the previous backup and requires the device to be idle and on an allowed network. WorkManager cloud uploads are deferred until network/OS constraints permit; this is a backup feature, not real-time two-way sync.
- Changing the Backup Password does not re-encrypt older remote versions until the new-password upload succeeds. Older versions still require the old password.



## Build

Use `bash scripts/setup-termux.sh`, then `bash scripts/verify-source.sh` and `bash scripts/build-termux.sh`. The Termux build script pins Gradle 8.13 and verifies its official SHA-256 before use. A GitHub Actions build workflow is included under `.github/workflows/android-build.yml`.
