package cn.arch.remote;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

public final class AndroidRemoteViewerActivity extends Activity {
    private static final String ALLOWED_HOST = "mlcia.cn";
    private WebView webView;
    private ArchApi api;
    private String sessionId = "";
    private boolean closed;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(true);
        sessionId = getIntent() == null ? "" : getIntent().getStringExtra("sessionId");
        String url = getIntent() == null ? "" : getIntent().getStringExtra("url");
        if (!isAllowed(url) || sessionId == null || !sessionId.matches("ars_[a-f0-9]{24}")) {
            finish();
            return;
        }
        api = new ArchApi(this);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(8, 16, 21));
        applyInsets(root);
        webView = new WebView(this);
        configure(webView);
        root.addView(webView, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);
        webView.loadUrl(url);
    }

    private void configure(WebView view) {
        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setSafeBrowsingEnabled(true);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        view.setBackgroundColor(Color.rgb(2, 7, 10));
        view.setOverScrollMode(View.OVER_SCROLL_NEVER);
        view.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView target, WebResourceRequest request) {
                return !isAllowed(request.getUrl().toString());
            }
            @Override public boolean shouldOverrideUrlLoading(WebView target, String url) {
                return !isAllowed(url);
            }
        });
        view.setWebChromeClient(new WebChromeClient());
    }

    private void applyInsets(View root) {
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            } else {
                view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController controller = getWindow().getDecorView().getWindowInsetsController();
            if (controller != null) controller.setSystemBarsAppearance(0,
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        }
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
    }

    private boolean isAllowed(String value) {
        if (value == null) return false;
        Uri uri = Uri.parse(value);
        return "https".equalsIgnoreCase(uri.getScheme()) && ALLOWED_HOST.equalsIgnoreCase(uri.getHost());
    }

    private void closeSession() {
        if (closed) return;
        closed = true;
        String id = sessionId;
        new Thread(() -> { try { api.closeAndroidRemote(id); } catch (Exception ignored) { } finally { api.dispose(); } }, "arch-android-close").start();
    }

    @Override public void onBackPressed() {
        closeSession();
        super.onBackPressed();
    }

    @Override protected void onDestroy() {
        closeSession();
        if (webView != null) {
            try { webView.stopLoading(); } catch (Exception ignored) { }
            webView.loadUrl("about:blank");
            webView.clearHistory();
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
