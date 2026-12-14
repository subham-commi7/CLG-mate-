import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import {
  computeAttendanceStats,
  createEmptyLocalDb,
  setAttendanceNotePreservingStatus,
  setAttendanceStatusPreservingNote,
} from '../src/lib/localStore';
import {
  buildPrivacySafeSnapshot,
  decryptBackupArchive,
  encryptBackupArchive,
} from '../src/lib/backupCrypto';
import {
  mergeAttendanceCollections,
  mergeRoutineCollections,
  slugifySubject,
} from '../src/lib/syncEngine';
import { ATTENDED, ClassItem, MISSED, OFF } from '../src/types';

const sampleClass: ClassItem = {
  id: 1,
  syncId: 'cls_1_abc',
  dayOfWeek: 2,
  specificDate: null,
  subject: 'Pharmaceutics I',
  teacher: 'Dr. Sen',
  room: 'Room 204',
  startTime: '09:00',
  endTime: '10:00',
  reminderMinutes: 20,
  updatedAt: 1700000000000,
};

describe('CLG MATE Attendance & Regression Logic', () => {
  it('excludes Officially Off and unmarked classes from attendance percentage', () => {
    let db = createEmptyLocalDb();
    db.classes = [sampleClass];
    db = setAttendanceStatusPreservingNote(db, '2026-12-01', sampleClass, ATTENDED);
    db = setAttendanceStatusPreservingNote(db, '2026-12-02', sampleClass, MISSED);
    db = setAttendanceStatusPreservingNote(db, '2026-12-03', sampleClass, OFF);
    db = setAttendanceStatusPreservingNote(db, '2026-12-04', sampleClass, 0);

    const stats = computeAttendanceStats(db);
    expect(stats.attended).toBe(1);
    expect(stats.missed).toBe(1);
    expect(stats.off).toBe(1);
    expect(stats.percentage).toBe(50);
  });

  it('preserves class notes when marking and unmarking attendance', () => {
    let db = createEmptyLocalDb();
    db.classes = [sampleClass];
    db = setAttendanceStatusPreservingNote(db, '2026-12-10', sampleClass, ATTENDED);
    db = setAttendanceNotePreservingStatus(db, '2026-12-10', sampleClass, 'Chapter 3 lab viva');
    db = setAttendanceStatusPreservingNote(db, '2026-12-10', sampleClass, 0);

    expect(db.attendance[0].status).toBe(0);
    expect(db.attendance[0].note).toBe('Chapter 3 lab viva');
  });
});

describe('Privacy & Encrypted Pre-Migration Snapshot (.clgm)', () => {
  it('excludes Notes and profile photo blobs from cloud/backup snapshots', () => {
    const db = createEmptyLocalDb();
    db.classes = [sampleClass];
    db.notes = [
      { id: 1, title: 'Private diary', body: 'Do not upload', date: '2026-12-14', subject: '' },
    ];
    const snap = buildPrivacySafeSnapshot(db) as unknown as Record<string, unknown>;
    expect(snap).not.toHaveProperty('notes');
    expect((snap.settings as Record<string, unknown>)).not.toHaveProperty('photoDataUrl');
  });

  it('encrypts and decrypts AES-256-GCM archives and rejects wrong passwords', async () => {
    const db = createEmptyLocalDb();
    db.classes = [sampleClass];
    const archive = await encryptBackupArchive(db, 'SafeBackupPass123!');
    const restored = await decryptBackupArchive(archive, 'SafeBackupPass123!');
    expect(restored.classes).toHaveLength(1);
    expect(restored.classes[0].subject).toBe('Pharmaceutics I');

    await expect(decryptBackupArchive(archive, 'WrongPassword999!')).rejects.toThrow();
  });
});

describe('Safe Guest-to-Google Migration & Offline Sync Protection', () => {
  it('EMPTY-CLOUD PROTECTION: never overwrites non-empty local routines with empty cloud', () => {
    const res = mergeRoutineCollections([sampleClass], [], 2);
    expect(res.merged).toHaveLength(1);
    expect(res.toUpload).toHaveLength(1);
    expect(res.conflicts).toHaveLength(0);
  });

  it('IDEMPOTENCY: repeated sync with matching cloud data creates zero duplicates', () => {
    const cloudMirror = [
      {
        syncId: sampleClass.syncId,
        dayOfWeek: sampleClass.dayOfWeek,
        specificDate: '',
        subject: sampleClass.subject,
        teacher: sampleClass.teacher,
        room: sampleClass.room,
        startTime: sampleClass.startTime,
        endTime: sampleClass.endTime,
        reminderMinutes: sampleClass.reminderMinutes,
        deleted: false,
        clientUpdatedAt: sampleClass.updatedAt,
      },
    ];
    const first = mergeRoutineCollections([sampleClass], cloudMirror, 2);
    const second = mergeRoutineCollections(first.merged, cloudMirror, first.nextClassId);
    expect(second.merged).toHaveLength(1);
    expect(second.toUpload).toHaveLength(0);
    expect(second.conflicts).toHaveLength(0);
  });

  it('CONFLICT PRESERVATION: preserves local record and emits explicit conflict instead of silent overwrite', () => {
    const conflictingCloud = [
      {
        syncId: sampleClass.syncId,
        dayOfWeek: 2,
        specificDate: '',
        subject: 'Pharmaceutical Chemistry (Cloud Edit)',
        teacher: 'Dr. Roy',
        room: 'Room 101',
        startTime: '11:00',
        endTime: '12:00',
        reminderMinutes: 15,
        deleted: false,
        clientUpdatedAt: 1800000000000,
      },
    ];
    const res = mergeRoutineCollections([sampleClass], conflictingCloud, 2);
    expect(res.merged).toHaveLength(1);
    expect(res.merged[0].subject).toBe('Pharmaceutics I'); // local kept intact!
    expect(res.conflicts).toHaveLength(1);
    expect(res.conflicts[0].resolution).toBe('PENDING');
  });

  it('merges non-conflicting remote attendance without overwriting local attendance conflicts', () => {
    const syncMap = new Map([[sampleClass.syncId, sampleClass.id]]);
    const localAtt = [
      {
        date: '2026-12-10',
        classId: 1,
        routineSyncId: sampleClass.syncId,
        status: ATTENDED,
        note: 'Local note',
        updatedAt: 1700000000000,
      },
    ];
    const cloudAtt = [
      {
        syncId: `2026-12-10__${sampleClass.syncId}`,
        date: '2026-12-10',
        routineSyncId: sampleClass.syncId,
        status: MISSED,
        classNote: 'Cloud note',
        clientUpdatedAt: 1700000005000,
      },
      {
        syncId: `2026-12-11__${sampleClass.syncId}`,
        date: '2026-12-11',
        routineSyncId: sampleClass.syncId,
        status: ATTENDED,
        classNote: '',
        clientUpdatedAt: 1700000005000,
      },
    ];
    const res = mergeAttendanceCollections(localAtt, cloudAtt, syncMap);
    expect(res.merged).toHaveLength(2);
    expect(res.downloadedCount).toBe(1);
    expect(res.conflicts).toHaveLength(1);
    expect(res.merged.find((a) => a.date === '2026-12-10')?.status).toBe(ATTENDED);
  });

  it('generates Firestore-rules-compliant subject slugs', () => {
    const slug = slugifySubject('Pharmaceutics I (BP103T) - Lab!');
    expect(slug).toMatch(/^[a-zA-Z0-9_-]+$/);
    expect(slug.length).toBeLessThanOrEqual(128);
  });
});

describe('Firestore Security Rules Dirty Dozen Static Invariants', () => {
  const rulesText = fs.readFileSync(path.resolve(process.cwd(), 'firestore.rules'), 'utf-8');

  it('enforces default-deny catch-all and excludes notes collection', () => {
    expect(rulesText).toContain('match /{document=**}');
    expect(rulesText).toContain('allow read, write: if false;');
    expect(rulesText).not.toContain('match /notes/');
  });

  it('enforces verified user + ownerUid per-user isolation + server request.time timestamps', () => {
    expect(rulesText).toContain('request.auth.token.email_verified == true');
    expect(rulesText).toContain('request.auth.uid == userId');
    expect(rulesText).toContain('data.createdAt == request.time');
    expect(rulesText).toContain('data.updatedAt == request.time');
  });

  it('enforces terminal state locking on resolved sync conflicts and strict field allowlists', () => {
    expect(rulesText).toContain("existing().resolution == 'PENDING'");
    expect(rulesText).toContain("incoming().resolution in ['KEEP_LOCAL', 'KEEP_CLOUD']");
    expect(rulesText).toContain('hasValidParentAccount(userId)');
    expect(rulesText).not.toContain('geminiApiKey');
    expect(rulesText).not.toContain('refreshToken');
  });
});
