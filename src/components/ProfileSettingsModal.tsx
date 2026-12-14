import React, { useState } from 'react';
import { User } from 'firebase/auth';
import {
  AlertTriangle,
  CheckCircle2,
  Cloud,
  CloudOff,
  Download,
  FileCode2,
  FileText,
  Lock,
  LogIn,
  LogOut,
  RefreshCw,
  ShieldCheck,
  Upload,
  X,
} from 'lucide-react';
import {
  AppearanceTheme,
  LocalDatabase,
  ProfileSettings,
  StudentGroup,
  SyncConflict,
} from '../types';
import { decryptBackupArchive, encryptBackupArchive } from '../lib/backupCrypto';
import { FIREBASE_PROJECT_ID, FIRESTORE_DATABASE_ID } from '../lib/firebase';

interface Props {
  open: boolean;
  onClose: () => void;
  isDark: boolean;
  localDb: LocalDatabase;
  firebaseUser: User | null;
  syncBusy: boolean;
  onSaveSettings: (next: ProfileSettings) => void;
  onSignInGoogle: () => void;
  onSignOutGoogle: () => void;
  onSyncNow: () => void;
  onResolveConflict: (conflict: SyncConflict, choice: 'KEEP_LOCAL' | 'KEEP_CLOUD') => void;
  onRestoreBackup: (snapshot: {
    classes: LocalDatabase['classes'];
    attendance: LocalDatabase['attendance'];
    holidays: LocalDatabase['holidays'];
    cancelled: LocalDatabase['cancelled'];
    settings: Omit<ProfileSettings, 'photoDataUrl'>;
  }) => void;
}

export const ProfileSettingsModal: React.FC<Props> = ({
  open,
  onClose,
  isDark,
  localDb,
  firebaseUser,
  syncBusy,
  onSaveSettings,
  onSignInGoogle,
  onSignOutGoogle,
  onSyncNow,
  onResolveConflict,
  onRestoreBackup,
}) => {
  const [name, setName] = useState(localDb.settings.studentName);
  const [group, setGroup] = useState<StudentGroup>(localDb.settings.studentGroup);
  const [goal, setGoal] = useState(String(localDb.settings.attendanceGoal));
  const [reminderLead, setReminderLead] = useState(localDb.settings.defaultReminderMinutes);
  const [theme, setTheme] = useState<AppearanceTheme>(localDb.settings.appearanceTheme);
  const [timeFormat24, setTimeFormat24] = useState(localDb.settings.timeFormat24);
  const [remindersEnabled, setRemindersEnabled] = useState(localDb.settings.remindersEnabled);
  const [attendancePromptEnabled, setAttendancePromptEnabled] = useState(
    localDb.settings.attendancePromptEnabled
  );
  const [reminderVibration, setReminderVibration] = useState(localDb.settings.reminderVibration);
  const [photoDataUrl, setPhotoDataUrl] = useState(localDb.settings.photoDataUrl);

  const [backupPassword, setBackupPassword] = useState('');
  const [backupNotice, setBackupNotice] = useState('');
  const [showSignOutConfirm, setShowSignOutConfirm] = useState(false);

  if (!open) return null;

  const pendingConflicts = localDb.conflicts.filter((c) => c.resolution === 'PENDING');
  const checkpoint = firebaseUser ? localDb.checkpoints[firebaseUser.uid] : undefined;

  const cardBg = isDark ? 'bg-[#171F31] border-[#293550]' : 'bg-white border-[#E2E7F1]';
  const altBg = isDark ? 'bg-[#212B42]' : 'bg-[#EEF2FA]';
  const textMain = isDark ? 'text-[#F1F5F9]' : 'text-[#182235]';
  const textMuted = isDark ? 'text-[#94A3B8]' : 'text-[#68758B]';
  const inputCls = isDark
    ? 'bg-[#0E1320] border-[#293550] text-[#F1F5F9]'
    : 'bg-[#F6F8FC] border-[#D3DDE8] text-[#182235]';

  const handlePhotoUpload = (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    if (file.size > 2 * 1024 * 1024) {
      setBackupNotice('Profile photo must be smaller than 2 MB.');
      return;
    }
    const reader = new FileReader();
    reader.onload = () => {
      if (typeof reader.result === 'string') setPhotoDataUrl(reader.result);
    };
    reader.readAsDataURL(file);
  };

  const handleExportEncrypted = async () => {
    setBackupNotice('');
    try {
      const encrypted = await encryptBackupArchive(localDb, backupPassword);
      const blob = new Blob([encrypted], { type: 'application/octet-stream' });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = `clgmate-backup-${new Date().toISOString().slice(0, 10)}.clgm`;
      a.click();
      URL.revokeObjectURL(url);
      setBackupNotice('Encrypted .clgm backup exported (Notes and secrets excluded).');
    } catch (err) {
      setBackupNotice(err instanceof Error ? err.message : 'Export failed.');
    }
  };

  const handleImportEncrypted = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    setBackupNotice('');
    try {
      const text = await file.text();
      const restored = await decryptBackupArchive(text, backupPassword);
      onRestoreBackup(restored);
      setBackupNotice('Encrypted .clgm backup verified and restored. Existing Notes preserved.');
    } catch (err) {
      setBackupNotice(err instanceof Error ? err.message : 'Import failed.');
    }
  };

  const handleSave = () => {
    const parsedGoal = Math.max(1, Math.min(100, Number.parseInt(goal, 10) || 75));
    onSaveSettings({
      studentName: name.trim().slice(0, 120),
      studentGroup: group,
      attendanceGoal: parsedGoal,
      defaultReminderMinutes: reminderLead,
      appearanceTheme: theme,
      timeFormat24,
      remindersEnabled,
      attendancePromptEnabled,
      reminderVibration,
      photoDataUrl,
      updatedAt: Date.now(),
    });
    onClose();
  };

  return (
    <div className="fixed inset-0 z-50 flex items-end sm:items-center justify-center bg-black/55 p-0 sm:p-4">
      <div
        className={`w-full max-w-lg max-h-[92vh] overflow-y-auto rounded-t-3xl sm:rounded-3xl border shadow-2xl ${cardBg} ${textMain}`}
      >
        <div className="sticky top-0 z-10 flex items-center justify-between px-5 py-4 border-b border-inherit bg-inherit">
          <div>
            <p className="text-[11px] font-bold tracking-wider uppercase text-[#4F46E5]">
              CLG MATE v2.5.0
            </p>
            <h2 className="text-lg font-bold">Student profile &amp; app settings</h2>
          </div>
          <button
            type="button"
            onClick={onClose}
            className={`p-2 rounded-xl cursor-pointer ${altBg}`}
            aria-label="Close settings"
          >
            <X className="w-5 h-5" />
          </button>
        </div>

        <div className="p-5 space-y-5">
          {/* Google Account & Firebase Cloud Sync */}
          <section className={`rounded-2xl p-4 border ${cardBg}`}>
            <div className="flex items-center justify-between gap-2">
              <div className="flex items-center gap-2">
                {firebaseUser ? (
                  <Cloud className="w-5 h-5 text-[#16A36E]" />
                ) : (
                  <CloudOff className="w-5 h-5 text-[#CC8B23]" />
                )}
                <span className="text-xs font-bold tracking-wider uppercase text-[#4F46E5]">
                  Google Account &amp; Firebase Sync
                </span>
              </div>
              <span
                className={`text-[11px] font-bold px-2.5 py-0.5 rounded-lg ${
                  firebaseUser
                    ? 'bg-[#16A36E]/15 text-[#16A36E]'
                    : 'bg-[#CC8B23]/15 text-[#CC8B23]'
                }`}
              >
                {firebaseUser ? localDb.syncState.status : 'GUEST MODE'}
              </span>
            </div>

            {firebaseUser ? (
              <div className="mt-3 space-y-3">
                <div className="flex items-center gap-3">
                  {firebaseUser.photoURL ? (
                    <img
                      src={firebaseUser.photoURL}
                      alt="Google account"
                      className="w-10 h-10 rounded-full object-cover"
                    />
                  ) : (
                    <div className="w-10 h-10 rounded-full bg-[#4F46E5] text-white flex items-center justify-center font-bold">
                      {(firebaseUser.displayName || firebaseUser.email || 'G')[0].toUpperCase()}
                    </div>
                  )}
                  <div className="min-w-0 flex-1">
                    <p className="font-semibold text-sm truncate">
                      {firebaseUser.displayName || 'Google Account'}
                    </p>
                    <p className={`text-xs truncate ${textMuted}`}>{firebaseUser.email}</p>
                  </div>
                </div>

                <div className={`text-xs rounded-xl p-3 space-y-1 ${altBg}`}>
                  <p>
                    <span className="font-semibold">Last successful sync:</span>{' '}
                    {localDb.syncState.lastSyncAt > 0
                      ? new Date(localDb.syncState.lastSyncAt).toLocaleString()
                      : 'Not synced yet'}
                  </p>
                  <p>
                    <span className="font-semibold">Pending local uploads:</span>{' '}
                    {localDb.syncState.pendingCount}
                  </p>
                  {checkpoint && (
                    <p className="flex items-center gap-1.5 text-[#16A36E] font-medium">
                      <ShieldCheck className="w-3.5 h-3.5 shrink-0" />
                      Migration: {checkpoint.status} ({checkpoint.verifiedRoutines} routines,{' '}
                      {checkpoint.verifiedAttendance} attendance, {checkpoint.verifiedHolidays}{' '}
                      holidays)
                    </p>
                  )}
                  {localDb.syncState.lastError && (
                    <p className="text-[#DC4458]">{localDb.syncState.lastError}</p>
                  )}
                </div>

                <div className="grid grid-cols-2 gap-2">
                  <button
                    type="button"
                    disabled={syncBusy}
                    onClick={onSyncNow}
                    className="flex items-center justify-center gap-2 py-2.5 px-3 rounded-xl bg-[#4F46E5] text-white text-xs font-semibold cursor-pointer disabled:opacity-60"
                  >
                    <RefreshCw className={`w-4 h-4 ${syncBusy ? 'animate-spin' : ''}`} />
                    {syncBusy ? 'Syncing…' : 'Sync Now'}
                  </button>
                  <button
                    type="button"
                    onClick={() => setShowSignOutConfirm(true)}
                    className={`flex items-center justify-center gap-2 py-2.5 px-3 rounded-xl text-xs font-semibold text-[#DC4458] cursor-pointer ${altBg}`}
                  >
                    <LogOut className="w-4 h-4" />
                    Sign Out
                  </button>
                </div>

                {showSignOutConfirm && (
                  <div className={`rounded-xl p-3 border border-[#DC4458]/40 ${altBg} space-y-2`}>
                    <p className="text-xs font-semibold">
                      Sign out and return to Guest Mode?
                    </p>
                    <p className={`text-[11px] ${textMuted}`}>
                      All local attendance, routine, holidays, notes, and settings stay safely on
                      this device.
                    </p>
                    <div className="flex gap-2">
                      <button
                        type="button"
                        onClick={() => {
                          setShowSignOutConfirm(false);
                          onSignOutGoogle();
                        }}
                        className="px-3 py-1.5 rounded-lg bg-[#DC4458] text-white text-xs font-semibold cursor-pointer"
                      >
                        Confirm Sign Out
                      </button>
                      <button
                        type="button"
                        onClick={() => setShowSignOutConfirm(false)}
                        className={`px-3 py-1.5 rounded-lg text-xs font-semibold cursor-pointer ${cardBg}`}
                      >
                        Cancel
                      </button>
                    </div>
                  </div>
                )}
              </div>
            ) : (
              <div className="mt-3 space-y-3">
                <p className={`text-xs leading-relaxed ${textMuted}`}>
                  You are using <strong>Guest Mode</strong> (offline-first local storage). Sign in
                  with Google to create an encrypted pre-migration snapshot and safely sync your
                  routine, attendance, holidays, and settings to private Cloud Firestore.{' '}
                  <strong>Notes are never uploaded.</strong>
                </p>
                <button
                  type="button"
                  disabled={syncBusy}
                  onClick={onSignInGoogle}
                  className="w-full flex items-center justify-center gap-2 py-3 rounded-xl bg-[#4F46E5] text-white text-sm font-semibold cursor-pointer disabled:opacity-60"
                >
                  <LogIn className="w-4 h-4" />
                  {syncBusy ? 'Connecting…' : 'Sign in with Google (Safe Migration)'}
                </button>
              </div>
            )}

            {/* Preserved Sync Conflicts */}
            {pendingConflicts.length > 0 && (
              <div className="mt-4 pt-3 border-t border-inherit space-y-2">
                <div className="flex items-center gap-1.5 text-[#CC8B23] text-xs font-bold">
                  <AlertTriangle className="w-4 h-4" />
                  Preserved Sync Conflicts ({pendingConflicts.length})
                </div>
                <p className={`text-[11px] ${textMuted}`}>
                  Both local and cloud edits were preserved. Choose which version to keep:
                </p>
                {pendingConflicts.map((conflict) => (
                  <div key={conflict.id} className={`rounded-xl p-3 text-xs space-y-2 ${altBg}`}>
                    <p className="font-bold uppercase text-[10px] text-[#4F46E5]">
                      {conflict.entityType} • {conflict.targetSyncId}
                    </p>
                    <p>
                      <strong>Local:</strong> {conflict.localSummary}
                    </p>
                    <p>
                      <strong>Cloud:</strong> {conflict.cloudSummary}
                    </p>
                    <div className="flex gap-2">
                      <button
                        type="button"
                        onClick={() => onResolveConflict(conflict, 'KEEP_LOCAL')}
                        className="flex-1 py-1.5 rounded-lg bg-[#4F46E5] text-white font-semibold cursor-pointer"
                      >
                        Keep Local
                      </button>
                      <button
                        type="button"
                        onClick={() => onResolveConflict(conflict, 'KEEP_CLOUD')}
                        className="flex-1 py-1.5 rounded-lg bg-[#16A36E] text-white font-semibold cursor-pointer"
                      >
                        Keep Cloud
                      </button>
                    </div>
                  </div>
                ))}
              </div>
            )}
          </section>

          {/* Student Profile */}
          <section className="space-y-3">
            <p className="text-xs font-bold tracking-wider uppercase text-[#4F46E5]">
              Student Profile &amp; Preferences
            </p>
            <div className="flex items-center gap-3">
              {photoDataUrl ? (
                <img
                  src={photoDataUrl}
                  alt="Profile"
                  className="w-14 h-14 rounded-2xl object-cover border border-inherit"
                />
              ) : (
                <div className="w-14 h-14 rounded-2xl bg-[#4F46E5] text-white flex items-center justify-center font-bold text-lg">
                  {(name.trim() || 'CM').slice(0, 2).toUpperCase()}
                </div>
              )}
              <div className="flex flex-wrap gap-2">
                <label
                  className={`px-3 py-2 rounded-xl text-xs font-semibold text-[#4F46E5] cursor-pointer ${altBg}`}
                >
                  Choose profile photo
                  <input
                    type="file"
                    accept="image/*"
                    onChange={handlePhotoUpload}
                    className="hidden"
                  />
                </label>
                {photoDataUrl && (
                  <button
                    type="button"
                    onClick={() => setPhotoDataUrl('')}
                    className={`px-3 py-2 rounded-xl text-xs font-semibold text-[#DC4458] cursor-pointer ${altBg}`}
                  >
                    Remove photo
                  </button>
                )}
              </div>
            </div>

            <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
              <div>
                <label className={`block text-xs font-semibold mb-1 ${textMuted}`}>
                  Student name
                </label>
                <input
                  value={name}
                  onChange={(e) => setName(e.target.value)}
                  placeholder="Your name"
                  className={`w-full px-3 py-2.5 rounded-xl border text-sm ${inputCls}`}
                />
              </div>
              <div>
                <label className={`block text-xs font-semibold mb-1 ${textMuted}`}>
                  Practical group (A / B / C / D)
                </label>
                <select
                  value={group}
                  onChange={(e) => setGroup(e.target.value as StudentGroup)}
                  className={`w-full px-3 py-2.5 rounded-xl border text-sm ${inputCls}`}
                >
                  {(['A', 'B', 'C', 'D'] as const).map((g) => (
                    <option key={g} value={g}>
                      Group {g}
                    </option>
                  ))}
                </select>
              </div>
              <div>
                <label className={`block text-xs font-semibold mb-1 ${textMuted}`}>
                  Attendance goal (%)
                </label>
                <input
                  type="number"
                  min={1}
                  max={100}
                  value={goal}
                  onChange={(e) => setGoal(e.target.value)}
                  className={`w-full px-3 py-2.5 rounded-xl border text-sm ${inputCls}`}
                />
              </div>
              <div>
                <label className={`block text-xs font-semibold mb-1 ${textMuted}`}>
                  Default class reminder
                </label>
                <select
                  value={reminderLead}
                  onChange={(e) => setReminderLead(Number(e.target.value))}
                  className={`w-full px-3 py-2.5 rounded-xl border text-sm ${inputCls}`}
                >
                  <option value={0}>No reminder by default</option>
                  <option value={5}>5 minutes before</option>
                  <option value={10}>10 minutes before</option>
                  <option value={15}>15 minutes before</option>
                  <option value={20}>20 minutes before</option>
                  <option value={30}>30 minutes before</option>
                  <option value={60}>1 hour before</option>
                </select>
              </div>
              <div>
                <label className={`block text-xs font-semibold mb-1 ${textMuted}`}>
                  Appearance
                </label>
                <select
                  value={theme}
                  onChange={(e) => setTheme(e.target.value as AppearanceTheme)}
                  className={`w-full px-3 py-2.5 rounded-xl border text-sm ${inputCls}`}
                >
                  <option value="light">Light theme</option>
                  <option value="dark">Dark theme</option>
                  <option value="system">Use device theme</option>
                </select>
              </div>
              <div>
                <label className={`block text-xs font-semibold mb-1 ${textMuted}`}>
                  Time format
                </label>
                <select
                  value={timeFormat24 ? '24' : '12'}
                  onChange={(e) => setTimeFormat24(e.target.value === '24')}
                  className={`w-full px-3 py-2.5 rounded-xl border text-sm ${inputCls}`}
                >
                  <option value="12">12-hour clock (AM / PM)</option>
                  <option value="24">24-hour clock</option>
                </select>
              </div>
            </div>

            <div className={`rounded-xl p-3 space-y-2 text-xs ${altBg}`}>
              <label className="flex items-center gap-2 cursor-pointer">
                <input
                  type="checkbox"
                  checked={remindersEnabled}
                  onChange={(e) => setRemindersEnabled(e.target.checked)}
                />
                Enable class reminder notifications
              </label>
              <label className="flex items-center gap-2 cursor-pointer">
                <input
                  type="checkbox"
                  checked={attendancePromptEnabled}
                  onChange={(e) => setAttendancePromptEnabled(e.target.checked)}
                />
                Ask for attendance 20 minutes before class
              </label>
              <label className="flex items-center gap-2 cursor-pointer">
                <input
                  type="checkbox"
                  checked={reminderVibration}
                  onChange={(e) => setReminderVibration(e.target.checked)}
                />
                Vibrate for important reminders
              </label>
            </div>
          </section>

          {/* Encrypted .clgm Manual Backup & Restore */}
          <section className={`rounded-2xl p-4 border space-y-3 ${cardBg}`}>
            <div className="flex items-center gap-2">
              <Lock className="w-4 h-4 text-[#4F46E5]" />
              <span className="text-xs font-bold tracking-wider uppercase text-[#4F46E5]">
                Encrypted Backup &amp; Restore (.clgm AES-256-GCM)
              </span>
            </div>
            <p className={`text-xs ${textMuted}`}>
              Export or restore your routine, attendance, holidays, and settings with a 10–128
              character Backup Password. Notes remain private and unchanged on restore.
            </p>
            <input
              type="password"
              value={backupPassword}
              onChange={(e) => setBackupPassword(e.target.value)}
              placeholder="Backup password (10–128 characters)"
              className={`w-full px-3 py-2.5 rounded-xl border text-sm ${inputCls}`}
            />
            <div className="grid grid-cols-2 gap-2">
              <button
                type="button"
                onClick={handleExportEncrypted}
                className={`flex items-center justify-center gap-1.5 py-2.5 px-3 rounded-xl text-xs font-semibold text-[#4F46E5] cursor-pointer ${altBg}`}
              >
                <Download className="w-4 h-4" />
                Export .clgm
              </button>
              <label
                className={`flex items-center justify-center gap-1.5 py-2.5 px-3 rounded-xl text-xs font-semibold text-[#16A36E] cursor-pointer ${altBg}`}
              >
                <Upload className="w-4 h-4" />
                Import .clgm
                <input
                  type="file"
                  accept=".clgm,.txt,application/octet-stream"
                  onChange={handleImportEncrypted}
                  className="hidden"
                />
              </label>
            </div>
            {backupNotice && (
              <p className="text-xs font-medium text-[#16A36E] flex items-center gap-1.5">
                <CheckCircle2 className="w-4 h-4 shrink-0" />
                {backupNotice}
              </p>
            )}
          </section>

          {/* Android v2.5.0 Upgrade Deliverables Pack */}
          <section className={`rounded-2xl p-4 border space-y-2.5 ${cardBg}`}>
            <p className="text-xs font-bold tracking-wider uppercase text-[#4F46E5]">
              Android v2.5.0 Upgrade Pack (com.clgmate.app)
            </p>
            <p className={`text-xs leading-relaxed ${textMuted}`}>
              Firebase Project: <code>{FIREBASE_PROJECT_ID}</code> • Database:{' '}
              <code className="break-all">{FIRESTORE_DATABASE_ID}</code>. Build on your same
              Termux environment to preserve your signing key for a zero-data-loss in-place update
              over v2.4.0.
            </p>
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-2">
              <a
                href="/downloads/CLG-MATE-v2.5.0-SOURCE.zip"
                download
                className="flex items-center justify-center gap-2 py-2.5 px-3 rounded-xl bg-[#4F46E5] text-white text-xs font-semibold"
              >
                <Download className="w-4 h-4" />
                CLG-MATE-v2.5.0-SOURCE.zip
              </a>
              <a
                href="/downloads/firestore.rules"
                download
                className={`flex items-center justify-center gap-2 py-2.5 px-3 rounded-xl text-xs font-semibold text-[#4F46E5] ${altBg}`}
              >
                <FileCode2 className="w-4 h-4" />
                firestore.rules
              </a>
              <a
                href="/downloads/MIGRATION-AND-RECOVERY.md"
                download
                className={`flex items-center justify-center gap-2 py-2.5 px-3 rounded-xl text-xs font-semibold ${altBg}`}
              >
                <FileText className="w-4 h-4" />
                Migration &amp; Recovery Doc
              </a>
              <a
                href="/downloads/BUILD-AND-UPDATE-GUIDE.md"
                download
                className={`flex items-center justify-center gap-2 py-2.5 px-3 rounded-xl text-xs font-semibold ${altBg}`}
              >
                <FileText className="w-4 h-4" />
                Signing &amp; Termux Guide
              </a>
            </div>
          </section>

          <div className="flex gap-2 pt-2">
            <button
              type="button"
              onClick={onClose}
              className={`flex-1 py-3 rounded-xl text-sm font-semibold cursor-pointer ${altBg}`}
            >
              Cancel
            </button>
            <button
              type="button"
              onClick={handleSave}
              className="flex-1 py-3 rounded-xl bg-[#4F46E5] text-white text-sm font-semibold cursor-pointer"
            >
              Save settings
            </button>
          </div>
        </div>
      </div>
    </div>
  );
};
