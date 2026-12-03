package cn.arch.remote;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int BG = Color.rgb(8, 13, 17);
    private static final int SURFACE = Color.rgb(16, 24, 30);
    private static final int SURFACE_HI = Color.rgb(24, 36, 43);
    private static final int HAIRLINE = Color.rgb(34, 52, 60);
    private static final int TEAL = Color.rgb(45, 212, 191);
    private static final int TEXT = Color.rgb(236, 244, 246);
    private static final int MUTED = Color.rgb(165, 183, 189);
    private static final int SUBTLE = Color.rgb(114, 135, 143);
    private static final int DANGER = Color.rgb(255, 115, 115);
    private static final int SUCCESS = Color.rgb(83, 214, 154);
    private static final String UPDATE_URL = "https://hljrsa.cn:50113/releases/ota/arch-remote-version.json";

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private FrameLayout screen;
    private ArchApi api;
    private JSONObject user;
    private JSONArray devices = new JSONArray();
    private FrameLayout body;
    private TextView devicesTab;
    private TextView sessionsTab;
    private TextView accountTab;
    private int tab = 0;
    private String pendingPairCode = "";
    private int chatListGeneration = 0;

    @Override protected void onResume() {
        super.onResume();
        UpdateManager.resumePendingInstall(this);
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(true);
        api = new ArchApi(this);
        api.setAuthExpiredListener(() -> runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            user = null;
            devices = new JSONArray();
            showAuth(false);
            Toast.makeText(this, "登录已过期，请重新登录", Toast.LENGTH_LONG).show();
        }));
        screen = new FrameLayout(this);
        screen.setBackgroundColor(BG);
        applyInsets(screen);
        setContentView(screen);
        configureSystemBars();
        screen.requestApplyInsets();
        handlePairIntent(getIntent());
        loadSession();
    }

    private void configureSystemBars() {
        Window window = getWindow();
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false);
            WindowInsetsController controller = window.getDecorView().getWindowInsetsController();
            if (controller != null) controller.setSystemBarsAppearance(0,
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        } else {
            window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams attributes = window.getAttributes();
            attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(attributes);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.setNavigationBarContrastEnforced(false);
    }

    private void applyInsets(View view) {
        view.setOnApplyWindowInsetsListener((target, insets) -> {
            int left, top, right, bottom;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                left = safe.left; top = safe.top; right = safe.right; bottom = safe.bottom;
            } else {
                left = insets.getSystemWindowInsetLeft(); top = insets.getSystemWindowInsetTop();
                right = insets.getSystemWindowInsetRight(); bottom = insets.getSystemWindowInsetBottom();
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    DisplayCutout cutout = insets.getDisplayCutout();
                    if (cutout != null) {
                        left = Math.max(left, cutout.getSafeInsetLeft()); top = Math.max(top, cutout.getSafeInsetTop());
                        right = Math.max(right, cutout.getSafeInsetRight()); bottom = Math.max(bottom, cutout.getSafeInsetBottom());
                    }
                }
            }
            target.setPadding(left, top, right, bottom);
            return insets;
        });
    }

    private void loadSession() {
        if (!api.hasSession()) { showAuth(false); return; }
        showLoading("正在恢复安全会话");
        io.execute(() -> {
            try {
                ArchApi.Result result = api.bootstrap();
                JSONObject bootstrapUser = result.ok() && result.json != null && result.json.optBoolean("authenticated")
                        ? result.json.optJSONObject("user") : null;
                runOnUiThread(() -> { if (bootstrapUser == null) showAuth(false); else { user = bootstrapUser; showMain(); } });
            } catch (Exception e) {
                JSONObject cached = api.cachedUser();
                runOnUiThread(() -> {
                    if (cached == null) showAuth(false);
                    else { user = cached; showMain(); }
                });
            }
        });
    }

    private void showLoading(String message) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL); box.setGravity(Gravity.CENTER); box.setBackgroundColor(BG);
        ProgressBar progress = new ProgressBar(this); progress.setIndeterminate(true);
        box.addView(progress, new LinearLayout.LayoutParams(dp(34), dp(34)));
        TextView label = text(message, 12, MUTED); label.setPadding(0, dp(16), 0, 0); box.addView(label);
        screen.removeAllViews(); screen.addView(box, new FrameLayout.LayoutParams(MATCH, MATCH));
    }

    private void showAuth(boolean register) {
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true); scroll.setBackgroundColor(BG);
        LinearLayout page = new LinearLayout(this); page.setOrientation(LinearLayout.VERTICAL); page.setGravity(Gravity.CENTER);
        page.setPadding(dp(22), dp(26), dp(22), dp(32));
        scroll.addView(page, new ScrollView.LayoutParams(MATCH, WRAP));

        ImageView logo = new ImageView(this); logo.setImageResource(R.drawable.arch_logo);
        page.addView(logo, new LinearLayout.LayoutParams(dp(58), dp(58)));
        TextView brand = text("ARCH远程", 28, TEXT); brand.setTypeface(Typeface.DEFAULT_BOLD);
        brand.setGravity(Gravity.CENTER); brand.setPadding(0, dp(15), 0, 0); page.addView(brand);
        TextView intro = text(register ? "创建账号后即可管理授权设备" : "一个账号，连接你的每一台设备", 13, MUTED);
        intro.setGravity(Gravity.CENTER); intro.setPadding(0, dp(7), 0, dp(24)); page.addView(intro);

        LinearLayout card = card(); card.setPadding(dp(18), dp(20), dp(18), dp(20));
        page.addView(card, new LinearLayout.LayoutParams(MATCH, WRAP));

        EditText identity = input(register ? "用户名，3–32 位字母、数字或下划线" : "用户名或邮箱", false);
        EditText email = input("邮箱（选填）", false);
        EditText password = input(register ? "密码，至少 8 位" : "密码", true);

        if (register) {
            card.addView(label("用户名")); card.addView(identity, inputParams());
            card.addView(label("邮箱")); card.addView(email, inputParams());
            card.addView(label("密码")); card.addView(password, inputParams());
            TextView help = text("密码至少需要 8 位。", 10, SUBTLE);
            help.setPadding(0, dp(8), 0, 0); card.addView(help);
        } else {
            card.addView(label("用户名或邮箱")); card.addView(identity, inputParams());
            card.addView(label("密码")); card.addView(password, inputParams());
        }

        TextView error = text("", 11, DANGER); error.setPadding(0, dp(10), 0, dp(2)); card.addView(error);
        TextView submit = button(register ? "创建账号" : "安全登录", true);
        LinearLayout.LayoutParams submitParams = new LinearLayout.LayoutParams(MATCH, dp(50)); submitParams.topMargin = dp(8);
        card.addView(submit, submitParams);
        TextView switchMode = text(register ? "已有账号？返回登录" : "还没有账号？立即注册", 12, TEAL);
        switchMode.setGravity(Gravity.CENTER); switchMode.setPadding(0, dp(20), 0, 0);
        switchMode.setOnClickListener(v -> showAuth(!register)); page.addView(switchMode);
        TextView security = text("登录凭据仅发送至 ARCH远程服务器，并通过 HTTPS 加密。App 不保存密码。", 10, SUBTLE);
        security.setGravity(Gravity.CENTER); security.setPadding(dp(12), dp(24), dp(12), 0); page.addView(security);
        TextView version = text("ARCH远程 Android " + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")", 10, SUBTLE);
        version.setGravity(Gravity.CENTER); version.setPadding(dp(12), dp(8), dp(12), 0); page.addView(version);

        submit.setOnClickListener(v -> {
            error.setText(""); submit.setEnabled(false); submit.setText("请稍候…");
            String id = identity.getText().toString().trim(); String pw = password.getText().toString();
            String mail = email.getText().toString().trim();
            io.execute(() -> {
                try {
                    ArchApi.Result result = register ? api.register(id, mail, pw) : api.login(id, pw);
                    if (!result.ok()) {
                        throw new IllegalStateException(result.errorMessage);
                    }
                    JSONObject logged = ArchApi.user(result);
                    boolean forcePasswordChange = logged != null && logged.optBoolean("forcePasswordChange", false);
                    runOnUiThread(() -> {
                        user = logged;
                        showMain();
                        if (forcePasswordChange) showChangePasswordDialog();
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> { error.setText(safeMessage(e)); submit.setEnabled(true); submit.setText(register ? "创建账号" : "安全登录"); });
                }
            });
        });
        screen.removeAllViews(); screen.addView(scroll, new FrameLayout.LayoutParams(MATCH, MATCH));
    }

    private void showMain() {
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(BG);
        LinearLayout header = new LinearLayout(this); header.setOrientation(LinearLayout.HORIZONTAL); header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(18), dp(12), dp(14), dp(10)); header.setBackgroundColor(SURFACE);
        ImageView logo = new ImageView(this); logo.setImageResource(R.drawable.arch_logo);
        header.addView(logo, new LinearLayout.LayoutParams(dp(38), dp(38)));
        LinearLayout titleBox = new LinearLayout(this); titleBox.setOrientation(LinearLayout.VERTICAL); titleBox.setPadding(dp(11), 0, 0, 0);
        TextView title = text("ARCH远程", 19, TEXT); title.setTypeface(Typeface.DEFAULT_BOLD); titleBox.addView(title);
        TextView subtitle = text("安全设备与账号", 10, SUBTLE); titleBox.addView(subtitle);
        header.addView(titleBox, new LinearLayout.LayoutParams(0, WRAP, 1f));
        String headerUser = user == null ? "ARCH 用户" : user.optString("username", "ARCH 用户");
        String headerInitial = headerUser.trim().isEmpty() ? "A" : headerUser.trim().substring(0, 1).toUpperCase(Locale.ROOT);
        TextView who = text(headerInitial, 12, TEAL);
        who.setGravity(Gravity.CENTER);
        who.setTypeface(Typeface.DEFAULT_BOLD);
        who.setBackground(rippleBg(SURFACE_HI, 20, HAIRLINE, 1));
        who.setContentDescription("打开账户中心");
        who.setClickable(true);
        who.setFocusable(true);
        who.setOnClickListener(v -> switchTab(2));
        header.addView(who, new LinearLayout.LayoutParams(dp(40), dp(40)));
        root.addView(header, new LinearLayout.LayoutParams(MATCH, WRAP));

        body = new FrameLayout(this); root.addView(body, new LinearLayout.LayoutParams(MATCH, 0, 1f));
        LinearLayout nav = new LinearLayout(this); nav.setOrientation(LinearLayout.HORIZONTAL); nav.setGravity(Gravity.CENTER);
        nav.setPadding(dp(10), dp(7), dp(10), dp(7)); nav.setBackgroundColor(SURFACE);
        devicesTab = navButton("设备", R.drawable.ic_nav_devices);
        sessionsTab = navButton("会话", R.drawable.ic_nav_sessions);
        accountTab = navButton("账户", R.drawable.ic_nav_account);
        devicesTab.setOnClickListener(v -> switchTab(0)); sessionsTab.setOnClickListener(v -> switchTab(1)); accountTab.setOnClickListener(v -> switchTab(2));
        nav.addView(devicesTab, new LinearLayout.LayoutParams(0, dp(58), 1f));
        nav.addView(sessionsTab, new LinearLayout.LayoutParams(0, dp(58), 1f));
        nav.addView(accountTab, new LinearLayout.LayoutParams(0, dp(58), 1f));
        root.addView(nav, new LinearLayout.LayoutParams(MATCH, WRAP));
        screen.removeAllViews(); screen.addView(root, new FrameLayout.LayoutParams(MATCH, MATCH));
        switchTab(0);
        if (!pendingPairCode.isEmpty()) { String code = pendingPairCode; pendingPairCode = ""; body.postDelayed(() -> showClaimDevice(code), 500); }
    }

    private TextView navButton(String value, int iconRes) {
        TextView view = text(value, 11, MUTED);
        view.setGravity(Gravity.CENTER);
        view.setClickable(true);
        view.setFocusable(true);
        view.setCompoundDrawablesWithIntrinsicBounds(0, iconRes, 0, 0);
        view.setCompoundDrawablePadding(dp(3));
        view.setCompoundDrawableTintList(ColorStateList.valueOf(MUTED));
        view.setBackground(rippleBg(Color.TRANSPARENT, 14, Color.TRANSPARENT, 0));
        return view;
    }

    private void selectNav() {
        TextView[] tabs = {devicesTab, sessionsTab, accountTab};
        for (int i = 0; i < tabs.length; i++) {
            boolean on = i == tab;
            tabs[i].setTextColor(on ? TEAL : MUTED);
            tabs[i].setCompoundDrawableTintList(ColorStateList.valueOf(on ? TEAL : MUTED));
            tabs[i].setBackground(rippleBg(on ? Color.argb(30, 45, 212, 191) : Color.TRANSPARENT, 14, on ? Color.argb(80, 45, 212, 191) : Color.TRANSPARENT, on ? 1 : 0));
            tabs[i].setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            tabs[i].setSelected(on);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) tabs[i].setStateDescription(on ? "已选择" : "未选择");
        }
    }

    private void switchTab(int selected) {
        tab = selected; selectNav();
        if (selected == 0) loadDevices();
        else if (selected == 1) renderSessions();
        else renderAccount();
    }

    private LinearLayout pageShell(String titleValue, String subtitleValue) {
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true);
        LinearLayout page = new LinearLayout(this); page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(16), dp(22), dp(16), dp(30)); scroll.addView(page, new ScrollView.LayoutParams(MATCH, WRAP));
        TextView heading = text(titleValue, 25, TEXT); heading.setTypeface(Typeface.DEFAULT_BOLD); page.addView(heading);
        if (subtitleValue != null && !subtitleValue.isBlank()) { TextView sub = text(subtitleValue, 11, MUTED); sub.setPadding(0, dp(6), 0, dp(18)); page.addView(sub); }
        else heading.setPadding(0, 0, 0, dp(16));
        body.removeAllViews(); body.addView(scroll, new FrameLayout.LayoutParams(MATCH, MATCH));
        return page;
    }

    private void loadDevices() {
        body.removeAllViews();
        ProgressBar progress = new ProgressBar(this); FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(dp(34), dp(34)); pp.gravity = Gravity.CENTER;
        body.addView(progress, pp);
        io.execute(() -> {
            try {
                ArchApi.Result result = api.devices();
                if (!result.ok()) throw new IllegalStateException(result.errorMessage);
                JSONArray list = ArchApi.array(result, "devices");
                runOnUiThread(() -> { if (tab == 0) { devices = list; renderDevices(); } });
            } catch (Exception e) {
                runOnUiThread(() -> { if (tab == 0) renderDevicesError(safeMessage(e)); });
            }
        });
    }

    private void renderDevices() {
        LinearLayout page = pageShell("设备", "设备由账号授权动态显示。");
        LinearLayout actions = new LinearLayout(this); actions.setOrientation(LinearLayout.HORIZONTAL); actions.setGravity(Gravity.END);
        TextView refresh = button("刷新", false); TextView usb = button("USB 共享", false); TextView assist = button("手机协助", false); TextView add = button("添加设备", true);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, dp(42), 1f); rp.rightMargin = dp(5);
        LinearLayout.LayoutParams up = new LinearLayout.LayoutParams(0, dp(42), 1f); up.rightMargin = dp(5);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, dp(42), 1f); sp.rightMargin = dp(5);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(0, dp(42), 1f);
        actions.addView(refresh, rp); actions.addView(usb, up); actions.addView(assist, sp); actions.addView(add, ap); page.addView(actions, new LinearLayout.LayoutParams(MATCH, WRAP));
        refresh.setOnClickListener(v -> loadDevices()); usb.setOnClickListener(v -> startActivity(new Intent(this, ArchUsbShareActivity.class))); assist.setOnClickListener(v -> startActivity(new Intent(this, AndroidAssistActivity.class))); add.setOnClickListener(v -> showClaimDevice());
        if (devices.length() == 0) {
            page.addView(emptyState("还没有设备", "在 Windows 客户端登录同一账号后设备会自动出现，也可以输入 8 位配对码添加。"), marginParams(18));
            return;
        }
        for (int i = 0; i < devices.length(); i++) {
            JSONObject device = devices.optJSONObject(i); if (device == null) continue;
            LinearLayout card = deviceCard(device); LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, WRAP); params.topMargin = dp(12);
            page.addView(card, params);
        }
    }

    private void renderDevicesError(String message) {
        LinearLayout page = pageShell("设备", "设备状态由服务器实时提供。");
        page.addView(emptyState("无法加载设备", message), marginParams(18));
        TextView retry = button("重新加载", false); retry.setOnClickListener(v -> loadDevices()); page.addView(retry, marginParams(12));
    }

    private LinearLayout deviceCard(JSONObject device) {
        LinearLayout card = card(); card.setClickable(true); card.setFocusable(true);
        LinearLayout top = new LinearLayout(this); top.setOrientation(LinearLayout.HORIZONTAL); top.setGravity(Gravity.TOP);
        LinearLayout identity = new LinearLayout(this); identity.setOrientation(LinearLayout.VERTICAL);
        TextView name = text(device.optString("name", "未命名设备"), 15, TEXT); name.setTypeface(Typeface.DEFAULT_BOLD); identity.addView(name);
        top.addView(identity, new LinearLayout.LayoutParams(0, WRAP, 1f));
        top.addView(statusPill(device.optString("status", "offline"))); card.addView(top);
        LinearLayout stats = new LinearLayout(this); stats.setOrientation(LinearLayout.HORIZONTAL); stats.setPadding(0, dp(14), 0, 0);
        stats.addView(stat("延迟", metric(device, "latencyMs", "ms")), new LinearLayout.LayoutParams(0, WRAP, 1f));
        stats.addView(stat("上行", rate(device.optInt("uploadKbps", -1))), new LinearLayout.LayoutParams(0, WRAP, 1f));
        stats.addView(stat("下行", rate(device.optInt("downloadKbps", -1))), new LinearLayout.LayoutParams(0, WRAP, 1f));
        card.addView(stats);
        card.setOnClickListener(v -> showDeviceDetail(device));
        card.setOnLongClickListener(v -> {
            confirmDelete(device, isDeviceOwner(device));
            return true;
        });
        return card;
    }

    private View stat(String labelValue, String metricValue) {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(8), dp(8), dp(8), dp(8)); box.setBackground(bg(Color.rgb(10, 17, 21), 8, Color.TRANSPARENT, 0));
        TextView label = text(labelValue, 9, SUBTLE); TextView value = text(metricValue, 11, TEXT); value.setPadding(0, dp(3), 0, 0);
        box.addView(label); box.addView(value); return box;
    }

    private TextView statusPill(String status) {
        boolean online = "online".equals(status); boolean pending = "pending".equals(status);
        TextView pill = text(online ? "在线" : pending ? "待连接" : "离线", 9, online ? SUCCESS : pending ? Color.rgb(231, 182, 90) : SUBTLE);
        pill.setGravity(Gravity.CENTER); pill.setPadding(dp(8), dp(4), dp(8), dp(4));
        pill.setBackground(bg(online ? Color.rgb(15, 39, 31) : SURFACE_HI, 20, Color.TRANSPARENT, 0)); return pill;
    }

    private String metric(JSONObject object, String key, String unit) {
        if (object.isNull(key)) return "待上报"; int value = object.optInt(key, -1); return value < 0 ? "待上报" : value + " " + unit;
    }
    private String rate(int kbps) { return kbps < 0 ? "待上报" : kbps >= 1000 ? String.format(Locale.ROOT, "%.1f Mbps", kbps / 1000.0) : kbps + " Kbps"; }

    private void showDeviceDetail(JSONObject device) {
        LinearLayout page = pageShell(device.optString("name", "未命名设备"), "");
        TextView status = statusPill(device.optString("status", "offline")); status.setGravity(Gravity.CENTER); page.addView(status, new LinearLayout.LayoutParams(dp(72), WRAP));
        LinearLayout metrics = card(); metrics.setPadding(dp(14), dp(14), dp(14), dp(14));
        metrics.addView(infoRow("连接状态", "online".equals(device.optString("status")) ? "在线" : "离线"));
        metrics.addView(infoRow("最近在线", relativeTime(device.optString("lastSeen", ""))));
        metrics.addView(infoRow("连接质量", "延迟 " + metric(device, "latencyMs", "ms") + " · 上行 " + rate(device.optInt("uploadKbps", -1)) + " · 下行 " + rate(device.optInt("downloadKbps", -1))));
        metrics.addView(infoRow("设备分组", device.optString("group", "默认分组")));
        page.addView(metrics, marginParams(16));
        TextView chatTitle = text("AI 对话", 14, TEXT);
        chatTitle.setTypeface(Typeface.DEFAULT_BOLD);
        page.addView(chatTitle, marginParams(18));
        TextView chatHint = text("Codex 已接入；DeepSeek Harness 将沿用同一 AI 网关架构接入。AI 对话独立使用，不需要启动远程桌面。", 10, MUTED);
        chatHint.setLineSpacing(dp(2), 1f);
        page.addView(chatHint, marginParams(6));
        TextView chat = button("打开 AI 对话", false); page.addView(chat, marginParams(10));
        String chatDeviceId = device.optString("id", "");
        chat.setEnabled(!chatDeviceId.isEmpty());
        if (chatDeviceId.isEmpty()) chat.setAlpha(0.55f);
        chat.setOnClickListener(v -> startTextChat(device));

        boolean androidTarget = isAndroidDevice(device);
        TextView remoteTitle = text(androidTarget ? "手机协助" : "远程桌面", 14, TEXT);
        remoteTitle.setTypeface(Typeface.DEFAULT_BOLD);
        page.addView(remoteTitle, marginParams(18));
        TextView remoteHint = text(androidTarget
                ? "目标手机会先显示确认提示。允许后可使用实时画面、触控、返回、主页、任务和文字输入。"
                : "独立启动。可使用桌面画面、鼠标键盘、文件传输、声音、剪贴板和多显示器等功能。", 10, MUTED);
        remoteHint.setLineSpacing(dp(2), 1f);
        page.addView(remoteHint, marginParams(6));
        TextView remote = button(androidTarget ? "请求手机协助" : "打开远程桌面", true); page.addView(remote, marginParams(10));
        boolean online = "online".equals(device.optString("status"));
        boolean remoteReady = androidTarget || device.optBoolean("remoteReady", false);
        String remoteDeviceId = device.optString("id", "");
        remote.setEnabled(!remoteDeviceId.isEmpty() && online && remoteReady);
        if (!online || !remoteReady) {
            remote.setAlpha(0.55f);
            remote.setText(!online ? "设备离线，暂时无法连接" : "目标设备尚未启用远程组件");
        }
        remote.setOnClickListener(v -> { if (androidTarget) startAndroidRemoteSession(device); else startRemoteSession(device, true); });

        TextView pair = button("生成配对码", false); page.addView(pair, marginParams(18));
        pair.setOnClickListener(v -> requestPairingCode(device.optString("id")));
        TextView rename = button("修改设备名称", false); page.addView(rename, marginParams(8));
        rename.setOnClickListener(v -> showRenameDialog(device));
        boolean deviceOwner = isDeviceOwner(device);
        TextView delete = button(deviceOwner ? "删除设备" : "从设备列表移除", false); delete.setTextColor(DANGER); page.addView(delete, marginParams(8));
        delete.setOnClickListener(v -> confirmDelete(device, deviceOwner));
        TextView back = button("返回设备列表", false); back.setOnClickListener(v -> switchTab(0)); page.addView(back, marginParams(16));
    }

    private LinearLayout infoRow(String labelValue, String valueText) {
        LinearLayout row = new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL); row.setPadding(0, dp(6), 0, dp(6));
        TextView label = text(labelValue, 10, SUBTLE); row.addView(label, new LinearLayout.LayoutParams(0, WRAP, 0.38f));
        TextView value = text(valueText, 11, TEXT); value.setGravity(Gravity.END); row.addView(value, new LinearLayout.LayoutParams(0, WRAP, 0.62f)); return row;
    }

    private void startRemoteSession(JSONObject device, boolean allowFiles) {
        Toast.makeText(this, "正在建立安全远程会话…", Toast.LENGTH_SHORT).show();
        String deviceId = device.optString("id");
        io.execute(() -> {
            try {
                ArchApi.Result result = api.createRemoteSession(deviceId, allowFiles, false);
                if (!result.ok()) throw new IllegalStateException(result.errorMessage);
                JSONObject json = result.json;
                String url = json == null ? "" : json.optString("url", "");
                String sessionId = json == null ? "" : json.optString("sessionId", "");
                if (url.isEmpty() || sessionId.isEmpty()) throw new IllegalStateException("远程会话初始化失败");
                runOnUiThread(() -> {
                    Intent intent = new Intent(this, RemoteDesktopActivity.class);
                    intent.putExtra("url", url); intent.putExtra("sessionId", sessionId);
                    intent.putExtra("deviceName", device.optString("name", "远程电脑"));
                    intent.putExtra("deviceId", device.optString("id", ""));
                    intent.putExtra("allowFiles", allowFiles);
                    startActivity(intent);
                });
            } catch (Exception e) { runOnUiThread(() -> Toast.makeText(this, safeMessage(e), Toast.LENGTH_LONG).show()); }
        });
    }

    private boolean isAndroidDevice(JSONObject device) {
        String os = device.optString("os", "").toLowerCase(Locale.ROOT);
        String platform = device.optString("platform", "").toLowerCase(Locale.ROOT);
        return os.contains("android") || platform.contains("android");
    }

    private void startAndroidRemoteSession(JSONObject device) {
        String deviceId = device.optString("id", "");
        String deviceName = device.optString("name", "目标手机");
        Toast.makeText(this, "正在向目标手机发送协助请求…", Toast.LENGTH_SHORT).show();
        io.execute(() -> {
            try {
                ArchApi.Result requested = api.requestAndroidRemote(deviceId);
                if (!requested.ok()) throw new IllegalStateException(requested.errorMessage);
                JSONObject payload = requested.json == null ? new JSONObject() : requested.json;
                String requestId = payload.optString("requestId", "");
                if (requestId.isEmpty()) throw new IllegalStateException("协助请求初始化失败");
                for (int attempt = 0; attempt < 60; attempt++) {
                    Thread.sleep(2000L);
                    ArchApi.Result status = api.androidRemoteStatus(requestId);
                    if (!status.ok()) throw new IllegalStateException(status.errorMessage);
                    JSONObject session = status.json == null ? null : status.json.optJSONObject("session");
                    String state = session == null ? "" : session.optString("status", "");
                    if ("approved".equals(state)) {
                        String viewerUrl = status.json == null ? "" : status.json.optString("viewerUrl", "");
                        if (viewerUrl.isEmpty()) throw new IllegalStateException("协助画面初始化失败");
                        runOnUiThread(() -> {
                            Intent intent = new Intent(this, AndroidRemoteViewerActivity.class);
                            intent.putExtra("url", viewerUrl); intent.putExtra("sessionId", requestId);
                            intent.putExtra("deviceName", deviceName);
                            startActivity(intent);
                        });
                        return;
                    }
                    if ("denied".equals(state)) throw new IllegalStateException("目标手机拒绝了本次协助请求");
                    if ("expired".equals(state) || "closed".equals(state)) throw new IllegalStateException("协助请求已失效，请重新发起");
                }
                throw new IllegalStateException("等待目标手机确认超时，请重试");
            } catch (Exception error) {
                runOnUiThread(() -> Toast.makeText(this, safeMessage(error), Toast.LENGTH_LONG).show());
            }
        });
    }

    private void startTextChat(JSONObject device) {
        String deviceId = device.optString("id", "");
        if (deviceId.isEmpty()) {
            Toast.makeText(this, "设备标识缺失", Toast.LENGTH_LONG).show();
            return;
        }
        String deviceName = device.optString("name", "这台电脑").trim();
        Intent intent = new Intent(this, CodexActivity.class);
        intent.putExtra("deviceId", deviceId);
        intent.putExtra("deviceName", deviceName.isEmpty() ? "这台电脑" : deviceName);
        startActivity(intent);
    }

    private void openChatThread(String threadId, String title, String deviceId) {
        Intent intent = new Intent(this, ChatActivity.class);
        intent.putExtra("threadId", threadId);
        intent.putExtra("title", title);
        intent.putExtra("deviceId", deviceId);
        startActivity(intent);
    }
    private void requestPairingCode(String id) {
        Toast.makeText(this, "正在生成配对码…", Toast.LENGTH_SHORT).show();
        io.execute(() -> {
            try {
                ArchApi.Result result = api.pairingCode(id);
                if (!result.ok()) throw new IllegalStateException(result.errorMessage);
                JSONObject json = result.json;
                runOnUiThread(() -> showPairingDialog(json));
            } catch (Exception e) { runOnUiThread(() -> Toast.makeText(this, safeMessage(e), Toast.LENGTH_LONG).show()); }
        });
    }

    private void showPairingDialog(JSONObject json) {
        JSONObject matrixObj = json == null ? null : json.optJSONObject("qrMatrix");
        boolean[][] matrix = null;
        if (matrixObj != null) {
            int size = matrixObj.optInt("size", 0); JSONArray rows = matrixObj.optJSONArray("data");
            if (size >= 21 && size <= 177 && rows != null && rows.length() == size) {
                matrix = new boolean[size][size];
                boolean valid = true;
                for (int y = 0; y < size; y++) {
                    JSONArray row = rows.optJSONArray(y);
                    if (row == null || row.length() != size) { valid = false; break; }
                    for (int x = 0; x < size; x++) matrix[y][x] = row.optBoolean(x);
                }
                if (!valid) matrix = null;
            }
        }
        LinearLayout content = new LinearLayout(this); content.setOrientation(LinearLayout.VERTICAL); content.setPadding(dp(20), dp(12), dp(20), dp(8));
        QrView qr = new QrView(this); qr.setMatrix(matrix);
        content.addView(qr, new LinearLayout.LayoutParams(MATCH, dp(230)));
        TextView code = text(json == null ? "------" : json.optString("code", "------"), 28, TEXT);
        code.setGravity(Gravity.CENTER); code.setTypeface(Typeface.MONOSPACE, Typeface.BOLD); code.setLetterSpacing(0.12f); code.setPadding(0, dp(16), 0, 0);
        content.addView(code);
        TextView hint = text("10 分钟内有效，只能使用一次。在另一台手机或平板登录后输入此码。", 10, MUTED);
        hint.setGravity(Gravity.CENTER); hint.setPadding(0, dp(10), 0, dp(4)); content.addView(hint);
        if (matrix == null) { Toast.makeText(this, "配对二维码数据异常，请重试", Toast.LENGTH_LONG).show(); return; }
        AlertDialog pairingDialog = new AlertDialog.Builder(this).setTitle("设备配对码").setView(content).setPositiveButton("完成", null).create();
        pairingDialog.show();
    }

    private void showClaimDevice() { showClaimDevice(""); }
    private void showClaimDevice(String presetCode) {
        LinearLayout content = new LinearLayout(this); content.setOrientation(LinearLayout.VERTICAL); content.setPadding(dp(20), dp(8), dp(20), 0);
        EditText code = input("8 位数字配对码", false); code.setText(presetCode); code.setInputType(InputType.TYPE_CLASS_NUMBER); code.setLetterSpacing(0.18f); code.setGravity(Gravity.CENTER);
        content.addView(code, inputParams()); TextView error = text("", 10, DANGER); error.setPadding(0, dp(8), 0, 0); content.addView(error);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("添加设备").setView(content)
                .setNegativeButton("取消", null).setPositiveButton("添加", null).create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String value = code.getText().toString().replaceAll("\\s", "");
            if (!value.matches("\\d{8}")) { error.setText("请输入 8 位数字配对码"); return; }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            io.execute(() -> {
                try {
                    ArchApi.Result result = api.claimDevice(value);
                    if (!result.ok()) throw new IllegalStateException(result.errorMessage);
                    runOnUiThread(() -> { dialog.dismiss(); Toast.makeText(this, "设备已添加", Toast.LENGTH_SHORT).show(); loadDevices(); });
                } catch (Exception e) {
                    runOnUiThread(() -> { error.setText(safeMessage(e)); dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true); });
                }
            });
        }));
        dialog.show();
    }

    private void showRenameDialog(JSONObject device) {
        LinearLayout content = new LinearLayout(this); content.setOrientation(LinearLayout.VERTICAL); content.setPadding(dp(20), dp(8), dp(20), 0);
        EditText name = input("设备名称", false); name.setText(device.optString("name", ""));
        EditText group = input("设备分组", false); group.setText(device.optString("group", "默认分组"));
        content.addView(name, inputParams()); content.addView(group, inputParams());
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("修改设备").setView(content).setNegativeButton("取消", null).setPositiveButton("保存", null).create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String newName = name.getText().toString().trim(); if (newName.isEmpty()) return;
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            io.execute(() -> {
                try {
                    ArchApi.Result result = api.renameDevice(device.optString("id"), newName, group.getText().toString().trim());
                    if (!result.ok()) throw new IllegalStateException(result.errorMessage);
                    runOnUiThread(() -> { dialog.dismiss(); Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show(); loadDevices(); });
                } catch (Exception e) { runOnUiThread(() -> { Toast.makeText(this, safeMessage(e), Toast.LENGTH_LONG).show(); dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true); }); }
            });
        }));
        dialog.show();
    }

    private boolean isDeviceOwner(JSONObject device) {
        return "owner".equals(device.optString("accessRole", ""))
                || (user != null && "admin".equals(user.optString("role")));
    }

    private void confirmDelete(JSONObject device, boolean deviceOwner) {
        String title = deviceOwner ? "删除设备" : "从设备列表移除";
        String message = deviceOwner
                ? "这台设备的服务器记录和访问授权将被撤销，此操作无法恢复。"
                : "只会移除你当前账号对这台设备的访问权限，不会删除对方电脑上的软件或数据。";
        String action = deviceOwner ? "删除" : "移除";
        new AlertDialog.Builder(this).setTitle(title).setMessage(message)
                .setNegativeButton("取消", null).setPositiveButton(action, (dialog, which) -> io.execute(() -> {
                    try {
                        ArchApi.Result result = api.deleteDevice(device.optString("id"));
                        if (!result.ok()) throw new IllegalStateException(result.errorMessage);
                        String success = deviceOwner ? "设备已删除" : "已从设备列表移除";
                        runOnUiThread(() -> { Toast.makeText(this, success, Toast.LENGTH_SHORT).show(); loadDevices(); });
                    } catch (Exception e) { runOnUiThread(() -> Toast.makeText(this, safeMessage(e), Toast.LENGTH_LONG).show()); }
                })).show();
    }

    private void renderSessions() {
        int generation = ++chatListGeneration;
        LinearLayout page = pageShell("AI 对话", "连接授权电脑上的 Codex 或 DeepSeek Harness。");
        LinearLayout holder = new LinearLayout(this);
        holder.setOrientation(LinearLayout.VERTICAL);
        page.addView(holder, new LinearLayout.LayoutParams(MATCH, WRAP));
        loadChatThreads(holder, generation);
        TextView devicesButton = button("查看设备", false);
        devicesButton.setOnClickListener(v -> switchTab(0));
        page.addView(devicesButton, marginParams(12));
    }

    private void loadChatThreads(LinearLayout holder, int generation) {
        holder.removeAllViews();
        LinearLayout loading = card();
        loading.setGravity(Gravity.CENTER);
        loading.setPadding(dp(18), dp(24), dp(18), dp(24));
        ProgressBar progress = new ProgressBar(this);
        progress.setIndeterminate(true);
        loading.addView(progress, new LinearLayout.LayoutParams(dp(28), dp(28)));
        TextView loadingText = text("正在加载 AI 对话…", 10, MUTED);
        loadingText.setPadding(0, dp(10), 0, 0);
        loading.addView(loadingText);
        holder.addView(loading);
        io.execute(() -> {
            try {
                ArchApi.Result result = api.listChatThreads();
                if (!result.ok()) throw new IllegalStateException(result.errorMessage);
                JSONArray threads = ArchApi.array(result, "threads");
                runOnUiThread(() -> {
                    if (tab != 1 || generation != chatListGeneration || isFinishing() || isDestroyed()) return;
                    renderChatThreads(holder, generation, threads);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (tab != 1 || generation != chatListGeneration || isFinishing() || isDestroyed()) return;
                    showChatThreadsError(holder, generation, safeMessage(e));
                });
            }
        });
    }

    private void renderChatThreads(LinearLayout holder, int generation, JSONArray threads) {
        holder.removeAllViews();
        if (threads == null || threads.length() == 0) {
            holder.addView(emptyState("还没有 AI 对话", "在设备详情中选择“开始 AI 对话”，服务器会把会话记录同步到这里。"));
            TextView devicesButton = button("选择设备", false);
            devicesButton.setOnClickListener(v -> switchTab(0));
            holder.addView(devicesButton, marginParams(12));
            return;
        }
        for (int i = 0; i < threads.length(); i++) {
            JSONObject thread = threads.optJSONObject(i);
            if (thread == null) continue;
            String threadId = thread.optString("id", thread.optString("threadId", ""));
            if (threadId.isEmpty()) continue;
            String title = thread.optString("title", thread.optString("name", "AI 对话"));
            String deviceName = thread.optString("deviceName", thread.optString("deviceHostname", ""));
            String last = thread.optString("preview", thread.optString("lastMessageText", thread.optString("lastMessage", "")));
            String updated = thread.optString("updatedAt", thread.optString("lastMessageAt", ""));
            LinearLayout card = card();
            card.setClickable(true);
            card.setFocusable(true);
            TextView titleView = text(title, 14, TEXT);
            titleView.setTypeface(Typeface.DEFAULT_BOLD);
            titleView.setSingleLine(true);
            titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
            card.addView(titleView);
            if (!deviceName.isEmpty()) {
                TextView device = text(deviceName, 9, SUBTLE);
                device.setPadding(0, dp(4), 0, 0);
                card.addView(device);
            }
            TextView preview = text(last.isEmpty() ? "还没有消息" : last, 10, last.isEmpty() ? SUBTLE : MUTED);
            preview.setMaxLines(2);
            preview.setEllipsize(android.text.TextUtils.TruncateAt.END);
            preview.setPadding(0, dp(8), 0, 0);
            card.addView(preview);
            if (!updated.isEmpty()) {
                TextView time = text(relativeTime(updated), 9, SUBTLE);
                time.setPadding(0, dp(7), 0, 0);
                card.addView(time);
            }
            final String finalId = threadId;
            final String finalTitle = title;
            final String finalDeviceId = thread.optString("deviceId", "");
            card.setOnClickListener(v -> openChatThread(finalId, finalTitle, finalDeviceId));
            holder.addView(card, marginParams(12));
        }
        if (holder.getChildCount() == 0) {
            showChatThreadsError(holder, generation, "服务器返回的会话记录缺少有效标识");
        }
    }

    private void showChatThreadsError(LinearLayout holder, int generation, String message) {
        holder.removeAllViews();
        holder.addView(emptyState("无法加载 AI 对话", message));
        TextView retry = button("重试", false);
        retry.setOnClickListener(v -> loadChatThreads(holder, generation));
        holder.addView(retry, marginParams(12));
    }


    private void renderAccount() {
        LinearLayout page = pageShell("账户中心", "管理登录身份、账户安全与客户端。");
        String displayName = user == null ? "ARCH 用户" : user.optString("username", "ARCH 用户");
        String initial = displayName.trim().isEmpty() ? "A" : displayName.trim().substring(0, 1).toUpperCase(Locale.ROOT);
        LinearLayout profile = card();
        profile.setPadding(dp(18), dp(20), dp(18), dp(20));
        profile.setBackground(gradientBg(Color.rgb(20, 37, 42), Color.rgb(12, 24, 29), 16,
                Color.argb(150, 45, 212, 191), 1));
        LinearLayout identity = new LinearLayout(this);
        identity.setOrientation(LinearLayout.HORIZONTAL);
        identity.setGravity(Gravity.CENTER_VERTICAL);
        TextView avatar = text(initial, 20, Color.rgb(5, 37, 34));
        avatar.setGravity(Gravity.CENTER);
        avatar.setTypeface(Typeface.DEFAULT_BOLD);
        avatar.setBackground(bg(TEAL, 28, Color.argb(220, 130, 245, 226), 1));
        identity.addView(avatar, new LinearLayout.LayoutParams(dp(58), dp(58)));
        LinearLayout profileInfo = new LinearLayout(this);
        profileInfo.setOrientation(LinearLayout.VERTICAL);
        profileInfo.setPadding(dp(14), 0, dp(10), 0);
        TextView username = text(displayName, 19, TEXT);
        username.setTypeface(Typeface.DEFAULT_BOLD);
        username.setSingleLine(true);
        username.setEllipsize(android.text.TextUtils.TruncateAt.END);
        profileInfo.addView(username);
        String mailValue = user == null ? "" : user.optString("email", "");
        String identityDetail = user != null && "admin".equals(user.optString("role")) ? "管理员账户" : "普通用户";
        if (!mailValue.isEmpty() && !"null".equalsIgnoreCase(mailValue)) identityDetail += " · " + mailValue;
        TextView identityLine = text(identityDetail, 10, MUTED);
        identityLine.setPadding(0, dp(6), 0, 0);
        identityLine.setSingleLine(true);
        identityLine.setEllipsize(android.text.TextUtils.TruncateAt.END);
        profileInfo.addView(identityLine);
        identity.addView(profileInfo, new LinearLayout.LayoutParams(0, WRAP, 1f));
        TextView signedIn = text("已登录", 9, SUCCESS);
        signedIn.setGravity(Gravity.CENTER);
        signedIn.setPadding(dp(9), dp(5), dp(9), dp(5));
        signedIn.setBackground(bg(Color.rgb(13, 43, 35), 18, Color.argb(110, 83, 214, 154), 1));
        identity.addView(signedIn, new LinearLayout.LayoutParams(WRAP, WRAP));
        profile.addView(identity);

        TextView accountSummary = text("设备授权与登录会话均由当前账号统一管理", 10, MUTED);
        accountSummary.setPadding(0, dp(16), 0, 0);
        profile.addView(accountSummary);
        page.addView(profile, marginParams(4));

        addAccountSection(page, "连接与设备", "管理手机连接与安全协助能力。");
        LinearLayout connections = card();
        connections.setPadding(dp(4), dp(4), dp(4), dp(4));
        connections.addView(accountActionRow(
                "USB 共享",
                "将 OTG 连接的 U 盘、串口设备等安全共享到当前账号",
                "管理",
                () -> startActivity(new Intent(this, ArchUsbShareActivity.class)),
                TEAL));
        addDivider(connections);
        connections.addView(accountActionRow(
                "手机协助",
                "允许你信任的设备临时查看并协助操作这台手机",
                "设置",
                () -> startActivity(new Intent(this, AndroidAssistActivity.class)),
                MUTED));
        page.addView(connections, marginParams(8));

        addAccountSection(page, "账户安全", "保护登录凭据和当前账号。");
        LinearLayout security = card();
        security.setPadding(dp(4), dp(4), dp(4), dp(4));
        LinearLayout passwordRow = accountActionRow("登录密码", "建议定期更换，密码至少 8 位", "修改", this::showChangePasswordDialog, TEAL);
        security.addView(passwordRow);
        page.addView(security, marginParams(8));

        addAccountSection(page, "客户端", "版本信息、更新与安装状态。");
        LinearLayout updateCard = card();
        updateCard.setPadding(dp(16), dp(15), dp(16), dp(15));
        LinearLayout versionRow = new LinearLayout(this);
        versionRow.setOrientation(LinearLayout.HORIZONTAL);
        versionRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView versionTitle = text("ARCH远程", 14, TEXT);
        versionTitle.setTypeface(Typeface.DEFAULT_BOLD);
        versionRow.addView(versionTitle, new LinearLayout.LayoutParams(0, WRAP, 1f));
        TextView versionBadge = text("Android " + BuildConfig.VERSION_NAME, 9, TEAL);
        versionBadge.setGravity(Gravity.CENTER);
        versionBadge.setPadding(dp(9), dp(5), dp(9), dp(5));
        versionBadge.setBackground(bg(Color.rgb(15, 47, 42), 18, Color.TRANSPARENT, 0));
        versionRow.addView(versionBadge, new LinearLayout.LayoutParams(WRAP, WRAP));
        updateCard.addView(versionRow);
        TextView buildValue = text("构建 " + BuildConfig.VERSION_CODE + "，支持安全在线更新", 10, MUTED);
        buildValue.setPadding(0, dp(7), 0, 0);
        updateCard.addView(buildValue);
        final TextView updateStatus = text("检查更新可获取最新功能和修复。", 11, SUBTLE);
        updateStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        updateStatus.setPadding(0, dp(12), 0, 0);
        updateCard.addView(updateStatus);
        TextView check = button("检查更新", false);
        check.setOnClickListener(v -> {
            check.setEnabled(false);
            check.setText("正在检查…");
            updateStatus.setText("正在连接更新服务…");
            updateStatus.setTextColor(SUBTLE);
            UpdateManager.check(this, UPDATE_URL, true, (message, error) -> runOnUiThread(() -> {
                updateStatus.setText(message);
                updateStatus.setTextColor(error ? DANGER : SUBTLE);
                check.setEnabled(true);
                check.setText("重新检查");
            }));
        });
        updateCard.addView(check, marginParams(12));
        page.addView(updateCard, marginParams(8));

        addAccountSection(page, "账号操作", "退出当前设备上的账号，不影响其他会话。");
        TextView logout = button("退出当前账号", false);
        logout.setTextColor(DANGER);
        logout.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("退出当前账号？")
                .setMessage("退出后需要重新输入用户名和密码才能登录。")
                .setNegativeButton("取消", null)
                .setPositiveButton("退出", (dialog, which) -> io.execute(() -> {
                    try { api.logout(); } catch (Exception ignored) { api.clearLocalSession(); }
                    runOnUiThread(() -> { user = null; devices = new JSONArray(); showAuth(false); });
                }))
                .show());
        page.addView(logout, marginParams(8));

        TextView privacy = text("ARCH远程 · 会话凭据加密存储，密码不会保存在手机上", 10, SUBTLE);
        privacy.setGravity(Gravity.CENTER);
        privacy.setPadding(0, dp(24), 0, 0);
        page.addView(privacy);
    }

    private void addAccountSection(LinearLayout page, String title, String subtitle) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(20), 0, dp(8));
        TextView heading = text(title, 13, TEXT);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(heading);
        TextView detail = text(subtitle, 11, SUBTLE);
        detail.setPadding(0, dp(4), 0, 0);
        box.addView(detail);
        page.addView(box);
    }

    private LinearLayout accountActionRow(String titleText, String detailText, String actionText, Runnable action, int actionColor) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(62));
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        row.setClickable(true);
        row.setFocusable(true);
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(titleText, 14, TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        info.addView(title);
        TextView detail = text(detailText, 11, SUBTLE);
        detail.setPadding(0, dp(4), 0, 0);
        detail.setSingleLine(true);
        detail.setEllipsize(android.text.TextUtils.TruncateAt.END);
        info.addView(detail);
        row.addView(info, new LinearLayout.LayoutParams(0, WRAP, 1f));
        TextView actionLabel = text(actionText, 12, actionColor);
        actionLabel.setGravity(Gravity.CENTER);
        actionLabel.setPadding(dp(12), dp(8), dp(4), dp(8));
        row.addView(actionLabel);
        row.setOnClickListener(v -> action.run());
        return row;
    }

    private void addDivider(LinearLayout container) {
        View divider = new View(this);
        divider.setBackgroundColor(HAIRLINE);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, dp(1));
        params.leftMargin = dp(12);
        params.rightMargin = dp(12);
        container.addView(divider, params);
    }

    private void scrollToView(LinearLayout page, View target) {
        if (page.getParent() instanceof ScrollView) {
            final ScrollView scroll = (ScrollView) page.getParent();
            scroll.post(() -> scroll.smoothScrollTo(0, Math.max(0, target.getTop() - dp(12))));
        }
    }

    private void showChangePasswordDialog() {
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(20), dp(20), dp(20), dp(18));
        sheet.setBackground(gradientBg(Color.rgb(21, 33, 39), Color.rgb(12, 21, 26), 18,
                Color.argb(150, 45, 212, 191), 1));

        TextView title = text("修改登录密码", 20, TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        sheet.addView(title);
        TextView hint = text("修改成功后，其他设备上的登录会话将自动退出。", 10, MUTED);
        hint.setPadding(0, dp(7), 0, dp(9));
        sheet.addView(hint);

        EditText current = input("当前密码", true);
        EditText next = input("新密码，至少 8 位", true);
        EditText confirm = input("再次输入新密码", true);
        sheet.addView(current, inputParams());
        sheet.addView(next, inputParams());
        sheet.addView(confirm, inputParams());
        TextView error = text("", 10, DANGER);
        error.setPadding(0, dp(8), 0, 0);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        sheet.addView(error);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, dp(16), 0, 0);
        TextView cancel = button("取消", false);
        TextView save = button("保存", true);
        LinearLayout.LayoutParams cancelParams = new LinearLayout.LayoutParams(0, dp(48), 1f);
        cancelParams.rightMargin = dp(6);
        LinearLayout.LayoutParams saveParams = new LinearLayout.LayoutParams(0, dp(48), 1f);
        saveParams.leftMargin = dp(6);
        actions.addView(cancel, cancelParams);
        actions.addView(save, saveParams);
        sheet.addView(actions);

        cancel.setOnClickListener(v -> dialog.dismiss());
        save.setOnClickListener(v -> {
            error.setText("");
            String oldValue = current.getText().toString();
            String newValue = next.getText().toString();
            if (oldValue.isEmpty()) { error.setText("请输入当前密码"); return; }
            if (newValue.length() < 8) { error.setText("新密码至少需要 8 位"); return; }
            if (!newValue.equals(confirm.getText().toString())) { error.setText("两次输入的新密码不一致"); return; }
            save.setEnabled(false);
            save.setAlpha(0.62f);
            save.setText("正在保存…");
            io.execute(() -> {
                try {
                    ArchApi.Result result = api.changePassword(oldValue, newValue);
                    if (!result.ok()) throw new IllegalStateException(result.errorMessage);
                    runOnUiThread(() -> { dialog.dismiss(); Toast.makeText(this, "密码已更新", Toast.LENGTH_LONG).show(); });
                } catch (Exception e) {
                    runOnUiThread(() -> error.setText(safeMessage(e)));
                } finally {
                    runOnUiThread(() -> {
                        if (dialog.isShowing()) {
                            save.setEnabled(true);
                            save.setAlpha(1f);
                            save.setText("保存");
                        }
                    });
                }
            });
        });

        dialog.setContentView(sheet);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.72f);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            window.setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.9f), WRAP);
        }
        dialog.show();
        Window shownWindow = dialog.getWindow();
        if (shownWindow != null) {
            shownWindow.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            shownWindow.setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.9f), WRAP);
        }
    }

    private void loadSessions(LinearLayout container) {
        TextView loading = text("正在读取登录会话…", 10, SUBTLE);
        loading.setPadding(0, dp(12), 0, dp(12));
        container.addView(loading);
        io.execute(() -> {
            try {
                ArchApi.Result result = api.sessions();
                if (!result.ok()) throw new IllegalStateException(result.errorMessage);
                JSONArray sessions = ArchApi.array(result, "sessions");
                runOnUiThread(() -> {
                    container.removeAllViews();
                    if (sessions.length() == 0) {
                        TextView empty = text("当前没有可显示的登录会话", 10, SUBTLE);
                        empty.setPadding(0, dp(12), 0, dp(12));
                        container.addView(empty);
                        return;
                    }
                    for (int i = 0; i < sessions.length(); i++) {
                        JSONObject session = sessions.optJSONObject(i);
                        if (session == null) continue;
                        if (i > 0) addDivider(container);
                        boolean current = session.optBoolean("current");
                        LinearLayout row = new LinearLayout(this);
                        row.setOrientation(LinearLayout.HORIZONTAL);
                        row.setGravity(Gravity.CENTER_VERTICAL);
                        row.setMinimumHeight(dp(62));
                        row.setPadding(0, dp(8), 0, dp(8));
                        LinearLayout info = new LinearLayout(this);
                        info.setOrientation(LinearLayout.VERTICAL);
                        TextView name = text(current ? "当前登录" : "其他登录", 12, TEXT);
                        name.setTypeface(Typeface.DEFAULT_BOLD);
                        info.addView(name);
                        TextView detail = text("最近活动：" + relativeTime(session.optString("lastSeen")), 10, SUBTLE);
                        detail.setPadding(0, dp(4), 0, 0);
                        info.addView(detail);
                        row.addView(info, new LinearLayout.LayoutParams(0, WRAP, 1f));
                        if (!current) {
                            TextView revoke = text("退出", 10, TEAL);
                            revoke.setGravity(Gravity.CENTER);
                            revoke.setMinWidth(dp(64));
                            revoke.setMinHeight(dp(48));
                            revoke.setPadding(dp(12), 0, dp(4), 0);
                            revoke.setClickable(true);
                            revoke.setFocusable(true);
                            revoke.setBackground(rippleBg(Color.TRANSPARENT, 10, Color.TRANSPARENT, 0));
                            String id = session.optString("id");
                            revoke.setOnClickListener(v -> new AlertDialog.Builder(this)
                                    .setTitle("退出这个登录会话？")
                                    .setMessage("该设备需要重新输入用户名和密码才能登录。")
                                    .setNegativeButton("取消", null)
                                    .setPositiveButton("退出", (dialog, which) -> io.execute(() -> {
                                        try {
                                            ArchApi.Result revokeResult = api.revokeSession(id);
                                            if (!revokeResult.ok()) throw new IllegalStateException(revokeResult.errorMessage);
                                            runOnUiThread(() -> { container.removeAllViews(); loadSessions(container); });
                                        } catch (Exception e) {
                                            runOnUiThread(() -> Toast.makeText(this, safeMessage(e), Toast.LENGTH_LONG).show());
                                        }
                                    }))
                                    .show());
                            row.addView(revoke);
                        } else {
                            TextView badge = text("当前", 10, SUCCESS);
                            badge.setGravity(Gravity.CENTER);
                            badge.setPadding(dp(10), dp(5), dp(10), dp(5));
                            badge.setBackground(bg(Color.rgb(13, 43, 35), 16, Color.TRANSPARENT, 0));
                            row.addView(badge, new LinearLayout.LayoutParams(WRAP, WRAP));
                        }
                        container.addView(row);
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    container.removeAllViews();
                    LinearLayout error = new LinearLayout(this);
                    error.setOrientation(LinearLayout.VERTICAL);
                    error.setPadding(0, dp(10), 0, dp(10));
                    TextView message = text("无法读取登录会话", 11, TEXT);
                    message.setTypeface(Typeface.DEFAULT_BOLD);
                    error.addView(message);
                    TextView detail = text(safeMessage(e), 10, SUBTLE);
                    detail.setPadding(0, dp(4), 0, 0);
                    error.addView(detail);
                    TextView retry = button("重试", false);
                    retry.setOnClickListener(v -> { container.removeAllViews(); loadSessions(container); });
                    error.addView(retry, marginParams(10));
                    container.addView(error);
                });
            }
        });
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL); card.setPadding(dp(14), dp(14), dp(14), dp(14));
        card.setBackground(bg(SURFACE, 12, HAIRLINE, 1)); return card;
    }

    private TextView label(String value) { TextView label = text(value, 10, MUTED); label.setPadding(0, dp(12), 0, dp(6)); return label; }

    private EditText input(String hint, boolean password) {
        EditText field = new EditText(this); field.setHint(hint); field.setHintTextColor(SUBTLE); field.setTextColor(TEXT); field.setTextSize(14);
        field.setSaveEnabled(false); field.setSingleLine(true); field.setPadding(dp(13), 0, dp(13), 0);
        field.setBackground(bg(Color.rgb(10, 17, 21), 9, HAIRLINE, 1));
        field.setInputType(password ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD : InputType.TYPE_CLASS_TEXT);
        return field;
    }

    private LinearLayout.LayoutParams inputParams() { LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, dp(52)); params.topMargin = dp(2); return params; }
    private LinearLayout.LayoutParams marginParams(int top) { LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, WRAP); params.topMargin = dp(top); return params; }

    private TextView button(String value, boolean primary) {
        TextView button = text(value, 13, primary ? Color.rgb(5, 37, 34) : TEXT); button.setGravity(Gravity.CENTER);
        button.setTypeface(Typeface.DEFAULT_BOLD); button.setClickable(true); button.setFocusable(true); button.setMinHeight(dp(48));
        button.setBackground(bg(primary ? TEAL : SURFACE, 9, primary ? TEAL : HAIRLINE, 1)); return button;
    }

    private LinearLayout emptyState(String titleValue, String description) {
        LinearLayout box = card(); box.setGravity(Gravity.CENTER); box.setPadding(dp(22), dp(28), dp(22), dp(28));
        TextView title = text(titleValue, 14, TEXT); title.setTypeface(Typeface.DEFAULT_BOLD); title.setGravity(Gravity.CENTER); box.addView(title);
        TextView bodyText = text(description, 10, MUTED); bodyText.setGravity(Gravity.CENTER); bodyText.setLineSpacing(dp(2), 1f); bodyText.setPadding(0, dp(8), 0, 0); box.addView(bodyText);
        return box;
    }

    private TextView text(String value, int sp, int color) { TextView view = new TextView(this); view.setText(value); view.setTextSize(sp + 1); view.setTextColor(color); view.setIncludeFontPadding(false); return view; }
    private GradientDrawable bg(int fill, int radiusDp, int stroke, int strokeDp) {
        GradientDrawable drawable = new GradientDrawable(); drawable.setColor(fill);
        if (radiusDp > 0) drawable.setCornerRadius(dp(radiusDp)); if (strokeDp > 0) drawable.setStroke(dp(strokeDp), stroke); return drawable;
    }

    private GradientDrawable gradientBg(int start, int end, int radiusDp, int stroke, int strokeDp) {
        GradientDrawable drawable = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{start, end});
        if (radiusDp > 0) drawable.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) drawable.setStroke(dp(strokeDp), stroke);
        return drawable;
    }

    private RippleDrawable rippleBg(int fill, int radiusDp, int stroke, int strokeDp) {
        return new RippleDrawable(ColorStateList.valueOf(Color.argb(42, 255, 255, 255)),
                bg(fill, radiusDp, stroke, strokeDp), null);
    }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private String safeMessage(Exception error) { String message = error.getMessage(); return message == null || message.isBlank() ? "操作失败，请稍后再试" : message; }
    private String relativeTime(String iso) {
        if (iso == null || iso.isEmpty()) return "从未上线";
        try {
            SimpleDateFormat parser = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT); parser.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            Date date = parser.parse(iso); long seconds = Math.max(0, (System.currentTimeMillis() - date.getTime()) / 1000);
            if (seconds < 10) return "刚刚"; if (seconds < 60) return seconds + " 秒前"; if (seconds < 3600) return (seconds / 60) + " 分钟前";
            if (seconds < 86400) return (seconds / 3600) + " 小时前"; return (seconds / 86400) + " 天前";
        } catch (Exception e) { return "时间未知"; }
    }

    private void handlePairIntent(Intent intent) {
        if (intent == null || intent.getData() == null) return;
        android.net.Uri uri = intent.getData();
        boolean legacyLink = "archremote".equalsIgnoreCase(uri.getScheme()) && "pair".equalsIgnoreCase(uri.getHost());
        boolean appLink = "https".equalsIgnoreCase(uri.getScheme()) && ("console.hljrsa.cn".equalsIgnoreCase(uri.getHost()) || "mlcia.cn".equalsIgnoreCase(uri.getHost())) && "/pair".equals(uri.getPath());
        if (!legacyLink && !appLink) return;
        String code = uri.getQueryParameter("code");
        if (code != null && code.matches("[0-9]{8}")) pendingPairCode = code;
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent); setIntent(intent); handlePairIntent(intent);
        if (!pendingPairCode.isEmpty() && user != null) { String code = pendingPairCode; pendingPairCode = ""; showClaimDevice(code); }
    }

    @Override public void onBackPressed() {
        if (tab != 0) switchTab(0); else super.onBackPressed();
    }

    @Override protected void onDestroy() {
        chatListGeneration++;
        io.shutdownNow();
        if (api != null) api.dispose();
        super.onDestroy();
    }

    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
}
