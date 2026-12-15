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
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.termux.R;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Full now-playing surface: cover, transport, queue, and .lrc lyrics. */
public class MusicPlayerActivity extends AppCompatActivity implements MusicPlayerService.Listener {

    private ImageView mBackdrop;
    private ImageView mCover;
    private TextView mTitle;
    private TextView mArtist;
    private TextView mAlbum;
    private SeekBar mSeek;
    private TextView mTimeCurrent;
    private TextView mTimeTotal;
    private ImageButton mToggle;
    private ImageButton mShuffle;
    private ImageButton mRepeat;
    private TextView mLyricsButton;
    private TextView mShareButton;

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
    private BottomSheetDialog mLyricsDialog;
    private LyricsAdapter mLyricsAdapter;
    private int mActiveLine = -1;

    private final Runnable mTicker = new Runnable() {
        @Override
        public void run() {
            updateProgress();
            if (mLyricsDialog != null) updateLyricsLine();
            mHandler.postDelayed(this, 500);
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
        mAlbum = findViewById(R.id.music_album);
        mSeek = findViewById(R.id.music_seek);
        mTimeCurrent = findViewById(R.id.music_time_current);
        mTimeTotal = findViewById(R.id.music_time_total);
        mToggle = findViewById(R.id.music_toggle);
        mShuffle = findViewById(R.id.music_shuffle);
        mRepeat = findViewById(R.id.music_repeat);
        mLyricsButton = findViewById(R.id.music_lyrics_button);
        mShareButton = findViewById(R.id.music_share_button);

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
        mLyricsButton.setOnClickListener(v -> showLyrics());
        mShareButton.setOnClickListener(v -> shareTrack());

        mSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) mTimeCurrent.setText(MusicLibrary.formatDuration(progress));
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                mUserSeeking = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                mUserSeeking = false;
                if (mService != null) mService.seekTo(seekBar.getProgress());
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
        dismissLyrics();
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
        mArtist.setText(TextUtils.isEmpty(artist)
            ? getString(R.string.kaimux_music_unknown_artist) : artist);
        String album = track.displayAlbum();
        mAlbum.setText(TextUtils.isEmpty(album) ? "" : album);
        mAlbum.setVisibility(TextUtils.isEmpty(album) ? View.GONE : View.VISIBLE);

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
        mSeek.setMax(Math.max(1, duration));
        boolean live = duration <= 0;
        mSeek.setVisibility(live ? View.GONE : View.VISIBLE);
        mTimeTotal.setText(live ? getString(R.string.kaimux_music_live)
            : MusicLibrary.formatDuration(duration));
        updateProgress();

        if (!track.stableKey().equals(mArtworkKey)) {
            mArtworkKey = track.stableKey();
            mCover.setImageResource(R.drawable.ic_kaimux_music_placeholder);
            mBackdrop.setImageDrawable(null);
            final String expected = mArtworkKey;
            ArtworkLoader.load(this, track, bitmap -> {
                if (bitmap == null || !expected.equals(mArtworkKey)) return;
                mCover.setImageBitmap(bitmap);
                mBackdrop.setImageBitmap(bitmap);
            });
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
        if (mSeek.getMax() != duration) mSeek.setMax(duration);
        if (!mUserSeeking) {
            mSeek.setProgress(Math.min(duration, mService.getPosition()));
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

    private void showLyrics() {
        if (mService == null) return;
        final Track track = mService.getCurrentTrack();
        if (track == null) return;

        List<LyricsParser.Line> lines = LyricsParser.load(track);
        if (lines.isEmpty()) {
            Toast.makeText(this, R.string.kaimux_music_lyrics_none, Toast.LENGTH_LONG).show();
            return;
        }

        mLyricsDialog = new BottomSheetDialog(this);
        View view = LayoutInflater.from(this).inflate(R.layout.sheet_music_list, null);
        TextView title = view.findViewById(R.id.music_sheet_title);
        title.setText(getString(R.string.kaimux_music_lyrics_title));
        ListView list = view.findViewById(R.id.music_sheet_list);
        list.setLayoutParams(new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(380)));
        mLyricsAdapter = new LyricsAdapter(lines);
        list.setAdapter(mLyricsAdapter);
        mLyricsDialog.setContentView(view);
        mLyricsDialog.setOnDismissListener(d -> {
            mLyricsDialog = null;
            mLyricsAdapter = null;
            mActiveLine = -1;
        });
        mLyricsDialog.show();
        updateLyricsLine();
    }

    private void dismissLyrics() {
        if (mLyricsDialog != null) {
            mLyricsDialog.dismiss();
            mLyricsDialog = null;
        }
    }

    private void updateLyricsLine() {
        if (mService == null || mLyricsAdapter == null) return;
        int position = mService.getPosition();
        int active = mLyricsAdapter.findActive(position);
        if (active == mActiveLine) return;
        mActiveLine = active;
        mLyricsAdapter.setActive(active);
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
            else art.setImageResource(R.drawable.ic_kaimux_music_placeholder);
            return view;
        }
    }

    private class LyricsAdapter extends BaseAdapter {
        private final List<LyricsParser.Line> mLines;
        private int mActive = -1;

        LyricsAdapter(List<LyricsParser.Line> lines) {
            mLines = lines;
        }

        @Override public int getCount() { return mLines.size(); }
        @Override public LyricsParser.Line getItem(int position) { return mLines.get(position); }
        @Override public long getItemId(int position) { return position; }

        int findActive(int positionMs) {
            int found = -1;
            for (int i = 0; i < mLines.size(); i++) {
                long time = mLines.get(i).timeMs;
                if (time < 0) return -1;
                if (time <= positionMs) found = i;
                else break;
            }
            return found;
        }

        void setActive(int index) {
            mActive = index;
            notifyDataSetChanged();
            if (mLyricsDialog == null) return;
            ListView list = mLyricsDialog.findViewById(R.id.music_sheet_list);
            if (list != null && index >= 0) list.smoothScrollToPosition(index);
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            TextView view = (TextView) convertView;
            if (view == null) {
                view = (TextView) LayoutInflater.from(MusicPlayerActivity.this)
                    .inflate(R.layout.item_music_lyric, parent, false);
            }
            LyricsParser.Line line = getItem(position);
            view.setText(line.text);
            boolean active = position == mActive;
            view.setTextColor(getResources().getColor(active
                ? R.color.kaimux_music_text : R.color.kaimux_music_muted));
            view.setTextSize(active ? 16 : 14);
            view.setAlpha(active ? 1f : 0.72f);
            return view;
        }
    }
}
