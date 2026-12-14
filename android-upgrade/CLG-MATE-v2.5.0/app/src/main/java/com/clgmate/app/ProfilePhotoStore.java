package com.clgmate.app;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;

/** Copies profile photos into app-private storage so they can be backed up and restored. */
public final class ProfilePhotoStore {
    private ProfilePhotoStore() { }

    public static File profileFile(Context context) {
        File folder = new File(context.getFilesDir(), "profile");
        if (!folder.exists() && !folder.mkdirs()) throw new IllegalStateException("Cannot create profile-photo folder.");
        return new File(folder, "profile-picture.jpg");
    }

    public static Uri importFromUri(Context context, Uri source) throws Exception {
        if (source == null) throw new IllegalArgumentException("No profile photo was selected.");
        ContentResolver resolver = context.getContentResolver();
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream input = resolver.openInputStream(source)) {
            if (input == null) throw new IllegalStateException("Cannot open the selected image.");
            BitmapFactory.decodeStream(input, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new IllegalArgumentException("The selected file is not a supported image.");
        int sample = 1;
        while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600) sample *= 2;
        BitmapFactory.Options options = new BitmapFactory.Options(); options.inSampleSize = sample;
        Bitmap bitmap;
        try (InputStream input = resolver.openInputStream(source)) {
            if (input == null) throw new IllegalStateException("Cannot read the selected image.");
            bitmap = BitmapFactory.decodeStream(input, null, options);
        }
        if (bitmap == null) throw new IllegalArgumentException("Could not decode this image.");
        File destination = profileFile(context);
        File temporary = new File(destination.getParentFile(), "profile-picture.tmp");
        try {
            byte[] encoded = null;
            for (int quality = 86; quality >= 56; quality -= 10) {
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, buffer)) throw new IllegalStateException("Could not process the profile image.");
                encoded = buffer.toByteArray();
                if (encoded.length <= 2 * 1024 * 1024) break;
            }
            if (encoded == null || encoded.length > 2 * 1024 * 1024) throw new IllegalArgumentException("Profile image is too large after compression. Choose a smaller image.");
            try (FileOutputStream output = new FileOutputStream(temporary)) { output.write(encoded); output.getFD().sync(); }
            java.util.Arrays.fill(encoded, (byte) 0);
        } finally { bitmap.recycle(); }
        replaceFile(temporary, destination);
        return updateUri(context);
    }

    public static File ensurePrivateCopy(Context context, SharedPreferences prefs) throws Exception {
        String saved = prefs.getString("profile_photo_uri", "");
        if (saved == null || saved.isEmpty()) {
            File orphan = profileFile(context);
            if (orphan.exists()) orphan.delete();
            return null;
        }
        File internal = profileFile(context);
        if (internal.isFile() && internal.length() > 0) {
            Uri expected = FileProvider.getUriForFile(context, context.getPackageName() + ".fileprovider", internal);
            if (!saved.equals(expected.toString())) prefs.edit().putString("profile_photo_uri", expected.toString()).commit();
            return internal;
        }
        try { importFromUri(context, Uri.parse(saved)); return internal; }
        catch (Exception e) { return null; }
    }

    public static Uri updateUri(Context context) throws Exception {
        File file = profileFile(context);
        if (!file.isFile() || file.length() == 0) throw new IllegalStateException("Profile picture is missing.");
        Uri uri = FileProvider.getUriForFile(context, context.getPackageName() + ".fileprovider", file);
        context.getSharedPreferences("clg_mate_preferences", Context.MODE_PRIVATE).edit().putString("profile_photo_uri", uri.toString()).commit();
        return uri;
    }

    public static void remove(Context context) {
        try { File file = profileFile(context); if (file.exists()) file.delete(); } catch (Exception ignored) { }
        context.getSharedPreferences("clg_mate_preferences", Context.MODE_PRIVATE).edit().remove("profile_photo_uri").commit();
    }

    private static void replaceFile(File temporary, File destination) throws Exception {
        File previous = new File(destination.getParentFile(), destination.getName() + ".old");
        if (previous.exists() && !previous.delete()) throw new IllegalStateException("Cannot clean previous profile image backup.");
        boolean movedOld = false;
        if (destination.exists()) {
            if (!destination.renameTo(previous)) throw new IllegalStateException("Cannot stage the previous profile image.");
            movedOld = true;
        }
        if (!temporary.renameTo(destination)) {
            if (movedOld) previous.renameTo(destination);
            throw new IllegalStateException("Cannot save the profile image.");
        }
        if (previous.exists()) previous.delete();
    }
}
