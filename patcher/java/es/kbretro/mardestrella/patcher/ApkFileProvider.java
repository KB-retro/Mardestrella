package es.kbretro.mardestrella.patcher;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/** ContentProvider para entregar el APK parcheado (con su nombre y tamaño reales) al instalador de Android. */
public class ApkFileProvider extends ContentProvider {
    public static final String AUTHORITY = "es.kbretro.mardestrella.patcher.provider";

    public static File patchedDir(Context ctx) {
        File ext = ctx.getExternalFilesDir(null);
        File root = (ext != null) ? ext : ctx.getFilesDir();
        File dir = new File(root, "patched");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public static Uri uriForPatchedApk(File apkFile) {
        String name = (apkFile != null) ? apkFile.getName() : "Mardestrella-SeaOfStars.apk";
        return Uri.parse("content://" + AUTHORITY + "/patched/" + Uri.encode(name));
    }

    private File resolveTarget(Uri uri) {
        if (getContext() == null) return null;
        File dir = patchedDir(getContext());

        if (uri != null) {
            String seg = uri.getLastPathSegment();
            if (seg != null && !seg.isEmpty()
                    && !seg.contains("/") && !seg.contains("\\") && !seg.contains("..")
                    && seg.endsWith(".apk")) {
                File candidate = new File(dir, seg);
                if (candidate.isFile()) return candidate;
            }
        }

        // Respaldo: elegir el APK Mardestrella-SeaOfStars*.apk más reciente en patched/
        File[] files = dir.listFiles();
        File newest = null;
        if (files != null) {
            for (File f : files) {
                String n = f.getName();
                if (f.isFile() && n.startsWith("Mardestrella-SeaOfStars") && n.endsWith(".apk")
                        && f.length() > 10_000_000L) {
                    if (newest == null || f.lastModified() > newest.lastModified()) {
                        newest = f;
                    }
                }
            }
        }
        return newest;
    }

    @Override public boolean onCreate() { return true; }

    @Override public String getType(Uri uri) {
        return "application/vnd.android.package-archive";
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File f = resolveTarget(uri);
        if (f == null || !f.isFile()) {
            throw new FileNotFoundException("No se encontró el APK parcheado");
        }
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public AssetFileDescriptor openAssetFile(Uri uri, String mode) throws FileNotFoundException {
        File f = resolveTarget(uri);
        if (f == null || !f.isFile()) {
            throw new FileNotFoundException("No se encontró el APK parcheado");
        }
        ParcelFileDescriptor pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
        return new AssetFileDescriptor(pfd, 0, f.length());
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        File f = resolveTarget(uri);
        if (f == null || !f.isFile()) return null;
        String[] cols = (projection != null && projection.length > 0)
                ? projection
                : new String[] { OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE };
        MatrixCursor mc = new MatrixCursor(cols, 1);
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) row[i] = f.getName();
            else if (OpenableColumns.SIZE.equals(cols[i])) row[i] = f.length();
        }
        mc.addRow(row);
        return mc;
    }

    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}
