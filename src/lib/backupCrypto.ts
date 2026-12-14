import { LocalDatabase } from '../types';

const MAGIC = 'CLGM25';
const SALT_BYTES = 16;
const IV_BYTES = 12;
const ITERATIONS = 120000;

export interface BackupSnapshotPayload {
  schemaVersion: number;
  exportedAt: string;
  classes: LocalDatabase['classes'];
  attendance: LocalDatabase['attendance'];
  holidays: LocalDatabase['holidays'];
  cancelled: LocalDatabase['cancelled'];
  settings: Omit<LocalDatabase['settings'], 'photoDataUrl'>;
  // Notes, Gemini API keys, and OAuth tokens are strictly excluded!
}

export function buildPrivacySafeSnapshot(db: LocalDatabase): BackupSnapshotPayload {
  const { photoDataUrl: _photo, ...safeSettings } = db.settings;
  return {
    schemaVersion: 2,
    exportedAt: new Date().toISOString(),
    classes: db.classes,
    attendance: db.attendance,
    holidays: db.holidays,
    cancelled: db.cancelled,
    settings: safeSettings,
  };
}

async function deriveAesKey(password: string, salt: Uint8Array): Promise<CryptoKey> {
  const enc = new TextEncoder();
  const keyMaterial = await crypto.subtle.importKey('raw', enc.encode(password), 'PBKDF2', false, [
    'deriveKey',
  ]);
  return crypto.subtle.deriveKey(
    {
      name: 'PBKDF2',
      salt: salt as BufferSource,
      iterations: ITERATIONS,
      hash: 'SHA-256',
    },
    keyMaterial,
    { name: 'AES-GCM', length: 256 },
    false,
    ['encrypt', 'decrypt']
  );
}

export async function encryptBackupArchive(db: LocalDatabase, password: string): Promise<string> {
  if (password.length < 10 || password.length > 128) {
    throw new Error('Backup password must be between 10 and 128 characters.');
  }
  const salt = crypto.getRandomValues(new Uint8Array(SALT_BYTES));
  const iv = crypto.getRandomValues(new Uint8Array(IV_BYTES));
  const key = await deriveAesKey(password, salt);
  const plaintext = new TextEncoder().encode(JSON.stringify(buildPrivacySafeSnapshot(db)));
  const ciphertext = new Uint8Array(
    await crypto.subtle.encrypt({ name: 'AES-GCM', iv: iv as BufferSource }, key, plaintext)
  );

  const magicBytes = new TextEncoder().encode(MAGIC);
  const packed = new Uint8Array(magicBytes.length + salt.length + iv.length + ciphertext.length);
  packed.set(magicBytes, 0);
  packed.set(salt, magicBytes.length);
  packed.set(iv, magicBytes.length + salt.length);
  packed.set(ciphertext, magicBytes.length + salt.length + iv.length);

  let binary = '';
  for (let i = 0; i < packed.length; i++) binary += String.fromCharCode(packed[i]);
  return btoa(binary);
}

export async function decryptBackupArchive(
  base64Archive: string,
  password: string
): Promise<BackupSnapshotPayload> {
  const binary = atob(base64Archive.trim());
  const packed = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) packed[i] = binary.charCodeAt(i);

  const magicLen = MAGIC.length;
  const header = new TextDecoder().decode(packed.slice(0, magicLen));
  if (header !== MAGIC) {
    throw new Error('Invalid or unsupported .clgm backup format.');
  }
  const salt = packed.slice(magicLen, magicLen + SALT_BYTES);
  const iv = packed.slice(magicLen + SALT_BYTES, magicLen + SALT_BYTES + IV_BYTES);
  const ciphertext = packed.slice(magicLen + SALT_BYTES + IV_BYTES);
  const key = await deriveAesKey(password, salt);

  let decrypted: ArrayBuffer;
  try {
    decrypted = await crypto.subtle.decrypt(
      { name: 'AES-GCM', iv: iv as BufferSource },
      key,
      ciphertext
    );
  } catch {
    throw new Error('Incorrect backup password or corrupted archive.');
  }
  const parsed = JSON.parse(new TextDecoder().decode(decrypted)) as BackupSnapshotPayload;
  if (!parsed || !Array.isArray(parsed.classes) || !Array.isArray(parsed.attendance)) {
    throw new Error('Backup snapshot failed integrity validation.');
  }
  return parsed;
}

export async function sha256Hex(value: string): Promise<string> {
  const bytes = new TextEncoder().encode(value);
  const digest = await crypto.subtle.digest('SHA-256', bytes);
  return Array.from(new Uint8Array(digest))
    .map((b) => b.toString(16).padStart(2, '0'))
    .join('');
}
