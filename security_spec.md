# CLG MATE Firestore Security Specification (Phase 0)

## 1. Data Invariants

1. **Strict Per-User Isolation (Zero Cross-Account Access)**: Every document under `/users/{userId}` and every subcollection (`profile`, `settings`, `routines`, `attendance`, `holidays`, `cancelled`, `subjects`, `reminders`, `migration`, `conflicts`) is readable and writable **only** when `request.auth != null`, `request.auth.token.email_verified == true`, `request.auth.uid == userId`, and `ownerUid == request.auth.uid`.
2. **Master Gate Parent Check**: All subcollection single-document writes verify the existence and ownership of the parent `/users/{userId}` document (`exists(/databases/$(database)/documents/users/$(userId)) && get(...).data.ownerUid == request.auth.uid`).
3. **Notes & Secrets Never Stored in Cloud**: No rule exists for `/users/{userId}/notes/{noteId}` or any secret storage path; the default-deny catch-all (`match /{document=**}`) rejects all writes to notes or unknown collections. Strict `hasOnly(...)` field allowlists reject `geminiApiKey`, `accessToken`, `refreshToken`, `password`, or shadow fields on every entity.
4. **Immutable Ownership & Temporal Integrity**: `ownerUid` and `createdAt` cannot be modified after creation. `createdAt == request.time` on `create`, and `updatedAt == request.time` on both `create` and `update`.
5. **Terminal State Locking**: Once a `SyncConflict` document transitions from `PENDING` to `KEEP_LOCAL` or `KEEP_CLOUD`, it cannot be overwritten back or modified further.
6. **Path ID & Boundary Hardening**: Every single-document operation validates `isValidId()` (`^[a-zA-Z0-9_\-]+$`, 1–128 chars), and every string/integer/enum field is strictly type- and size-bounded.
7. **Secure List Queries**: Every `allow list` explicitly checks `isVerifiedOwner(userId) && resource.data.ownerUid == request.auth.uid` — never delegating authorization to client query filters.

## 2. The "Dirty Dozen" Adversarial Payloads (Must All Return `PERMISSION_DENIED`)

1. **Cross-User Read (PII Leak)**: User B (`uid_b`) attempts `get` on `/users/uid_a/profile/main`.
2. **Cross-User List (Data Scraping)**: User B (`uid_b`) attempts `list` on `/users/uid_a/attendance`.
3. **Unauthenticated Write**: `request.auth == null` attempts `create` on `/users/uid_a/routines/cls_1`.
4. **Unverified Email Spoofing**: User A with `email_verified: false` attempts `create` on `/users/uid_a/profile/main`.
5. **Identity Spoofing on Create**: User A attempts `create` on `/users/uid_a/routines/cls_1` with `{ ownerUid: "uid_b", ... }`.
6. **Owner Escalation on Update**: User A attempts `update` on `/users/uid_a/routines/cls_1` changing `ownerUid` or `createdAt`.
7. **Shadow Field Injection (Secret Exfiltration)**: User A attempts `create` on `/users/uid_a/settings/main` with extra field `geminiApiKey: "AIza..."` or `refreshToken: "1//..."`.
8. **Excluded Notes Upload**: User A attempts `create` on `/users/uid_a/notes/note_1` (must hit default-deny catch-all).
9. **ID Poisoning / Oversized Document ID**: User A attempts `create` on `/users/uid_a/routines/bad$id..with..spaces` or a 200-character ID.
10. **Value Poisoning / Denial of Wallet**: User A attempts `update` on `/users/uid_a/attendance/2026-12-14__cls_1` with `status: 99` or a 5,000-character `classNote`.
11. **Client Timestamp Forgery**: User A attempts `create` on `/users/uid_a/holidays/2026-12-25` with a forged client timestamp instead of `request.time`.
12. **Terminal State Violation**: User A attempts `update` on `/users/uid_a/conflicts/conf_1` after `resolution` is already `KEEP_LOCAL`.
