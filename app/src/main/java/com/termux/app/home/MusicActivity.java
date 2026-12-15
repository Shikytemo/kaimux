package com.termux.app.home;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.termux.R;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Local music library. Mochy's greeting + recents language, rebuilt with
 * platform views so it can live inside Termux without a Compose runtime.
 */
public class MusicActivity extends AppCompatActivity implements MusicPlayerService.Listener {

    private ListView mList;
    private TrackAdapter mAdapter;
    private EditText mSearch;
    private TextView mGreeting;
    private TextView mSongCount;
    private LinearLayout mRecentSection;
    private TextView mRecentHeading;
    private TextView mEmptyHint;
    private LinearLayout mRecentRow;
    private LinearLayout mState;
    private TextView mStateTitle;
    private TextView mStateBody;
    private MaterialButton mStateAction;
    private View mMini;
    private ImageView mMiniArt;
    private TextView mMiniTitle;
    private TextView mMiniArtist;
    private ImageButton mMiniToggle;
    private TextView mProviderLabel;
    private ImageView mProviderIcon;
    private TextView mSubtitle;
    private TextView mStateSource;

    private static final int ACTION_PERMISSION = 0;
    private static final int ACTION_RESCAN = 1;
    private static final int ACTION_NAVIDROME = 2;
    private static final int ACTION_RETRY = 3;
    private static final int ACTION_MONOCHROME = 4;

    private final List<Track> mAll = new ArrayList<>();
    private final List<Track> mShown = new ArrayList<>();
    private final ExecutorService mExecutor = Executors.newSingleThreadExecutor();
    private final Handler mMain = new Handler(Looper.getMainLooper());
    private MusicPlayerService mService;
    private boolean mBound;
    private boolean mLoaded;
    private boolean mDenied;
    private boolean mLoading;
    private int mStateActionMode = ACTION_PERMISSION;
    private String mLoadedProvider = "";
    private final Runnable mRemoteSearch =
        () -> loadRemote(mSearch.getText() == null ? "" : mSearch.getText().toString());

    private final ActivityResultLauncher<String> mPermission =
        registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
            mDenied = !granted;
            loadLibrary();
        });

    private final ActivityResultLauncher<Intent> mMonochromeCheck =
        registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (result.getResultCode() == RESULT_OK) {
                mLoaded = false;
                mLoading = false;
                loadRemote(mSearch.getText() == null ? "" : mSearch.getText().toString());
            }
        });

    private final ServiceConnection mConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            mService = ((MusicPlayerService.LocalBinder) binder).getService();
            mService.addListener(MusicActivity.this);
            refreshMini();
            if (mAdapter != null) mAdapter.notifyDataSetChanged();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            mService = null;
            refreshMini();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_music);

        mList = findViewById(R.id.music_list);
        mState = findViewById(R.id.music_state);
        mStateTitle = findViewById(R.id.music_state_title);
        mStateBody = findViewById(R.id.music_state_body);
        mStateAction = findViewById(R.id.music_state_action);
        mStateSource = findViewById(R.id.music_state_source);
        mStateSource.setOnClickListener(v -> showSources());
        mMini = findViewById(R.id.music_mini_player);
        mMiniArt = findViewById(R.id.music_mini_art);
        mMiniTitle = findViewById(R.id.music_mini_title);
        mMiniArtist = findViewById(R.id.music_mini_artist);
        mMiniToggle = findViewById(R.id.music_mini_toggle);

        View header = LayoutInflater.from(this)
            .inflate(R.layout.view_music_header, mList, false);
        mList.addHeaderView(header, null, false);
        mGreeting = header.findViewById(R.id.music_greeting);
        mSearch = header.findViewById(R.id.music_search);
        mSongCount = header.findViewById(R.id.music_song_count);
        mRecentSection = header.findViewById(R.id.music_recent_section);
        mRecentHeading = header.findViewById(R.id.music_recent_heading);
        mEmptyHint = header.findViewById(R.id.music_empty_hint);
        mRecentRow = header.findViewById(R.id.music_recent_row);
        mProviderLabel = header.findViewById(R.id.music_provider_label);
        mProviderIcon = header.findViewById(R.id.music_provider_icon);
        mSubtitle = header.findViewById(R.id.music_subtitle);
        header.findViewById(R.id.music_provider).setOnClickListener(v -> showSources());

        header.findViewById(R.id.music_back).setOnClickListener(v -> finish());
        header.findViewById(R.id.music_rescan_top).setOnClickListener(v -> rescan());
        header.findViewById(R.id.music_play_all).setOnClickListener(v -> {
            if (!mShown.isEmpty()) play(mShown, 0);
        });

        mGreeting.setText(greetingForHour());
        mAdapter = new TrackAdapter();
        mList.setAdapter(mAdapter);
        mList.setOnItemClickListener((parent, view, position, id) -> {
            int index = position - mList.getHeaderViewsCount();
            if (index >= 0 && index < mShown.size()) play(mShown, index);
        });

        mSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                String query = s == null ? "" : s.toString();
                filter(query);
                if (!MusicProviders.LOCAL.equals(MusicProviders.activeId(MusicActivity.this))) {
                    mMain.removeCallbacks(mRemoteSearch);
                    mMain.postDelayed(mRemoteSearch, 600);
                }
            }
        });

        mStateAction.setOnClickListener(v -> onStateAction());
        mMini.setOnClickListener(v -> openPlayer());
        mMiniToggle.setOnClickListener(v -> {
            if (mService != null) mService.toggle();
        });
        findViewById(R.id.music_mini_next).setOnClickListener(v -> {
            if (mService != null) mService.playNext(true);
        });

        mList.setVisibility(View.INVISIBLE);
        showState(getString(R.string.kaimux_music_loading), "", false);
        loadLibrary();
    }

    @Override
    protected void onStart() {
        super.onStart();
        bindService(new Intent(this, MusicPlayerService.class), mConnection, Context.BIND_AUTO_CREATE);
        mBound = true;
    }

    @Override
    protected void onStop() {
        if (mBound) {
            try {
                if (mService != null) mService.removeListener(this);
                unbindService(mConnection);
            } catch (Exception ignored) {}
            mBound = false;
            mService = null;
        }
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mBound) refreshMini();
        String active = MusicProviders.activeId(this);
        if (!active.equals(mLoadedProvider) && !mLoading) {
            mLoaded = false;
            loadLibrary();
        } else if (mLoaded && mAll.isEmpty() && !mPermissionGranted()
            && MusicProviders.LOCAL.equals(active)) {
            loadLibrary();
        }
    }

    @Override
    protected void onDestroy() {
        mExecutor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onMusicStateChanged() {
        refreshMini();
        if (mAdapter != null) mAdapter.notifyDataSetChanged();
    }

    private boolean mPermissionGranted() {
        return MusicLibrary.hasAudioPermission(this);
    }

    private String greetingForHour() {
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (hour < 5) return getString(R.string.kaimux_music_greeting_night);
        if (hour < 12) return getString(R.string.kaimux_music_greeting_morning);
        if (hour < 18) return getString(R.string.kaimux_music_greeting_afternoon);
        return getString(R.string.kaimux_music_greeting_evening);
    }

    private void loadLibrary() {
        if (mLoading) return;
        mMain.removeCallbacks(mRemoteSearch);
        String providerId = MusicProviders.activeId(this);
        mLoadedProvider = providerId;
        updateProviderLabel();
        if (!MusicProviders.LOCAL.equals(providerId)) {
            loadRemote("");
            return;
        }
        mLoading = true;
        mExecutor.execute(() -> {
            List<Track> tracks = MusicLibrary.load(getApplicationContext());
            mMain.post(() -> applyLibrary(tracks));
        });
    }

    private void loadRemote(String query) {
        final String providerId = MusicProviders.activeId(this);
        if (MusicProviders.LOCAL.equals(providerId)) {
            filter(query);
            return;
        }
        MusicProvider provider = MusicProviders.get(providerId);
        if (MusicProviders.MONOCHROME.equals(providerId)
            && MusicProviders.monochromeSession(this).isEmpty()) {
            mLoaded = true;
            mLoading = false;
            mAll.clear();
            mShown.clear();
            mAdapter.notifyDataSetChanged();
            buildRecent();
            mSongCount.setText(getResources().getQuantityString(
                R.plurals.kaimux_music_song_count, 0, 0));
            showState(getString(R.string.kaimux_music_monochrome_check_title),
                getString(R.string.kaimux_music_monochrome_check_body), true);
            mStateAction.setText(R.string.kaimux_music_monochrome_check_action);
            mStateActionMode = ACTION_MONOCHROME;
            mList.setVisibility(View.INVISIBLE);
            return;
        }
        if (!provider.isConfigured(this)) {
            mLoaded = true;
            mLoading = false;
            mAll.clear();
            mShown.clear();
            mAdapter.notifyDataSetChanged();
            buildRecent();
            mSongCount.setText(getResources().getQuantityString(
                R.plurals.kaimux_music_song_count, 0, 0));
            showState(provider.label(this),
                getString(R.string.kaimux_music_navidrome_missing), true);
            mStateAction.setText(R.string.kaimux_music_provider_open_settings);
            mStateActionMode = ACTION_NAVIDROME;
            mList.setVisibility(View.INVISIBLE);
            return;
        }
        if (MusicProviders.value(query).trim().isEmpty() && !provider.supportsBrowse()) {
            mLoaded = true;
            mLoading = false;
            mAll.clear();
            mShown.clear();
            mAdapter.notifyDataSetChanged();
            buildRecent();
            mSongCount.setText(getResources().getQuantityString(
                R.plurals.kaimux_music_song_count, 0, 0));
            mState.setVisibility(View.GONE);
            if (mEmptyHint != null) {
                mEmptyHint.setText(getString(
                    R.string.kaimux_music_search_hint, provider.label(this)));
                mEmptyHint.setVisibility(View.VISIBLE);
            }
            mList.setVisibility(View.VISIBLE);
            return;
        }
        mLoading = true;
        showState(getString(R.string.kaimux_music_loading_remote), "", false);
        mList.setVisibility(View.INVISIBLE);
        mExecutor.execute(() -> provider.search(getApplicationContext(), query, (tracks, error) -> {
            if (!providerId.equals(MusicProviders.activeId(MusicActivity.this))) return;
            mMain.post(() -> {
                mLoading = false;
                if (error != null) {
                    mLoaded = true;
                    mAll.clear();
                    mShown.clear();
                    mAdapter.notifyDataSetChanged();
                    buildRecent();
                    mSongCount.setText(getResources().getQuantityString(
                R.plurals.kaimux_music_song_count, 0, 0));
                    showState(provider.label(this), error, true);
                    boolean navidrome = MusicProviders.NAVIDROME.equals(providerId);
                    boolean local = MusicProviders.LOCAL.equals(providerId);
                    mStateAction.setText(navidrome
                        ? R.string.kaimux_music_provider_open_settings
                        : local ? R.string.kaimux_music_rescan : R.string.kaimux_music_retry);
                    mStateActionMode = navidrome
                        ? ACTION_NAVIDROME : local ? ACTION_RESCAN : ACTION_RETRY;
                    mList.setVisibility(View.INVISIBLE);
                } else {
                    applyLibrary(tracks == null ? new ArrayList<>() : tracks);
                }
            });
        }));
    }

    private void applyLibrary(List<Track> tracks) {
        mLoading = false;
        mLoaded = true;
        if (mEmptyHint != null) mEmptyHint.setVisibility(View.GONE);
        mAll.clear();
        mAll.addAll(tracks);
        applyFilter(mSearch.getText() == null ? "" : mSearch.getText().toString());
        if (mAll.isEmpty()) {
            if (MusicProviders.LOCAL.equals(MusicProviders.activeId(this)) && !mPermissionGranted()) {
                showState(getString(R.string.kaimux_music_permission_title),
                    getString(R.string.kaimux_music_permission_body), true);
                mStateAction.setText(R.string.kaimux_music_permission_button);
                mStateActionMode = ACTION_PERMISSION;
            } else {
                boolean local = MusicProviders.LOCAL.equals(MusicProviders.activeId(this));
                showState(getString(R.string.kaimux_music_songs),
                    getString(local
                        ? R.string.kaimux_music_empty : R.string.kaimux_music_empty_remote), true);
                mStateAction.setText(local
                    ? R.string.kaimux_music_rescan : R.string.kaimux_music_retry);
                mStateActionMode = local ? ACTION_RESCAN : ACTION_RETRY;
            }
            mList.setVisibility(View.INVISIBLE);
        } else {
            mState.setVisibility(View.GONE);
            mList.setVisibility(View.VISIBLE);
        }
        mSongCount.setText(getResources().getQuantityString(
                    R.plurals.kaimux_music_song_count, mAll.size(), mAll.size()));
        buildRecent();
    }

    private void rescan() {
        mDenied = false;
        mLoading = false;
        showState(getString(R.string.kaimux_music_loading), "", false);
        mList.setVisibility(View.INVISIBLE);
        if (MusicProviders.LOCAL.equals(MusicProviders.activeId(this))) loadLibrary();
        else loadRemote(mSearch.getText() == null ? "" : mSearch.getText().toString());
    }

    private void onStateAction() {
        if (mStateActionMode == ACTION_NAVIDROME) {
            showNavidrome();
            return;
        }
        if (mStateActionMode == ACTION_RETRY) {
            rescan();
            return;
        }
        if (mStateActionMode == ACTION_MONOCHROME) {
            mMonochromeCheck.launch(new Intent(this, MonochromeCheckActivity.class));
            return;
        }
        boolean granted = mPermissionGranted();
        if (!granted) {
            if (mDenied) {
                Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
                startActivity(intent);
            } else {
                String permission = Build.VERSION.SDK_INT >= 33
                    ? Manifest.permission.READ_MEDIA_AUDIO
                    : Manifest.permission.READ_EXTERNAL_STORAGE;
                mPermission.launch(permission);
            }
        } else {
            rescan();
        }
    }

    private void showState(String title, String body, boolean actionVisible) {
        mState.setVisibility(View.VISIBLE);
        if (mEmptyHint != null) mEmptyHint.setVisibility(View.GONE);
        mStateTitle.setText(title);
        mStateBody.setText(body);
        mStateBody.setVisibility(TextUtils.isEmpty(body) ? View.GONE : View.VISIBLE);
        mStateAction.setVisibility(actionVisible ? View.VISIBLE : View.GONE);
    }

    private void filter(String query) {
        applyFilter(query == null ? "" : query);
    }

    private void applyFilter(String query) {
        String needle = query.trim().toLowerCase(Locale.US);
        mShown.clear();
        if (needle.isEmpty()) {
            mShown.addAll(mAll);
        } else {
            for (Track track : mAll) {
                if (track.displayTitle().toLowerCase(Locale.US).contains(needle)
                    || track.displayArtist().toLowerCase(Locale.US).contains(needle)
                    || track.displayAlbum().toLowerCase(Locale.US).contains(needle)) {
                    mShown.add(track);
                }
            }
        }
        if (mAdapter != null) mAdapter.notifyDataSetChanged();
        mRecentSection.setVisibility(needle.isEmpty() && !mAll.isEmpty() ? View.VISIBLE : View.GONE);
        if (mLoaded && mAll.isEmpty()) return;
        if (mShown.isEmpty() && mLoaded && !mAll.isEmpty()) {
            showState(getString(R.string.kaimux_music_songs),
                getString(R.string.kaimux_music_no_matches), false);
            mList.setVisibility(View.INVISIBLE);
        } else if (!mAll.isEmpty()) {
            mState.setVisibility(View.GONE);
            mList.setVisibility(View.VISIBLE);
        }
        mSongCount.setText(getResources().getQuantityString(
                    R.plurals.kaimux_music_song_count, mAll.size(), mAll.size()));
    }

    private void buildRecent() {
        mRecentRow.removeAllViews();
        int count = Math.min(10, mAll.size());
        LayoutInflater inflater = LayoutInflater.from(this);
        for (int i = 0; i < count; i++) {
            final Track track = mAll.get(i);
            View card = inflater.inflate(R.layout.item_music_recent, mRecentRow, false);
            ImageView art = card.findViewById(R.id.music_recent_art);
            TextView title = card.findViewById(R.id.music_recent_title);
            TextView meta = card.findViewById(R.id.music_recent_meta);
            title.setText(track.displayTitle());
            String artist = track.displayArtist();
            meta.setText(TextUtils.isEmpty(artist)
                ? MusicLibrary.formatDuration(track.durationMs)
                : artist);
            loadArt(art, track);
            final int index = i;
            card.setOnClickListener(v -> play(mAll, index));
            mRecentRow.addView(card);
        }
        mRecentSection.setVisibility(mAll.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void play(List<Track> queue, int index) {
        if (queue.isEmpty()) return;
        MusicPlayerService.playQueue(this, queue, index);
        openPlayer();
    }

    private void openPlayer() {
        startActivity(new Intent(this, MusicPlayerActivity.class));
    }

    private void updateProviderLabel() {
        String providerId = MusicProviders.activeId(this);
        MusicProvider provider = MusicProviders.get(providerId);
        if (mProviderLabel != null) mProviderLabel.setText(provider.label(this));
        if (mRecentHeading != null) {
            if (MusicProviders.LOCAL.equals(providerId)) {
                mRecentHeading.setText(R.string.kaimux_music_recently_added);
            } else if (MusicProviders.NAVIDROME.equals(providerId)) {
                mRecentHeading.setText(R.string.kaimux_music_random_picks);
            } else if (MusicProviders.RADIO.equals(providerId)) {
                mRecentHeading.setText(R.string.kaimux_music_top_stations);
            } else if (MusicProviders.MONOCHROME.equals(providerId)) {
                mRecentHeading.setText(R.string.kaimux_music_suggested_for_you);
            } else if (MusicProviders.OPENVERSE.equals(providerId)) {
                mRecentHeading.setText(R.string.kaimux_music_free_music);
            } else {
                mRecentHeading.setText(R.string.kaimux_music_trending_now);
            }
        }
        if (mProviderIcon != null) {
            int icon;
            if (MusicProviders.RADIO.equals(providerId)) {
                icon = R.drawable.ic_kaimux_music_note;
            } else if (MusicProviders.NAVIDROME.equals(providerId)) {
                icon = R.drawable.ic_kaimux_equalizer;
            } else if (MusicProviders.JIOSAAVN.equals(providerId)
                || MusicProviders.AUDIUS.equals(providerId)
                || MusicProviders.OPENVERSE.equals(providerId)) {
                icon = R.drawable.ic_kaimux_cloud;
            } else if (MusicProviders.MONOCHROME.equals(providerId)) {
                icon = R.drawable.ic_kaimux_equalizer;
            } else {
                icon = R.drawable.ic_kaimux_device;
            }
            mProviderIcon.setImageResource(icon);
        }
        if (mSubtitle != null) {
            if (MusicProviders.LOCAL.equals(providerId)) {
                mSubtitle.setText(R.string.kaimux_music_subtitle);
            } else if (MusicProviders.NAVIDROME.equals(providerId)) {
                String url = MusicProviders.navidromeUrl(this);
                mSubtitle.setText(url.isEmpty()
                    ? getString(R.string.kaimux_music_subtitle_stream)
                    : url.replaceFirst("^https?://", ""));
            } else if (MusicProviders.JIOSAAVN.equals(providerId)) {
                mSubtitle.setText(R.string.kaimux_music_subtitle_saavn);
            } else if (MusicProviders.AUDIUS.equals(providerId)) {
                mSubtitle.setText(R.string.kaimux_music_subtitle_audius);
            } else if (MusicProviders.MONOCHROME.equals(providerId)) {
                mSubtitle.setText(R.string.kaimux_music_subtitle_monochrome);
            } else if (MusicProviders.OPENVERSE.equals(providerId)) {
                mSubtitle.setText(R.string.kaimux_music_subtitle_openverse);
            } else {
                mSubtitle.setText(R.string.kaimux_music_subtitle_radio);
            }
        }
        if (mStateSource != null) {
            mStateSource.setText(getString(R.string.kaimux_music_source_chip,
                provider.label(this)));
        }
    }

    private void showSources() {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        View view = LayoutInflater.from(this).inflate(R.layout.sheet_music_sources, null);
        ((TextView) view.findViewById(R.id.source_local_summary))
            .setText(MusicProviders.get(MusicProviders.LOCAL).summary(this));
        ((TextView) view.findViewById(R.id.source_navidrome_summary))
            .setText(MusicProviders.get(MusicProviders.NAVIDROME).summary(this));
        ((TextView) view.findViewById(R.id.source_radio_summary))
            .setText(MusicProviders.get(MusicProviders.RADIO).summary(this));
        ((TextView) view.findViewById(R.id.source_jiosaavn_summary))
            .setText(MusicProviders.get(MusicProviders.JIOSAAVN).summary(this));
        ((TextView) view.findViewById(R.id.source_audius_summary))
            .setText(MusicProviders.get(MusicProviders.AUDIUS).summary(this));
        ((TextView) view.findViewById(R.id.source_monochrome_summary))
            .setText(MusicProviders.get(MusicProviders.MONOCHROME).summary(this));
        ((TextView) view.findViewById(R.id.source_openverse_summary))
            .setText(MusicProviders.get(MusicProviders.OPENVERSE).summary(this));
        bindSource(view, dialog, R.id.source_local, R.id.source_local_check, MusicProviders.LOCAL);
        bindSource(view, dialog, R.id.source_navidrome, R.id.source_navidrome_check, MusicProviders.NAVIDROME);
        bindSource(view, dialog, R.id.source_radio, R.id.source_radio_check, MusicProviders.RADIO);
        bindSource(view, dialog, R.id.source_jiosaavn, R.id.source_jiosaavn_check, MusicProviders.JIOSAAVN);
        bindSource(view, dialog, R.id.source_audius, R.id.source_audius_check, MusicProviders.AUDIUS);
        bindSource(view, dialog, R.id.source_monochrome, R.id.source_monochrome_check,
            MusicProviders.MONOCHROME);
        bindSource(view, dialog, R.id.source_openverse, R.id.source_openverse_check, MusicProviders.OPENVERSE);
        view.findViewById(R.id.source_navidrome_config).setOnClickListener(v -> {
            dialog.dismiss();
            showNavidrome();
        });
        dialog.setContentView(view);
        dialog.show();
    }

    private void bindSource(View sheet, BottomSheetDialog dialog, int rowId, int checkId, String providerId) {
        boolean active = providerId.equals(MusicProviders.activeId(this));
        sheet.findViewById(checkId).setVisibility(active ? View.VISIBLE : View.INVISIBLE);
        sheet.findViewById(rowId).setOnClickListener(v -> {
            MusicProviders.setActiveId(this, providerId);
            dialog.dismiss();
            updateProviderLabel();
            mSearch.setText("");
            mAll.clear();
            mShown.clear();
            mAdapter.notifyDataSetChanged();
            mLoaded = false;
            showState(getString(R.string.kaimux_music_loading), "", false);
            mList.setVisibility(View.INVISIBLE);
            mLoading = false;
            loadLibrary();
        });
    }

    private void showNavidrome() {
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_music_navidrome, null);
        EditText url = view.findViewById(R.id.navidrome_url);
        EditText user = view.findViewById(R.id.navidrome_user);
        EditText password = view.findViewById(R.id.navidrome_password);
        url.setText(MusicProviders.navidromeUrl(this));
        user.setText(MusicProviders.navidromeUser(this));
        password.setText(MusicProviders.navidromePassword(this));
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(R.string.kaimux_music_provider_navidrome)
            .setView(view)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.kaimux_music_navidrome_save, (d, which) -> {
                MusicProviders.saveNavidrome(this,
                    url.getText().toString(), user.getText().toString(), password.getText().toString());
                MusicProviders.setActiveId(this, MusicProviders.NAVIDROME);
                updateProviderLabel();
                mSearch.setText("");
                mLoaded = false;
                mLoading = false;
                loadLibrary();
            })
            .show();
    }

    private void refreshMini() {
        Track track = mService == null ? null : mService.getCurrentTrack();
        if (track == null) {
            mMini.setVisibility(View.GONE);
            if (mSongCount != null) mSongCount.setVisibility(View.VISIBLE);
            return;
        }
        mMini.setVisibility(View.VISIBLE);
        // the count row sits under the mini player at rest; keep it from ghosting through
        if (mSongCount != null) mSongCount.setVisibility(View.INVISIBLE);
        mMiniTitle.setText(track.displayTitle());
        String artist = track.displayArtist();
        mMiniArtist.setText(TextUtils.isEmpty(artist)
            ? getString(R.string.kaimux_music_unknown_artist) : artist);
        boolean playing = mService != null && mService.isPlaying();
        mMiniToggle.setImageResource(playing ? R.drawable.ic_kaimux_pause : R.drawable.ic_kaimux_play);
        mMiniToggle.setContentDescription(getString(
            playing ? R.string.kaimux_music_pause : R.string.kaimux_music_play));
        loadArt(mMiniArt, track);
    }

    private void loadArt(ImageView view, Track track) {
        view.setTag(track.stableKey());
        Bitmap cached = ArtworkLoader.getCached(track);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        view.setImageResource(R.drawable.ic_kaimux_music_placeholder);
        ArtworkLoader.load(this, track, bitmap -> {
            if (bitmap == null) return;
            Object tag = view.getTag();
            if (tag != null && tag.equals(track.stableKey())) view.setImageBitmap(bitmap);
        });
    }

    private class TrackAdapter extends BaseAdapter {
        @Override public int getCount() { return mShown.size(); }
        @Override public Track getItem(int position) { return mShown.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View view = convertView;
            if (view == null) {
                view = LayoutInflater.from(MusicActivity.this)
                    .inflate(R.layout.item_music_track, parent, false);
            }
            Track track = getItem(position);
            TextView title = view.findViewById(R.id.music_track_title);
            TextView meta = view.findViewById(R.id.music_track_meta);
            TextView duration = view.findViewById(R.id.music_track_duration);
            ImageView state = view.findViewById(R.id.music_track_state);
            ImageView art = view.findViewById(R.id.music_track_art);

            title.setText(track.displayTitle());
            String artist = track.displayArtist();
            String album = track.displayAlbum();
            String line = TextUtils.isEmpty(artist) ? album : artist;
            if (!TextUtils.isEmpty(artist) && !TextUtils.isEmpty(album))
                line = artist + " · " + album;
            meta.setText(TextUtils.isEmpty(line)
                ? getString(R.string.kaimux_music_unknown_artist) : line);
            duration.setText(MusicLibrary.formatDuration(track.durationMs));

            boolean current = mService != null && mService.getCurrentTrack() != null
                && mService.getCurrentTrack().stableKey().equals(track.stableKey());
            state.setVisibility(current ? View.VISIBLE : View.GONE);
            loadArt(art, track);
            return view;
        }
    }
}
