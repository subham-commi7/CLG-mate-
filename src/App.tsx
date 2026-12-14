import React, { useEffect, useMemo, useRef, useState } from 'react';
import { onAuthStateChanged, signInWithPopup, signOut, User } from 'firebase/auth';
import {
  BarChart3,
  Bell,
  CalendarDays,
  Camera,
  Check,
  Cloud,
  CloudOff,
  Download,
  Home,
  NotebookPen,
  Plus,
  RefreshCw,
  RotateCcw,
  Send,
  Sparkles,
  Table2,
  Trash2,
  X,
} from 'lucide-react';
import {
  ATTENDED,
  ClassItem,
  DAY_NAMES,
  GeminiAction,
  LocalDatabase,
  MISSED,
  OFF,
  ProfileSettings,
  SyncConflict,
  TabId,
} from './types';
import { auth, googleProvider } from './lib/firebase';
import {
  computeAttendanceStats,
  dayOfWeekFromIso,
  exportRoutineToCsv,
  formatDisplayTime,
  formatIsoDate,
  getAttendanceRecord,
  getClassesForDate,
  loadLocalDb,
  normalizeTime,
  saveLocalDb,
  setAttendanceNotePreservingStatus,
  setAttendanceStatusPreservingNote,
} from './lib/localStore';
import { resolveConflictInCloud, runSafeMigrationAndSync } from './lib/syncEngine';
import { ProfileSettingsModal } from './components/ProfileSettingsModal';

interface ChatMessage {
  fromUser: boolean;
  text: string;
}

const TEMPLATES = [
  { name: 'Lecture class', subject: 'Lecture subject', room: '', start: '09:00', end: '10:00' },
  { name: 'Practical / Lab', subject: 'Practical subject', room: 'Lab', start: '11:00', end: '13:00' },
  { name: 'Tutorial', subject: 'Tutorial subject', room: '', start: '14:00', end: '15:00' },
  { name: 'Seminar / Workshop', subject: 'Seminar topic', room: '', start: '15:00', end: '16:00' },
  { name: 'Custom blank class', subject: '', room: '', start: '09:00', end: '10:00' },
];

export const App: React.FC = () => {
  const [localDb, setLocalDb] = useState<LocalDatabase>(() => loadLocalDb());
  const [activeTab, setActiveTab] = useState<TabId>('Today');
  const [selectedDate, setSelectedDate] = useState<string>(() => formatIsoDate(new Date()));
  const [rangeStart, setRangeStart] = useState<string>(() => formatIsoDate(new Date()));
  const [rangeEnd, setRangeEnd] = useState<string>(() => formatIsoDate(new Date()));
  const [holidayNote, setHolidayNote] = useState('');
  const [holidayKind, setHolidayKind] = useState<'OFFICIAL' | 'CLOSED'>('OFFICIAL');

  // Firebase Auth & Sync state
  const [firebaseUser, setFirebaseUser] = useState<User | null>(null);
  const [authReady, setAuthReady] = useState(false);
  const [syncBusy, setSyncBusy] = useState(false);
  const [toast, setToast] = useState<string>('');

  // Modals
  const [settingsOpen, setSettingsOpen] = useState(false);
  const [classModal, setClassModal] = useState<{
    open: boolean;
    editing: ClassItem | null;
    dateOnly: boolean;
  }>({ open: false, editing: null, dateOnly: true });
  const [classNoteModal, setClassNoteModal] = useState<{
    open: boolean;
    item: ClassItem | null;
    note: string;
  }>({ open: false, item: null, note: '' });
  const [noteModalOpen, setNoteModalOpen] = useState(false);
  const [newNoteTitle, setNewNoteTitle] = useState('');
  const [newNoteSubject, setNewNoteSubject] = useState('');
  const [newNoteBody, setNewNoteBody] = useState('');

  // Class form state
  const [clsSubject, setClsSubject] = useState('');
  const [clsTeacher, setClsTeacher] = useState('');
  const [clsRoom, setClsRoom] = useState('');
  const [clsStart, setClsStart] = useState('09:00');
  const [clsEnd, setClsEnd] = useState('10:00');
  const [clsScheduleType, setClsScheduleType] = useState<'date' | 'weekly'>('weekly');
  const [clsWeekday, setClsWeekday] = useState<number>(2);
  const [clsReminder, setClsReminder] = useState<number>(20);

  // Gemini state
  const [chatHistory, setChatHistory] = useState<ChatMessage[]>([]);
  const [geminiPrompt, setGeminiPrompt] = useState('');
  const [geminiBusy, setGeminiBusy] = useState(false);
  const [pendingActions, setPendingActions] = useState<GeminiAction[]>([]);
  const [lastFailedPrompt, setLastFailedPrompt] = useState('');
  const [scannedClasses, setScannedClasses] = useState<
    Array<{
      day: string;
      date: string;
      start_time: string;
      end_time: string;
      subject: string;
      teacher: string;
      room: string;
    }>
  >([]);

  const syncTimerRef = useRef<number | null>(null);
  const latestDbRef = useRef<LocalDatabase>(localDb);
  latestDbRef.current = localDb;

  const showToast = (msg: string) => {
    setToast(msg);
    window.setTimeout(() => {
      setToast((curr) => (curr === msg ? '' : curr));
    }, 4000);
  };

  // Persist local database immediately on every change (offline-first source of truth)
  useEffect(() => {
    saveLocalDb(localDb);
  }, [localDb]);

  // Listen to Firebase Auth state
  useEffect(() => {
    const unsub = onAuthStateChanged(auth, (user) => {
      setFirebaseUser(user);
      setAuthReady(true);
    });
    return unsub;
  }, []);

  // Debounced auto-sync when signed in and local changes are pending
  useEffect(() => {
    if (!authReady || !firebaseUser || syncBusy) return;
    if (localDb.syncState.pendingCount <= 0) return;
    if (syncTimerRef.current) window.clearTimeout(syncTimerRef.current);
    syncTimerRef.current = window.setTimeout(() => {
      void executeSync(firebaseUser, true);
    }, 3000);
    return () => {
      if (syncTimerRef.current) window.clearTimeout(syncTimerRef.current);
    };
  }, [authReady, firebaseUser, localDb.syncState.pendingCount, syncBusy]);

  // Resolve theme
  const [systemDark, setSystemDark] = useState(() =>
    typeof window !== 'undefined' && window.matchMedia('(prefers-color-scheme: dark)').matches
  );
  useEffect(() => {
    const mq = window.matchMedia('(prefers-color-scheme: dark)');
    const handler = (e: MediaQueryListEvent) => setSystemDark(e.matches);
    mq.addEventListener('change', handler);
    return () => mq.removeEventListener('change', handler);
  }, []);

  const isDark =
    localDb.settings.appearanceTheme === 'dark' ||
    (localDb.settings.appearanceTheme === 'system' && systemDark);

  const executeSync = async (user: User, silent = false) => {
    if (syncBusy) return;
    setSyncBusy(true);
    setLocalDb((prev) => ({
      ...prev,
      syncState: { ...prev.syncState, status: 'SYNCING', lastError: '' },
    }));
    try {
      const result = await runSafeMigrationAndSync(user, latestDbRef.current);
      setLocalDb(result.updatedDb);
      if (!silent) showToast(result.message);
    } catch (err) {
      const msg = err instanceof Error ? err.message : 'Offline or sync failed.';
      setLocalDb((prev) => ({
        ...prev,
        syncState: {
          ...prev.syncState,
          status: 'PENDING_RETRY',
          lastError: msg.slice(0, 220),
        },
      }));
      if (!silent) showToast('Sync paused — local data remains safe and will retry when online.');
    } finally {
      setSyncBusy(false);
    }
  };

  const handleGoogleSignIn = async () => {
    setSyncBusy(true);
    try {
      const cred = await signInWithPopup(auth, googleProvider);
      const user = cred.user;
      // Account switch isolation check
      if (localDb.syncState.activeUid && localDb.syncState.activeUid !== user.uid) {
        setLocalDb((prev) => ({
          ...prev,
          syncState: {
            ...prev.syncState,
            activeUid: user.uid,
            lastSyncAt: 0,
            lastError: '',
          },
        }));
      }
      setSyncBusy(false);
      await executeSync(user, false);
    } catch (err: any) {
      setSyncBusy(false);
      const code = String(err?.code ?? '');
      if (code.includes('popup-closed-by-user') || code.includes('cancelled-popup-request')) {
        showToast('Google Sign-In cancelled. Guest Mode remains active.');
      } else {
        showToast(err instanceof Error ? err.message : 'Google Sign-In failed.');
      }
    }
  };

  const handleGoogleSignOut = async () => {
    try {
      await signOut(auth);
    } catch {
      // ignore
    }
    // CRITICAL: NEVER delete local routine, attendance, holidays, notes, or settings!
    setLocalDb((prev) => ({
      ...prev,
      syncState: {
        ...prev.syncState,
        status: 'GUEST_MODE',
        lastError: '',
      },
    }));
    showToast('Signed out safely. All local records preserved in Guest Mode.');
  };

  const handleResolveConflict = async (
    conflict: SyncConflict,
    choice: 'KEEP_LOCAL' | 'KEEP_CLOUD'
  ) => {
    if (!firebaseUser) return;
    setSyncBusy(true);
    try {
      const updated = await resolveConflictInCloud(firebaseUser, conflict, choice, localDb);
      setLocalDb(updated);
      showToast(
        choice === 'KEEP_LOCAL'
          ? 'Conflict resolved: kept your local record.'
          : 'Conflict resolved: applied cloud record.'
      );
    } catch (err) {
      showToast(err instanceof Error ? err.message : 'Could not resolve conflict.');
    } finally {
      setSyncBusy(false);
    }
  };

  const stats = useMemo(() => computeAttendanceStats(localDb), [localDb]);
  const todayClasses = useMemo(
    () => getClassesForDate(localDb, selectedDate),
    [localDb, selectedDate]
  );
  const selectedHoliday = useMemo(
    () => localDb.holidays.find((h) => h.date === selectedDate),
    [localDb.holidays, selectedDate]
  );
  const pendingConflictsCount = useMemo(
    () => localDb.conflicts.filter((c) => c.resolution === 'PENDING').length,
    [localDb.conflicts]
  );

  const openAddOrEditClass = (editing: ClassItem | null, dateOnly: boolean) => {
    setClsSubject(editing?.subject ?? '');
    setClsTeacher(editing?.teacher ?? '');
    setClsRoom(editing?.room ?? '');
    setClsStart(editing?.startTime ?? '09:00');
    setClsEnd(editing?.endTime ?? '10:00');
    setClsScheduleType(editing ? (editing.dayOfWeek === 0 ? 'date' : 'weekly') : dateOnly ? 'date' : 'weekly');
    setClsWeekday(editing && editing.dayOfWeek > 0 ? editing.dayOfWeek : dayOfWeekFromIso(selectedDate));
    setClsReminder(editing?.reminderMinutes ?? localDb.settings.defaultReminderMinutes);
    setClassModal({ open: true, editing, dateOnly });
  };

  const saveClassForm = () => {
    const subject = clsSubject.trim();
    const start = normalizeTime(clsStart);
    const end = normalizeTime(clsEnd);
    if (!subject) {
      showToast('Enter a subject name.');
      return;
    }
    if (!start || !end || start >= end) {
      showToast('Choose valid start and end times (end must be later).');
      return;
    }
    const now = Date.now();
    setLocalDb((prev) => {
      if (classModal.editing) {
        return {
          ...prev,
          classes: prev.classes.map((c) =>
            c.id === classModal.editing!.id
              ? {
                  ...c,
                  subject,
                  teacher: clsTeacher.trim(),
                  room: clsRoom.trim(),
                  startTime: start,
                  endTime: end,
                  dayOfWeek: clsScheduleType === 'date' ? 0 : clsWeekday,
                  specificDate: clsScheduleType === 'date' ? selectedDate : null,
                  reminderMinutes: clsReminder,
                  updatedAt: now,
                }
              : c
          ),
          syncState: { ...prev.syncState, pendingCount: prev.syncState.pendingCount + 1 },
        };
      }
      const id = prev.nextClassId;
      const syncId = `cls_${id}_${now.toString(36)}`;
      const item: ClassItem = {
        id,
        syncId,
        subject,
        teacher: clsTeacher.trim(),
        room: clsRoom.trim(),
        startTime: start,
        endTime: end,
        dayOfWeek: clsScheduleType === 'date' ? 0 : clsWeekday,
        specificDate: clsScheduleType === 'date' ? selectedDate : null,
        reminderMinutes: clsReminder,
        updatedAt: now,
      };
      return {
        ...prev,
        nextClassId: id + 1,
        classes: [...prev.classes, item],
        syncState: { ...prev.syncState, pendingCount: prev.syncState.pendingCount + 1 },
      };
    });
    setClassModal({ open: false, editing: null, dateOnly: true });
    showToast('Class saved');
  };

  const deleteClassRow = (classId: number) => {
    setLocalDb((prev) => ({
      ...prev,
      classes: prev.classes.filter((c) => c.id !== classId),
      attendance: prev.attendance.filter((a) => a.classId !== classId),
      cancelled: prev.cancelled.filter((c) => c.classId !== classId),
      syncState: { ...prev.syncState, pendingCount: prev.syncState.pendingCount + 1 },
    }));
    showToast('Class removed');
  };

  const toggleCancelClass = (item: ClassItem, cancel: boolean) => {
    setLocalDb((prev) => {
      const filtered = prev.cancelled.filter(
        (c) => !(c.date === selectedDate && c.classId === item.id)
      );
      return {
        ...prev,
        cancelled: cancel
          ? [
              ...filtered,
              {
                date: selectedDate,
                classId: item.id,
                routineSyncId: item.syncId,
                updatedAt: Date.now(),
              },
            ]
          : filtered,
        syncState: { ...prev.syncState, pendingCount: prev.syncState.pendingCount + 1 },
      };
    });
    showToast(cancel ? `Cancelled ${item.subject} for ${selectedDate}` : `Restored ${item.subject}`);
  };

  const setHolidayForDate = (iso: string, kind: 'OFFICIAL' | 'CLOSED', note: string) => {
    setLocalDb((prev) => {
      const rest = prev.holidays.filter((h) => h.date !== iso);
      return {
        ...prev,
        holidays: [...rest, { date: iso, kind, note: note.trim(), updatedAt: Date.now() }].sort(
          (a, b) => a.date.localeCompare(b.date)
        ),
        syncState: { ...prev.syncState, pendingCount: prev.syncState.pendingCount + 1 },
      };
    });
  };

  const clearHoliday = (iso: string) => {
    setLocalDb((prev) => ({
      ...prev,
      holidays: prev.holidays.filter((h) => h.date !== iso),
      syncState: { ...prev.syncState, pendingCount: prev.syncState.pendingCount + 1 },
    }));
    showToast(`Removed day-off setting for ${iso}`);
  };

  const applyHolidayRange = () => {
    if (!rangeStart || !rangeEnd || rangeStart > rangeEnd) {
      showToast('End date must be on or after start date.');
      return;
    }
    const start = new Date(`${rangeStart}T00:00:00`);
    const end = new Date(`${rangeEnd}T00:00:00`);
    const days = Math.round((end.getTime() - start.getTime()) / 86400000) + 1;
    if (days > 90) {
      showToast('Holiday range is limited to 90 days.');
      return;
    }
    const dates: string[] = [];
    for (let i = 0; i < days; i++) {
      const d = new Date(start.getTime() + i * 86400000);
      dates.push(formatIsoDate(d));
    }
    setLocalDb((prev) => {
      const dateSet = new Set(dates);
      const rest = prev.holidays.filter((h) => !dateSet.has(h.date));
      const added = dates.map((date) => ({
        date,
        kind: holidayKind,
        note: holidayNote.trim(),
        updatedAt: Date.now(),
      }));
      return {
        ...prev,
        holidays: [...rest, ...added].sort((a, b) => a.date.localeCompare(b.date)),
        syncState: { ...prev.syncState, pendingCount: prev.syncState.pendingCount + dates.length },
      };
    });
    showToast(`Applied ${holidayKind.toLowerCase()} setting to ${days} date(s).`);
  };

  const handleSaveNote = () => {
    if (!newNoteTitle.trim() || !newNoteBody.trim()) {
      showToast('Title and note text are required.');
      return;
    }
    setLocalDb((prev) => ({
      ...prev,
      nextNoteId: prev.nextNoteId + 1,
      notes: [
        {
          id: prev.nextNoteId,
          title: newNoteTitle.trim(),
          subject: newNoteSubject.trim(),
          body: newNoteBody.trim(),
          date: selectedDate,
        },
        ...prev.notes,
      ],
    }));
    setNewNoteTitle('');
    setNewNoteSubject('');
    setNewNoteBody('');
    setNoteModalOpen(false);
    showToast('Note saved locally (excluded from cloud sync)');
  };

  const handleExportCsv = () => {
    const csv = exportRoutineToCsv(localDb.classes);
    const blob = new Blob([csv], { type: 'text/csv;charset=utf-8;' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `clg-mate-routine-${formatIsoDate(new Date())}.csv`;
    a.click();
    URL.revokeObjectURL(url);
    showToast('Routine exported as Excel-compatible CSV');
  };

  // Gemini assistant request
  const sendGeminiCommand = async (promptOverride?: string) => {
    const text = (promptOverride ?? geminiPrompt).trim();
    if (!text || geminiBusy) return;
    setGeminiPrompt('');
    setLastFailedPrompt('');
    setGeminiBusy(true);
    setChatHistory((prev) => [...prev, { fromUser: true, text }]);
    try {
      const context = {
        today_date: formatIsoDate(new Date()),
        selected_date: selectedDate,
        student_name: localDb.settings.studentName,
        student_group: localDb.settings.studentGroup,
        attendance_goal_percent: localDb.settings.attendanceGoal,
        subject_attendance: stats.bySubject,
        schedule: localDb.classes.map((c) => ({
          class_id: c.id,
          day: c.dayOfWeek > 0 ? DAY_NAMES[c.dayOfWeek - 1] : '',
          date: c.specificDate ?? '',
          start_time: c.startTime,
          end_time: c.endTime,
          subject: c.subject,
          teacher: c.teacher,
          room: c.room,
        })),
      };
      const res = await fetch('/api/gemini/assistant', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ prompt: text, context }),
      });
      const data = await res.json();
      if (!res.ok) throw new Error(data.error || 'Gemini request failed.');
      setChatHistory((prev) => [...prev, { fromUser: false, text: data.reply }]);
      setPendingActions(Array.isArray(data.actions) ? data.actions : []);
    } catch (err) {
      const msg = err instanceof Error ? err.message : 'Gemini request failed.';
      setLastFailedPrompt(text);
      setChatHistory((prev) => [...prev, { fromUser: false, text: `Error: ${msg}` }]);
    } finally {
      setGeminiBusy(false);
    }
  };

  const applyPendingGeminiActions = () => {
    const todayIso = formatIsoDate(new Date());
    let applied = 0;
    setLocalDb((prev) => {
      let next = { ...prev };
      for (const act of pendingActions) {
        const type = act.type;
        if (type === 'add_class' && act.subject && act.start_time && act.end_time) {
          const dayIdx = act.day
            ? DAY_NAMES.findIndex((d) => d.toLowerCase() === act.day!.toLowerCase()) + 1
            : 0;
          const id = next.nextClassId++;
          next.classes = [
            ...next.classes,
            {
              id,
              syncId: `cls_${id}_${Date.now().toString(36)}`,
              dayOfWeek: act.date ? 0 : Math.max(1, dayIdx),
              specificDate: act.date || null,
              subject: act.subject.trim(),
              teacher: (act.teacher ?? '').trim(),
              room: (act.room ?? '').trim(),
              startTime: normalizeTime(act.start_time) || '09:00',
              endTime: normalizeTime(act.end_time) || '10:00',
              reminderMinutes: next.settings.defaultReminderMinutes,
              updatedAt: Date.now(),
            },
          ];
          applied++;
        } else if (type === 'mark_attendance' && act.date && act.date <= todayIso) {
          const target = next.classes.find(
            (c) =>
              (act.match_class_id && c.id === act.match_class_id) ||
              (act.match_subject && c.subject.toLowerCase() === act.match_subject.toLowerCase())
          );
          const status =
            act.status === 'attended'
              ? ATTENDED
              : act.status === 'missed'
                ? MISSED
                : act.status === 'off'
                  ? OFF
                  : 0;
          if (target && status > 0) {
            next = setAttendanceStatusPreservingNote(next, act.date, target, status);
            applied++;
          }
        } else if (type === 'clear_attendance' && act.date) {
          const target = next.classes.find(
            (c) =>
              (act.match_class_id && c.id === act.match_class_id) ||
              (act.match_subject && c.subject.toLowerCase() === act.match_subject.toLowerCase())
          );
          if (target) {
            next = setAttendanceStatusPreservingNote(next, act.date, target, 0);
            applied++;
          }
        } else if (type === 'set_holiday' && act.date) {
          next.holidays = [
            ...next.holidays.filter((h) => h.date !== act.date),
            { date: act.date, kind: 'OFFICIAL', note: act.note ?? 'College holiday', updatedAt: Date.now() },
          ];
          applied++;
        } else if (type === 'clear_holiday' && act.date) {
          next.holidays = next.holidays.filter((h) => h.date !== act.date);
          applied++;
        } else if (type === 'add_note' && act.title && act.body) {
          next.notes = [
            {
              id: next.nextNoteId++,
              title: act.title,
              body: act.body,
              date: act.date || selectedDate,
              subject: act.subject ?? '',
            },
            ...next.notes,
          ];
          applied++;
        } else if (type === 'set_attendance_goal' && typeof act.percentage === 'number') {
          next.settings = {
            ...next.settings,
            attendanceGoal: Math.max(1, Math.min(100, Math.round(act.percentage))),
            updatedAt: Date.now(),
          };
          applied++;
        } else if (type === 'set_student_group' && act.group && ['A', 'B', 'C', 'D'].includes(act.group.toUpperCase())) {
          next.settings = {
            ...next.settings,
            studentGroup: act.group.toUpperCase() as 'A' | 'B' | 'C' | 'D',
            updatedAt: Date.now(),
          };
          applied++;
        }
      }
      if (applied > 0) {
        next.syncState = { ...next.syncState, pendingCount: next.syncState.pendingCount + applied };
      }
      return next;
    });
    setPendingActions([]);
    showToast(applied > 0 ? `Applied ${applied} confirmed change(s).` : 'No valid changes applied.');
  };

  const handleRoutinePhotoScan = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    setGeminiBusy(true);
    try {
      const base64 = await new Promise<string>((resolve, reject) => {
        const reader = new FileReader();
        reader.onload = () => {
          const res = String(reader.result ?? '');
          resolve(res.includes(',') ? res.split(',')[1] : res);
        };
        reader.onerror = () => reject(new Error('Could not read selected image.'));
        reader.readAsDataURL(file);
      });
      const res = await fetch('/api/gemini/scan-routine', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          imageBase64: base64,
          mimeType: file.type || 'image/jpeg',
          studentGroup: localDb.settings.studentGroup,
        }),
      });
      const data = await res.json();
      if (!res.ok) throw new Error(data.error || 'Routine scan failed.');
      setScannedClasses(data.classes ?? []);
      if (!data.classes?.length) showToast('No readable class rows found in that photo.');
    } catch (err) {
      showToast(err instanceof Error ? err.message : 'Routine photo scan failed.');
    } finally {
      setGeminiBusy(false);
    }
  };

  const confirmScannedClasses = () => {
    const now = Date.now();
    setLocalDb((prev) => {
      let nextId = prev.nextClassId;
      const added: ClassItem[] = [];
      for (const row of scannedClasses) {
        const dayIdx = DAY_NAMES.findIndex((d) => d.toLowerCase() === String(row.day).toLowerCase()) + 1;
        const start = normalizeTime(row.start_time);
        const end = normalizeTime(row.end_time);
        if (!row.subject?.trim() || !start || !end || start >= end) continue;
        const id = nextId++;
        added.push({
          id,
          syncId: `cls_${id}_${now.toString(36)}`,
          dayOfWeek: row.date ? 0 : Math.max(1, dayIdx),
          specificDate: row.date || null,
          subject: row.subject.trim(),
          teacher: (row.teacher ?? '').trim(),
          room: (row.room ?? '').trim(),
          startTime: start,
          endTime: end,
          reminderMinutes: prev.settings.defaultReminderMinutes,
          updatedAt: now,
        });
      }
      return {
        ...prev,
        nextClassId: nextId,
        classes: [...prev.classes, ...added],
        syncState: { ...prev.syncState, pendingCount: prev.syncState.pendingCount + added.length },
      };
    });
    setScannedClasses([]);
    showToast('Confirmed scanned classes added to routine.');
  };

  // Palette mirroring CLG MATE MainActivity.java exactly
  const bgApp = isDark ? 'bg-[#0E1320] text-[#F1F5F9]' : 'bg-[#F6F8FC] text-[#182235]';
  const bgCard = isDark ? 'bg-[#171F31] border-[#25314B]' : 'bg-white border-[#E2E7F1]';
  const bgAlt = isDark ? 'bg-[#212B42]' : 'bg-[#EEF2FA]';
  const textMuted = isDark ? 'text-[#94A3B8]' : 'text-[#68758B]';
  const inputCls = isDark
    ? 'bg-[#0E1320] border-[#293550] text-[#F1F5F9]'
    : 'bg-[#F6F8FC] border-[#D3DDE8] text-[#182235]';

  const navItems: Array<{ id: TabId; label: string; icon: React.ReactNode }> = [
    { id: 'Today', label: 'Home', icon: <Home className="w-5 h-5" /> },
    { id: 'Timetable', label: 'Routine', icon: <Table2 className="w-5 h-5" /> },
    { id: 'Gemini', label: 'Gemini', icon: <Sparkles className="w-5 h-5" /> },
    { id: 'Dates', label: 'Dates', icon: <CalendarDays className="w-5 h-5" /> },
    { id: 'Stats', label: 'Stats', icon: <BarChart3 className="w-5 h-5" /> },
    { id: 'Notes', label: 'Notes', icon: <NotebookPen className="w-5 h-5" /> },
  ];

  const selectedDateLabel = useMemo(() => {
    const [y, m, d] = selectedDate.split('-').map(Number);
    const dt = new Date(y, (m || 1) - 1, d || 1);
    return {
      weekday: dt.toLocaleDateString('en-US', { weekday: 'long' }).toUpperCase(),
      pretty: dt.toLocaleDateString('en-US', {
        weekday: 'short',
        day: '2-digit',
        month: 'short',
        year: 'numeric',
      }),
    };
  }, [selectedDate]);

  const initials = (localDb.settings.studentName.trim() || 'CM').slice(0, 2).toUpperCase();

  return (
    <div className={`min-h-screen flex flex-col ${bgApp}`}>
      {/* Header matching CLG MATE MainActivity.java */}
      <header
        className={`sticky top-0 z-30 border-b px-4 py-2.5 flex items-center gap-3 ${bgCard}`}
      >
        <div className="max-w-2xl w-full mx-auto flex items-center gap-3">
          <img
            src="/clg_mate_logo.png"
            alt="CLG MATE logo"
            className="w-11 h-11 rounded-2xl object-cover shadow-xs"
          />
          <div className="flex-1 min-w-0">
            <h1 className="text-lg font-extrabold tracking-tight leading-tight">CLG MATE</h1>
            <p className={`text-[10px] font-bold tracking-wider uppercase ${textMuted}`}>
              COLLEGE • ROUTINE • ATTENDANCE
            </p>
          </div>

          {/* Sync Status Chip */}
          <button
            type="button"
            onClick={() => setSettingsOpen(true)}
            className={`flex items-center gap-1.5 px-2.5 py-1.5 rounded-xl text-[11px] font-bold cursor-pointer ${bgAlt}`}
            title="Account & Sync Status"
          >
            {syncBusy ? (
              <RefreshCw className="w-3.5 h-3.5 text-[#4F46E5] animate-spin" />
            ) : firebaseUser ? (
              <Cloud className="w-3.5 h-3.5 text-[#16A36E]" />
            ) : (
              <CloudOff className="w-3.5 h-3.5 text-[#CC8B23]" />
            )}
            <span className="hidden sm:inline">
              {firebaseUser ? (pendingConflictsCount > 0 ? `${pendingConflictsCount} Conflict` : 'Synced') : 'Guest'}
            </span>
          </button>

          <button
            type="button"
            onClick={() => setSettingsOpen(true)}
            className={`w-10 h-10 rounded-xl flex items-center justify-center text-[#4F46E5] cursor-pointer ${bgAlt}`}
            aria-label="Reminder & sync settings"
          >
            <Bell className="w-5 h-5" />
          </button>

          <button
            type="button"
            onClick={() => setSettingsOpen(true)}
            className="w-10 h-10 rounded-full bg-[#4F46E5] text-white font-bold text-sm overflow-hidden flex items-center justify-center cursor-pointer"
            aria-label="Student profile and settings"
          >
            {localDb.settings.photoDataUrl ? (
              <img
                src={localDb.settings.photoDataUrl}
                alt="Profile"
                className="w-full h-full object-cover"
              />
            ) : firebaseUser?.photoURL ? (
              <img
                src={firebaseUser.photoURL}
                alt="Google avatar"
                className="w-full h-full object-cover"
              />
            ) : (
              initials
            )}
          </button>
        </div>
      </header>

      {/* Main Content */}
      <main className="flex-1 w-full max-w-2xl mx-auto px-4 pt-4 pb-28 space-y-4">
        {/* Toast Banner */}
        {toast && (
          <div className="fixed top-18 left-1/2 -translate-x-1/2 z-40 max-w-md w-[92%] rounded-2xl bg-[#1C2644] text-white text-xs font-medium px-4 py-3 shadow-lg flex items-center justify-between gap-2">
            <span>{toast}</span>
            <button type="button" onClick={() => setToast('')} className="cursor-pointer">
              <X className="w-4 h-4" />
            </button>
          </div>
        )}

        {/* TAB 1: HOME (TODAY) */}
        {activeTab === 'Today' && (
          <>
            <div>
              <p className="text-[11px] font-bold tracking-wider uppercase text-[#4F46E5]">
                YOUR COLLEGE OVERVIEW
              </p>
              <h2 className="text-2xl font-extrabold mt-0.5">
                {localDb.settings.studentName
                  ? `Hello, ${localDb.settings.studentName}`
                  : 'Welcome to CLG MATE'}
              </h2>
              <p className={`text-xs ${textMuted}`}>
                Your routine, attendance and study plan in one place
              </p>
            </div>

            {/* Attendance Goal Card */}
            <button
              type="button"
              onClick={() => setActiveTab('Stats')}
              className={`w-full text-left rounded-2xl p-4 border shadow-xs cursor-pointer ${bgCard}`}
            >
              <div className="flex items-center justify-between">
                <div>
                  <p className={`text-[10px] font-bold tracking-wider uppercase ${textMuted}`}>
                    ATTENDANCE GOAL
                  </p>
                  <p
                    className={`text-2xl font-extrabold mt-0.5 ${
                      stats.percentage >= localDb.settings.attendanceGoal
                        ? 'text-[#16A36E]'
                        : 'text-[#4F46E5]'
                    }`}
                  >
                    {stats.percentage}% / {localDb.settings.attendanceGoal}%
                  </p>
                </div>
                <span
                  className={`text-xs font-bold ${
                    stats.percentage >= localDb.settings.attendanceGoal
                      ? 'text-[#16A36E]'
                      : 'text-[#CC8B23]'
                  }`}
                >
                  {stats.percentage >= localDb.settings.attendanceGoal
                    ? 'Goal reached ✓'
                    : `${Math.max(0, localDb.settings.attendanceGoal - stats.percentage)}% to go`}
                </span>
              </div>
              <div className={`w-full h-2 rounded-full mt-3 overflow-hidden ${bgAlt}`}>
                <div
                  className={`h-full rounded-full transition-all ${
                    stats.percentage >= localDb.settings.attendanceGoal
                      ? 'bg-[#16A36E]'
                      : 'bg-[#4F46E5]'
                  }`}
                  style={{ width: `${Math.min(100, stats.percentage)}%` }}
                />
              </div>
            </button>

            {/* Deep Navy Date Card */}
            <div className="rounded-3xl p-4 bg-[#1C2644] text-white flex items-center justify-between gap-3">
              <div>
                <p className="text-[10px] font-bold tracking-wider text-[#BAC6FF]">
                  {selectedDateLabel.weekday}
                </p>
                <p className="text-lg font-extrabold">{selectedDateLabel.pretty}</p>
              </div>
              <input
                type="date"
                value={selectedDate}
                onChange={(e) => e.target.value && setSelectedDate(e.target.value)}
                className="px-3 py-2 rounded-xl bg-[#3D4B84] text-white text-xs font-semibold border-0 cursor-pointer"
                aria-label="Choose date"
              />
            </div>

            {/* Holiday or Today's Classes */}
            {selectedHoliday ? (
              <div className={`rounded-2xl p-4 border space-y-2 ${bgCard}`}>
                <p className="text-[10px] font-bold tracking-wider uppercase text-[#CC8B23]">
                  DAY OFF
                </p>
                <h3 className="text-lg font-bold">
                  {selectedHoliday.kind === 'OFFICIAL' ? 'Official holiday' : 'College closed'}
                </h3>
                <p className={`text-xs ${textMuted}`}>
                  {selectedHoliday.note || 'No regular classes are scheduled for this date.'}
                </p>
                <button
                  type="button"
                  onClick={() => clearHoliday(selectedDate)}
                  className={`w-full py-2.5 rounded-xl text-xs font-semibold text-[#4F46E5] cursor-pointer ${bgAlt}`}
                >
                  Remove day-off setting
                </button>
              </div>
            ) : (
              <div className="space-y-3">
                <div className="flex items-center justify-between">
                  <h3 className="text-base font-bold">Today&apos;s classes</h3>
                  <span className={`text-xs font-semibold ${textMuted}`}>
                    {todayClasses.length} scheduled
                  </span>
                </div>

                {todayClasses.length === 0 ? (
                  <div className={`rounded-2xl p-5 border space-y-2 ${bgCard}`}>
                    <h4 className="text-base font-bold">No classes scheduled</h4>
                    <p className={`text-xs ${textMuted}`}>
                      Add a class here or create your weekly routine.
                    </p>
                    <button
                      type="button"
                      onClick={() => setActiveTab('Timetable')}
                      className={`mt-2 w-full py-2.5 rounded-xl text-xs font-semibold text-[#4F46E5] cursor-pointer ${bgAlt}`}
                    >
                      Open routine sheet
                    </button>
                  </div>
                ) : (
                  todayClasses.map((item) => {
                    const isCancelled = localDb.cancelled.some(
                      (c) => c.date === selectedDate && c.classId === item.id
                    );
                    const rec = getAttendanceRecord(localDb, selectedDate, item.id);
                    const status = rec?.status ?? 0;
                    const statusText =
                      status === ATTENDED
                        ? '✓ ATTENDED'
                        : status === MISSED
                          ? '✕ NOT ATTENDED'
                          : status === OFF
                            ? 'OFFICIALLY OFF'
                            : 'NOT MARKED YET';
                    const statusColor =
                      status === ATTENDED
                        ? 'text-[#16A36E]'
                        : status === MISSED
                          ? 'text-[#DC4458]'
                          : status === OFF
                            ? 'text-[#CC8B23]'
                            : textMuted;

                    return (
                      <div key={item.id} className={`rounded-2xl p-4 border space-y-3 ${bgCard}`}>
                        <div className="flex items-start justify-between gap-2">
                          <div>
                            <p className="text-xs font-bold text-[#4F46E5]">
                              {formatDisplayTime(item.startTime, localDb.settings.timeFormat24)} –{' '}
                              {formatDisplayTime(item.endTime, localDb.settings.timeFormat24)}
                            </p>
                            <h4 className="text-lg font-bold">{item.subject}</h4>
                            <p className={`text-xs ${textMuted}`}>
                              {item.teacher || 'Teacher not set'}
                              {item.room ? `  •  ${item.room}` : ''}
                            </p>
                          </div>
                          <span className="text-[10px] font-bold tracking-wider text-[#CC8B23]">
                            {item.dayOfWeek === 0 ? 'ONE-DAY' : 'WEEKLY'}
                          </span>
                        </div>

                        {isCancelled ? (
                          <div className="space-y-2">
                            <p className="text-xs font-bold text-[#DC4458]">
                              Cancelled for this date
                            </p>
                            <button
                              type="button"
                              onClick={() => toggleCancelClass(item, false)}
                              className={`w-full py-2.5 rounded-xl text-xs font-semibold text-[#4F46E5] cursor-pointer ${bgAlt}`}
                            >
                              Restore this class
                            </button>
                          </div>
                        ) : (
                          <>
                            <div className="flex items-center justify-between">
                              <p className={`text-xs font-bold ${statusColor}`}>{statusText}</p>
                              {rec?.note && (
                                <span className={`text-[11px] truncate max-w-[55%] ${textMuted}`}>
                                  Note: {rec.note}
                                </span>
                              )}
                            </div>

                            <div className="grid grid-cols-3 gap-2">
                              <button
                                type="button"
                                onClick={() =>
                                  setLocalDb((prev) =>
                                    setAttendanceStatusPreservingNote(
                                      prev,
                                      selectedDate,
                                      item,
                                      ATTENDED
                                    )
                                  )
                                }
                                className="py-2.5 px-2 rounded-xl bg-[#16A36E] text-white text-xs font-semibold cursor-pointer"
                              >
                                ✓ Attended
                              </button>
                              <button
                                type="button"
                                onClick={() =>
                                  setLocalDb((prev) =>
                                    setAttendanceStatusPreservingNote(
                                      prev,
                                      selectedDate,
                                      item,
                                      MISSED
                                    )
                                  )
                                }
                                className="py-2.5 px-2 rounded-xl bg-[#DC4458] text-white text-xs font-semibold cursor-pointer"
                              >
                                Not attended
                              </button>
                              <button
                                type="button"
                                onClick={() =>
                                  setLocalDb((prev) =>
                                    setAttendanceStatusPreservingNote(prev, selectedDate, item, OFF)
                                  )
                                }
                                className="py-2.5 px-2 rounded-xl bg-[#CC8B23] text-[#1E190A] text-xs font-semibold cursor-pointer"
                              >
                                Officially off
                              </button>
                            </div>

                            {status !== 0 && (
                              <button
                                type="button"
                                onClick={() =>
                                  setLocalDb((prev) =>
                                    setAttendanceStatusPreservingNote(prev, selectedDate, item, 0)
                                  )
                                }
                                className={`w-full flex items-center justify-center gap-1.5 py-2 rounded-xl text-xs font-semibold text-[#CC8B23] cursor-pointer ${bgAlt}`}
                              >
                                <RotateCcw className="w-3.5 h-3.5" />
                                Unmark attendance (keeps class note)
                              </button>
                            )}

                            <div className="grid grid-cols-3 gap-2">
                              <button
                                type="button"
                                onClick={() => openAddOrEditClass(item, item.dayOfWeek === 0)}
                                className={`py-2 rounded-xl text-xs font-semibold cursor-pointer ${bgAlt}`}
                              >
                                Edit
                              </button>
                              <button
                                type="button"
                                onClick={() => toggleCancelClass(item, true)}
                                className={`py-2 rounded-xl text-xs font-semibold text-[#CC8B23] cursor-pointer ${bgAlt}`}
                              >
                                Cancel class
                              </button>
                              <button
                                type="button"
                                onClick={() =>
                                  setClassNoteModal({ open: true, item, note: rec?.note ?? '' })
                                }
                                className={`py-2 rounded-xl text-xs font-semibold text-[#4F46E5] cursor-pointer ${bgAlt}`}
                              >
                                Note
                              </button>
                            </div>
                          </>
                        )}
                      </div>
                    );
                  })
                )}
              </div>
            )}

            {/* Quick Actions */}
            <div className="pt-2 space-y-2">
              <h3 className="text-base font-bold">Quick actions</h3>
              <div className="grid grid-cols-2 gap-2">
                <button
                  type="button"
                  onClick={() => openAddOrEditClass(null, true)}
                  className="py-3.5 px-3 rounded-2xl bg-[#4F46E5] text-white text-xs font-bold flex items-center justify-center gap-1.5 cursor-pointer"
                >
                  <Plus className="w-4 h-4" /> Add class
                </button>
                <button
                  type="button"
                  onClick={() => setActiveTab('Timetable')}
                  className={`py-3.5 px-3 rounded-2xl text-xs font-bold cursor-pointer ${bgAlt}`}
                >
                  Weekly routine
                </button>
                <button
                  type="button"
                  onClick={() => setActiveTab('Gemini')}
                  className="py-3.5 px-3 rounded-2xl bg-[#ECEAFF] text-[#4F46E5] text-xs font-bold cursor-pointer"
                >
                  ✦ Ask Gemini
                </button>
                <button
                  type="button"
                  onClick={() => setNoteModalOpen(true)}
                  className={`py-3.5 px-3 rounded-2xl text-xs font-bold cursor-pointer ${bgAlt}`}
                >
                  + Quick note
                </button>
              </div>
            </div>
          </>
        )}

        {/* TAB 2: ROUTINE (TIMETABLE) */}
        {activeTab === 'Timetable' && (
          <>
            <div>
              <h2 className="text-2xl font-extrabold">My weekly routine</h2>
              <p className={`text-xs ${textMuted}`}>
                Edit your classes one by one. Times are stored safely in 24-hour format.
              </p>
            </div>

            <div className={`rounded-2xl p-4 border space-y-2.5 ${bgCard}`}>
              <p className="text-[10px] font-bold tracking-wider uppercase text-[#4F46E5]">
                SMART ROUTINE IMPORT (GROUP {localDb.settings.studentGroup})
              </p>
              <p className={`text-xs ${textMuted}`}>
                Upload a timetable photo and Gemini will extract classes for practical Group{' '}
                {localDb.settings.studentGroup} for you to review before saving.
              </p>
              <div className="grid grid-cols-1 sm:grid-cols-2 gap-2">
                <label className="flex items-center justify-center gap-2 py-3 px-4 rounded-xl bg-[#4F46E5] text-white text-xs font-bold cursor-pointer">
                  <Camera className="w-4 h-4" />
                  {geminiBusy ? 'Scanning photo…' : 'Scan routine photo'}
                  <input
                    type="file"
                    accept="image/*"
                    onChange={handleRoutinePhotoScan}
                    className="hidden"
                    disabled={geminiBusy}
                  />
                </label>
                <button
                  type="button"
                  onClick={handleExportCsv}
                  className={`flex items-center justify-center gap-2 py-3 px-4 rounded-xl text-xs font-bold text-[#4F46E5] cursor-pointer ${bgAlt}`}
                >
                  <Download className="w-4 h-4" />
                  Export to Excel / WPS (CSV)
                </button>
              </div>
            </div>

            {scannedClasses.length > 0 && (
              <div className={`rounded-2xl p-4 border border-[#4F46E5] space-y-3 ${bgCard}`}>
                <p className="text-xs font-bold text-[#4F46E5]">
                  Review scanned classes ({scannedClasses.length})
                </p>
                <div className="space-y-1.5 max-h-56 overflow-y-auto text-xs">
                  {scannedClasses.map((row, i) => (
                    <div key={i} className={`p-2 rounded-xl ${bgAlt}`}>
                      <strong>{row.day}</strong> {row.start_time}–{row.end_time} • {row.subject}
                      {row.teacher ? ` (${row.teacher})` : ''}
                    </div>
                  ))}
                </div>
                <div className="flex gap-2">
                  <button
                    type="button"
                    onClick={confirmScannedClasses}
                    className="flex-1 py-2.5 rounded-xl bg-[#16A36E] text-white text-xs font-bold cursor-pointer"
                  >
                    Confirm &amp; Add All
                  </button>
                  <button
                    type="button"
                    onClick={() => setScannedClasses([])}
                    className={`flex-1 py-2.5 rounded-xl text-xs font-bold cursor-pointer ${bgAlt}`}
                  >
                    Discard
                  </button>
                </div>
              </div>
            )}

            {/* Quick Templates + Add */}
            <div className={`rounded-2xl p-4 border space-y-2.5 ${bgCard}`}>
              <div className="flex items-center justify-between">
                <p className="text-xs font-bold">Add class or pick a template</p>
                <button
                  type="button"
                  onClick={() => openAddOrEditClass(null, false)}
                  className="px-3 py-1.5 rounded-xl bg-[#4F46E5] text-white text-xs font-bold cursor-pointer"
                >
                  + Add class
                </button>
              </div>
              <div className="flex flex-wrap gap-1.5">
                {TEMPLATES.map((tpl) => (
                  <button
                    key={tpl.name}
                    type="button"
                    onClick={() => {
                      setClsSubject(tpl.subject);
                      setClsTeacher('');
                      setClsRoom(tpl.room);
                      setClsStart(tpl.start);
                      setClsEnd(tpl.end);
                      setClsScheduleType('weekly');
                      setClsWeekday(2);
                      setClsReminder(localDb.settings.defaultReminderMinutes);
                      setClassModal({ open: true, editing: null, dateOnly: false });
                    }}
                    className={`px-3 py-1.5 rounded-xl text-xs font-semibold cursor-pointer ${bgAlt}`}
                  >
                    {tpl.name}
                  </button>
                ))}
              </div>
            </div>

            {/* Day-by-Day Mobile-Friendly Class Cards */}
            {[2, 3, 4, 5, 6, 7, 1, 0].map((dayNum) => {
              const items = localDb.classes
                .filter((c) => c.dayOfWeek === dayNum)
                .sort((a, b) => a.startTime.localeCompare(b.startTime));
              if (items.length === 0) return null;
              const heading = dayNum === 0 ? 'One-day / Date-specific' : DAY_NAMES[dayNum - 1];
              return (
                <div key={dayNum} className="space-y-2">
                  <h3 className="text-xs font-bold uppercase tracking-wider text-[#4F46E5]">
                    {heading} ({items.length})
                  </h3>
                  {items.map((item) => (
                    <div
                      key={item.id}
                      className={`rounded-2xl p-3.5 border flex items-center justify-between gap-3 ${bgCard}`}
                    >
                      <div className="min-w-0">
                        <p className="text-xs font-bold text-[#4F46E5]">
                          {formatDisplayTime(item.startTime, localDb.settings.timeFormat24)} –{' '}
                          {formatDisplayTime(item.endTime, localDb.settings.timeFormat24)}
                          {item.specificDate ? ` • ${item.specificDate}` : ''}
                        </p>
                        <p className="font-bold text-sm truncate">{item.subject}</p>
                        <p className={`text-xs truncate ${textMuted}`}>
                          {item.teacher || 'Teacher not set'}
                          {item.room ? ` • ${item.room}` : ''}
                        </p>
                      </div>
                      <div className="flex gap-1.5 shrink-0">
                        <button
                          type="button"
                          onClick={() => openAddOrEditClass(item, item.dayOfWeek === 0)}
                          className={`px-3 py-2 rounded-xl text-xs font-semibold cursor-pointer ${bgAlt}`}
                        >
                          Edit
                        </button>
                        <button
                          type="button"
                          onClick={() => deleteClassRow(item.id)}
                          className={`p-2 rounded-xl text-[#DC4458] cursor-pointer ${bgAlt}`}
                          aria-label="Delete class"
                        >
                          <Trash2 className="w-4 h-4" />
                        </button>
                      </div>
                    </div>
                  ))}
                </div>
              );
            })}

            {localDb.classes.length === 0 && (
              <div className={`rounded-2xl p-6 border text-center space-y-1 ${bgCard}`}>
                <p className="font-bold text-sm">No classes in your routine yet</p>
                <p className={`text-xs ${textMuted}`}>
                  Scan a routine photo above or tap &ldquo;+ Add class&rdquo; to build your weekly
                  schedule.
                </p>
              </div>
            )}
          </>
        )}

        {/* TAB 3: GEMINI ASSISTANT */}
        {activeTab === 'Gemini' && (
          <div className="space-y-3">
            <div>
              <h2 className="text-2xl font-extrabold">Gemini assistant</h2>
              <p className={`text-xs ${textMuted}`}>
                Ask about your attendance or propose routine edits. Every change requires your
                explicit confirmation before saving.
              </p>
            </div>

            <div className="space-y-2.5 min-h-[260px]">
              {chatHistory.length === 0 && (
                <div className={`rounded-2xl p-4 border space-y-2 ${bgCard}`}>
                  <p className="text-xs font-bold text-[#4F46E5]">TRY ASKING GEMINI</p>
                  {[
                    'Add Pharmaceutics every Monday from 09:00 to 10:00 in Room 204',
                    'How is my attendance against my goal right now?',
                    `Mark today (${selectedDate}) as an official holiday for College Fest`,
                  ].map((sample) => (
                    <button
                      key={sample}
                      type="button"
                      onClick={() => void sendGeminiCommand(sample)}
                      className={`w-full text-left text-xs p-3 rounded-xl cursor-pointer ${bgAlt}`}
                    >
                      {sample}
                    </button>
                  ))}
                </div>
              )}

              {chatHistory.map((m, idx) => (
                <div
                  key={idx}
                  className={`rounded-2xl p-3.5 text-sm ${
                    m.fromUser
                      ? 'bg-[#4F46E5] text-white ml-8'
                      : `${bgCard} border mr-8`
                  }`}
                >
                  {m.text}
                </div>
              ))}

              {pendingActions.length > 0 && (
                <div className={`rounded-2xl p-4 border-2 border-[#4F46E5] space-y-2.5 ${bgCard}`}>
                  <p className="text-xs font-bold text-[#4F46E5]">
                    Review &amp; apply changes ({pendingActions.length})
                  </p>
                  <div className="space-y-1 text-xs">
                    {pendingActions.map((a, i) => (
                      <div key={i} className={`p-2 rounded-xl font-mono text-[11px] ${bgAlt}`}>
                        {a.type}: {a.subject || a.date || a.day || a.group || a.percentage || ''}
                      </div>
                    ))}
                  </div>
                  <div className="flex gap-2">
                    <button
                      type="button"
                      onClick={applyPendingGeminiActions}
                      className="flex-1 py-2.5 rounded-xl bg-[#16A36E] text-white text-xs font-bold flex items-center justify-center gap-1 cursor-pointer"
                    >
                      <Check className="w-4 h-4" /> Apply changes
                    </button>
                    <button
                      type="button"
                      onClick={() => setPendingActions([])}
                      className={`flex-1 py-2.5 rounded-xl text-xs font-bold cursor-pointer ${bgAlt}`}
                    >
                      Cancel
                    </button>
                  </div>
                </div>
              )}

              {lastFailedPrompt && (
                <button
                  type="button"
                  onClick={() => void sendGeminiCommand(lastFailedPrompt)}
                  className={`w-full py-2.5 rounded-xl text-xs font-bold text-[#4F46E5] cursor-pointer ${bgAlt}`}
                >
                  Retry last command
                </button>
              )}
            </div>

            {/* Composer */}
            <div className={`rounded-2xl p-2 border flex items-center gap-2 ${bgCard}`}>
              <input
                value={geminiPrompt}
                onChange={(e) => setGeminiPrompt(e.target.value)}
                onKeyDown={(e) => e.key === 'Enter' && void sendGeminiCommand()}
                placeholder="Write a command for Gemini…"
                className="flex-1 bg-transparent px-3 py-2 text-sm outline-none"
              />
              <button
                type="button"
                disabled={geminiBusy || !geminiPrompt.trim()}
                onClick={() => void sendGeminiCommand()}
                className="p-3 rounded-xl bg-[#4F46E5] text-white cursor-pointer disabled:opacity-50"
                aria-label="Send to Gemini"
              >
                <Send className="w-4 h-4" />
              </button>
            </div>
          </div>
        )}

        {/* TAB 4: DATES & HOLIDAYS */}
        {activeTab === 'Dates' && (
          <div className="space-y-4">
            <div>
              <h2 className="text-2xl font-extrabold">Holidays &amp; special dates</h2>
              <p className={`text-xs ${textMuted}`}>
                Mark official college holidays or closed date ranges (up to 90 days)
              </p>
            </div>

            <div className={`rounded-2xl p-4 border space-y-3 ${bgCard}`}>
              <p className="text-xs font-bold text-[#4F46E5]">MARK HOLIDAY / CLOSED RANGE</p>
              <div className="grid grid-cols-2 gap-2">
                <div>
                  <label className={`block text-[11px] font-semibold mb-1 ${textMuted}`}>
                    Start date
                  </label>
                  <input
                    type="date"
                    value={rangeStart}
                    onChange={(e) => setRangeStart(e.target.value)}
                    className={`w-full px-3 py-2 rounded-xl border text-xs ${inputCls}`}
                  />
                </div>
                <div>
                  <label className={`block text-[11px] font-semibold mb-1 ${textMuted}`}>
                    End date
                  </label>
                  <input
                    type="date"
                    value={rangeEnd}
                    onChange={(e) => setRangeEnd(e.target.value)}
                    className={`w-full px-3 py-2 rounded-xl border text-xs ${inputCls}`}
                  />
                </div>
              </div>
              <div className="grid grid-cols-2 gap-2">
                <select
                  value={holidayKind}
                  onChange={(e) => setHolidayKind(e.target.value as 'OFFICIAL' | 'CLOSED')}
                  className={`px-3 py-2 rounded-xl border text-xs ${inputCls}`}
                >
                  <option value="OFFICIAL">Official holiday</option>
                  <option value="CLOSED">College closed</option>
                </select>
                <input
                  value={holidayNote}
                  onChange={(e) => setHolidayNote(e.target.value)}
                  placeholder="Reason / note (optional)"
                  className={`px-3 py-2 rounded-xl border text-xs ${inputCls}`}
                />
              </div>
              <div className="grid grid-cols-2 gap-2">
                <button
                  type="button"
                  onClick={() => {
                    setHolidayForDate(rangeStart, holidayKind, holidayNote);
                    showToast(`Holiday saved for ${rangeStart}`);
                  }}
                  className={`py-2.5 rounded-xl text-xs font-bold text-[#4F46E5] cursor-pointer ${bgAlt}`}
                >
                  Mark start date only
                </button>
                <button
                  type="button"
                  onClick={applyHolidayRange}
                  className="py-2.5 rounded-xl bg-[#4F46E5] text-white text-xs font-bold cursor-pointer"
                >
                  Apply to every date in this range
                </button>
              </div>
            </div>

            <div className="space-y-2">
              <h3 className="text-sm font-bold">Saved holidays ({localDb.holidays.length})</h3>
              {localDb.holidays.length === 0 ? (
                <p className={`text-xs ${textMuted}`}>No holidays saved yet.</p>
              ) : (
                localDb.holidays.map((h) => (
                  <div
                    key={h.date}
                    className={`rounded-2xl p-3.5 border flex items-center justify-between gap-2 ${bgCard}`}
                  >
                    <div>
                      <p className="text-sm font-bold">{h.date}</p>
                      <p className={`text-xs ${textMuted}`}>
                        {h.kind === 'OFFICIAL' ? 'Official holiday' : 'College closed'}
                        {h.note ? ` • ${h.note}` : ''}
                      </p>
                    </div>
                    <button
                      type="button"
                      onClick={() => clearHoliday(h.date)}
                      className={`px-3 py-1.5 rounded-xl text-xs font-semibold text-[#DC4458] cursor-pointer ${bgAlt}`}
                    >
                      Remove
                    </button>
                  </div>
                ))
              )}
            </div>
          </div>
        )}

        {/* TAB 5: STATS */}
        {activeTab === 'Stats' && (
          <div className="space-y-4">
            <div>
              <h2 className="text-2xl font-extrabold">Attendance statistics</h2>
              <p className={`text-xs ${textMuted}`}>
                Attendance % = Attended ÷ (Attended + Not attended) × 100. Officially off and
                pending classes are not counted.
              </p>
            </div>

            <div className={`rounded-2xl p-5 border ${bgCard}`}>
              <p className={`text-[10px] font-bold tracking-wider uppercase ${textMuted}`}>
                OVERALL ATTENDANCE
              </p>
              <p
                className={`text-4xl font-extrabold mt-1 ${
                  stats.percentage >= localDb.settings.attendanceGoal
                    ? 'text-[#16A36E]'
                    : 'text-[#4F46E5]'
                }`}
              >
                {stats.percentage}%
              </p>
              <p className={`text-xs mt-1 ${textMuted}`}>
                {stats.percentage >= localDb.settings.attendanceGoal
                  ? 'Great! You are meeting your attendance goal.'
                  : `Keep going — you need ${localDb.settings.attendanceGoal}% to reach your goal.`}
              </p>
            </div>

            <div className="grid grid-cols-3 gap-2.5">
              <div className={`rounded-2xl p-3.5 border ${bgCard}`}>
                <p className="text-2xl font-extrabold text-[#16A36E]">{stats.attended}</p>
                <p className={`text-[10px] font-bold uppercase ${textMuted}`}>Attended</p>
              </div>
              <div className={`rounded-2xl p-3.5 border ${bgCard}`}>
                <p className="text-2xl font-extrabold text-[#DC4458]">{stats.missed}</p>
                <p className={`text-[10px] font-bold uppercase ${textMuted}`}>Not attended</p>
              </div>
              <div className={`rounded-2xl p-3.5 border ${bgCard}`}>
                <p className="text-2xl font-extrabold text-[#CC8B23]">{stats.off}</p>
                <p className={`text-[10px] font-bold uppercase ${textMuted}`}>Officially off</p>
              </div>
            </div>

            <div className={`rounded-2xl p-4 border space-y-3 ${bgCard}`}>
              <p className="text-xs font-bold tracking-wider uppercase text-[#4F46E5]">
                SUBJECT-WISE ATTENDANCE
              </p>
              {stats.bySubject.length === 0 ? (
                <p className={`text-xs ${textMuted}`}>
                  Mark attendance for your classes to see each subject&apos;s percentage here.
                </p>
              ) : (
                stats.bySubject.map((sub) => (
                  <div key={sub.subject} className="space-y-1">
                    <div className="flex items-center justify-between">
                      <div>
                        <p className="text-sm font-bold">{sub.subject}</p>
                        <p className={`text-[11px] ${textMuted}`}>
                          {sub.attended} attended • {sub.missed} missed • {sub.off} off
                        </p>
                      </div>
                      <span
                        className={`text-base font-extrabold ${
                          sub.percentage >= localDb.settings.attendanceGoal
                            ? 'text-[#16A36E]'
                            : 'text-[#4F46E5]'
                        }`}
                      >
                        {sub.percentage}%
                      </span>
                    </div>
                    <div className={`w-full h-1.5 rounded-full overflow-hidden ${bgAlt}`}>
                      <div
                        className={`h-full rounded-full ${
                          sub.percentage >= localDb.settings.attendanceGoal
                            ? 'bg-[#16A36E]'
                            : 'bg-[#4F46E5]'
                        }`}
                        style={{ width: `${Math.min(100, sub.percentage)}%` }}
                      />
                    </div>
                  </div>
                ))
              )}
            </div>
          </div>
        )}

        {/* TAB 6: NOTES (LOCAL ONLY — EXCLUDED FROM CLOUD SYNC) */}
        {activeTab === 'Notes' && (
          <div className="space-y-3">
            <div>
              <h2 className="text-2xl font-extrabold">Notes &amp; tasks</h2>
              <p className={`text-xs ${textMuted}`}>
                Private on-device notes. Deliberately excluded from Firebase cloud sync and backup
                archives.
              </p>
            </div>

            <button
              type="button"
              onClick={() => setNoteModalOpen(true)}
              className="w-full py-3 rounded-2xl bg-[#4F46E5] text-white text-sm font-bold cursor-pointer"
            >
              + Create a note
            </button>

            {localDb.notes.length === 0 ? (
              <p className={`text-xs ${textMuted}`}>No notes yet. Add your first note above.</p>
            ) : (
              localDb.notes.map((n) => (
                <div key={n.id} className={`rounded-2xl p-4 border space-y-1.5 ${bgCard}`}>
                  <h3 className="text-base font-bold">{n.title}</h3>
                  <p className="text-[11px] font-semibold text-[#4F46E5]">
                    {n.date}
                    {n.subject ? ` • ${n.subject}` : ''}
                  </p>
                  <p className={`text-sm whitespace-pre-wrap ${textMuted}`}>{n.body}</p>
                  <button
                    type="button"
                    onClick={() =>
                      setLocalDb((prev) => ({
                        ...prev,
                        notes: prev.notes.filter((x) => x.id !== n.id),
                      }))
                    }
                    className={`mt-2 px-3 py-1.5 rounded-xl text-xs font-semibold text-[#DC4458] cursor-pointer ${bgAlt}`}
                  >
                    Delete note
                  </button>
                </div>
              ))
            )}
          </div>
        )}
      </main>

      {/* Six-Section Bottom Navigation matching CLG MATE */}
      <nav className={`fixed bottom-0 inset-x-0 z-30 border-t px-1 py-1.5 ${bgCard}`}>
        <div className="max-w-2xl mx-auto grid grid-cols-6 gap-1">
          {navItems.map((tab) => {
            const selected = activeTab === tab.id;
            return (
              <button
                key={tab.id}
                type="button"
                onClick={() => setActiveTab(tab.id)}
                className={`flex flex-col items-center justify-center py-2 rounded-2xl transition-colors cursor-pointer ${
                  selected ? `${bgAlt} text-[#4F46E5] font-bold` : textMuted
                }`}
              >
                {tab.icon}
                <span className="text-[11px] mt-0.5">{tab.label}</span>
              </button>
            );
          })}
        </div>
      </nav>

      {/* Add / Edit Class Modal */}
      {classModal.open && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/55 p-4">
          <div className={`w-full max-w-md rounded-3xl border p-5 space-y-3 ${bgCard}`}>
            <h3 className="text-lg font-bold">
              {classModal.editing ? 'Edit class' : 'Add class'}
            </h3>
            <input
              value={clsSubject}
              onChange={(e) => setClsSubject(e.target.value)}
              placeholder="Subject name *"
              className={`w-full px-3 py-2.5 rounded-xl border text-sm ${inputCls}`}
            />
            <input
              value={clsTeacher}
              onChange={(e) => setClsTeacher(e.target.value)}
              placeholder="Teacher / Sir / Madam"
              className={`w-full px-3 py-2.5 rounded-xl border text-sm ${inputCls}`}
            />
            <input
              value={clsRoom}
              onChange={(e) => setClsRoom(e.target.value)}
              placeholder="Room / Lab (optional)"
              className={`w-full px-3 py-2.5 rounded-xl border text-sm ${inputCls}`}
            />
            <div className="grid grid-cols-2 gap-2">
              <div>
                <label className={`block text-[11px] font-semibold mb-1 ${textMuted}`}>
                  Start time
                </label>
                <input
                  type="time"
                  value={clsStart}
                  onChange={(e) => setClsStart(e.target.value)}
                  className={`w-full px-3 py-2 rounded-xl border text-sm ${inputCls}`}
                />
              </div>
              <div>
                <label className={`block text-[11px] font-semibold mb-1 ${textMuted}`}>
                  End time
                </label>
                <input
                  type="time"
                  value={clsEnd}
                  onChange={(e) => setClsEnd(e.target.value)}
                  className={`w-full px-3 py-2 rounded-xl border text-sm ${inputCls}`}
                />
              </div>
            </div>
            <div className="grid grid-cols-2 gap-2">
              <select
                value={clsScheduleType}
                onChange={(e) => setClsScheduleType(e.target.value as 'date' | 'weekly')}
                className={`px-3 py-2.5 rounded-xl border text-xs ${inputCls}`}
              >
                <option value="date">Only selected date ({selectedDate})</option>
                <option value="weekly">Repeat every week</option>
              </select>
              {clsScheduleType === 'weekly' && (
                <select
                  value={clsWeekday}
                  onChange={(e) => setClsWeekday(Number(e.target.value))}
                  className={`px-3 py-2.5 rounded-xl border text-xs ${inputCls}`}
                >
                  {DAY_NAMES.map((d, idx) => (
                    <option key={d} value={idx + 1}>
                      {d}
                    </option>
                  ))}
                </select>
              )}
            </div>
            <select
              value={clsReminder}
              onChange={(e) => setClsReminder(Number(e.target.value))}
              className={`w-full px-3 py-2.5 rounded-xl border text-xs ${inputCls}`}
            >
              <option value={0}>No reminder</option>
              <option value={5}>5 minutes before</option>
              <option value={10}>10 minutes before</option>
              <option value={15}>15 minutes before</option>
              <option value={20}>20 minutes before</option>
              <option value={30}>30 minutes before</option>
              <option value={60}>1 hour before</option>
            </select>
            <div className="flex gap-2 pt-2">
              <button
                type="button"
                onClick={() => setClassModal({ open: false, editing: null, dateOnly: true })}
                className={`flex-1 py-2.5 rounded-xl text-sm font-semibold cursor-pointer ${bgAlt}`}
              >
                Cancel
              </button>
              <button
                type="button"
                onClick={saveClassForm}
                className="flex-1 py-2.5 rounded-xl bg-[#4F46E5] text-white text-sm font-semibold cursor-pointer"
              >
                Save
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Class Note Modal */}
      {classNoteModal.open && classNoteModal.item && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/55 p-4">
          <div className={`w-full max-w-md rounded-3xl border p-5 space-y-3 ${bgCard}`}>
            <h3 className="text-base font-bold">
              Class note • {classNoteModal.item.subject}
            </h3>
            <textarea
              rows={4}
              value={classNoteModal.note}
              onChange={(e) => setClassNoteModal({ ...classNoteModal, note: e.target.value })}
              placeholder="Write a note for this class…"
              className={`w-full px-3 py-2.5 rounded-xl border text-sm ${inputCls}`}
            />
            <div className="flex gap-2">
              <button
                type="button"
                onClick={() => setClassNoteModal({ open: false, item: null, note: '' })}
                className={`flex-1 py-2.5 rounded-xl text-sm font-semibold cursor-pointer ${bgAlt}`}
              >
                Cancel
              </button>
              <button
                type="button"
                onClick={() => {
                  setLocalDb((prev) =>
                    setAttendanceNotePreservingStatus(
                      prev,
                      selectedDate,
                      classNoteModal.item!,
                      classNoteModal.note.trim()
                    )
                  );
                  setClassNoteModal({ open: false, item: null, note: '' });
                  showToast('Class note saved');
                }}
                className="flex-1 py-2.5 rounded-xl bg-[#4F46E5] text-white text-sm font-semibold cursor-pointer"
              >
                Save note
              </button>
            </div>
          </div>
        </div>
      )}

      {/* New Private Note Modal */}
      {noteModalOpen && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/55 p-4">
          <div className={`w-full max-w-md rounded-3xl border p-5 space-y-3 ${bgCard}`}>
            <h3 className="text-lg font-bold">New note (Local only)</h3>
            <input
              value={newNoteTitle}
              onChange={(e) => setNewNoteTitle(e.target.value)}
              placeholder="Note title *"
              className={`w-full px-3 py-2.5 rounded-xl border text-sm ${inputCls}`}
            />
            <input
              value={newNoteSubject}
              onChange={(e) => setNewNoteSubject(e.target.value)}
              placeholder="Subject (optional)"
              className={`w-full px-3 py-2.5 rounded-xl border text-sm ${inputCls}`}
            />
            <textarea
              rows={4}
              value={newNoteBody}
              onChange={(e) => setNewNoteBody(e.target.value)}
              placeholder="Write your note…"
              className={`w-full px-3 py-2.5 rounded-xl border text-sm ${inputCls}`}
            />
            <div className="flex gap-2">
              <button
                type="button"
                onClick={() => setNoteModalOpen(false)}
                className={`flex-1 py-2.5 rounded-xl text-sm font-semibold cursor-pointer ${bgAlt}`}
              >
                Cancel
              </button>
              <button
                type="button"
                onClick={handleSaveNote}
                className="flex-1 py-2.5 rounded-xl bg-[#4F46E5] text-white text-sm font-semibold cursor-pointer"
              >
                Save
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Profile, Settings, Firebase Auth/Sync & Android Pack Modal */}
      <ProfileSettingsModal
        open={settingsOpen}
        onClose={() => setSettingsOpen(false)}
        isDark={isDark}
        localDb={localDb}
        firebaseUser={firebaseUser}
        syncBusy={syncBusy}
        onSaveSettings={(nextSettings: ProfileSettings) => {
          setLocalDb((prev) => ({
            ...prev,
            settings: nextSettings,
            syncState: { ...prev.syncState, pendingCount: prev.syncState.pendingCount + 1 },
          }));
          showToast('Settings saved');
        }}
        onSignInGoogle={() => void handleGoogleSignIn()}
        onSignOutGoogle={() => void handleGoogleSignOut()}
        onSyncNow={() => firebaseUser && void executeSync(firebaseUser, false)}
        onResolveConflict={(c, ch) => void handleResolveConflict(c, ch)}
        onRestoreBackup={(restored) => {
          setLocalDb((prev) => ({
            ...prev,
            classes: restored.classes,
            attendance: restored.attendance,
            holidays: restored.holidays,
            cancelled: restored.cancelled,
            settings: { ...prev.settings, ...restored.settings },
            // Notes are strictly preserved untouched!
            notes: prev.notes,
            syncState: { ...prev.syncState, pendingCount: prev.syncState.pendingCount + 1 },
          }));
        }}
      />
    </div>
  );
};
