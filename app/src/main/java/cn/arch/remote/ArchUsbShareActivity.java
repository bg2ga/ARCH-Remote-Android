package cn.arch.remote;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * User-facing USB sharing settings. The low-level USB/IP module is opened only
 * after the signed-in account has received a short-lived relay ticket.
 */
public final class ArchUsbShareActivity extends Activity {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int BG = Color.rgb(8, 13, 17);
    private static final int SURFACE = Color.rgb(16, 24, 30);
    private static final int SURFACE_HI = Color.rgb(24, 36, 43);
    private static final int HAIRLINE = Color.rgb(38, 57, 65);
    private static final int TEAL = Color.rgb(45, 212, 191);
    private static final int TEXT = Color.rgb(236, 244, 246);
    private static final int MUTED = Color.rgb(166, 184, 190);
    private static final int SUBTLE = Color.rgb(116, 138, 146);
    private static final int SUCCESS = Color.rgb(83, 214, 154);
    private static final int DANGER = Color.rgb(255, 115, 115);

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private ArchApi api;
    private TextView action;
    private TextView error;
    private boolean busy;
    private final Handler heartbeatHandler = new Handler(Looper.getMainLooper());
    private Runnable heartbeatTask;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (Build.VERSION.SDK_INT < 28) {
            Toast.makeText(this, "当前系统版本不支持 USB 共享", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        api = new ArchApi(this);
        if (!api.hasSession()) {
            startActivity(new Intent(this, MainActivity.class));
            finish();
            return;
        }
        configureWindow();
        setContentView(buildPage());
        startHeartbeat();
    }

    private void startHeartbeat() {
        stopHeartbeat();
        heartbeatTask = new Runnable() {
            @Override public void run() {
                io.execute(() -> {
                    try {
                        ArchApi.Result result = api.androidHeartbeat(BuildConfig.VERSION_NAME, 12);
                        if (!result.ok() && (result.code == 401 || result.code == 403)) {
                            runOnUiThread(() -> {
                                Toast.makeText(ArchUsbShareActivity.this, "设备授权已失效，请重新登录", Toast.LENGTH_LONG).show();
                                finish();
                            });
                        }
                    }
                    catch (Exception ignored) { }
                });
                heartbeatHandler.postDelayed(this, 45_000);
            }
        };
        heartbeatHandler.post(heartbeatTask);
    }

    private void stopHeartbeat() {
        if (heartbeatTask != null) {
            heartbeatHandler.removeCallbacks(heartbeatTask);
            heartbeatTask = null;
        }
    }

    private View buildPage() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        applySafeInsets(root);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        root.addView(scroll, new FrameLayout.LayoutParams(MATCH, MATCH));

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(20), dp(18), dp(20), dp(32));
        scroll.addView(page, new ScrollView.LayoutParams(MATCH, WRAP));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = compactButton("返回");
        back.setOnClickListener(v -> finish());
        top.addView(back, new LinearLayout.LayoutParams(WRAP, dp(44)));
        TextView eyebrow = text("设备与连接", 11, SUBTLE);
        eyebrow.setGravity(Gravity.END);
        top.addView(eyebrow, new LinearLayout.LayoutParams(0, WRAP, 1f));
        page.addView(top);

        TextView title = text("USB 共享", 29, TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(0, dp(14), 0, 0);
        page.addView(title);
        TextView subtitle = text("把手机连接的 U 盘、串口设备或其他 USB 设备，通过安全中继提供给同一账号下的电脑使用。", 13, MUTED);
        subtitle.setLineSpacing(dp(3), 1f);
        subtitle.setPadding(0, dp(7), 0, dp(20));
        page.addView(subtitle);

        boolean hostSupported = getPackageManager().hasSystemFeature(PackageManager.FEATURE_USB_HOST);
        UsbManager usbManager = (UsbManager) getSystemService(USB_SERVICE);
        int deviceCount = usbManager == null ? 0 : usbManager.getDeviceList().size();

        LinearLayout hero = card();
        hero.setPadding(dp(18), dp(18), dp(18), dp(18));
        hero.setBackground(gradientBg(Color.rgb(21, 39, 43), Color.rgb(12, 24, 29), 16,
                Color.argb(170, 45, 212, 191), 1));
        LinearLayout heroTop = new LinearLayout(this);
        heroTop.setOrientation(LinearLayout.HORIZONTAL);
        heroTop.setGravity(Gravity.CENTER_VERTICAL);
        TextView heroTitle = text("安全共享到你的账户", 17, TEXT);
        heroTitle.setTypeface(Typeface.DEFAULT_BOLD);
        heroTop.addView(heroTitle, new LinearLayout.LayoutParams(0, WRAP, 1f));
        TextView state = pill(hostSupported ? "OTG 可用" : "未检测到 OTG", hostSupported ? SUCCESS : Color.rgb(231, 182, 90));
        heroTop.addView(state, new LinearLayout.LayoutParams(WRAP, WRAP));
        hero.addView(heroTop);

        TextView heroDetail = text(hostSupported
                ? "连接 OTG 设备后即可开始共享。共享期间会显示常驻通知，你可以随时停止。"
                : "当前设备未报告 USB Host 能力。你仍可打开页面查看支持的设备，或连接 OTG 转接头后重试。", 12, MUTED);
        heroDetail.setLineSpacing(dp(2), 1f);
        heroDetail.setPadding(0, dp(10), 0, dp(16));
        hero.addView(heroDetail);

        action = button("打开 USB 设备管理", true);
        action.setOnClickListener(v -> openUsbManager());
        hero.addView(action, new LinearLayout.LayoutParams(MATCH, dp(50)));
        error = text("", 11, DANGER);
        error.setPadding(0, dp(9), 0, 0);
        error.setVisibility(View.GONE);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        hero.addView(error);
        page.addView(hero, margin(0, 0, 0, 12));

        LinearLayout details = card();
        details.setPadding(dp(16), dp(6), dp(16), dp(6));
        details.addView(featureRow("登录账户", "已安全登录", SUCCESS));
        divider(details);
        details.addView(featureRow("手机 OTG", hostSupported ? "可用" : "未检测到", hostSupported ? SUCCESS : SUBTLE));
        divider(details);
        details.addView(featureRow("已连接设备", deviceCount == 0 ? "尚未连接" : deviceCount + " 个设备", deviceCount > 0 ? TEAL : SUBTLE));
        page.addView(details, margin(0, 0, 0, 20));

        TextView guideTitle = text("使用方式", 14, TEXT);
        guideTitle.setTypeface(Typeface.DEFAULT_BOLD);
        page.addView(guideTitle);
        LinearLayout guide = card();
        guide.setPadding(dp(16), dp(16), dp(16), dp(12));
        guide.addView(step("1", "连接设备", "使用 OTG 转接头连接需要共享的 USB 设备。"));
        guide.addView(step("2", "开始共享", "打开设备管理，启动共享服务并选择设备。"));
        guide.addView(step("3", "在电脑上使用", "在 Windows 工作台的 USB 共享页面连接这台手机。"));
        page.addView(guide, margin(8, 0, 0, 20));

        TextView note = text("USB 共享使用临时安全授权。停止共享或退出账号后，远端将无法继续访问设备。", 11, SUBTLE);
        note.setLineSpacing(dp(2), 1f);
        note.setGravity(Gravity.CENTER);
        note.setPadding(dp(14), dp(8), dp(14), 0);
        page.addView(note);
        return root;
    }

    private void openUsbManager() {
        if (busy) return;
        busy = true;
        action.setEnabled(false);
        action.setAlpha(0.62f);
        action.setText("正在准备安全连接…");
        error.setVisibility(View.GONE);
        io.execute(() -> {
            try {
                String name = (Build.MANUFACTURER + " " + Build.MODEL).trim();
                ArchApi.Result target = api.ensureAndroidTarget(name, Build.MODEL, BuildConfig.VERSION_NAME);
                if (!target.ok()) throw new IllegalStateException(target.errorMessage);
                api.androidHeartbeat(BuildConfig.VERSION_NAME, 12);
                ArchApi.Result ticket = api.androidUsbTicket();
                if (!ticket.ok() || ticket.json == null) throw new IllegalStateException(ticket.errorMessage);
                JSONObject json = ticket.json;
                String relayUrl = json.optString("relayUrl", "");
                String relayTicket = json.optString("ticket", "");
                String deviceId = json.optString("deviceId", "");
                String callsign = json.optString("callsign", name);
                if (relayUrl.isEmpty() || relayTicket.isEmpty() || deviceId.isEmpty())
                    throw new IllegalStateException("暂时无法取得 USB 安全授权，请稍后重试");
                runOnUiThread(() -> {
                    Intent intent = new Intent();
                    intent.setClassName(this, "com.yunsmall.usbipdcpp.MainActivity");
                    intent.putExtra("relay_url", relayUrl);
                    intent.putExtra("relay_ticket", relayTicket);
                    intent.putExtra("device_id", deviceId);
                    intent.putExtra("device_name", callsign);
                    startActivity(intent);
                    resetAction();
                });
            } catch (Exception failure) {
                runOnUiThread(() -> {
                    resetAction();
                    error.setText(safeMessage(failure));
                    error.setVisibility(View.VISIBLE);
                });
            }
        });
    }

    private void resetAction() {
        busy = false;
        action.setEnabled(true);
        action.setAlpha(1f);
        action.setText("打开 USB 设备管理");
    }

    private String safeMessage(Exception error) {
        return "暂时无法建立安全连接，请检查网络后重试";
    }

    private LinearLayout featureRow(String labelValue, String valueText, int valueColor) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(58));
        TextView label = text(labelValue, 13, MUTED);
        row.addView(label, new LinearLayout.LayoutParams(0, WRAP, 1f));
        TextView value = text(valueText, 12, valueColor);
        value.setGravity(Gravity.END);
        value.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(value, new LinearLayout.LayoutParams(0, WRAP, 1f));
        return row;
    }

    private LinearLayout step(String number, String titleValue, String detailValue) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP);
        row.setPadding(0, dp(2), 0, dp(12));
        TextView badge = text(number, 12, Color.rgb(5, 37, 34));
        badge.setGravity(Gravity.CENTER);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setBackground(bg(TEAL, 18, Color.TRANSPARENT, 0));
        row.addView(badge, new LinearLayout.LayoutParams(dp(30), dp(30)));
        LinearLayout copy = new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setPadding(dp(12), 0, 0, 0);
        TextView heading = text(titleValue, 13, TEXT);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        copy.addView(heading);
        TextView detail = text(detailValue, 11, MUTED);
        detail.setLineSpacing(dp(2), 1f);
        detail.setPadding(0, dp(3), 0, 0);
        copy.addView(detail);
        row.addView(copy, new LinearLayout.LayoutParams(0, WRAP, 1f));
        return row;
    }

    private TextView pill(String value, int color) {
        TextView view = text(value, 10, color);
        view.setGravity(Gravity.CENTER);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setPadding(dp(10), dp(5), dp(10), dp(5));
        view.setBackground(bg(Color.argb(32, Color.red(color), Color.green(color), Color.blue(color)), 20,
                Color.argb(90, Color.red(color), Color.green(color), Color.blue(color)), 1));
        return view;
    }

    private TextView compactButton(String value) {
        TextView view = text(value, 12, MUTED);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(12), 0, dp(12), 0);
        view.setMinWidth(dp(58));
        view.setClickable(true);
        view.setFocusable(true);
        view.setBackground(rippleBg(Color.TRANSPARENT, 10, HAIRLINE, 1));
        return view;
    }

    private TextView button(String value, boolean primary) {
        TextView view = text(value, 14, primary ? Color.rgb(5, 37, 34) : TEXT);
        view.setGravity(Gravity.CENTER);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setClickable(true);
        view.setFocusable(true);
        view.setMinHeight(dp(48));
        view.setBackground(rippleBg(primary ? TEAL : Color.TRANSPARENT, 11,
                primary ? Color.TRANSPARENT : HAIRLINE, primary ? 0 : 1));
        return view;
    }

    private LinearLayout card() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        view.setBackground(bg(SURFACE, 14, HAIRLINE, 1));
        return view;
    }

    private void divider(LinearLayout parent) {
        View line = new View(this);
        line.setBackgroundColor(HAIRLINE);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, dp(1));
        params.leftMargin = dp(2);
        params.rightMargin = dp(2);
        parent.addView(line, params);
    }

    private TextView text(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setLineSpacing(0, 1.04f);
        return view;
    }

    private GradientDrawable bg(int color, int radius, int strokeColor, int strokeWidth) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        if (strokeWidth > 0) drawable.setStroke(dp(strokeWidth), strokeColor);
        return drawable;
    }

    private GradientDrawable gradientBg(int start, int end, int radius, int strokeColor, int strokeWidth) {
        GradientDrawable drawable = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{start, end});
        drawable.setCornerRadius(dp(radius));
        if (strokeWidth > 0) drawable.setStroke(dp(strokeWidth), strokeColor);
        return drawable;
    }

    private RippleDrawable rippleBg(int color, int radius, int strokeColor, int strokeWidth) {
        return new RippleDrawable(ColorStateList.valueOf(Color.argb(46, 45, 212, 191)),
                bg(color, radius, strokeColor, strokeWidth), null);
    }

    private LinearLayout.LayoutParams margin(int top, int left, int right, int bottom) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, WRAP);
        params.setMargins(dp(left), dp(top), dp(right), dp(bottom));
        return params;
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void configureWindow() {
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

    private void applySafeInsets(View view) {
        view.setOnApplyWindowInsetsListener((target, insets) -> {
            int left;
            int top;
            int right;
            int bottom;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                left = safe.left; top = safe.top; right = safe.right; bottom = safe.bottom;
            } else {
                left = insets.getSystemWindowInsetLeft(); top = insets.getSystemWindowInsetTop();
                right = insets.getSystemWindowInsetRight(); bottom = insets.getSystemWindowInsetBottom();
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    DisplayCutout cutout = insets.getDisplayCutout();
                    if (cutout != null) {
                        left = Math.max(left, cutout.getSafeInsetLeft());
                        top = Math.max(top, cutout.getSafeInsetTop());
                        right = Math.max(right, cutout.getSafeInsetRight());
                        bottom = Math.max(bottom, cutout.getSafeInsetBottom());
                    }
                }
            }
            target.setPadding(left, top, right, bottom);
            return insets;
        });
    }

    @Override protected void onDestroy() {
        stopHeartbeat();
        io.shutdownNow();
        super.onDestroy();
    }
}
