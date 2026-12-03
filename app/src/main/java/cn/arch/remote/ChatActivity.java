package cn.arch.remote;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public final class ChatActivity extends Activity {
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
    private static final int SUCCESS = Color.rgb(83, 214, 154);
    private static final long POLL_INTERVAL_MS = 1000L;
    private static final int MAX_INPUT_CHARS = 8000;
    private static final int MAX_RENDERED_EVENTS = 700;
    private static final int MAX_EVENT_TEXT_CHARS = 64000;
    private static final int MAX_APPROVAL_FIELD_CHARS = 16000;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final ScheduledExecutorService poller = Executors.newSingleThreadScheduledExecutor();
    private final List<ChatEvent> events = new ArrayList<>();
    private final Map<String, ChatEvent> assistantItems = new LinkedHashMap<>();

    private volatile boolean started;
    private volatile long lastSeq;
    private ScheduledFuture<?> pollFuture;
    private ArchApi api;
    private String threadId = "";
    private String threadTitle = "";
    private String deviceId = "";

    private ScrollView scroll;
    private LinearLayout messagesBox;
    private EditText input;
    private TextView sendButton;
    private TextView statusLabel;
    private boolean sending;
    private boolean readOnly;
    private boolean historySyncRequested;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(true);

        Intent intent = getIntent();
        threadId = intent == null ? "" : safe(intent.getStringExtra("threadId"), 128);
        threadTitle = intent == null ? "" : safe(intent.getStringExtra("title"), 120);
        deviceId = intent == null ? "" : safe(intent.getStringExtra("deviceId"), 128);
        readOnly = intent != null && intent.getBooleanExtra("readOnly", false);
        if (!threadId.matches("[A-Za-z0-9_-]{1,128}")) {
            Toast.makeText(this, "AI 对话参数无效", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        if (threadTitle.isEmpty()) threadTitle = "AI 对话";
        api = new ArchApi(getApplicationContext());

        LinearLayout root = buildContent();
        setContentView(root);
        if (readOnly) applyReadOnlyMode();
        configureWindow();
        applyInsets(root);
        root.requestApplyInsets();
    }

    private void applyReadOnlyMode() {
        if (input != null) {
            input.setEnabled(false);
            input.setHint("已归档会话为只读，请返回后长按恢复");
            input.setAlpha(0.65f);
        }
        if (sendButton != null) {
            sendButton.setText("只读");
            sendButton.setEnabled(false);
            sendButton.setAlpha(0.45f);
        }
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
            int left;
            int top;
            int right;
            int bottom;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                Insets ime = insets.getInsets(WindowInsets.Type.ime());
                left = safe.left;
                top = safe.top;
                right = safe.right;
                bottom = Math.max(safe.bottom, ime.bottom);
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
        header.setPadding(dp(10), 0, dp(14), 0);
        header.setBackgroundColor(SURFACE);

        TextView back = text("返回", 12, TEXT);
        back.setGravity(Gravity.CENTER);
        back.setClickable(true);
        back.setFocusable(true);
        back.setMinWidth(dp(60));
        back.setMinHeight(dp(48));
        back.setOnClickListener(v -> finish());
        header.addView(back, new LinearLayout.LayoutParams(dp(68), dp(56)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(threadTitle, 16, TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titles.addView(title, new LinearLayout.LayoutParams(MATCH, WRAP));
        statusLabel = text("正在连接", 9, SUBTLE);
        statusLabel.setSingleLine(true);
        statusLabel.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titles.addView(statusLabel, new LinearLayout.LayoutParams(MATCH, WRAP));
        header.addView(titles, new LinearLayout.LayoutParams(0, WRAP, 1f));
        root.addView(header, new LinearLayout.LayoutParams(MATCH, WRAP));

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);
        messagesBox = new LinearLayout(this);
        messagesBox.setOrientation(LinearLayout.VERTICAL);
        messagesBox.setPadding(dp(14), dp(14), dp(14), dp(12));
        scroll.addView(messagesBox, new ScrollView.LayoutParams(MATCH, WRAP));
        root.addView(scroll, new LinearLayout.LayoutParams(MATCH, 0, 1f));

        LinearLayout composer = new LinearLayout(this);
        composer.setGravity(Gravity.BOTTOM);
        composer.setPadding(dp(10), dp(8), dp(10), dp(10));
        composer.setBackgroundColor(SURFACE);

        input = new EditText(this);
        input.setHint("输入消息");
        input.setHintTextColor(SUBTLE);
        input.setTextColor(TEXT);
        input.setTextSize(14);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setMinHeight(dp(48));
        input.setMaxLines(5);
        input.setSingleLine(false);
        input.setSaveEnabled(false);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(MAX_INPUT_CHARS)});
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        input.setBackground(bg(Color.rgb(10, 17, 21), 10, HAIRLINE, 1));
        composer.addView(input, new LinearLayout.LayoutParams(0, WRAP, 1f));

        sendButton = text("发送", 12, Color.rgb(5, 37, 34));
        sendButton.setTypeface(Typeface.DEFAULT_BOLD);
        sendButton.setGravity(Gravity.CENTER);
        sendButton.setClickable(true);
        sendButton.setFocusable(true);
        sendButton.setMinHeight(dp(48));
        sendButton.setBackground(bg(TEAL, 10, TEAL, 1));
        LinearLayout.LayoutParams sendParams = new LinearLayout.LayoutParams(dp(72), dp(48));
        sendParams.leftMargin = dp(8);
        composer.addView(sendButton, sendParams);
        root.addView(composer, new LinearLayout.LayoutParams(MATCH, WRAP));

        sendButton.setOnClickListener(v -> sendMessage());
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendMessage();
                return true;
            }
            return false;
        });
        renderMessages(false);
        return root;
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        sending = false;
        if (sendButton != null) {
            sendButton.setEnabled(true);
            sendButton.setAlpha(1f);
        }
        boolean approvalStateChanged = false;
        for (ChatEvent event : events) {
            if (event.approvalBusy) {
                event.approvalBusy = false;
                approvalStateChanged = true;
            }
        }
        if (approvalStateChanged) renderMessages(false);
        if (events.isEmpty()) setStatus("正在连接电脑端…", SUBTLE);
        requestHistorySync();
        schedulePolling(0L);
    }

    @Override protected void onStop() {
        started = false;
        sending = false;
        cancelPolling();
        super.onStop();
    }

    @Override protected void onDestroy() {
        started = false;
        cancelPolling();
        poller.shutdownNow();
        io.shutdownNow();
        if (api != null) api.dispose();
        events.clear();
        assistantItems.clear();
        if (messagesBox != null) messagesBox.removeAllViews();
        if (input != null) input.setText("");
        messagesBox = null;
        scroll = null;
        input = null;
        sendButton = null;
        statusLabel = null;
        super.onDestroy();
    }

    private void requestHistorySync() {
        if (historySyncRequested || api == null) return;
        historySyncRequested = true;
        io.execute(() -> {
            try {
                ArchApi.Result result = api.syncChatThread(threadId);
                if (!result.ok()) return;
                JSONObject json = result.json == null ? new JSONObject() : result.json;
                if (json.optBoolean("queued", false)) {
                    ui(() -> setStatus("正在同步电脑端的历史记录…", SUBTLE));
                }
            } catch (Exception ignored) {
                historySyncRequested = false;
            }
        });
    }

    private void schedulePolling(long delayMs) {
        if (!started || poller.isShutdown()) return;
        cancelPolling();
        try {
            pollFuture = poller.scheduleWithFixedDelay(this::pollOnce, delayMs, POLL_INTERVAL_MS, TimeUnit.MILLISECONDS);
        } catch (Exception ignored) {
            ui(() -> setStatus("无法启动会话轮询", DANGER));
        }
    }

    private void cancelPolling() {
        ScheduledFuture<?> future = pollFuture;
        pollFuture = null;
        if (future != null) future.cancel(true);
    }

    private void pollOnce() {
        if (!started || api == null) return;
        long cursor = lastSeq;
        List<ChatEvent> received = new ArrayList<>();
        JSONObject threadInfo = null;
        int pages = 0;
        boolean more = false;
        try {
            do {
                ArchApi.Result result = api.readChat(threadId, cursor);
                if (!result.ok()) throw new IllegalStateException(result.errorMessage);
                JSONObject json = result.json == null ? new JSONObject() : result.json;
                JSONObject candidateThread = json.optJSONObject("thread");
                if (candidateThread != null) threadInfo = candidateThread;
                JSONArray messages = json.optJSONArray("messages");
                if (messages == null) messages = json.optJSONArray("events");
                received.addAll(parseEvents(messages));
                long serverCursor = optLong(json, "nextSeq", "next_seq", "cursor");
                boolean hasMore = json.optBoolean("hasMore", false) || json.optBoolean("has_more", false);
                if (serverCursor > cursor) cursor = serverCursor;
                for (ChatEvent event : received) if (event.seq > cursor && event.seq < Long.MAX_VALUE) cursor = event.seq;
                more = hasMore;
                pages++;
                if (!hasMore || cursor == lastSeq) break;
            } while (started && pages < 5);

            final long finalCursor = cursor;
            final boolean finalMore = more;
            final JSONObject finalThreadInfo = threadInfo;
            final List<ChatEvent> batch = new ArrayList<>(received);
            ui(() -> {
                if (!started) return;
                applyEvents(batch);
                if (finalCursor > lastSeq) lastSeq = finalCursor;
                applyThreadInitializationState(finalThreadInfo);
                if (finalMore) setStatus("正在同步更多消息…", SUBTLE);
            });
        } catch (Exception error) {
            if (started) ui(() -> setStatus(safeMessage(error), DANGER));
        }
    }

    private void applyThreadInitializationState(JSONObject thread) {
        if (thread == null) return;
        String codexThreadId = thread.optString("codexThreadId", "");
        JSONObject initialization = thread.optJSONObject("initialization");
        String initializationStatus = initialization == null ? "" : initialization.optString("status", "");
        String visible = statusLabel == null ? "" : statusLabel.getText().toString();
        String deviceStatus = thread.optString("deviceStatus", "");
        if ("offline".equals(deviceStatus)) {
            setStatus("电脑端离线；消息会保存，设备上线后继续处理", WARNING);
            return;
        }
        if (!codexThreadId.isEmpty() || "ready".equals(initializationStatus)) {
            if (visible.startsWith("正在电脑端建立") || visible.startsWith("正在等待电脑端") || visible.startsWith("电脑端离线")) setStatus("", SUBTLE);
            return;
        }
        if ("failed".equals(initializationStatus)) {
            setStatus("电脑端会话创建失败，请稍后重新打开", DANGER);
        } else if ("pending".equals(initializationStatus) || "none".equals(initializationStatus)) {
            setStatus("正在电脑端建立 AI 会话…", SUBTLE);
        }
    }

    private void sendMessage() {
        if (sending || input == null || readOnly) return;
        String value = input.getText().toString().trim();
        if (value.isEmpty()) return;
        if (value.length() > MAX_INPUT_CHARS) {
            setStatus("消息过长，最多 " + MAX_INPUT_CHARS + " 个字符", DANGER);
            return;
        }
        sending = true;
        sendButton.setEnabled(false);
        sendButton.setAlpha(0.55f);
        setStatus("正在发送…", SUBTLE);
        io.execute(() -> {
            try {
                ArchApi.Result result = api.sendChatMessage(threadId, value);
                if (!result.ok()) throw new IllegalStateException(result.errorMessage);
                uiAlways(() -> {
                    sending = false;
                    if (sendButton != null) {
                        sendButton.setEnabled(true);
                        sendButton.setAlpha(1f);
                    }
                    if (input != null && input.getText().toString().trim().equals(value)) input.setText("");
                    setStatus("已发送，正在等待电脑端…", SUBTLE);
                });
            } catch (Exception error) {
                uiAlways(() -> {
                    sending = false;
                    if (sendButton != null) {
                        sendButton.setEnabled(true);
                        sendButton.setAlpha(1f);
                    }
                    setStatus(safeMessage(error), DANGER);
                });
            }
        });
    }

    private void applyEvents(List<ChatEvent> batch) {
        if (batch == null || batch.isEmpty()) return;
        batch.sort(Comparator.comparingLong(event -> event.seq));
        boolean added = false;
        boolean activity = false;
        for (ChatEvent event : batch) {
            if (event.seq > 0 && event.seq <= lastSeq) continue;
            if ("assistant".equals(event.role) || "progress".equals(event.kind) || "status".equals(event.kind)) activity = true;
            if (event.isApproval()) {
                events.add(event);
                added = true;
                continue;
            }
            if (event.isAssistantDelta() && !event.itemId.isEmpty()) {
                ChatEvent existing = assistantItems.get(event.itemId);
                if (existing == null) {
                    assistantItems.put(event.itemId, event);
                    events.add(event);
                } else if (!"message".equals(existing.kind)) {
                    existing.text = existing.text + event.text;
                    existing.seq = Math.max(existing.seq, event.seq);
                }
                added = true;
                continue;
            }
            if (event.isAssistantMessage() && !event.itemId.isEmpty()) {
                ChatEvent existing = assistantItems.get(event.itemId);
                if (existing != null) {
                    existing.text = event.text;
                    existing.kind = "message";
                    existing.seq = Math.max(existing.seq, event.seq);
                } else {
                    assistantItems.put(event.itemId, event);
                    events.add(event);
                }
                added = true;
                continue;
            }
            events.add(event);
            added = true;
        }
        while (events.size() > MAX_RENDERED_EVENTS) {
            ChatEvent removed = events.remove(0);
            if (!removed.itemId.isEmpty() && assistantItems.get(removed.itemId) == removed) assistantItems.remove(removed.itemId);
        }
        if (activity) setStatus("", SUBTLE);
        if (added) renderMessages(true);
    }

    private void renderMessages(boolean scrollToBottom) {
        if (messagesBox == null) return;
        boolean nearBottom = !scrollToBottom || isNearBottom();
        messagesBox.removeAllViews();
        if (events.isEmpty()) {
            TextView empty = text("还没有消息。电脑端的历史记录会在打开会话后自动同步。", 11, MUTED);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(16), dp(32), dp(16), dp(32));
            messagesBox.addView(empty, new LinearLayout.LayoutParams(MATCH, WRAP));
            return;
        }
        for (ChatEvent event : events) {
            if (event.isApproval()) messagesBox.addView(buildApprovalCard(event), marginParams(10));
            else messagesBox.addView(buildMessageRow(event), marginParams(8));
        }
        if (scroll != null && (scrollToBottom || nearBottom)) scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    private View buildMessageRow(ChatEvent event) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        boolean mine = "user".equals(event.role);
        if (mine) row.addView(new Space(this), new LinearLayout.LayoutParams(0, 1, 0.16f));

        LinearLayout bubble = new LinearLayout(this);
        bubble.setOrientation(LinearLayout.VERTICAL);
        bubble.setPadding(dp(12), dp(9), dp(12), dp(10));
        int fill = mine ? Color.rgb(18, 67, 62) : "tool".equals(event.role) ? SURFACE_HI : SURFACE;
        bubble.setBackground(bg(fill, 12, HAIRLINE, 1));
        String eventLabel = roleLabel(event) + (event.kind.isEmpty() ? "" : " · " + kindLabel(event.kind));
        TextView who = text(eventLabel, 9, mine ? TEAL : MUTED);
        who.setTypeface(Typeface.DEFAULT_BOLD);
        bubble.addView(who);
        TextView body = text(event.text.isEmpty() ? event.kind : event.text, 12, event.isError() ? DANGER : TEXT);
        body.setTextIsSelectable(true);
        body.setLineSpacing(dp(2), 1f);
        body.setPadding(0, dp(5), 0, 0);
        bubble.addView(body);
        row.addView(bubble, new LinearLayout.LayoutParams(0, WRAP, 0.84f));
        if (!mine) row.addView(new Space(this), new LinearLayout.LayoutParams(0, 1, 0.16f));
        return row;
    }

    private View buildApprovalCard(ChatEvent event) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.setBackground(bg(SURFACE_HI, 12, Color.rgb(101, 79, 35), 1));

        TextView title = text("需要你的确认", 12, Color.rgb(231, 182, 90));
        title.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(title);

        card.addView(detailLine("命令", event.command));
        card.addView(detailLine("目录", event.directory));
        card.addView(detailLine("风险", event.risk));

        String resultText = event.approvalBusy ? "正在提交决定…" : decisionLabel(event.decision);
        TextView result = text(resultText, resultText.isEmpty() ? 12 : 10,
                "denied".equals(event.decision) || "rejected".equals(event.decision) ? DANGER : SUCCESS);
        result.setPadding(0, dp(6), 0, 0);
        card.addView(result);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, dp(10), 0, 0);
        TextView deny = text("拒绝", 11, DANGER);
        deny.setGravity(Gravity.CENTER);
        boolean actionable = event.decision.isEmpty() && !event.approvalBusy;
        deny.setClickable(actionable);
        deny.setFocusable(actionable);
        deny.setMinHeight(dp(42));
        deny.setBackground(bg(SURFACE, 9, HAIRLINE, 1));
        TextView allow = text("允许", 11, Color.rgb(5, 37, 34));
        allow.setGravity(Gravity.CENTER);
        allow.setClickable(actionable);
        allow.setFocusable(actionable);
        allow.setMinHeight(dp(42));
        allow.setBackground(bg(TEAL, 9, TEAL, 1));
        LinearLayout.LayoutParams left = new LinearLayout.LayoutParams(0, dp(42), 1f);
        left.rightMargin = dp(6);
        LinearLayout.LayoutParams right = new LinearLayout.LayoutParams(0, dp(42), 1f);
        right.leftMargin = dp(6);
        actions.addView(deny, left);
        actions.addView(allow, right);
        card.addView(actions);

        if (actionable) {
            deny.setOnClickListener(v -> decideApproval(event, false));
            allow.setOnClickListener(v -> decideApproval(event, true));
        } else {
            deny.setAlpha(0.4f);
            allow.setAlpha(0.4f);
        }
        return card;
    }

    private View detailLine(String labelText, String value) {
        TextView textView = text(labelText + "：" + (value.isEmpty() ? "未提供" : value), 10, MUTED);
        textView.setTextIsSelectable(true);
        textView.setPadding(0, dp(5), 0, 0);
        return textView;
    }

    private void decideApproval(ChatEvent event, boolean allow) {
        if (event.approvalBusy || (event.decision != null && !event.decision.isEmpty())) return;
        if (event.approvalId.isEmpty()) {
            setStatus("审批标识缺失", DANGER);
            return;
        }
        event.approvalBusy = true;
        renderMessages(false);
        setStatus(allow ? "正在允许…" : "正在拒绝…", SUBTLE);
        io.execute(() -> {
            try {
                ArchApi.Result result = api.decideApproval(threadId, event.seq, allow);
                if (!result.ok()) throw new IllegalStateException(result.errorMessage);
                uiAlways(() -> {
                    event.approvalBusy = false;
                    event.decision = allow ? "allowed" : "denied";
                    setStatus(allow ? "已允许" : "已拒绝", allow ? SUCCESS : DANGER);
                    renderMessages(false);
                });
            } catch (Exception error) {
                uiAlways(() -> {
                    event.approvalBusy = false;
                    renderMessages(false);
                    setStatus(safeMessage(error), DANGER);
                });
            }
        });
    }

    private List<ChatEvent> parseEvents(JSONArray array) {
        List<ChatEvent> result = new ArrayList<>();
        if (array == null) return result;
        for (int i = 0; i < array.length(); i++) {
            JSONObject object = array.optJSONObject(i);
            if (object == null) continue;
            ChatEvent event = ChatEvent.from(object);
            if (event != null) result.add(event);
        }
        return result;
    }

    private boolean isNearBottom() {
        if (scroll == null || scroll.getChildCount() == 0) return true;
        View child = scroll.getChildAt(0);
        return child.getBottom() - (scroll.getHeight() + scroll.getScrollY()) < dp(96);
    }

    private void setStatus(String value, int color) {
        if (statusLabel == null) return;
        statusLabel.setText(value == null ? "" : value);
        statusLabel.setTextColor(color);
    }

    private void ui(Runnable action) {
        runOnUiThread(() -> {
            if (!started || isFinishing() || isDestroyed()) return;
            action.run();
        });
    }

    private void uiAlways(Runnable action) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            action.run();
        });
    }

    private String roleLabel(ChatEvent event) {
        if ("user".equals(event.role)) return "你";
        if ("assistant".equals(event.role)) return "助手";
        if ("tool".equals(event.role)) return "工具";
        if ("system".equals(event.role)) return "工作进度";
        return event.role.isEmpty() ? "事件" : safe(event.role, 32);
    }

    private String kindLabel(String kind) {
        if (kind.contains("assistant_delta")) return "流式回复";
        if (kind.contains("tool_call")) return "工具调用";
        if (kind.contains("tool_result")) return "工具结果";
        if (kind.contains("approval")) return "审批";
        if ("message".equals(kind) || "text".equals(kind)) return "消息";
        if ("status".equals(kind)) return "状态";
        if ("error".equals(kind)) return "错误";
        return safe(kind, 40);
    }

    private String decisionLabel(String decision) {
        if ("allowed".equals(decision) || "approved".equals(decision)) return "已允许";
        if ("denied".equals(decision) || "rejected".equals(decision)) return "已拒绝";
        return decision == null ? "" : safe(decision, 40);
    }

    private static long optLong(JSONObject object, String... keys) {
        if (object == null) return 0L;
        for (String key : keys) {
            Object value = object.opt(key);
            if (value instanceof Number) return ((Number) value).longValue();
            if (value instanceof String) {
                try { return Long.parseLong((String) value); } catch (Exception ignored) { }
            }
        }
        return 0L;
    }

    private static String value(JSONObject object, String key) {
        if (object == null) return "";
        Object value = object.opt(key);
        if (value == null || value == JSONObject.NULL) return "";
        return value instanceof String ? (String) value : value.toString();
    }

    private static String first(JSONObject primary, JSONObject secondary, String... keys) {
        for (String key : keys) {
            String value = value(primary, key);
            if (!value.isBlank()) return value;
            value = value(secondary, key);
            if (!value.isBlank()) return value;
        }
        return "";
    }

    private static JSONObject metadata(JSONObject object) {
        Object value = object == null ? null : object.opt("metadata");
        if (value instanceof JSONObject) return (JSONObject) value;
        if (value instanceof String) {
            try { return new JSONObject((String) value); } catch (Exception ignored) { }
        }
        return null;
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

    private LinearLayout.LayoutParams marginParams(int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, WRAP);
        params.topMargin = dp(top);
        return params;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static String safe(String value, int max) {
        if (value == null) return "";
        String cleaned = value.replace('\r', ' ').replace('\n', ' ').trim();
        return cleaned.length() <= max ? cleaned : cleaned.substring(0, max);
    }

    private static String limit(String value, int max) {
        if (value == null) return "";
        return value.length() <= max ? value : value.substring(0, max);
    }
    private static String safeMessage(Exception error) {
        if (error == null) return "操作失败，请稍后重试";
        String message = error.getMessage();
        if (message == null || message.isBlank()) return "操作失败，请稍后重试";
        String cleaned = message.replace('\r', ' ').replace('\n', ' ').trim();
        return cleaned.length() <= 240 ? cleaned : cleaned.substring(0, 240);
    }

    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private static final class ChatEvent {
        long seq;
        String role = "";
        String kind = "";
        String text = "";
        String itemId = "";
        String approvalId = "";
        String command = "";
        String directory = "";
        String risk = "";
        String decision = "";
        boolean delta;
        boolean approvalBusy;

        static ChatEvent from(JSONObject object) {
            if (object == null) return null;
            ChatEvent event = new ChatEvent();
            event.seq = optLong(object, "seq", "sequence", "cursor");
            event.role = value(object, "role").toLowerCase(Locale.ROOT);
            event.kind = value(object, "kind").toLowerCase(Locale.ROOT);
            if (event.kind.isEmpty()) event.kind = value(object, "type").toLowerCase(Locale.ROOT);
            if (event.role.isEmpty() && event.kind.contains("assistant")) event.role = "assistant";

            JSONObject meta = metadata(object);
            event.itemId = value(object, "itemId");
            if (event.itemId.isEmpty() && meta != null) event.itemId = value(meta, "itemId");
            if (event.itemId.isEmpty()) event.itemId = value(object, "item_id");
            if (event.itemId.isEmpty() && meta != null) event.itemId = value(meta, "item_id");

            Object approvalValue = object.opt("approval");
            JSONObject approval = approvalValue instanceof JSONObject ? (JSONObject) approvalValue : null;
            if (approval == null && approvalValue instanceof String) {
                try { approval = new JSONObject((String) approvalValue); } catch (Exception ignored) { }
            }
            event.approvalId = value(object, "approvalId");
            if (event.approvalId.isEmpty()) event.approvalId = value(object, "approval_id");
            if (event.approvalId.isEmpty()) event.approvalId = value(approval, "id");
            if (event.approvalId.isEmpty() && event.kind.contains("approval")) event.approvalId = value(object, "id");
            if (event.approvalId.isEmpty() && meta != null) event.approvalId = value(meta, "requestId");
            event.command = first(object, approval, "command", "cmd");
            event.directory = first(object, approval, "cwd", "directory", "workdir", "path");
            event.risk = first(object, approval, "risk", "riskLevel", "risk_level");
            if (meta != null) {
                if (event.command.isEmpty()) event.command = first(meta, null, "command", "cmd");
                if (event.directory.isEmpty()) event.directory = first(meta, null, "cwd", "directory", "workdir", "path");
                if (event.risk.isEmpty()) event.risk = first(meta, null, "risk", "riskLevel", "risk_level");
            }
            event.decision = first(object, approval, "decision", "status");
            if ("pending".equals(event.decision) || "requested".equals(event.decision) || "waiting".equals(event.decision)) event.decision = "";
            event.delta = object.optBoolean("delta", false) || (meta != null && meta.optBoolean("delta", false)) || event.kind.contains("delta");

            event.text = limit(first(object, meta, "delta", "text", "content", "message", "summary", "detail"), MAX_EVENT_TEXT_CHARS);
            event.command = limit(event.command, MAX_APPROVAL_FIELD_CHARS);
            event.directory = limit(event.directory, MAX_APPROVAL_FIELD_CHARS);
            event.risk = limit(event.risk, MAX_APPROVAL_FIELD_CHARS);
            if (event.text.isEmpty() && event.isApproval()) event.text = "等待审批";
            if (event.text.isEmpty() && event.isAssistantDelta()) event.text = "";
            return event;
        }

        boolean isAssistantDelta() {
            return ("assistant".equals(role) || kind.contains("assistant")) && (delta || kind.contains("delta"));
        }

        boolean isAssistantMessage() {
            return "assistant".equals(role) && "message".equals(kind);
        }

        boolean isApproval() {
            return kind.contains("approval") || !approvalId.isEmpty();
        }

        boolean isError() {
            return kind.contains("error") || "error".equals(role);
        }
    }
}
