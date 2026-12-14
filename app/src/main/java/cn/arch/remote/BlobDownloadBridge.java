package cn.arch.remote;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;

/** Streams WebView downloads into Downloads without buffering the whole file in WebView. */
public final class BlobDownloadBridge {
    public interface Listener { void onFinished(String displayName, boolean success, String detail); }

    private final Context context;
    private final Listener listener;
    private OutputStream output;
    private Uri mediaUri;
    private File fallbackFile;
    private String displayName = "remote-file";
    private String authorizedToken;
    private boolean failed;

    public BlobDownloadBridge(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    synchronized String prepare() {
        if (output != null || authorizedToken != null) return "";
        authorizedToken = java.util.UUID.randomUUID().toString();
        return authorizedToken;
    }

    synchronized void cancel() {
        authorizedToken = null;
        failed = true;
        closeQuietly();
        removePending();
    }

    @android.webkit.JavascriptInterface
    public synchronized boolean begin(String name, String mimeType, String token) {
        if (authorizedToken == null || token == null || !java.security.MessageDigest.isEqual(
                authorizedToken.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                token.getBytes(java.nio.charset.StandardCharsets.UTF_8))) {
            return false;
        }
        authorizedToken = null;
        closeQuietly();
        displayName = safeName(name);
        failed = false;
        mediaUri = null;
        fallbackFile = null;
        try {
            String mime = mimeType == null || mimeType.trim().isEmpty() ? "application/octet-stream" : mimeType.trim();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.DISPLAY_NAME, displayName);
                values.put(MediaStore.Downloads.MIME_TYPE, mime);
                values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/ARCH远程");
                values.put(MediaStore.Downloads.IS_PENDING, 1);
                ContentResolver resolver = context.getContentResolver();
                mediaUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (mediaUri == null) throw new IllegalStateException("无法创建下载文件");
                output = resolver.openOutputStream(mediaUri);
            } else {
                File directory = new File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "ARCH远程");
                if (!directory.exists() && !directory.mkdirs()) throw new IllegalStateException("无法创建下载目录");
                fallbackFile = new File(directory, displayName);
                output = new FileOutputStream(fallbackFile);
            }
            if (output == null) throw new IllegalStateException("无法打开下载文件");
            return true;
        } catch (Exception error) {
            failed = true;
            removePending();
            return false;
        }
    }

    @android.webkit.JavascriptInterface
    public synchronized boolean writeBase64(String encoded) {
        if (failed || output == null || encoded == null) return false;
        try {
            byte[] bytes = Base64.decode(encoded, Base64.DEFAULT);
            output.write(bytes);
            return true;
        } catch (Exception error) {
            failed = true;
            return false;
        }
    }

    @android.webkit.JavascriptInterface
    public synchronized void finish() {
        boolean ok = !failed && output != null;
        try { if (output != null) { output.flush(); output.close(); } } catch (Exception error) { ok = false; }
        output = null;
        if (ok && mediaUri != null) {
            try {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.IS_PENDING, 0);
                context.getContentResolver().update(mediaUri, values, null, null);
            } catch (Exception error) { ok = false; }
        } else if (!ok) {
            removePending();
        }
        String detail = fallbackFile != null && ok ? fallbackFile.getAbsolutePath() : (ok ? "下载/ARCH远程/" + displayName : "");
        listener.onFinished(displayName, ok, detail);
    }

    @android.webkit.JavascriptInterface
    public synchronized void fail() {
        failed = true;
        closeQuietly();
        removePending();
        listener.onFinished(displayName, false, "");
    }

    private void removePending() {
        if (mediaUri != null) {
            try { context.getContentResolver().delete(mediaUri, null, null); } catch (Exception ignored) { }
            mediaUri = null;
        }
        if (fallbackFile != null && fallbackFile.exists()) {
            try { if (!fallbackFile.delete()) fallbackFile.deleteOnExit(); } catch (Exception ignored) { }
        }
    }

    private void closeQuietly() {
        if (output != null) { try { output.close(); } catch (Exception ignored) { } }
        output = null;
    }

    private static String safeName(String value) {
        String name = value == null ? "" : value.replace('\\', '_').replace('/', '_').replace('\u0000', '_').trim();
        if (name.isEmpty() || name.equals(".") || name.equals("..")) name = "remote-file";
        if (name.length() > 120) name = name.substring(name.length() - 120);
        return name;
    }
}