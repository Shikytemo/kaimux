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
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.HorizontalScrollView;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.termux.R;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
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
    private TextView mSongsHeading;
    private ImageButton mSearchClear;
    private ProgressBar mSearchLoading;
    private HorizontalScrollView mChipsScroll;
    private LinearLayout mChipsRow;
    private final List<Track> mCardTracks = new ArrayList<>();
    private int mSearchSeq;
    private List<Track> mPendingQueue;
    private int mPendingIndex;
    private boolean mPrewarmed;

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
                String session = MusicProviders.monochromeSession(MusicActivity.this);
                if (mPendingQueue != null && !session.isEmpty()) {
                    for (Track track : mPendingQueue) {
                        String base = track.uri == null ? "" : track.uri.split("\\?")[0];
                        track.uri = base + "?s=" + MusicProviders.encode(session);
                    }
                    int index = Math.max(0, Math.min(mPendingIndex, mPendingQueue.size() - 1));
                    List<Track> pending = mPendingQueue;
                    mPendingQueue = null;
                    MusicPlayerService.playQueue(MusicActivity.this, pending, index);
                    openPlayer();
                }
                loadRemote(currentQuery());
            } else {
                mPendingQueue = null;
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
        mSearch = findViewById(R.id.music_search);
        mSearchClear = findViewById(R.id.music_search_clear);
        mSearchLoading = findViewById(R.id.music_search_loading);
        mChipsScroll = findViewById(R.id.music_chips_scroll);
        mChipsRow = findViewById(R.id.music_chips_row);

        View header = LayoutInflater.from(this)
            .inflate(R.layout.view_music_header, mList, false);
        mList.addHeaderView(header, null, false);
        mGreeting = header.findViewById(R.id.music_greeting);
        mSongCount = header.findViewById(R.id.music_song_count);
        mSongsHeading = header.findViewById(R.id.music_songs_heading);
        mRecentSection = header.findViewById(R.id.music_recent_section);
        mRecentHeading = header.findViewById(R.id.music_recent_heading);
        mEmptyHint = header.findViewById(R.id.music_empty_hint);
        mRecentRow = header.findViewById(R.id.music_recent_row);
        mProviderLabel = header.findViewById(R.id.music_provider_label);
        mProviderIcon = header.findViewById(R.id.music_provider_icon);
        mSubtitle = header.findViewById(R.id.music_subtitle);
        header.findViewById(R.id.music_provider).setOnClickListener(v -> showSources());

        findViewById(R.id.music_back).setOnClickListener(v -> finish());
        findViewById(R.id.music_rescan_top).setOnClickListener(v -> rescan());
        header.findViewById(R.id.music_play_all).setOnClickListener(v -> {
            if (currentQuery().trim().isEmpty() && !mCardTracks.isEmpty()) play(mCardTracks, 0);
            else if (!mShown.isEmpty()) play(mShown, 0);
        });
        mSearchClear.setOnClickListener(v -> clearSearch());
        mSearch.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE
                || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                commitSearch();
                return true;
            }
            return false;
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
                String trimmed = query.trim();
                if (mSearchClear != null) {
                    mSearchClear.setVisibility(trimmed.isEmpty() ? View.GONE : View.VISIBLE);
                }
                updateChipsVisibility();
                if (MusicProviders.LOCAL.equals(MusicProviders.activeId(MusicActivity.this))) {
                    filter(query);
                } else {
                    // keep previous results while typing; sequence drops stale replies
                    mSearchSeq++;
                    mMain.removeCallbacks(mRemoteSearch);
                    if (trimmed.isEmpty()) {
                        loadRemote("");
                    } else if (trimmed.length() >= 2) {
                        setSearchLoading(true);
                        mMain.postDelayed(mRemoteSearch, 400);
                    } else {
                        setSearchLoading(false);
                        if (mEmptyHint != null) {
                            mEmptyHint.setText(R.string.kaimux_music_search_min_chars);
                            mEmptyHint.setVisibility(View.VISIBLE);
                        }
                    }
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
        if (!mPrewarmed) {
            mPrewarmed = true;
            if (MusicProviders.MONOCHROME.equals(MusicProviders.activeId(this))
                && MusicProviders.monochromeSession(this).isEmpty()) {
                launchMonochromeCheck(true);
            }
        }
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
        final int seq = ++mSearchSeq;
        final String requestQuery = query == null ? "" : query.trim();
        if (MusicProviders.LOCAL.equals(providerId)) {
            filter(requestQuery);
            return;
        }
        MusicProvider provider = MusicProviders.get(providerId);
        if (!provider.isConfigured(this)) {
            mLoaded = true;
            mLoading = false;
            setSearchLoading(false);
            mAll.clear();
            mShown.clear();
            mCardTracks.clear();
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
        if (requestQuery.isEmpty() && !provider.supportsBrowse()) {
            mLoaded = true;
            mLoading = false;
            setSearchLoading(false);
            mAll.clear();
            mShown.clear();
            mCardTracks.clear();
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
        if (!requestQuery.isEmpty() && requestQuery.length() < 2) {
            setSearchLoading(false);
            if (mEmptyHint != null) {
                mEmptyHint.setText(R.string.kaimux_music_search_min_chars);
                mEmptyHint.setVisibility(View.VISIBLE);
            }
            return;
        }
        mLoading = true;
        setSearchLoading(true);
        boolean keepPrevious = !mAll.isEmpty() && !requestQuery.isEmpty();
        if (!keepPrevious) {
            showState(getString(R.string.kaimux_music_loading_remote), "", false);
            mList.setVisibility(View.INVISIBLE);
        } else if (mSongsHeading != null) {
            mSongsHeading.setText(getString(R.string.kaimux_music_searching_provider,
                provider.label(this)));
        }
        mExecutor.execute(() -> provider.search(getApplicationContext(), requestQuery, (tracks, error) -> {
            if (!providerId.equals(MusicProviders.activeId(MusicActivity.this))
                || seq != mSearchSeq
                || !requestQuery.equals(currentQuery().trim())) return;
            mMain.post(() -> {
                mLoading = false;
                setSearchLoading(false);
                if (error != null) {
                    if (!mAll.isEmpty() && !requestQuery.isEmpty()) {
                        // keep the previous results; show the error above them
                        if (mEmptyHint != null) {
                            mEmptyHint.setText(error);
                            mEmptyHint.setVisibility(View.VISIBLE);
                        }
                        mState.setVisibility(View.GONE);
                        mList.setVisibility(View.VISIBLE);
                        return;
                    }
                    mLoaded = true;
                    mAll.clear();
                    mShown.clear();
                    mCardTracks.clear();
                    mAdapter.notifyDataSetChanged();
                    buildRecent();
                    mSongCount.setText(getResources().getQuantityString(
                        R.plurals.kaimux_music_song_count, 0, 0));
                    showState(provider.label(this), error, true);
                    boolean navidrome = MusicProviders.NAVIDROME.equals(providerId);
                    mStateAction.setText(navidrome
                        ? R.string.kaimux_music_provider_open_settings
                        : R.string.kaimux_music_retry);
                    mStateActionMode = navidrome ? ACTION_NAVIDROME : ACTION_RETRY;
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
        setSearchLoading(false);
        if (mEmptyHint != null) mEmptyHint.setVisibility(View.GONE);
        mAll.clear();
        mAll.addAll(tracks);
        mCardTracks.clear();
        mCardTracks.addAll(mAll.subList(0, Math.min(10, mAll.size())));
        applyFilter(currentQuery());
        if (mAll.isEmpty()) {
            if (mSongCount != null) {
                mSongCount.setText(getResources().getQuantityString(
                    R.plurals.kaimux_music_song_count, 0, 0));
            }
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
            launchMonochromeCheck(false);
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
        String rawQuery = query == null ? "" : query;
        String needle = rawQuery.trim().toLowerCase(Locale.US);
        boolean local = MusicProviders.LOCAL.equals(MusicProviders.activeId(this));
        mShown.clear();
        if (needle.isEmpty()) {
            if (local) {
                List<Track> sorted = new ArrayList<>(mAll);
                Collections.sort(sorted, (a, b) -> {
                    int byTitle = a.displayTitle().compareToIgnoreCase(b.displayTitle());
                    return byTitle != 0 ? byTitle
                        : a.displayArtist().compareToIgnoreCase(b.displayArtist());
                });
                mShown.addAll(sorted);
            } else if (mAll.size() >= 12) {
                mShown.addAll(mAll.subList(10, mAll.size()));
            } else {
                mShown.addAll(mAll);
            }
        } else {
            String[] tokens = needle.split("\\s+");
            List<Track> titleMatches = new ArrayList<>();
            List<Track> otherMatches = new ArrayList<>();
            for (Track track : mAll) {
                String title = track.displayTitle().toLowerCase(Locale.US);
                String artist = track.displayArtist().toLowerCase(Locale.US);
                String album = track.displayAlbum().toLowerCase(Locale.US);
                boolean titleHit = true;
                boolean anyHit = true;
                for (String token : tokens) {
                    if (!title.contains(token)) titleHit = false;
                    if (!title.contains(token) && !artist.contains(token) && !album.contains(token)) {
                        anyHit = false;
                    }
                }
                if (titleHit) titleMatches.add(track);
                else if (anyHit) otherMatches.add(track);
            }
            mShown.addAll(titleMatches);
            mShown.addAll(otherMatches);
        }
        if (mAdapter != null) mAdapter.notifyDataSetChanged();
        boolean searching = !needle.isEmpty();
        if (mRecentSection != null) {
            boolean showCards = !searching && !mCardTracks.isEmpty()
                && (local || mAll.size() >= 12);
            mRecentSection.setVisibility(showCards ? View.VISIBLE : View.GONE);
        }
        if (mSongsHeading != null) {
            if (searching) {
                mSongsHeading.setText(getString(R.string.kaimux_music_results_for, rawQuery.trim()));
            } else if (MusicProviders.RADIO.equals(MusicProviders.activeId(this))) {
                mSongsHeading.setText(R.string.kaimux_music_stations);
            } else if (local) {
                mSongsHeading.setText(R.string.kaimux_music_all_songs);
            } else if (mAll.size() >= 12) {
                mSongsHeading.setText(getString(R.string.kaimux_music_more_from,
                    MusicProviders.get(MusicProviders.activeId(this)).label(this)));
            } else {
                mSongsHeading.setText(R.string.kaimux_music_songs);
            }
        }
        if (mSongCount != null) {
            mSongCount.setText(getResources().getQuantityString(
                R.plurals.kaimux_music_song_count, mShown.size(), mShown.size()));
        }
        if (searching && !mShown.isEmpty() && mEmptyHint != null) {
            mEmptyHint.setVisibility(View.GONE);
        }
        if (mLoaded && mAll.isEmpty()) return;
        if (searching && mShown.isEmpty() && !mAll.isEmpty()) {
            mState.setVisibility(View.GONE);
            mList.setVisibility(View.VISIBLE);
            if (mEmptyHint != null) {
                mEmptyHint.setText(R.string.kaimux_music_no_results_body);
                mEmptyHint.setVisibility(View.VISIBLE);
            }
        } else if (!mAll.isEmpty()) {
            if (mEmptyHint != null && !searching) mEmptyHint.setVisibility(View.GONE);
            mState.setVisibility(View.GONE);
            mList.setVisibility(View.VISIBLE);
        }
    }

    private void buildRecent() {
        if (mRecentRow == null) return;
        mRecentRow.removeAllViews();
        boolean local = MusicProviders.LOCAL.equals(MusicProviders.activeId(this));
        boolean showCards = currentQuery().trim().isEmpty() && !mCardTracks.isEmpty()
            && (local || mAll.size() >= 12);
        if (mRecentSection != null) {
            mRecentSection.setVisibility(showCards ? View.VISIBLE : View.GONE);
        }
        if (!showCards) return;
        LayoutInflater inflater = LayoutInflater.from(this);
        for (int i = 0; i < mCardTracks.size(); i++) {
            final Track track = mCardTracks.get(i);
            View card = inflater.inflate(R.layout.item_music_recent, mRecentRow, false);
            ImageView art = card.findViewById(R.id.music_recent_art);
            TextView title = card.findViewById(R.id.music_recent_title);
            TextView meta = card.findViewById(R.id.music_recent_meta);
            TextView duration = card.findViewById(R.id.music_recent_duration);
            title.setText(track.displayTitle());
            String artist = track.displayArtist();
            meta.setText(TextUtils.isEmpty(artist)
                ? getString(R.string.kaimux_music_unknown_artist) : artist);
            if (track.durationMs > 0) {
                duration.setText(MusicLibrary.formatDuration(track.durationMs));
                duration.setVisibility(View.VISIBLE);
            } else {
                duration.setVisibility(View.GONE);
            }
            loadArt(art, track);
            final int index = i;
            card.setOnClickListener(v -> play(mCardTracks, index));
            mRecentRow.addView(card);
        }
    }

    private void play(List<Track> queue, int index) {
        if (queue.isEmpty()) return;
        if (MusicProviders.MONOCHROME.equals(queue.get(0).provider)) {
            // browsing is public, but Monochrome streams need a session: the check
            // runs invisibly first and only shows its screen if Cloudflare wants a tap
            String session = MusicProviders.monochromeSession(this);
            if (session.isEmpty()) {
                mPendingQueue = new ArrayList<>(queue);
                mPendingIndex = index;
                launchMonochromeCheck(false);
                return;
            }
            long expiresAt = MusicProviders.monochromeSessionExpiresAt(this);
            long now = System.currentTimeMillis() / 1000L;
            if (expiresAt > now && expiresAt - now < 30L * 60L) {
                // renew quietly in the background while this song starts on the held session
                launchMonochromeCheck(true);
            }
        }
        MusicPlayerService.playQueue(this, queue, index);
        openPlayer();
    }

    private void launchMonochromeCheck(boolean silent) {
        if (MonochromeCheckActivity.isRunning()) return;
        Intent intent = new Intent(this, MonochromeCheckActivity.class);
        intent.putExtra(MonochromeCheckActivity.EXTRA_SILENT, silent);
        mMonochromeCheck.launch(intent);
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
        if (mSearch != null) {
            mSearch.setHint(MusicProviders.LOCAL.equals(providerId)
                ? getString(R.string.kaimux_music_search)
                : getString(R.string.kaimux_music_search_on, provider.label(this)));
        }
        buildChips();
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
            mCardTracks.clear();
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

    private String currentQuery() {
        return mSearch == null || mSearch.getText() == null ? "" : mSearch.getText().toString();
    }

    private void setSearchLoading(boolean loading) {
        if (mSearchLoading != null) {
            mSearchLoading.setVisibility(loading ? View.VISIBLE : View.GONE);
        }
    }

    private void clearSearch() {
        mMain.removeCallbacks(mRemoteSearch);
        mSearchSeq++;
        if (mSearch != null) {
            mSearch.setText("");
            mSearch.requestFocus();
        }
        // the text watcher reloads browse (local filter or remote browse) for the empty query
        updateChipsVisibility();
    }

    private void commitSearch() {
        String query = currentQuery().trim();
        boolean local = MusicProviders.LOCAL.equals(MusicProviders.activeId(this));
        if (!local && query.length() == 1) {
            if (mEmptyHint != null) {
                mEmptyHint.setText(R.string.kaimux_music_search_min_chars);
                mEmptyHint.setVisibility(View.VISIBLE);
            }
            return;
        }
        mMain.removeCallbacks(mRemoteSearch);
        if (!query.isEmpty()) saveRecentSearch(query);
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null && mSearch != null) {
            imm.hideSoftInputFromWindow(mSearch.getWindowToken(), 0);
        }
        if (local) filter(query);
        else loadRemote(query);
        if (mList != null) mList.setSelection(0);
        updateChipsVisibility();
    }

    private List<String> loadRecentSearches() {
        List<String> out = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(MusicProviders.prefs(this)
                .getString("search_history_" + MusicProviders.activeId(this), "[]"));
            for (int i = 0; i < array.length(); i++) out.add(array.optString(i));
        } catch (Exception ignored) {}
        return out;
    }

    private void saveRecentSearch(String query) {
        String value = query.trim();
        if (value.length() < 2) return;
        List<String> recent = new ArrayList<>();
        for (String item : loadRecentSearches()) {
            if (!item.equalsIgnoreCase(value)) recent.add(item);
        }
        recent.add(0, value);
        while (recent.size() > 8) recent.remove(recent.size() - 1);
        try {
            MusicProviders.prefs(this).edit()
                .putString("search_history_" + MusicProviders.activeId(this),
                    new JSONArray(recent).toString())
                .apply();
        } catch (Exception ignored) {}
        buildChips();
    }

    private List<String> popularSuggestions() {
        Map<String, Integer> counts = new HashMap<>();
        for (Track track : mAll) {
            String artist = track.displayArtist();
            if (TextUtils.isEmpty(artist)) continue;
            Integer count = counts.get(artist);
            counts.put(artist, count == null ? 1 : count + 1);
        }
        List<Map.Entry<String, Integer>> entries = new ArrayList<>(counts.entrySet());
        Collections.sort(entries, (a, b) -> {
            int byCount = Integer.compare(b.getValue(), a.getValue());
            return byCount != 0 ? byCount : String.CASE_INSENSITIVE_ORDER.compare(a.getKey(), b.getKey());
        });
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : entries) {
            if (out.size() >= 5) break;
            out.add(entry.getKey());
        }
        if (out.size() >= 3) return out;
        String providerId = MusicProviders.activeId(this);
        List<String> fallback;
        if (MusicProviders.JIOSAAVN.equals(providerId)) {
            fallback = Arrays.asList("Arijit Singh", "Shreya Ghoshal", "Atif Aslam", "Romantic");
        } else if (MusicProviders.AUDIUS.equals(providerId)) {
            fallback = Arrays.asList("Electronic", "Lo-fi", "Hip-hop", "Rock");
        } else if (MusicProviders.MONOCHROME.equals(providerId)) {
            fallback = Arrays.asList("Rock", "Electronic", "Jazz", "Pop");
        } else if (MusicProviders.OPENVERSE.equals(providerId)) {
            fallback = Arrays.asList("Jazz", "Classical", "Ambient", "Folk");
        } else if (MusicProviders.RADIO.equals(providerId)) {
            fallback = Arrays.asList("Jazz", "Chill", "News", "Talk");
        } else {
            fallback = Collections.emptyList();
        }
        for (String item : fallback) {
            if (out.size() >= 5) break;
            if (!containsIgnoreCase(out, item)) out.add(item);
        }
        return out;
    }

    private boolean containsIgnoreCase(List<String> items, String value) {
        for (String item : items) {
            if (item.equalsIgnoreCase(value)) return true;
        }
        return false;
    }

    private void buildChips() {
        if (mChipsRow == null || mChipsScroll == null) return;
        mChipsRow.removeAllViews();
        List<String> recents = loadRecentSearches();
        List<String> popular = popularSuggestions();
        if (!recents.isEmpty()) {
            mChipsRow.addView(makeChipLabel(getString(R.string.kaimux_music_recent_searches)));
            for (String term : recents) mChipsRow.addView(makeChip(term));
        }
        if (!popular.isEmpty()) {
            mChipsRow.addView(makeChipLabel(getString(R.string.kaimux_music_popular_searches)));
            for (String term : popular) {
                if (!containsIgnoreCase(recents, term)) mChipsRow.addView(makeChip(term));
            }
        }
        updateChipsVisibility();
    }

    private TextView makeChipLabel(String text) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextSize(10);
        label.setTypeface(android.graphics.Typeface.MONOSPACE);
        label.setAllCaps(true);
        label.setTextColor(getResources().getColor(R.color.kaimux_music_muted));
        label.setPadding(dp(4), dp(10), dp(8), dp(10));
        return label;
    }

    private TextView makeChip(String term) {
        TextView chip = new TextView(this);
        chip.setText(term);
        chip.setTextSize(13);
        chip.setSingleLine(true);
        chip.setEllipsize(TextUtils.TruncateAt.END);
        chip.setTextColor(getResources().getColor(R.color.kaimux_music_text));
        chip.setBackgroundResource(R.drawable.bg_music_pill);
        chip.setGravity(android.view.Gravity.CENTER);
        int side = dp(16);
        chip.setPadding(side, dp(10), side, dp(10));
        chip.setMinimumHeight(dp(40));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 0, dp(8), 0);
        chip.setLayoutParams(params);
        chip.setOnClickListener(v -> {
            mSearch.setText(term);
            mSearch.setSelection(term.length());
            commitSearch();
        });
        return chip;
    }

    private void updateChipsVisibility() {
        if (mChipsScroll == null || mChipsRow == null) return;
        boolean show = currentQuery().trim().isEmpty() && mChipsRow.getChildCount() > 0;
        mChipsScroll.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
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
        view.setImageDrawable(null);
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
