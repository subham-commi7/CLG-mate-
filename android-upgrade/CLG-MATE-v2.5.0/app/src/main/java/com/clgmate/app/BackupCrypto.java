package com.clgmate.app;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/** Password-based authenticated encryption for CLG MATE backup archives.
 *  The remembered password is encrypted with a device-bound Android Keystore key
 *  inside noBackupFilesDir, so Android Auto Backup never copies it to another phone.
 */
public final class BackupCrypto {
    private static final String KEY_ALIAS = "clg_mate_backup_password_v1";
    private static final String PASSWORD_FILE = "clg_mate_backup_password.bin";
    private static final byte[] FILE_MAGIC = "CLGMATEB".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] LOCAL_MAGIC = "CLGMPW01".getBytes(StandardCharsets.US_ASCII);
    private static final int FORMAT_VERSION = 1;
    private static final int KDF_ITERATIONS = 230000;
    private static final int SALT_BYTES = 16;
    private static final int IV_BYTES = 12;
    private static final int MAX_ARCHIVE_BYTES = 4 * 1024 * 1024;

    private BackupCrypto() { }

    public static boolean hasStoredPassword(Context context) {
        File file = new File(context.getNoBackupFilesDir(), PASSWORD_FILE);
        return file.isFile() && file.length() > 30;
    }

    public static synchronized void storePassword(Context context, char[] password) throws Exception {
        validatePassword(password);
        SecretKey key = getOrCreateKeystoreKey();
        byte[] plain = new String(password).getBytes(StandardCharsets.UTF_8);
        byte[] iv;
        byte[] encrypted;
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key);
            iv = cipher.getIV();
            cipher.updateAAD(LOCAL_MAGIC);
            encrypted = cipher.doFinal(plain);
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
        File out = new File(context.getNoBackupFilesDir(), PASSWORD_FILE);
        File tmp = new File(context.getNoBackupFilesDir(), PASSWORD_FILE + ".tmp");
        try (FileOutputStream fileStream = new FileOutputStream(tmp);
             DataOutputStream stream = new DataOutputStream(fileStream)) {
            stream.write(LOCAL_MAGIC);
            stream.writeByte(iv.length);
            stream.write(iv);
            stream.writeInt(encrypted.length);
            stream.write(encrypted);
            stream.flush();
            fileStream.getFD().sync();
        }
        try { replaceFileAtomically(tmp, out, "Could not save the encrypted backup password."); }
        finally { Arrays.fill(encrypted, (byte) 0); }
    }

    /** Returns the device-local remembered password for a guarded rollback, or null when none exists. */
    public static synchronized char[] getStoredPassword(Context context) throws Exception {
        if (!hasStoredPassword(context)) return null;
        return readStoredPassword(context);
    }

    public static synchronized void forgetPassword(Context context) {
        File file = new File(context.getNoBackupFilesDir(), PASSWORD_FILE);
        if (file.exists()) file.delete();
        try {
            KeyStore store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            if (store.containsAlias(KEY_ALIAS)) store.deleteEntry(KEY_ALIAS);
        } catch (Exception ignored) { }
    }

    public static void encryptZip(Context context, File zipFile, File encryptedFile) throws Exception {
        char[] password = readStoredPassword(context);
        try { encryptZip(zipFile, encryptedFile, password); }
        finally { Arrays.fill(password, '\0'); }
    }

    public static void encryptZip(File zipFile, File encryptedFile, char[] password) throws Exception {
        validatePassword(password);
        long length = zipFile.length();
        if (length <= 0 || length > MAX_ARCHIVE_BYTES) throw new IllegalArgumentException("Backup is empty or exceeds the 4 MB encrypted-backup limit.");
        byte[] plain = readLimited(zipFile, MAX_ARCHIVE_BYTES);
        byte[] salt = new byte[SALT_BYTES];
        byte[] iv = new byte[IV_BYTES];
        SecureRandom random = new SecureRandom();
        random.nextBytes(salt);
        random.nextBytes(iv);
        byte[] keyBytes = deriveKey(password, salt, KDF_ITERATIONS);
        byte[] encrypted;
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new GCMParameterSpec(128, iv));
            cipher.updateAAD(buildAad(FORMAT_VERSION, KDF_ITERATIONS));
            encrypted = cipher.doFinal(plain);
        } finally {
            Arrays.fill(plain, (byte) 0);
            Arrays.fill(keyBytes, (byte) 0);
        }
        File parent = encryptedFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) throw new IllegalStateException("Cannot create backup output folder.");
        File temp = new File(encryptedFile.getParentFile(), encryptedFile.getName() + ".tmp");
        try (FileOutputStream fileStream = new FileOutputStream(temp);
             DataOutputStream out = new DataOutputStream(fileStream)) {
            out.write(FILE_MAGIC);
            out.writeInt(FORMAT_VERSION);
            out.writeInt(KDF_ITERATIONS);
            out.writeByte(salt.length); out.write(salt);
            out.writeByte(iv.length); out.write(iv);
            out.writeInt(encrypted.length); out.write(encrypted);
            out.flush();
            fileStream.getFD().sync();
        }
        try { replaceFileAtomically(temp, encryptedFile, "Cannot finalize encrypted backup file."); }
        finally { Arrays.fill(encrypted, (byte) 0); }
    }

    public static void decryptArchive(File encryptedFile, File outputZip, char[] password) throws Exception {
        validatePassword(password);
        long length = encryptedFile.length();
        if (length < 64 || length > MAX_ARCHIVE_BYTES + 128) throw new IllegalArgumentException("This backup file has an invalid size.");
        byte[] file = readLimited(encryptedFile, MAX_ARCHIVE_BYTES + 128);
        byte[] plain = null;
        byte[] keyBytes = null;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(file))) {
            byte[] magic = new byte[FILE_MAGIC.length]; in.readFully(magic);
            if (!Arrays.equals(magic, FILE_MAGIC)) throw new IllegalArgumentException("This is not a CLG MATE encrypted backup.");
            int version = in.readInt();
            int iterations = in.readInt();
            if (version != FORMAT_VERSION || iterations < 100000 || iterations > 1000000) throw new IllegalArgumentException("Unsupported or unsafe backup format.");
            int saltLength = in.readUnsignedByte();
            if (saltLength != SALT_BYTES) throw new IllegalArgumentException("Invalid backup salt.");
            byte[] salt = new byte[saltLength]; in.readFully(salt);
            int ivLength = in.readUnsignedByte();
            if (ivLength != IV_BYTES) throw new IllegalArgumentException("Invalid backup encryption header.");
            byte[] iv = new byte[ivLength]; in.readFully(iv);
            int encryptedLength = in.readInt();
            if (encryptedLength < 16 || encryptedLength > MAX_ARCHIVE_BYTES + 16 || encryptedLength != in.available()) throw new IllegalArgumentException("Backup file is incomplete or damaged.");
            byte[] encrypted = new byte[encryptedLength]; in.readFully(encrypted);
            keyBytes = deriveKey(password, salt, iterations);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new GCMParameterSpec(128, iv));
            cipher.updateAAD(buildAad(version, iterations));
            plain = cipher.doFinal(encrypted);
            Arrays.fill(encrypted, (byte) 0);
        } finally {
            Arrays.fill(file, (byte) 0);
            if (keyBytes != null) Arrays.fill(keyBytes, (byte) 0);
        }
        File parent = outputZip.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) throw new IllegalStateException("Cannot create temporary restore folder.");
        try (FileOutputStream out = new FileOutputStream(outputZip)) { out.write(plain); out.flush(); }
        finally { if (plain != null) Arrays.fill(plain, (byte) 0); }
    }

    private static char[] readStoredPassword(Context context) throws Exception {
        File file = new File(context.getNoBackupFilesDir(), PASSWORD_FILE);
        if (!file.isFile()) throw new IllegalStateException("Set a Backup Password before enabling automatic backup.");
        byte[] encoded = readLimited(file, 4096);
        byte[] plain = null;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(encoded))) {
            byte[] magic = new byte[LOCAL_MAGIC.length]; in.readFully(magic);
            if (!Arrays.equals(magic, LOCAL_MAGIC)) throw new IllegalStateException("Local backup-password record is invalid. Set the backup password again.");
            int ivLength = in.readUnsignedByte();
            if (ivLength != IV_BYTES) throw new IllegalStateException("Local backup-password record is invalid.");
            byte[] iv = new byte[ivLength]; in.readFully(iv);
            int n = in.readInt();
            if (n < 16 || n > 1024 || n != in.available()) throw new IllegalStateException("Local backup-password record is incomplete.");
            byte[] cipherText = new byte[n]; in.readFully(cipherText);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKeystoreKey(), new GCMParameterSpec(128, iv));
            cipher.updateAAD(LOCAL_MAGIC);
            plain = cipher.doFinal(cipherText);
            Arrays.fill(cipherText, (byte) 0);
        } finally { Arrays.fill(encoded, (byte) 0); }
        try { return new String(plain, StandardCharsets.UTF_8).toCharArray(); }
        finally { if (plain != null) Arrays.fill(plain, (byte) 0); }
    }

    private static SecretKey getOrCreateKeystoreKey() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(KEY_ALIAS)) {
            java.security.Key existing = store.getKey(KEY_ALIAS, null);
            if (existing instanceof SecretKey) return (SecretKey) existing;
        }
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build());
        return generator.generateKey();
    }

    private static byte[] deriveKey(char[] password, byte[] salt, int iterations) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(password, salt, iterations, 256);
        try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).getEncoded(); }
        finally { spec.clearPassword(); }
    }

    private static byte[] buildAad(int version, int iterations) {
        return ("CLG-MATE-BACKUP|" + version + "|" + iterations).getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] readLimited(File file, int maximum) throws Exception {
        if (!file.isFile() || file.length() < 0 || file.length() > maximum) throw new IllegalArgumentException("Backup file exceeds the supported size.");
        try (FileInputStream in = new FileInputStream(file); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192]; int n; int total = 0;
            while ((n = in.read(buffer)) != -1) { total += n; if (total > maximum) throw new IllegalArgumentException("Backup file exceeds the supported size."); out.write(buffer, 0, n); }
            return out.toByteArray();
        }
    }

    private static void replaceFileAtomically(File temporary, File destination, String message) throws Exception {
        File parent = destination.getParentFile();
        if (parent == null || !parent.isDirectory()) throw new IllegalStateException("Backup storage folder is unavailable.");
        File previous = new File(parent, destination.getName() + ".old");
        if (previous.exists() && !previous.delete()) throw new IllegalStateException("Cannot clean the previous backup file.");
        boolean movedOld = false;
        if (destination.exists()) {
            if (!destination.renameTo(previous)) throw new IllegalStateException("Cannot preserve the previous backup file.");
            movedOld = true;
        }
        if (!temporary.renameTo(destination)) {
            if (movedOld) previous.renameTo(destination);
            throw new IllegalStateException(message);
        }
        if (previous.exists()) previous.delete();
    }

    private static void validatePassword(char[] password) {
        if (password == null || password.length < 10 || password.length > 128) throw new IllegalArgumentException("Backup Password must contain 10 to 128 characters.");
    }
}
