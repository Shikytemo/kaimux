package com.termux.app.home;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.slider.Slider;
import com.termux.R;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Full now-playing surface: cover, transport, queue, and .lrc lyrics. */
public class MusicPlayerActivity extends AppCompatActivity implements MusicPlayerService.Listener {

    private ImageView mBackdrop;
    private ImageView mCover;
    private TextView mTitle;
    private TextView mArtist;
    private Slider mSeek;
    private TextView mTimeCurrent;
    private TextView mTimeTotal;
    private ImageButton mToggle;
    private ImageButton mShuffle;
    private ImageButton mRepeat;
    private ImageButton mLyricsButton;
    private ImageButton mShareButton;
    private FrameLayout mCoverArea;
    private View mLyricsPanel;
    private ListView mLyricsList;
    private View mLyricsEmptyState;
    private TextView mLyricsEmptyText;
    private MaterialButton mLyricsRetry;
    private TextView mLyricsSource;
    private boolean mLyricsOpen;
    private String mLyricsKey = "";
    private int mLyricsGen;
    private long mLyricsHoldUntil;
    private LyricsLoader.Result mLyricsResult;

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private MusicPlayerService mService;
    private boolean mBound;
    private boolean mUserSeeking;
    private boolean mFinishedForEmpty;

    // the queue arrives over startService, so a bind that lands first must not close the player
    private final Runnable mFinishIfEmpty = () -> {
        if (mFinishedForEmpty || isFinishing()) return;
        if (mService != null && mService.getCurrentTrack() != null) return;
        mFinishedForEmpty = true;
        Toast.makeText(this, R.string.kaimux_music_no_track, Toast.LENGTH_SHORT).show();
        finish();
    };
    private String mArtworkKey = "";
    private LyricsAdapter mLyricsAdapter;
    private int mActiveLine = -1;

    private final Runnable mTicker = new Runnable() {
        @Override
        public void run() {
            updateProgress();
            if (mLyricsOpen) updateLyricsLine();
            mHandler.postDelayed(this, mLyricsOpen ? 250 : 500);
        }
    };

    private final ServiceConnection mConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            mService = ((MusicPlayerService.LocalBinder) binder).getService();
            mService.addListener(MusicPlayerActivity.this);
            render();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            mService = null;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_music_player);

        mBackdrop = findViewById(R.id.music_backdrop);
        mCover = findViewById(R.id.music_cover);
        mTitle = findViewById(R.id.music_title);
        mArtist = findViewById(R.id.music_artist);
        mSeek = findViewById(R.id.music_seek);
        mTimeCurrent = findViewById(R.id.music_time_current);
        mTimeTotal = findViewById(R.id.music_time_total);
        mToggle = findViewById(R.id.music_toggle);
        mShuffle = findViewById(R.id.music_shuffle);
        mRepeat = findViewById(R.id.music_repeat);
        mLyricsButton = findViewById(R.id.music_lyrics_button);
        mShareButton = findViewById(R.id.music_share_button);
        mCoverArea = findViewById(R.id.music_cover_area);
        mLyricsPanel = findViewById(R.id.music_lyrics_panel);
        mLyricsList = findViewById(R.id.music_lyrics_list);
        mLyricsEmptyState = findViewById(R.id.music_lyrics_empty_state);
        mLyricsEmptyText = findViewById(R.id.music_lyrics_empty_text);
        mLyricsRetry = findViewById(R.id.music_lyrics_retry);
        mLyricsSource = findViewById(R.id.music_lyrics_source);
        mLyricsAdapter = new LyricsAdapter();
        mLyricsList.setAdapter(mLyricsAdapter);
        mLyricsList.setOnItemClickListener((parent, row, position, id) -> {
            LyricsParser.Line line = mLyricsAdapter.getItem(position);
            if (line != null && line.timeMs >= 0 && mService != null) {
                mLyricsHoldUntil = 0;
                mService.seekTo((int) line.timeMs);
                mActiveLine = -1;
            }
        });
        mLyricsList.setOnTouchListener((view, event) -> {
            if (event.getAction() == android.view.MotionEvent.ACTION_DOWN
                || event.getAction() == android.view.MotionEvent.ACTION_MOVE) {
                mLyricsHoldUntil = SystemClock.uptimeMillis() + 4000L;
            }
            return false;
        });
        mLyricsRetry.setOnClickListener(v -> {
            Track track = mService == null ? null : mService.getCurrentTrack();
            if (track != null) loadLyrics(track, true);
        });
        if (mCoverArea != null) {
            mCoverArea.post(this::fitCover);
            mCoverArea.getViewTreeObserver().addOnGlobalLayoutListener(this::fitCover);
        }

        findViewById(R.id.music_collapse).setOnClickListener(v -> finish());
        findViewById(R.id.music_queue_button).setOnClickListener(v -> showQueue());
        findViewById(R.id.music_previous).setOnClickListener(v -> {
            if (mService != null) mService.playPrevious();
        });
        findViewById(R.id.music_next).setOnClickListener(v -> {
            if (mService != null) mService.playNext(true);
        });
        mToggle.setOnClickListener(v -> {
            if (mService != null) mService.toggle();
        });
        mShuffle.setOnClickListener(v -> {
            if (mService != null) mService.toggleShuffle();
        });
        mRepeat.setOnClickListener(v -> {
            if (mService != null) mService.cycleRepeat();
        });
        mLyricsButton.setOnClickListener(v -> toggleLyrics());
        mShareButton.setOnClickListener(v -> shareTrack());

        mSeek.setValueFrom(0f);
        mSeek.setValueTo(1f);
        mSeek.setValue(0f);
        mSeek.addOnChangeListener((slider, value, fromUser) -> {
            if (fromUser) {
                mUserSeeking = true;
                mTimeCurrent.setText(MusicLibrary.formatDuration((int) value));
            }
        });
        mSeek.addOnSliderTouchListener(new Slider.OnSliderTouchListener() {
            @Override
            public void onStartTrackingTouch(Slider slider) {
                mUserSeeking = true;
            }

            @Override
            public void onStopTrackingTouch(Slider slider) {
                mUserSeeking = false;
                if (mService != null) mService.seekTo((int) slider.getValue());
            }
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        bindService(new Intent(this, MusicPlayerService.class), mConnection, Context.BIND_AUTO_CREATE);
        mBound = true;
        mHandler.post(mTicker);
    }

    @Override
    protected void onStop() {
        mHandler.removeCallbacks(mTicker);
        mLyricsGen++;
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
    public void onMusicStateChanged() {
        render();
    }

    private void render() {
        if (mService == null) return;
        Track track = mService.getCurrentTrack();
        if (track == null) {
            if (!mFinishedForEmpty && !isFinishing()) {
                mHandler.removeCallbacks(mFinishIfEmpty);
                mHandler.postDelayed(mFinishIfEmpty, 1500L);
            }
            return;
        }
        mHandler.removeCallbacks(mFinishIfEmpty);

        mTitle.setText(track.displayTitle());
        String artist = track.displayArtist();
        String album = track.displayAlbum();
        String artistLine = TextUtils.isEmpty(artist)
            ? getString(R.string.kaimux_music_unknown_artist) : artist;
        if (!TextUtils.isEmpty(album)) artistLine += " \u00B7 " + album;
        mArtist.setText(artistLine);

        boolean playing = mService.isPlaying();
        mToggle.setImageResource(playing ? R.drawable.ic_kaimux_pause : R.drawable.ic_kaimux_play);
        mToggle.setContentDescription(getString(
            playing ? R.string.kaimux_music_pause : R.string.kaimux_music_play));

        mShuffle.setImageTintList(ColorStateList.valueOf(getResources().getColor(
            mService.isShuffle() ? R.color.kaimux_music_text : R.color.kaimux_music_muted)));

        int repeat = mService.getRepeat();
        if (repeat == MusicPlayerService.REPEAT_ONE) {
            mRepeat.setImageResource(R.drawable.ic_kaimux_repeat_one);
            mRepeat.setContentDescription(getString(R.string.kaimux_music_repeat_one));
        } else {
            mRepeat.setImageResource(R.drawable.ic_kaimux_repeat);
            mRepeat.setContentDescription(getString(repeat == MusicPlayerService.REPEAT_ALL
                ? R.string.kaimux_music_repeat_all : R.string.kaimux_music_repeat_off));
        }
        mRepeat.setImageTintList(ColorStateList.valueOf(getResources().getColor(
            repeat == MusicPlayerService.REPEAT_OFF
                ? R.color.kaimux_music_muted : R.color.kaimux_music_text)));

        int duration = mService.getDuration();
        if (mSeek.getValueTo() != Math.max(1, duration)) {
            mSeek.setValueTo(Math.max(1, duration));
        }
        boolean live = duration <= 0;
        mSeek.setVisibility(live ? View.GONE : View.VISIBLE);
        mTimeTotal.setText(live ? getString(R.string.kaimux_music_live)
            : MusicLibrary.formatDuration(duration));
        updateProgress();

        if (!track.stableKey().equals(mArtworkKey)) {
            mArtworkKey = track.stableKey();
            mCover.setImageResource(R.drawable.bg_music_art_placeholder_player);
            mBackdrop.setImageDrawable(null);
            final String expected = mArtworkKey;
            ArtworkLoader.load(this, track, bitmap -> {
                if (bitmap == null || !expected.equals(mArtworkKey)) return;
                mCover.setImageBitmap(bitmap);
                mBackdrop.setImageBitmap(bitmap);
            });
        }

        if (mLyricsOpen && !track.stableKey().equals(mLyricsKey)) {
            mActiveLine = -1;
            if (mLyricsAdapter != null) {
                mLyricsAdapter.setLines(Collections.emptyList(), false);
            }
            loadLyrics(track, false);
        }
    }

    private void updateProgress() {
        if (mService == null) return;
        int duration = mService.getDuration();
        if (duration <= 0) {
            if (mSeek.getVisibility() != View.GONE) mSeek.setVisibility(View.GONE);
            if (!getString(R.string.kaimux_music_live).contentEquals(mTimeTotal.getText()))
                mTimeTotal.setText(R.string.kaimux_music_live);
            mTimeCurrent.setText(MusicLibrary.formatDuration(mService.getPosition()));
            return;
        }
        if (mSeek.getVisibility() != View.VISIBLE) mSeek.setVisibility(View.VISIBLE);
        if (mSeek.getValueTo() != duration) mSeek.setValueTo(duration);
        if (!mUserSeeking) {
            mSeek.setValue(Math.min(duration, mService.getPosition()));
            mTimeCurrent.setText(MusicLibrary.formatDuration(mService.getPosition()));
        }
    }

    private void showQueue() {
        if (mService == null) return;
        final List<Track> tracks = mService.getTracks();
        if (tracks.isEmpty()) {
            Toast.makeText(this, R.string.kaimux_music_no_track, Toast.LENGTH_SHORT).show();
            return;
        }
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        View view = LayoutInflater.from(this).inflate(R.layout.sheet_music_list, null);
        TextView title = view.findViewById(R.id.music_sheet_title);
        title.setText(getResources().getQuantityString(
            R.plurals.kaimux_music_queue_title, tracks.size(), tracks.size()));
        ListView list = view.findViewById(R.id.music_sheet_list);
        list.setLayoutParams(new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(380)));
        QueueAdapter adapter = new QueueAdapter(tracks, mService.getCurrentIndex());
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, row, position, id) -> {
            if (mService != null) mService.playIndex(position);
            dialog.dismiss();
        });
        dialog.setContentView(view);
        dialog.show();
    }

    private void toggleLyrics() {
        if (mService == null) return;
        setLyricsOpen(!mLyricsOpen);
    }

    private void setLyricsOpen(boolean open) {
        mLyricsOpen = open;
        mLyricsButton.setBackgroundResource(open
            ? R.drawable.bg_music_action_active : R.drawable.bg_music_action_button);
        mLyricsButton.setImageTintList(ColorStateList.valueOf(getResources().getColor(open
            ? R.color.kaimux_music_bg : R.color.kaimux_music_muted)));
        mLyricsButton.setContentDescription(getString(open
            ? R.string.kaimux_music_hide_lyrics : R.string.kaimux_music_lyrics));
        if (open) {
            Track track = mService == null ? null : mService.getCurrentTrack();
            mCover.animate().cancel();
            mCover.setVisibility(View.GONE);
            mLyricsPanel.setVisibility(View.VISIBLE);
            mLyricsPanel.setAlpha(0f);
            mLyricsPanel.animate().alpha(1f).setDuration(180).start();
            mLyricsList.post(() -> {
                int h = mLyricsList.getHeight();
                if (h > 0) mLyricsList.setPadding(0, h / 2, 0, h / 2);
            });
            if (track != null) {
                if (track.stableKey().equals(mLyricsKey) && mLyricsResult != null) {
                    applyLyricsResult(mLyricsResult);
                } else {
                    loadLyrics(track, false);
                }
            }
            mActiveLine = -1;
            updateLyricsLine();
        } else {
            mLyricsPanel.animate().cancel();
            mLyricsPanel.setVisibility(View.GONE);
            mCover.setVisibility(View.VISIBLE);
            mCover.setAlpha(1f);
            mCover.setScaleX(1f);
            mCover.setScaleY(1f);
        }
    }

    private void loadLyrics(Track track, boolean clearNegativeCache) {
        if (track == null || mLyricsList == null) return;
        final String key = track.stableKey();
        mLyricsKey = key;
        final int generation = ++mLyricsGen;
        mLyricsResult = null;
        mActiveLine = -1;
        if (mLyricsAdapter != null) mLyricsAdapter.setLines(Collections.emptyList(), false);
        showLyricsStatus(getString(R.string.kaimux_music_lyrics_loading), false);
        if (clearNegativeCache) LyricsLoader.clearNegativeCache(this, track);
        int hint = mService == null ? 0 : mService.getDuration();
        LyricsLoader.load(this, track, hint, result -> {
            if (generation != mLyricsGen || isFinishing() || isDestroyed()) return;
            Track current = mService == null ? null : mService.getCurrentTrack();
            if (current == null || !key.equals(current.stableKey())) return;
            mLyricsResult = result;
            if (mLyricsOpen) applyLyricsResult(result);
        });
    }

    private void showLyricsStatus(String text, boolean retryVisible) {
        if (mLyricsList != null) mLyricsList.setVisibility(View.GONE);
        if (mLyricsEmptyState != null) mLyricsEmptyState.setVisibility(View.VISIBLE);
        if (mLyricsEmptyText != null) mLyricsEmptyText.setText(text);
        if (mLyricsRetry != null) {
            mLyricsRetry.setVisibility(retryVisible ? View.VISIBLE : View.GONE);
        }
        if (mLyricsSource != null) mLyricsSource.setVisibility(View.GONE);
    }

    private void applyLyricsResult(LyricsLoader.Result result) {
        if (result == null || !mLyricsOpen) return;
        switch (result.kind) {
            case SYNCED:
            case PLAIN:
                mActiveLine = -1;
                mLyricsAdapter.setLines(result.lines, result.kind == LyricsLoader.Kind.SYNCED);
                if (mLyricsEmptyState != null) mLyricsEmptyState.setVisibility(View.GONE);
                mLyricsList.setVisibility(View.VISIBLE);
                if ("lrclib".equals(result.source)) {
                    mLyricsSource.setText(R.string.kaimux_music_lyrics_source_online);
                    mLyricsSource.setVisibility(View.VISIBLE);
                } else if (result.kind == LyricsLoader.Kind.PLAIN) {
                    mLyricsSource.setText(R.string.kaimux_music_lyrics_unsynced);
                    mLyricsSource.setVisibility(View.VISIBLE);
                } else {
                    mLyricsSource.setVisibility(View.GONE);
                }
                updateLyricsLine();
                break;
            case INSTRUMENTAL:
                showLyricsStatus(getString(R.string.kaimux_music_lyrics_instrumental), false);
                break;
            case ERROR:
                showLyricsStatus(getString(R.string.kaimux_music_lyrics_error), true);
                break;
            case NONE:
            default:
                showLyricsStatus(getString(R.string.kaimux_music_lyrics_none), true);
                break;
        }
    }

    private void fitCover() {
        if (mCoverArea == null || mCover == null) return;
        int width = mCoverArea.getWidth();
        int height = mCoverArea.getHeight();
        if (width <= 0 || height <= 0) return;
        int side = Math.min(Math.min(width, height), dp(340));
        side = Math.max(side, dp(150));
        ViewGroup.LayoutParams params = mCover.getLayoutParams();
        if (params != null && params.width == side && params.height == side) return;
        FrameLayout.LayoutParams layoutParams = new FrameLayout.LayoutParams(side, side);
        layoutParams.gravity = android.view.Gravity.CENTER;
        mCover.setLayoutParams(layoutParams);
    }

    private void updateLyricsLine() {
        if (mService == null || mLyricsAdapter == null || !mLyricsOpen) return;
        int active = mLyricsAdapter.findActive(mService.getPosition());
        if (active == mActiveLine) return;
        mActiveLine = active;
        mLyricsAdapter.setActive(active);
    }

    private void centerLyricsLine(int target) {
        if (!mLyricsOpen || mLyricsList == null || mLyricsAdapter == null) return;
        if (target < 0 || target >= mLyricsAdapter.getCount()) return;
        int height = mLyricsList.getHeight();
        if (height <= 0) {
            mLyricsList.post(() -> centerLyricsLine(target));
            return;
        }
        View child = mLyricsList.getChildAt(target - mLyricsList.getFirstVisiblePosition());
        if (child != null) {
            int dy = (child.getTop() + child.getHeight() / 2) - height / 2;
            if (dy != 0) mLyricsList.smoothScrollBy(dy, 250);
        } else {
            mLyricsList.setSelectionFromTop(target, Math.max(0, height / 2 - dp(42)));
            mLyricsList.post(() -> centerLyricsLine(target));
        }
    }

    private void shareTrack() {
        if (mService == null) return;
        Track track = mService.getCurrentTrack();
        if (track == null) {
            Toast.makeText(this, R.string.kaimux_music_no_track, Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Uri uri;
            if (track.uri != null && track.uri.startsWith("content:")) {
                uri = Uri.parse(track.uri);
            } else {
                File file = new File(track.path);
                uri = FileProvider.getUriForFile(this,
                    getPackageName() + ".fileprovider", file);
            }
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("audio/*");
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.putExtra(Intent.EXTRA_TITLE, track.displayTitle());
            startActivity(Intent.createChooser(intent, getString(R.string.kaimux_music_share)));
        } catch (Exception e) {
            Toast.makeText(this, R.string.kaimux_music_share_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private class QueueAdapter extends BaseAdapter {
        private final List<Track> mTracks;
        private final int mCurrent;

        QueueAdapter(List<Track> tracks, int current) {
            mTracks = new ArrayList<>(tracks);
            mCurrent = current;
        }

        @Override public int getCount() { return mTracks.size(); }
        @Override public Track getItem(int position) { return mTracks.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View view = convertView;
            if (view == null) {
                view = LayoutInflater.from(MusicPlayerActivity.this)
                    .inflate(R.layout.item_music_track, parent, false);
            }
            Track track = getItem(position);
            ((TextView) view.findViewById(R.id.music_track_title)).setText(track.displayTitle());
            String artist = track.displayArtist();
            ((TextView) view.findViewById(R.id.music_track_meta)).setText(TextUtils.isEmpty(artist)
                ? MusicLibrary.formatDuration(track.durationMs) : artist);
            ((TextView) view.findViewById(R.id.music_track_duration))
                .setText(MusicLibrary.formatDuration(track.durationMs));
            view.findViewById(R.id.music_track_state).setVisibility(
                position == mCurrent ? View.VISIBLE : View.GONE);
            ImageView art = view.findViewById(R.id.music_track_art);
            Bitmap cached = ArtworkLoader.getCached(track);
            if (cached != null) art.setImageBitmap(cached);
            else art.setImageDrawable(null);
            return view;
        }
    }

    private class LyricsAdapter extends BaseAdapter {
        private List<LyricsParser.Line> mLines = Collections.emptyList();
        private boolean mSynced;
        private int mActive = -1;

        void setLines(List<LyricsParser.Line> lines, boolean synced) {
            mLines = lines == null ? Collections.emptyList() : lines;
            mSynced = synced;
            mActive = -1;
            notifyDataSetChanged();
        }

        @Override public int getCount() { return mLines.size(); }
        @Override public LyricsParser.Line getItem(int position) { return mLines.get(position); }
        @Override public long getItemId(int position) { return position; }

        int findActive(int positionMs) {
            if (!mSynced || mLines.isEmpty()) return -1;
            int low = 0;
            int high = mLines.size() - 1;
            int found = -1;
            while (low <= high) {
                int mid = (low + high) >>> 1;
                long time = mLines.get(mid).timeMs;
                if (time < 0) return -1;
                if (time <= positionMs) {
                    found = mid;
                    low = mid + 1;
                } else {
                    high = mid - 1;
                }
            }
            return found;
        }

        void setActive(int index) {
            mActive = index;
            notifyDataSetChanged();
            if (!mLyricsOpen || mLyricsList == null || index < 0) return;
            if (SystemClock.uptimeMillis() < mLyricsHoldUntil) return;
            final int target = index;
            mLyricsList.post(() -> mLyricsList.post(() -> centerLyricsLine(target)));
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            TextView view = (TextView) convertView;
            if (view == null) {
                view = (TextView) LayoutInflater.from(MusicPlayerActivity.this)
                    .inflate(R.layout.item_music_lyric, parent, false);
            }
            LyricsParser.Line line = getItem(position);
            boolean active = position == mActive;
            boolean near = mActive >= 0 && Math.abs(position - mActive) == 1;
            if (line.text == null || line.text.isEmpty()) {
                view.setText(" ");
                view.setTextSize(6);
            } else {
                view.setText(line.text);
                view.setTextSize(active ? 18 : 15);
            }
            view.setTypeface(active ? android.graphics.Typeface.DEFAULT_BOLD
                : android.graphics.Typeface.DEFAULT);
            view.setTextColor(getResources().getColor(active
                ? R.color.kaimux_music_text : R.color.kaimux_music_muted));
            view.setAlpha(active ? 1f : near ? 0.85f : 0.5f);
            return view;
        }
    }
}
