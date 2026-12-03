package cn.arch.remote;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.Dns;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

final class ArchApi {
    static final String BASE = "https://mlcia.cn:9443";
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    private final SecurePrefs prefs;
    private final ConnectivityManager connectivity;
    private final OkHttpClient publicClient;
    private final OkHttpClient localClient;
    private String cookie = "";
    private String csrf = "";
    private Runnable authExpiredListener;

    ArchApi(Context context) {
        prefs = new SecurePrefs(context);
        connectivity = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        cookie = prefs.get("cookie");
        csrf = prefs.get("csrf");
        OkHttpClient base = new OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(20, TimeUnit.SECONDS)
                .followRedirects(false)
                .retryOnConnectionFailure(false)
                .build();
        publicClient = base;
        localClient = base.newBuilder().dns((Dns) hostname -> {
            if ("mlcia.cn".equalsIgnoreCase(hostname) || "console.hljrsa.cn".equalsIgnoreCase(hostname)) {
                return Collections.singletonList(InetAddress.getByName("192.168.7.96"));
            }
            return Dns.SYSTEM.lookup(hostname);
        }).build();
    }

    boolean hasSession() { return !cookie.isEmpty(); }
    void setAuthExpiredListener(Runnable listener) { authExpiredListener = listener; }

    Result bootstrap() throws Exception {
        Result result = request("GET", "/api/bootstrap", null);
        captureAuth(result.json);
        return result;
    }
    Result login(String identity, String password) throws Exception {
        JSONObject body = new JSONObject();
        body.put("identity", identity); body.put("password", password); body.put("client", "android");
        Result result = request("POST", "/api/auth/login", body);
        captureAuth(result.json); return result;
    }
    Result register(String username, String email, String password) throws Exception {
        JSONObject body = new JSONObject();
        body.put("username", username); body.put("email", email); body.put("password", password);
        body.put("client", "android");
        Result result = request("POST", "/api/auth/register", body);
        captureAuth(result.json); return result;
    }
    Result devices() throws Exception { return request("GET", "/api/devices", null); }
    Result claimDevice(String code) throws Exception {
        JSONObject body = new JSONObject(); body.put("code", code); return request("POST", "/api/pairing/claim", body);
    }
    Result renameDevice(String id, String name, String group) throws Exception {
        JSONObject body = new JSONObject(); body.put("name", name); body.put("group", group);
        return request("PATCH", "/api/devices/" + id, body);
    }
    Result deleteDevice(String id) throws Exception { return request("DELETE", "/api/devices/" + id, null); }
    Result pairingCode(String id) throws Exception { return request("POST", "/api/devices/" + id + "/pairing", new JSONObject()); }
    Result createChatThread(String deviceId, String title) throws Exception {
        return createChatThread(deviceId, title, false, null, null, null);
    }

    Result createChatThread(String deviceId, String title, boolean newThread, String projectId,
                            String projectName, String cwd) throws Exception {
        JSONObject body = new JSONObject();
        body.put("title", title == null ? "" : title.trim());
        if (newThread) body.put("newThread", true);
        if (projectId != null && !projectId.isBlank()) body.put("projectId", projectId);
        if (projectName != null && !projectName.isBlank()) body.put("projectName", projectName);
        if (cwd != null && !cwd.isBlank()) body.put("cwd", cwd);
        return request("POST", "/api/devices/" + pathId(deviceId) + "/chat/thread", body);
    }

    Result listChatThreads() throws Exception { return request("GET", "/api/chat/threads", null); }

    Result codexWorkspace(String deviceId) throws Exception {
        return request("GET", "/api/devices/" + pathId(deviceId) + "/codex", null);
    }

    Result readChat(String threadId, long afterSeq) throws Exception {
        return request("GET", "/api/chat/threads/" + pathId(threadId) + "?after=" + Math.max(0L, afterSeq), null);
    }

    Result syncChatThread(String threadId) throws Exception {
        return request("POST", "/api/chat/threads/" + pathId(threadId) + "/sync", new JSONObject());
    }

    Result sendChatMessage(String threadId, String text) throws Exception {
        JSONObject body = new JSONObject();
        body.put("text", text == null ? "" : text);
        return request("POST", "/api/chat/threads/" + pathId(threadId) + "/messages", body);
    }

    Result archiveChatThread(String threadId) throws Exception {
        return request("POST", "/api/chat/threads/" + pathId(threadId) + "/archive", new JSONObject());
    }

    Result unarchiveChatThread(String threadId) throws Exception {
        return request("POST", "/api/chat/threads/" + pathId(threadId) + "/unarchive", new JSONObject());
    }

    Result deleteChatThread(String threadId) throws Exception {
        return request("DELETE", "/api/chat/threads/" + pathId(threadId), null);
    }

    Result decideApproval(String threadId, long eventSeq, boolean allow) throws Exception {
        JSONObject body = new JSONObject();
        body.put("eventSeq", eventSeq);
        body.put("decision", allow ? "allow" : "deny");
        return request("POST", "/api/chat/threads/" + pathId(threadId) + "/approval", body);
    }

    private static String pathId(String value) {
        if (value == null || value.isBlank() || value.length() > 160 || value.contains("..")) {
            throw new IllegalArgumentException("无效的资源标识");
        }
        return Uri.encode(value, "");
    }
    Result createRemoteSession(String id, boolean allowFiles, boolean viewOnly) throws Exception {
        JSONObject body = new JSONObject(); body.put("allowFiles", allowFiles); body.put("viewOnly", viewOnly);
        return request("POST", "/api/devices/" + id + "/remote-session", body);
    }
    Result closeRemoteSession(String sessionId) throws Exception { return request("POST", "/api/remote-sessions/" + sessionId + "/close", new JSONObject()); }

    Result ensureAndroidTarget(String name, String model, String version) throws Exception {
        String existingId = prefs.get("androidDeviceId");
        String existingSecret = prefs.get("androidDeviceSecret");
        String owner = currentUserId();
        String existingOwner = prefs.get("androidDeviceOwner");
        if (!existingId.isEmpty() && !existingSecret.isEmpty() && !owner.isEmpty() && owner.equals(existingOwner)) {
            JSONObject cached = new JSONObject();
            cached.put("id", existingId);
            cached.put("name", name);
            cached.put("os", "Android");
            return new Result(200, new JSONObject().put("ok", true).put("device", cached).put("cached", true));
        }
        if (!existingId.isEmpty() || !existingSecret.isEmpty()) {
            prefs.remove("androidDeviceId");
            prefs.remove("androidDeviceSecret");
            prefs.remove("androidDeviceOwner");
        }
        JSONObject body = new JSONObject();
        body.put("name", name); body.put("hostname", model); body.put("os", "Android"); body.put("appVersion", version);
        body.put("capabilities", new JSONArray().put("heartbeat").put("pairing").put("screen").put("input").put("clipboard"));
        Result result = request("POST", "/api/devices/register", body);
        if (result.ok() && result.json != null) {
            JSONObject device = result.json.optJSONObject("device");
            String id = device == null ? "" : device.optString("id", "");
            String secret = result.json.optString("deviceSecret", "");
            if (id.isEmpty() || secret.length() < 20) throw new IOException("设备注册响应无效");
            prefs.put("androidDeviceId", id); prefs.put("androidDeviceSecret", secret); prefs.put("androidDeviceOwner", owner);
        }
        return result;
    }

    Result androidHeartbeat(String version, int latencyMs) throws Exception {
        JSONObject body = new JSONObject(); body.put("appVersion", version); body.put("latencyMs", latencyMs);
        return deviceRequest("POST", "/api/agent/heartbeat", body);
    }

    Result androidPending() throws Exception { return deviceRequest("GET", "/api/agent/android-remote/pending", null); }

    Result androidUsbTicket() throws Exception { return deviceRequest("POST", "/api/agent/usb/ticket", new JSONObject()); }

    Result approveAndroidRequest(String id, boolean input, boolean clipboard, boolean files, boolean audio) throws Exception {
        JSONObject body = new JSONObject(); body.put("input", input); body.put("clipboard", clipboard); body.put("files", files); body.put("audio", audio);
        return deviceRequest("POST", "/api/agent/android-remote/" + pathId(id) + "/approve", body);
    }

    Result denyAndroidRequest(String id) throws Exception {
        return deviceRequest("POST", "/api/agent/android-remote/" + pathId(id) + "/deny", new JSONObject());
    }

    Result closeAndroidTarget(String id) throws Exception {
        return deviceRequest("POST", "/api/agent/android-remote/" + pathId(id) + "/close", new JSONObject());
    }

    Result requestAndroidRemote(String deviceId) throws Exception {
        return request("POST", "/api/devices/" + pathId(deviceId) + "/android-remote/request", new JSONObject());
    }

    Result androidRemoteStatus(String requestId) throws Exception {
        return request("GET", "/api/android-remote/" + pathId(requestId), null);
    }

    Result closeAndroidRemote(String requestId) throws Exception {
        return request("POST", "/api/android-remote/" + pathId(requestId) + "/close", new JSONObject());
    }
    Result changePassword(String currentPassword, String newPassword) throws Exception {
        JSONObject body = new JSONObject(); body.put("currentPassword", currentPassword); body.put("newPassword", newPassword);
        return request("POST", "/api/me/password", body);
    }
    Result sessions() throws Exception { return request("GET", "/api/me/sessions", null); }
    Result revokeSession(String id) throws Exception { return request("DELETE", "/api/me/sessions/" + id, null); }
    Result logout() throws Exception {
        Result result = request("POST", "/api/auth/logout", new JSONObject());
        clearAuth(); return result;
    }

    JSONObject cachedUser() {
        String value = prefs.get("user");
        if (value.isEmpty()) return null;
        try { return new JSONObject(value); } catch (Exception ignored) { return null; }
    }

    private String currentUserId() {
        JSONObject user = cachedUser();
        return user == null ? "" : user.optString("id", "");
    }

    private void captureAuth(JSONObject json) {
        if (json == null) return;
        String value = json.optString("csrfToken", "");
        if (!value.isEmpty()) { csrf = value; prefs.put("csrf", csrf); }
        JSONObject currentUser = json.optJSONObject("user");
        if (currentUser != null) prefs.put("user", currentUser.toString());
    }
    private void captureCookie(Response response) {
        for (String header : response.headers("Set-Cookie")) {
            if (header == null || !header.startsWith("arch_session=")) continue;
            int end = header.indexOf(';');
            cookie = end >= 0 ? header.substring(0, end) : header;
            prefs.put("cookie", cookie);
        }
    }
    void clearLocalSession() { clearAuth(); }
    void dispose() { publicClient.dispatcher().executorService().shutdown(); localClient.dispatcher().executorService().shutdown(); }
    private void clearAuth() {
        boolean hadCredential = !cookie.isEmpty() || !prefs.get("androidDeviceSecret").isEmpty();
        cookie = ""; csrf = "";
        prefs.remove("cookie"); prefs.remove("csrf"); prefs.remove("user");
        prefs.remove("androidDeviceId"); prefs.remove("androidDeviceSecret"); prefs.remove("androidDeviceOwner");
        if (hadCredential && authExpiredListener != null) authExpiredListener.run();
    }

    private Result deviceRequest(String method, String path, JSONObject body) throws Exception {
        String token = prefs.get("androidDeviceSecret");
        if (token.isEmpty()) throw new IOException("手机尚未完成协助注册");
        boolean localNetwork = isArchLan();
        String base = localNetwork ? BASE.replace(":9443", "") : BASE;
        Request.Builder builder = new Request.Builder().url(base + path)
                .header("Accept", "application/json")
                .header("Authorization", "Bearer " + token)
                .header("User-Agent", "ARCHRemote-Android/" + BuildConfig.VERSION_NAME);
        RequestBody requestBody = body == null ? null : RequestBody.create(body.toString(), JSON);
        if ("GET".equals(method)) builder.get();
        else builder.method(method, requestBody == null ? RequestBody.create(new byte[0]) : requestBody);
        OkHttpClient primary = localNetwork ? localClient : publicClient;
        OkHttpClient fallback = localNetwork ? publicClient : localClient;
        Response response;
        try {
            response = primary.newCall(builder.build()).execute();
        } catch (IOException firstFailure) {
            if (!"GET".equals(method)) throw firstFailure;
            String fallbackBase = localNetwork ? BASE : BASE.replace(":9443", "");
            Request retry = builder.url(fallbackBase + path).build();
            response = fallback.newCall(retry).execute();
        }
        try (Response closeable = response) {
            ResponseBody responseBody = closeable.body();
            String text = responseBody == null ? "" : responseBody.string();
            JSONObject json = null;
            if (!text.isBlank()) { try { json = new JSONObject(text); } catch (Exception ignored) {} }
            Result result = new Result(closeable.code(), json);
            if (closeable.code() == 401) {
                prefs.remove("androidDeviceId");
                prefs.remove("androidDeviceSecret");
                prefs.remove("androidDeviceOwner");
            }
            if (!result.ok()) {
                JSONObject error = json == null ? null : json.optJSONObject("error");
                result.errorMessage = error == null ? "请求失败，请稍后再试" : error.optString("message", "请求失败，请稍后再试");
            }
            return result;
        }
    }

    private Result request(String method, String path, JSONObject body) throws Exception {
        boolean localNetwork = isArchLan();
        OkHttpClient primary = localNetwork ? localClient : publicClient;
        OkHttpClient fallback = localNetwork ? publicClient : localClient;
        Response response;
        try {
            response = primary.newCall(buildRequest(method, path, body, localNetwork ? BASE.replace(":9443", "") : BASE)).execute();
        } catch (IOException firstFailure) {
            // 仅对只读请求自动换线路；写请求不重放，避免重复注册、登录或配对。
            if (!"GET".equals(method)) throw firstFailure;
            response = fallback.newCall(buildRequest(method, path, body, localNetwork ? BASE : BASE.replace(":9443", ""))).execute();
        }
        try (Response closeable = response) {
            captureCookie(response);
            int code = response.code();
            ResponseBody responseBody = response.body();
            if (responseBody != null && responseBody.contentLength() > 4 * 1024 * 1024) throw new IOException("服务器响应过大");
            String text = responseBody == null ? "" : responseBody.string();
            if (text.length() > 4 * 1024 * 1024) throw new IOException("服务器响应过大");
            JSONObject json = null;
            if (!text.isBlank()) { try { json = new JSONObject(text); } catch (Exception ignored) {} }
            Result result = new Result(code, json);
            if (code == 401 && !path.endsWith("/auth/login")) clearAuth();
            if (!result.ok()) {
                JSONObject error = json == null ? null : json.optJSONObject("error");
                result.errorMessage = error == null ? "请求失败，请稍后再试" : error.optString("message", "请求失败，请稍后再试");
            }
            return result;
        }
    }

    private boolean isArchLan() {
        try {
            Network network = connectivity.getActiveNetwork();
            LinkProperties properties = connectivity.getLinkProperties(network);
            if (properties == null) return false;
            for (LinkAddress link : properties.getLinkAddresses()) {
                InetAddress address = link.getAddress();
                if (address instanceof Inet4Address && address.getHostAddress().startsWith("192.168.7.")) return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    private Request buildRequest(String method, String path, JSONObject body, String base) throws Exception {
        Request.Builder builder = new Request.Builder()
                .url(base + path)
                .header("Accept", "application/json")
                .header("User-Agent", "ARCHRemote-Android/" + BuildConfig.VERSION_NAME);
        if (!cookie.isEmpty()) builder.header("Cookie", cookie);
        if (!csrf.isEmpty() && !("POST".equals(method) && path.endsWith("/auth/login"))) builder.header("X-CSRF-Token", csrf);
        RequestBody requestBody = body == null ? null : RequestBody.create(body.toString(), JSON);
        if ("GET".equals(method)) builder.get();
        else if ("DELETE".equals(method)) builder.delete(requestBody);
        else builder.method(method, requestBody == null ? RequestBody.create(new byte[0]) : requestBody);
        return builder.build();
    }

    static JSONArray array(Result result, String key) { return result.json == null ? new JSONArray() : result.json.optJSONArray(key); }
    static JSONObject object(Result result, String key) { return result.json == null ? null : result.json.optJSONObject(key); }
    static JSONObject user(Result result) { return result.json == null ? null : result.json.optJSONObject("user"); }
    static String errorCode(Result result) { JSONObject error = result.json == null ? null : result.json.optJSONObject("error"); return error == null ? "" : error.optString("code", ""); }

    static final class Result {
        final int code;
        final JSONObject json;
        String errorMessage = "请求失败，请稍后再试";
        Result(int code, JSONObject json) { this.code = code; this.json = json; }
        boolean ok() { return code >= 200 && code < 300; }
    }
}
