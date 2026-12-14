import { User } from 'firebase/auth';
import {
  collection,
  doc,
  getDoc,
  getDocs,
  limit,
  query,
  serverTimestamp,
  setDoc,
  updateDoc,
  where,
} from 'firebase/firestore';
import {
  AttendanceRecord,
  CancelledClassRecord,
  ClassItem,
  HolidayRecord,
  LocalDatabase,
  MigrationCheckpoint,
  SyncConflict,
} from '../types';
import { encryptBackupArchive, sha256Hex } from './backupCrypto';
import { db as firestoreDb, handleFirestoreError, OperationType } from './firebase';

export interface CloudSyncSummary {
  updatedDb: LocalDatabase;
  uploadedCount: number;
  downloadedCount: number;
  conflictCount: number;
  verified: boolean;
  message: string;
}

export function slugifySubject(raw: string): string {
  const base = raw
    .trim()
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '_')
    .replace(/^_+|_+$/g, '');
  return `subj_${(base || 'subject').slice(0, 110)}`;
}

export function clampStr(val: string | null | undefined, max: number): string {
  return (val ?? '').trim().slice(0, max);
}

/**
 * Pure conflict-aware merge helper (unit-testable without live Firestore).
 * Enforces:
 * - Empty cloud NEVER overwrites non-empty local data.
 * - Identical records do not create duplicates.
 * - Differing edits on the same syncId preserve local data and emit an explicit SyncConflict.
 */
export function mergeRoutineCollections(
  localClasses: ClassItem[],
  cloudClasses: Array<{
    syncId: string;
    dayOfWeek: number;
    specificDate: string;
    subject: string;
    teacher: string;
    room: string;
    startTime: string;
    endTime: string;
    reminderMinutes: number;
    deleted: boolean;
    clientUpdatedAt: number;
  }>,
  nextClassId: number
): {
  merged: ClassItem[];
  nextClassId: number;
  toUpload: ClassItem[];
  downloadedCount: number;
  conflicts: SyncConflict[];
} {
  const cloudBySyncId = new Map(cloudClasses.filter((c) => !c.deleted).map((c) => [c.syncId, c]));
  const localBySyncId = new Map(localClasses.map((c) => [c.syncId, c]));
  const merged: ClassItem[] = [...localClasses];
  const toUpload: ClassItem[] = [];
  const conflicts: SyncConflict[] = [];
  let nextId = nextClassId;
  let downloadedCount = 0;

  // Empty cloud protection: never delete/overwrite local items when cloud is empty
  for (const local of localClasses) {
    const remote = cloudBySyncId.get(local.syncId);
    if (!remote) {
      toUpload.push(local);
      continue;
    }
    const differs =
      remote.subject !== local.subject ||
      remote.startTime !== local.startTime ||
      remote.endTime !== local.endTime ||
      remote.dayOfWeek !== local.dayOfWeek ||
      (remote.specificDate || '') !== (local.specificDate || '');
    if (differs) {
      conflicts.push({
        id: `conf_routine_${local.syncId}`.slice(0, 120),
        entityType: 'routine',
        targetSyncId: local.syncId,
        localSummary: `${local.subject} (${local.startTime}–${local.endTime})`,
        cloudSummary: `${remote.subject} (${remote.startTime}–${remote.endTime})`,
        localPayload: { ...local },
        cloudPayload: { ...remote },
        resolution: 'PENDING',
        detectedAt: Date.now(),
      });
    } else if (local.updatedAt > remote.clientUpdatedAt) {
      toUpload.push(local);
    }
  }

  // Add non-conflicting remote classes missing locally
  if (cloudBySyncId.size > 0) {
    for (const remote of cloudBySyncId.values()) {
      if (!localBySyncId.has(remote.syncId)) {
        merged.push({
          id: nextId++,
          syncId: remote.syncId,
          dayOfWeek: remote.dayOfWeek,
          specificDate: remote.specificDate ? remote.specificDate : null,
          subject: remote.subject,
          teacher: remote.teacher,
          room: remote.room,
          startTime: remote.startTime,
          endTime: remote.endTime,
          reminderMinutes: remote.reminderMinutes,
          updatedAt: remote.clientUpdatedAt || Date.now(),
        });
        downloadedCount++;
      }
    }
  }

  return { merged, nextClassId: nextId, toUpload, downloadedCount, conflicts };
}

export function mergeAttendanceCollections(
  localAttendance: AttendanceRecord[],
  cloudAttendance: Array<{
    syncId: string;
    date: string;
    routineSyncId: string;
    status: number;
    classNote: string;
    clientUpdatedAt: number;
  }>,
  syncIdToClassId: Map<string, number>
): {
  merged: AttendanceRecord[];
  toUpload: AttendanceRecord[];
  downloadedCount: number;
  conflicts: SyncConflict[];
} {
  const keyOf = (date: string, routineSyncId: string) => `${date}__${routineSyncId}`;
  const cloudByKey = new Map(cloudAttendance.map((a) => [a.syncId, a]));
  const localByKey = new Map(localAttendance.map((a) => [keyOf(a.date, a.routineSyncId), a]));
  const merged = [...localAttendance];
  const toUpload: AttendanceRecord[] = [];
  const conflicts: SyncConflict[] = [];
  let downloadedCount = 0;

  for (const local of localAttendance) {
    const syncId = keyOf(local.date, local.routineSyncId);
    const remote = cloudByKey.get(syncId);
    if (!remote) {
      toUpload.push(local);
      continue;
    }
    if (remote.status !== local.status || (remote.classNote || '') !== (local.note || '')) {
      conflicts.push({
        id: `conf_attendance_${syncId}`.slice(0, 120),
        entityType: 'attendance',
        targetSyncId: syncId,
        localSummary: `${local.date} status=${local.status}${local.note ? ` (${local.note})` : ''}`,
        cloudSummary: `${remote.date} status=${remote.status}${remote.classNote ? ` (${remote.classNote})` : ''}`,
        localPayload: { ...local },
        cloudPayload: { ...remote },
        resolution: 'PENDING',
        detectedAt: Date.now(),
      });
    } else if (local.updatedAt > remote.clientUpdatedAt) {
      toUpload.push(local);
    }
  }

  if (cloudByKey.size > 0) {
    for (const remote of cloudByKey.values()) {
      if (!localByKey.has(remote.syncId)) {
        const localClassId = syncIdToClassId.get(remote.routineSyncId);
        if (localClassId) {
          merged.push({
            date: remote.date,
            classId: localClassId,
            routineSyncId: remote.routineSyncId,
            status: (remote.status >= 0 && remote.status <= 3 ? remote.status : 0) as 0 | 1 | 2 | 3,
            note: remote.classNote || '',
            updatedAt: remote.clientUpdatedAt || Date.now(),
          });
          downloadedCount++;
        }
      }
    }
  }

  return { merged, toUpload, downloadedCount, conflicts };
}

async function ensureUserRoot(user: User): Promise<void> {
  const path = `users/${user.uid}`;
  try {
    const ref = doc(firestoreDb, 'users', user.uid);
    const snap = await getDoc(ref);
    if (!snap.exists()) {
      await setDoc(ref, {
        ownerUid: user.uid,
        email: clampStr(user.email, 254),
        displayName: clampStr(user.displayName, 120),
        schemaVersion: 2,
        createdAt: serverTimestamp(),
        updatedAt: serverTimestamp(),
      });
    } else {
      await updateDoc(ref, {
        email: clampStr(user.email, 254),
        displayName: clampStr(user.displayName, 120),
        schemaVersion: 2,
        updatedAt: serverTimestamp(),
      });
    }
  } catch (error) {
    handleFirestoreError(error, OperationType.WRITE, path);
  }
}

async function upsertSubdoc(
  colPath: string,
  docId: string,
  createPayload: Record<string, unknown>,
  updatePayload: Record<string, unknown>
): Promise<void> {
  const fullPath = `${colPath}/${docId}`;
  try {
    const ref = doc(firestoreDb, colPath, docId);
    const snap = await getDoc(ref);
    if (!snap.exists()) {
      await setDoc(ref, {
        ...createPayload,
        createdAt: serverTimestamp(),
        updatedAt: serverTimestamp(),
      });
    } else {
      await updateDoc(ref, {
        ...updatePayload,
        updatedAt: serverTimestamp(),
      });
    }
  } catch (error) {
    handleFirestoreError(error, OperationType.WRITE, fullPath);
  }
}

/**
 * 8-Step Safe Guest-to-Google Migration & Offline-First Firestore Sync.
 * Strictly excludes Notes, Gemini API keys, and OAuth tokens.
 */
export async function runSafeMigrationAndSync(
  user: User,
  localDb: LocalDatabase
): Promise<CloudSyncSummary> {
  const uid = user.uid;
  const now = Date.now();

  // STEP 1 & 2: Create recoverable AES-256-GCM encrypted pre-migration local snapshot (if not already stored for this UID)
  let snapshotData = localDb.preMigrationSnapshots[uid];
  if (!snapshotData) {
    const autoRecoveryKey = `CLGMATE_MIG_${uid.slice(0, 12)}_SAFE`;
    snapshotData = await encryptBackupArchive(localDb, autoRecoveryKey);
  }
  const snapshotChecksum = await sha256Hex(snapshotData);

  // STEP 3: Count existing local records (Notes excluded)
  const expectedRoutines = localDb.classes.length;
  const expectedAttendance = localDb.attendance.length;
  const expectedHolidays = localDb.holidays.length;
  const expectedCancelled = localDb.cancelled.length;

  await ensureUserRoot(user);

  // STEP 4: Read existing cloud collections (scoped with ownerUid + limit for rule compliance)
  const fetchOwned = async (subcol: string) => {
    const colPath = `users/${uid}/${subcol}`;
    try {
      const q = query(
        collection(firestoreDb, colPath),
        where('ownerUid', '==', uid),
        limit(500)
      );
      const snap = await getDocs(q);
      return snap.docs.map((d) => ({ id: d.id, ...(d.data() as Record<string, any>) }));
    } catch (error) {
      handleFirestoreError(error, OperationType.LIST, colPath);
    }
  };

  const [cloudRoutines, cloudAttendance, cloudHolidays, cloudCancelled] = await Promise.all([
    fetchOwned('routines'),
    fetchOwned('attendance'),
    fetchOwned('holidays'),
    fetchOwned('cancelled'),
  ]);

  let uploadedCount = 0;
  let downloadedCount = 0;

  // STEP 5 & 6: Merge Routines with Empty-Cloud Protection & Conflict Preservation
  const routineMerge = mergeRoutineCollections(
    localDb.classes,
    cloudRoutines.map((r) => ({
      syncId: String(r.syncId || r.id),
      dayOfWeek: Number(r.dayOfWeek ?? 0),
      specificDate: String(r.specificDate ?? ''),
      subject: String(r.subject ?? ''),
      teacher: String(r.teacher ?? ''),
      room: String(r.room ?? ''),
      startTime: String(r.startTime ?? '09:00'),
      endTime: String(r.endTime ?? '10:00'),
      reminderMinutes: Number(r.reminderMinutes ?? 15),
      deleted: Boolean(r.deleted),
      clientUpdatedAt: Number(r.clientUpdatedAt ?? 0),
    })),
    localDb.nextClassId
  );
  downloadedCount += routineMerge.downloadedCount;

  const syncIdToClassId = new Map<string, number>();
  for (const c of routineMerge.merged) syncIdToClassId.set(c.syncId, c.id);

  // Upload non-conflicting routines + reminders + subjects
  const seenSubjects = new Set<string>();
  for (const cls of routineMerge.toUpload) {
    const routineFields = {
      localId: cls.id,
      dayOfWeek: cls.dayOfWeek,
      specificDate: cls.specificDate ?? '',
      subject: clampStr(cls.subject, 160),
      teacher: clampStr(cls.teacher, 120),
      room: clampStr(cls.room, 80),
      startTime: cls.startTime,
      endTime: cls.endTime,
      reminderMinutes: Math.max(0, Math.min(180, cls.reminderMinutes)),
      deleted: false,
      clientUpdatedAt: now,
    };
    await upsertSubdoc(
      `users/${uid}/routines`,
      cls.syncId,
      { ownerUid: uid, syncId: cls.syncId, ...routineFields },
      routineFields
    );
    uploadedCount++;

    const reminderFields = {
      minutesBefore: Math.max(0, Math.min(180, cls.reminderMinutes)),
      enabled: cls.reminderMinutes > 0,
      clientUpdatedAt: now,
    };
    await upsertSubdoc(
      `users/${uid}/reminders`,
      cls.syncId,
      { ownerUid: uid, routineSyncId: cls.syncId, ...reminderFields },
      reminderFields
    );

    const subjectId = slugifySubject(cls.subject);
    if (!seenSubjects.has(subjectId)) {
      seenSubjects.add(subjectId);
      const subFields = {
        name: clampStr(cls.subject, 160),
        teacher: clampStr(cls.teacher, 120),
        room: clampStr(cls.room, 80),
        clientUpdatedAt: now,
      };
      await upsertSubdoc(
        `users/${uid}/subjects`,
        subjectId,
        { ownerUid: uid, subjectId, ...subFields },
        subFields
      );
    }
  }

  // Merge Attendance
  const attMerge = mergeAttendanceCollections(
    localDb.attendance,
    cloudAttendance.map((a) => ({
      syncId: String(a.syncId || a.id),
      date: String(a.date ?? ''),
      routineSyncId: String(a.routineSyncId ?? ''),
      status: Number(a.status ?? 0),
      classNote: String(a.classNote ?? ''),
      clientUpdatedAt: Number(a.clientUpdatedAt ?? 0),
    })),
    syncIdToClassId
  );
  downloadedCount += attMerge.downloadedCount;

  for (const att of attMerge.toUpload) {
    const syncId = `${att.date}__${att.routineSyncId}`;
    const updFields = {
      status: att.status,
      classNote: clampStr(att.note, 500),
      localClassId: att.classId,
      clientUpdatedAt: now,
    };
    await upsertSubdoc(
      `users/${uid}/attendance`,
      syncId,
      {
        ownerUid: uid,
        syncId,
        date: att.date,
        routineSyncId: att.routineSyncId,
        ...updFields,
      },
      updFields
    );
    uploadedCount++;
  }

  // Merge Holidays
  const localHolidayMap = new Map(localDb.holidays.map((h) => [h.date, h]));
  const mergedHolidays: HolidayRecord[] = [...localDb.holidays];
  for (const h of localDb.holidays) {
    const updFields = {
      kind: h.kind,
      note: clampStr(h.note, 300),
      deleted: false,
      clientUpdatedAt: now,
    };
    await upsertSubdoc(
      `users/${uid}/holidays`,
      h.date,
      { ownerUid: uid, date: h.date, ...updFields },
      updFields
    );
    uploadedCount++;
  }
  for (const ch of cloudHolidays) {
    if (!ch.deleted && !localHolidayMap.has(String(ch.date))) {
      mergedHolidays.push({
        date: String(ch.date),
        kind: ch.kind === 'CLOSED' ? 'CLOSED' : 'OFFICIAL',
        note: String(ch.note ?? ''),
        updatedAt: Number(ch.clientUpdatedAt ?? now),
      });
      downloadedCount++;
    }
  }

  // Merge Cancelled Classes
  const localCancelledSet = new Set(localDb.cancelled.map((c) => `${c.date}__${c.routineSyncId}`));
  const mergedCancelled: CancelledClassRecord[] = [...localDb.cancelled];
  for (const c of localDb.cancelled) {
    const syncId = `${c.date}__${c.routineSyncId}`;
    const updFields = { cancelled: true, clientUpdatedAt: now };
    await upsertSubdoc(
      `users/${uid}/cancelled`,
      syncId,
      { ownerUid: uid, syncId, date: c.date, routineSyncId: c.routineSyncId, ...updFields },
      updFields
    );
    uploadedCount++;
  }
  for (const cc of cloudCancelled) {
    const key = String(cc.syncId || cc.id);
    if (cc.cancelled && !localCancelledSet.has(key)) {
      const classId = syncIdToClassId.get(String(cc.routineSyncId));
      if (classId) {
        mergedCancelled.push({
          date: String(cc.date),
          classId,
          routineSyncId: String(cc.routineSyncId),
          updatedAt: Number(cc.clientUpdatedAt ?? now),
        });
        downloadedCount++;
      }
    }
  }

  // Sync Profile & Non-Sensitive Settings (NEVER Notes, NEVER Gemini keys, NEVER OAuth tokens)
  const profileUpd = {
    studentName: clampStr(localDb.settings.studentName, 120),
    studentGroup: localDb.settings.studentGroup,
    attendanceGoal: Math.max(1, Math.min(100, localDb.settings.attendanceGoal)),
    clientUpdatedAt: now,
  };
  await upsertSubdoc(
    `users/${uid}/profile`,
    'main',
    { ownerUid: uid, ...profileUpd },
    profileUpd
  );

  const settingsUpd = {
    appearanceTheme: localDb.settings.appearanceTheme,
    timeFormat24: localDb.settings.timeFormat24,
    defaultReminderMinutes: localDb.settings.defaultReminderMinutes,
    remindersEnabled: localDb.settings.remindersEnabled,
    attendancePromptEnabled: localDb.settings.attendancePromptEnabled,
    reminderVibration: localDb.settings.reminderVibration,
    clientUpdatedAt: now,
  };
  await upsertSubdoc(
    `users/${uid}/settings`,
    'main',
    { ownerUid: uid, ...settingsUpd },
    settingsUpd
  );
  uploadedCount += 2;

  // Record any detected conflicts in Firestore without deleting either copy
  const newConflicts = [...routineMerge.conflicts, ...attMerge.conflicts];
  const existingConflictIds = new Set(localDb.conflicts.map((c) => c.id));
  const mergedConflicts = [...localDb.conflicts];
  for (const conflict of newConflicts) {
    if (!existingConflictIds.has(conflict.id)) {
      mergedConflicts.push(conflict);
      const ref = doc(firestoreDb, `users/${uid}/conflicts`, conflict.id);
      const existingSnap = await getDoc(ref);
      if (!existingSnap.exists()) {
        await setDoc(ref, {
          ownerUid: uid,
          conflictId: conflict.id,
          entityType: conflict.entityType,
          targetSyncId: conflict.targetSyncId,
          localSummary: clampStr(conflict.localSummary, 1000),
          cloudSummary: clampStr(conflict.cloudSummary, 1000),
          resolution: 'PENDING',
          createdAt: serverTimestamp(),
          updatedAt: serverTimestamp(),
        });
      }
    }
  }

  // STEP 7 & 8: Post-Upload Verification — query Firestore counts before marking VERIFIED_COMPLETE
  const [verRoutines, verAttendance, verHolidays, verCancelled] = await Promise.all([
    fetchOwned('routines'),
    fetchOwned('attendance'),
    fetchOwned('holidays'),
    fetchOwned('cancelled'),
  ]);

  const verified =
    verRoutines.length >= expectedRoutines &&
    verAttendance.length >= expectedAttendance &&
    verHolidays.length >= expectedHolidays &&
    verCancelled.length >= expectedCancelled;

  const pendingConflicts = mergedConflicts.filter((c) => c.resolution === 'PENDING').length;
  const migrationStatus: MigrationCheckpoint['status'] = !verified
    ? 'IN_PROGRESS'
    : pendingConflicts > 0
      ? 'CONFLICT_REVIEW'
      : 'VERIFIED_COMPLETE';

  const migFields = {
    status: migrationStatus,
    sourceDeviceId: 'web_companion',
    expectedRoutines,
    expectedAttendance,
    expectedHolidays,
    expectedCancelled,
    verifiedRoutines: verRoutines.length,
    verifiedAttendance: verAttendance.length,
    verifiedHolidays: verHolidays.length,
    verifiedCancelled: verCancelled.length,
    conflictCount: pendingConflicts,
  };
  await upsertSubdoc(
    `users/${uid}/migration`,
    'state',
    { ownerUid: uid, ...migFields },
    migFields
  );

  const checkpoint: MigrationCheckpoint = {
    uid,
    status: migrationStatus,
    snapshotCreatedAt: now,
    snapshotChecksum,
    expectedRoutines,
    expectedAttendance,
    expectedHolidays,
    expectedCancelled,
    verifiedRoutines: verRoutines.length,
    verifiedAttendance: verAttendance.length,
    verifiedHolidays: verHolidays.length,
    verifiedCancelled: verCancelled.length,
    conflictCount: pendingConflicts,
    updatedAt: now,
    lastError: '',
  };

  const updatedDb: LocalDatabase = {
    ...localDb,
    nextClassId: routineMerge.nextClassId,
    classes: routineMerge.merged,
    attendance: attMerge.merged,
    holidays: mergedHolidays,
    cancelled: mergedCancelled,
    conflicts: mergedConflicts,
    checkpoints: { ...localDb.checkpoints, [uid]: checkpoint },
    preMigrationSnapshots: { ...localDb.preMigrationSnapshots, [uid]: snapshotData },
    syncState: {
      status: pendingConflicts > 0 ? 'CONFLICT_REVIEW' : 'SYNCED',
      lastSyncAt: now,
      pendingCount: 0,
      lastError: '',
      activeUid: uid,
    },
  };

  const message =
    pendingConflicts > 0
      ? `Synced with ${pendingConflicts} conflict(s) preserved for your review. No records were deleted.`
      : `Verified ${verRoutines.length} routines, ${verAttendance.length} attendance marks, and ${verHolidays.length} holidays in Firebase Firestore.`;

  return {
    updatedDb,
    uploadedCount,
    downloadedCount,
    conflictCount: pendingConflicts,
    verified,
    message,
  };
}

export async function resolveConflictInCloud(
  user: User,
  conflict: SyncConflict,
  choice: 'KEEP_LOCAL' | 'KEEP_CLOUD',
  localDb: LocalDatabase
): Promise<LocalDatabase> {
  const uid = user.uid;
  const now = Date.now();
  const conflictPath = `users/${uid}/conflicts/${conflict.id}`;
  try {
    const ref = doc(firestoreDb, `users/${uid}/conflicts`, conflict.id);
    const snap = await getDoc(ref);
    if (snap.exists() && snap.data()?.resolution === 'PENDING') {
      await updateDoc(ref, {
        resolution: choice,
        updatedAt: serverTimestamp(),
      });
    }
  } catch (error) {
    handleFirestoreError(error, OperationType.UPDATE, conflictPath);
  }

  let nextDb = { ...localDb };
  if (choice === 'KEEP_CLOUD') {
    if (conflict.entityType === 'routine') {
      const cp = conflict.cloudPayload as Record<string, any>;
      nextDb = {
        ...nextDb,
        classes: nextDb.classes.map((c) =>
          c.syncId === conflict.targetSyncId
            ? {
                ...c,
                subject: String(cp.subject ?? c.subject),
                teacher: String(cp.teacher ?? c.teacher),
                room: String(cp.room ?? c.room),
                startTime: String(cp.startTime ?? c.startTime),
                endTime: String(cp.endTime ?? c.endTime),
                dayOfWeek: Number(cp.dayOfWeek ?? c.dayOfWeek),
                specificDate: cp.specificDate ? String(cp.specificDate) : null,
                updatedAt: now,
              }
            : c
        ),
      };
    } else if (conflict.entityType === 'attendance') {
      const cp = conflict.cloudPayload as Record<string, any>;
      nextDb = {
        ...nextDb,
        attendance: nextDb.attendance.map((a) =>
          `${a.date}__${a.routineSyncId}` === conflict.targetSyncId
            ? {
                ...a,
                status: Number(cp.status ?? a.status) as 0 | 1 | 2 | 3,
                note: String(cp.classNote ?? a.note),
                updatedAt: now,
              }
            : a
        ),
      };
    }
  } else {
    // KEEP_LOCAL: push local version to Firestore
    if (conflict.entityType === 'routine') {
      const local = nextDb.classes.find((c) => c.syncId === conflict.targetSyncId);
      if (local) {
        const upd = {
          localId: local.id,
          dayOfWeek: local.dayOfWeek,
          specificDate: local.specificDate ?? '',
          subject: clampStr(local.subject, 160),
          teacher: clampStr(local.teacher, 120),
          room: clampStr(local.room, 80),
          startTime: local.startTime,
          endTime: local.endTime,
          reminderMinutes: local.reminderMinutes,
          deleted: false,
          clientUpdatedAt: now,
        };
        await upsertSubdoc(
          `users/${uid}/routines`,
          local.syncId,
          { ownerUid: uid, syncId: local.syncId, ...upd },
          upd
        );
      }
    } else if (conflict.entityType === 'attendance') {
      const local = nextDb.attendance.find(
        (a) => `${a.date}__${a.routineSyncId}` === conflict.targetSyncId
      );
      if (local) {
        const upd = {
          status: local.status,
          classNote: clampStr(local.note, 500),
          localClassId: local.classId,
          clientUpdatedAt: now,
        };
        await upsertSubdoc(
          `users/${uid}/attendance`,
          conflict.targetSyncId,
          {
            ownerUid: uid,
            syncId: conflict.targetSyncId,
            date: local.date,
            routineSyncId: local.routineSyncId,
            ...upd,
          },
          upd
        );
      }
    }
  }

  const nextConflicts = nextDb.conflicts.map((c) =>
    c.id === conflict.id ? { ...c, resolution: choice } : c
  );
  const remaining = nextConflicts.filter((c) => c.resolution === 'PENDING').length;

  return {
    ...nextDb,
    conflicts: nextConflicts,
    syncState: {
      ...nextDb.syncState,
      status: remaining > 0 ? 'CONFLICT_REVIEW' : 'SYNCED',
      lastSyncAt: now,
    },
  };
}
