package com.termux.app.home;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.text.TextUtils;

import com.termux.R;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Foreground playback service. It intentionally uses the platform MediaPlayer and
 * MediaSession so Kaimux does not need a second media stack next to Termux.
 */
public class MusicPlayerService extends Service {

    public static final String ACTION_PLAY_QUEUE = "com.termux.kaimux.music.PLAY_QUEUE";    public static final String ACTION_TOGGLE = "com.termux.kaimux.music.TOGGLE";
    public static final String ACTION_PLAY = "com.termux.kaimux.music.PLAY";
    public static final String ACTION_PAUSE = "com.termux.kaimux.music.PAUSE";
    public static final String ACTION_NEXT = "com.termux.kaimux.music.NEXT";
    public static final String ACTION_PREVIOUS = "com.termux.kaimux.music.PREVIOUS";
    public static final String ACTION_SEEK = "com.termux.kaimux.music.SEEK";
    public static final String ACTION_STOP = "com.termux.kaimux.music.STOP";

    public static final String EXTRA_TRACKS = "tracks";
    public static final String EXTRA_INDEX = "index";
    /** Search query / artist the queue was started from, so radio stays on it. */
    public static final String EXTRA_THEME = "theme";

    private static final Object QUEUE_LOCK = new Object();
    private static List<Track> sPendingQueue;
    private static int sPendingIndex;
    private static String sPendingTheme = "";

    // Live snapshot for screens that are not bound to the service (home card).
    private static volatile boolean sPlayingNow = false;
    private static volatile Track sCurrentTrackNow = null;
    private static volatile int sPositionNow = 0;
    private static volatile int sDurationNow = 0;

    /** True while the service is actively playing (home card status). */
    public static boolean isPlayingNow() {
        return sPlayingNow;
    }

    /** Track the service is holding, or null when it is not running. */
    public static Track currentTrackNow() {
        return sCurrentTrackNow;
    }

    public static int positionNow() {
        return sPositionNow;
    }

    public static int durationNow() {
        return sDurationNow;
    }

    // Streamed tracks are kept on disk after the first play, so replaying a song
    // never downloads it again (and works after the Monochrome session expires).
    private static final long STREAM_CACHE_LIMIT = 1024L * 1024L * 1024L;
    /** Hard cap for a single cache download so a stalled stream cannot pin a worker. */
    private static final long STREAM_CACHE_MAX_DURATION_MS = 10L * 60L * 1000L;
    private final java.util.concurrent.ExecutorService mCacheExecutor =
        newExecutor("kaimux-music-cache", 2);
    private final java.util.concurrent.ExecutorService mResolverExecutor =
        newExecutor("kaimux-music-resolve", 2);
    private final Map<String, Future<?>> mCacheTasks = new ConcurrentHashMap<>();

    private static java.util.concurrent.ExecutorService newExecutor(String name, int threads) {
        return java.util.concurrent.Executors.newFixedThreadPool(threads, r -> {
            Thread thread = new Thread(r, name);
            thread.setDaemon(true);
            return thread;
        });
    }
    private String mLastError = "";
    private int mErrorStreak = 0;
    public static final String EXTRA_SEEK_MS = "seek_ms";

    public static final int REPEAT_OFF = 0;
    public static final int REPEAT_ALL = 1;
    public static final int REPEAT_ONE = 2;

    private static final String CHANNEL_ID = "kaimux_music";
    private static final int NOTIFICATION_ID = 0x4b4d;
    private static final int REQUEST_CONTENT = 10;
    private static final int REQUEST_PREV = 11;
    private static final int REQUEST_TOGGLE = 12;
    private static final int REQUEST_NEXT = 13;
    private static final int REQUEST_STOP = 14;

    public interface Listener {
        void onMusicStateChanged();
    }

    public class LocalBinder extends Binder {
        public MusicPlayerService getService() {
            return MusicPlayerService.this;
        }
    }

    private final IBinder mBinder = new LocalBinder();
    private final List<Listener> mListeners = new CopyOnWriteArrayList<>();
    private final List<Track> mTracks = new ArrayList<>();
    private final Random mRandom = new Random();
    private final Handler mHandler = new Handler(Looper.getMainLooper());

    private androidx.media3.exoplayer.ExoPlayer mPlayer;
    private MediaSession mSession;
    private NotificationManager mNotificationManager;
    private boolean mPrepared;
    private boolean mPlayWhenReady;
    private int mKnownDurationMs;
    private boolean mDurationResolved;
    private int mIndex = -1;
    private int mRepeat = REPEAT_OFF;
    private boolean mShuffle;
    private boolean mForeground;
    private String mArtworkKey = "";
    private String mRadioSeedKey = "";
    private int mRadioGen = 0;
    private String mQueueTheme = "";
    /** Saved position waiting to be applied when the restored track is ready. */
    private long mPendingSeekMs = 0L;
    private int mSaveTick = 0;
    private float mPlaybackSpeed = 1.0f;
    private long mSleepDeadlineMs = 0L;
    private String mFormatBadge = "";
    private final MusicAudioFx mAudioFx = new MusicAudioFx();
    private final Runnable mSleepRunnable = () -> {
        mSleepDeadlineMs = 0L;
        pause();
    };


    private final BroadcastReceiver mNoisyReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) pause();
        }
    };

    private final Runnable mTicker = new Runnable() {
        @Override
        public void run() {
            if (isPlaying()) {
                updateSession();
                // Keep the cached session fresh without serializing the queue
                // to JSON on the main thread every few seconds.
                if (++mSaveTick % 25 == 0) savePlaybackState();
                mHandler.postDelayed(this, 1000);
            }
        }
    };

    public static void playQueue(Context context, List<Track> tracks, int index) {
        playQueue(context, tracks, index, "");
    }

    /**
     * Start a queue and remember the theme (search query or artist) it came
     * from, so autoplay radio keeps extending it with the same theme.
     */
    public static void playQueue(Context context, List<Track> tracks, int index,
            String theme) {
        if (tracks == null || tracks.isEmpty()) return;
        // A full library queue overflows the Binder transaction buffer when it
        // rides in Intent extras; hand it over in-process and keep the intent small.
        synchronized (QUEUE_LOCK) {
            sPendingQueue = new ArrayList<>(tracks);
            sPendingIndex = index;
            sPendingTheme = theme == null ? "" : theme.trim();
        }
        Intent intent = new Intent(context, MusicPlayerService.class)
            .setAction(ACTION_PLAY_QUEUE)
            .putExtra(EXTRA_INDEX, index)
            .putExtra(EXTRA_THEME, theme == null ? "" : theme.trim());
        context.startService(intent);
    }

    public static void command(Context context, String action) {
        context.startService(new Intent(context, MusicPlayerService.class).setAction(action));
    }

    // ------------------------------------------------------- stream cache

    private static File cacheDir(Context context) {
        File dir = new File(context.getCacheDir(), "streams");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    /** Null for local files; a stable per-uri file for streamed tracks. */
    private File cacheFileFor(String uri) {
        File file = cachedStreamFile(this, uri);
        if (file == null) return null;
        File dir = file.getParentFile();
        if (dir != null && !dir.exists()) dir.mkdirs();
        return file;
    }

    public static File cachedStreamFile(Context context, String uri) {
        if (uri == null || !uri.startsWith("http")) return null;
        String base = uri.split("\\?")[0];
        String name;
        try {
            java.security.MessageDigest digest =
                java.security.MessageDigest.getInstance("SHA-1");
            byte[] hash = digest.digest(base.getBytes("UTF-8"));
            StringBuilder builder = new StringBuilder();
            for (int i = 0; i < 12; i++) builder.append(String.format(Locale.US, "%02x", hash[i]));
            name = builder.toString();
        } catch (Exception e) {
            name = Integer.toHexString(base.hashCode());
        }
        return new File(new File(context.getCacheDir(), "streams"), name + ".audio");
    }

    private void cacheStream(final String uri, final File target) {
        if (uri == null || target == null) return;
        final Context appContext = getApplicationContext();
        final String taskKey = target.getAbsolutePath();
        final Map<String, Future<?>> tasks = mCacheTasks;
        synchronized (tasks) {
            Future<?> existing = tasks.get(taskKey);
            if (existing != null && !existing.isDone()) return;
            final AtomicReference<Future<?>> holder = new AtomicReference<>();
            Future<?> future = mCacheExecutor.submit(() -> {
                try {
                    downloadStreamToCache(appContext, uri, target);
                } finally {
                    Future<?> self = holder.get();
                    if (self != null) tasks.remove(taskKey, self);
                }
            });
            holder.set(future);
            tasks.put(taskKey, future);
        }
    }

    private void cancelCacheDownloads() {
        synchronized (mCacheTasks) {
            for (Future<?> future : mCacheTasks.values()) future.cancel(true);
            mCacheTasks.clear();
        }
    }

    /**
     * Download a finite stream with a hard byte/time budget. Unknown-length,
     * chunked/live and playlist responses are skipped rather than read forever;
     * playback keeps streaming those directly through ExoPlayer.
     */
    private static void downloadStreamToCache(Context context, String uri, File target) {
        if (context == null || uri == null || target == null || target.exists()) return;
        File parent = target.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        File temp = new File(parent, target.getName() + ".part");
        java.net.HttpURLConnection connection = null;
        java.io.InputStream input = null;
        java.io.OutputStream output = null;
        try {
            connection = (java.net.HttpURLConnection) new java.net.URL(uri).openConnection();
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(15000);
            connection.setRequestProperty("User-Agent", "Kaimux");
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) return;
            String contentType = connection.getContentType();
            if (contentType != null) {
                String ct = contentType.toLowerCase(Locale.US);
                if (ct.contains("mpegurl") || ct.contains("m3u8") || ct.contains("text/")) {
                    return;
                }
            }
            long expected = connection.getContentLength();
            // Unknown length / live streams can run forever. Skip them here;
            // playback remains streaming from the network without cache.
            if (expected <= 0 || expected > STREAM_CACHE_LIMIT) return;
            input = connection.getInputStream();
            temp.delete(); // stale .part from an interrupted earlier run
            output = new java.io.FileOutputStream(temp);
            byte[] buffer = new byte[64 * 1024];
            int read;
            long written = 0;
            long deadlineMs = System.currentTimeMillis() + STREAM_CACHE_MAX_DURATION_MS;
            while ((read = input.read(buffer)) != -1) {
                if (Thread.currentThread().isInterrupted()) {
                    temp.delete();
                    return;
                }
                if (read == 0) continue;
                if (written + read > STREAM_CACHE_LIMIT) {
                    temp.delete();
                    return;
                }
                if (System.currentTimeMillis() > deadlineMs) {
                    temp.delete();
                    return;
                }
                output.write(buffer, 0, read);
                written += read;
            }
            output.close();
            output = null;
            // Early EOF must not promote a partial file to a full cache
            // entry: playback and downloads would trust it forever.
            if (written == 0 || written != expected) {
                temp.delete();
                return;
            }
            if (target.exists() || !temp.renameTo(target)) temp.delete();
            trimStreamCache(context);
        } catch (Exception ignored) {
            temp.delete();
        } finally {
            try { if (output != null) output.close(); } catch (Exception ignored) {}
            try { if (input != null) input.close(); } catch (Exception ignored) {}
            if (connection != null) connection.disconnect();
        }
    }

    private static void trimStreamCache(Context context) {
        File[] files = cacheDir(context).listFiles();
        if (files == null) return;
        long total = 0;
        for (File file : files) total += file.length();
        if (total <= STREAM_CACHE_LIMIT) return;
        java.util.Arrays.sort(files,
            (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (File file : files) {
            if (total <= STREAM_CACHE_LIMIT) break;
            total -= file.length();
            file.delete();
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        mNotificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        createChannel();
        createMediaSession();
        try {
            registerReceiver(mNoisyReceiver, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        } catch (Exception ignored) {}
        restorePlaybackState();
    }

    // ------------------------------------------------ playback state cache

    /**
     * Bring back the last queue, track and minute after the app was closed or
     * its process was killed. Restored paused: the mini player and player
     * screen show the track at the saved minute and play continues from there.
     */
    private void restorePlaybackState() {
        try {
            MusicPlaybackState.State state = MusicPlaybackState.load(this);
            if (state == null || !state.isUsable()) return;
            mTracks.clear();
            mTracks.addAll(state.tracks);
            mIndex = state.index;
            mQueueTheme = state.theme;
            mRepeat = state.repeat;
            mShuffle = state.shuffle;
            mPlaybackSpeed = state.speed;
            mPendingSeekMs = state.positionMs;
            mPlayWhenReady = false;
            mPrepared = false;
        } catch (Exception ignored) {}
    }

    private void savePlaybackState() {
        try {
            if (mTracks.isEmpty() || mIndex < 0 || mIndex >= mTracks.size()) {
                MusicPlaybackState.clear(this);
                return;
            }
            MusicPlaybackState.saveAsync(this, mTracks, mIndex, getPosition(), mQueueTheme,
                mRepeat, mShuffle, mPlaybackSpeed);
        } catch (Exception ignored) {}
    }

    /** Lifecycle boundary only: durable save before the process can go away. */
    private void savePlaybackStateNow() {
        try {
            if (mTracks.isEmpty() || mIndex < 0 || mIndex >= mTracks.size()) {
                MusicPlaybackState.clear(this);
                return;
            }
            MusicPlaybackState.save(this, mTracks, mIndex, getPosition(), mQueueTheme,
                mRepeat, mShuffle, mPlaybackSpeed);
        } catch (Exception ignored) {}
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // swiped away from recents: cache the session before the task goes
        savePlaybackStateNow();
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || intent.getAction() == null) return START_STICKY;
        String action = intent.getAction();
        switch (action) {
            case ACTION_PLAY_QUEUE: {
                List<Track> incoming = null;
                String incomingTheme = "";
                synchronized (QUEUE_LOCK) {
                    if (sPendingQueue != null) {
                        incoming = sPendingQueue;
                        sPendingQueue = null;
                        incomingTheme = sPendingTheme == null ? "" : sPendingTheme;
                        sPendingTheme = "";
                    }
                }
                if (incoming == null) {
                    try {
                        incoming = (List<Track>) intent.getSerializableExtra(EXTRA_TRACKS);
                    } catch (Exception ignored) {}
                    incomingTheme = intent.getStringExtra(EXTRA_THEME);
                    if (incomingTheme == null) incomingTheme = "";
                }
                if (incoming != null && !incoming.isEmpty()) {
                    mTracks.clear();
                    mTracks.addAll(incoming);
                    mQueueTheme = incomingTheme.trim();
                    mPendingSeekMs = 0L;
                    mRadioSeedKey = "";
                    mRadioGen++;
                    int index = intent.getIntExtra(EXTRA_INDEX, sPendingIndex);
                    mPlayWhenReady = true;
                    playIndex(index);
                }
                break;
            }
            case ACTION_TOGGLE:
                toggle();
                break;
            case ACTION_PLAY:
                start();
                break;
            case ACTION_PAUSE:
                pause();
                break;
            case ACTION_NEXT:
                playNext(true);
                break;
            case ACTION_PREVIOUS:
                playPrevious();
                break;
            case ACTION_SEEK:
                seekTo(intent.getIntExtra(EXTRA_SEEK_MS, 0));
                break;
            case ACTION_STOP:
                stopPlayback();
                break;
            default:
                break;
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return mBinder;
    }

    @Override
    public void onDestroy() {
        savePlaybackStateNow();
        sPlayingNow = false;
        sCurrentTrackNow = null;
        sPositionNow = 0;
        sDurationNow = 0;
        mHandler.removeCallbacks(mSleepRunnable);
        mSleepDeadlineMs = 0L;
        stopTicker();
        cancelCacheDownloads();
        mCacheExecutor.shutdownNow();
        mResolverExecutor.shutdownNow();
        mHandler.removeCallbacksAndMessages(null);
        releasePlayer();
        if (mSession != null) {
            mSession.setActive(false);
            mSession.release();
            mSession = null;
        }
        try {
            unregisterReceiver(mNoisyReceiver);
        } catch (Exception ignored) {}
        stopForeground(true);
        super.onDestroy();
    }

    public void addListener(Listener listener) {
        if (listener != null && !mListeners.contains(listener)) mListeners.add(listener);
    }

    public void removeListener(Listener listener) {
        mListeners.remove(listener);
    }

    public List<Track> getTracks() {
        return new ArrayList<>(mTracks);
    }

    public String getLastError() {
        return mLastError;
    }

    public String getFormatBadge() {
        return mFormatBadge;
    }

    public MusicAudioFx getAudioFx() {
        return mAudioFx;
    }

    public void refreshAudioFx() {
        if (mPlayer != null) {
            mAudioFx.attach(this, mPlayer.getAudioSessionId());
        }
    }

    public void addNext(Track track) {
        if (track == null) return;
        if (mTracks.isEmpty()) {
            mTracks.add(track);
            playIndex(0);
            return;
        }
        int insertAt = Math.min(mTracks.size(), Math.max(0, mIndex + 1));
        mTracks.add(insertAt, track);
        savePlaybackState();
        notifyListeners();
    }

    public void addToQueue(Track track) {
        if (track == null) return;
        if (mTracks.isEmpty()) {
            mTracks.add(track);
            playIndex(0);
            return;
        }
        mTracks.add(track);
        savePlaybackState();
        notifyListeners();
    }

    public void moveQueueItem(int from, int to) {
        if (from < 0 || from >= mTracks.size() || to < 0 || to >= mTracks.size() || from == to) return;
        Track item = mTracks.remove(from);
        mTracks.add(to, item);
        if (mIndex == from) mIndex = to;
        else if (from < mIndex && to >= mIndex) mIndex--;
        else if (from > mIndex && to <= mIndex) mIndex++;
        savePlaybackState();
        notifyListeners();
    }

    public void removeQueueItem(int index) {
        if (index < 0 || index >= mTracks.size()) return;
        mTracks.remove(index);
        if (mTracks.isEmpty()) {
            stopPlayback();
            return;
        }
        if (index < mIndex) {
            mIndex--;
        } else if (index == mIndex) {
            mIndex = Math.min(mIndex, mTracks.size() - 1);
            playIndex(mIndex);
            return;
        }
        savePlaybackState();
        notifyListeners();
    }

    public void clearQueueExceptCurrent() {
        Track cur = getCurrentTrack();
        mTracks.clear();
        if (cur != null) {
            mTracks.add(cur);
            mIndex = 0;
        } else {
            mIndex = -1;
        }
        savePlaybackState();
        notifyListeners();
    }

    /** Re-attach a freshly renewed Monochrome session and retry the current track. */
    public void refreshMonochromeSession() {
        String session = MusicProviders.monochromeSession(this);
        if (session == null || session.isEmpty()) return;
        for (Track track : mTracks) {
            if (!MusicProviders.MONOCHROME.equals(track.provider)) continue;
            String base = track.uri == null ? "" : track.uri.split("\\?")[0];
            track.uri = base + "?s=" + MusicProviders.encode(session);
        }
        mErrorStreak = 0;
        if (mIndex >= 0) playIndex(mIndex);
    }

    public Track getCurrentTrack() {
        return mIndex >= 0 && mIndex < mTracks.size() ? mTracks.get(mIndex) : null;
    }

    public int getCurrentIndex() {
        return mIndex;
    }

    public boolean isPlaying() {
        try {
            return mPlayer != null && mPrepared && mPlayer.isPlaying();
        } catch (Exception e) {
            return false;
        }
    }

    public boolean isPrepared() {
        return mPrepared;
    }

    public int getPosition() {
        try {
            if (mPrepared && mPlayer != null) return (int) mPlayer.getCurrentPosition();
        } catch (Exception ignored) {}
        return (int) Math.max(0L, Math.min(Integer.MAX_VALUE, mPendingSeekMs));
    }

    public int getDuration() {
        if (mKnownDurationMs > 0) return mKnownDurationMs;
        if (mPlayer != null && mPrepared && !mDurationResolved) {
            mDurationResolved = true;
            try {
                int duration = (int) mPlayer.getDuration();
                if (duration > 0) mKnownDurationMs = duration;
            } catch (Exception ignored) {}
        }
        if (mKnownDurationMs > 0) return mKnownDurationMs;
        Track track = getCurrentTrack();
        return track == null || track.durationMs <= 0
            ? 0 : (int) Math.min(Integer.MAX_VALUE, track.durationMs);
    }

    public int getRepeat() {
        return mRepeat;
    }

    public boolean isShuffle() {
        return mShuffle;
    }

    public void toggle() {
        if (mPlayWhenReady) pause();
        else start();
    }

    public void start() {
        if (mTracks.isEmpty()) return;
        if (mPrepared) {
            try {
                mPlayer.play();
            } catch (Exception e) {
                return;
            }
            mPlayWhenReady = true;
            startTicker();
            updateSession();
            updateNotification();
            notifyListeners();
        } else if (mIndex >= 0) {
            playIndex(mIndex);
        } else {
            playIndex(0);
        }
    }

    public void pause() {
        mPlayWhenReady = false;
        try {
            if (mPlayer != null) mPlayer.pause();
        } catch (Exception ignored) {}
        stopTicker();
        savePlaybackState();
        updateSession();
        updateNotification();
        notifyListeners();
    }

    public void playIndex(int index) {
        if (mTracks.isEmpty()) return;
        int target = Math.max(0, Math.min(index, mTracks.size() - 1));
        // a different track starts from 0; the restored track keeps its minute
        if (target != mIndex) mPendingSeekMs = 0L;
        mIndex = target;
        mPrepared = false;
        mLastError = "";
        mKnownDurationMs = 0;
        mDurationResolved = false;
        mPlayWhenReady = true;
        Track track = mTracks.get(mIndex);
        // the session is short-lived; re-attach the current one so a queue that
        // was started earlier keeps streaming after a renewal
        if (MusicProviders.MONOCHROME.equals(track.provider)) {
            String session = MusicProviders.monochromeSession(this);
            if (session != null && !session.isEmpty()) {
                String base = track.uri == null ? "" : track.uri.split("\\?")[0];
                track.uri = base + "?s=" + MusicProviders.encode(session);
            }
        }
        final Context appContext = getApplicationContext();
        mResolverExecutor.execute(() -> {
            MusicHistory.record(appContext, track);
            MusicStats.recordPlay(appContext, track);
        });
        // Spotify-style autoplay: once the queue is nearly through, quietly
        // extend it with same-vibe radio picks so playback never drifts into
        // an unrelated song or just stops at the last queued track.
        if (mRepeat == REPEAT_OFF && mIndex >= Math.max(0, mTracks.size() - 2)) {
            prefetchRadio(track);
        }
        savePlaybackState();
        if (MusicProviders.SOUNDCLOUD.equals(track.provider)) {
            // the uri is a transcoding endpoint; resolve the expiring stream
            // url off the main thread, then start if still on this track
            // Previous track stops now, not after the stream resolves.
            if (mPlayer != null) { mPlayer.stop(); mPlayer.clearMediaItems(); }
            mPrepared = false;
            final int playIndex = mIndex;
            final String transcoding = track.uri;
            updateSession();
            updateNotification();
            notifyListeners();
            final Context scContext = getApplicationContext();
            final Handler mainHandler = mHandler;
            final WeakReference<MusicPlayerService> serviceRef =
                new WeakReference<>(this);
            mResolverExecutor.execute(() -> {
                String stream = null;
                try {
                    stream = SoundCloudProvider.resolveStream(scContext, transcoding);
                } catch (Exception ignored) {}
                final String resolved = stream;
                mainHandler.post(() -> {
                    MusicPlayerService service = serviceRef.get();
                    if (service == null || service.mIndex != playIndex) return;
                    if (resolved != null && !resolved.isEmpty()) {
                        if (service.mPlayWhenReady) {
                            service.startPlayback(track, resolved, false);
                        }
                    } else if (service.mPlayWhenReady) {
                        service.mLastError =
                            service.getString(R.string.kaimux_music_playback_error);
                        service.playNext(true);
                    }
                });
            });
            return;
        }
        File cached = cacheFileFor(track.uri);
        boolean fromCache = cached != null && cached.exists();
        startPlayback(track, fromCache ? cached.getAbsolutePath() : track.uri, fromCache);
        if (!fromCache && cached != null) {
            // Only the current track needs a cache download; cancel stale
            // workers so rapid skips cannot build an unbounded backlog.
            cancelCacheDownloads();
            cacheStream(track.uri, cached);
        }
    }

    private void startPlayback(Track track, String uri, boolean fromCache) {
        ensurePlayer();
        mFormatBadge = inferFormatBadge(track, fromCache);
        try {
            mPlayer.stop();
            mPlayer.clearMediaItems();
            mPlayer.setMediaItem(androidx.media3.common.MediaItem.fromUri(
                fromCache ? Uri.fromFile(new File(uri)) : Uri.parse(uri)));
            int cf = MusicAudioFx.crossfadeSeconds(this);
            if (cf > 0) startFadeIn(cf);
            else mPlayer.setVolume(1f);
            mPlayer.setPlayWhenReady(mPlayWhenReady);
            mPlayer.prepare();
        } catch (Exception e) {
            mPrepared = false;
            mPlayWhenReady = false;
            mLastError = getString(R.string.kaimux_music_playback_error);
        }
        updateSession();
        updateNotification();
        notifyListeners();
    }

    private String inferFormatBadge(Track track, boolean fromCache) {
        if (track == null) return "";
        String p = track.provider == null ? "" : track.provider;
        if (MusicProviders.MONOCHROME.equals(p)) return fromCache ? "FLAC · Cached" : "FLAC";
        if (MusicProviders.SOUNDCLOUD.equals(p)) return "HLS · Stream";
        if (MusicProviders.NAVIDROME.equals(p)) return "Subsonic";
        if (MusicProviders.LOCAL.equals(p)) return "Local";
        return "";
    }

    private void startFadeIn(int seconds) {
        if (mPlayer == null) return;
        final int steps = Math.max(4, seconds * 5);
        mPlayer.setVolume(0.05f);
        for (int i = 1; i <= steps; i++) {
            final float vol = Math.min(1f, (float) i / steps);
            mHandler.postDelayed(() -> {
                try {
                    if (mPlayer != null && mPrepared) mPlayer.setVolume(vol);
                } catch (Exception ignored) {}
            }, i * 200L);
        }
    }

    /**
     * Append vibe-matched radio picks after the seed track, once per seed.
     * A stale response for a track the user already skipped is dropped, and
     * new picks keep the queue within the seed's lane (remix stays remix).
     */
    private void prefetchRadio(final Track seed) {
        if (seed == null) return;
        final String seedKey = seed.stableKey();
        if (seedKey.equals(mRadioSeedKey)) return;
        mRadioSeedKey = seedKey;
        final int generation = ++mRadioGen;
        final java.util.Set<String> exclude = new java.util.HashSet<>();
        for (Track queued : mTracks) exclude.add(queued.stableKey());
        final Context appContext = getApplicationContext();
        final String theme = mQueueTheme;
        final Handler mainHandler = mHandler;
        final WeakReference<MusicPlayerService> serviceRef = new WeakReference<>(this);
        mResolverExecutor.execute(() -> {
            List<Track> radio = null;
            try {
                radio = MusicProviders.unified()
                    .radio(appContext, seed, exclude, theme);
            } catch (Exception ignored) {
            }
            final List<Track> picks = radio;
            mainHandler.post(() -> {
                MusicPlayerService service = serviceRef.get();
                if (service != null) {
                    service.applyRadioPicks(seedKey, generation, picks);
                }
            });
        });
    }

    private void applyRadioPicks(String seedKey, int generation, List<Track> picks) {
        if (generation != mRadioGen) return;
        Track current = getCurrentTrack();
        if (current == null || !seedKey.equals(current.stableKey())) return;
        if (picks == null || picks.isEmpty()) {
            // let the next playIndex near the end retry instead of
            // permanently remembering a failed seed
            if (seedKey.equals(mRadioSeedKey)) mRadioSeedKey = "";
            return;
        }
        java.util.Set<String> existing = new java.util.HashSet<>();
        for (Track queued : mTracks) existing.add(queued.stableKey());
        int added = 0;
        for (Track pick : picks) {
            if (existing.add(pick.stableKey())) {
                mTracks.add(pick);
                added++;
            }
        }
        if (added > 0) notifyListeners();
    }

    public void playNext(boolean fromUser) {
        if (mTracks.isEmpty()) return;
        if (mRepeat == REPEAT_ONE && !fromUser) {
            seekTo(0);
            start();
            return;
        }
        int next;
        if (mShuffle && mTracks.size() > 1) {
            do {
                next = mRandom.nextInt(mTracks.size());
            } while (next == mIndex);
        } else {
            next = mIndex + 1;
            if (next >= mTracks.size()) {
                if (mRepeat == REPEAT_ALL) next = 0;
                else {
                    pause();
                    seekTo(0);
                    return;
                }
            }
        }
        playIndex(next);
    }

    public void playPrevious() {
        if (mTracks.isEmpty()) return;
        if (getPosition() > 3000) {
            seekTo(0);
            return;
        }
        int previous = mIndex - 1;
        if (previous < 0) previous = mRepeat == REPEAT_ALL ? mTracks.size() - 1 : 0;
        playIndex(previous);
    }

    public void seekTo(int ms) {
        int target = Math.max(0, ms);
        mPendingSeekMs = target;
        try {
            if (mPlayer != null && mPrepared) mPlayer.seekTo(target);
            savePlaybackState();
            updateSession();
            notifyListeners();
        } catch (Exception ignored) {}
    }

    public void toggleShuffle() {
        mShuffle = !mShuffle;
        savePlaybackState();
        notifyListeners();
        updateSession();
    }

    public void cycleRepeat() {
        mRepeat = (mRepeat + 1) % 3;
        savePlaybackState();
        notifyListeners();
        updateSession();
    }

    public float getPlaybackSpeed() {
        return mPlaybackSpeed;
    }

    public void cyclePlaybackSpeed() {
        if (mPlaybackSpeed < 1.1f) mPlaybackSpeed = 1.25f;
        else if (mPlaybackSpeed < 1.4f) mPlaybackSpeed = 1.5f;
        else if (mPlaybackSpeed < 1.6f) mPlaybackSpeed = 0.75f;
        else mPlaybackSpeed = 1.0f;
        try {
            if (mPlayer != null) mPlayer.setPlaybackSpeed(mPlaybackSpeed);
        } catch (Exception ignored) {}
        savePlaybackState();
        updateSession();
        notifyListeners();
    }

    public void setSleepTimerMinutes(int minutes) {
        mHandler.removeCallbacks(mSleepRunnable);
        if (minutes <= 0) {
            mSleepDeadlineMs = 0L;
        } else {
            long delayMs = minutes * 60_000L;
            mSleepDeadlineMs = android.os.SystemClock.elapsedRealtime() + delayMs;
            mHandler.postDelayed(mSleepRunnable, delayMs);
        }
        notifyListeners();
    }

    public long getSleepTimerRemainingMs() {
        if (mSleepDeadlineMs <= 0L) return 0L;
        long rem = mSleepDeadlineMs - android.os.SystemClock.elapsedRealtime();
        return Math.max(0L, rem);
    }

    public void stopPlayback() {
        mHandler.removeCallbacks(mSleepRunnable);
        mSleepDeadlineMs = 0L;
        mPlayWhenReady = false;
        mTracks.clear();
        mIndex = -1;
        mPendingSeekMs = 0L;
        mQueueTheme = "";
        mPrepared = false;
        // an explicit stop ends the session: nothing to resume next time
        MusicPlaybackState.clear(this);
        releasePlayer();
        stopTicker();
        if (mSession != null) mSession.setActive(false);
        if (mNotificationManager != null) mNotificationManager.cancel(NOTIFICATION_ID);
        stopForeground(true);
        stopSelf();
        notifyListeners();
    }

    private void ensurePlayer() {
        if (mPlayer != null) return;
        mPlayer = new androidx.media3.exoplayer.ExoPlayer.Builder(this)
            .setAudioAttributes(new androidx.media3.common.AudioAttributes.Builder()
                .setUsage(androidx.media3.common.C.USAGE_MEDIA)
                .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MUSIC)
                .setAllowedCapturePolicy(androidx.media3.common.C.ALLOW_CAPTURE_BY_ALL)
                .build(), true)
            .setWakeMode(androidx.media3.common.C.WAKE_MODE_NETWORK)
            .build();
        if (mPlaybackSpeed != 1.0f) {
            mPlayer.setPlaybackSpeed(mPlaybackSpeed);
        }
        mPlayer.addListener(new androidx.media3.common.Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                if (state == androidx.media3.common.Player.STATE_READY) {
                    mPrepared = true;
                    mDurationResolved = true;
                    mErrorStreak = 0;
                    mLastError = "";
                    long duration = mPlayer.getDuration();
                    if (duration > 0) mKnownDurationMs = (int) duration;
                    // resume the cached minute once the stream is ready
                    if (mPendingSeekMs > 0L) {
                        long seek = mPendingSeekMs;
                        mPendingSeekMs = 0L;
                        try {
                            if (duration <= 0 || seek < duration - 1000L) mPlayer.seekTo(seek);
                        } catch (Exception ignored) {}
                    } else {
                        mPendingSeekMs = 0L;
                    }
                    mAudioFx.attach(MusicPlayerService.this, mPlayer.getAudioSessionId());
                    resolveAudioFormatBadge();
                    if (mPlayWhenReady) startTicker();
                } else if (state == androidx.media3.common.Player.STATE_ENDED) {
                    playNext(false);
                    return;
                }
                updateSession();
                updateNotification();
                notifyListeners();
            }

            @Override
            public void onPlayerError(androidx.media3.common.PlaybackException error) {
                mPrepared = false;
                mLastError = getString(R.string.kaimux_music_playback_error);
                mErrorStreak++;
                if (mErrorStreak < 3 && mIndex + 1 < mTracks.size()) {
                    playNext(true);
                } else {
                    mPlayWhenReady = false;
                    updateSession();
                    updateNotification();
                    notifyListeners();
                }
            }
        });
    }

    private void resolveAudioFormatBadge() {
        try {
            if (mPlayer == null) return;
            androidx.media3.common.Format fmt = mPlayer.getAudioFormat();
            if (fmt == null) return;
            String mime = fmt.sampleMimeType == null ? "" : fmt.sampleMimeType.toLowerCase(Locale.US);
            String codec = mime.contains("flac") ? "FLAC"
                : mime.contains("opus") ? "OPUS"
                : mime.contains("mp4a") || mime.contains("aac") ? "AAC"
                : mime.contains("mpeg") ? "MP3"
                : mime.contains("vorbis") ? "OGG"
                : mime.contains("raw") ? "PCM" : "";
            StringBuilder sb = new StringBuilder();
            if (!codec.isEmpty()) sb.append(codec);
            if (fmt.sampleRate > 0) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(String.format(Locale.US, "%.1fkHz", fmt.sampleRate / 1000f));
            }
            if (fmt.bitrate > 0) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(fmt.bitrate / 1000).append("kbps");
            }
            if (sb.length() > 0) mFormatBadge = sb.toString();
        } catch (Exception ignored) {}
    }

    private void releasePlayer() {
        mAudioFx.release();
        try {
            if (mPlayer != null) {
                mPlayer.stop();
                mPlayer.release();
            }
        } catch (Exception ignored) {}
        mPlayer = null;
        mPrepared = false;
    }


    private void startTicker() {
        mHandler.removeCallbacks(mTicker);
        mHandler.post(mTicker);
    }

    private void stopTicker() {
        mHandler.removeCallbacks(mTicker);
    }

    private void notifyListeners() {
        for (Listener listener : mListeners) {
            try {
                listener.onMusicStateChanged();
            } catch (Exception ignored) {}
        }
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < 26 || mNotificationManager == null) return;
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
            getString(R.string.kaimux_music_channel_name), NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(getString(R.string.kaimux_music_channel_desc));
        channel.setShowBadge(false);
        channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        mNotificationManager.createNotificationChannel(channel);
    }

    private void createMediaSession() {
        mSession = new MediaSession(this, "KaimuxMusic");
        mSession.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS
            | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        mSession.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { start(); }
            @Override public void onPause() { pause(); }
            @Override public void onSkipToNext() { playNext(true); }
            @Override public void onSkipToPrevious() { playPrevious(); }
            @Override public void onSeekTo(long pos) { seekTo((int) pos); }
            @Override public void onStop() { stopPlayback(); }
        });
        mSession.setActive(true);
    }

    private void updateSession() {
        if (mSession == null) return;
        Track track = getCurrentTrack();
        sPlayingNow = isPlaying();
        sCurrentTrackNow = track;
        sPositionNow = getPosition();
        sDurationNow = getDuration();
        long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
            | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
            | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO
            | PlaybackState.ACTION_STOP;
        PlaybackState.Builder state = new PlaybackState.Builder()
            .setActions(actions)
            .setState(isPlaying() ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                getPosition(), isPlaying() ? mPlaybackSpeed : 0f);
        mSession.setPlaybackState(state.build());
        if (track != null) {
            MediaMetadata.Builder metadata = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, track.displayTitle())
                .putString(MediaMetadata.METADATA_KEY_ARTIST, track.displayArtist())
                .putString(MediaMetadata.METADATA_KEY_ALBUM, track.displayAlbum())
                .putLong(MediaMetadata.METADATA_KEY_DURATION, getDuration());
            Bitmap art = ArtworkLoader.getCached(track);
            if (art != null) metadata.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
            mSession.setMetadata(metadata.build());
        }
    }

    private void updateNotification() {
        Track track = getCurrentTrack();
        if (track == null || mNotificationManager == null) return;

        Bitmap art = ArtworkLoader.getCached(track);
        if (art == null && !track.stableKey().equals(mArtworkKey)) {
            mArtworkKey = track.stableKey();
            final String expected = mArtworkKey;
            ArtworkLoader.load(this, track, bitmap -> {
                if (bitmap != null && expected.equals(mArtworkKey)) updateNotification();
            });
        }

        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= 26)
            builder = new Notification.Builder(this, CHANNEL_ID);
        else
            builder = new Notification.Builder(this);

        builder.setSmallIcon(R.drawable.ic_kaimux_music_note)
            .setContentTitle(track.displayTitle())
            .setContentText(TextUtils.isEmpty(track.displayArtist())
                ? getString(R.string.kaimux_music_unknown_artist) : track.displayArtist())
            .setSubText(track.displayAlbum())
            .setContentIntent(contentIntent())
            .setDeleteIntent(serviceIntent(ACTION_STOP, REQUEST_STOP))
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setOngoing(isPlaying())
            .setColor(0xFF070708)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_TRANSPORT);

        if (art != null) builder.setLargeIcon(art);

        builder.addAction(new Notification.Action.Builder(R.drawable.ic_kaimux_prev,
            getString(R.string.kaimux_music_previous), serviceIntent(ACTION_PREVIOUS, REQUEST_PREV)).build());
        builder.addAction(new Notification.Action.Builder(
            isPlaying() ? R.drawable.ic_kaimux_pause : R.drawable.ic_kaimux_play,
            getString(isPlaying() ? R.string.kaimux_music_pause : R.string.kaimux_music_play),
            serviceIntent(ACTION_TOGGLE, REQUEST_TOGGLE)).build());
        builder.addAction(new Notification.Action.Builder(R.drawable.ic_kaimux_next,
            getString(R.string.kaimux_music_next), serviceIntent(ACTION_NEXT, REQUEST_NEXT)).build());

        if (Build.VERSION.SDK_INT >= 21) {
            builder.setStyle(new Notification.MediaStyle()
                .setMediaSession(mSession.getSessionToken())
                .setShowActionsInCompactView(0, 1, 2));
        }

        Notification notification = builder.build();
        try {
            if (isPlaying()) {
                startForeground(NOTIFICATION_ID, notification);
                mForeground = true;
            } else {
                if (mForeground) {
                    stopForeground(false);
                    mForeground = false;
                }
                mNotificationManager.notify(NOTIFICATION_ID, notification);
            }
        } catch (Exception ignored) {}
    }

    private PendingIntent contentIntent() {
        Intent intent = new Intent(this, MusicPlayerActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getActivity(this, REQUEST_CONTENT, intent, flags);
    }

    private PendingIntent serviceIntent(String action, int requestCode) {
        Intent intent = new Intent(this, MusicPlayerService.class).setAction(action);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getService(this, requestCode, intent, flags);
    }
}
