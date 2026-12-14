package cn.arch.remote;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Log;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.ValueCallback;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.security.SecureRandom;
import java.util.Collections;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Full-screen remote control surface. The WebView only renders the desktop
 * transport; all navigation is removed and connection is started directly.
 */
public final class RemoteDesktopActivity extends Activity {
    private static final String REMOTE_HOST = "rd.mlcia.cn";
    private static final String HANDSHAKE_KEY = "archRemoteHandshake";
    private static final int REQUEST_REMOTE_FILE = 4107;
    private BlobDownloadBridge blobDownloadBridge;
    private static final int BG = Color.rgb(8, 13, 17);
    private static final int SURFACE = Color.rgb(16, 24, 30);
    private static final int SURFACE_HI = Color.rgb(24, 36, 43);
    private static final int HAIRLINE = Color.rgb(34, 52, 60);
    private static final int TEAL = Color.rgb(45, 212, 191);
    private static final int TEXT = Color.rgb(236, 244, 246);
    private static final int MUTED = Color.rgb(165, 183, 189);
    private static final int DANGER = Color.rgb(255, 115, 115);
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SecureRandom random = new SecureRandom();
    private ValueCallback<Uri[]> fileChooserCallback;
    private WebView webView;
    private FrameLayout remoteFrame;
    private LinearLayout layoutRoot;
    private LinearLayout topBar;
    private View actionDock;
    private TextView fullscreenExit;
    private TextView topBarHandle;
    private TextView controlsToggle;
    private TextView orientationToggle;
    private boolean actionDockExpanded;
    private EditText keyboardInput;
    private String lastKeyboardText = "";
    private boolean keyboardVisible;
    private int lastImeBottom;
    private LinearLayout connectingOverlay;
    private TextView overlayTitle;
    private TextView overlayDetail;
    private TextView overlayRetry;
    private TextView connectionLabel;
    private TextView pageTitle;
    private String sessionId = "";
    private String deviceId = "";
    private String deviceName = "远程电脑";
    private boolean allowFiles = true;
    private boolean filesCapability = true;
    private String handshake = "";
    private boolean closing;
    private boolean handshakeSent;
    private boolean connected;
    private boolean connectionFailed;
    private boolean filesSurface;
    private boolean active;
    private boolean pageReadyForPolling;
    private long pollGeneration;
    private int pollTicks;
    private boolean immersiveFullscreen;
    private String viewportMode = "cover";
    private String viewportBeforeFullscreen = "cover";
    private int normalOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
    private boolean hasConnectedOnce;
    private boolean recoveringSession;
    private long backgroundedAt;
    private int resumeConnectionChecks;
    private int connectionMisses;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // The user explicitly wants ordinary Android screenshots of their own
        // remote desktop. Do not apply FLAG_SECURE on this activity.
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(true);
        Intent intent = getIntent();
        String url = intent == null ? "" : intent.getStringExtra("url");
        sessionId = intent == null ? "" : intent.getStringExtra("sessionId");
        deviceId = intent == null ? "" : clean(intent.getStringExtra("deviceId"), 120);
        allowFiles = intent == null || intent.getBooleanExtra("allowFiles", true);
        filesCapability = (intent != null && intent.hasExtra("filesCapability")) ? intent.getBooleanExtra("filesCapability", false) : allowFiles;
        deviceName = intent == null ? "" : clean(intent.getStringExtra("deviceName"), 80);
        if (deviceName.isEmpty()) deviceName = "远程电脑";
        if (url == null || !isAllowedUrl(Uri.parse(url)) || !sessionId.matches("rse_[a-f0-9]{24}")) {
            Toast.makeText(this, "远程会话链接无效", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        normalOrientation = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE
                ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
        handshake = randomToken();
        LinearLayout root = buildContent(url);
        setContentView(root);
        configureWindow();
        applyInsets(root);
        root.requestApplyInsets();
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

    private void applyInsets(View view) {
        view.setOnApplyWindowInsetsListener((target, insets) -> {
            int left, top, right, bottom;
            int imeBottom = 0;
            boolean imeVisible = false;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Insets safe = insets.getInsets(immersiveFullscreen
                        ? WindowInsets.Type.displayCutout()
                        : WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                left = safe.left; top = safe.top; right = safe.right; bottom = safe.bottom;
                imeVisible = insets.isVisible(WindowInsets.Type.ime());
                if (imeVisible) {
                    imeBottom = insets.getInsets(WindowInsets.Type.ime()).bottom;
                    bottom = Math.max(bottom, imeBottom);
                }
            } else if (immersiveFullscreen) {
                left = 0; top = 0; right = 0; bottom = 0;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    DisplayCutout cutout = insets.getDisplayCutout();
                    if (cutout != null) {
                        left = Math.max(left, cutout.getSafeInsetLeft());
                        top = Math.max(top, cutout.getSafeInsetTop());
                        right = Math.max(right, cutout.getSafeInsetRight());
                        bottom = Math.max(bottom, cutout.getSafeInsetBottom());
                    }
                }
            } else {
                left = insets.getSystemWindowInsetLeft();
                top = insets.getSystemWindowInsetTop();
                right = insets.getSystemWindowInsetRight();
                bottom = insets.getSystemWindowInsetBottom();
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
            boolean keyboardChanged = keyboardVisible != imeVisible || lastImeBottom != imeBottom;
            keyboardVisible = imeVisible;
            lastImeBottom = imeBottom;
            if (actionDock != null) actionDock.setVisibility(imeVisible || !actionDockExpanded ? View.GONE : View.VISIBLE);
            if (topBarHandle != null) topBarHandle.setVisibility(imeVisible ? View.GONE : View.VISIBLE);
            if (controlsToggle != null) controlsToggle.setVisibility(imeVisible || actionDockExpanded ? View.GONE : View.VISIBLE);
            if (orientationToggle != null) orientationToggle.setVisibility(imeVisible || actionDockExpanded ? View.GONE : View.VISIBLE);
            if (imeVisible && topBar != null) topBar.setVisibility(View.GONE);
            target.setPadding(left, top, right, bottom);
            if (keyboardChanged) target.post(() -> { if (connected) scheduleViewportZoom(viewportMode); });
            return insets;
        });
    }

    private LinearLayout buildContent(String handoffUrl) {
        LinearLayout root = new LinearLayout(this);
        layoutRoot = root;
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        LinearLayout bar = new LinearLayout(this);
        topBar = bar;
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), 0, dp(8), 0);
        bar.setBackgroundColor(SURFACE);
        TextView back = text("返回", 12, TEXT);
        back.setGravity(Gravity.CENTER);
        back.setClickable(true);
        back.setFocusable(true);
        back.setMinHeight(dp(48));
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(dp(58), dp(54)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setGravity(Gravity.CENTER_VERTICAL);
        pageTitle = text(deviceName, 15, TEXT);
        pageTitle.setTypeface(Typeface.DEFAULT_BOLD);
        pageTitle.setSingleLine(true);
        pageTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titles.addView(pageTitle, new LinearLayout.LayoutParams(MATCH, WRAP));
        connectionLabel = text("正在建立安全连接", 9, MUTED);
        connectionLabel.setSingleLine(true);
        connectionLabel.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titles.addView(connectionLabel, new LinearLayout.LayoutParams(MATCH, WRAP));
        bar.addView(titles, new LinearLayout.LayoutParams(0, WRAP, 1f));

        TextView end = text("结束", 12, DANGER);
        end.setGravity(Gravity.CENTER);
        end.setClickable(true);
        end.setFocusable(true);
        end.setMinHeight(dp(48));
        end.setOnClickListener(v -> finish());
        bar.addView(end, new LinearLayout.LayoutParams(dp(58), dp(52)));
        root.addView(bar, new LinearLayout.LayoutParams(MATCH, WRAP));
        bar.setVisibility(View.GONE);

        remoteFrame = new FrameLayout(this);
        remoteFrame.setBackgroundColor(Color.BLACK);
        webView = new WebView(this);
        blobDownloadBridge = new BlobDownloadBridge(this, (name, ok, detail) -> runOnUiThread(() -> {
            if (ok) Toast.makeText(this, "已保存到：" + (detail.isEmpty() ? "下载/ARCH远程/" + name : detail), Toast.LENGTH_LONG).show();
            else Toast.makeText(this, "文件保存失败，请重试", Toast.LENGTH_LONG).show();
        }));
        configureWebView(webView);
        remoteFrame.addView(webView, new FrameLayout.LayoutParams(MATCH, MATCH));
        buildConnectingOverlay();
        remoteFrame.addView(connectingOverlay, new FrameLayout.LayoutParams(MATCH, MATCH));
        fullscreenExit = text("退出全屏", 11, TEXT);
        fullscreenExit.setTypeface(Typeface.DEFAULT_BOLD);
        fullscreenExit.setGravity(Gravity.CENTER);
        fullscreenExit.setClickable(true);
        fullscreenExit.setFocusable(true);
        fullscreenExit.setPadding(dp(14), 0, dp(14), 0);
        fullscreenExit.setBackground(bg(Color.argb(220, 16, 24, 30), 18, Color.argb(190, 75, 105, 112), 1));
        fullscreenExit.setVisibility(View.GONE);
        fullscreenExit.setOnClickListener(v -> setImmersiveFullscreen(false));
        makeDraggable(fullscreenExit);
        protectFloatingGesture(fullscreenExit);
        setupTopBarHandle();
        setupControlsToggle();
        setupOrientationToggle();
        setupKeyboardInput();
        FrameLayout.LayoutParams exitParams = new FrameLayout.LayoutParams(WRAP, dp(38));
        exitParams.gravity = Gravity.TOP | Gravity.END;
        exitParams.topMargin = dp(12);
        exitParams.rightMargin = dp(12);
        remoteFrame.addView(fullscreenExit, exitParams);
        root.addView(remoteFrame, new LinearLayout.LayoutParams(MATCH, 0, 1f));

        actionDock = buildActionDock();
        actionDock.setVisibility(View.GONE);
        FrameLayout.LayoutParams dockParams = new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM);
        remoteFrame.addView(actionDock, dockParams);
        actionDock.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> keepFloatingControlVisible());
        webView.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (connected && (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop)) {
                scheduleViewportZoom(viewportMode);
            }
        });
        remoteFrame.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            keepFloatingControlVisible();
            keepFloatingViewVisible(fullscreenExit);
        });
        controlsToggle.bringToFront();
        if (orientationToggle != null) orientationToggle.bringToFront();
        webView.loadUrl(handoffUrl);
        return root;
    }

    private void setupTopBarHandle() {
        topBarHandle = text("", 10, Color.WHITE);
        topBarHandle.setBackground(bg(Color.argb(220, 255, 255, 255), 5, Color.TRANSPARENT, 0));
        topBarHandle.setAlpha(0.92f);
        topBarHandle.setClickable(true);
        topBarHandle.setFocusable(true);
        topBarHandle.setOnClickListener(v -> toggleTopBar());
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(dp(44), dp(8));
        params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        params.topMargin = dp(6);
        remoteFrame.addView(topBarHandle, params);
    }

    private void setupControlsToggle() {
        controlsToggle = text("控制", 11, TEXT);
        controlsToggle.setGravity(Gravity.CENTER);
        controlsToggle.setAlpha(0.92f);
        controlsToggle.setBackground(bg(Color.argb(210, 20, 31, 37), 21, Color.argb(160, 95, 128, 137), 1));
        controlsToggle.setClickable(true);
        controlsToggle.setFocusable(true);
        controlsToggle.setOnClickListener(v -> setActionDockExpanded(!actionDockExpanded));
        makeDraggable(controlsToggle);
        protectFloatingGesture(controlsToggle);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(dp(58), dp(42));
        params.gravity = Gravity.BOTTOM | Gravity.END;
        params.rightMargin = dp(12);
        params.bottomMargin = dp(12);
        remoteFrame.addView(controlsToggle, params);
    }

    private void setupOrientationToggle() {
        orientationToggle = text("旋转", 10, Color.rgb(5, 37, 34));
        orientationToggle.setGravity(Gravity.CENTER);
        orientationToggle.setAlpha(0.96f);
        orientationToggle.setBackground(bg(TEAL, 21, Color.argb(220, 120, 245, 225), 1));
        orientationToggle.setClickable(true);
        orientationToggle.setFocusable(true);
        orientationToggle.setContentDescription("切换横屏和竖屏");
        orientationToggle.setOnClickListener(v -> toggleOrientation());
        makeDraggable(orientationToggle);
        protectFloatingGesture(orientationToggle);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(dp(52), dp(42));
        params.gravity = Gravity.BOTTOM | Gravity.START;
        params.leftMargin = dp(12);
        params.bottomMargin = dp(12);
        remoteFrame.addView(orientationToggle, params);
    }

    private void toggleOrientation() {
        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        setRemoteOrientation(landscape ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
    }

    private void setActionDockExpanded(boolean expanded) {
        actionDockExpanded = expanded;
        if (actionDock != null) actionDock.setVisibility(expanded ? View.VISIBLE : View.GONE);
        if (orientationToggle != null) orientationToggle.setVisibility(expanded || keyboardVisible ? View.GONE : View.VISIBLE);
        if (controlsToggle != null) controlsToggle.setVisibility(expanded || keyboardVisible ? View.GONE : View.VISIBLE);
        keepFloatingControlVisible();
    }

    private void keepFloatingControlVisible() {
        keepFloatingViewVisible(controlsToggle);
        keepFloatingViewVisible(orientationToggle);
    }

    private void keepFloatingViewVisible(View view) {
        if (view == null || view.getParent() == null || remoteFrame == null) return;
        if (!(view.getLayoutParams() instanceof FrameLayout.LayoutParams)) return;
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) view.getLayoutParams();
        if (params.gravity != (Gravity.TOP | Gravity.START)) return;
        int maxX = Math.max(0, remoteFrame.getWidth() - view.getWidth());
        int maxY = Math.max(0, remoteFrame.getHeight() - view.getHeight());
        int nextLeft = Math.max(0, Math.min(maxX, params.leftMargin));
        int nextTop = Math.max(0, Math.min(maxY, params.topMargin));
        if (nextLeft != params.leftMargin || nextTop != params.topMargin) {
            params.leftMargin = nextLeft;
            params.topMargin = nextTop;
            view.setLayoutParams(params);
        }
    }

    private void toggleTopBar() {
        if (topBar == null) return;
        boolean show = topBar.getVisibility() != View.VISIBLE;
        topBar.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void setupKeyboardInput() {
        keyboardInput = new EditText(this);
        keyboardInput.setAlpha(0.01f);
        keyboardInput.setTextColor(Color.TRANSPARENT);
        keyboardInput.setBackgroundColor(Color.TRANSPARENT);
        keyboardInput.setCursorVisible(false);
        keyboardInput.setSingleLine(false);
        keyboardInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        keyboardInput.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN | EditorInfo.IME_ACTION_NONE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) keyboardInput.setShowSoftInputOnFocus(true);
        keyboardInput.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_TAB) { sendRemoteKey(9); return true; }
            if (keyCode == KeyEvent.KEYCODE_ESCAPE) { sendRemoteKey(27); return true; }
            return false;
        });
        keyboardInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable editable) {
                int composingStart = BaseInputConnection.getComposingSpanStart(editable);
                int composingEnd = BaseInputConnection.getComposingSpanEnd(editable);
                if (composingStart >= 0 && composingEnd >= 0 && composingStart != composingEnd) return;
                String current = editable.toString();
                int common = 0;
                while (common < lastKeyboardText.length() && common < current.length()
                        && lastKeyboardText.charAt(common) == current.charAt(common)) common++;
                int removed = lastKeyboardText.length() - common;
                for (int i = 0; i < removed; i++) sendRemoteKey(8);
                String inserted = current.substring(common);
                StringBuilder printable = new StringBuilder();
                for (int i = 0; i < inserted.length(); i++) {
                    char ch = inserted.charAt(i);
                    if (ch == '\n' || ch == '\r') {
                        if (printable.length() > 0) { sendRemoteText(printable.toString()); printable.setLength(0); }
                        sendRemoteKey(13);
                    } else printable.append(ch);
                }
                if (printable.length() > 0) sendRemoteText(printable.toString());
                lastKeyboardText = current;
            }
        });
        remoteFrame.addView(keyboardInput, new FrameLayout.LayoutParams(1, 1, Gravity.TOP | Gravity.START));
    }

    private void sendRemoteText(String text) {
        if (text == null || text.isEmpty()) return;
        runRemote("archRemoteSendText(" + JSONObject.quote(text) + ")");
    }

    private void sendRemoteKey(int code) {
        runRemote("archRemoteKey(" + code + ")");
    }

    private void toggleRemoteKeyboard() {
        if (keyboardInput == null) return;
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm == null) return;
        if (keyboardVisible) {
            imm.hideSoftInputFromWindow(keyboardInput.getWindowToken(), 0);
            keyboardInput.clearFocus();
            return;
        }
        lastKeyboardText = "";
        keyboardInput.setText("");
        keyboardInput.requestFocus();
        keyboardInput.postDelayed(() -> imm.showSoftInput(keyboardInput, InputMethodManager.SHOW_IMPLICIT), 80);
    }

    private void makeDraggable(View view) {
        final float[] down = new float[2];
        final int[] start = new int[2];
        final boolean[] moved = new boolean[1];
        final int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        view.setOnTouchListener((v, event) -> {
            FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) v.getLayoutParams();
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    down[0] = event.getRawX();
                    down[1] = event.getRawY();
                    start[0] = v.getLeft();
                    start[1] = v.getTop();
                    moved[0] = false;
                    v.setPressed(true);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = event.getRawX() - down[0];
                    float dy = event.getRawY() - down[1];
                    if (!moved[0] && Math.hypot(dx, dy) > slop) moved[0] = true;
                    if (moved[0]) {
                        params.gravity = Gravity.TOP | Gravity.START;
                        int maxX = Math.max(0, remoteFrame.getWidth() - v.getWidth());
                        int maxY = Math.max(0, remoteFrame.getHeight() - v.getHeight());
                        params.leftMargin = Math.max(0, Math.min(maxX, start[0] + (int) dx));
                        params.topMargin = Math.max(0, Math.min(maxY, start[1] + (int) dy));
                        v.setLayoutParams(params);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    v.setPressed(false);
                    if (!moved[0]) v.performClick();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    v.setPressed(false);
                    return true;
                default:
                    return true;
            }
        });
    }

    private void protectFloatingGesture(View view) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;
        view.addOnLayoutChangeListener((current, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (current.getWidth() > 0 && current.getHeight() > 0) {
                current.setSystemGestureExclusionRects(Collections.singletonList(
                        new Rect(0, 0, current.getWidth(), current.getHeight())));
            }
        });
    }

    private void buildConnectingOverlay() {
        connectingOverlay = new LinearLayout(this);
        connectingOverlay.setOrientation(LinearLayout.VERTICAL);
        connectingOverlay.setGravity(Gravity.CENTER);
        connectingOverlay.setPadding(dp(28), dp(24), dp(28), dp(24));
        connectingOverlay.setBackgroundColor(Color.rgb(7, 12, 16));
        ProgressBar spinner = new ProgressBar(this);
        spinner.setIndeterminate(true);
        spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(TEAL));
        connectingOverlay.addView(spinner, new LinearLayout.LayoutParams(dp(36), dp(36)));
        overlayTitle = text("正在连接桌面", 17, TEXT);
        overlayTitle.setTypeface(Typeface.DEFAULT_BOLD);
        overlayTitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(WRAP, WRAP);
        titleParams.topMargin = dp(18);
        connectingOverlay.addView(overlayTitle, titleParams);
        overlayDetail = text("正在建立安全直连，请稍候…", 12, MUTED);
        overlayDetail.setGravity(Gravity.CENTER);
        overlayDetail.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams detailParams = new LinearLayout.LayoutParams(WRAP, WRAP);
        detailParams.topMargin = dp(8);
        connectingOverlay.addView(overlayDetail, detailParams);
        overlayRetry = text("重新连接", 12, Color.rgb(5, 37, 34));
        overlayRetry.setTypeface(Typeface.DEFAULT_BOLD);
        overlayRetry.setGravity(Gravity.CENTER);
        overlayRetry.setClickable(true);
        overlayRetry.setFocusable(true);
        overlayRetry.setMinHeight(dp(44));
        overlayRetry.setPadding(dp(20), 0, dp(20), 0);
        overlayRetry.setBackground(bg(TEAL, 10, TEAL, 1));
        overlayRetry.setVisibility(View.GONE);
        LinearLayout.LayoutParams retryParams = new LinearLayout.LayoutParams(WRAP, dp(44));
        retryParams.topMargin = dp(18);
        connectingOverlay.addView(overlayRetry, retryParams);
        overlayRetry.setOnClickListener(v -> retryConnection());
    }

    private View buildActionDock() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(4), dp(4), dp(4), dp(4));
        panel.setBackgroundColor(Color.argb(228, 16, 24, 30));
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setGravity(Gravity.CENTER);
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setGravity(Gravity.CENTER);

        addCompactAction(row1, "桌面", () -> { filesSurface = false; pageTitle.setText(deviceName); runRemote("archRemoteDesktop()"); });
        addCompactAction(row1, "键盘", this::toggleRemoteKeyboard);
        addCompactAction(row1, "文字", this::showSendTextDialog);
        addCompactAction(row1, "组合键", this::showShortcutDialog);
        addCompactAction(row1, "剪贴板", () -> runRemote("archRemoteClipboard()"));
        if (filesCapability) addCompactAction(row1, "文件", () -> { filesSurface = true; pageTitle.setText("文件传输 · " + deviceName); runRemote("archRemoteFiles()"); });
        addCompactAction(row1, "收起", () -> setActionDockExpanded(false));
        addCompactAction(row2, "结束", this::finish);
        addCompactAction(row2, "竖屏", () -> setRemoteOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT));
        addCompactAction(row2, "横屏", () -> setRemoteOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
        addCompactAction(row2, "全屏", this::toggleImmersiveFullscreen);
        addCompactAction(row2, "缩小", () -> { viewportMode = "manual"; runRemote("archRemoteZoomOut()"); });
        addCompactAction(row2, "铺满", () -> setViewportMode("cover"));
        addCompactAction(row2, "适应", () -> setViewportMode("fit"));
        addCompactAction(row2, "放大", () -> { viewportMode = "manual"; runRemote("archRemoteZoomIn()"); });
        addCompactAction(row2, "更多", this::showMoreDialog);

        panel.addView(row1, new LinearLayout.LayoutParams(MATCH, dp(40)));
        panel.addView(row2, new LinearLayout.LayoutParams(MATCH, dp(40)));
        return panel;
    }

    private TextView addCompactAction(LinearLayout row, String label, Runnable action) {
        TextView button = text(label, 9, TEXT);
        button.setGravity(Gravity.CENTER);
        button.setSingleLine(true);
        button.setEllipsize(android.text.TextUtils.TruncateAt.END);
        button.setPadding(0, 0, 0, 0);
        button.setClickable(true);
        button.setFocusable(true);
        button.setBackground(bg(SURFACE_HI, 7, HAIRLINE, 1));
        button.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(36), 1f);
        params.setMargins(dp(2), dp(2), dp(2), dp(2));
        row.addView(button, params);
        return button;
    }

    private void setRemoteOrientation(int orientation) {
        normalOrientation = orientation;
        if (immersiveFullscreen) setImmersiveFullscreen(false);
        try { setRequestedOrientation(orientation); } catch (Exception ignored) { }
        scheduleViewportZoom(viewportMode);
    }

    private void setViewportMode(String mode) {
        viewportMode = "fit".equals(mode) ? "fit" : "cover";
        runRemote(viewportMode.equals("fit") ? "archRemoteZoomFit()" : "archRemoteZoomCover()");
    }

    private void toggleImmersiveFullscreen() {
        setImmersiveFullscreen(!immersiveFullscreen);
    }

    private void setImmersiveFullscreen(boolean enabled) {
        if (immersiveFullscreen == enabled) return;
        if (enabled) {
            normalOrientation = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE
                    ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
            viewportBeforeFullscreen = viewportMode;
            viewportMode = "cover";
        }
        immersiveFullscreen = enabled;
        if (topBar != null) topBar.setVisibility(View.GONE);
        if (enabled) setActionDockExpanded(false);
        if (fullscreenExit != null) fullscreenExit.setVisibility(enabled ? View.VISIBLE : View.GONE);
        if (enabled) {
            try { setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE); } catch (Exception ignored) { }
            hideSystemBars();
            scheduleViewportZoom(viewportMode);
        } else {
            showSystemBars();
            try { setRequestedOrientation(normalOrientation); } catch (Exception ignored) { }
            viewportMode = viewportBeforeFullscreen;
            scheduleViewportZoom(viewportMode);
        }
        if (layoutRoot != null) layoutRoot.requestApplyInsets();
    }

    private void hideSystemBars() {
        Window window = getWindow();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController controller = window.getDecorView().getWindowInsetsController();
            if (controller != null) {
                controller.hide(WindowInsets.Type.systemBars());
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    private void showSystemBars() {
        Window window = getWindow();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController controller = window.getDecorView().getWindowInsetsController();
            if (controller != null) controller.show(WindowInsets.Type.systemBars());
        } else {
            window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    private void scheduleViewportZoom(String mode) {
        if (webView == null || !connected) return;
        final String safeMode = "fit".equals(mode) ? "fit" : ("manual".equals(mode) ? "manual" : "cover");
        handler.postDelayed(() -> webView.evaluateJavascript(
                "(function(){try{if(typeof archRemoteViewportChanged==='function')archRemoteViewportChanged('" + safeMode + "');}catch(e){}})()", null), 220);
        handler.postDelayed(this::correctRemoteViewport, 650);
    }

    private void logRemoteViewportMetrics() {
        if (!BuildConfig.DEBUG || webView == null) return;
        webView.evaluateJavascript("JSON.stringify(archRemoteLayoutInfo())", value -> Log.d("ARCHRemoteViewport", String.valueOf(value)));
    }

    private void correctRemoteViewport() {
        if (webView == null || !connected || isFinishing() || isDestroyed() || !"cover".equals(viewportMode)) return;
        String script = "(function(){try{" +
                "var i=archRemoteLayoutInfo();" +
                "if(i.viewportMode!=='cover')return 'manual';" +
                "var needH=i.parentHeight<Math.ceil(i.viewportHeight*0.97)||i.deskHeight<Math.ceil(i.viewportHeight*0.97);" +
                "var needW=i.parentWidth<Math.ceil(i.viewportWidth*0.97)||i.deskWidth<Math.ceil(i.viewportWidth*0.97);" +
                "if(needH||needW){archRemoteZoomCover();return 'retry';}return 'ok';" +
                "}catch(e){return 'error';}})()";
        webView.evaluateJavascript(script, value -> {
            if (value != null && value.contains("retry") && webView != null && connected) {
                handler.postDelayed(() -> {
                    if (webView != null && connected) webView.evaluateJavascript("archRemoteZoomCover()", null);
                }, 350);
            }
        });
    }

    private void addAction(LinearLayout dock, String label, Runnable action) {
        TextView button = text(label, 10, TEXT);
        button.setGravity(Gravity.CENTER);
        button.setClickable(true);
        button.setFocusable(true);
        button.setMinHeight(dp(44));
        button.setBackground(bg(SURFACE_HI, 9, HAIRLINE, 1));
        button.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(60), dp(44));
        params.rightMargin = dp(6);
        dock.addView(button, params);
    }

    private void configureWebView(WebView view) {
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG);
        WebSettings settings = view.getSettings();
        // The first pass only acquires the one-time session cookie. JavaScript
        // is enabled after the App installs its same-origin handshake marker.
        settings.setJavaScriptEnabled(false);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setSafeBrowsingEnabled(true);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setUserAgentString(settings.getUserAgentString() + " ARCHRemote/" + BuildConfig.VERSION_NAME);
        view.setOnTouchListener((current, event) -> {
            if (event.getPointerCount() >= 2) viewportMode = "manual";
            return false;
        });
        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(view, false);
        view.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView current, WebResourceRequest request) {
                return !isAllowedUrl(request.getUrl());
            }
            @Override public boolean shouldOverrideUrlLoading(WebView current, String url) {
                return !isAllowedUrl(Uri.parse(url));
            }
            @Override public void onPageFinished(WebView current, String url) {
                super.onPageFinished(current, url);
                handlePageReady(url);
            }
            @Override public void onReceivedError(WebView current, WebResourceRequest request, WebResourceError error) {
                super.onReceivedError(current, request, error);
                if (request.isForMainFrame()) {
                    pageReadyForPolling = false;
                    recoveringSession = false;
                    showConnectionFailure("无法加载远程桌面，请检查网络后重试。");
                }
            }
            @Override public void onReceivedHttpError(WebView current, WebResourceRequest request, WebResourceResponse response) {
                super.onReceivedHttpError(current, request, response);
                if (request == null || !request.isForMainFrame()) return;
                pageReadyForPolling = false;
                recoveringSession = false;
                int status = response == null ? 0 : response.getStatusCode();
                String detail = status == 429 ? "请求过于频繁，请稍后点击重试。" : "服务器拒绝了远程会话（HTTP " + status + "），请重新发起连接。";
                showConnectionFailure(detail);
            }
            @Override public boolean onRenderProcessGone(WebView current, RenderProcessGoneDetail detail) {
                pageReadyForPolling = false;
                recoveringSession = false;
                connected = false;
                if (webView != null) {
                    try { webView.stopLoading(); } catch (Exception ignored) { }
                    try { webView.destroy(); } catch (Exception ignored) { }
                    webView = null;
                }
                recreateWebView();
                if (!deviceId.isEmpty()) {
                    showConnectionFailure("远程页面组件异常退出，正在自动恢复…");
                    recoverWithNewSession();
                } else {
                    showConnectionFailure("远程页面组件异常退出，请返回后重新发起协助。");
                }
                return true;
            }
        });
        view.setWebChromeClient(new WebChromeClient() {
            @Override public void onPermissionRequest(android.webkit.PermissionRequest request) { request.deny(); }

            @Override public boolean onShowFileChooser(WebView current, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (fileChooserCallback != null) fileChooserCallback.onReceiveValue(null);
                fileChooserCallback = callback;
                Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                picker.addCategory(Intent.CATEGORY_OPENABLE);
                picker.setType("*/*");
                String[] accepted = params == null ? null : params.getAcceptTypes();
                if (accepted != null && accepted.length > 0 && accepted[0] != null && !accepted[0].trim().isEmpty()) {
                    picker.putExtra(Intent.EXTRA_MIME_TYPES, accepted);
                }
                if (params != null && params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) {
                    picker.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                }
                try {
                    startActivityForResult(Intent.createChooser(picker, "选择要传输的文件"), REQUEST_REMOTE_FILE);
                    return true;
                } catch (Exception error) {
                    fileChooserCallback = null;
                    Toast.makeText(RemoteDesktopActivity.this, "无法打开文件选择器", Toast.LENGTH_LONG).show();
                    return false;
                }
            }
        });
        view.addJavascriptInterface(blobDownloadBridge, "archDownloadBridge");
        view.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) -> {
            Uri parsed = Uri.parse(url == null ? "" : url);
            boolean allowed = "blob".equalsIgnoreCase(parsed.getScheme()) || isAllowedUrl(parsed);
            if (!allowed) {
                Toast.makeText(RemoteDesktopActivity.this, "已阻止不受信任的下载地址", Toast.LENGTH_LONG).show();
                return;
            }
            String name = downloadFileName(contentDisposition, parsed);
            if (webView != null) {
                String authorization = blobDownloadBridge == null ? "" : blobDownloadBridge.prepare();
                if (authorization.isEmpty()) {
                    Toast.makeText(RemoteDesktopActivity.this, "已有文件正在下载，请稍候再试", Toast.LENGTH_LONG).show();
                    return;
                }
                String script = "(async()=>{const n=" + JSONObject.quote(name) + ",m=" + JSONObject.quote(mimeType == null ? "" : mimeType)
                        + ",a=" + JSONObject.quote(authorization) + ",u=" + JSONObject.quote(url) + ";"
                        + "if(!window.archDownloadBridge||!window.archDownloadBridge.begin(n,m,a)){window.archDownloadBridge&&window.archDownloadBridge.fail();return;}"
                        + "try{const r=await fetch(u,{credentials:'include'});if(!r.ok)throw new Error('http');const rd=r.body.getReader();"
                        + "while(true){const x=await rd.read();if(x.done)break;let s='';for(let i=0;i<x.value.length;i+=16384){s+=String.fromCharCode.apply(null,x.value.subarray(i,i+16384));}"
                        + "if(!window.archDownloadBridge.writeBase64(btoa(s)))throw new Error('write');}window.archDownloadBridge.finish();}"
                        + "catch(e){window.archDownloadBridge.fail();}})();";
                webView.evaluateJavascript(script, null);
            }
        });
    }

    private String downloadFileName(String contentDisposition, Uri uri) {
        if (contentDisposition != null) {
            java.util.regex.Matcher encoded = java.util.regex.Pattern.compile("filename\\*=UTF-8''([^;]+)", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(contentDisposition);
            if (encoded.find()) { try { return Uri.decode(encoded.group(1)).replaceAll("[\\/:*?\"<>|]", "_"); } catch (Exception ignored) { } }
            java.util.regex.Matcher plain = java.util.regex.Pattern.compile("filename=\"?([^\";]+)", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(contentDisposition);
            if (plain.find()) return plain.group(1).replaceAll("[\\/:*?\"<>|]", "_");
        }
        String last = uri == null ? null : uri.getLastPathSegment();
        if (last == null || last.trim().isEmpty()) last = "remote-file-" + System.currentTimeMillis();
        return Uri.decode(last).replaceAll("[\\/:*?\"<>|]", "_");
    }

    private void handlePageReady(String url) {
        if (url == null) return;
        WebSettings settings = webView.getSettings();
        if (!handshakeSent) {
            handshakeSent = true;
            settings.setJavaScriptEnabled(true);
            String target = url.replace("arch_remote=0", "arch_remote=1");
            String script = "sessionStorage.setItem(" + JSONObject.quote(HANDSHAKE_KEY) + "," + JSONObject.quote(handshake) + ");";
            webView.evaluateJavascript(script, ignored -> webView.loadUrl(target));
            return;
        }
        if (url.contains("arch_remote=1") || url.contains("arch_remote=2")) {
            settings.setJavaScriptEnabled(true);
            pageReadyForPolling = true;
            if (active) startConnectionPolling();
        }
    }

    private void startConnectionPolling() {
        if (!pageReadyForPolling) return;
        pollTicks = 0;
        final long generation = ++pollGeneration;
        handler.removeCallbacksAndMessages(null);
        pollConnection(generation);
    }

    private void pollConnection(long generation) {
        if (!active || generation != pollGeneration || isFinishing() || isDestroyed() || webView == null) return;
        pollTicks++;
        webView.evaluateJavascript("(window.archRemoteStatus ? window.archRemoteStatus().state : -1)", value -> {
            if (!active || generation != pollGeneration || isFinishing() || isDestroyed() || webView == null) return;
            int state = parseState(value);
            if (state == 3) {
                connected = true;
                connectionMisses = 0;
                connectionFailed = false;
                hasConnectedOnce = true;
                connectionLabel.setText(filesSurface ? "文件通道已连接" : "已连接");
                connectionLabel.setTextColor(MUTED);
                pageTitle.setText(filesSurface ? "文件传输 · " + deviceName : deviceName);
                connectingOverlay.setVisibility(View.GONE);
                correctRemoteViewport();
                logRemoteViewportMetrics();
                if (pollTicks > 0 && pollTicks % 150 == 0 && !sessionId.isEmpty()) {
                    final String currentSession = sessionId;
                    io.execute(() -> {
                        ArchApi api = new ArchApi(getApplicationContext());
                        try { api.extendRemoteSession(currentSession); } catch (Exception ignored) { } finally { api.dispose(); }
                    });
                }
            } else if (connected && hasConnectedOnce) {
                connectionMisses++;
                if (connectionMisses >= 3) {
                    connectionMisses = 0;
                    connected = false;
                    connectionLabel.setText("连接中断，正在自动恢复");
                    connectionLabel.setTextColor(DANGER);
                    recoverWithNewSession();
                    return;
                }
                connectionLabel.setText("连接中断，正在恢复");
                connectionLabel.setTextColor(MUTED);
            } else if (!connectionFailed) {
                if (pollTicks < 80) {
                    connectingOverlay.setVisibility(View.VISIBLE);
                    connectionLabel.setText(state == 1 || state == 2 ? "正在连接" : "正在准备远程桌面");
                } else if (!connected) {
                    showConnectionFailure("电脑未在预期时间内响应。请确认电脑在线且远程组件正常运行。");
                }
            }
            handler.postDelayed(() -> pollConnection(generation), connected ? 2000 : 750);
        });
    }

    private int parseState(String value) {
        if (value == null) return -1;
        try { return Integer.parseInt(value.replace("\"", "").trim()); }
        catch (Exception ignored) { return -1; }
    }

    private void showConnectionFailure(String detail) {
        if (connected || connectionFailed || isFinishing() || isDestroyed()) return;
        connectionFailed = true;
        connectionLabel.setText("连接失败");
        connectionLabel.setTextColor(DANGER);
        overlayTitle.setText("远程桌面连接失败");
        overlayTitle.setTextColor(DANGER);
        overlayDetail.setText(detail);
        overlayRetry.setVisibility(View.VISIBLE);
        connectingOverlay.setVisibility(View.VISIBLE);
    }

    private void retryConnection() {
        connectionFailed = false;
        connected = false;
        pollTicks = 0;
        connectionLabel.setText("正在重新连接");
        connectionLabel.setTextColor(MUTED);
        overlayTitle.setText("正在重新连接桌面");
        overlayTitle.setTextColor(TEXT);
        overlayDetail.setText("正在建立安全直连，请稍候…");
        overlayRetry.setVisibility(View.GONE);
        connectingOverlay.setVisibility(View.VISIBLE);
        if (!deviceId.isEmpty()) {
            recoverWithNewSession();
            return;
        }
        String script = "sessionStorage.setItem(" + JSONObject.quote(HANDSHAKE_KEY) + "," + JSONObject.quote(handshake) + ");";
        webView.evaluateJavascript(script, ignored -> {
            String current = webView.getUrl();
            if (current == null || (!current.contains("arch_remote=1") && !current.contains("arch_remote=2"))) {
                showConnectionFailure("远程会话已经结束，请返回设备页面重新打开。");
                return;
            }
            webView.loadUrl(current);
            startConnectionPolling();
        });
    }

    private void runRemote(String script) {
        if (webView == null || !connected) {
            Toast.makeText(this, "远程桌面尚未连接", Toast.LENGTH_SHORT).show();
            return;
        }
        webView.evaluateJavascript("(function(){try{" + script + "}catch(e){}})()", null);
    }

    private void showSendTextDialog() {
        if (!connected) {
            Toast.makeText(this, "远程桌面尚未连接", Toast.LENGTH_SHORT).show();
            return;
        }
        EditText input = new EditText(this);
        input.setHint("输入要发送到电脑的文字");
        input.setTextColor(TEXT);
        input.setHintTextColor(MUTED);
        input.setTextSize(14);
        input.setMinLines(3);
        input.setMaxLines(8);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        input.setBackground(bg(Color.rgb(10, 17, 21), 10, HAIRLINE, 1));
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(20), dp(8), dp(20), 0);
        wrap.addView(input, new FrameLayout.LayoutParams(MATCH, WRAP));
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("向远程电脑输入文字")
                .setView(wrap)
                .setNegativeButton("取消", null)
                .setPositiveButton("发送", null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String value = input.getText().toString();
            if (value.isEmpty()) return;
            String script = "archRemoteSendText(" + JSONObject.quote(value) + ")";
            runRemote(script);
            dialog.dismiss();
        }));
        dialog.show();
    }

    private void showShortcutDialog() {
        if (!connected) {
            Toast.makeText(this, "远程桌面尚未连接", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] items = {
                "Ctrl + Alt + Del", "Alt + Tab", "Windows 键", "Windows + R", "Alt + F4",
                "Windows + L", "Ctrl + W", "Shift + Windows + M", "Windows + 左", "Windows + 右", "Esc"
        };
        new AlertDialog.Builder(this)
                .setTitle("组合键")
                .setItems(items, (dialog, which) -> {
                    switch (which) {
                        case 0: runRemote("archRemoteCtrlAltDel()"); break;
                        case 1: runRemote("archRemoteShortcut(131081)"); break;
                        case 2: runRemote("archRemoteShortcut(1048576)"); break;
                        case 3: runRemote("archRemoteShortcut(1048658)"); break;
                        case 4: runRemote("archRemoteShortcut(131187)"); break;
                        case 5: runRemote("archRemoteShortcut(1048652)"); break;
                        case 6: runRemote("archRemoteShortcut(524375)"); break;
                        case 7: runRemote("archRemoteShortcut(1114189)"); break;
                        case 8: runRemote("archRemoteShortcut(1048613)"); break;
                        case 9: runRemote("archRemoteShortcut(1048615)"); break;
                        default: runRemote("archRemoteEscape()"); break;
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showMoreDialog() {
        if (!connected) {
            Toast.makeText(this, "远程桌面尚未连接", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] items = {"刷新桌面", "切换鼠标和键盘控制", "任务管理", "画质设置", "多显示器"};
        new AlertDialog.Builder(this)
                .setTitle("更多功能")
                .setItems(items, (dialog, which) -> {
                    switch (which) {
                        case 0: runRemote("archRemoteRefresh()"); break;
                        case 1: runRemote("archRemoteToggleInput()"); break;
                        case 2: runRemote("archRemoteTools()"); break;
                        case 3: runRemote("archRemoteSettings()"); break;
                        default: showMonitorDialog(); break;
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void showMonitorDialog() {
        webView.evaluateJavascript("(window.archRemoteMonitorInfo ? window.archRemoteMonitorInfo() : null)", value -> {
            JSONObject payload = parseJsonObjectResult(value);
            JSONArray displays = payload == null ? null : payload.optJSONArray("displays");
            if (displays == null || displays.length() <= 0) {
                Toast.makeText(this, "当前电脑没有检测到可选显示器", Toast.LENGTH_SHORT).show();
                return;
            }
            String[] items = new String[displays.length()];
            int[] ids = new int[displays.length()];
            for (int i = 0; i < displays.length(); i++) {
                JSONObject display = displays.optJSONObject(i);
                if (display == null) {
                    items[i] = "显示器 " + (i + 1);
                    ids[i] = i;
                    continue;
                }
                items[i] = display.optString("label", "显示器 " + (i + 1));
                ids[i] = display.optInt("id", i);
            }
            new AlertDialog.Builder(this)
                    .setTitle("选择显示器")
                    .setItems(items, (dialog, which) -> {
                        int id = ids[Math.max(0, Math.min(ids.length - 1, which))];
                        Toast.makeText(this, "正在切换显示器并适配画面比例…", Toast.LENGTH_SHORT).show();
                        viewportMode = "fit";
                        runRemote("archRemoteMonitorSelect(" + id + ")");
                        handler.postDelayed(() -> webView.evaluateJavascript("(window.archRemoteMonitorInfo ? window.archRemoteMonitorInfo() : null)", result -> {
                            JSONObject resultPayload = parseJsonObjectResult(result);
                            JSONArray updatedDisplays = resultPayload == null ? null : resultPayload.optJSONArray("displays");
                            if (updatedDisplays == null) return;
                            for (int i = 0; i < updatedDisplays.length(); i++) {
                                JSONObject display = updatedDisplays.optJSONObject(i);
                                if (display != null && display.optBoolean("selected", false)) {
                                    Toast.makeText(this, "已切换：" + display.optString("label", "显示器"), Toast.LENGTH_SHORT).show();
                                    break;
                                }
                            }
                        }), 1100);
                    })
                    .setNegativeButton("取消", null)
                    .show();
        });
    }

    private JSONObject parseJsonObjectResult(String value) {
        if (value == null || value.isEmpty() || "null".equals(value.trim())) return null;
        String text = value.trim();
        try {
            if (text.startsWith("\"")) {
                JSONArray wrapper = new JSONArray("[" + text + "]");
                text = wrapper.getString(0);
            }
            return new JSONObject(text);
        } catch (Exception ignored) {
            return null;
        }
    }

    private boolean isAllowedUrl(Uri uri) {
        return uri != null && "https".equalsIgnoreCase(uri.getScheme()) && REMOTE_HOST.equalsIgnoreCase(uri.getHost());
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_REMOTE_FILE) return;
        Uri[] result = null;
        if (resultCode == RESULT_OK && data != null) {
            if (data.getClipData() != null) {
                int count = data.getClipData().getItemCount();
                result = new Uri[count];
                for (int i = 0; i < count; i++) result[i] = data.getClipData().getItemAt(i).getUri();
            } else if (data.getData() != null) {
                result = new Uri[]{data.getData()};
            }
        }
        if (fileChooserCallback != null) {
            fileChooserCallback.onReceiveValue(result);
            fileChooserCallback = null;
        }
    }

    private void recreateWebView() {
        if (remoteFrame == null) return;
        if (webView != null) {
            try { remoteFrame.removeView(webView); } catch (Exception ignored) { }
            try { webView.destroy(); } catch (Exception ignored) { }
            webView = null;
        }
        WebView replacement = new WebView(this);
        configureWebView(replacement);
        webView = replacement;
        remoteFrame.addView(replacement, 0, new FrameLayout.LayoutParams(MATCH, MATCH));
        pageReadyForPolling = false;
        handshakeSent = false;
    }

    private void recoverWithNewSession() {
        if (recoveringSession || closing || isFinishing() || isDestroyed()) return;
        if (deviceId.isEmpty()) {
            showConnectionFailure("远程会话已中断，请返回设备列表后重新连接。");
            return;
        }
        recoveringSession = true;
        connected = false;
        connectionFailed = false;
        connectionMisses = 0;
        pollGeneration++;
        handler.removeCallbacksAndMessages(null);
        overlayRetry.setVisibility(View.GONE);
        overlayTitle.setText("正在恢复远程桌面");
        overlayTitle.setTextColor(TEXT);
        overlayDetail.setText("连接已中断，正在重新建立安全会话…");
        connectingOverlay.setVisibility(View.VISIBLE);
        final String previousSessionId = sessionId;
        io.execute(() -> {
            ArchApi api = new ArchApi(getApplicationContext());
            try {
                ArchApi.Result result = api.createRemoteSession(deviceId, allowFiles, false, filesSurface ? "files" : "desktop");
                if (!result.ok()) throw new IllegalStateException(result.errorMessage);
                JSONObject json = result.json == null ? new JSONObject() : result.json;
                String url = json.optString("url", "");
                String nextSessionId = json.optString("sessionId", "");
                if (url.isEmpty() || nextSessionId.isEmpty()) throw new IllegalStateException("远程会话恢复失败");
                if (!previousSessionId.isEmpty()) { try { api.closeRemoteSession(previousSessionId); } catch (Exception ignored) { } }
                JSONArray capabilities = json.optJSONArray("capabilities");
                boolean recoveredFilesCapability = false;
                if (capabilities != null) for (int i = 0; i < capabilities.length(); i++) {
                    if ("files".equalsIgnoreCase(capabilities.optString(i))) recoveredFilesCapability = true;
                }
                if (isFinishing() || isDestroyed()) {
                    try { api.closeRemoteSession(nextSessionId); } catch (Exception ignored) { }
                    return;
                }
                final boolean nextFilesCapability = recoveredFilesCapability;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || webView == null) return;
                    filesCapability = nextFilesCapability;
                    sessionId = nextSessionId;
                    handshake = randomToken();
                    handshakeSent = false;
                    pageReadyForPolling = false;
                    pollTicks = 0;
                    connected = false;
                    connectionFailed = false;
                    hasConnectedOnce = false;
                    recoveringSession = false;
                    overlayTitle.setText("正在恢复远程桌面");
                    overlayTitle.setTextColor(TEXT);
                    overlayDetail.setText("正在重新建立安全连接，请稍候…");
                    overlayRetry.setVisibility(View.GONE);
                    connectingOverlay.setVisibility(View.VISIBLE);
                    try {
                        CookieManager cookies = CookieManager.getInstance();
                        cookies.removeAllCookies(done -> {
                            cookies.flush();
                            runOnUiThread(() -> { if (webView != null && !isFinishing() && !isDestroyed()) webView.loadUrl(url); });
                        });
                    } catch (Exception ignored) { webView.loadUrl(url); }
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    recoveringSession = false;
                    overlayTitle.setText("远程桌面连接已中断");
                    overlayTitle.setTextColor(DANGER);
                    overlayDetail.setText("暂时无法恢复连接，请点击重试或返回设备列表重新连接。");
                    overlayRetry.setVisibility(View.VISIBLE);
                    connectingOverlay.setVisibility(View.VISIBLE);
                });
            } finally {
                api.dispose();
            }
        });
    }

    private void checkConnectionAfterResume() {
        if (!active || closing || recoveringSession || webView == null) return;
        webView.evaluateJavascript("(window.archRemoteStatus && archRemoteStatus().state===3)?'1':'0'", value -> {
            if (!active || closing || recoveringSession) return;
            if (value != null && value.contains("1")) {
                connected = true;
                connectionMisses = 0;
                hasConnectedOnce = true;
                connectionLabel.setText(filesSurface ? "文件通道已连接" : "已连接");
                connectionLabel.setTextColor(MUTED);
                connectingOverlay.setVisibility(View.GONE);
                startConnectionPolling();
                return;
            }
            resumeConnectionChecks++;
            if (resumeConnectionChecks < 6) {
                handler.postDelayed(this::checkConnectionAfterResume, 1500);
            } else {
                recoverWithNewSession();
            }
        });
    }

    @Override protected void onStart() {
        super.onStart();
        active = true;
        if (pageReadyForPolling && webView != null) startConnectionPolling();
    }

    @Override protected void onStop() {
        active = false;
        if (hasConnectedOnce && !closing) backgroundedAt = SystemClock.elapsedRealtime();
        pollGeneration++;
        handler.removeCallbacksAndMessages(null);
        // Keep the remote WebView alive while the screen is locked. Pausing it
        // freezes MeshCentral's websocket and leaves the page stuck on reconnect.
        super.onStop();
    }

    @Override protected void onResume() {
        super.onResume();
        if (webView != null) {
            webView.onResume();
            webView.resumeTimers();
        }
        if (hasConnectedOnce && backgroundedAt > 0 && !recoveringSession && !closing) {
            backgroundedAt = 0;
            resumeConnectionChecks = 0;
            connectionLabel.setText("正在恢复连接");
            connectionLabel.setTextColor(MUTED);
            handler.postDelayed(this::checkConnectionAfterResume, 900);
        }
    }

    @Override public void onBackPressed() {
        if (keyboardVisible || (keyboardInput != null && keyboardInput.hasFocus())) {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(keyboardInput.getWindowToken(), 0);
            keyboardInput.clearFocus();
            return;
        }
        if (actionDockExpanded) { setActionDockExpanded(false); return; }
        if (immersiveFullscreen) { setImmersiveFullscreen(false); return; }
        finish();
    }

    @Override public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (!immersiveFullscreen) {
            normalOrientation = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
                    ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
        }
        scheduleViewportZoom(viewportMode);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && immersiveFullscreen) hideSystemBars();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (fileChooserCallback != null) {
            fileChooserCallback.onReceiveValue(null);
            fileChooserCallback = null;
        }
        if (blobDownloadBridge != null) blobDownloadBridge.cancel();
        if (!closing) {
            closing = true;
            String id = sessionId;
            io.execute(() -> {
                ArchApi api = new ArchApi(getApplicationContext());
                try { api.closeRemoteSession(id); } catch (Exception ignored) { } finally { api.dispose(); }
            });
        }
        io.shutdown();
        if (webView != null) {
            try { webView.evaluateJavascript("(window.archRemoteDisconnect ? archRemoteDisconnect() : 0)", null); } catch (Exception ignored) { }
            webView.stopLoading();
            webView.loadUrl("about:blank");
            webView.clearHistory();
            webView.destroy();
            webView = null;
        }
        try {
            CookieManager cookies = CookieManager.getInstance();
            cookies.removeAllCookies(value -> cookies.flush());
            WebStorage.getInstance().deleteAllData();
        } catch (Exception ignored) { }
        super.onDestroy();
    }

    private String randomToken() {
        byte[] bytes = new byte[24];
        random.nextBytes(bytes);
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) out.append(String.format(Locale.ROOT, "%02x", value));
        return out.toString();
    }

    private TextView text(String value, int sp, int color) {
        TextView view = new TextView(this);
        view.setText(value == null ? "" : value);
        view.setTextSize(sp);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        return view;
    }

    private GradientDrawable bg(int fill, int radiusDp, int stroke, int strokeDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        if (radiusDp > 0) drawable.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) drawable.setStroke(dp(strokeDp), stroke);
        return drawable;
    }

    private static String clean(String value, int max) {
        if (value == null) return "";
        String cleaned = value.replace('\r', ' ').replace('\n', ' ').trim();
        return cleaned.length() <= max ? cleaned : cleaned.substring(0, max);
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
