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

    private ImageView mWallpaper;
    private View mScrim;
    private TextView mStatusChip;
    private TextView mGitHubChip;
    private TextView mGitHubBody;
    private TextView mGitHubHint;
    private TextView mUpdateSummary;
    private LinearLayout mStatusRows;
    private TextView mSessionsTitle;
    private TextView mSessionTitle;
    private TextView mSessionMeta;
    private TextView mSessionCmd;
    private TextView mSessionIndex;
    private TextView mCycleSession;
    private View mSheetBack1;
    private TextView mSheetBack1Title;
    private TextView mSheetBack1Meta;
    private View mSheetBack2;
    private TextView mOrbLabel;
    private TextView mOrbCount;
    private View mMoreSheet;
    private final List<String> mSessionTitles = new ArrayList<>();
    private int mSessionIndexShown;
    private LinearLayout mRecentRows;
    private TextView mRecentEmpty;
    private TextView mTileMusicBody;
    private TextView mTileAiBody;
    private View mOpenTerminal;
    private View mUpdateCheck;
    private TextView mUpdateLabel;
    private TextView mWallpaperReset;

    private long mLastStatusRefreshMs;
    private int mStatusGeneration;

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
        setContentView(R.layout.activity_kaimux_home);
        KaimuxSystemBars.apply(this);

        mWallpaper = findViewById(R.id.home_wallpaper);
        mScrim = findViewById(R.id.home_scrim);
        mStatusChip = findViewById(R.id.home_status_chip);
        mGitHubChip = findViewById(R.id.home_github_chip);
        mGitHubBody = findViewById(R.id.home_github_body);
        mGitHubHint = findViewById(R.id.home_github_hint);
        mUpdateSummary = findViewById(R.id.home_update_summary);
        mStatusRows = findViewById(R.id.home_status_rows);
        mSessionsTitle = findViewById(R.id.home_sessions_title);
        mSessionTitle = findViewById(R.id.home_session_title);
        mSessionMeta = findViewById(R.id.home_session_meta);
        mSessionCmd = findViewById(R.id.home_session_cmd);
        mSessionIndex = findViewById(R.id.home_session_index);
        mCycleSession = findViewById(R.id.home_cycle_session);
        mSheetBack1 = findViewById(R.id.home_sheet_back1);
        mSheetBack1Title = findViewById(R.id.home_sheet_back1_title);
        mSheetBack1Meta = findViewById(R.id.home_sheet_back1_meta);
        mSheetBack2 = findViewById(R.id.home_sheet_back2);
        mOrbLabel = findViewById(R.id.home_orb_label);
        mOrbCount = findViewById(R.id.home_orb_count);
        mMoreSheet = findViewById(R.id.home_more_sheet);
        mRecentRows = findViewById(R.id.home_recent_rows);
        mRecentEmpty = findViewById(R.id.home_recent_empty);
        mTileMusicBody = findViewById(R.id.home_tile_music_body);
        mTileAiBody = findViewById(R.id.home_tile_ai_body);
        mOpenTerminal = findViewById(R.id.home_open_terminal);
        mUpdateCheck = findViewById(R.id.home_update_check);
        mUpdateLabel = findViewById(R.id.home_update_label);
        mWallpaperReset = findViewById(R.id.home_wallpaper_reset);

        if (mStatusChip != null) mStatusChip.setText(getString(R.string.kaimux_status_ready));
        refreshGreeting();

        mOpenTerminal.setOnClickListener(v -> openTerminal());
        View cmdPkg = findViewById(R.id.home_cmd_pkg);
        if (cmdPkg != null) cmdPkg.setOnClickListener(v -> confirmAndRunCommand("pkg update && pkg upgrade"));
        View cmdGit = findViewById(R.id.home_cmd_git);
        if (cmdGit != null) cmdGit.setOnClickListener(v -> openTerminalWithCommand("git status"));
        View cmdLs = findViewById(R.id.home_cmd_ls);
        if (cmdLs != null) cmdLs.setOnClickListener(v -> openTerminalWithCommand("ls -la"));
        View cmdDf = findViewById(R.id.home_cmd_df);
        if (cmdDf != null) cmdDf.setOnClickListener(v -> openTerminalWithCommand("df -h"));
        findViewById(R.id.home_tile_music).setOnClickListener(v -> openMusic());
        findViewById(R.id.home_tile_ai).setOnClickListener(v ->
            startActivity(new Intent(this, AiActivity.class)));
        View filesOpen = findViewById(R.id.home_files_open);
        if (filesOpen != null) filesOpen.setOnClickListener(v -> openFiles());
        findViewById(R.id.home_more_files).setOnClickListener(v -> openFiles());
        findViewById(R.id.home_tile_github).setOnClickListener(v -> openGitHub());
        loadHomePortrait();
        findViewById(R.id.home_portrait).setOnClickListener(v ->
            mWallpaperPicker.launch(new String[]{"image/*"}));
        findViewById(R.id.home_session_front).setOnClickListener(v -> openTerminal());
        mCycleSession.setOnClickListener(v -> cycleSession());
        findViewById(R.id.home_nav_terminal).setOnClickListener(v -> openTerminal());
        findViewById(R.id.home_nav_home).setOnClickListener(v -> {
            setMoreOpen(false);
            View scroll = findViewById(R.id.home_scroll);
            if (scroll != null) scroll.scrollTo(0, 0);
        });
        findViewById(R.id.home_nav_more).setOnClickListener(v ->
            setMoreOpen(mMoreSheet.getVisibility() != View.VISIBLE));
        findViewById(R.id.home_more_close).setOnClickListener(v -> setMoreOpen(false));
        findViewById(R.id.home_settings).setOnClickListener(v ->
            startActivity(new Intent(this, SettingsActivity.class)));
        View statusRefresh = findViewById(R.id.home_status_refresh);
        if (statusRefresh != null) statusRefresh.setOnClickListener(v -> refreshStatus());
        findViewById(R.id.home_wallpaper_pick).setOnClickListener(v ->
            mWallpaperPicker.launch(new String[]{"image/*"}));
        if (mWallpaperReset != null) {
            mWallpaperReset.setOnClickListener(v -> {
                String previous = homePrefs().getString(PREF_WALLPAPER, null);
                homePrefs().edit().remove(PREF_WALLPAPER).apply();
                if (previous != null) releaseWallpaperPermission(previous);
                loadWallpaper();
            });
        }
        if (mGitHubHint != null) mGitHubHint.setOnClickListener(v -> copyGitHubTokenPath());
        mUpdateCheck.setOnClickListener(v -> checkUpdates(false));

        maybeShowOnboarding();
        handleOpenExtra(getIntent());
        loadWallpaper();
        refreshUpdateSummary();
        checkUpdates(true);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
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
        refreshSessions();
        // Shell manager may bind after Home resumes; refresh once more.
        if (mSessionTitle != null) mSessionTitle.postDelayed(this::refreshSessions, 800);
        refreshRecentFiles();
        refreshMusicTile();
        refreshAiTile();
        refreshGitHub();
        refreshStatus();
        new Thread(() -> GitHubAuth.syncTerminalToken(getApplicationContext()),
            "kaimux-token-sync").start();
    }

    @SuppressLint("MissingSuperCall") // intentional: custom back handling
    @Override
    public void onBackPressed() {
        moveTaskToBack(true);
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
        TextView date = findViewById(R.id.home_date);
        if (date != null) {
            String formatted = new java.text.SimpleDateFormat(
                "EEEE, d MMM yyyy", new java.util.Locale("id", "ID"))
                .format(new java.util.Date());
            date.setText(formatted.toUpperCase(new java.util.Locale("id", "ID")));
        }
        TextView greeting = findViewById(R.id.home_greeting);
        if (greeting == null) return;
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        int base = hour >= 5 && hour < 11 ? R.string.kaimux_music_greeting_morning
            : hour >= 11 && hour < 15 ? R.string.kaimux_music_greeting_afternoon
            : hour >= 15 && hour < 19 ? R.string.kaimux_greeting_sore
            : R.string.kaimux_music_greeting_evening;
        String name = MusicProviders.profileName(this);
        if (name.isEmpty()) name = "Kaii";
        greeting.setText(getString(base) + " " + name);
    }

    private void setMoreOpen(boolean open) {
        if (mMoreSheet != null)
            mMoreSheet.setVisibility(open ? View.VISIBLE : View.GONE);
        android.widget.ImageButton moreBtn = findViewById(R.id.home_nav_more);
        if (moreBtn != null) {
            moreBtn.setImageTintList(android.content.res.ColorStateList.valueOf(
                open ? Color.WHITE : resolveThemeColor(com.google.android.material.R.attr.colorOnSurfaceVariant)));
        }
    }

    private void cycleSession() {
        if (mSessionTitles.size() < 2) return;
        mSessionIndexShown = (mSessionIndexShown + 1) % mSessionTitles.size();
        renderSessionSheet();
    }

    private void renderSessionSheet() {
        if (mSessionTitles.isEmpty()) {
            mSessionTitle.setText(R.string.kaimux_sessions_none_title);
            if (mSessionCmd != null) mSessionCmd.setText(R.string.kaimux_sessions_cmd_empty);
            mSessionMeta.setText(R.string.kaimux_sessions_none_footer);
            mSessionIndex.setText("");
            if (mSheetBack1Title != null) mSheetBack1Title.setText("");
            if (mSheetBack1Meta != null) mSheetBack1Meta.setText("");
            return;
        }
        if (mSessionIndexShown >= mSessionTitles.size()) mSessionIndexShown = 0;
        mSessionTitle.setText(mSessionTitles.get(mSessionIndexShown));
        if (mSessionCmd != null) mSessionCmd.setText("$ " + mSessionTitles.get(mSessionIndexShown));
        mSessionMeta.setText(getResources().getQuantityString(
            R.plurals.kaimux_sessions_running, mSessionTitles.size(),
            IdFormat.number(mSessionTitles.size())));
        mSessionIndex.setText((mSessionIndexShown + 1) + "/" + mSessionTitles.size());
        if (mSessionTitles.size() > 1) {
            int nextIdx = (mSessionIndexShown + 1) % mSessionTitles.size();
            if (mSheetBack1Title != null) mSheetBack1Title.setText(mSessionTitles.get(nextIdx));
            if (mSheetBack1Meta != null) mSheetBack1Meta.setText((nextIdx + 1) + "/" + mSessionTitles.size());
        } else {
            if (mSheetBack1Title != null) mSheetBack1Title.setText("");
            if (mSheetBack1Meta != null) mSheetBack1Meta.setText("");
        }
    }

    private void openTerminal() {
        startActivity(new Intent(this, TermuxActivity.class));
    }

    private void confirmAndRunCommand(String command) {
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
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
        startActivity(new Intent(this, MusicActivity.class));
    }

    /**
     * Music tile body: the real last-played track from play history, or the
     * honest catalog line when nothing has been played yet. No invented data.
     */
    private void refreshMusicTile() {
        if (mTileMusicBody == null) return;
        List<Track> history = MusicHistory.all(this);
        if (history.isEmpty()) {
            mTileMusicBody.setText(R.string.kaimux_tile_music_empty);
            return;
        }
        Track last = history.get(0);
        String label = last.displayTitle();
        String artist = last.displayArtist();
        if (!artist.isEmpty()) label = label + " — " + artist;
        mTileMusicBody.setText(getString(R.string.kaimux_tile_music_last, label));
    }

    private void refreshAiTile() {
        if (mTileAiBody == null) return;
        AiProfile active = AiProviderStore.active(this);
        if (active.isConfigured()) {
            mTileAiBody.setText("Siap · " + active.displayAssistantName() + " (" + active.model + ")");
        } else {
            mTileAiBody.setText("Multi-provider Agent · Tap untuk atur");
        }
    }

    private void openFiles() {
        Intent intent = new Intent(this, FileBrowserActivity.class);
        intent.putExtra(FileBrowserActivity.EXTRA_START_PATH,
            TermuxConstants.TERMUX_HOME_DIR_PATH);
        startActivity(intent);
    }

    private void openGitHub() {
        if (GitHubAuth.isConnected(this)) {
            startActivity(new Intent(this, GitHubActivity.class));
        } else {
            startActivity(new Intent(this, GitHubConnectActivity.class));
        }
    }


    /** Operate entry point: stacked sheet shows real running sessions,
     *  "Ganti lembar" cycles them, tap front card to resume. */
    private void refreshSessions() {
        if (mSessionTitle == null) return;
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

        boolean none = mSessionTitles.isEmpty();
        mSessionsTitle.setText(R.string.kaimux_sessions_active_label);
        mOrbLabel.setText(R.string.kaimux_open_terminal);
        mOrbCount.setText(none ? getString(R.string.kaimux_sessions_none_count)
            : getResources().getQuantityString(R.plurals.kaimux_sessions_running,
                mSessionTitles.size(), IdFormat.number(mSessionTitles.size())));
        mCycleSession.setVisibility(mSessionTitles.size() > 1 ? View.VISIBLE : View.GONE);
        // Stacked-sheet visual from design: back sheets always peek.
        mSheetBack1.setVisibility(View.VISIBLE);
        mSheetBack2.setVisibility(View.VISIBLE);
        View enter = findViewById(R.id.home_session_enter);
        if (enter != null) enter.setVisibility(View.VISIBLE);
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

        View dot = findViewById(R.id.home_live_dot);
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
        if (!silent) {
            mUpdateCheck.setEnabled(false);
            mUpdateLabel.setText(R.string.kaimux_checking);
            if (mUpdateSummary != null) mUpdateSummary.setText(R.string.kaimux_checking);
        }
        UpdateChecker.check(this, new UpdateChecker.Callback() {
            @Override
            public void onResult(UpdateChecker.UpdateInfo info) {
                if (isFinishing() || isDestroyed()) return;
                mUpdateCheck.setEnabled(true);
                mUpdateLabel.setText(R.string.kaimux_update_tile);
                if (info.newer) {
                    String label = info.tag;
                    if (mUpdateSummary != null) mUpdateSummary.setText("Pembaruan tersedia: " + label);
                    mUpdateLabel.setText("Pasang");
                    mUpdateCheck.setOnClickListener(v -> showUpdateDialog(info));
                    if (!silent) {
                        showUpdateDialog(info);
                    }
                } else if (!silent) {
                    if (mUpdateSummary != null) mUpdateSummary.setText(R.string.kaimux_update_none);
                }
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) return;
                mUpdateCheck.setEnabled(true);
                mUpdateLabel.setText(R.string.kaimux_update_tile);
                if (!silent) {
                    if (mUpdateSummary != null) mUpdateSummary.setText(getString(R.string.kaimux_update_error, message));
                }
            }
        });
    }

    private void showUpdateDialog(UpdateChecker.UpdateInfo info) {
        String sizeMb = info.apkSize > 0
            ? String.format(java.util.Locale.US, " (%.1f MB)", info.apkSize / (1024f * 1024f))
            : "";
        StringBuilder msg = new StringBuilder();
        msg.append("Versi terbaru: ").append(info.tag).append(sizeMb).append("\n");
        msg.append("Terpasang: ").append(UpdateChecker.installedVersion(this));
        if (info.notes != null && !info.notes.trim().isEmpty()) {
            msg.append("\n\n").append(info.notes.trim());
        }
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this)
            .setTitle("Pembaruan Kaimux")
            .setMessage(msg.toString())
            .setNegativeButton(R.string.kaimux_cancel, null);
        if (info.apkUrl != null && !info.apkUrl.isEmpty()) {
            builder.setPositiveButton("Unduh & Pasang", (d, w) -> startInAppUpdate(info));
        }
        if (info.htmlUrl != null && !info.htmlUrl.isEmpty()) {
            builder.setNeutralButton("GitHub", (d, w) -> openUrl(info.htmlUrl));
        }
        builder.show();
    }

    private void startInAppUpdate(UpdateChecker.UpdateInfo info) {
        if (!UpdateChecker.canInstallPackages(this)) {
            new MaterialAlertDialogBuilder(this)
                .setTitle("Izin Pasang Aplikasi")
                .setMessage("Izinkan Kaimux memasang pembaruan APK dari sumber ini, lalu ketuk Unduh & Pasang lagi.")
                .setPositiveButton("Buka Setelan", (d, w) -> UpdateChecker.requestInstallPermission(this))
                .setNegativeButton(R.string.kaimux_cancel, null)
                .show();
            return;
        }
        android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);

        android.widget.ProgressBar bar = new android.widget.ProgressBar(
            this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setIndeterminate(true);
        box.addView(bar);

        android.widget.TextView status = new android.widget.TextView(this);
        status.setPadding(0, Math.round(12 * getResources().getDisplayMetrics().density), 0, 0);
        status.setText("Menghubungkan ke rilis...");
        box.addView(status);

        androidx.appcompat.app.AlertDialog progressDialog = new MaterialAlertDialogBuilder(this)
            .setTitle("Mengunduh " + info.tag)
            .setView(box)
            .setCancelable(false)
            .setNegativeButton("Batalkan", (d, w) -> UpdateChecker.cancelDownload())
            .show();

        UpdateChecker.downloadApk(this, info.apkUrl, new UpdateChecker.DownloadCallback() {
            @Override
            public void onProgress(int percent, long downloadedBytes, long totalBytes) {
                if (isFinishing() || isDestroyed()) return;
                if (percent >= 0) {
                    bar.setIndeterminate(false);
                    bar.setProgress(percent);
                    status.setText(String.format(java.util.Locale.US,
                        "%d%% (%.1f / %.1f MB)", percent,
                        downloadedBytes / (1024f * 1024f), totalBytes / (1024f * 1024f)));
                } else {
                    status.setText(String.format(java.util.Locale.US,
                        "%.1f MB diunduh...", downloadedBytes / (1024f * 1024f)));
                }
            }

            @Override
            public void onComplete(java.io.File apkFile) {
                if (progressDialog.isShowing()) progressDialog.dismiss();
                if (isFinishing() || isDestroyed()) return;
                try {
                    UpdateChecker.installApk(KaimuxHomeActivity.this, apkFile);
                } catch (Exception e) {
                    Toast.makeText(KaimuxHomeActivity.this,
                        "Gagal membuka installer: " + e.getMessage(), Toast.LENGTH_LONG).show();
                }
            }

            @Override
            public void onError(String message) {
                if (progressDialog.isShowing()) progressDialog.dismiss();
                if (isFinishing() || isDestroyed()) return;
                Toast.makeText(KaimuxHomeActivity.this,
                    "Gagal mengunduh update: " + message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, url, Toast.LENGTH_LONG).show();
        }
    }

    private void loadWallpaper() {
        String value = homePrefs().getString(PREF_WALLPAPER, null);
        if (value == null || value.isEmpty()) {
            mWallpaper.setImageDrawable(null);
            mWallpaper.setVisibility(View.INVISIBLE);
            mScrim.setVisibility(View.GONE);
            if (mWallpaperReset != null) mWallpaperReset.setVisibility(View.GONE);
            return;
        }

        final String requested = value;
        if (mWallpaperReset != null) mWallpaperReset.setVisibility(View.VISIBLE);
        new Thread(() -> {
            Bitmap bitmap = decodeWallpaper(Uri.parse(requested));
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (!requested.equals(homePrefs().getString(PREF_WALLPAPER, null))) return;
                if (bitmap == null) {
                    homePrefs().edit().remove(PREF_WALLPAPER).apply();
                    releaseWallpaperPermission(requested);
                    mWallpaper.setImageDrawable(null);
                    mWallpaper.setVisibility(View.INVISIBLE);
                    mScrim.setVisibility(View.GONE);
                    if (mWallpaperReset != null) mWallpaperReset.setVisibility(View.GONE);
                    Toast.makeText(this, R.string.kaimux_wallpaper_failed, Toast.LENGTH_SHORT).show();
                    return;
                }
                mWallpaper.setImageBitmap(bitmap);
                mWallpaper.setVisibility(View.VISIBLE);
                mScrim.setVisibility(View.VISIBLE);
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
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(in, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

            int sample = 1;
            while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600)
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
        try (java.io.InputStream in = getResources().openRawResource(R.raw.kaimux_home_portrait)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            byte[] png = android.util.Base64.decode(out.toString("UTF-8"), android.util.Base64.DEFAULT);
            android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeByteArray(png, 0, png.length);
            if (bmp != null) ((android.widget.ImageView) findViewById(R.id.home_portrait)).setImageBitmap(bmp);
        } catch (Exception ignored) { }
    }
}
