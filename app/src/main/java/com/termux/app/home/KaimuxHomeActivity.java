package com.termux.app.home;

import android.annotation.SuppressLint;

import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.termux.R;
import com.termux.app.TermuxActivity;
import com.termux.app.activities.SettingsActivity;
import com.termux.shared.activity.media.AppCompatActivityUtils;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.shell.TermuxShellManager;
import com.termux.shared.termux.shell.command.runner.terminal.TermuxSession;
import com.termux.shared.theme.NightMode;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;

/**
 * Kaimux home. The terminal is the product; this screen is a launcher for it and
 * for the phone-local tools that surround it.
 */
public class KaimuxHomeActivity extends AppCompatActivity {

    private static final String HOME_PREFS = "kaimux_home";
    private static final String PREF_WALLPAPER = "wallpaper_uri";
    private static final String PREF_PORTRAIT = "portrait_uri";
    private static final String PREF_PORTRAIT_SCALE = "portrait_scale";
    private static final String PREF_PORTRAIT_OFFSET_X = "portrait_offset_x";
    private static final String PREF_PORTRAIT_OFFSET_Y = "portrait_offset_y";

    private final HomeUiState mUiState = new HomeUiState();
    private UpdateChecker.UpdateInfo mPendingUpdate;
    private final List<String> mSessionTitles = new ArrayList<>();
    private int mSessionIndexShown;
    private long mLastStatusRefreshMs;
    private int mStatusGeneration;
    private final android.os.Handler mHandler =
        new android.os.Handler(android.os.Looper.getMainLooper());
    private final List<Track> mHomeQueue = new ArrayList<>();
    private int mHomeQueueIndex;
    private final List<Track> mHomeHistory = new ArrayList<>();
    private final List<Track> mHomeSuggest = new ArrayList<>();

    /** Ticks the home card once a second while playback runs (progress + status). */
    private final Runnable mMusicTicker = new Runnable() {
        @Override
        public void run() {
            refreshHomeMusicTick();
            mHandler.postDelayed(this, 1000L);
        }
    };
    private TextView mStatusChip;
    private TextView mGitHubChip;
    private TextView mGitHubBody;
    private TextView mGitHubHint;
    private TextView mUpdateSummary;
    private LinearLayout mStatusRows;
    private LinearLayout mRecentRows;
    private TextView mRecentEmpty;
    private TextView mTileMusicBody;
    private TextView mTileAiBody;

    private final BroadcastReceiver mBatteryReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            // ACTION_BATTERY_CHANGED fires often; status rows do not need
            // rebuilding more than once every few seconds.
            if (System.currentTimeMillis() - mLastStatusRefreshMs < 5000) return;
            refreshStatus();
        }
    };

    private final ActivityResultLauncher<String[]> mWallpaperPicker =
        registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
            if (uri == null) return;
            try {
                getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {}
            String previous = homePrefs().getString(PREF_WALLPAPER, null);
            if (previous != null && !previous.equals(uri.toString()))
                releaseWallpaperPermission(previous);
            homePrefs().edit().putString(PREF_WALLPAPER, uri.toString()).apply();
            loadWallpaper();
        });

    private SharedPreferences homePrefs() {
        return getSharedPreferences(HOME_PREFS, MODE_PRIVATE);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        com.termux.app.home.Kaimux2026.INSTANCE.applyGlassOverlay(this);
        AppCompatActivityUtils.setNightMode(this, NightMode.getAppNightMode().getName(), true);
        androidx.compose.ui.platform.ComposeView composeView = new androidx.compose.ui.platform.ComposeView(this);
        setContentView(composeView);
        com.termux.app.home.BlurFocus.enter(this);
        KaimuxSystemBars.apply(this);
        biometricGate();

        KaimuxHomeCompose.bind(composeView, mUiState, new HomeUiCallbacks() {
            @Override public void onOpenTerminal() { openTerminal(); }
            @Override public void onCycleSession() { cycleSession(); }
            @Override public void onPickWallpaper() {
                mWallpaperPicker.launch(new String[]{"image/*"});
            }
            @Override public void onOpenPhotoSettings() {
                startActivity(new Intent(KaimuxHomeActivity.this, SettingsActivity.class));
            }
            @Override public void onOpenFiles() { openFiles(); }
            @Override public void onOpenVault() {
                startActivity(new android.content.Intent(
                    KaimuxHomeActivity.this, VaultActivity.class));
            }
            @Override public void onOpenLog() {
                startActivity(new android.content.Intent(
                    KaimuxHomeActivity.this, LogActivity.class));
            }
            @Override public void onOpenSftp() {
                startActivity(new android.content.Intent(
                    KaimuxHomeActivity.this, SftpActivity.class));
            }
            @Override public void onOpenSsh() {
                startActivity(new android.content.Intent(
                    KaimuxHomeActivity.this, SshManagerActivity.class));
            }
            @Override public void onOpenMusic() { openMusic(); }
            @Override public void onOpenGitHub() { openGitHub(); }
            @Override public void onOpenAi() {
                com.termux.app.home.BlurFocus.exitThen(KaimuxHomeActivity.this,
                    () -> startActivity(new Intent(KaimuxHomeActivity.this, AiActivity.class)));
            }
            @Override public void onRunPkgUpdate() {
                confirmAndRunCommand("pkg update && pkg upgrade");
            }
            @Override public void onCheckUpdate() {
                if (mPendingUpdate != null) UpdateFlow.showUpdateDialog(KaimuxHomeActivity.this, mPendingUpdate);
                else checkUpdates(false);
            }
            @Override public void onOpenSettings() {
                startActivity(new Intent(KaimuxHomeActivity.this, SettingsActivity.class));
            }
            @Override public void onLaunchAction(String action) { launchAction(action); }
            @Override public void onLauncherChanged(List<HomeLauncher.Item> items) {
                HomeLauncher.save(KaimuxHomeActivity.this, items);
                mUiState.setLauncherItems(items);
            }
            @Override public void onMusicToggle() { toggleHomeMusic(); }
            @Override public void onMusicPlayTrack(Track track) { playHomeTrack(track); }
        });

        mUiState.setLauncherItems(HomeLauncher.load(this));
        refreshGreeting();
        loadHomePortrait();
        maybeShowOnboarding();
        handleOpenExtra(getIntent());
        loadWallpaper();
        checkUpdates(true);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        com.termux.app.home.BlurFocus.enter(this);
        setIntent(intent);
        handleOpenExtra(intent);
    }

    /** App shortcut / widget entry: kaimux_open=music|ai|settings|files. */
    private void handleOpenExtra(Intent intent) {
        if (intent == null) return;
        String open = intent.getStringExtra("kaimux_open");
        if (open == null) return;
        intent.removeExtra("kaimux_open");
        switch (open) {
            case "music": openMusic(); break;
            case "ai": startActivity(new Intent(this, AiActivity.class)); break;
            case "settings": startActivity(new Intent(this, SettingsActivity.class)); break;
            case "files": openFiles(); break;
            default: break;
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        registerReceiver(mBatteryReceiver, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
    }

    @Override
    protected void onStop() {
        try {
            unregisterReceiver(mBatteryReceiver);
        } catch (Exception ignored) {}
        super.onStop();
    }

    private long mLastUpdateCheckMs;

    @Override
    protected void onResume() {
        super.onResume();
        long nowMs = android.os.SystemClock.elapsedRealtime();
        if (nowMs - mLastUpdateCheckMs > 60_000L) {
            mLastUpdateCheckMs = nowMs;
            checkUpdates(true);
        }
        refreshGreeting();
        loadHomePortrait();
        refreshSessions();
        // Shell manager may bind after Home resumes; refresh once more.
        getWindow().getDecorView().postDelayed(this::refreshSessions, 800);
        refreshRecentFiles();
        refreshHomeMusic();
        mHandler.removeCallbacks(mMusicTicker);
        mHandler.postDelayed(mMusicTicker, 1000L);
        refreshAiTile();
        refreshGitHub();
        refreshStatus();
        new Thread(() -> GitHubAuth.syncTerminalToken(getApplicationContext()),
            "kaimux-token-sync").start();
    }

    @Override
    protected void onPause() {
        mHandler.removeCallbacks(mMusicTicker);
        super.onPause();
    }

    @SuppressLint("MissingSuperCall") // intentional: custom back handling
    @Override
    public void onBackPressed() {
        if (mUiState.getAddPickerFor() != null) {
            mUiState.setAddPickerFor(null);
            return;
        }
        if (mUiState.getMovePickerId() != null) {
            mUiState.setMovePickerId(null);
            return;
        }
        if (mUiState.getEditTileId() != null) {
            mUiState.setEditTileId(null);
            return;
        }
        if (mUiState.getOpenFolderId() != null) {
            mUiState.setOpenFolderId(null);
            return;
        }
        if (mUiState.isMoreOpen()) {
            mUiState.setMoreOpen(false);
            return;
        }
        if (mUiState.getEditLayout()) {
            mUiState.setEditLayout(false);
            return;
        }
        moveTaskToBack(true);
    }

    private void launchAction(String action) {
        if (action == null) return;
        switch (action) {
            case "terminal": openTerminal(); break;
            case "ssh": startActivity(new Intent(this, SshManagerActivity.class)); break;
            case "services": startActivity(new Intent(this, ServicesActivity.class)); break;
            case "log": startActivity(new Intent(this, LogActivity.class)); break;
            case "vault": startActivity(new Intent(this, VaultActivity.class)); break;
            case "files": openFiles(); break;
            case "sftp": startActivity(new Intent(this, SftpActivity.class)); break;
            case "github": openGitHub(); break;
            case "ai":
                com.termux.app.home.BlurFocus.exitThen(this,
                    () -> startActivity(new Intent(this, AiActivity.class)));
                break;
            case "music": openMusic(); break;
            case "settings":
                startActivity(new Intent(this, SettingsActivity.class));
                break;
            default: break;
        }
    }

    /** Home play button: pause/resume live playback, otherwise start the last queue. */
    private void toggleHomeMusic() {
        if (MusicPlayerService.isPlayingNow()) {
            MusicPlayerService.command(this, MusicPlayerService.ACTION_PAUSE);
        } else if (MusicPlayerService.currentTrackNow() != null) {
            MusicPlayerService.command(this, MusicPlayerService.ACTION_PLAY);
        } else if (!mHomeQueue.isEmpty()) {
            MusicPlayerService.playQueue(this, new ArrayList<>(mHomeQueue), mHomeQueueIndex);
        } else if (!mHomeHistory.isEmpty()) {
            MusicPlayerService.playQueue(this, new ArrayList<>(mHomeHistory), 0);
        } else {
            openMusic();
            return;
        }
        mHandler.postDelayed(this::refreshHomeMusic, 600L);
    }

    /** Row tap in Antrean/Saran: play it in its own list, stay on Home. */
    private void playHomeTrack(Track track) {
        if (track == null) return;
        int inQueue = indexOfTrack(mHomeQueue, track);
        if (inQueue >= 0) {
            MusicPlayerService.playQueue(this, new ArrayList<>(mHomeQueue), inQueue);
        } else {
            int inSuggest = indexOfTrack(mHomeSuggest, track);
            if (inSuggest < 0) return;
            MusicPlayerService.playQueue(this, new ArrayList<>(mHomeSuggest), inSuggest);
        }
        mHandler.postDelayed(this::refreshHomeMusic, 600L);
    }

    private static int indexOfTrack(List<Track> list, Track target) {
        if (list == null || target == null) return -1;
        String key = target.stableKey();
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).stableKey().equals(key)) return i;
        }
        return -1;
    }

    private static boolean containsTrack(List<Track> list, Track target) {
        return indexOfTrack(list, target) >= 0;
    }

    /**
     * Home music card: live service state when playing, otherwise the saved
     * playback position, otherwise the last track in history. Antrean is the
     * real upcoming queue; Saran is local favorites/history ranked by vibe.
     */
    private void refreshHomeMusic() {
        Track playing = MusicPlayerService.currentTrackNow();
        boolean livePlaying = MusicPlayerService.isPlayingNow();
        MusicPlaybackState.State saved = MusicPlaybackState.hasSaved(this)
            ? MusicPlaybackState.load(this) : null;
        mHomeHistory.clear();
        mHomeHistory.addAll(MusicHistory.all(this));

        Track current = null;
        List<Track> queue = new ArrayList<>();
        int queueIndex = 0;
        long positionMs = 0L;
        long durationMs = 0L;

        if (playing != null) {
            current = playing;
            positionMs = MusicPlayerService.positionNow();
            durationMs = MusicPlayerService.durationNow();
            if (durationMs <= 0) durationMs = playing.durationMs;
            if (saved != null && !saved.tracks.isEmpty()) {
                queue = new ArrayList<>(saved.tracks);
                queueIndex = Math.max(0, Math.min(saved.index, queue.size() - 1));
            } else {
                queue.add(playing);
                queueIndex = 0;
            }
        } else if (saved != null && !saved.tracks.isEmpty()
            && saved.index >= 0 && saved.index < saved.tracks.size()) {
            queue = new ArrayList<>(saved.tracks);
            queueIndex = saved.index;
            current = queue.get(queueIndex);
            positionMs = saved.positionMs;
            durationMs = current.durationMs;
        } else if (!mHomeHistory.isEmpty()) {
            queue = new ArrayList<>(mHomeHistory);
            queueIndex = 0;
            current = queue.get(0);
            durationMs = current.durationMs;
        }

        mHomeQueue.clear();
        mHomeQueue.addAll(queue);
        mHomeQueueIndex = queueIndex;

        List<Track> upcoming = new ArrayList<>();
        if (queue.size() > 1) {
            for (int i = queueIndex + 1; i < queue.size() && upcoming.size() < 5; i++) {
                upcoming.add(queue.get(i));
            }
            for (int i = 0; i < queueIndex && upcoming.size() < 5; i++) {
                upcoming.add(queue.get(i));
            }
        }
        mUiState.setMusicUpcoming(upcoming);

        mHomeSuggest.clear();
        mHomeSuggest.addAll(homeSuggestions(current, queue));
        mUiState.setMusicSuggest(new ArrayList<>(mHomeSuggest));

        mUiState.setMusicTrack(current);
        mUiState.setMusicPlaying(livePlaying);
        mUiState.setMusicPositionMs(positionMs);
        mUiState.setMusicDurationMs(durationMs);
    }

    /** Cheap per-second update while the service is live. */
    private void refreshHomeMusicTick() {
        Track playing = MusicPlayerService.currentTrackNow();
        if (playing == null) return;
        Track shown = mUiState.getMusicTrack();
        if (shown == null || !shown.stableKey().equals(playing.stableKey())) {
            refreshHomeMusic();
            return;
        }
        mUiState.setMusicPlaying(MusicPlayerService.isPlayingNow());
        mUiState.setMusicPositionMs(MusicPlayerService.positionNow());
        int duration = MusicPlayerService.durationNow();
        mUiState.setMusicDurationMs(duration > 0 ? duration : playing.durationMs);
    }

    private List<Track> homeSuggestions(Track seed, List<Track> queue) {
        List<Track> candidates = new ArrayList<>();
        for (Track track : MusicFavorites.all(this)) {
            if (!containsTrack(candidates, track)) candidates.add(track);
        }
        for (Track track : mHomeHistory) {
            if (!containsTrack(candidates, track)) candidates.add(track);
        }
        if (seed == null) {
            return new ArrayList<>(candidates.subList(0, Math.min(5, candidates.size())));
        }
        java.util.Set<String> exclude = new java.util.HashSet<>();
        for (Track track : queue) {
            exclude.add(track.stableKey());
            exclude.add(UnifiedMusicProvider.key(track));
        }
        java.util.Map<String, Double> affinity = UnifiedMusicProvider.artistAffinity(
            MusicFavorites.all(this), mHomeHistory);
        return MusicVibe.rankRadio(seed, candidates, exclude, null, affinity, 5, "");
    }

    /**
     * First-run gate: a fresh install sees the welcome once. Anyone with a
     * sign of prior use (nickname, wallpaper, GitHub link, installed
     * bootstrap) is an existing user and never sees it.
     */
    private void maybeShowOnboarding() {
        if (homePrefs().getBoolean(OnboardingActivity.PREF_ONBOARDING_DONE, false)) return;
        String name = MusicProviders.profileName(this);
        boolean existingUser = !name.isEmpty()
            || homePrefs().contains(PREF_WALLPAPER)
            || GitHubAuth.isConnected(this)
            || !getSharedPreferences("kaimux_music", MODE_PRIVATE).getAll().isEmpty()
            || !getSharedPreferences("kaimux_editor", MODE_PRIVATE).getAll().isEmpty()
            || !getSharedPreferences("kaimux_github", MODE_PRIVATE).getAll().isEmpty()
            || new File(TermuxConstants.TERMUX_HOME_DIR_PATH).isDirectory()
            || new File(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH).isDirectory();
        if (existingUser) {
            homePrefs().edit()
                .putBoolean(OnboardingActivity.PREF_ONBOARDING_DONE, true).apply();
            return;
        }
        startActivity(new Intent(this, OnboardingActivity.class));
    }

    private void refreshGreeting() {
        String formatted = new java.text.SimpleDateFormat(
            "EEEE, d MMM yyyy", new java.util.Locale("id", "ID"))
            .format(new java.util.Date());
        mUiState.setDateText(formatted.toUpperCase(new java.util.Locale("id", "ID")));
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        int base = hour >= 5 && hour < 11 ? R.string.kaimux_music_greeting_morning
            : hour >= 11 && hour < 15 ? R.string.kaimux_music_greeting_afternoon
            : hour >= 15 && hour < 19 ? R.string.kaimux_greeting_sore
            : R.string.kaimux_music_greeting_evening;
        String name = MusicProviders.profileName(this);
        if (name.isEmpty()) name = "Kaii";
        mUiState.setGreetingText(getString(base) + " " + name);
    }

    private void cycleSession() {
        if (mSessionTitles.size() < 2) return;
        mSessionIndexShown = (mSessionIndexShown + 1) % mSessionTitles.size();
        renderSessionSheet();
    }

    private void renderSessionSheet() {
        if (mSessionTitles.isEmpty()) {
            mUiState.setActiveSessionTitle(getString(R.string.kaimux_sessions_none_title));
            mUiState.setActiveSessionCmd(getString(R.string.kaimux_sessions_cmd_empty));
            mUiState.setActiveSessionMeta(getString(R.string.kaimux_sessions_none_footer));
            mUiState.setActiveSessionPid("");
            mUiState.setNextSessionTitle("");
            mUiState.setNextSessionMeta("");
            return;
        }
        if (mSessionIndexShown >= mSessionTitles.size()) mSessionIndexShown = 0;
        String title = mSessionTitles.get(mSessionIndexShown);
        mUiState.setActiveSessionTitle(title);
        mUiState.setActiveSessionCmd("$ " + title);
        String runningText = getResources().getQuantityString(
            R.plurals.kaimux_sessions_running, mSessionTitles.size(),
            IdFormat.number(mSessionTitles.size()));
        mUiState.setActiveSessionMeta(runningText + " · " + (mSessionIndexShown + 1) + "/" + mSessionTitles.size() + " lembar");
        mUiState.setActiveSessionPid((mSessionIndexShown + 1) + "/" + mSessionTitles.size());
        if (mSessionTitles.size() > 1) {
            int nextIdx = (mSessionIndexShown + 1) % mSessionTitles.size();
            mUiState.setNextSessionTitle(mSessionTitles.get(nextIdx));
            mUiState.setNextSessionMeta((nextIdx + 1) + "/" + mSessionTitles.size());
        } else {
            mUiState.setNextSessionTitle("");
            mUiState.setNextSessionMeta("");
        }
    }

    private void openTerminal() {
        com.termux.app.home.BlurFocus.exitThen(this,
            () -> startActivity(new Intent(this, TermuxActivity.class)));
    }

    private void confirmAndRunCommand(String command) {
        KaimuxDialogs.materialBuilder(this)
            .setTitle("Jalankan perintah?")
            .setMessage(command)
            .setPositiveButton("Jalankan", (d, w) -> openTerminalWithCommand(command))
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void openTerminalWithCommand(String command) {
        Intent intent = new Intent(this, TermuxActivity.class);
        intent.putExtra(TermuxActivity.EXTRA_QUICK_COMMAND, command);
        startActivity(intent);
    }

    private void openMusic() {
        com.termux.app.home.BlurFocus.exitThen(this,
            () -> startActivity(new Intent(this, MusicActivity.class)));
    }

    /** Agent tile body: configured assistant or the honest setup hint. */
    private void refreshAiTile() {
        if (mTileAiBody == null) return;
        AiProfile active = AiProviderStore.active(this);
        if (active.isConfigured()) {
            mTileAiBody.setText("Siap · " + active.displayAssistantName() + " (" + AiProfile.displayLabel(active.model) + ")");
        } else {
            mTileAiBody.setText("Multi-provider Agent · Tap untuk atur");
        }
    }

    private void openFiles() {
        Intent intent = new Intent(this, FileBrowserActivity.class);
        intent.putExtra(FileBrowserActivity.EXTRA_START_PATH,
            TermuxConstants.TERMUX_HOME_DIR_PATH);
        com.termux.app.home.BlurFocus.exitThen(this, () -> startActivity(intent));
    }

    private void openGitHub() {
        Class<?> target = GitHubAuth.isConnected(this)
            ? GitHubActivity.class : GitHubConnectActivity.class;
        com.termux.app.home.BlurFocus.exitThen(this,
            () -> startActivity(new Intent(this, target)));
    }


    /** Operate entry point: stacked sheet shows real running sessions,
     *  "Ganti lembar" cycles them, tap front card to resume. */
    private void refreshSessions() {
        List<TermuxSession> sessions = Collections.emptyList();
        TermuxShellManager manager = TermuxShellManager.getShellManager();
        if (manager != null && manager.mTermuxSessions != null)
            sessions = new ArrayList<>(manager.mTermuxSessions);

        mSessionTitles.clear();
        for (int i = 0; i < sessions.size(); i++) {
            String title = null;
            try {
                title = sessions.get(i).getTerminalSession().getTitle();
            } catch (Exception ignored) {}
            if (title == null || title.trim().isEmpty())
                title = getString(R.string.session_default_name, i + 1);
            mSessionTitles.add(title.trim());
        }
        if (mSessionIndexShown >= mSessionTitles.size()) mSessionIndexShown = 0;

        mUiState.setSessionCount(mSessionTitles.size());
        mUiState.setCanCycleSession(mSessionTitles.size() > 1);
        renderSessionSheet();
    }

    /** Recent files under ~/ (depth 2, hidden dirs skipped), newest first. */
    private void refreshRecentFiles() {
        if (mRecentRows == null) return;
        new Thread(() -> {
            List<File> found = new ArrayList<>();
            collectRecent(new File(TermuxConstants.TERMUX_HOME_DIR_PATH), 0, found);
            Collections.sort(found, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            List<File> top = found.size() > 4 ? found.subList(0, 4) : found;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                mRecentRows.removeAllViews();
                mRecentEmpty.setVisibility(top.isEmpty() ? View.VISIBLE : View.GONE);
                String home = TermuxConstants.TERMUX_HOME_DIR_PATH;
                for (File file : top) {
                    String path = file.getAbsolutePath();
                    String rel = path.startsWith(home) ? "~" + path.substring(home.length()) : path;
                    TextView row = new TextView(this);
                    row.setText(file.getName() + "\n" + rel);
                    row.setTextColor(resolveThemeColor(
                        com.google.android.material.R.attr.colorOnSurface));
                    row.setTextSize(13);
                    row.setMaxLines(3);
                    row.setMinHeight((int) (48 * getResources().getDisplayMetrics().density));
                    row.setContentDescription(file.getName() + ", " + rel);
                    row.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    int pad = (int) (9 * getResources().getDisplayMetrics().density);
                    row.setPadding(0, pad, 0, pad);
                    row.setClickable(true);
                    row.setFocusable(true);
                    row.setOnClickListener(v -> openRecentFile(file));
                    mRecentRows.addView(row);
                }
            });
        }, "kaimux-recent-files").start();
    }

    private void collectRecent(File dir, int depth, List<File> out) {
        if (depth > 2 || out.size() > 200) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (child.getName().startsWith(".")) continue;
            if (child.isDirectory()) collectRecent(child, depth + 1, out);
            else if (child.isFile()) out.add(child);
        }
    }

    private void openRecentFile(File file) {
        String name = file.getName().toLowerCase();
        boolean text = name.endsWith(".txt") || name.endsWith(".md") || name.endsWith(".json")
            || name.endsWith(".xml") || name.endsWith(".java") || name.endsWith(".kt")
            || name.endsWith(".py") || name.endsWith(".js") || name.endsWith(".sh")
            || name.endsWith(".properties") || name.endsWith(".gradle") || name.endsWith(".toml")
            || name.endsWith(".yaml") || name.endsWith(".yml") || !name.contains(".");
        if (text) {
            Intent intent = new Intent(this, TextEditorActivity.class);
            intent.putExtra(TextEditorActivity.EXTRA_FILE_PATH, file.getAbsolutePath());
            startActivity(intent);
        } else {
            Intent intent = new Intent(this, FileBrowserActivity.class);
            File parent = file.getParentFile();
            intent.putExtra(FileBrowserActivity.EXTRA_START_PATH,
                parent != null ? parent.getAbsolutePath() : TermuxConstants.TERMUX_HOME_DIR_PATH);
            startActivity(intent);
        }
    }

    private void refreshGitHub() {
        if (mGitHubHint == null || mGitHubChip == null || mGitHubBody == null) return;
        boolean connected = GitHubAuth.isConnected(this);
        mGitHubHint.setVisibility(connected ? View.VISIBLE : View.GONE);

        if (!connected) {
            mGitHubChip.setText(R.string.kaimux_github_not_linked);
            mGitHubBody.setText(R.string.kaimux_github_disconnected_body);
            if (mStatusChip != null) mStatusChip.setText(R.string.kaimux_status_ready);
            return;
        }

        String login = GitHubAuth.getLogin(this);
        int repos = GitHubAuth.getPublicRepos(this);
        int followers = GitHubAuth.getFollowers(this);
        String summary = getString(R.string.kaimux_github_summary,
            getResources().getQuantityString(R.plurals.kaimux_github_repo_count, repos, IdFormat.number(repos)),
            getResources().getQuantityString(R.plurals.kaimux_github_follower_count, followers, IdFormat.number(followers)));
        mGitHubChip.setText(R.string.kaimux_github_linked);
        mGitHubBody.setText(getString(R.string.kaimux_github_connected, login) + "\n" + summary
            + "\n" + getString(R.string.kaimux_github_terminal_ready));
    }

    private void copyGitHubTokenPath() {
        ClipboardManager clipboard =
            (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("Kaimux GitHub token path",
                "~/.config/kaimux/github_token"));
        }
        Toast.makeText(this, R.string.kaimux_github_token_copied, Toast.LENGTH_SHORT).show();
    }

    private void refreshStatus() {
        if (mStatusRows == null) return;
        mLastStatusRefreshMs = System.currentTimeMillis();
        final int generation = ++mStatusGeneration;
        // Snapshot reads StatFs/ActivityManager/network; keep it off the
        // main thread so cold start and resume stay responsive.
        new Thread(() -> {
            List<DeviceStatus.Item> items = DeviceStatus.snapshot(this);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || generation != mStatusGeneration) return;
                renderStatus(items);
            });
        }, "kaimux-status").start();
    }

    private void renderStatus(List<DeviceStatus.Item> items) {
        mStatusRows.removeAllViews();
        int primary = resolveThemeColor(com.google.android.material.R.attr.colorPrimary);
        int error = resolveThemeColor(com.google.android.material.R.attr.colorError);

        for (DeviceStatus.Item item : items) {
            View row = getLayoutInflater().inflate(R.layout.view_kaimux_status_row,
                mStatusRows, false);
            ((TextView) row.findViewById(R.id.status_label)).setText(item.label);
            ((TextView) row.findViewById(R.id.status_value)).setText(item.value);
            android.widget.ProgressBar bar = row.findViewById(R.id.status_bar);
            if (item.progress >= 0) {
                bar.setVisibility(View.VISIBLE);
                bar.setProgress(Math.max(0, Math.min(100, item.progress)));
                bar.setProgressTintList(android.content.res.ColorStateList.valueOf(primary));
            }
            mStatusRows.addView(row);
        }

        View dot = null;
        if (dot != null) {
            Drawable background = dot.getBackground();
            if (background != null) {
                boolean offline = false;
                for (DeviceStatus.Item item : items) {
                    if (getString(R.string.kaimux_status_network).equals(item.label) && item.value.contains("offline"))
                        offline = true;
                }
                background.setTint(offline ? error : primary);
            }
        }
    }

    private int resolveThemeColor(int attr) {
        TypedValue value = new TypedValue();
        if (getTheme().resolveAttribute(attr, value, true)) return value.data;
        return Color.GRAY;
    }

    private void refreshUpdateSummary() {
        if (mUpdateSummary == null) return;
        mUpdateSummary.setText(getString(R.string.kaimux_update_summary,
            UpdateChecker.installedVersion(this)));
    }

    private void checkUpdates(boolean silent) {
        UpdateFlow.checkAndShow(this, silent, info -> {
            mPendingUpdate = info.newer ? info : null;
            mUiState.setUpdateAvailableTag(info.newer ? info.tag : null);
        });
    }

    private void loadWallpaper() {
        String value = homePrefs().getString(PREF_WALLPAPER, null);
        if (value == null || value.isEmpty()) {
            mUiState.setWallpaperBitmap(null);
            return;
        }

        final String requested = value;
        new Thread(() -> {
            Bitmap bitmap = decodeWallpaper(Uri.parse(requested));
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (!requested.equals(homePrefs().getString(PREF_WALLPAPER, null))) return;
                if (bitmap == null) {
                    homePrefs().edit().remove(PREF_WALLPAPER).apply();
                    releaseWallpaperPermission(requested);
                    mUiState.setWallpaperBitmap(null);
                    Toast.makeText(this, R.string.kaimux_wallpaper_failed, Toast.LENGTH_SHORT).show();
                    return;
                }
                mUiState.setWallpaperBitmap(bitmap);
            });
        }, "kaimux-wallpaper").start();
    }

    private void releaseWallpaperPermission(String value) {
        try {
            getContentResolver().releasePersistableUriPermission(Uri.parse(value),
                Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {}
    }

    private Bitmap decodeWallpaper(Uri uri) {
        return decodeSampled(uri, 1600);
    }

    private Bitmap decodeSampled(Uri uri, int maxDim) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(in, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

            int sample = 1;
            while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim)
                sample *= 2;

            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                return BitmapFactory.decodeStream(in, null, options);
            }
        } catch (Exception e) {
            return null;
        }
    }

    private void loadHomePortrait() {
        SharedPreferences prefs = homePrefs();
        mUiState.setPortraitScale(clamp(prefs.getFloat(PREF_PORTRAIT_SCALE, 1f), 0.6f, 1.8f));
        mUiState.setPortraitOffsetX(clamp(prefs.getFloat(PREF_PORTRAIT_OFFSET_X, 0f), -40f, 40f));
        mUiState.setPortraitOffsetY(clamp(prefs.getFloat(PREF_PORTRAIT_OFFSET_Y, 0f), -40f, 40f));
        String value = prefs.getString(PREF_PORTRAIT, null);
        if (value == null || value.isEmpty()) {
            mUiState.setPortraitBitmap(null);
            return;
        }
        final String requested = value;
        new Thread(() -> {
            Bitmap bitmap = decodeSampled(Uri.parse(requested), 1200);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (!requested.equals(homePrefs().getString(PREF_PORTRAIT, null))) return;
                if (bitmap == null) {
                    homePrefs().edit().remove(PREF_PORTRAIT).apply();
                    mUiState.setPortraitBitmap(null);
                    return;
                }
                mUiState.setPortraitBitmap(bitmap);
            });
        }, "kaimux-portrait").start();
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }


    // Kunci biometrik Setelan: prompt on app open when enabled + supported.
    private void biometricGate() {
        android.content.SharedPreferences settings = SettingsExtras.prefs(this);
        if (!settings.getBoolean(SettingsExtras.KEY_BIOMETRIC, false)) return;
        int canAuth = androidx.biometric.BiometricManager.from(this).canAuthenticate(
            androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
                | androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL);
        if (canAuth != androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS) return;
        androidx.biometric.BiometricPrompt prompt = new androidx.biometric.BiometricPrompt(
            this, androidx.core.content.ContextCompat.getMainExecutor(this),
            new androidx.biometric.BiometricPrompt.AuthenticationCallback() {
                @Override
                public void onAuthenticationError(int errorCode, CharSequence errString) {
                    finish();
                }
            });
        prompt.authenticate(new androidx.biometric.BiometricPrompt.PromptInfo.Builder()
            .setTitle("Buka Kaimux")
            .setAllowedAuthenticators(
                androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
                    | androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            .build());
    }
}
