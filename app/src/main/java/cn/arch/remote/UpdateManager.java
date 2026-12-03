package cn.arch.remote;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class UpdateManager {
    public interface StatusListener { void onStatus(String message, boolean error); }
    private static volatile boolean pendingInstall = false;
    private static volatile String pendingVersionName = "新版本";
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final String RELEASE_HOST = "hljrsa.cn";
    private static final String LEGACY_ALLOWED_HOST = "mlcia.cn";
    private static final String LEGACY_ALLOWED_HOST_2 = "console.hljrsa.cn";
    private static final String LEGACY_ALLOWED_HOST_3 = "arch.hljrsa.cn";
    private static final int HTTPS_PORT = 443;
    private static final int ARCH_HTTPS_PORT = 9443;
    private static final int RELEASE_HTTPS_PORT = 50113;
    private static final String RELEASE_OTA_PREFIX = "/releases/ota/";
    private static final String RELEASE_APPS_PREFIX = "/releases/apps/";
    private static final String LEGACY_DOWNLOAD_PREFIX = "/downloads/";
    private static final String LEGACY_DOWNLOAD_PREFIX_2 = "/arch-update/arch-remote/";
    private UpdateManager() {}

    public static void check(Activity activity, String manifestUrl, boolean manual) {
        check(activity, manifestUrl, manual, null);
    }

    public static void check(Activity activity, String manifestUrl, boolean manual, StatusListener listener) {
        if (manifestUrl == null || manifestUrl.trim().isEmpty()) {
            if (manual) Toast.makeText(activity, "未配置更新地址", Toast.LENGTH_SHORT).show();
            return;
        }
        report(activity, listener, "正在检查更新…", false);
        if (manual) Toast.makeText(activity, "正在检查更新…", Toast.LENGTH_SHORT).show();
        final String url = manifestUrl.trim();
        EXECUTOR.execute(() -> {
            try {
                if (!isAllowedManifestUrl(url)) throw new IllegalStateException("更新清单地址不在 ARCH 95 官方范围内");
                JSONObject json = new JSONObject(readText(url));
                verifyManifest(activity, json, url);
                int remoteCode = json.getInt("versionCode");
                int minimumCode = json.optInt("minimumVersionCode", 0);
                boolean forced = BuildConfig.VERSION_CODE < minimumCode;
                String remoteName = json.optString("versionName", "新版本");
                String apkUrl = json.getString("apkUrl");
                String sha256 = json.getString("sha256").toLowerCase(Locale.ROOT);
                String notes = joinNotes(json);
                if (!isAllowedDownloadUrl(apkUrl)) throw new IllegalStateException("更新地址不在允许列表");
                if (remoteCode < minimumCode) throw new IllegalStateException("更新清单版本低于最低支持版本");
                if (remoteCode <= BuildConfig.VERSION_CODE && !forced) {
                    report(activity, listener, "当前已是最新版本 " + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")", false);
                    if (manual) activity.runOnUiThread(() -> Toast.makeText(activity, "当前已是最新版本 " + BuildConfig.VERSION_NAME, Toast.LENGTH_SHORT).show());
                    return;
                }
                final boolean forceUpdate = forced;
                report(activity, listener, "发现新版本 " + remoteName + " (" + remoteCode + ")", false);
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                            .setTitle("发现 ARCH远程 " + remoteName)
                            .setMessage((forceUpdate ? "当前版本已低于最低支持版本，必须更新后才能继续使用。\n\n" : "") + notes + "\n\n版本代码：" + remoteCode + "\n安装前会验证官方签名和 SHA-256。")
                            .setPositiveButton(forceUpdate ? "立即更新" : "下载并更新", (dialog, which) -> downloadAndInstall(activity, apkUrl, sha256, remoteName, remoteCode, listener))
                            .setCancelable(!forceUpdate);
                    if (!forceUpdate) builder.setNegativeButton("稍后", null);
                    builder.show();
                });
            } catch (Exception error) {
                report(activity, listener, "检查更新失败：" + safeMessage(error), true);
                if (manual) activity.runOnUiThread(() -> Toast.makeText(activity, "检查更新失败：" + safeMessage(error), Toast.LENGTH_LONG).show());
            }
        });
    }

    private static void verifyManifest(Activity activity, JSONObject json, String manifestUrl) throws Exception {
        String sha256 = json.optString("sha256", "").toLowerCase(Locale.ROOT);
        long size = json.optLong("size", 0L);
        String apkUrl = json.optString("apkUrl", "");
        if (!sha256.matches("[a-f0-9]{64}")) throw new SecurityException("更新清单 SHA-256 无效");
        if (size <= 0 || size > 250L * 1024L * 1024L) throw new SecurityException("更新清单安装包大小无效");
        if (!isAllowedDownloadUrl(apkUrl)) throw new SecurityException("更新包地址不在 ARCH 95 官方范围内");
        String signature = json.optString("signature", "");
        if (signature.isEmpty()) {
            if (!isOfficial95Manifest(manifestUrl)) throw new IllegalStateException("更新清单缺少官方签名");
            return;
        }
        String pem = readResource(activity, R.raw.android_update_public);
        String base64 = pem.replace("-----BEGIN PUBLIC KEY-----", "").replace("-----END PUBLIC KEY-----", "").replaceAll("\\s", "");
        PublicKey key = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(base64)));
        java.security.Signature verifier = java.security.Signature.getInstance("SHA256withRSA");
        verifier.initVerify(key);
        verifier.update(canonical(json).getBytes(StandardCharsets.UTF_8));
        if (!verifier.verify(Base64.getDecoder().decode(signature))) throw new SecurityException("更新清单官方签名校验失败");
    }

    private static String canonical(JSONObject j) throws Exception {
        JSONArray notes = j.optJSONArray("notes");
        List<String> values = new ArrayList<>();
        if (notes != null) for (int i = 0; i < notes.length(); i++) values.add(notes.optString(i, "").replace("\r", " ").replace("\n", " ").trim());
        return "archremote-android-update-v1\n" + j.getInt("versionCode") + "\n" + j.getString("versionName") + "\n" +
                j.getString("publishedAt") + "\n" + j.getInt("minimumVersionCode") + "\n" + j.getString("apkUrl") + "\n" +
                j.getString("sha256").toLowerCase(Locale.ROOT) + "\n" + j.getLong("size") + "\n" + String.join("\u001f", values);
    }

    private static String joinNotes(JSONObject json) {
        JSONArray notes = json.optJSONArray("notes");
        if (notes == null) {
            String text = json.optString("notes", "").trim();
            return text.isEmpty() ? "稳定性与功能更新" : text;
        }
        List<String> values = new ArrayList<>();
        for (int i = 0; i < notes.length(); i++) values.add(notes.optString(i, ""));
        return values.isEmpty() ? "稳定性与功能更新" : String.join("\n", values);
    }

    private static byte[] readLimited(InputStream input, int limit) throws Exception {
        try (InputStream stream = input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192]; int count;
            while ((count = stream.read(buffer)) != -1) {
                if (output.size() + count > limit) throw new IllegalStateException("内容过大");
                output.write(buffer, 0, count);
            }
            return output.toByteArray();
        }
    }

    private static String readText(String url) throws Exception {
        HttpURLConnection connection = connection(url, 15000);
        try (InputStream input = connection.getInputStream()) {
            return new String(readLimited(input, 256 * 1024), StandardCharsets.UTF_8);
        } finally { connection.disconnect(); }
    }

    private static HttpURLConnection connection(String value, int timeout) throws Exception {
        if (!isAllowedManifestUrl(value) && !isAllowedDownloadUrl(value)) {
            throw new IllegalStateException("更新服务器地址不正确");
        }
        HttpURLConnection c = (HttpURLConnection) new URL(value).openConnection();
        c.setInstanceFollowRedirects(false); c.setConnectTimeout(timeout); c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", "ARCH-Remote-Android/" + BuildConfig.VERSION_NAME);
        if (c.getResponseCode() != 200) { c.disconnect(); throw new IllegalStateException("更新服务器返回错误"); }
        return c;
    }

    private static void downloadAndInstall(Activity activity, String apkUrl, String expectedSha, String versionName, int versionCode, StatusListener listener) {
        Toast.makeText(activity, "正在下载更新…", Toast.LENGTH_SHORT).show();
        report(activity, listener, "正在下载更新 " + versionName + "…", false);
        EXECUTOR.execute(() -> {
            File target = new File(activity.getCacheDir(), ApkProvider.UPDATE_FILE);
            File temp = new File(activity.getCacheDir(), ApkProvider.UPDATE_FILE + ".part");
            try {
                if (!isAllowedDownloadUrl(apkUrl)) throw new IllegalStateException("更新地址不在允许列表");
                HttpURLConnection c = connection(apkUrl, 15000);
                long contentLength = c.getContentLengthLong();
                try (InputStream input = c.getInputStream(); FileOutputStream output = new FileOutputStream(temp)) {
                    byte[] buffer = new byte[64 * 1024]; long total = 0; int count; int lastPercent = -1;
                    while ((count = input.read(buffer)) != -1) {
                        total += count; if (total > 250L * 1024L * 1024L) throw new IllegalStateException("APK 体积异常");
                        output.write(buffer, 0, count);
                        if (contentLength > 0) {
                            int percent = (int) Math.min(99, total * 100 / contentLength);
                            if (percent >= lastPercent + 10) { lastPercent = percent; report(activity, listener, "正在下载更新 " + percent + "%", false); }
                        }
                    }
                } finally { c.disconnect(); }
                if (!sha256(temp).equalsIgnoreCase(expectedSha)) throw new SecurityException("SHA-256 校验失败");
                verifyApk(activity, temp, versionCode);
                if (target.exists() && !target.delete()) throw new IllegalStateException("无法替换更新文件");
                if (!temp.renameTo(target)) throw new IllegalStateException("无法保存更新文件");
                report(activity, listener, "更新包已下载并通过签名校验，正在打开系统安装器…", false);
                activity.runOnUiThread(() -> { if (!activity.isFinishing() && !activity.isDestroyed()) install(activity, versionName); });
            } catch (Exception error) {
                temp.delete();
                report(activity, listener, "更新失败：" + safeMessage(error), true);
                activity.runOnUiThread(() -> { if (!activity.isFinishing() && !activity.isDestroyed()) Toast.makeText(activity, "更新失败：" + safeMessage(error), Toast.LENGTH_LONG).show(); });
            }
        });
    }

    private static void verifyApk(Activity activity, File file, int versionCode) throws Exception {
        PackageManager pm = activity.getPackageManager();
        int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo candidate = pm.getPackageArchiveInfo(file.getAbsolutePath(), flags);
        if (candidate == null || !activity.getPackageName().equals(candidate.packageName) || (Build.VERSION.SDK_INT >= 28 ? candidate.getLongVersionCode() : candidate.versionCode) != versionCode) throw new SecurityException("更新包身份或版本不匹配");
        Signature[] candidateSignatures = Build.VERSION.SDK_INT >= 28 ? candidate.signingInfo.getApkContentsSigners() : candidate.signatures;
        PackageInfo current = pm.getPackageInfo(activity.getPackageName(), flags);
        Signature[] currentSignatures = Build.VERSION.SDK_INT >= 28 ? current.signingInfo.getApkContentsSigners() : current.signatures;
        if (candidateSignatures == null || currentSignatures == null || candidateSignatures.length == 0 || currentSignatures.length == 0) throw new SecurityException("更新包签名缺失");
        if (!sha256(candidateSignatures[0].toByteArray()).equalsIgnoreCase(sha256(currentSignatures[0].toByteArray()))) throw new SecurityException("更新包签名与当前 ARCH 不匹配");
    }

    public static void resumePendingInstall(Activity activity) {
        if (!pendingInstall || activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        if (!activity.getPackageManager().canRequestPackageInstalls()) return;
        pendingInstall = false;
        activity.runOnUiThread(() -> install(activity, pendingVersionName));
    }

    private static void install(Activity activity, String versionName) {
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            pendingInstall = true;
            pendingVersionName = versionName;
            AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("允许安装更新").setMessage("Android 需要允许 ARCH远程 安装更新。开启后返回 App，再次检查更新即可。").setPositiveButton("去设置", null).setNegativeButton("取消", null).create();
            dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + activity.getPackageName()));
                try { activity.startActivity(intent); } catch (Exception ignored) {
                    Intent detail = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + activity.getPackageName()));
                    try { activity.startActivity(detail); } catch (Exception ignored2) { Toast.makeText(activity, "请在系统设置中允许安装未知应用", Toast.LENGTH_LONG).show(); }
                }
            }));
            dialog.show(); return;
        }
        pendingInstall = false;
        Intent intent = new Intent(Intent.ACTION_VIEW).setDataAndType(ApkProvider.uriFor(activity), "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { activity.startActivity(intent); } catch (Exception error) { Toast.makeText(activity, "无法启动安装器：" + safeMessage(error), Toast.LENGTH_LONG).show(); }
    }

    private static void report(Activity activity, StatusListener listener, String message, boolean error) {
        if (listener == null || activity == null) return;
        activity.runOnUiThread(() -> {
            if (!activity.isFinishing() && !activity.isDestroyed()) listener.onStatus(message, error);
        });
    }

    private static boolean isOfficial95Manifest(String value) {
        try {
            URI uri = new URI(value);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            int port = uri.getPort() == -1 ? HTTPS_PORT : uri.getPort();
            return "https".equalsIgnoreCase(uri.getScheme()) && RELEASE_HOST.equals(host) &&
                    port == RELEASE_HTTPS_PORT && uri.getPath() != null &&
                    uri.getPath().equals("/releases/ota/arch-remote-version.json");
        } catch (Exception e) { return false; }
    }

    private static boolean isAllowedManifestUrl(String value) {
        if (isOfficial95Manifest(value)) return true;
        try {
            URI uri = new URI(value);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            int port = uri.getPort() == -1 ? HTTPS_PORT : uri.getPort();
            String path = uri.getPath() == null ? "" : uri.getPath();
            return "https".equalsIgnoreCase(uri.getScheme()) &&
                    (LEGACY_ALLOWED_HOST.equals(host) || LEGACY_ALLOWED_HOST_2.equals(host) || LEGACY_ALLOWED_HOST_3.equals(host)) &&
                    (port == HTTPS_PORT || port == ARCH_HTTPS_PORT) &&
                    (path.startsWith(LEGACY_DOWNLOAD_PREFIX) || path.startsWith(LEGACY_DOWNLOAD_PREFIX_2));
        } catch (Exception e) { return false; }
    }

    private static boolean isAllowedDownloadUrl(String value) {
        try {
            URI uri = new URI(value);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            int port = uri.getPort() == -1 ? HTTPS_PORT : uri.getPort();
            String path = uri.getPath() == null ? "" : uri.getPath();
            if (!"https".equalsIgnoreCase(uri.getScheme())) return false;
            if (RELEASE_HOST.equals(host)) {
                return port == RELEASE_HTTPS_PORT && path.startsWith(RELEASE_APPS_PREFIX + "arch-remote/") &&
                        path.toLowerCase(Locale.ROOT).endsWith(".apk");
            }
            boolean legacyHost = LEGACY_ALLOWED_HOST.equals(host) || LEGACY_ALLOWED_HOST_2.equals(host) || LEGACY_ALLOWED_HOST_3.equals(host);
            return legacyHost && (port == HTTPS_PORT || port == ARCH_HTTPS_PORT) &&
                    (path.startsWith(LEGACY_DOWNLOAD_PREFIX) || path.startsWith(LEGACY_DOWNLOAD_PREFIX_2));
        } catch (Exception e) { return false; }
    }

    private static String sha256(byte[] data) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(data); StringBuilder result = new StringBuilder(64);
        for (byte value : digest) result.append(String.format(Locale.ROOT, "%02x", value)); return result.toString();
    }

    private static String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = new java.io.FileInputStream(file)) { byte[] buffer = new byte[64 * 1024]; int count; while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count); }
        StringBuilder result = new StringBuilder(64); for (byte value : digest.digest()) result.append(String.format(Locale.ROOT, "%02x", value)); return result.toString();
    }

    private static String readResource(Activity activity, int id) throws Exception { try (InputStream input = activity.getResources().openRawResource(id)) { return new String(readLimited(input, 8192), StandardCharsets.UTF_8); } }
    private static String safeMessage(Exception error) { String m = error.getMessage(); return m == null || m.isBlank() ? "请检查网络和更新包" : m; }
}
