package com.termux.app.home;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import com.termux.R;
import com.termux.app.TermuxService;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Application-scoped runner for Agent / AI requests.
 *
 * The worker thread, live streaming state, approval gate, transcript writes
 * and foreground-service notification live here instead of in AiActivity,
 * so opening Terminal/Home/another Kaimux page (or the Activity being
 * recreated) never stops or loses the ongoing answer. AiActivity only
 * observes the state and re-attaches when the user comes back.
 */
public final class AgentRunManager {

    public interface Listener {
        void onRunStateChanged();
    }

    public static final int ITEM_USER = 0;
    public static final int ITEM_ASSISTANT = 1;
    public static final int ITEM_STEP = 2;
    public static final int ITEM_DIFF = 3;

    public static final class Item {
        public final int kind;
        public final String text;

        Item(int kind, String text) {
            this.kind = kind;
            this.text = text == null ? "" : text;
        }
    }

    private static volatile AgentRunManager sInstance;

    public static AgentRunManager get(Context context) {
        if (sInstance == null) {
            synchronized (AgentRunManager.class) {
                if (sInstance == null) {
                    sInstance = new AgentRunManager(context.getApplicationContext());
                }
            }
        }
        return sInstance;
    }

    private final Context mApp;
    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final ExecutorService mExecutor = Executors.newSingleThreadExecutor();
    private final CopyOnWriteArrayList<Listener> mListeners = new CopyOnWriteArrayList<>();

    private static final long STREAM_NOTIFY_INTERVAL_MS = 60L;

    // State below is read/mutated on the main thread only.
    private boolean mRunning;
    private int mGeneration;
    private String mChatId = "";
    private String mMode = "";
    private long mStartedAt;
    private boolean mThinkingSlow;
    private final StringBuilder mStreamingText = new StringBuilder();
    private final StringBuilder mStreamingReasoning = new StringBuilder();
    private boolean mStreamNotifyScheduled;
    private long mLastStreamNotifyAt;
    private final Runnable mStreamNotifyRunnable = new Runnable() {
        @Override
        public void run() {
            mStreamNotifyScheduled = false;
            if (!mRunning) return;
            mLastStreamNotifyAt = android.os.SystemClock.uptimeMillis();
            notifyListeners();
        }
    };
    private final List<Item> mItems = new ArrayList<>();
    private ApprovalGate mApproval;
    private String mDiscardChatId = "";

    // Shared with the worker thread.
    private volatile TermuxService mService;
    private volatile int mWorkerGeneration;
    private volatile AiStreamClient.CancelToken mCancelToken;
    private ServiceConnection mServiceConn;

    private static final class ApprovalGate {
        final String tool;
        final String args;
        Boolean result;

        ApprovalGate(String tool, String args) {
            this.tool = tool == null ? "" : tool;
            this.args = args == null ? "" : args;
        }
    }

    private AgentRunManager(Context app) {
        mApp = app;
    }

    public boolean isRunning() {
        return mRunning;
    }

    public String chatId() {
        return mChatId;
    }

    public String streamingText() {
        return mStreamingText.toString();
    }

    public String streamingReasoning() {
        return mStreamingReasoning.toString();
    }

    public boolean isThinkingSlow() {
        return mThinkingSlow;
    }

    public long startedAt() {
        return mStartedAt;
    }

    public List<Item> items() {
        return new ArrayList<>(mItems);
    }

    /** Returns {tool, args} while the worker waits for approval, or null. */
    public String[] pendingApproval() {
        ApprovalGate gate = mApproval;
        if (gate == null) return null;
        return new String[]{gate.tool, gate.args};
    }

    public void addListener(Listener listener) {
        if (listener != null && !mListeners.contains(listener)) mListeners.add(listener);
    }

    public void removeListener(Listener listener) {
        if (listener != null) mListeners.remove(listener);
    }

    private void notifyListeners() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mMain.post(this::notifyListeners);
            return;
        }
        for (Listener listener : mListeners) {
            try {
                listener.onRunStateChanged();
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * Start one request. Returns false when another request is still active.
     * Must be called on the main thread.
     */
    public boolean start(Context context, String mode, String prompt, String systemPrompt,
                         List<String> chatHistory, boolean agentMode, boolean planMode) {
        if (Looper.myLooper() != Looper.getMainLooper()) return false;
        if (mRunning) return false;
        final String chatId = AgentMemory.activeChatId(mApp);
        final int gen = ++mGeneration;
        mWorkerGeneration = gen;
        mRunning = true;
        mChatId = chatId;
        mMode = mode == null ? "agent" : mode;
        mStartedAt = System.currentTimeMillis();
        mThinkingSlow = false;
        mMain.removeCallbacks(mStreamNotifyRunnable);
        mStreamNotifyScheduled = false;
        mLastStreamNotifyAt = 0L;
        mStreamingText.setLength(0);
        mStreamingReasoning.setLength(0);
        mApproval = null;
        mItems.clear();
        mItems.add(new Item(ITEM_USER, prompt));

        final List<String> historyCopy = chatHistory == null
            ? new ArrayList<>() : new ArrayList<>(chatHistory);
        final String systemCopy = systemPrompt == null ? "" : systemPrompt;
        final String promptCopy = prompt == null ? "" : prompt;
        final boolean isAgent = agentMode;
        final boolean isPlan = planMode;

        final AiStreamClient.CancelToken token = new AiStreamClient.CancelToken();
        mCancelToken = token;
        AgnesAgent.cancelRequested = false;
        AgentForegroundService.start(mApp, "Agent lagi kerja",
            "Ketuk untuk membuka, atau berhenti dari sini.");
        if (isAgent) bindTermuxService();
        AgnesAgent.approvalHandler = (tool, args) -> requestApproval(gen, tool, args);
        notifyListeners();
        mMain.postDelayed(() -> {
            if (gen == mGeneration && mRunning) {
                mThinkingSlow = true;
                notifyListeners();
            }
        }, 15000L);
        mExecutor.execute(() -> runWorker(
            gen, chatId, promptCopy, isAgent, isPlan, systemCopy, historyCopy, token));
        return true;
    }

    /** Stop the current run (honoured inside streaming, tools, and approval waits). */
    public void cancel() {
        if (!mRunning) {
            AgnesAgent.cancelRequested = false;
            return;
        }
        AgnesAgent.cancelRequested = true;
        AiStreamClient.CancelToken token = mCancelToken;
        if (token != null) token.cancel();
        ApprovalGate gate = mApproval;
        if (gate != null) {
            synchronized (gate) {
                if (gate.result == null) gate.result = false;
                gate.notifyAll();
            }
        }
    }

    /** If this chat is closed while its run is still finishing, remove it as soon as it stops. */
    public void discardChatOnFinish(String chatId) {
        mDiscardChatId = chatId == null ? "" : chatId;
    }

    /** Resolve the approval card shown in AiActivity. */
    public void resolveApproval(boolean allow) {
        ApprovalGate gate = mApproval;
        if (gate == null) return;
        synchronized (gate) {
            if (gate.result == null) gate.result = allow;
            gate.notifyAll();
        }
    }

    private void bindTermuxService() {
        mService = null;
        if (mServiceConn != null) return;
        mServiceConn = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder binder) {
                if (binder instanceof TermuxService.LocalBinder) {
                    mService = ((TermuxService.LocalBinder) binder).service;
                }
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                mService = null;
            }
        };
        try {
            mApp.bindService(new Intent(mApp, TermuxService.class),
                mServiceConn, Context.BIND_AUTO_CREATE);
        } catch (Exception e) {
            mServiceConn = null;
        }
    }

    private void unbindTermuxService() {
        if (mServiceConn != null) {
            try {
                mApp.unbindService(mServiceConn);
            } catch (Exception ignored) {
            }
            mServiceConn = null;
        }
        mService = null;
    }

    private void runWorker(final int gen, final String chatId, final String prompt,
                           final boolean agentMode, final boolean planMode,
                           final String systemPrompt, final List<String> chatHistory,
                           final AiStreamClient.CancelToken token) {
        // Let the app-context service binding deliver before tools run.
        for (int i = 0; agentMode && i < 30 && mService == null
            && gen == mWorkerGeneration && !token.isCancelled(); i++) {
            try {
                Thread.sleep(40);
            } catch (InterruptedException ignored) {
                break;
            }
        }
        TermuxService service = mService;
        if (agentMode && service != null) {
            // Clear stale agent tabs left by an earlier crashed run so tabs
            // never pile up (user-created terminal sessions stay untouched).
            AgentTools.closeAgentSessions(service);
        }
        String reply = "";
        boolean saved = false;
        try {
            if (agentMode) {
                List<AgentMemory.Turn> transcript = AgentMemory.loadChat(mApp, chatId);
                AgnesAgent.planMode = planMode;
                reply = AgnesAgent.runInChat(mApp, service, transcript, prompt,
                    new AgnesAgent.IncrementalStreamListener() {
                        @Override
                        public void onStep(String text) {
                            postStep(gen, text);
                        }

                        @Override
                        public void onToken(String text) {
                            postStreamSet(gen, text, null, true);
                        }

                        @Override
                        public void onReasoning(String text) {
                            postStreamSet(gen, null, text, false);
                        }

                        @Override
                        public void onTokenDelta(String delta) {
                            postStreamDelta(gen, delta, true);
                        }

                        @Override
                        public void onReasoningDelta(String delta) {
                            postStreamDelta(gen, delta, false);
                        }

                        @Override
                        public void onDiff(String path, String diff) {
                            postDiff(gen, path, diff);
                        }
                    }, chatId, token);
                saved = true; // AgnesAgent persisted user + assistant into chatId
            } else {
                String expanded = new AgentTools(mApp, service).expandContextMentions(prompt);
                reply = AgnesAgent.chatStandalone(mApp, systemPrompt, chatHistory, expanded,
                    new AiStreamClient.StreamCallback() {
                        @Override
                        public void onTextDelta(String delta) {
                            postStreamDelta(gen, delta, true);
                        }

                        @Override
                        public void onReasoningDelta(String delta) {
                            postStreamDelta(gen, delta, false);
                        }
                    }, token);
                if (token.isCancelled()) {
                    reply = "Dihentikan. Bilang \"lanjut\" kalau mau diteruskan.";
                }
                List<AgentMemory.Turn> transcript = AgentMemory.loadChat(mApp, chatId);
                transcript.add(new AgentMemory.Turn("user", prompt));
                transcript.add(new AgentMemory.Turn("assistant",
                    reply == null ? "" : reply.trim()));
                AgentMemory.saveChat(mApp, chatId, transcript);
                saved = true;
            }
        } catch (Exception e) {
            boolean cancelled = token.isCancelled();
            String detail = e.getMessage() == null ? "" : e.getMessage();
            if (detail.length() > 200) detail = detail.substring(0, 200);
            if (cancelled) {
                reply = "Dihentikan. Bilang \"lanjut\" kalau mau diteruskan.";
            } else {
                String base = mApp.getString(R.string.kaimux_ai_error);
                reply = detail.isEmpty() ? base : base + " (" + detail + ")";
            }
            if (!saved) {
                try {
                    List<AgentMemory.Turn> transcript = AgentMemory.loadChat(mApp, chatId);
                    transcript.add(new AgentMemory.Turn("user", prompt));
                    transcript.add(new AgentMemory.Turn("assistant", reply.trim()));
                    AgentMemory.saveChat(mApp, chatId, transcript);
                } catch (Exception ignored) {
                }
            }
        } finally {
            final String finalReply = reply == null ? "" : reply;
            mMain.post(() -> finishRun(gen, finalReply));
        }
    }

    private void postStep(int gen, String text) {
        mMain.post(() -> {
            if (gen != mGeneration || !mRunning) return;
            clearStreamingState();
            String part = text == null ? "" : text;
            if (part.length() > 4000) part = part.substring(0, 4000);
            Item last = mItems.isEmpty() ? null : mItems.get(mItems.size() - 1);
            if (last != null && last.kind == ITEM_STEP) {
                String merged = last.text + "\n\u0001\n" + part;
                if (merged.length() > 120_000) {
                    merged = "(aktivitas awal dipotong dari tampilan)\n\u0001\n"
                        + merged.substring(merged.length() - 100_000);
                }
                mItems.set(mItems.size() - 1, new Item(ITEM_STEP, merged));
            } else {
                mItems.add(new Item(ITEM_STEP, part));
            }
            notifyListeners();
        });
    }

    private void clearStreamingState() {
        mMain.removeCallbacks(mStreamNotifyRunnable);
        mStreamNotifyScheduled = false;
        mStreamingText.setLength(0);
        mStreamingReasoning.setLength(0);
    }

    private void postStreamSet(int gen, String text, String reasoning, boolean isText) {
        mMain.post(() -> {
            if (gen != mGeneration || !mRunning) return;
            if (isText) {
                mStreamingText.setLength(0);
                if (text != null) mStreamingText.append(text);
            } else {
                mStreamingReasoning.setLength(0);
                if (reasoning != null) mStreamingReasoning.append(reasoning);
            }
            scheduleStreamNotify();
        });
    }

    private void postStreamDelta(int gen, String delta, boolean isText) {
        if (delta == null || delta.isEmpty()) return;
        mMain.post(() -> {
            if (gen != mGeneration || !mRunning) return;
            if (isText) mStreamingText.append(delta);
            else mStreamingReasoning.append(delta);
            scheduleStreamNotify();
        });
    }

    private void scheduleStreamNotify() {
        if (mStreamNotifyScheduled) return;
        long now = android.os.SystemClock.uptimeMillis();
        long delay = STREAM_NOTIFY_INTERVAL_MS - (now - mLastStreamNotifyAt);
        if (delay <= 0L) {
            mLastStreamNotifyAt = now;
            notifyListeners();
        } else {
            mStreamNotifyScheduled = true;
            mMain.postDelayed(mStreamNotifyRunnable, delay);
        }
    }

    private void postDiff(int gen, String path, String diff) {
        mMain.post(() -> {
            if (gen != mGeneration || !mRunning) return;
            mItems.add(new Item(ITEM_DIFF, (path == null ? "" : path) + "\n"
                + (diff == null ? "" : diff)));
            notifyListeners();
        });
    }

    private boolean requestApproval(final int gen, String tool, String args) {
        if (gen != mGeneration || !mRunning) return false;
        final ApprovalGate gate = new ApprovalGate(tool, args);
        mMain.post(() -> {
            if (gen != mGeneration || !mRunning) return;
            boolean expired;
            synchronized (gate) {
                expired = gate.result != null;
            }
            if (expired) return;
            mApproval = gate;
            String preview = gate.args.replace('\n', ' ').trim();
            if (preview.length() > 70) preview = preview.substring(0, 70) + "…";
            AgentForegroundService.update(mApp, "Agent butuh persetujuan",
                gate.tool + (preview.isEmpty() ? "" : " · " + preview));
            notifyListeners();
        });
        long deadline = System.currentTimeMillis() + 120000L;
        synchronized (gate) {
            while (gate.result == null) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) {
                    gate.result = false;
                    break;
                }
                try {
                    gate.wait(Math.min(250L, left));
                } catch (InterruptedException e) {
                    gate.result = false;
                    break;
                }
            }
        }
        final boolean allowed = gate.result != null && gate.result;
        mMain.post(() -> {
            if (mApproval == gate) {
                mApproval = null;
                if (gen == mGeneration && mRunning) {
                    AgentForegroundService.update(mApp, "Agent lagi kerja",
                        "Ketuk untuk membuka, atau berhenti dari sini.");
                }
                notifyListeners();
            }
        });
        return allowed;
    }

    /**
     * Keep the run's activity log and diff cards in the saved transcript so
     * review (and Undo) still work after the run finishes or the screen is
     * reopened. UI-only entries are skipped when building model context.
     */
    private void persistRunDetails(String chatId, List<Item> items) {
        try {
            List<AgentMemory.Turn> extra = new ArrayList<>();
            for (Item item : items) {
                if (item.kind == ITEM_STEP) {
                    extra.add(new AgentMemory.Turn("step", item.text));
                } else if (item.kind == ITEM_DIFF) {
                    extra.add(new AgentMemory.Turn("diff", item.text));
                }
            }
            if (extra.isEmpty()) return;
            List<AgentMemory.Turn> transcript = AgentMemory.loadChat(mApp, chatId);
            int insertAt = transcript.size();
            if (insertAt > 0
                    && "assistant".equals(transcript.get(insertAt - 1).role)) {
                insertAt--;
            }
            transcript.addAll(insertAt, extra);
            AgentMemory.saveChat(mApp, chatId, transcript);
        } catch (Exception ignored) {
        }
    }

    private void finishRun(int gen, String reply) {
        if (gen != mGeneration) return;
        mMain.removeCallbacks(mStreamNotifyRunnable);
        mStreamNotifyScheduled = false;
        List<Item> finishedItems = new ArrayList<>(mItems);
        mRunning = false;
        mApproval = null;
        clearStreamingState();
        mThinkingSlow = false;
        mCancelToken = null;
        AgnesAgent.cancelRequested = false;
        mItems.clear();
        boolean discard = !mDiscardChatId.isEmpty() && mDiscardChatId.equals(mChatId);
        if (!discard && !finishedItems.isEmpty()) {
            persistRunDetails(mChatId, finishedItems);
        }
        AgentTools.progressListener = null;
        AgnesAgent.approvalHandler = null;
        AgnesAgent.planMode = false;
        // Close any interactive "Agent: ..." terminal tabs opened during
        // this run; never leaves tabs behind.
        try {
            AgentTools.closeAgentSessions(mService);
        } catch (Exception ignored) {
        }
        if (discard) {
            AgentMemory.deleteChat(mApp, mDiscardChatId);
            mDiscardChatId = "";
        }
        unbindTermuxService();
        AgentForegroundService.stop(mApp);
        notifyListeners();
    }
}
