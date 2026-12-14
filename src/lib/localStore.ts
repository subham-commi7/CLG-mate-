import {
  AttendanceRecord,
  AttendanceStatus,
  ClassItem,
  LocalDatabase,
  ProfileSettings,
} from '../types';

export const LOCAL_STORAGE_KEY = 'clg_mate_local_db_v2';

export function createDefaultSettings(): ProfileSettings {
  return {
    studentName: '',
    studentGroup: 'D',
    attendanceGoal: 75,
    defaultReminderMinutes: 20,
    appearanceTheme: 'light',
    timeFormat24: true,
    remindersEnabled: true,
    attendancePromptEnabled: true,
    reminderVibration: true,
    photoDataUrl: '',
    updatedAt: Date.now(),
  };
}

export function createEmptyLocalDb(): LocalDatabase {
  return {
    schemaVersion: 2,
    nextClassId: 1,
    nextNoteId: 1,
    classes: [],
    attendance: [],
    holidays: [],
    cancelled: [],
    notes: [],
    settings: createDefaultSettings(),
    conflicts: [],
    checkpoints: {},
    syncState: {
      status: 'GUEST_MODE',
      lastSyncAt: 0,
      pendingCount: 0,
      lastError: '',
      activeUid: '',
    },
    preMigrationSnapshots: {},
  };
}

export function loadLocalDb(): LocalDatabase {
  try {
    const raw = localStorage.getItem(LOCAL_STORAGE_KEY);
    if (!raw) return createEmptyLocalDb();
    const parsed = JSON.parse(raw) as Partial<LocalDatabase>;
    const base = createEmptyLocalDb();
    return {
      ...base,
      ...parsed,
      schemaVersion: 2,
      settings: { ...base.settings, ...(parsed.settings ?? {}) },
      syncState: { ...base.syncState, ...(parsed.syncState ?? {}) },
      classes: Array.isArray(parsed.classes) ? parsed.classes : [],
      attendance: Array.isArray(parsed.attendance) ? parsed.attendance : [],
      holidays: Array.isArray(parsed.holidays) ? parsed.holidays : [],
      cancelled: Array.isArray(parsed.cancelled) ? parsed.cancelled : [],
      notes: Array.isArray(parsed.notes) ? parsed.notes : [],
      conflicts: Array.isArray(parsed.conflicts) ? parsed.conflicts : [],
      checkpoints: parsed.checkpoints && typeof parsed.checkpoints === 'object' ? parsed.checkpoints : {},
      preMigrationSnapshots:
        parsed.preMigrationSnapshots && typeof parsed.preMigrationSnapshots === 'object'
          ? parsed.preMigrationSnapshots
          : {},
    };
  } catch {
    return createEmptyLocalDb();
  }
}

export function saveLocalDb(db: LocalDatabase): void {
  localStorage.setItem(LOCAL_STORAGE_KEY, JSON.stringify(db));
}

export function formatIsoDate(date: Date): string {
  const y = date.getFullYear();
  const m = String(date.getMonth() + 1).padStart(2, '0');
  const d = String(date.getDate()).padStart(2, '0');
  return `${y}-${m}-${d}`;
}

export function dayOfWeekFromIso(iso: string): number {
  const [y, m, d] = iso.split('-').map(Number);
  if (!y || !m || !d) return 1;
  return new Date(y, m - 1, d).getDay() + 1; // 1=Sunday .. 7=Saturday (matches Java Calendar.DAY_OF_WEEK)
}

export function formatDisplayTime(hhmm: string, use24h: boolean): string {
  if (!/^\d{2}:\d{2}$/.test(hhmm)) return hhmm;
  const [hStr, mStr] = hhmm.split(':');
  const h = Number(hStr);
  const m = Number(mStr);
  if (use24h) return `${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}`;
  const displayHour = h % 12 === 0 ? 12 : h % 12;
  return `${displayHour}:${String(m).padStart(2, '0')} ${h < 12 ? 'AM' : 'PM'}`;
}

export function normalizeTime(value: string): string {
  const v = value.trim().toUpperCase();
  const m24 = v.match(/^(\d{1,2}):(\d{2})$/);
  if (m24) {
    const h = Number(m24[1]);
    const m = Number(m24[2]);
    if (h >= 0 && h <= 23 && m >= 0 && m <= 59) {
      return `${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}`;
    }
  }
  const m12 = v.match(/^(\d{1,2}):(\d{2})\s*(AM|PM)$/);
  if (m12) {
    let h = Number(m12[1]);
    const m = Number(m12[2]);
    const ap = m12[3];
    if (h >= 1 && h <= 12 && m >= 0 && m <= 59) {
      if (ap === 'PM' && h < 12) h += 12;
      if (ap === 'AM' && h === 12) h = 0;
      return `${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}`;
    }
  }
  return '';
}

export function computeAttendanceStats(db: LocalDatabase): {
  attended: number;
  missed: number;
  off: number;
  percentage: number;
  bySubject: Array<{
    subject: string;
    attended: number;
    missed: number;
    off: number;
    percentage: number;
  }>;
} {
  const classMap = new Map<number, ClassItem>();
  for (const c of db.classes) classMap.set(c.id, c);

  let attended = 0;
  let missed = 0;
  let off = 0;
  const subMap = new Map<string, { attended: number; missed: number; off: number }>();

  for (const rec of db.attendance) {
    const cls = classMap.get(rec.classId);
    const subjectName = cls?.subject ?? 'Unknown';
    if (!subMap.has(subjectName)) subMap.set(subjectName, { attended: 0, missed: 0, off: 0 });
    const entry = subMap.get(subjectName)!;
    if (rec.status === 1) {
      attended++;
      entry.attended++;
    } else if (rec.status === 2) {
      missed++;
      entry.missed++;
    } else if (rec.status === 3) {
      off++;
      entry.off++;
    }
  }

  const counted = attended + missed;
  const percentage = counted === 0 ? 0 : Math.round((attended * 100) / counted);

  const bySubject = Array.from(subMap.entries())
    .map(([subject, s]) => {
      const c = s.attended + s.missed;
      return {
        subject,
        attended: s.attended,
        missed: s.missed,
        off: s.off,
        percentage: c === 0 ? 0 : Math.round((s.attended * 100) / c),
      };
    })
    .sort((a, b) => a.subject.localeCompare(b.subject));

  return { attended, missed, off, percentage, bySubject };
}

export function getClassesForDate(db: LocalDatabase, isoDate: string): ClassItem[] {
  const dow = dayOfWeekFromIso(isoDate);
  return db.classes
    .filter((c) => c.specificDate === isoDate || (!c.specificDate && c.dayOfWeek === dow))
    .sort((a, b) => a.startTime.localeCompare(b.startTime));
}

export function getAttendanceRecord(
  db: LocalDatabase,
  isoDate: string,
  classId: number
): AttendanceRecord | undefined {
  return db.attendance.find((a) => a.date === isoDate && a.classId === classId);
}

/**
 * Marks or unmarks attendance while strictly preserving any existing class note (v2.2.0 invariant).
 */
export function setAttendanceStatusPreservingNote(
  db: LocalDatabase,
  isoDate: string,
  classItem: ClassItem,
  status: AttendanceStatus
): LocalDatabase {
  const idx = db.attendance.findIndex((a) => a.date === isoDate && a.classId === classItem.id);
  const now = Date.now();
  const next = [...db.attendance];
  if (idx >= 0) {
    next[idx] = { ...next[idx], status, updatedAt: now };
  } else {
    next.push({
      date: isoDate,
      classId: classItem.id,
      routineSyncId: classItem.syncId,
      status,
      note: '',
      updatedAt: now,
    });
  }
  return {
    ...db,
    attendance: next,
    syncState: { ...db.syncState, pendingCount: db.syncState.pendingCount + 1 },
  };
}

export function setAttendanceNotePreservingStatus(
  db: LocalDatabase,
  isoDate: string,
  classItem: ClassItem,
  note: string
): LocalDatabase {
  const idx = db.attendance.findIndex((a) => a.date === isoDate && a.classId === classItem.id);
  const now = Date.now();
  const next = [...db.attendance];
  if (idx >= 0) {
    next[idx] = { ...next[idx], note: note.slice(0, 500), updatedAt: now };
  } else {
    next.push({
      date: isoDate,
      classId: classItem.id,
      routineSyncId: classItem.syncId,
      status: 0,
      note: note.slice(0, 500),
      updatedAt: now,
    });
  }
  return {
    ...db,
    attendance: next,
    syncState: { ...db.syncState, pendingCount: db.syncState.pendingCount + 1 },
  };
}

export function exportRoutineToCsv(classes: ClassItem[]): string {
  const days = ['One-day', 'Sunday', 'Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday'];
  const esc = (v: string) => `"${v.replace(/"/g, '""')}"`;
  const lines = ['Day,Date,Start,End,Subject,Teacher,Room,ReminderMinutes'];
  for (const c of classes) {
    lines.push(
      [
        days[c.dayOfWeek] ?? 'One-day',
        c.specificDate ?? '',
        c.startTime,
        c.endTime,
        c.subject,
        c.teacher,
        c.room,
        String(c.reminderMinutes),
      ]
        .map(esc)
        .join(',')
    );
  }
  return lines.join('\n');
}
