package cn.arch.remote;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Native Codex workspace browser. It presents projects and the existing local
 * Codex conversations; selecting a row continues that same Codex thread.
 */
public final class CodexActivity extends Activity {
    private static final int BG = Color.rgb(8, 13, 17);
    private static final int SURFACE = Color.rgb(16, 24, 30);
    private static final int SURFACE_HI = Color.rgb(24, 36, 43);
    private static final int HAIRLINE = Color.rgb(34, 52, 60);
    private static final int TEAL = Color.rgb(45, 212, 191);
    private static final int TEXT = Color.rgb(236, 244, 246);
    private static final int MUTED = Color.rgb(165, 183, 189);
    private static final int SUBTLE = Color.rgb(114, 135, 143);
    private static final int DANGER = Color.rgb(255, 115, 115);
    private static final int WARNING = Color.rgb(231, 182, 90);
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final List<JSONObject> projects = new ArrayList<>();
    private final List<JSONObject> threads = new ArrayList<>();
    private ArchApi api;
    private String deviceId = "";
    private String deviceName = "这台电脑";
    private String selectedProjectId = "";
    private String searchText = "";
    private LinearLayout projectBar;
    private LinearLayout listBox;
    private TextView statusLabel;
    private TextView archiveToggle;
    private ProgressBar progress;
    private boolean loading;
    private boolean archivedOnly;
    private boolean operationInFlight;
    private boolean threadRefreshInFlight;
    private Handler threadRefreshHandler;
    private Runnable threadRefreshRunnable;
    private String threadSignature = "";

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(true);
        Intent intent = getIntent();
        deviceId = intent == null ? "" : clean(intent.getStringExtra("deviceId"), 128);
        deviceName = intent == null ? "" : clean(intent.getStringExtra("deviceName"), 120);
        if (deviceName.isEmpty()) deviceName = "这台电脑";
        if (!deviceId.matches("[A-Za-z0-9_-]{1,128}")) {
            Toast.makeText(this, "设备参数无效", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        api = new ArchApi(getApplicationContext());
        threadRefreshHandler = new Handler(Looper.getMainLooper());
        LinearLayout root = buildContent();
        setContentView(root);
        configureWindow();
        applyInsets(root);
        root.requestApplyInsets();
        loadWorkspace();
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                left = safe.left; top = safe.top; right = safe.right; bottom = safe.bottom;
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
            target.setPadding(left, top, right, bottom);
            return insets;
        });
    }

    private LinearLayout buildContent() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(10), 0, dp(10), 0);
        header.setBackgroundColor(SURFACE);

        TextView back = text("返回", 12, TEXT);
        back.setGravity(Gravity.CENTER);
        back.setClickable(true);
        back.setFocusable(true);
        back.setMinHeight(dp(48));
        back.setOnClickListener(v -> finish());
        header.addView(back, new LinearLayout.LayoutParams(dp(64), dp(60)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("AI 对话", 20, TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titles.addView(title, new LinearLayout.LayoutParams(MATCH, WRAP));
        TextView subtitle = text("全部设备 · 项目与共享会话", 10, MUTED);
        subtitle.setSingleLine(true);
        subtitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titles.addView(subtitle, new LinearLayout.LayoutParams(MATCH, WRAP));
        header.addView(titles, new LinearLayout.LayoutParams(0, WRAP, 1f));

        TextView reload = text("刷新", 11, TEAL);
        reload.setGravity(Gravity.CENTER);
        reload.setClickable(true);
        reload.setFocusable(true);
        reload.setMinHeight(dp(48));
        reload.setOnClickListener(v -> loadWorkspace());
        header.addView(reload, new LinearLayout.LayoutParams(dp(64), dp(52)));
        root.addView(header, new LinearLayout.LayoutParams(MATCH, WRAP));

        EditText search = new EditText(this);
        search.setSingleLine(true);
        search.setHint("搜索会话或项目");
        search.setHintTextColor(SUBTLE);
        search.setTextColor(TEXT);
        search.setTextSize(14);
        search.setPadding(dp(14), 0, dp(14), 0);
        search.setBackground(bg(Color.rgb(10, 17, 21), 10, HAIRLINE, 1));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                searchText = s == null ? "" : s.toString().trim().toLowerCase(Locale.ROOT);
                renderThreads();
            }
            @Override public void afterTextChanged(Editable s) { }
        });
        LinearLayout searchWrap = new LinearLayout(this);
        searchWrap.setPadding(dp(14), dp(12), dp(14), dp(8));
        searchWrap.addView(search, new LinearLayout.LayoutParams(MATCH, dp(48)));
        root.addView(searchWrap, new LinearLayout.LayoutParams(MATCH, WRAP));

        HorizontalScrollView projectScroll = new HorizontalScrollView(this);
        projectScroll.setHorizontalScrollBarEnabled(false);
        projectScroll.setFillViewport(false);
        projectBar = new LinearLayout(this);
        projectBar.setOrientation(LinearLayout.HORIZONTAL);
        projectBar.setPadding(dp(14), dp(2), dp(14), dp(8));
        projectScroll.addView(projectBar, new HorizontalScrollView.LayoutParams(WRAP, WRAP));
        root.addView(projectScroll, new LinearLayout.LayoutParams(MATCH, WRAP));

        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        statusRow.setPadding(dp(16), 0, dp(16), dp(4));
        statusLabel = text("正在连接 AI 工作台…", 10, SUBTLE);
        statusLabel.setSingleLine(true);
        statusLabel.setEllipsize(android.text.TextUtils.TruncateAt.END);
        statusRow.addView(statusLabel, new LinearLayout.LayoutParams(0, WRAP, 1f));
        archiveToggle = text("已归档", 10, MUTED);
        archiveToggle.setGravity(Gravity.CENTER);
        archiveToggle.setClickable(true);
        archiveToggle.setFocusable(true);
        archiveToggle.setMinHeight(dp(34));
        archiveToggle.setPadding(dp(11), 0, dp(11), 0);
        archiveToggle.setOnClickListener(v -> {
            if (loading || operationInFlight) return;
            archivedOnly = !archivedOnly;
            if (archivedOnly) selectedProjectId = "";
            updateArchiveToggle();
            renderProjects();
            renderThreads();
        });
        LinearLayout.LayoutParams archiveParams = new LinearLayout.LayoutParams(WRAP, dp(34));
        archiveParams.leftMargin = dp(8);
        statusRow.addView(archiveToggle, archiveParams);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        progress.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(TEAL));
        progress.setVisibility(View.GONE);
        statusRow.addView(progress, new LinearLayout.LayoutParams(dp(20), dp(20)));
        root.addView(statusRow, new LinearLayout.LayoutParams(MATCH, WRAP));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(dp(14), dp(6), dp(14), dp(18));
        scroll.addView(listBox, new ScrollView.LayoutParams(MATCH, WRAP));
        root.addView(scroll, new LinearLayout.LayoutParams(MATCH, 0, 1f));

        LinearLayout footer = new LinearLayout(this);
        footer.setPadding(dp(14), dp(8), dp(14), dp(10));
        footer.setBackgroundColor(SURFACE);
        TextView newThread = text("新建 AI 对话", 13, Color.rgb(5, 37, 34));
        newThread.setTypeface(Typeface.DEFAULT_BOLD);
        newThread.setGravity(Gravity.CENTER);
        newThread.setClickable(true);
        newThread.setFocusable(true);
        newThread.setMinHeight(dp(48));
        newThread.setBackground(bg(TEAL, 10, TEAL, 1));
        newThread.setOnClickListener(v -> chooseProjectAndCreate());
        footer.addView(newThread, new LinearLayout.LayoutParams(MATCH, dp(48)));
        root.addView(footer, new LinearLayout.LayoutParams(MATCH, WRAP));
        return root;
    }

    private void loadWorkspace() {
        if (loading) return;
        loading = true;
        setStatus("正在连接 AI 工作台…", SUBTLE);
        if (progress != null) progress.setVisibility(View.VISIBLE);
        io.execute(() -> {
            try {
                ArchApi.Result result = api.codexWorkspace(deviceId);
                if (!result.ok()) throw new IllegalStateException(result.errorMessage);
                JSONObject json = result.json == null ? new JSONObject() : result.json;
                JSONArray projectArray = json.optJSONArray("projects");
                JSONArray threadArray = json.optJSONArray("threads");
                List<JSONObject> nextProjects = copyObjects(projectArray);
                List<JSONObject> allThreads = copyObjects(threadArray);
                try {
                    ArchApi.Result globalResult = api.listChatThreads();
                    if (globalResult.ok() && globalResult.json != null) {
                        JSONArray globalThreads = globalResult.json.optJSONArray("threads");
                        if (globalThreads != null) allThreads = copyObjects(globalThreads);
                    }
                } catch (Exception ignored) { }
                final List<JSONObject> nextThreads = allThreads;
                JSONObject device = json.optJSONObject("device");
                boolean synced = json.optBoolean("synced", false);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    loading = false;
                    if (progress != null) progress.setVisibility(View.GONE);
                    projects.clear(); projects.addAll(nextProjects);
                    threads.clear(); threads.addAll(nextThreads); threadSignature = signatureForThreads(nextThreads);
                    if (device != null) {
                        String name = device.optString("name", "").trim();
                        if (!name.isEmpty()) deviceName = name;
                    }
                    if (!selectedProjectId.isEmpty() && findProject(selectedProjectId) == null) selectedProjectId = "";
                    updateArchiveToggle();
                    renderProjects();
                    renderThreads();
                    if (!synced) setStatus("电脑端工作区正在同步，请稍候后刷新", WARNING);
                    else if (threads.isEmpty()) setStatus("还没有 AI 会话，可直接新建", MUTED);
                    else setStatus(threads.size() + " 个会话 · 来自全部已绑定设备", SUBTLE);
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    loading = false;
                    if (progress != null) progress.setVisibility(View.GONE);
                    setStatus("读取失败，请检查电脑是否在线后重试", DANGER);
                    renderEmpty("AI 工作台暂时无法连接", safeMessage(error), true);
                });
            }
        });
    }

    private void renderProjects() {
        if (projectBar == null) return;
        projectBar.removeAllViews();
        int visibleCount = 0;
        for (JSONObject thread : threads) if (thread.optBoolean("archived", false) == archivedOnly) visibleCount++;
        projectBar.addView(projectChip("全部", "", visibleCount), chipParams());
        if (archivedOnly) return;
        for (JSONObject project : projects) {
            String id = project.optString("id", "");
            String name = project.optString("name", "未命名项目");
            int count = 0;
            for (JSONObject thread : threads) {
                if (!thread.optBoolean("archived", false) && id.equals(thread.optString("projectId", ""))) count++;
            }
            projectBar.addView(projectChip(name, id, count), chipParams());
        }
    }

    private View projectChip(String name, String id, int count) {
        boolean selected = selectedProjectId.equals(id);
        TextView chip = text(name + (count > 0 ? "  " + count : ""), 11, selected ? Color.rgb(5, 37, 34) : TEXT);
        chip.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        chip.setGravity(Gravity.CENTER);
        chip.setSingleLine(true);
        chip.setEllipsize(android.text.TextUtils.TruncateAt.END);
        chip.setPadding(dp(13), 0, dp(13), 0);
        chip.setMinHeight(dp(40));
        chip.setClickable(true);
        chip.setFocusable(true);
        chip.setBackground(selected ? bg(TEAL, 20, TEAL, 1) : bg(SURFACE_HI, 20, HAIRLINE, 1));
        chip.setOnClickListener(v -> {
            selectedProjectId = id;
            renderProjects();
            renderThreads();
        });
        return chip;
    }

    private LinearLayout.LayoutParams chipParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(WRAP, dp(40));
        params.rightMargin = dp(8);
        return params;
    }

    private void renderThreads() {
        if (listBox == null) return;
        listBox.removeAllViews();
        List<JSONObject> visible = new ArrayList<>();
        for (JSONObject thread : threads) {
            if (thread.optBoolean("archived", false) != archivedOnly) continue;
            if (!selectedProjectId.isEmpty() && !selectedProjectId.equals(thread.optString("projectId", ""))) continue;
            if (!searchText.isEmpty()) {
                String haystack = (jsonText(thread, "title", "") + " " + jsonText(thread, "preview", "") + " "
                        + jsonText(thread, "projectName", "") + " " + jsonText(thread, "deviceName", "") + " " + jsonText(thread, "cwd", "")).toLowerCase(Locale.ROOT);
                if (!haystack.contains(searchText)) continue;
            }
            visible.add(thread);
        }
        if (visible.isEmpty()) {
            if (archivedOnly) {
                renderEmpty("没有已归档的会话", "长按任意会话并选择“归档”，记录会保留在这里，随时可以恢复。", false);
            } else {
                renderEmpty(threads.isEmpty() ? "等待 AI 工作台同步" : "没有匹配的会话",
                        threads.isEmpty() ? "电脑端上线并完成同步后，已有项目和聊天记录会显示在这里。" : "换一个关键词或项目筛选试试。", false);
            }
            return;
        }
        for (JSONObject thread : visible) listBox.addView(threadCard(thread), cardParams());
    }

    private View threadCard(JSONObject thread) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(15), dp(13), dp(15), dp(13));
        card.setBackground(bg(SURFACE, 12, HAIRLINE, 1));
        card.setClickable(true);
        card.setFocusable(true);
        card.setMinimumHeight(dp(88));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text(jsonText(thread, "title", "AI 会话"), 14, TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        top.addView(title, new LinearLayout.LayoutParams(0, WRAP, 1f));
        String projectName = thread.isNull("projectName") ? "" : jsonText(thread, "projectName", "").trim();
        if (!projectName.isEmpty()) {
            TextView badge = text(projectName, 9, TEAL);
            badge.setGravity(Gravity.CENTER);
            badge.setSingleLine(true);
            badge.setEllipsize(android.text.TextUtils.TruncateAt.END);
            badge.setPadding(dp(8), dp(3), dp(8), dp(3));
            badge.setBackground(bg(Color.rgb(13, 48, 46), 10, Color.rgb(35, 92, 85), 1));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(WRAP, WRAP);
            params.leftMargin = dp(9);
            top.addView(badge, params);
        }
        card.addView(top, new LinearLayout.LayoutParams(MATCH, WRAP));

        String preview = thread.isNull("preview") ? "" : thread.optString("preview", "");
        preview = preview.replace('\r', ' ').replace('\n', ' ').trim();
        if ("null".equals(preview)) preview = "";
        if (!preview.isEmpty()) {
            TextView body = text(preview, 11, MUTED);
            body.setMaxLines(2);
            body.setEllipsize(android.text.TextUtils.TruncateAt.END);
            body.setLineSpacing(dp(1), 1f);
            body.setPadding(0, dp(7), 0, 0);
            card.addView(body, new LinearLayout.LayoutParams(MATCH, WRAP));
        }

        LinearLayout meta = new LinearLayout(this);
        meta.setGravity(Gravity.CENTER_VERTICAL);
        meta.setPadding(0, dp(8), 0, 0);
        String updated = formatDate(jsonText(thread, "updatedAt", ""));
        String sourceDevice = thread.isNull("deviceName") ? "" : jsonText(thread, "deviceName", "").trim();
        String source = sourceDevice.isEmpty() ? "" : sourceDevice + " · ";
        TextView time = text(source + updated + (archivedOnly ? " · 已归档，长按可恢复" : " · 继续对话，长按管理"), 9, SUBTLE);
        meta.addView(time, new LinearLayout.LayoutParams(0, WRAP, 1f));
        TextView arrow = text("›", 21, TEAL);
        arrow.setGravity(Gravity.CENTER);
        meta.addView(arrow, new LinearLayout.LayoutParams(dp(24), dp(24)));
        card.addView(meta, new LinearLayout.LayoutParams(MATCH, WRAP));
        card.setOnClickListener(v -> openThread(thread));
        card.setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            showThreadActions(thread);
            return true;
        });
        return card;
    }

    private void updateArchiveToggle() {
        if (archiveToggle == null) return;
        int count = 0;
        for (JSONObject thread : threads) if (thread.optBoolean("archived", false)) count++;
        String label = archivedOnly ? "返回会话" : "已归档" + (count > 0 ? " " + count : "");
        archiveToggle.setText(label);
        archiveToggle.setTextColor(archivedOnly ? Color.rgb(5, 37, 34) : MUTED);
        archiveToggle.setBackground(archivedOnly ? bg(TEAL, 17, TEAL, 1) : bg(SURFACE_HI, 17, HAIRLINE, 1));
    }

    private void showThreadActions(JSONObject thread) {
        if (thread == null || operationInFlight) return;
        String title = jsonText(thread, "title", "AI 会话");
        boolean archived = thread.optBoolean("archived", false);
        String[] actions = { archived ? "取消归档" : "归档会话", "删除会话", "取消" };
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setItems(actions, (dialog, which) -> {
                    if (which == 0) performThreadAction(thread, archived ? "unarchive" : "archive");
                    else if (which == 1) confirmDeleteThread(thread);
                })
                .show();
    }

    private void confirmDeleteThread(JSONObject thread) {
        String title = jsonText(thread, "title", "这个会话");
        new AlertDialog.Builder(this)
                .setTitle("删除会话")
                .setMessage("确定永久删除“" + title + "”吗？电脑端对应的 AI 会话也会被删除，此操作不能撤销。")
                .setNegativeButton("取消", null)
                .setPositiveButton("永久删除", (dialog, which) -> performThreadAction(thread, "delete"))
                .show();
    }

    private void performThreadAction(JSONObject thread, String action) {
        if (operationInFlight) return;
        String id = thread == null ? "" : thread.optString("id", "");
        if (id.isEmpty()) return;
        operationInFlight = true;
        updateArchiveToggle();
        setStatus("delete".equals(action) ? "正在删除会话…" : "archive".equals(action) ? "正在归档会话…" : "正在恢复会话…", SUBTLE);
        io.execute(() -> {
            try {
                ArchApi.Result result;
                if ("delete".equals(action)) result = api.deleteChatThread(id);
                else if ("archive".equals(action)) result = api.archiveChatThread(id);
                else result = api.unarchiveChatThread(id);
                if (!result.ok()) throw new IllegalStateException(result.errorMessage);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    operationInFlight = false;
                    try {
                        if ("delete".equals(action)) {
                            threads.removeIf(item -> id.equals(item.optString("id", "")));
                        } else {
                            for (JSONObject item : threads) {
                                if (id.equals(item.optString("id", ""))) item.put("archived", "archive".equals(action));
                            }
                        }
                    } catch (Exception ignored) { }
                    updateArchiveToggle();
                    renderProjects();
                    renderThreads();
                    setStatus("delete".equals(action) ? "会话已删除" : "archive".equals(action) ? "会话已归档" : "会话已恢复", TEAL);
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    operationInFlight = false;
                    updateArchiveToggle();
                    setStatus("操作失败：" + safeMessage(error), DANGER);
                });
            }
        });
    }

    private void renderEmpty(String titleText, String bodyText, boolean retry) {
        if (listBox == null) return;
        listBox.removeAllViews();
        LinearLayout empty = new LinearLayout(this);
        empty.setOrientation(LinearLayout.VERTICAL);
        empty.setGravity(Gravity.CENTER_HORIZONTAL);
        empty.setPadding(dp(22), dp(46), dp(22), dp(36));
        TextView title = text(titleText, 16, TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        empty.addView(title);
        TextView body = text(bodyText, 11, MUTED);
        body.setGravity(Gravity.CENTER);
        body.setLineSpacing(dp(2), 1f);
        body.setPadding(dp(8), dp(10), dp(8), 0);
        empty.addView(body);
        if (retry) {
            TextView action = text("重新读取", 12, TEAL);
            action.setGravity(Gravity.CENTER);
            action.setClickable(true);
            action.setFocusable(true);
            action.setMinHeight(dp(44));
            action.setPadding(dp(18), 0, dp(18), 0);
            action.setBackground(bg(SURFACE_HI, 10, HAIRLINE, 1));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(WRAP, dp(44));
            params.topMargin = dp(16);
            empty.addView(action, params);
            action.setOnClickListener(v -> loadWorkspace());
        }
        listBox.addView(empty, new LinearLayout.LayoutParams(MATCH, WRAP));
    }

    private void chooseProjectAndCreate() {
        if (!selectedProjectId.isEmpty() || projects.isEmpty()) {
            createNewThread();
            return;
        }
        String[] names = new String[projects.size()];
        for (int i = 0; i < projects.size(); i++) {
            names[i] = jsonText(projects.get(i), "name", "未命名项目");
        }
        new AlertDialog.Builder(this)
                .setTitle("选择新会话所属项目")
                .setItems(names, (dialog, which) -> {
                    selectedProjectId = projects.get(which).optString("id", "");
                    renderProjects();
                    renderThreads();
                    createNewThread();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void createNewThread() {
        JSONObject project = selectedProjectId.isEmpty() ? null : findProject(selectedProjectId);
        String projectId = project == null ? "" : project.optString("id", "");
        String projectName = project == null ? "" : project.optString("name", "");
        String cwd = project == null ? "" : firstRoot(project);
        String title = projectName.isEmpty() ? "AI 新会话" : projectName + " · 新会话";
        if (title.length() > 100) title = title.substring(0, 100);
        final String requestedTitle = title;
        setStatus("正在建立新的 AI 会话…", SUBTLE);
        io.execute(() -> {
            try {
                ArchApi.Result result = api.createChatThread(deviceId, requestedTitle, true, projectId, projectName, cwd);
                if (!result.ok()) throw new IllegalStateException(result.errorMessage);
                JSONObject json = result.json == null ? new JSONObject() : result.json;
                JSONObject thread = json.optJSONObject("thread");
                String id = thread == null ? "" : thread.optString("id", "");
                String returnedTitle = thread == null ? requestedTitle : thread.optString("title", requestedTitle);
                if (id.isEmpty()) throw new IllegalStateException("服务器未返回会话标识");
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) openChat(id, returnedTitle, false);
                });
            } catch (Exception error) {
                runOnUiThread(() -> setStatus("新建会话失败：" + safeMessage(error), DANGER));
            }
        });
    }

    private void openThread(JSONObject thread) {
        boolean archived = thread.optBoolean("archived", false);
        String title = jsonText(thread, "title", "AI 会话");
        openChat(thread.optString("id", ""), archived ? title + "（已归档）" : title, archived);
    }

    private void openChat(String threadId, String title, boolean readOnly) {
        if (threadId.isEmpty()) return;
        Intent intent = new Intent(this, ChatActivity.class);
        intent.putExtra("threadId", threadId);
        intent.putExtra("title", title);
        intent.putExtra("deviceId", deviceId);
        intent.putExtra("readOnly", readOnly);
        startActivity(intent);
    }

    private JSONObject findProject(String id) {
        for (JSONObject project : projects) if (id.equals(project.optString("id", ""))) return project;
        return null;
    }

    private static String firstRoot(JSONObject project) {
        JSONArray roots = project == null ? null : project.optJSONArray("roots");
        return roots == null || roots.length() == 0 ? "" : roots.optString(0, "");
    }

    private static List<JSONObject> copyObjects(JSONArray array) {
        List<JSONObject> result = new ArrayList<>();
        if (array == null) return result;
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item != null) result.add(item);
        }
        return result;
    }

    private static String jsonText(JSONObject object, String key, String fallback) {
        if (object == null) return fallback;
        Object value = object.opt(key);
        if (value == null || value == JSONObject.NULL) return fallback;
        String textValue = String.valueOf(value).trim();
        if (textValue.isEmpty() || "null".equalsIgnoreCase(textValue) || "undefined".equalsIgnoreCase(textValue)) return fallback;
        return textValue;
    }

    private static String formatDate(String value) {
        try {
            Instant instant = Instant.parse(value);
            return new SimpleDateFormat("MM月dd日 HH:mm", Locale.CHINA).format(Date.from(instant));
        } catch (Exception ignored) {
            return "最近";
        }
    }

    private void setStatus(String value, int color) {
        if (statusLabel == null) return;
        statusLabel.setText(value == null ? "" : value);
        statusLabel.setTextColor(color);
    }

    private TextView text(String value, int sp, int color) {
        TextView view = new TextView(this);
        view.setText(value == null ? "" : value);
        view.setTextSize(sp + 1);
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

    private LinearLayout.LayoutParams cardParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, WRAP);
        params.bottomMargin = dp(10);
        return params;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static String clean(String value, int max) {
        if (value == null) return "";
        String cleaned = value.replace('\r', ' ').replace('\n', ' ').trim();
        return cleaned.length() <= max ? cleaned : cleaned.substring(0, max);
    }

    private static String safeMessage(Exception error) {
        if (error == null || error.getMessage() == null || error.getMessage().isBlank()) return "请稍后重试";
        return clean(error.getMessage(), 180);
    }

    private void startThreadRefresh() {
        if (threadRefreshHandler == null || threadRefreshRunnable != null) return;
        threadRefreshRunnable = () -> {
            refreshGlobalThreads();
            if (threadRefreshHandler != null && threadRefreshRunnable != null) threadRefreshHandler.postDelayed(threadRefreshRunnable, 4000L);
        };
        threadRefreshHandler.postDelayed(threadRefreshRunnable, 1500L);
    }

    private void stopThreadRefresh() {
        if (threadRefreshHandler != null && threadRefreshRunnable != null) threadRefreshHandler.removeCallbacks(threadRefreshRunnable);
        threadRefreshRunnable = null;
    }

    private void refreshGlobalThreads() {
        if (api == null || loading || operationInFlight || threadRefreshInFlight) return;
        threadRefreshInFlight = true;
        io.execute(() -> {
            try {
                ArchApi.Result result = api.listChatThreads();
                if (!result.ok() || result.json == null) return;
                JSONArray array = result.json.optJSONArray("threads");
                if (array == null) return;
                List<JSONObject> fresh = copyObjects(array);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    String nextSignature = signatureForThreads(fresh);
                    if (!nextSignature.equals(threadSignature)) {
                        threadSignature = nextSignature;
                        threads.clear();
                        threads.addAll(fresh);
                        updateArchiveToggle();
                        renderProjects();
                        renderThreads();
                    }
                    if (statusLabel != null) statusLabel.setText(threads.size() + " 个会话 · 全部设备实时同步");
                });
            } catch (Exception ignored) {
            } finally {
                threadRefreshInFlight = false;
            }
        });
    }

    private static String signatureForThreads(List<JSONObject> items) {
        StringBuilder value = new StringBuilder();
        for (JSONObject item : items) {
            value.append(item.optString("id", "")).append(":")
                    .append(item.optString("updatedAt", "")).append(":")
                    .append(item.optString("archived", "false")).append(":")
                    .append(item.optString("title", "")).append(":")
                    .append(item.optString("deviceName", "")).append("|");
        }
        return value.toString();
    }

    @Override protected void onResume() {
        super.onResume();
        if (api != null && !loading) loadWorkspace();
        startThreadRefresh();
    }

    @Override protected void onPause() {
        stopThreadRefresh();
        super.onPause();
    }

    @Override protected void onDestroy() {
        stopThreadRefresh();
        io.shutdownNow();
        if (api != null) api.dispose();
        super.onDestroy();
    }
}
