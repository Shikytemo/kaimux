package com.termux.app.home;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
import android.media.audiofx.LoudnessEnhancer;
import android.media.audiofx.Virtualizer;

import org.json.JSONArray;

/**
 * Mochy-inspired AudioLab DSP stack built on Android's native AudioEffect APIs
 * attached to ExoPlayer's audioSessionId: Multi-band EQ, Bass Boost, Virtualizer
 * spatial stage, Loudness Enhancer, and Crossfade setting persistence.
 */
public final class MusicAudioFx {

    private static final String PREFS = "kaimux_audio_fx";
    private static final String KEY_ENABLED = "fx_enabled";
    private static final String KEY_PRESET = "fx_preset";
    private static final String KEY_BANDS = "fx_bands";
    private static final String KEY_BASS = "fx_bass";
    private static final String KEY_STAGE = "fx_stage";
    private static final String KEY_LOUDNESS = "fx_loudness";
    private static final String KEY_CROSSFADE = "fx_crossfade_sec";

    public static final String[] PRESETS = {
        "Flat", "Bass Boost", "Vocal", "Electronic", "Rock", "Late Night", "Custom"
    };

    private Equalizer mEq;
    private BassBoost mBass;
    private Virtualizer mStage;
    private LoudnessEnhancer mLoudness;
    private int mSessionId = 0;

    public synchronized void attach(Context context, int audioSessionId) {
        if (audioSessionId <= 0) return;
        if (mSessionId == audioSessionId && mEq != null) {
            applySaved(context);
            return;
        }
        release();
        mSessionId = audioSessionId;
        try {
            mEq = new Equalizer(0, audioSessionId);
        } catch (Exception ignored) { mEq = null; }
        try {
            mBass = new BassBoost(0, audioSessionId);
        } catch (Exception ignored) { mBass = null; }
        try {
            mStage = new Virtualizer(0, audioSessionId);
        } catch (Exception ignored) { mStage = null; }
        try {
            if (android.os.Build.VERSION.SDK_INT >= 19) {
                mLoudness = new LoudnessEnhancer(audioSessionId);
            }
        } catch (Exception ignored) { mLoudness = null; }
        applySaved(context);
    }

    public synchronized void applySaved(Context context) {
        SharedPreferences p = prefs(context);
        boolean on = p.getBoolean(KEY_ENABLED, false);
        try {
            if (mEq != null) {
                mEq.setEnabled(on);
                short bands = mEq.getNumberOfBands();
                short[] range = mEq.getBandLevelRange();
                int[] saved = readBands(context, bands);
                for (short i = 0; i < bands; i++) {
                    short lvl = (short) Math.max(range[0], Math.min(range[1], saved[i]));
                    mEq.setBandLevel(i, lvl);
                }
            }
        } catch (Exception ignored) {}
        try {
            if (mBass != null) {
                int strength = p.getInt(KEY_BASS, 0);
                mBass.setEnabled(on && strength > 0);
                if (mBass.getStrengthSupported()) mBass.setStrength((short) Math.min(1000, Math.max(0, strength)));
            }
        } catch (Exception ignored) {}
        try {
            if (mStage != null) {
                int strength = p.getInt(KEY_STAGE, 0);
                mStage.setEnabled(on && strength > 0);
                if (mStage.getStrengthSupported()) mStage.setStrength((short) Math.min(1000, Math.max(0, strength)));
            }
        } catch (Exception ignored) {}
        try {
            if (mLoudness != null && android.os.Build.VERSION.SDK_INT >= 19) {
                int gain = p.getInt(KEY_LOUDNESS, 0);
                mLoudness.setEnabled(on && gain > 0);
                mLoudness.setTargetGain(Math.min(1200, Math.max(0, gain)));
            }
        } catch (Exception ignored) {}
    }

    public synchronized void release() {
        try { if (mEq != null) mEq.release(); } catch (Exception ignored) {}
        try { if (mBass != null) mBass.release(); } catch (Exception ignored) {}
        try { if (mStage != null) mStage.release(); } catch (Exception ignored) {}
        try { if (mLoudness != null) mLoudness.release(); } catch (Exception ignored) {}
        mEq = null;
        mBass = null;
        mStage = null;
        mLoudness = null;
        mSessionId = 0;
    }

    public synchronized int bandCount() {
        if (mEq != null) return mEq.getNumberOfBands();
        return 5;
    }

    public synchronized short[] bandRange() {
        if (mEq != null) {
            try { return mEq.getBandLevelRange(); } catch (Exception ignored) {}
        }
        return new short[]{-1500, 1500};
    }

    public synchronized String bandLabel(int band) {
        int hz = 1000;
        if (mEq != null) {
            try { hz = mEq.getCenterFreq((short) band) / 1000; } catch (Exception ignored) {}
        } else {
            int[] defaults = {60, 230, 910, 3600, 14000};
            if (band >= 0 && band < defaults.length) hz = defaults[band];
        }
        return hz >= 1000 ? (hz / 1000) + "kHz" : hz + "Hz";
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context context) {
        return prefs(context).getBoolean(KEY_ENABLED, false);
    }

    public static void setEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    public static String preset(Context context) {
        return prefs(context).getString(KEY_PRESET, "Flat");
    }

    public static int bass(Context context) {
        return prefs(context).getInt(KEY_BASS, 0);
    }

    public static void setBass(Context context, int strength) {
        prefs(context).edit().putInt(KEY_BASS, Math.max(0, Math.min(1000, strength))).apply();
    }

    public static int stage(Context context) {
        return prefs(context).getInt(KEY_STAGE, 0);
    }

    public static void setStage(Context context, int strength) {
        prefs(context).edit().putInt(KEY_STAGE, Math.max(0, Math.min(1000, strength))).apply();
    }

    public static int loudness(Context context) {
        return prefs(context).getInt(KEY_LOUDNESS, 0);
    }

    public static void setLoudness(Context context, int gainMb) {
        prefs(context).edit().putInt(KEY_LOUDNESS, Math.max(0, Math.min(1200, gainMb))).apply();
    }

    public static int crossfadeSeconds(Context context) {
        return prefs(context).getInt(KEY_CROSSFADE, 0);
    }

    public static void setCrossfadeSeconds(Context context, int sec) {
        prefs(context).edit().putInt(KEY_CROSSFADE, Math.max(0, Math.min(8, sec))).apply();
    }

    public static int[] readBands(Context context, int count) {
        int[] out = new int[count];
        try {
            JSONArray arr = new JSONArray(prefs(context).getString(KEY_BANDS, "[]"));
            for (int i = 0; i < Math.min(count, arr.length()); i++) out[i] = arr.optInt(i, 0);
        } catch (Exception ignored) {}
        return out;
    }

    public static void setBand(Context context, int count, int band, int levelMb) {
        int[] levels = readBands(context, count);
        if (band >= 0 && band < levels.length) levels[band] = levelMb;
        saveBands(context, levels, "Custom");
    }

    public static void applyPreset(Context context, String preset, int count) {
        int[] levels = new int[count];
        int[] template;
        switch (preset) {
            case "Bass Boost": template = new int[]{750, 450, 50, 0, 100}; break;
            case "Vocal": template = new int[]{-200, 100, 550, 450, 100}; break;
            case "Electronic": template = new int[]{550, 300, -100, 350, 500}; break;
            case "Rock": template = new int[]{450, 200, -150, 300, 450}; break;
            case "Late Night": template = new int[]{-250, 150, 300, 150, -300}; break;
            default: template = new int[]{0, 0, 0, 0, 0}; break;
        }
        for (int i = 0; i < Math.min(count, template.length); i++) levels[i] = template[i];
        saveBands(context, levels, preset);
    }

    private static void saveBands(Context context, int[] levels, String preset) {
        JSONArray arr = new JSONArray();
        for (int v : levels) arr.put(v);
        prefs(context).edit()
            .putString(KEY_BANDS, arr.toString())
            .putString(KEY_PRESET, preset)
            .apply();
    }
}
