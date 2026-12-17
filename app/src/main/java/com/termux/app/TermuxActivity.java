package com.termux.app;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;
import android.text.TextUtils;
import android.view.ContextMenu;
import android.view.ContextMenu.ContextMenuInfo;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RelativeLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.termux.R;
import com.termux.app.api.file.FileReceiverActivity;
import com.termux.app.terminal.TermuxActivityRootView;
import com.termux.app.terminal.TermuxTerminalSessionActivityClient;
import com.termux.app.terminal.io.TermuxTerminalExtraKeys;
import com.termux.shared.activities.ReportActivity;
import com.termux.shared.activity.ActivityUtils;
import com.termux.shared.activity.media.AppCompatActivityUtils;
import com.termux.shared.data.IntentUtils;
import com.termux.app.home.KaimuxHomeActivity;
import com.termux.shared.android.PermissionUtils;
import com.termux.shared.data.DataUtils;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.TermuxConstants.TERMUX_APP.TERMUX_ACTIVITY;
import com.termux.app.activities.HelpActivity;
import com.termux.app.activities.SettingsActivity;
import com.termux.shared.termux.crash.TermuxCrashUtils;
import com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences;
import com.termux.app.terminal.TermuxSessionsListViewController;
import com.termux.app.terminal.io.TerminalToolbarViewPager;
import com.termux.app.terminal.TermuxTerminalViewClient;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;
import com.termux.shared.termux.extrakeys.ExtraKeysView;
import com.termux.shared.termux.interact.TextInputDialogUtils;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxUtils;
import com.termux.shared.termux.settings.properties.TermuxAppSharedProperties;
import com.termux.shared.termux.shell.command.runner.terminal.TermuxSession;
import com.termux.shared.termux.theme.TermuxThemeUtils;
import com.termux.shared.theme.NightMode;
import com.termux.shared.view.ViewUtils;
import com.termux.terminal.TerminalSession;
import com.termux.terminal.TerminalSessionClient;
import com.termux.view.TerminalView;
import com.termux.view.TerminalViewClient;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.viewpager.widget.ViewPager;

import java.util.Arrays;
import java.util.List;

/**
 * A terminal emulator activity.
 * <p/>
 * See
 * <ul>
 * <li>http://www.mongrel-phones.com.au/default/how_to_make_a_local_service_and_bind_to_it_in_android</li>
 * <li>https://code.google.com/p/android/issues/detail?id=6426</li>
 * </ul>
 * about memory leaks.
 */
public final class TermuxActivity extends AppCompatActivity implements ServiceConnection {

    /**
     * The connection to the {@link TermuxService}. Requested in {@link #onCreate(Bundle)} with a call to
     * {@link #bindService(Intent, ServiceConnection, int)}, and obtained and stored in
     * {@link #onServiceConnected(ComponentName, IBinder)}.
     */
    TermuxService mTermuxService;

    /**
     * The {@link TerminalView} shown in  {@link TermuxActivity} that displays the terminal.
     */
    TerminalView mTerminalView;

    /**
     *  The {@link TerminalViewClient} interface implementation to allow for communication between
     *  {@link TerminalView} and {@link TermuxActivity}.
     */
    TermuxTerminalViewClient mTermuxTerminalViewClient;

    /**
     *  The {@link TerminalSessionClient} interface implementation to allow for communication between
     *  {@link TerminalSession} and {@link TermuxActivity}.
     */
    TermuxTerminalSessionActivityClient mTermuxTerminalSessionActivityClient;

    /**
     * Termux app shared preferences manager.
     */
    private TermuxAppSharedPreferences mPreferences;

    /**
     * Termux app SharedProperties loaded from termux.properties
     */
    private TermuxAppSharedProperties mProperties;

    /**
     * The root view of the {@link TermuxActivity}.
     */
    TermuxActivityRootView mTermuxActivityRootView;

    /**
     * The space at the bottom of {@link @mTermuxActivityRootView} of the {@link TermuxActivity}.
     */
    View mTermuxActivityBottomSpaceView;

    /**
     * The terminal extra keys view.
     */
    ExtraKeysView mExtraKeysView;

    /**
     * The client for the {@link #mExtraKeysView}.
     */
    TermuxTerminalExtraKeys mTermuxTerminalExtraKeys;

    /**
     * The termux sessions list controller.
     */
    TermuxSessionsListViewController mTermuxSessionListViewController;

    /**
     * The horizontal session rail shown above the terminal.
     */
    private HorizontalScrollView mSessionRailScroll;
    private LinearLayout mSessionRailList;
    private LinearLayout mSessionRailMessage;
    private TextView mSessionRailStatus;
    private View mSessionRailProgress;
    private TextView mSessionCountView;
    private boolean mHasSeenTermuxSession;

    /**
     * The {@link TermuxActivity} broadcast receiver for various things like terminal style configuration changes.
     */
    private final BroadcastReceiver mTermuxActivityBroadcastReceiver = new TermuxActivityBroadcastReceiver();

    /**
     * The last toast shown, used cancel current toast before showing new in {@link #showToast(String, boolean)}.
     */
    Toast mLastToast;

    /**
     * If between onResume() and onStop(). Note that only one session is in the foreground of the terminal view at the
     * time, so if the session causing a change is not in the foreground it should probably be treated as background.
     */
    private boolean mIsVisible;

    /**
     * If onResume() was called after onCreate().
     */
    private boolean mIsOnResumeAfterOnCreate = false;

    /**
     * If activity was restarted like due to call to {@link #recreate()} after receiving
     * {@link TERMUX_ACTIVITY#ACTION_RELOAD_STYLE}, system dark night mode was changed or activity
     * was killed by android.
     */
    private boolean mIsActivityRecreated = false;

    /**
     * The {@link TermuxActivity} is in an invalid state and must not be run.
     */
    private boolean mIsInvalidState;

    private int mNavBarHeight;

    // Music mini player floating over the terminal.
    private com.termux.app.home.MusicPlayerService mMusicService;
    // Dynamic island: one space in the navbar, content switches by activity.
    private String mIslandActivity = "session";
    private String mIslandTitle = "";
    private String mIslandSubtitle = "";
    private android.widget.LinearLayout mIslandRoot;
    private android.widget.ImageView mIslandIcon;
    private TextView mIslandPreview;
    private TextView mIslandDetail;
    private android.widget.LinearLayout mIslandExpanded;
    private android.widget.LinearLayout mIslandControls;
    private android.widget.ImageButton mIslandToggle;
    private boolean mIslandExpandedState = false;
    private int mIslandDest = -1;
    private boolean mIslandSuppressClick = false;
    private long mIslandLastSwipe = 0;
    private android.widget.LinearLayout mIslandSessions;
    private final android.os.Handler mIslandHandler =
        new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean mMusicBound;
    private final com.termux.app.home.MusicPlayerService.Listener mMusicListener =
        this::refreshMiniPlayer;
    private final android.content.ServiceConnection mMusicConnection =
        new android.content.ServiceConnection() {
            @Override
            public void onServiceConnected(android.content.ComponentName name,
                                           android.os.IBinder binder) {
                mMusicService = ((com.termux.app.home.MusicPlayerService.LocalBinder) binder)
                    .getService();
                mMusicService.addListener(mMusicListener);
                refreshMiniPlayer();
            }

            @Override
            public void onServiceDisconnected(android.content.ComponentName name) {
                mMusicService = null;
                refreshMiniPlayer();
            }
        };

    private float mTerminalToolbarDefaultHeight;

    private float mTerminalToolbarTextInputHeight;


    private static final int CONTEXT_MENU_SELECT_URL_ID = 0;
    private static final int CONTEXT_MENU_SHARE_TRANSCRIPT_ID = 1;
    private static final int CONTEXT_MENU_SHARE_SELECTED_TEXT = 10;
    private static final int CONTEXT_MENU_AUTOFILL_USERNAME = 11;
    private static final int CONTEXT_MENU_AUTOFILL_PASSWORD = 2;
    private static final int CONTEXT_MENU_RESET_TERMINAL_ID = 3;
    private static final int CONTEXT_MENU_KILL_PROCESS_ID = 4;
    private static final int CONTEXT_MENU_STYLING_ID = 5;
    private static final int CONTEXT_MENU_TOGGLE_KEEP_SCREEN_ON = 6;
    private static final int CONTEXT_MENU_HELP_ID = 7;
    private static final int CONTEXT_MENU_SETTINGS_ID = 8;
    private static final int CONTEXT_MENU_REPORT_ID = 9;

    private static final String ARG_TERMINAL_TOOLBAR_TEXT_INPUT = "terminal_toolbar_text_input";
    private static final String ARG_ACTIVITY_RECREATED = "activity_recreated";

    private static final String LOG_TAG = "TermuxActivity";

    @Override
    public void onCreate(Bundle savedInstanceState) {
        Logger.logDebug(LOG_TAG, "onCreate");
        mIsOnResumeAfterOnCreate = true;

        if (savedInstanceState != null)
            mIsActivityRecreated = savedInstanceState.getBoolean(ARG_ACTIVITY_RECREATED, false);

        // Delete ReportInfo serialized object files from cache older than 14 days
        ReportActivity.deleteReportInfoFilesOlderThanXDays(this, 14, false);

        // Load Termux app SharedProperties from disk
        mProperties = TermuxAppSharedProperties.getProperties();
        reloadProperties();

        setActivityTheme();

        super.onCreate(savedInstanceState);

        setContentView(R.layout.activity_termux);

        // Load termux shared preferences
        // This will also fail if TermuxConstants.TERMUX_PACKAGE_NAME does not equal applicationId
        mPreferences = TermuxAppSharedPreferences.build(this, true);
        if (mPreferences == null) {
            // An AlertDialog should have shown to kill the app, so we don't continue running activity code
            mIsInvalidState = true;
            return;
        }

        setMargins();

        mTermuxActivityRootView = findViewById(R.id.activity_termux_root_view);
        mTermuxActivityRootView.setActivity(this);
        mTermuxActivityBottomSpaceView = findViewById(R.id.activity_termux_bottom_space_view);
        mTermuxActivityRootView.setOnApplyWindowInsetsListener(new TermuxActivityRootView.WindowInsetsListener());

        View content = findViewById(android.R.id.content);
        content.setOnApplyWindowInsetsListener((v, insets) -> {
            mNavBarHeight = insets.getSystemWindowInsetBottom();
            return insets;
        });

        if (mProperties.isUsingFullScreen()) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        }

        setTermuxTerminalViewAndClients();

        setTerminalToolbarView(savedInstanceState);

        setSessionRailView();

        setToolbarTabs();

        setSettingsButtonView();

        setNewSessionButtonView();

        setToggleKeyboardView();

        registerForContextMenu(mTerminalView);

        FileReceiverActivity.updateFileReceiverActivityComponentsState(this);

        try {
            // Start the {@link TermuxService} and make it run regardless of who is bound to it
            Intent serviceIntent = new Intent(this, TermuxService.class);
            startService(serviceIntent);

            // Attempt to bind to the service, this will call the {@link #onServiceConnected(ComponentName, IBinder)}
            // callback if it succeeds.
            if (!bindService(serviceIntent, this, 0))
                throw new RuntimeException("bindService() failed");
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG,"TermuxActivity failed to start TermuxService", e);
            Logger.showToast(this,
                getString(e.getMessage() != null && e.getMessage().contains("app is in background") ?
                    R.string.error_termux_service_start_failed_bg : R.string.error_termux_service_start_failed_general),
                true);
            mIsInvalidState = true;
            return;
        }

        // Send the {@link TermuxConstants#BROADCAST_TERMUX_OPENED} broadcast to notify apps that Termux
        // app has been opened.
        TermuxUtils.sendTermuxOpenedBroadcast(this);
    }

    @Override
    public void onStart() {
        super.onStart();

        Logger.logDebug(LOG_TAG, "onStart");

        if (mIsInvalidState) return;

        mIsVisible = true;

        if (mTermuxTerminalSessionActivityClient != null)
            mTermuxTerminalSessionActivityClient.onStart();

        if (mTermuxTerminalViewClient != null)
            mTermuxTerminalViewClient.onStart();

        if (mPreferences.isTerminalMarginAdjustmentEnabled())
            addTermuxActivityRootViewGlobalLayoutListener();

        registerTermuxActivityBroadcastReceiver();
        bindMiniPlayer();
    }

    @Override
    public void onResume() {
        super.onResume();

        Logger.logVerbose(LOG_TAG, "onResume");

        if (mIsInvalidState) return;

        if (mTermuxTerminalSessionActivityClient != null)
            mTermuxTerminalSessionActivityClient.onResume();

        if (mTermuxTerminalViewClient != null)
            mTermuxTerminalViewClient.onResume();

        // Check if a crash happened on last run of the app or if a plugin crashed and show a
        // notification with the crash details if it did
        TermuxCrashUtils.notifyAppCrashFromCrashLogFile(this, LOG_TAG);

        mIsOnResumeAfterOnCreate = false;
    }

    @Override
    protected void onStop() {
        super.onStop();

        Logger.logDebug(LOG_TAG, "onStop");

        if (mIsInvalidState) return;

        mIsVisible = false;

        if (mTermuxTerminalSessionActivityClient != null)
            mTermuxTerminalSessionActivityClient.onStop();

        if (mTermuxTerminalViewClient != null)
            mTermuxTerminalViewClient.onStop();

        removeTermuxActivityRootViewGlobalLayoutListener();

        unregisterTermuxActivityBroadcastReceiver();
        unbindMiniPlayer();
        getDrawer().closeDrawers();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();

        Logger.logDebug(LOG_TAG, "onDestroy");

        if (mIsInvalidState) return;

        if (mTermuxService != null) {
            // Do not leave service and session clients with references to activity.
            mTermuxService.unsetTermuxTerminalSessionClient();
            mTermuxService = null;
        }

        try {
            unbindService(this);
        } catch (Exception e) {
            // ignore.
        }
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle savedInstanceState) {
        Logger.logVerbose(LOG_TAG, "onSaveInstanceState");

        super.onSaveInstanceState(savedInstanceState);
        saveTerminalToolbarTextInput(savedInstanceState);
        savedInstanceState.putBoolean(ARG_ACTIVITY_RECREATED, true);
    }





    /**
     * Part of the {@link ServiceConnection} interface. The service is bound with
     * {@link #bindService(Intent, ServiceConnection, int)} in {@link #onCreate(Bundle)} which will cause a call to this
     * callback method.
     */
    @Override
    public void onServiceConnected(ComponentName componentName, IBinder service) {
        Logger.logDebug(LOG_TAG, "onServiceConnected");

        mTermuxService = ((TermuxService.LocalBinder) service).service;

        setTermuxSessionsListView();

        final Intent intent = getIntent();
        setIntent(null);

        if (mTermuxService.isTermuxSessionsEmpty()) {
            if (mIsVisible) {
                TermuxInstaller.setupBootstrapIfNeeded(TermuxActivity.this, () -> {
                    if (mTermuxService == null) return; // Activity might have been destroyed.
                    try {
                        boolean launchFailsafe = false;
                        if (intent != null && intent.getExtras() != null) {
                            launchFailsafe = intent.getExtras().getBoolean(TERMUX_ACTIVITY.EXTRA_FAILSAFE_SESSION, false);
                        }
                        mTermuxTerminalSessionActivityClient.addNewSession(launchFailsafe, null);
                    } catch (WindowManager.BadTokenException e) {
                        // Activity finished - ignore.
                    }
                });
            } else {
                // The service connected while not in foreground - just bail out.
                finishActivityIfNotFinishing();
            }
        } else {
            // If termux was started from launcher "New session" shortcut and activity is recreated,
            // then the original intent will be re-delivered, resulting in a new session being re-added
            // each time.
            if (!mIsActivityRecreated && intent != null && Intent.ACTION_RUN.equals(intent.getAction())) {
                // Android 7.1 app shortcut from res/xml/shortcuts.xml.
                boolean isFailSafe = intent.getBooleanExtra(TERMUX_ACTIVITY.EXTRA_FAILSAFE_SESSION, false);
                mTermuxTerminalSessionActivityClient.addNewSession(isFailSafe, null);
            } else {
                mTermuxTerminalSessionActivityClient.setCurrentSession(mTermuxTerminalSessionActivityClient.getCurrentStoredSessionOrLast());
            }
        }

        // Update the {@link TerminalSession} and {@link TerminalEmulator} clients.
        mTermuxService.setTermuxTerminalSessionClient(mTermuxTerminalSessionActivityClient);
    }

    @Override
    public void onServiceDisconnected(ComponentName name) {
        Logger.logDebug(LOG_TAG, "onServiceDisconnected");

        // Respect being stopped from the {@link TermuxService} notification action.
        finishActivityIfNotFinishing();
    }






    private void reloadProperties() {
        mProperties.loadTermuxPropertiesFromDisk();

        if (mTermuxTerminalViewClient != null)
            mTermuxTerminalViewClient.onReloadProperties();
    }



    private void setActivityTheme() {
        // Update NightMode.APP_NIGHT_MODE
        TermuxThemeUtils.setAppNightMode(mProperties.getNightMode());

        // Set activity night mode. If NightMode.SYSTEM is set, then android will automatically
        // trigger recreation of activity when uiMode/dark mode configuration is changed so that
        // day or night theme takes affect.
        AppCompatActivityUtils.setNightMode(this, NightMode.getAppNightMode().getName(), true);
    }

    private void setMargins() {
        RelativeLayout relativeLayout = findViewById(R.id.activity_termux_root_relative_layout);
        int marginHorizontal = mProperties.getTerminalMarginHorizontal();
        int marginVertical = mProperties.getTerminalMarginVertical();
        ViewUtils.setLayoutMarginsInDp(relativeLayout, marginHorizontal, marginVertical, marginHorizontal, marginVertical);
    }



    public void addTermuxActivityRootViewGlobalLayoutListener() {
        getTermuxActivityRootView().getViewTreeObserver().addOnGlobalLayoutListener(getTermuxActivityRootView());
    }

    public void removeTermuxActivityRootViewGlobalLayoutListener() {
        if (getTermuxActivityRootView() != null)
            getTermuxActivityRootView().getViewTreeObserver().removeOnGlobalLayoutListener(getTermuxActivityRootView());
    }



    private void setTermuxTerminalViewAndClients() {
        // Set termux terminal view and session clients
        mTermuxTerminalSessionActivityClient = new TermuxTerminalSessionActivityClient(this);
        mTermuxTerminalViewClient = new TermuxTerminalViewClient(this, mTermuxTerminalSessionActivityClient);

        // Set termux terminal view
        mTerminalView = findViewById(R.id.terminal_view);
        mTerminalView.setTerminalViewClient(mTermuxTerminalViewClient);

        if (mTermuxTerminalViewClient != null)
            mTermuxTerminalViewClient.onCreate();

        if (mTermuxTerminalSessionActivityClient != null)
            mTermuxTerminalSessionActivityClient.onCreate();
    }

    private void setTermuxSessionsListView() {
        ListView termuxSessionsListView = findViewById(R.id.terminal_sessions_list);
        mTermuxSessionListViewController = new TermuxSessionsListViewController(this, mTermuxService.getTermuxSessions());
        termuxSessionsListView.setAdapter(mTermuxSessionListViewController);
        termuxSessionsListView.setOnItemClickListener(mTermuxSessionListViewController);
        termuxSessionsListView.setOnItemLongClickListener(mTermuxSessionListViewController);
        termuxSessionsListView.setEmptyView(findViewById(R.id.terminal_sessions_list_empty));
        refreshSessionRail();
    }



    private void setTerminalToolbarView(Bundle savedInstanceState) {
        mTermuxTerminalExtraKeys = new TermuxTerminalExtraKeys(this, mTerminalView,
            mTermuxTerminalViewClient, mTermuxTerminalSessionActivityClient);

        final ViewPager terminalToolbarViewPager = getTerminalToolbarViewPager();
        View toolbarContainer = findViewById(R.id.terminal_toolbar_container);
        if (toolbarContainer != null) {
            toolbarContainer.setVisibility(mPreferences.shouldShowTerminalToolbar() ? View.VISIBLE : View.GONE);
        }
        if (mPreferences.shouldShowTerminalToolbar()) terminalToolbarViewPager.setVisibility(View.VISIBLE);

        ViewGroup.LayoutParams layoutParams = terminalToolbarViewPager.getLayoutParams();
        mTerminalToolbarDefaultHeight = layoutParams.height;
        mTerminalToolbarTextInputHeight = 56 * getResources().getDisplayMetrics().density;

        setTerminalToolbarHeight();

        String savedTextInput = null;
        if (savedInstanceState != null)
            savedTextInput = savedInstanceState.getString(ARG_TERMINAL_TOOLBAR_TEXT_INPUT);

        terminalToolbarViewPager.setAdapter(new TerminalToolbarViewPager.PageAdapter(this, savedTextInput));
        terminalToolbarViewPager.addOnPageChangeListener(new TerminalToolbarViewPager.OnPageChangeListener(this, terminalToolbarViewPager));
    }

    private void setTerminalToolbarHeight() {
        final ViewPager terminalToolbarViewPager = getTerminalToolbarViewPager();
        if (terminalToolbarViewPager == null) return;

        setTerminalToolbarHeight(terminalToolbarViewPager.getCurrentItem());
    }

    private void setTerminalToolbarHeight(int pagePosition) {
        final ViewPager terminalToolbarViewPager = getTerminalToolbarViewPager();
        if (terminalToolbarViewPager == null) return;

        ViewGroup.LayoutParams layoutParams = terminalToolbarViewPager.getLayoutParams();
        if (pagePosition == 1) {
            layoutParams.height = Math.round(mTerminalToolbarTextInputHeight);
        } else {
            layoutParams.height = Math.round(mTerminalToolbarDefaultHeight *
                (mTermuxTerminalExtraKeys.getExtraKeysInfo() == null ? 0 : mTermuxTerminalExtraKeys.getExtraKeysInfo().getMatrix().length) *
                mProperties.getTerminalToolbarHeightScaleFactor());
        }
        terminalToolbarViewPager.setLayoutParams(layoutParams);
    }

    public void toggleTerminalToolbar() {
        final ViewPager terminalToolbarViewPager = getTerminalToolbarViewPager();
        if (terminalToolbarViewPager == null) return;

        final boolean showNow = mPreferences.toogleShowTerminalToolbar();
        Logger.showToast(this, (showNow ? getString(R.string.msg_enabling_terminal_toolbar) : getString(R.string.msg_disabling_terminal_toolbar)), true);

        View toolbarView = findViewById(R.id.terminal_toolbar_container);
        if (toolbarView == null) toolbarView = terminalToolbarViewPager;
        toolbarView.setVisibility(showNow ? View.VISIBLE : View.GONE);
        terminalToolbarViewPager.setVisibility(showNow ? View.VISIBLE : View.GONE);

        if (showNow && isTerminalToolbarTextInputViewSelected()) {
            // Focus the text input view if just revealed.
            findViewById(R.id.terminal_toolbar_text_input).requestFocus();
        }
    }

    private void saveTerminalToolbarTextInput(Bundle savedInstanceState) {
        if (savedInstanceState == null) return;

        final EditText textInputView = findViewById(R.id.terminal_toolbar_text_input);
        if (textInputView != null) {
            String textInput = textInputView.getText().toString();
            if (!textInput.isEmpty()) savedInstanceState.putString(ARG_TERMINAL_TOOLBAR_TEXT_INPUT, textInput);
        }
    }



    private void setSettingsButtonView() {
        View homeButton = findViewById(R.id.home_button);
        if (homeButton != null) homeButton.setOnClickListener(v -> goHome());
        View settingsButton = findViewById(R.id.settings_button);
        settingsButton.setOnClickListener(v -> {
            ActivityUtils.startActivity(this, new Intent(this, SettingsActivity.class));
        });
    }

    private void setNewSessionButtonView() {
        View newSessionButton = findViewById(R.id.new_session_button);
        newSessionButton.setOnClickListener(v -> mTermuxTerminalSessionActivityClient.addNewSession(false, null));
        newSessionButton.setOnLongClickListener(v -> {
            showNewNamedSessionDialog();
            return true;
        });
    }

    private void showNewNamedSessionDialog() {
        TextInputDialogUtils.textInput(TermuxActivity.this, R.string.title_create_named_session, null,
            R.string.action_create_named_session_confirm, text -> mTermuxTerminalSessionActivityClient.addNewSession(false, text),
            R.string.action_new_session_failsafe, text -> mTermuxTerminalSessionActivityClient.addNewSession(true, text),
            -1, null, null);
    }

    private void setToggleKeyboardView() {
        findViewById(R.id.toggle_keyboard_button).setOnClickListener(v -> {
            mTermuxTerminalViewClient.onToggleSoftKeyboardRequest();
            getDrawer().closeDrawers();
        });

        findViewById(R.id.toggle_keyboard_button).setOnLongClickListener(v -> {
            toggleTerminalToolbar();
            return true;
        });
    }



    private void hideKeyboardForDrawer() {
        // with the IME up the window shrinks and the drawer is squeezed under the terminal toolbar
        View focused = getCurrentFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null && focused != null)
            imm.hideSoftInputFromWindow(focused.getWindowToken(), 0);
    }

    private void setSessionRailView() {
        getDrawer().addDrawerListener(new DrawerLayout.DrawerListener() {
            @Override public void onDrawerSlide(View drawerView, float slideOffset) {}
            @Override public void onDrawerOpened(View drawerView) { hideKeyboardForDrawer(); }
            @Override public void onDrawerClosed(View drawerView) {}
            @Override public void onDrawerStateChanged(int newState) {}
        });
        mSessionRailScroll = findViewById(R.id.session_rail_scroll);
        mSessionRailList = findViewById(R.id.session_rail_list);
        mSessionRailMessage = findViewById(R.id.session_rail_message);
        mSessionRailStatus = findViewById(R.id.session_rail_status);
        mSessionRailProgress = findViewById(R.id.session_rail_progress);
        mSessionCountView = findViewById(R.id.session_count);

        findViewById(R.id.session_rail_home_button).setOnClickListener(v -> goHome());
        findViewById(R.id.session_rail_menu_button).setOnClickListener(v -> getDrawer().openDrawer(Gravity.LEFT));
        findViewById(R.id.session_rail_music_button).setOnClickListener(v ->
            startActivity(new Intent(this, com.termux.app.home.MusicActivity.class)));
        setupMiniPlayer();
        findViewById(R.id.session_rail_ai_button).setOnClickListener(v ->
            showAiCommandPalette());

        View newSessionButton = findViewById(R.id.session_rail_new_button);
        newSessionButton.setOnClickListener(v -> mTermuxTerminalSessionActivityClient.addNewSession(false, null));
        newSessionButton.setOnLongClickListener(v -> {
            showNewNamedSessionDialog();
            return true;
        });
    }

    /** AI command palette: describe it, Agnes writes the command. */
    private void showAiCommandPalette() {
        if (!com.termux.app.home.AgnesAi.isConfigured(this)) {
            android.widget.Toast.makeText(this,
                R.string.kaimux_ai_palette_no_key,
                android.widget.Toast.LENGTH_SHORT).show();
            startActivity(new Intent(this, com.termux.app.home.AiActivity.class));
            return;
        }
        android.widget.EditText input = new android.widget.EditText(this);
        input.setHint(R.string.kaimux_ai_palette_hint);
        android.widget.TextView result = new android.widget.TextView(this);
        result.setTextIsSelectable(true);
        result.setVisibility(View.GONE);
        android.widget.LinearLayout layout = new android.widget.LinearLayout(this);
        layout.setOrientation(android.widget.LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad / 2, pad, 0);
        layout.addView(input);
        layout.addView(result);
        final String[] command = {null};
        androidx.appcompat.app.AlertDialog dialog =
            new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(R.string.kaimux_ai_palette)
                .setView(layout)
                .setPositiveButton(R.string.kaimux_ai_palette_ask, null)
                .setNeutralButton(R.string.kaimux_ai_palette_insert, (d, w) -> {
                    if (command[0] != null) insertIntoTerminal(command[0], false);
                })
                .setNegativeButton(R.string.kaimux_cancel, null)
                .create();
        dialog.setOnShowListener(d -> {
            android.widget.Button insert = dialog.getButton(
                androidx.appcompat.app.AlertDialog.BUTTON_NEUTRAL);
            insert.setEnabled(false);
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String prompt = input.getText().toString().trim();
                    if (prompt.isEmpty()) return;
                    result.setVisibility(View.VISIBLE);
                    result.setText(R.string.kaimux_ai_palette_thinking);
                    setIslandAiActivity("Agnes AI", "Thinking...");
                    new Thread(() -> {
                        try {
                            String answer = com.termux.app.home.AgnesAi.chat(this,
                                "You are a Termux shell expert on Android. Reply in "
                                    + "Indonesian. First line: exactly one shell command "
                                    + "in a code block. Then one short line explaining it. "
                                    + "Warn clearly before destructive commands.",
                                java.util.Collections.emptyList(), prompt);
                            command[0] = parseAiCommand(answer);
                            setIslandAiActivity("Agnes AI", "Command ready");
                            runOnUiThread(() -> {
                                result.setText(answer);
                                if (command[0] != null) {
                                    insert.setText(getString(
                                        R.string.kaimux_ai_palette_insert)
                                        + ": " + command[0]);
                                    insert.setEnabled(true);
                                }
                            });
                        } catch (Exception e) {
                            setIslandAiActivity("Agnes AI", "Could not answer");
                            runOnUiThread(() -> result.setText(
                                R.string.kaimux_ai_palette_failed));
                        }
                    }).start();
                });
        });
        dialog.show();
    }

    private String parseAiCommand(String answer) {
        if (answer == null) return null;
        java.util.regex.Matcher matcher = java.util.regex.Pattern
            .compile("```(?:bash|sh)?\\s*\\n?([^`]+)```").matcher(answer);
        if (matcher.find()) {
            String block = matcher.group(1).trim();
            if (!block.isEmpty()) return block.split("\\n")[0].trim();
        }
        for (String line : answer.split("\\n")) {
            String trimmed = line.trim().replaceAll("^`+|`+$", "");
            if (!trimmed.isEmpty() && !trimmed.startsWith("#")) return trimmed;
        }
        return null;
    }

    private void insertIntoTerminal(String command, boolean run) {
        TerminalSession session = getCurrentSession();
        if (session == null || !session.isRunning()) return;
        String text = run ? command + "\n" : command;
        byte[] bytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        session.write(bytes, 0, bytes.length);
        if (mTerminalView != null) mTerminalView.requestFocus();
    }

    /**
     * Dynamic island, 1:1 with meashishpatel/DynamicIsland: one floating
     * black pill at the top centre. Collapsed it is an icon plus a preview
     * line; tapping expands the detail below it; new activity pulses it.
     * One space, content switches by activity: AI, music, session.
     */
    private void setupMiniPlayer() {
        // Navbar is a normal navbar again; the island floats above it.
        // Navbar and island are one: the island is the navbar.
        View navbarView = findViewById(R.id.dynamic_navbar);
        if (navbarView != null) navbarView.setVisibility(View.GONE);
        View oldPlayer = findViewById(R.id.terminal_mini_player);
        if (oldPlayer != null) oldPlayer.setVisibility(View.GONE);
        View divider = findViewById(R.id.terminal_mini_divider);
        if (divider != null) divider.setVisibility(View.GONE);
        // Terminal starts below the island so nothing collides.
        View drawer = findViewById(R.id.drawer_layout);
        if (drawer != null && drawer.getLayoutParams()
                instanceof android.widget.RelativeLayout.LayoutParams) {
            android.widget.RelativeLayout.LayoutParams drawerParams =
                (android.widget.RelativeLayout.LayoutParams) drawer.getLayoutParams();
            drawerParams.topMargin = (int) (44
                * getResources().getDisplayMetrics().density);
            drawer.setLayoutParams(drawerParams);
        }

        float density = getResources().getDisplayMetrics().density;
        java.util.function.IntFunction<Integer> dp =
            value -> (int) (value * density);

        mIslandRoot = new android.widget.LinearLayout(this) {
            private float downX;
            @Override
            public boolean onInterceptTouchEvent(android.view.MotionEvent e) {
                if (e.getAction() == android.view.MotionEvent.ACTION_DOWN) downX = e.getX();
                else if (e.getAction() == android.view.MotionEvent.ACTION_MOVE) {
                    float dx = e.getX() - downX;
                    if (Math.abs(dx) > 24 * getResources().getDisplayMetrics().density) {
                        swipeIsland(dx); downX = e.getX(); return true;
                    }
                }
                return super.onInterceptTouchEvent(e);
            }
            @Override
            public boolean onTouchEvent(android.view.MotionEvent e) {
                if (e.getAction() == android.view.MotionEvent.ACTION_DOWN) downX = e.getX();
                else if (e.getAction() == android.view.MotionEvent.ACTION_MOVE) {
                    float dx = e.getX() - downX;
                    if (Math.abs(dx) > 24 * getResources().getDisplayMetrics().density) {
                        swipeIsland(dx); downX = e.getX(); return true;
                    }
                }
                return super.onTouchEvent(e);
            }
        };
        mIslandRoot.setOrientation(android.widget.LinearLayout.VERTICAL);
        // iOS glass: translucent gradient, specular top edge, bright rim.
        android.graphics.drawable.GradientDrawable islandBg =
            new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF2E2F34, 0xFF1C1D21, 0xFF121316});
        islandBg.setCornerRadius(dp.apply(32));
        islandBg.setStroke(dp.apply(1), 0x66FFFFFF);
        mIslandRoot.setBackground(islandBg);
        mIslandRoot.setPadding(dp.apply(14), dp.apply(8), dp.apply(14), dp.apply(8));
        mIslandRoot.setElevation(dp.apply(12));

        android.widget.LinearLayout collapsed =
            new android.widget.LinearLayout(this);
        collapsed.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        collapsed.setGravity(android.view.Gravity.CENTER_VERTICAL);
        mIslandIcon = new android.widget.ImageView(this);
        mIslandIcon.setLayoutParams(new android.widget.LinearLayout.LayoutParams(
            dp.apply(28), dp.apply(28)));
        collapsed.addView(mIslandIcon);
        mIslandPreview = new TextView(this);
        mIslandPreview.setTextColor(0xFFFFFFFF);
        mIslandPreview.setTextSize(14);
        mIslandPreview.setMaxLines(1);
        mIslandPreview.setMaxWidth(dp.apply(220));
        mIslandPreview.setEllipsize(android.text.TextUtils.TruncateAt.END);
        android.widget.LinearLayout.LayoutParams previewParams =
            new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        previewParams.setMarginStart(dp.apply(8));
        mIslandPreview.setLayoutParams(previewParams);
        mIslandPreview.setVisibility(View.GONE);
        collapsed.addView(mIslandPreview);
        mIslandRoot.addView(collapsed);

        mIslandExpanded = new android.widget.LinearLayout(this);
        mIslandExpanded.setOrientation(android.widget.LinearLayout.VERTICAL);
        mIslandExpanded.setVisibility(View.GONE);
        mIslandExpanded.setPadding(0, dp.apply(8), 0, 0);
        // Navigation lives inside the island: home, drawer, AI, music, new.
        android.widget.LinearLayout navRow = new android.widget.LinearLayout(this);
        navRow.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        navRow.setGravity(android.view.Gravity.CENTER);
        navRow.addView(islandNavItem(R.drawable.ic_kaimux_home, "Home",
            v -> goHome()));
        navRow.addView(islandNavItem(R.drawable.ic_menu, "Sessions",
            v -> getDrawer().openDrawer(Gravity.LEFT)));
        navRow.addView(islandNavItem(R.drawable.ic_kaimux_sparkles, "AI",
            v -> showAiCommandPalette()));
        navRow.addView(islandNavItem(R.drawable.ic_kaimux_music_note, "Music",
            v -> startActivity(new Intent(this,
                com.termux.app.home.MusicActivity.class))));
        navRow.addView(islandNavItem(R.drawable.ic_add, "New",
            v -> mTermuxTerminalSessionActivityClient.addNewSession(false, null)));
        navRow.setVisibility(View.GONE);
        mIslandExpanded.addView(navRow);

        // Session chips: switch without opening the drawer.
        mIslandSessions = new android.widget.LinearLayout(this);
        mIslandSessions.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        mIslandSessions.setGravity(android.view.Gravity.CENTER);
        mIslandSessions.setPadding(0, dp.apply(6), 0, 0);
        mIslandExpanded.addView(mIslandSessions);

        mIslandDetail = new TextView(this);
        mIslandDetail.setTextColor(0xFFFFFFFF);
        mIslandDetail.setTextSize(13);
        mIslandDetail.setGravity(android.view.Gravity.CENTER);
        mIslandDetail.setMaxLines(5);
        mIslandDetail.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mIslandExpanded.addView(mIslandDetail);

        mIslandControls = new android.widget.LinearLayout(this);
        mIslandControls.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        mIslandControls.setGravity(android.view.Gravity.CENTER);
        mIslandControls.setPadding(0, dp.apply(6), 0, 0);
        mIslandToggle = islandButton(R.drawable.ic_kaimux_pause, v -> {
            if (mMusicService != null) mMusicService.toggle();
        });
        mIslandControls.addView(islandButton(R.drawable.ic_kaimux_volume, v ->
            adjustMusicVolume(android.media.AudioManager.ADJUST_LOWER)));
        mIslandControls.addView(islandButton(R.drawable.ic_kaimux_previous, v -> {
            if (mMusicService != null) mMusicService.playPrevious();
        }));
        mIslandControls.addView(mIslandToggle);
        mIslandControls.addView(islandButton(R.drawable.ic_kaimux_next, v -> {
            if (mMusicService != null) mMusicService.playNext(true);
        }));
        mIslandControls.addView(islandButton(R.drawable.ic_kaimux_volume, v ->
            adjustMusicVolume(android.media.AudioManager.ADJUST_RAISE)));
        mIslandControls.addView(islandButton(R.drawable.ic_kaimux_stop, v -> {
            if (mMusicService != null) mMusicService.stopPlayback();
        }));
        mIslandControls.addView(islandButton(R.drawable.ic_kaimux_music_note, v ->
            startActivity(new Intent(this,
                com.termux.app.home.MusicPlayerActivity.class))));
        mIslandExpanded.addView(mIslandControls);
        mIslandRoot.addView(mIslandExpanded);

        mIslandRoot.setOnClickListener(v -> {
            if (mIslandSuppressClick) { mIslandSuppressClick = false; return; }
            if (mIslandDest >= 0) { goIslandDest(); return; }
            applyIslandState(!mIslandExpandedState);
        });

        android.widget.FrameLayout decor =
            (android.widget.FrameLayout) getWindow().getDecorView();
        android.widget.FrameLayout.LayoutParams params =
            new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.TOP | android.view.Gravity.CENTER_HORIZONTAL);
        params.topMargin = dp.apply(10);
        params.leftMargin = dp.apply(16);
        params.rightMargin = dp.apply(16);
        decor.addView(mIslandRoot, params);

        View terminalView = findViewById(R.id.terminal_view);
        if (terminalView != null) terminalView.setPadding(0, 0, 0, 0);
        refreshIsland();
    }

    /** Swipe cycles one icon: session, Home, Files, Music, AI, Settings, New. */
    private void swipeIsland(float dx) {
        long now = android.os.SystemClock.uptimeMillis();
        if (now - mIslandLastSwipe < 450) return;
        mIslandLastSwipe = now;
        mIslandSuppressClick = true;
        int count = 7;
        mIslandDest = mIslandDest + (dx < 0 ? 1 : -1);
        if (mIslandDest >= count) mIslandDest = -1;
        if (mIslandDest < -1) mIslandDest = count - 1;
        int[] icons = {R.drawable.ic_kaimux_home, R.drawable.ic_kaimux_files,
            R.drawable.ic_kaimux_music_note, R.drawable.ic_kaimux_sparkles,
            R.drawable.ic_kaimux_settings, R.drawable.ic_add,
            R.drawable.ic_menu};
        if (mIslandDest >= 0) {
            mIslandIcon.setImageResource(icons[mIslandDest]);
            applyIslandState(false);
        } else {
            refreshIsland();
        }
        float density = getResources().getDisplayMetrics().density;
        mIslandRoot.setTranslationX(dx < 0 ? 18 * density : -18 * density);
        mIslandRoot.animate().translationX(0).setDuration(260)
            .setInterpolator(new android.view.animation.OvershootInterpolator(1.8f))
            .start();
    }

    private void goIslandDest() {
        int dest = mIslandDest;
        mIslandDest = -1;
        refreshIsland();
        switch (dest) {
            case 0: goHome(); break;
            case 1: startActivity(new Intent(this,
                com.termux.app.home.FileBrowserActivity.class)); break;
            case 2: startActivity(new Intent(this,
                com.termux.app.home.MusicActivity.class)); break;
            case 3: showAiCommandPalette(); break;
            case 4: startActivity(new Intent(this,
                com.termux.app.activities.SettingsActivity.class)); break;
            case 5: mTermuxTerminalSessionActivityClient.addNewSession(false, null); break;
            case 6: getDrawer().openDrawer(Gravity.LEFT); break;
            default: break;
        }
        overridePendingTransition(0, 0);
    }

    private android.widget.ImageButton islandButton(int icon,
            View.OnClickListener listener) {
        float density = getResources().getDisplayMetrics().density;
        android.widget.ImageButton button = new android.widget.ImageButton(this);
        button.setImageResource(icon);
        button.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        button.setColorFilter(0xFFFFFFFF);
        int size = (int) (40 * density);
        button.setLayoutParams(new android.widget.LinearLayout.LayoutParams(size, size));
        button.setOnClickListener(listener);
        return button;
    }

    private android.widget.LinearLayout islandNavItem(int icon, String label,
            View.OnClickListener listener) {
        float density = getResources().getDisplayMetrics().density;
        android.widget.LinearLayout item = new android.widget.LinearLayout(this);
        item.setOrientation(android.widget.LinearLayout.VERTICAL);
        item.setGravity(android.view.Gravity.CENTER);
        int width = (int) (56 * density);
        item.setLayoutParams(new android.widget.LinearLayout.LayoutParams(
            width, android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        android.widget.ImageButton button = islandButton(icon, listener);
        item.addView(button);
        TextView text = new TextView(this);
        text.setText(label);
        text.setTextColor(0xFFC4C4CC);
        text.setTextSize(10);
        text.setGravity(android.view.Gravity.CENTER);
        item.addView(text);
        item.setOnClickListener(listener);
        return item;
    }

    private void refreshIslandSessions() {
        if (mIslandSessions == null || mTermuxService == null) return;
        mIslandSessions.removeAllViews();
        float density = getResources().getDisplayMetrics().density;
        java.util.List<com.termux.shared.termux.shell.command.runner.terminal.TermuxSession> sessions =
            mTermuxService.getTermuxSessions();
        com.termux.terminal.TerminalSession current = getCurrentSession();
        for (int i = 0; i < sessions.size(); i++) {
            com.termux.terminal.TerminalSession session =
                sessions.get(i).getTerminalSession();
            if (session == null) continue;
            TextView chip = new TextView(this);
            String title = session.getTitle();
            chip.setText(title != null && !title.isEmpty()
                ? title : "Session " + (i + 1));
            chip.setTextSize(12);
            chip.setMaxLines(1);
            chip.setEllipsize(android.text.TextUtils.TruncateAt.END);
            boolean active = session == current;
            chip.setTextColor(active ? 0xFF0C120E : 0xFFFFFFFF);
            android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
            bg.setColor(active ? 0xFF96D5AF : 0xFF2A2A2E);
            bg.setCornerRadius(14 * density);
            chip.setBackground(bg);
            int padH = (int) (12 * density);
            int padV = (int) (6 * density);
            chip.setPadding(padH, padV, padH, padV);
            android.widget.LinearLayout.LayoutParams params =
                new android.widget.LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMarginStart((int) (6 * density));
            chip.setLayoutParams(params);
            chip.setOnClickListener(v -> {
                mTermuxTerminalSessionActivityClient.setCurrentSession(session);
                refreshIsland();
            });
            mIslandSessions.addView(chip);
        }
    }

    /** Tap toggles; terminal slides down instead of being covered. */
    private void applyIslandState(boolean expanded) {
        mIslandExpandedState = expanded;
        if (expanded) refreshIslandSessions();
        if (mIslandExpanded != null) {
            mIslandExpanded.setVisibility(expanded ? View.VISIBLE : View.GONE);
        }
        // Springy pop on every toggle.
        if (mIslandRoot != null) {
            mIslandRoot.setScaleX(0.92f);
            mIslandRoot.setScaleY(0.92f);
            mIslandRoot.animate().scaleX(1f).scaleY(1f).setDuration(320)
                .setInterpolator(new android.view.animation.OvershootInterpolator(2.2f))
                .start();
            // Push terminal below the island's current height.
            mIslandRoot.post(() -> {
                View drawer = findViewById(R.id.drawer_layout);
                if (drawer != null && drawer.getLayoutParams()
                        instanceof android.widget.RelativeLayout.LayoutParams) {
                    android.widget.RelativeLayout.LayoutParams params =
                        (android.widget.RelativeLayout.LayoutParams)
                            drawer.getLayoutParams();
                    int target = mIslandRoot.getHeight()
                        + (int) (18 * getResources().getDisplayMetrics().density);
                    android.animation.ValueAnimator animator =
                        android.animation.ValueAnimator.ofInt(params.topMargin, target);
                    animator.setDuration(300);
                    animator.setInterpolator(
                        new android.view.animation.OvershootInterpolator(1.4f));
                    animator.addUpdateListener(a -> {
                        params.topMargin = (int) a.getAnimatedValue();
                        drawer.setLayoutParams(params);
                    });
                    animator.start();
                }
            });
        }
    }

    /** Pulse on new activity; music bounces, the rest scales. */
    private void pulseIsland(boolean music) {
        if (mIslandRoot == null) return;
        if (music) {
            mIslandRoot.animate().translationYBy(-10f).alpha(0.8f)
                .setDuration(200).withEndAction(() ->
                    mIslandRoot.animate().translationYBy(10f).alpha(1f)
                        .setDuration(200).start()).start();
        } else {
            mIslandRoot.animate().scaleX(1.05f).scaleY(1.05f)
                .setDuration(100).withEndAction(() ->
                    mIslandRoot.animate().scaleX(1f).scaleY(1f)
                        .setDuration(100).start()).start();
        }
    }

    private void adjustMusicVolume(int direction) {
        android.media.AudioManager audio = (android.media.AudioManager)
            getSystemService(android.content.Context.AUDIO_SERVICE);
        if (audio != null) {
            audio.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, direction,
                android.media.AudioManager.FLAG_SHOW_UI);
        }
    }

    private void bindMiniPlayer() {
        if (mMusicBound) return;
        mMusicBound = bindService(
            new Intent(this, com.termux.app.home.MusicPlayerService.class),
            mMusicConnection, android.content.Context.BIND_AUTO_CREATE);
    }

    private void unbindMiniPlayer() {
        if (!mMusicBound) return;
        if (mMusicService != null) mMusicService.removeListener(mMusicListener);
        try {
            unbindService(mMusicConnection);
        } catch (Exception ignored) {
        }
        mMusicBound = false;
        mMusicService = null;
    }

    private void refreshMiniPlayer() {
        runOnUiThread(this::refreshIsland);
    }

    /**
     * One island space, many activities. Priority: AI working, then music,
     * then the live session with battery.
     */
    private void refreshIsland() {
        if (mIslandRoot == null) return;
        com.termux.app.home.Track track =
            mMusicService != null ? mMusicService.getCurrentTrack() : null;
        String previousActivity = mIslandActivity;

        if ("ai".equals(mIslandActivity)) {
            mIslandIcon.setImageResource(R.drawable.ic_kaimux_sparkles);
            mIslandPreview.setText(mIslandTitle);
            mIslandDetail.setText(mIslandSubtitle);
            mIslandControls.setVisibility(View.GONE);
        } else if (track != null) {
            mIslandActivity = "music";
            mIslandTitle = track.displayTitle();
            mIslandSubtitle = track.displayArtist();
            android.graphics.Bitmap cached =
                com.termux.app.home.ArtworkLoader.getCached(track);
            if (cached != null) {
                mIslandIcon.setImageBitmap(cached);
            } else {
                mIslandIcon.setImageResource(R.drawable.ic_kaimux_music_note);
                com.termux.app.home.ArtworkLoader.load(this, track, bitmap -> {
                    if (bitmap != null && "music".equals(mIslandActivity)) {
                        runOnUiThread(() -> mIslandIcon.setImageBitmap(bitmap));
                    }
                });
            }
            mIslandPreview.setText(getString(R.string.kaimux_now_playing, mIslandTitle));
            mIslandDetail.setText(mIslandTitle + "\n" + mIslandSubtitle);
            mIslandControls.setVisibility(View.VISIBLE);
            mIslandToggle.setImageResource(mMusicService.isPlaying()
                ? R.drawable.ic_kaimux_pause : R.drawable.ic_kaimux_play);
        } else {
            mIslandActivity = "session";
            mIslandIcon.setImageResource(R.drawable.ic_kaimux_terminal);
            int sessions = mTermuxService != null
                ? mTermuxService.getTermuxSessions().size() : 0;
            mIslandTitle = sessions == 1 ? "1 session" : sessions + " sessions";
            mIslandSubtitle = batterySummary();
            mIslandPreview.setText(mIslandTitle);
            mIslandDetail.setText(mIslandSubtitle);
            mIslandControls.setVisibility(View.GONE);
        }

        if (!mIslandActivity.equals(previousActivity)) {
            pulseIsland("music".equals(mIslandActivity));
        }
        applyIslandState(mIslandExpandedState);
    }

    private String batterySummary() {
        try {
            android.content.Intent battery = registerReceiver(null,
                new android.content.IntentFilter(
                    android.content.Intent.ACTION_BATTERY_CHANGED));
            if (battery == null) return "Kaimux";
            int level = battery.getIntExtra(
                android.os.BatteryManager.EXTRA_LEVEL, -1);
            int scale = battery.getIntExtra(
                android.os.BatteryManager.EXTRA_SCALE, 100);
            int status = battery.getIntExtra(
                android.os.BatteryManager.EXTRA_STATUS, -1);
            boolean charging = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING
                || status == android.os.BatteryManager.BATTERY_STATUS_FULL;
            int percent = scale > 0 ? level * 100 / scale : level;
            return "Battery " + percent + "%" + (charging ? " · charging" : "");
        } catch (Exception e) {
            return "Kaimux";
        }
    }

    /** AI activity takes over the island while it works. */
    private void setIslandAiActivity(String title, String subtitle) {
        mIslandActivity = "ai";
        mIslandTitle = title;
        mIslandSubtitle = subtitle;
        runOnUiThread(this::refreshIsland);
    }

    /**
     * Rebuild the session rail when the session set changes, and refresh labels and selection
     * in place when only a title changed.
     */
    public void refreshSessionRail() {
        if (mSessionRailList == null) return;

        TermuxService service = mTermuxService;
        if (service == null) {
            showSessionRailMessage(getString(R.string.session_rail_starting), true);
            if (mSessionCountView != null) mSessionCountView.setText(null);
            return;
        }

        List<TermuxSession> sessions = service.getTermuxSessions();
        int sessionCount = sessions.size();

        if (mSessionCountView != null) {
            if (sessionCount == 0) {
                mSessionCountView.setText(getResources().getQuantityString(R.plurals.session_count, 0, com.termux.app.home.IdFormat.number(0)));
            } else {
                mSessionCountView.setText(getResources().getQuantityString(R.plurals.session_count, sessionCount, com.termux.app.home.IdFormat.number(sessionCount)));
            }
        }

        if (sessionCount == 0) {
            mSessionRailList.removeAllViews();
            if (mHasSeenTermuxSession) {
                showSessionRailMessage(getString(R.string.no_sessions), false);
            } else {
                showSessionRailMessage(getString(R.string.session_rail_starting), true);
            }
            return;
        }

        mHasSeenTermuxSession = true;
        mSessionRailMessage.setVisibility(View.GONE);
        mSessionRailScroll.setVisibility(View.VISIBLE);

        boolean rebuild = mSessionRailList.getChildCount() != sessionCount;
        if (!rebuild) {
            for (int i = 0; i < sessionCount; i++) {
                TerminalSession session = sessions.get(i).getTerminalSession();
                if (mSessionRailList.getChildAt(i).getTag() != session) {
                    rebuild = true;
                    break;
                }
            }
        }

        if (rebuild) {
            mSessionRailList.removeAllViews();
            for (int i = 0; i < sessionCount; i++) {
                TerminalSession session = sessions.get(i).getTerminalSession();
                TextView chip = (TextView) getLayoutInflater().inflate(R.layout.item_session_chip, mSessionRailList, false);
                chip.setTag(session);
                chip.setOnClickListener(v -> {
                    if (mTermuxTerminalSessionActivityClient != null)
                        mTermuxTerminalSessionActivityClient.setCurrentSession(session);
                });
                chip.setOnLongClickListener(v -> {
                    if (mTermuxTerminalSessionActivityClient != null) {
                        mTermuxTerminalSessionActivityClient.renameSession(session);
                        return true;
                    }
                    return false;
                });
                mSessionRailList.addView(chip);
            }
        }

        for (int i = 0; i < sessionCount; i++) {
            TerminalSession session = sessions.get(i).getTerminalSession();
            View child = mSessionRailList.getChildAt(i);
            if (child instanceof TextView) {
                String label = getSessionChipLabel(session, i);
                TextView chip = (TextView) child;
                chip.setText(label);
                chip.setContentDescription(getString(R.string.session_chip_description, label, i + 1));
            }
        }

        refreshSessionRailSelection();
    }

    private void showSessionRailMessage(String message, boolean loading) {
        if (mSessionRailMessage == null) return;
        mSessionRailScroll.setVisibility(View.GONE);
        mSessionRailMessage.setVisibility(View.VISIBLE);
        mSessionRailStatus.setText(message);
        mSessionRailProgress.setVisibility(loading ? View.VISIBLE : View.GONE);
    }

    private String getSessionChipLabel(TerminalSession session, int index) {
        String label = session.mSessionName;
        if (TextUtils.isEmpty(label)) label = session.getTitle();
        if (TextUtils.isEmpty(label)) label = getString(R.string.session_default_name, index + 1);
        label = label.replace('\n', ' ').trim();
        return "[" + (index + 1) + "] " + label;
    }

    /** Update selected-state styling without rebuilding the rail. */
    public void refreshSessionRailSelection() {
        if (mSessionRailList == null) return;

        TerminalSession currentSession = getCurrentSession();
        View activeChip = null;
        for (int i = 0; i < mSessionRailList.getChildCount(); i++) {
            View chip = mSessionRailList.getChildAt(i);
            boolean selected = currentSession != null && chip.getTag() == currentSession;
            chip.setActivated(selected);
            if (selected) activeChip = chip;
        }

        if (activeChip != null && mSessionRailScroll.getVisibility() == View.VISIBLE) {
            final View target = activeChip;
            mSessionRailScroll.post(() -> {
                int scrollX = target.getLeft() - (mSessionRailScroll.getWidth() - target.getWidth()) / 2;
                mSessionRailScroll.smoothScrollTo(Math.max(scrollX, 0), 0);
            });
        }
    }



    private void setToolbarTabs() {
        MaterialButton keysTab = findViewById(R.id.terminal_toolbar_keys_tab);
        MaterialButton typeTab = findViewById(R.id.terminal_toolbar_type_tab);

        keysTab.setOnClickListener(v -> getTerminalToolbarViewPager().setCurrentItem(0, true));
        typeTab.setOnClickListener(v -> getTerminalToolbarViewPager().setCurrentItem(1, true));

        onTerminalToolbarPageSelected(getTerminalToolbarViewPager().getCurrentItem());
    }

    /** Update tab styling and page height whenever the toolbar page changes. */
    public void onTerminalToolbarPageSelected(int position) {
        MaterialButton keysTab = findViewById(R.id.terminal_toolbar_keys_tab);
        MaterialButton typeTab = findViewById(R.id.terminal_toolbar_type_tab);
        if (keysTab == null || typeTab == null) return;

        applyToolbarTabState(keysTab, position == 0);
        applyToolbarTabState(typeTab, position == 1);
        setTerminalToolbarHeight(position);
    }

    private void applyToolbarTabState(MaterialButton tab, boolean selected) {
        tab.setSelected(selected);
        int backgroundColor = selected
            ? MaterialColors.getColor(tab, com.google.android.material.R.attr.colorSecondaryContainer)
            : Color.TRANSPARENT;
        int textColor = selected
            ? MaterialColors.getColor(tab, com.google.android.material.R.attr.colorOnSecondaryContainer)
            : MaterialColors.getColor(tab, com.google.android.material.R.attr.colorOnSurfaceVariant);
        tab.setBackgroundTintList(ColorStateList.valueOf(backgroundColor));
        tab.setTextColor(textColor);
    }




    @SuppressLint("RtlHardcoded")
    @Override
    public void onBackPressed() {
        if (getDrawer().isDrawerOpen(Gravity.LEFT)) {
            getDrawer().closeDrawers();
        } else {
            finishActivityIfNotFinishing();
        }
    }

    /** Return to the Kaimux home dashboard, wherever this terminal was opened from. */
    public void goHome() {
        Intent intent = new Intent(this, KaimuxHomeActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(intent);
        finishActivityIfNotFinishing();
    }

    public void finishActivityIfNotFinishing() {
        // prevent duplicate calls to finish() if called from multiple places
        if (!TermuxActivity.this.isFinishing()) {
            finish();
        }
    }

    /** Show a toast and dismiss the last one if still visible. */
    public void showToast(String text, boolean longDuration) {
        if (text == null || text.isEmpty()) return;
        if (mLastToast != null) mLastToast.cancel();
        mLastToast = Toast.makeText(TermuxActivity.this, text, longDuration ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT);
        mLastToast.setGravity(Gravity.TOP, 0, 0);
        mLastToast.show();
    }



    @Override
    public void onCreateContextMenu(ContextMenu menu, View v, ContextMenuInfo menuInfo) {
        TerminalSession currentSession = getCurrentSession();
        if (currentSession == null) return;

        boolean autoFillEnabled = mTerminalView.isAutoFillEnabled();

        menu.add(Menu.NONE, CONTEXT_MENU_SELECT_URL_ID, Menu.NONE, R.string.action_select_url);
        menu.add(Menu.NONE, CONTEXT_MENU_SHARE_TRANSCRIPT_ID, Menu.NONE, R.string.action_share_transcript);
        if (!DataUtils.isNullOrEmpty(mTerminalView.getStoredSelectedText()))
            menu.add(Menu.NONE, CONTEXT_MENU_SHARE_SELECTED_TEXT, Menu.NONE, R.string.action_share_selected_text);
        if (autoFillEnabled)
            menu.add(Menu.NONE, CONTEXT_MENU_AUTOFILL_USERNAME, Menu.NONE, R.string.action_autofill_username);
        if (autoFillEnabled)
            menu.add(Menu.NONE, CONTEXT_MENU_AUTOFILL_PASSWORD, Menu.NONE, R.string.action_autofill_password);
        menu.add(Menu.NONE, CONTEXT_MENU_RESET_TERMINAL_ID, Menu.NONE, R.string.action_reset_terminal);
        menu.add(Menu.NONE, CONTEXT_MENU_KILL_PROCESS_ID, Menu.NONE, getResources().getString(R.string.action_kill_process, getCurrentSession().getPid())).setEnabled(currentSession.isRunning());
        menu.add(Menu.NONE, CONTEXT_MENU_STYLING_ID, Menu.NONE, R.string.action_style_terminal);
        menu.add(Menu.NONE, CONTEXT_MENU_TOGGLE_KEEP_SCREEN_ON, Menu.NONE, R.string.action_toggle_keep_screen_on).setCheckable(true).setChecked(mPreferences.shouldKeepScreenOn());
        menu.add(Menu.NONE, CONTEXT_MENU_HELP_ID, Menu.NONE, R.string.action_open_help);
        menu.add(Menu.NONE, CONTEXT_MENU_SETTINGS_ID, Menu.NONE, R.string.action_open_settings);
        menu.add(Menu.NONE, CONTEXT_MENU_REPORT_ID, Menu.NONE, R.string.action_report_issue);
    }

    /** Hook system menu to show context menu instead. */
    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        mTerminalView.showContextMenu();
        return false;
    }

    @Override
    public boolean onContextItemSelected(MenuItem item) {
        TerminalSession session = getCurrentSession();

        switch (item.getItemId()) {
            case CONTEXT_MENU_SELECT_URL_ID:
                mTermuxTerminalViewClient.showUrlSelection();
                return true;
            case CONTEXT_MENU_SHARE_TRANSCRIPT_ID:
                mTermuxTerminalViewClient.shareSessionTranscript();
                return true;
            case CONTEXT_MENU_SHARE_SELECTED_TEXT:
                mTermuxTerminalViewClient.shareSelectedText();
                return true;
            case CONTEXT_MENU_AUTOFILL_USERNAME:
                mTerminalView.requestAutoFillUsername();
                return true;
            case CONTEXT_MENU_AUTOFILL_PASSWORD:
                mTerminalView.requestAutoFillPassword();
                return true;
            case CONTEXT_MENU_RESET_TERMINAL_ID:
                onResetTerminalSession(session);
                return true;
            case CONTEXT_MENU_KILL_PROCESS_ID:
                showKillSessionDialog(session);
                return true;
            case CONTEXT_MENU_STYLING_ID:
                showStylingDialog();
                return true;
            case CONTEXT_MENU_TOGGLE_KEEP_SCREEN_ON:
                toggleKeepScreenOn();
                return true;
            case CONTEXT_MENU_HELP_ID:
                ActivityUtils.startActivity(this, new Intent(this, HelpActivity.class));
                return true;
            case CONTEXT_MENU_SETTINGS_ID:
                ActivityUtils.startActivity(this, new Intent(this, SettingsActivity.class));
                return true;
            case CONTEXT_MENU_REPORT_ID:
                mTermuxTerminalViewClient.reportIssueFromTranscript();
                return true;
            default:
                return super.onContextItemSelected(item);
        }
    }

    @Override
    public void onContextMenuClosed(Menu menu) {
        super.onContextMenuClosed(menu);
        // onContextMenuClosed() is triggered twice if back button is pressed to dismiss instead of tap for some reason
        mTerminalView.onContextMenuClosed(menu);
    }

    private void showKillSessionDialog(TerminalSession session) {
        if (session == null) return;

        final AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setIcon(android.R.drawable.ic_dialog_alert);
        b.setMessage(R.string.title_confirm_kill_process);
        b.setPositiveButton(R.string.kaimux_yes, (dialog, id) -> {
            dialog.dismiss();
            session.finishIfRunning();
        });
        b.setNegativeButton(R.string.kaimux_no, null);
        b.show();
    }

    private void onResetTerminalSession(TerminalSession session) {
        if (session != null) {
            session.reset();
            showToast(getResources().getString(R.string.msg_terminal_reset), true);

            if (mTermuxTerminalSessionActivityClient != null)
                mTermuxTerminalSessionActivityClient.onResetTerminalSession();
        }
    }

    private void showStylingDialog() {
        Intent stylingIntent = new Intent();
        stylingIntent.setClassName(TermuxConstants.TERMUX_STYLING_PACKAGE_NAME, TermuxConstants.TERMUX_STYLING_APP.TERMUX_STYLING_ACTIVITY_NAME);
        try {
            startActivity(stylingIntent);
        } catch (ActivityNotFoundException | IllegalArgumentException e) {
            // The startActivity() call is not documented to throw IllegalArgumentException.
            // However, crash reporting shows that it sometimes does, so catch it here.
            new AlertDialog.Builder(this).setMessage(getString(R.string.error_styling_not_installed))
                .setPositiveButton(R.string.action_styling_install,
                    (dialog, which) -> ActivityUtils.startActivity(this, new Intent(Intent.ACTION_VIEW, Uri.parse(TermuxConstants.TERMUX_STYLING_FDROID_PACKAGE_URL))))
                .setNegativeButton(R.string.kaimux_cancel, null).show();
        }
    }
    private void toggleKeepScreenOn() {
        if (mTerminalView.getKeepScreenOn()) {
            mTerminalView.setKeepScreenOn(false);
            mPreferences.setKeepScreenOn(false);
        } else {
            mTerminalView.setKeepScreenOn(true);
            mPreferences.setKeepScreenOn(true);
        }
    }



    /**
     * For processes to access primary external storage (/sdcard, /storage/emulated/0, ~/storage/shared),
     * termux needs to be granted legacy WRITE_EXTERNAL_STORAGE or MANAGE_EXTERNAL_STORAGE permissions
     * if targeting targetSdkVersion 30 (android 11) and running on sdk 30 (android 11) and higher.
     */
    public void requestStoragePermission(boolean isPermissionCallback) {
        new Thread() {
            @Override
            public void run() {
                // Do not ask for permission again
                int requestCode = isPermissionCallback ? -1 : PermissionUtils.REQUEST_GRANT_STORAGE_PERMISSION;

                // If permission is granted, then also setup storage symlinks.
                if(PermissionUtils.checkAndRequestLegacyOrManageExternalStoragePermission(
                    TermuxActivity.this, requestCode, !isPermissionCallback)) {
                    if (isPermissionCallback)
                        Logger.logInfoAndShowToast(TermuxActivity.this, LOG_TAG,
                            getString(com.termux.shared.R.string.msg_storage_permission_granted_on_request));

                    TermuxInstaller.setupStorageSymlinks(TermuxActivity.this);
                } else {
                    if (isPermissionCallback)
                        Logger.logInfoAndShowToast(TermuxActivity.this, LOG_TAG,
                            getString(com.termux.shared.R.string.msg_storage_permission_not_granted_on_request));
                }
            }
        }.start();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        Logger.logVerbose(LOG_TAG, "onActivityResult: requestCode: " + requestCode + ", resultCode: "  + resultCode + ", data: "  + IntentUtils.getIntentString(data));
        if (requestCode == PermissionUtils.REQUEST_GRANT_STORAGE_PERMISSION) {
            requestStoragePermission(true);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        Logger.logVerbose(LOG_TAG, "onRequestPermissionsResult: requestCode: " + requestCode + ", permissions: "  + Arrays.toString(permissions) + ", grantResults: "  + Arrays.toString(grantResults));
        if (requestCode == PermissionUtils.REQUEST_GRANT_STORAGE_PERMISSION) {
            requestStoragePermission(true);
        }
    }



    public int getNavBarHeight() {
        return mNavBarHeight;
    }

    public TermuxActivityRootView getTermuxActivityRootView() {
        return mTermuxActivityRootView;
    }

    public View getTermuxActivityBottomSpaceView() {
        return mTermuxActivityBottomSpaceView;
    }

    public ExtraKeysView getExtraKeysView() {
        return mExtraKeysView;
    }

    public TermuxTerminalExtraKeys getTermuxTerminalExtraKeys() {
        return mTermuxTerminalExtraKeys;
    }

    public void setExtraKeysView(ExtraKeysView extraKeysView) {
        mExtraKeysView = extraKeysView;
    }

    public DrawerLayout getDrawer() {
        return (DrawerLayout) findViewById(R.id.drawer_layout);
    }


    public ViewPager getTerminalToolbarViewPager() {
        return (ViewPager) findViewById(R.id.terminal_toolbar_view_pager);
    }

    public float getTerminalToolbarDefaultHeight() {
        return mTerminalToolbarDefaultHeight;
    }

    public boolean isTerminalViewSelected() {
        return getTerminalToolbarViewPager().getCurrentItem() == 0;
    }

    public boolean isTerminalToolbarTextInputViewSelected() {
        return getTerminalToolbarViewPager().getCurrentItem() == 1;
    }


    public void termuxSessionListNotifyUpdated() {
        if (mTermuxSessionListViewController != null)
            mTermuxSessionListViewController.notifyDataSetChanged();
        refreshSessionRail();
    }

    /** Called after the visible terminal session changes. */
    public void onSessionChanged() {
        if (mTermuxSessionListViewController != null)
            mTermuxSessionListViewController.notifyDataSetChanged();
        refreshSessionRail();
    }

    public boolean isVisible() {
        return mIsVisible;
    }

    public boolean isOnResumeAfterOnCreate() {
        return mIsOnResumeAfterOnCreate;
    }

    public boolean isActivityRecreated() {
        return mIsActivityRecreated;
    }



    public TermuxService getTermuxService() {
        return mTermuxService;
    }

    public TerminalView getTerminalView() {
        return mTerminalView;
    }

    public TermuxTerminalViewClient getTermuxTerminalViewClient() {
        return mTermuxTerminalViewClient;
    }

    public TermuxTerminalSessionActivityClient getTermuxTerminalSessionClient() {
        return mTermuxTerminalSessionActivityClient;
    }

    @Nullable
    public TerminalSession getCurrentSession() {
        if (mTerminalView != null)
            return mTerminalView.getCurrentSession();
        else
            return null;
    }

    public TermuxAppSharedPreferences getPreferences() {
        return mPreferences;
    }

    public TermuxAppSharedProperties getProperties() {
        return mProperties;
    }




    public static void updateTermuxActivityStyling(Context context, boolean recreateActivity) {
        // Make sure that terminal styling is always applied.
        Intent stylingIntent = new Intent(TERMUX_ACTIVITY.ACTION_RELOAD_STYLE);
        stylingIntent.putExtra(TERMUX_ACTIVITY.EXTRA_RECREATE_ACTIVITY, recreateActivity);
        context.sendBroadcast(stylingIntent);
    }

    private void registerTermuxActivityBroadcastReceiver() {
        IntentFilter intentFilter = new IntentFilter();
        intentFilter.addAction(TERMUX_ACTIVITY.ACTION_NOTIFY_APP_CRASH);
        intentFilter.addAction(TERMUX_ACTIVITY.ACTION_RELOAD_STYLE);
        intentFilter.addAction(TERMUX_ACTIVITY.ACTION_REQUEST_PERMISSIONS);

        registerReceiver(mTermuxActivityBroadcastReceiver, intentFilter);
    }

    private void unregisterTermuxActivityBroadcastReceiver() {
        unregisterReceiver(mTermuxActivityBroadcastReceiver);
    }

    private void fixTermuxActivityBroadcastReceiverIntent(Intent intent) {
        if (intent == null) return;

        String extraReloadStyle = intent.getStringExtra(TERMUX_ACTIVITY.EXTRA_RELOAD_STYLE);
        if ("storage".equals(extraReloadStyle)) {
            intent.removeExtra(TERMUX_ACTIVITY.EXTRA_RELOAD_STYLE);
            intent.setAction(TERMUX_ACTIVITY.ACTION_REQUEST_PERMISSIONS);
        }
    }

    class TermuxActivityBroadcastReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;

            if (mIsVisible) {
                fixTermuxActivityBroadcastReceiverIntent(intent);

                switch (intent.getAction()) {
                    case TERMUX_ACTIVITY.ACTION_NOTIFY_APP_CRASH:
                        Logger.logDebug(LOG_TAG, "Received intent to notify app crash");
                        TermuxCrashUtils.notifyAppCrashFromCrashLogFile(context, LOG_TAG);
                        return;
                    case TERMUX_ACTIVITY.ACTION_RELOAD_STYLE:
                        Logger.logDebug(LOG_TAG, "Received intent to reload styling");
                        reloadActivityStyling(intent.getBooleanExtra(TERMUX_ACTIVITY.EXTRA_RECREATE_ACTIVITY, true));
                        return;
                    case TERMUX_ACTIVITY.ACTION_REQUEST_PERMISSIONS:
                        Logger.logDebug(LOG_TAG, "Received intent to request storage permissions");
                        requestStoragePermission(false);
                        return;
                    default:
                }
            }
        }
    }

    private void reloadActivityStyling(boolean recreateActivity) {
        if (mProperties != null) {
            reloadProperties();

            if (mExtraKeysView != null) {
                mExtraKeysView.setButtonTextAllCaps(mProperties.shouldExtraKeysTextBeAllCaps());
                mExtraKeysView.reload(mTermuxTerminalExtraKeys.getExtraKeysInfo(), mTerminalToolbarDefaultHeight);
            }

            // Update NightMode.APP_NIGHT_MODE
            TermuxThemeUtils.setAppNightMode(mProperties.getNightMode());
        }

        setMargins();
        setTerminalToolbarHeight();

        FileReceiverActivity.updateFileReceiverActivityComponentsState(this);

        if (mTermuxTerminalSessionActivityClient != null)
            mTermuxTerminalSessionActivityClient.onReloadActivityStyling();

        if (mTermuxTerminalViewClient != null)
            mTermuxTerminalViewClient.onReloadActivityStyling();

        // To change the activity and drawer theme, activity needs to be recreated.
        // It will destroy the activity, including all stored variables and views, and onCreate()
        // will be called again. Extra keys input text, terminal sessions and transcripts will be preserved.
        if (recreateActivity) {
            Logger.logDebug(LOG_TAG, "Recreating activity");
            TermuxActivity.this.recreate();
        }
    }



    public static void startTermuxActivity(@NonNull final Context context) {
        ActivityUtils.startActivity(context, newInstance(context));
    }

    public static Intent newInstance(@NonNull final Context context) {
        Intent intent = new Intent(context, TermuxActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return intent;
    }

}
