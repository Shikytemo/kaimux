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
    public static final String EXTRA_QUICK_COMMAND = "com.termux.app.EXTRA_QUICK_COMMAND";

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
    private LinearLayout mDrawerSessionList;
    private TextView mSessionCountView;
    private boolean mHasSeenTermuxSession;
    private String mQuickSolveCommand;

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

        com.termux.app.home.Kaimux2026.INSTANCE.applyGlassOverlay(this);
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



        setNewSessionButtonView();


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

        if (intent != null) {
            final String quickCmd = intent.getStringExtra(EXTRA_QUICK_COMMAND);
            if (quickCmd != null && !quickCmd.isEmpty() && mTerminalView != null) {
                mTerminalView.post(() -> {
                    TerminalSession s = getCurrentSession();
                    if (s != null) s.write(quickCmd + "\n");
                });
            }
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        com.termux.app.home.BlurFocus.enter(this);
        if (intent != null) {
            final String quickCmd = intent.getStringExtra(EXTRA_QUICK_COMMAND);
            if (quickCmd != null && !quickCmd.isEmpty() && mTerminalView != null) {
                mTerminalView.post(() -> {
                    TerminalSession s = getCurrentSession();
                    if (s != null) s.write(quickCmd + "\n");
                });
            }
        }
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
        // Sessions live in the glass drawer now (design 2026-12-18);
        // refreshSessionRail() rebuilds its rows from real sessions.
        refreshSessionRail();
    }



    private void setTerminalToolbarView(Bundle savedInstanceState) {
        mTermuxTerminalExtraKeys = new TermuxTerminalExtraKeys(this, mTerminalView,
            mTermuxTerminalViewClient, mTermuxTerminalSessionActivityClient);

        // Extra-keys strip + prompt row are part of the Terminal design and
        // always shown above the nav pill (Kaii 2026-12-18: the old
        // show/hide pref left the strip missing on his phone).
        View toolbarContainer = findViewById(R.id.terminal_toolbar_container);
        if (toolbarContainer != null) toolbarContainer.setVisibility(View.VISIBLE);

        mTerminalToolbarDefaultHeight = 38 * getResources().getDisplayMetrics().density;

        // Extra keys: design strip first (ESC TAB CTRL / - |), the rest of the
        // old keys continue to the right and are reached by swiping the strip.
        ExtraKeysView extraKeysView = findViewById(R.id.terminal_toolbar_extra_keys);
        if (extraKeysView != null) {
            extraKeysView.setExtraKeysViewClient(mTermuxTerminalExtraKeys);
            extraKeysView.setButtonTextAllCaps(mProperties.shouldExtraKeysTextBeAllCaps());
            setExtraKeysView(extraKeysView);
            extraKeysView.reload(mTermuxTerminalExtraKeys.getExtraKeysInfo(),
                mTerminalToolbarDefaultHeight);
            sizeExtraKeysStrip(extraKeysView);
            if (mProperties.isUsingFullScreen() && mProperties.isUsingFullScreenWorkAround()) {
                com.termux.app.terminal.io.FullScreenWorkAround.apply(this);
            }
        }

        // Prompt row: type a command, Enter / send button runs it in the
        // active session. Tapping the buffer still gives direct input.
        final EditText promptInput = findViewById(R.id.terminal_toolbar_text_input);
        if (promptInput != null) {
            if (savedInstanceState != null) {
                String savedTextInput = savedInstanceState.getString(ARG_TERMINAL_TOOLBAR_TEXT_INPUT);
                if (savedTextInput != null) promptInput.setText(savedTextInput);
            }
            promptInput.setOnEditorActionListener((v, actionId, event) -> {
                sendPromptCommand(promptInput);
                return true;
            });
        }
        View sendButton = findViewById(R.id.terminal_toolbar_send_button);
        if (sendButton != null && promptInput != null) {
            sendButton.setOnClickListener(v -> sendPromptCommand(promptInput));
        }
        View promptSign = findViewById(R.id.terminal_prompt_sign);
        if (promptSign != null) {
            // The AI command palette used to be a rail button; the design
            // rail has no room for it, so it lives on long-press of "$".
            promptSign.setOnLongClickListener(v -> {
                showAiCommandPalette();
                return true;
            });
        }
    }

    /** Send the prompt row text as a command to the active session. */
    private void sendPromptCommand(EditText promptInput) {
        TerminalSession session = getCurrentSession();
        if (session == null) return;
        if (session.isRunning()) {
            String command = promptInput.getText().toString();
            session.write(command + "\r");
        } else {
            mTermuxTerminalSessionActivityClient.removeFinishedSession(session);
        }
        promptInput.setText("");
    }

    /**
     * Size the extra-keys strip so the first six keys (the design row)
     * exactly fill the visible width and the remaining keys scroll.
     * Custom multi-row matrices keep the full width per row.
     */
    private void sizeExtraKeysStrip(ExtraKeysView extraKeysView) {
        View scroll = findViewById(R.id.terminal_extra_keys_scroll);
        if (scroll == null || mTermuxTerminalExtraKeys.getExtraKeysInfo() == null) return;
        com.termux.shared.termux.extrakeys.ExtraKeyButton[][] matrix = mTermuxTerminalExtraKeys.getExtraKeysInfo().getMatrix();
        if (matrix == null || matrix.length != 1 || matrix[0].length <= 6) return;
        final int keyCount = matrix[0].length;
        // Root padding is 20dp on each side; the first six keys fill it.
        float density = getResources().getDisplayMetrics().density;
        int visibleWidth = getResources().getDisplayMetrics().widthPixels - Math.round(40 * density);
        ViewGroup.LayoutParams params = extraKeysView.getLayoutParams();
        params.width = Math.round(visibleWidth * keyCount / 6f);
        extraKeysView.setMinimumWidth(params.width);
        extraKeysView.setLayoutParams(params);
    }

    private void setTerminalToolbarHeight() {
        // Prompt row + one extra-keys row have fixed heights in the design;
        // only the strip width depends on the matrix.
        if (mExtraKeysView != null) sizeExtraKeysStrip(mExtraKeysView);
    }

    public void toggleTerminalToolbar() {
        // Strip stays visible by design; the old toggle hid the extra keys.
        View toolbarView = findViewById(R.id.terminal_toolbar_container);
        if (toolbarView != null) toolbarView.setVisibility(View.VISIBLE);
        Logger.showToast(this, getString(R.string.msg_enabling_terminal_toolbar), true);
    }

    private void saveTerminalToolbarTextInput(Bundle savedInstanceState) {
        if (savedInstanceState == null) return;

        final EditText textInputView = findViewById(R.id.terminal_toolbar_text_input);
        if (textInputView != null) {
            String textInput = textInputView.getText().toString();
            if (!textInput.isEmpty()) savedInstanceState.putString(ARG_TERMINAL_TOOLBAR_TEXT_INPUT, textInput);
        }
    }


    private void setNewSessionButtonView() {
        View newSessionButton = findViewById(R.id.new_session_button);
        newSessionButton.setOnClickListener(v -> mTermuxTerminalSessionActivityClient.addNewSession(false, null));
        newSessionButton.setOnLongClickListener(v -> {
            showNewNamedSessionDialog();
            return true;
        });
        setFloatingNav();
    }

    private void showNewNamedSessionDialog() {
        TextInputDialogUtils.textInput(TermuxActivity.this, R.string.title_create_named_session, null,
            R.string.action_create_named_session_confirm, text -> mTermuxTerminalSessionActivityClient.addNewSession(false, text),
            R.string.action_new_session_failsafe, text -> mTermuxTerminalSessionActivityClient.addNewSession(true, text),
            -1, null, null);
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
            @Override public void onDrawerOpened(View drawerView) {
                hideKeyboardForDrawer();
                refreshSessionRail();
            }
            @Override public void onDrawerClosed(View drawerView) {}
            @Override public void onDrawerStateChanged(int newState) {}
        });
        mDrawerSessionList = findViewById(R.id.drawer_session_list);
        mSessionCountView = findViewById(R.id.session_count);

        // Hamburger opens the glass session drawer (design 2026-12-18);
        // the old header session pills are gone, no duplication.
        View menuButton = findViewById(R.id.terminal_session_menu_button);
        if (menuButton != null)
            menuButton.setOnClickListener(v -> getDrawer().openDrawer(Gravity.LEFT));
        View drawerClose = findViewById(R.id.terminal_drawer_close);
        if (drawerClose != null)
            drawerClose.setOnClickListener(v -> getDrawer().closeDrawers());
        setSelectionBarView();
        setFloatingNav();
    }

    /** Floating Salin + Tanya <agent> bar over a real text selection. */
    private void setSelectionBarView() {
        TextView askLabel = findViewById(R.id.terminal_selection_ask_label);
        if (askLabel != null) askLabel.setText("Tanya "
            + com.termux.app.home.AgentSettings.agentName(this));
        View copy = findViewById(R.id.terminal_selection_copy);
        if (copy != null) copy.setOnClickListener(v -> {
            String text = selectedTerminalText();
            if (text == null || text.trim().isEmpty()) return;
            android.content.ClipboardManager clipboard =
                (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (clipboard != null) clipboard.setPrimaryClip(
                android.content.ClipData.newPlainText("terminal", text));
            TextView label = findViewById(R.id.terminal_selection_copy_label);
            if (label != null) {
                label.setText("Tersalin");
                label.postDelayed(() -> label.setText("Salin"), 1200);
            }
        });
        View ask = findViewById(R.id.terminal_selection_ask);
        if (ask != null) ask.setOnClickListener(v -> showQuickSolve());
        View close = findViewById(R.id.quicksolve_close);
        if (close != null) close.setOnClickListener(v -> hideQuickSolve());
        View run = findViewById(R.id.quicksolve_run);
        if (run != null) run.setOnClickListener(v -> {
            // Suggested command only ever runs on this explicit tap.
            if (mQuickSolveCommand == null || mQuickSolveCommand.trim().isEmpty()) return;
            TerminalSession session = getCurrentSession();
            if (session != null && session.isRunning()) {
                byte[] bytes = (mQuickSolveCommand.trim() + "\n")
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                session.write(bytes, 0, bytes.length);
            }
            hideQuickSolve();
            if (mTerminalView != null) mTerminalView.requestFocus();
        });
        View copyFix = findViewById(R.id.quicksolve_copy);
        if (copyFix != null) copyFix.setOnClickListener(v -> {
            if (mQuickSolveCommand == null) return;
            android.content.ClipboardManager clipboard =
                (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (clipboard != null) clipboard.setPrimaryClip(
                android.content.ClipData.newPlainText("command", mQuickSolveCommand));
            TextView label = findViewById(R.id.quicksolve_copy_label);
            if (label != null) {
                label.setText("Tersalin");
                label.postDelayed(() -> label.setText("Salin"), 1200);
            }
        });
    }

    private String selectedTerminalText() {
        if (mTerminalView == null) return null;
        try {
            return mTerminalView.getSelectedText();
        } catch (Exception e) {
            return null;
        }
    }

    /** Called by the terminal view client when text selection starts/ends. */
    public void onTerminalCopyModeChanged(boolean selecting) {
        View bar = findViewById(R.id.terminal_selection_bar);
        if (bar != null) bar.setVisibility(selecting ? View.VISIBLE : View.GONE);
    }

    private void hideQuickSolve() {
        View sheet = findViewById(R.id.terminal_quicksolve_sheet);
        if (sheet != null) {
            sheet.setVisibility(View.GONE);
            com.termux.app.home.BlurFocus.setBackgroundBlurred(this, false, sheet);
        }
        mQuickSolveCommand = null;
    }

    /** Redact secrets before selected text leaves the device to the agent. */
    static String redactSecrets(String text) {
        if (text == null) return "";
        String out = text;
        out = out.replaceAll("(?i)(password|passwd|token|api[_-]?key|secret|authorization)(\\s*[:=]\\s*)\\S+",
            "$1$2\u2022\u2022\u2022");
        out = out.replaceAll("(?i)bearer\\s+[A-Za-z0-9._\\-]+", "Bearer \u2022\u2022\u2022");
        out = out.replaceAll("ghp_[A-Za-z0-9]{20,}", "ghp_\u2022\u2022\u2022");
        out = out.replaceAll("sk-[A-Za-z0-9]{16,}", "sk-\u2022\u2022\u2022");
        return out;
    }

    private void showQuickSolve() {
        String selected = selectedTerminalText();
        if (selected == null || selected.trim().isEmpty()) {
            // No selection (e.g. opened from elsewhere): use last screen lines.
            TerminalSession session = getCurrentSession();
            if (session != null && session.getEmulator() != null) {
                String transcript = session.getEmulator().getScreen().getTranscriptText();
                String[] lines = transcript.split("\n", -1);
                StringBuilder tail = new StringBuilder();
                for (int i = Math.max(0, lines.length - 12); i < lines.length; i++)
                    tail.append(lines[i]).append('\n');
                selected = tail.toString();
            }
        }
        if (selected == null) selected = "";
        final String contextText = redactSecrets(selected.trim());
        if (mTerminalView != null) mTerminalView.stopTextSelectionMode();
        hideKeyboardForDrawer();
        String agentName = com.termux.app.home.AgentSettings.agentName(this);
        TextView title = findViewById(R.id.quicksolve_title);
        if (title != null) title.setText(agentName + " Quick-Solve");
        TextView context = findViewById(R.id.quicksolve_context);
        if (context != null) {
            String[] lines = contextText.split("\n");
            String last = "";
            for (int i = lines.length - 1; i >= 0; i--) {
                if (!lines[i].trim().isEmpty()) { last = lines[i].trim(); break; }
            }
            context.setText(last);
        }
        TextView diagnosis = findViewById(R.id.quicksolve_diagnosis);
        TextView commandView = findViewById(R.id.quicksolve_command);
        View run = findViewById(R.id.quicksolve_run);
        View copyFix = findViewById(R.id.quicksolve_copy);
        mQuickSolveCommand = null;
        if (commandView != null) commandView.setVisibility(View.GONE);
        if (run != null) run.setVisibility(View.GONE);
        if (copyFix != null) copyFix.setVisibility(View.GONE);
        View sheet = findViewById(R.id.terminal_quicksolve_sheet);
        if (sheet != null) {
            sheet.setVisibility(View.VISIBLE);
            com.termux.app.home.BlurFocus.setBackgroundBlurred(this, true, sheet);
        }
        if (!com.termux.app.home.AgnesAi.isConfigured(this)) {
            if (diagnosis != null) diagnosis.setText(
                "Provider belum terhubung. Hubungkan provider di Pengaturan "
                + agentName + " dulu, lalu Tanya lagi dari teks terpilih.");
            return;
        }
        if (diagnosis != null) diagnosis.setText("Menganalisis\u2026");
        new Thread(() -> {
            String answer;
            try {
                answer = com.termux.app.home.AgnesAi.chat(this,
                    "Kamu ahli shell Termux/Android. Balas Bahasa Indonesia. "
                    + "Baris pertama: diagnosis singkat error berikut. "
                    + "Baris terakhir diawali CMD: berisi tepat satu perintah "
                    + "perbaikan yang aman, tanpa penjelasan setelahnya.",
                    new java.util.ArrayList<>(),
                    "Output terminal terpilih:\n" + contextText);
            } catch (Exception e) {
                answer = null;
            }
            final String result = answer;
            runOnUiThread(() -> {
                if (diagnosis == null) return;
                if (result == null || result.trim().isEmpty()) {
                    diagnosis.setText("Agent tidak menjawab. Cek provider/model di Pengaturan "
                        + agentName + ", lalu coba lagi.");
                    return;
                }
                String diag = result.trim();
                String command = null;
                java.util.regex.Matcher matcher = java.util.regex.Pattern
                    .compile("(?m)^CMD:\\s*(.+)$").matcher(diag);
                if (matcher.find()) {
                    command = matcher.group(1).trim();
                    diag = diag.substring(0, matcher.start()).trim();
                }
                diagnosis.setText(diag);
                mQuickSolveCommand = command;
                if (command != null && !command.isEmpty()) {
                    if (commandView != null) {
                        commandView.setText(command);
                        commandView.setVisibility(View.VISIBLE);
                    }
                    if (run != null) run.setVisibility(View.VISIBLE);
                    if (copyFix != null) copyFix.setVisibility(View.VISIBLE);
                }
            });
        }).start();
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
                    new Thread(() -> {
                        try {
                            String answer = com.termux.app.home.AgnesAi.chat(this,
                                "You are a Termux shell expert on Android. Reply in "
                                    + "Indonesian. First line: exactly one shell command "
                                    + "in a code block. Then one short line explaining it. "
                                    + "Warn clearly before destructive commands.",
                                java.util.Collections.emptyList(), prompt);
                            command[0] = parseAiCommand(answer);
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
     * Rebuild the glass drawer session rows from real sessions and keep
     * the header in sync. Name kept for existing callers.
     */
    public void refreshSessionRail() {
        if (mDrawerSessionList == null)
            mDrawerSessionList = findViewById(R.id.drawer_session_list);
        if (mSessionCountView == null)
            mSessionCountView = findViewById(R.id.session_count);
        TermuxService service = mTermuxService;
        if (service == null) {
            if (mSessionCountView != null) mSessionCountView.setText(null);
            return;
        }
        List<TermuxSession> sessions = service.getTermuxSessions();
        int sessionCount = sessions.size();
        if (mSessionCountView != null) {
            mSessionCountView.setText(getResources().getQuantityString(
                R.plurals.session_count, sessionCount,
                com.termux.app.home.IdFormat.number(sessionCount)));
        }
        View empty = findViewById(R.id.terminal_sessions_list_empty);
        if (empty != null)
            empty.setVisibility(sessionCount == 0 ? View.VISIBLE : View.GONE);
        if (sessionCount > 0) mHasSeenTermuxSession = true;
        if (mDrawerSessionList == null) return;
        mDrawerSessionList.removeAllViews();
        TerminalSession current = getCurrentSession();
        float density = getResources().getDisplayMetrics().density;
        for (int i = 0; i < sessionCount; i++) {
            final int index = i;
            TermuxSession termuxSession = sessions.get(i);
            TerminalSession session = termuxSession.getTerminalSession();
            boolean active = session == current;

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(0, (int) (10 * density), 0, (int) (10 * density));
            if (i > 0) {
                View divider = new View(this);
                divider.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, (int) density)));
                divider.setBackgroundColor(0x66353434);
                mDrawerSessionList.addView(divider);
            }

            View dot = new View(this);
            LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(
                (int) (8 * density), (int) (8 * density));
            dot.setLayoutParams(dotParams);
            dot.setBackgroundResource(R.drawable.bg_kaimux_status_dot);
            dot.setAlpha(active ? 1f : 0.25f);
            row.addView(dot);

            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            textParams.setMarginStart((int) (12 * density));
            texts.setLayoutParams(textParams);

            TextView name = new TextView(this);
            name.setText(getSessionChipLabel(session, i));
            name.setTextColor(active ? 0xFFFFFFFF : 0xFFF4F0EF);
            name.setTextSize(13);
            name.setTypeface(android.graphics.Typeface.MONOSPACE);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(name);

            TextView sub = new TextView(this);
            sub.setText(sessionSubLabel(termuxSession, session));
            sub.setTextColor(0xFFC4C7C7);
            sub.setTextSize(11);
            sub.setTypeface(android.graphics.Typeface.MONOSPACE);
            sub.setSingleLine(true);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(sub);
            row.addView(texts);

            android.widget.ImageButton close = new android.widget.ImageButton(this);
            LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(
                (int) (32 * density), (int) (32 * density));
            close.setLayoutParams(closeParams);
            close.setBackgroundResource(R.drawable.bg_session_chip_normal);
            close.setImageResource(R.drawable.ic_kaimux_close);
            close.setColorFilter(0xFFC4C7C7);
            close.setPadding((int) (8 * density), (int) (8 * density),
                (int) (8 * density), (int) (8 * density));
            close.setContentDescription("Tutup sesi " + (index + 1));
            close.setOnClickListener(v -> {
                // Handles last-session finish + switching to a neighbour.
                if (mTermuxTerminalSessionActivityClient != null)
                    mTermuxTerminalSessionActivityClient.removeFinishedSession(session);
                refreshSessionRail();
            });
            row.addView(close);

            row.setOnClickListener(v -> {
                if (mTermuxTerminalSessionActivityClient != null)
                    mTermuxTerminalSessionActivityClient.setCurrentSession(session);
                getDrawer().closeDrawers();
                refreshSessionRail();
            });
            row.setOnLongClickListener(v -> {
                if (mTermuxTerminalSessionActivityClient != null) {
                    mTermuxTerminalSessionActivityClient.renameSession(session);
                    return true;
                }
                return false;
            });
            mDrawerSessionList.addView(row);
        }
        updateTerminalHeader(current);
    }

    /** Real cwd/host + PID for a drawer row, never dummy. */
    private String sessionSubLabel(TermuxSession termuxSession, TerminalSession session) {
        StringBuilder sb = new StringBuilder();
        try {
            String cwd = termuxSession.getExecutionCommand().workingDirectory;
            if (cwd != null && !cwd.trim().isEmpty()) {
                String home = com.termux.shared.termux.TermuxConstants.TERMUX_HOME_DIR_PATH;
                if (cwd.equals(home)) sb.append("~");
                else if (cwd.startsWith(home + "/")) sb.append("~" + cwd.substring(home.length()));
                else if (cwd.contains("/files/home"))
                    sb.append("~" + cwd.substring(cwd.indexOf("/files/home") + 11));
                else sb.append(cwd);
            }
        } catch (Exception ignored) { }
        if (session != null && session.getPid() > 0) {
            if (sb.length() > 0) sb.append(" \u00b7 ");
            sb.append("PID ").append(session.getPid());
        }
        if (session != null && !session.isRunning()) {
            if (sb.length() > 0) sb.append(" \u00b7 ");
            sb.append("berhenti");
        }
        return sb.toString();
    }

    private String getSessionChipLabel(TerminalSession session, int index) {
        String label = session.mSessionName;
        if (TextUtils.isEmpty(label)) label = session.getTitle();
        if (TextUtils.isEmpty(label)) label = getString(R.string.session_default_name, index + 1);
        label = label.replace('\n', ' ').trim();
        return (index + 1) + " \u00b7 " + label;
    }

    /** Selection changed: drawer rows + header follow the active session. */
    public void refreshSessionRailSelection() {
        refreshSessionRail();
    }



    /** Design header: "Terminal N" + real shell/PID meta, never dummy. */
    private void updateTerminalHeader(TerminalSession current) {
        android.widget.TextView title = findViewById(R.id.terminal_title);
        android.widget.TextView meta = findViewById(R.id.terminal_meta);
        if (title == null || meta == null) return;
        int index = -1;
        String shell = null;
        if (mTermuxService != null && current != null) {
            java.util.List<TermuxSession> sessions =
                mTermuxService.getTermuxSessions();
            for (int i = 0; i < sessions.size(); i++) {
                if (sessions.get(i).getTerminalSession() == current) {
                    index = i;
                    try {
                        shell = sessions.get(i).getExecutionCommand().shellName;
                        if (shell == null || shell.trim().isEmpty()) {
                            String executable = sessions.get(i).getExecutionCommand().executable;
                            if (executable != null && !executable.trim().isEmpty()) {
                                int slash = executable.lastIndexOf('/');
                                shell = slash >= 0 ? executable.substring(slash + 1) : executable;
                            }
                        }
                        // The launcher is "login"; the real shell is the
                        // session process itself (bash/zsh/...).
                        if ("login".equals(shell) && current != null && current.getPid() > 0) {
                            try {
                                java.io.File commFile = new java.io.File("/proc/" + current.getPid() + "/comm");
                                byte[] buffer = new byte[64];
                                try (java.io.FileInputStream in = new java.io.FileInputStream(commFile)) {
                                    int read = in.read(buffer);
                                    if (read > 0) {
                                        String comm = new String(buffer, 0, read,
                                            java.nio.charset.StandardCharsets.UTF_8).trim();
                                        if (!comm.isEmpty() && !"login".equals(comm)) shell = comm;
                                    }
                                }
                            } catch (Exception ignored2) { }
                            if ("login".equals(shell)) {
                                // login execs ~/.termux/shell, else bash.
                                java.io.File shellLink = new java.io.File(getFilesDir(), "home/.termux/shell");
                                try {
                                    if (shellLink.exists()) {
                                        String target = shellLink.getCanonicalFile().getName();
                                        if (!target.isEmpty()) shell = target;
                                    }
                                } catch (Exception ignored2) { }
                                if ("login".equals(shell)
                                        && new java.io.File(getFilesDir(), "usr/bin/bash").exists()) {
                                    shell = "bash";
                                }
                            }
                        }
                    } catch (Exception ignored) { }
                    break;
                }
            }
        }
        String sessionName = current != null ? current.mSessionName : null;
        title.setText(sessionName != null && !sessionName.trim().isEmpty()
            ? sessionName.trim()
            : (index >= 0 ? "Terminal " + (index + 1) : "Terminal"));
        StringBuilder sb = new StringBuilder();
        if (shell != null && !shell.trim().isEmpty()) sb.append(shell.trim());
        else if (current != null && !TextUtils.isEmpty(current.mSessionName))
            sb.append(current.mSessionName.trim());
        if (current != null && current.getPid() > 0) {
            if (sb.length() > 0) sb.append(" \u00b7 ");
            sb.append("PID ").append(current.getPid());
        }
        meta.setText(sb.toString());
    }

    /** Floating pill nav + Menu Lainnya sheet, same handlers as Home. */
    private void setFloatingNav() {
        com.termux.app.home.BlurFocus.enter(this);
        View sheet = findViewById(R.id.terminal_more_sheet);
        View more = findViewById(R.id.term_nav_more);
        if (sheet == null || more == null) return;
        more.setOnClickListener(v -> {
            boolean show = sheet.getVisibility() != View.VISIBLE;
            sheet.setVisibility(show ? View.VISIBLE : View.GONE);
            com.termux.app.home.BlurFocus.setBackgroundBlurred(this, show, sheet);
        });
        findViewById(R.id.terminal_more_close).setOnClickListener(v -> {
            sheet.setVisibility(View.GONE);
            com.termux.app.home.BlurFocus.setBackgroundBlurred(this, false, sheet);
        });
        findViewById(R.id.term_nav_terminal).setOnClickListener(v -> {
            sheet.setVisibility(View.GONE);
            com.termux.app.home.BlurFocus.setBackgroundBlurred(this, false, sheet);
            if (mTerminalView != null) mTerminalView.requestFocus();
        });
        findViewById(R.id.term_nav_home).setOnClickListener(v ->
            com.termux.app.home.BlurFocus.exitThen(this, () ->
                startActivity(new Intent(this,
                    com.termux.app.home.KaimuxHomeActivity.class))));
        android.widget.TextView aiLabel = findViewById(R.id.term_tile_ai_label);
        if (aiLabel != null) aiLabel.setText(
            com.termux.app.home.AgentSettings.agentName(this));
        java.util.Map<Integer, Class<?>> tiles = new java.util.HashMap<>();
        tiles.put(R.id.term_tile_files, com.termux.app.home.FileBrowserActivity.class);
        tiles.put(R.id.term_tile_music, com.termux.app.home.MusicActivity.class);
        tiles.put(R.id.term_tile_github, com.termux.app.home.GitHubActivity.class);
        tiles.put(R.id.term_tile_ai, com.termux.app.home.AiActivity.class);
        tiles.put(R.id.term_tile_sftp, com.termux.app.home.SftpActivity.class);
        tiles.put(R.id.term_tile_ssh, com.termux.app.home.SshManagerActivity.class);
        tiles.put(R.id.term_tile_vault, com.termux.app.home.VaultActivity.class);
        tiles.put(R.id.term_tile_log, com.termux.app.home.LogActivity.class);
        tiles.put(R.id.term_tile_settings,
            com.termux.app.activities.SettingsActivity.class);
        for (java.util.Map.Entry<Integer, Class<?>> e : tiles.entrySet()) {
            View tile = findViewById(e.getKey());
            if (tile != null) tile.setOnClickListener(v -> {
                sheet.setVisibility(View.GONE);
                com.termux.app.home.BlurFocus.setBackgroundBlurred(this, false, sheet);
                com.termux.app.home.BlurFocus.exitThen(this, () ->
                    startActivity(new Intent(this, e.getValue())));
            });
        }
    }

    @SuppressLint("RtlHardcoded")
    @Override
    public void onBackPressed() {
        View quickSolve = findViewById(R.id.terminal_quicksolve_sheet);
        if (quickSolve != null && quickSolve.getVisibility() == View.VISIBLE) {
            hideQuickSolve();
            return;
        }
        View moreSheet = findViewById(R.id.terminal_more_sheet);
        if (moreSheet != null && moreSheet.getVisibility() == View.VISIBLE) {
            moreSheet.setVisibility(View.GONE);
            com.termux.app.home.BlurFocus.setBackgroundBlurred(this, false, moreSheet);
            return;
        }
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
        overridePendingTransition(0, 0);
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


    public float getTerminalToolbarDefaultHeight() {
        return mTerminalToolbarDefaultHeight;
    }

    public boolean isTerminalViewSelected() {
        return !isTerminalToolbarTextInputViewSelected();
    }

    public boolean isTerminalToolbarTextInputViewSelected() {
        View promptInput = findViewById(R.id.terminal_toolbar_text_input);
        return promptInput != null && promptInput.hasFocus();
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
