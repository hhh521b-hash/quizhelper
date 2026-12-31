package com.study.quizhelper;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * 极简文件提供器，只服务于「调用系统相机拍照」这一件事。
 * 相机拍完把图写进 cache/capture，App 再从同一个路径读回来。
 * 不用 androidx，所以自己实现，只放行 capture 目录下的单层文件名。
 */
public class SimpleFileProvider extends ContentProvider {

    public static final String AUTHORITY = "com.study.quizhelper.files";
    private static final String DIR = "capture";

    public static File dir(Context c) {
        File d = new File(c.getCacheDir(), DIR);
        if (!d.exists()) {
            d.mkdirs();
        }
        return d;
    }

    public static Uri uriFor(Context c, File f) {
        return Uri.parse("content://" + AUTHORITY + "/" + f.getName());
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        String name = safeName(uri);
        File f = new File(dir(getContext()), name);
        int flags = ParcelFileDescriptor.MODE_CREATE;
        if (mode != null && mode.contains("r") && !mode.contains("w")) {
            flags |= ParcelFileDescriptor.MODE_READ_ONLY;
        } else {
            flags |= ParcelFileDescriptor.MODE_READ_WRITE | ParcelFileDescriptor.MODE_TRUNCATE;
        }
        return ParcelFileDescriptor.open(f, flags);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        String name = safeName(uri);
        File f = new File(dir(getContext()), name);
        String[] cols = projection != null ? projection
                : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor cur = new MatrixCursor(cols, 1);
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) {
                row[i] = name;
            } else if (OpenableColumns.SIZE.equals(cols[i])) {
                row[i] = f.length();
            } else {
                row[i] = null;
            }
        }
        cur.addRow(row);
        return cur;
    }

    @Override
    public String getType(Uri uri) {
        String n = safeName(uri);
        if (n.endsWith(".txt")) {
            return "text/plain";
        }
        if (n.endsWith(".jsonl") || n.endsWith(".json")) {
            return "application/json";
        }
        return "image/jpeg";
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("只读");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }

    private static String safeName(Uri uri) {
        String name = uri.getLastPathSegment();
        if (name == null || name.length() == 0
                || name.contains("..") || name.contains("/") || name.contains("\\")) {
            return "shot.jpg";
        }
        return name;
    }
}
