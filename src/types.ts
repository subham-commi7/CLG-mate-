export type TabId = 'Today' | 'Timetable' | 'Gemini' | 'Dates' | 'Stats' | 'Notes';

export type AppearanceTheme = 'light' | 'dark' | 'system';

export type StudentGroup = 'A' | 'B' | 'C' | 'D';

export type AttendanceStatus = 0 | 1 | 2 | 3; // 0=unmarked, 1=attended, 2=missed, 3=officially off

export interface ClassItem {
  id: number;
  syncId: string;
  dayOfWeek: number; // 0 = date-specific, 1 = Sunday .. 7 = Saturday
  specificDate: string | null; // YYYY-MM-DD or null
  subject: string;
  teacher: string;
  room: string;
  startTime: string; // HH:mm
  endTime: string; // HH:mm
  reminderMinutes: number;
  updatedAt: number;
}

export interface AttendanceRecord {
  date: string; // YYYY-MM-DD
  classId: number;
  routineSyncId: string;
  status: AttendanceStatus;
  note: string;
  updatedAt: number;
}

export interface HolidayRecord {
  date: string; // YYYY-MM-DD
  kind: 'OFFICIAL' | 'CLOSED';
  note: string;
  updatedAt: number;
}

export interface CancelledClassRecord {
  date: string; // YYYY-MM-DD
  classId: number;
  routineSyncId: string;
  updatedAt: number;
}

export interface NoteItem {
  id: number;
  title: string;
  body: string;
  date: string;
  subject: string;
}

export interface ProfileSettings {
  studentName: string;
  studentGroup: StudentGroup;
  attendanceGoal: number;
  defaultReminderMinutes: number;
  appearanceTheme: AppearanceTheme;
  timeFormat24: boolean;
  remindersEnabled: boolean;
  attendancePromptEnabled: boolean;
  reminderVibration: boolean;
  photoDataUrl: string;
  updatedAt: number;
}

export interface SyncConflict {
  id: string;
  entityType: 'routine' | 'attendance' | 'holiday' | 'cancelled' | 'profile' | 'settings';
  targetSyncId: string;
  localSummary: string;
  cloudSummary: string;
  localPayload: Record<string, unknown>;
  cloudPayload: Record<string, unknown>;
  resolution: 'PENDING' | 'KEEP_LOCAL' | 'KEEP_CLOUD';
  detectedAt: number;
}

export interface MigrationCheckpoint {
  uid: string;
  status: 'IDLE' | 'IN_PROGRESS' | 'VERIFYING' | 'VERIFIED_COMPLETE' | 'CONFLICT_REVIEW';
  snapshotCreatedAt: number;
  snapshotChecksum: string;
  expectedRoutines: number;
  expectedAttendance: number;
  expectedHolidays: number;
  expectedCancelled: number;
  verifiedRoutines: number;
  verifiedAttendance: number;
  verifiedHolidays: number;
  verifiedCancelled: number;
  conflictCount: number;
  updatedAt: number;
  lastError: string;
}

export interface SyncStatusState {
  status: 'GUEST_MODE' | 'SYNCING' | 'SYNCED' | 'PENDING_RETRY' | 'CONFLICT_REVIEW';
  lastSyncAt: number;
  pendingCount: number;
  lastError: string;
  activeUid: string;
}

export interface LocalDatabase {
  schemaVersion: 2;
  nextClassId: number;
  nextNoteId: number;
  classes: ClassItem[];
  attendance: AttendanceRecord[];
  holidays: HolidayRecord[];
  cancelled: CancelledClassRecord[];
  notes: NoteItem[]; // STRICTLY LOCAL ONLY — NEVER UPLOADED TO FIREBASE
  settings: ProfileSettings;
  conflicts: SyncConflict[];
  checkpoints: Record<string, MigrationCheckpoint>;
  syncState: SyncStatusState;
  preMigrationSnapshots: Record<string, string>; // uid -> base64 encrypted .clgm
}

export interface GeminiAction {
  type: string;
  day?: string;
  date?: string;
  new_day?: string;
  new_date?: string;
  start_time?: string;
  end_time?: string;
  subject?: string;
  teacher?: string;
  room?: string;
  match_class_id?: number;
  match_subject?: string;
  match_start_time?: string;
  status?: string;
  note?: string;
  title?: string;
  body?: string;
  duration_minutes?: number;
  offset_minutes?: number;
  percentage?: number;
  group?: string;
}

export const DAY_NAMES = [
  'Sunday',
  'Monday',
  'Tuesday',
  'Wednesday',
  'Thursday',
  'Friday',
  'Saturday',
] as const;

export const ATTENDED = 1 as const;
export const MISSED = 2 as const;
export const OFF = 3 as const;
