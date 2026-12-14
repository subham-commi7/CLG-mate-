# CLG MATE v2.5.0 — Database Migration & Recovery Guide

## 1. Backward-Compatible SQLite Upgrade (`clg_mate.db` v1 → v2)

- **Application ID**: `com.clgmate.app` (unchanged)
- **Database File**: `clg_mate.db` (unchanged)
- **Original Tables Preserved Intact**: `classes`, `attendance`, `holidays`, `cancelled`, `notes`
- **Upgrade Strategy**: `AppDb.onUpgrade(db, 1, 2)` is strictly additive (`CREATE TABLE IF NOT EXISTS` inside a transaction). No existing table or row is ever dropped, cleared, or recreated.
- **New Additive Tables**:
  - `sync_meta`: maps local SQLite keys to deterministic Firestore `sync_id` values and tracks `pending_upload` / `synced_at`.
  - `sync_conflicts`: stores conflicting local vs. cloud edits so nothing is silently overwritten or deleted.
  - `migration_checkpoints`: persists resumable Guest-to-Google migration progress per Firebase `uid`.
- **v2.4.0 `.clgm` Backup Compatibility**: `AppDb.validateBackupSnapshot()` accepts both `schemaVersion = 1` (v2.4.0 backups) and `schemaVersion = 2` (v2.5.0 backups).

## 2. Eight-Step Safe Guest-to-Google Migration

When an existing Guest user signs in with Google in Profile & Settings:

1. **Read Local SQLite**: Reads `classes`, `attendance`, `holidays`, `cancelled`, and non-sensitive profile/settings. (`notes`, Gemini API keys, and OAuth tokens are strictly excluded.)
2. **Pre-Migration Encrypted Snapshot**: Creates a recoverable AES-256-GCM `.clgm` archive under `noBackupFilesDir/pre_migration_snapshots/pre_migration_<uid>_<timestamp>.clgm`.
3. **Record Count & Checkpoint**: Counts every local record and writes an `IN_PROGRESS` checkpoint to `migration_checkpoints`.
4. **Cloud Inspection**: Checks Firestore collections under `users/{uid}/...` in database `ai-studio-clgmate-9c288ad5-3693-49aa-abb7-1fbac9778350`.
5. **Empty-Cloud Protection**: If Firestore is empty, local SQLite records are uploaded using stable idempotent document IDs (`cls_<id>`, `<date>__<routineSyncId>`, `<date>`). Local SQLite is never cleared or overwritten.
6. **Conflict-Preserving Merge**: If Firestore already has data on that Google account, non-conflicting records are merged by stable ID; conflicting records keep local SQLite intact and are recorded in `sync_conflicts` and `users/{uid}/conflicts/` for explicit user review.
7. **Resumable Progress**: Interrupted uploads (network loss or app close) resume cleanly on next sync without duplicating records.
8. **Post-Upload Verification**: Queries Firestore collection counts and only marks migration `VERIFIED_COMPLETE` when cloud counts cover all expected local records.

## 3. Privacy Exclusions (Enforced by Both Client & `firestore.rules`)

Never uploaded to Firebase:
- `notes` table (blocked at rules layer via default-deny catch-all)
- Gemini API keys (`GeminiKeyVault`)
- Google OAuth access/refresh tokens
- `.clgm` backup passwords
- Temporary cache files

## 4. Emergency Recovery Procedure

If anything unexpected occurs on any device:
1. Open **Profile & Settings → Cloud backup & restore → Import encrypted backup file** to restore your manual `.clgm` export.
2. Pre-migration snapshots remain stored locally in app-private `noBackupFilesDir/pre_migration_snapshots/`.
3. Signing out of Google returns safely to Guest Mode without deleting a single local record.
