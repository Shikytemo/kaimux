package com.termux.app.home;

import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebResourceRequest;
import android.webkit.WebViewClient;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.termux.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Monochrome's Cloudflare check, invisible first (the same shape as Mochy's
 * WebCheckRunner): the challenge runs in a detached 300x65dp WebView behind a
 * transparent window. A quiet pass trades its token for a session and finishes
 * without the user seeing anything; the full check screen is only attached
 * when Cloudflare wants a tap (the page grows) or after a quiet window with no
 * token. Silent runs (prewarm and renewal) never show UI and give up quietly.
 */
public class MonochromeCheckActivity extends AppCompatActivity {

    public static final String EXTRA_SILENT = "silent";

    private static final String CHALLENGE = "https://monochrome.st/challenge";
    private static final String SESSION = "https://apiv2.monochrome.st/session";
    private static final String USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36";
    private static final String TOKEN_JS =
        "(function(){var t='';"
            + "try{if(window.turnstile&&turnstile.getResponse){t=turnstile.getResponse()||'';}}catch(e){}"
            + "if(!t){var i=document.querySelector('input[name=\"cf-turnstile-response\"]');"
            + "t=i&&i.value?i.value:'';}"
            + "var h=document.body?document.body.scrollHeight:0;return [t,h];})()";
    private static final long POLL_MS = 400L;
    private static final long INVISIBLE_WINDOW_MS = 12000L;
    private static final long TIMEOUT_MS = 90000L;
    private static final int CARD_W_DP = 300;
    private static final int CARD_H_DP = 65;
    private static final int SHOWN_HEIGHT_PX = 8;

    private static volatile boolean sRunning;

    public static boolean isRunning() {
        return sRunning;
    }

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private WebView mWeb;
    private TextView mStatus;
    private View mRetry;
    private boolean mVerifying;
    private boolean mSilent;
    private boolean mUiShown;
    private long mStartedAt;

    private final Runnable mPoll = new Runnable() {
        @Override public void run() {
            if (mVerifying || isFinishing() || mWeb == null) return;
            if (System.currentTimeMillis() - mStartedAt > TIMEOUT_MS) {
                if (mSilent) {
                    finish();
                } else {
                    showUi();
                    fail();
                }
                return;
            }
            mWeb.evaluateJavascript(TOKEN_JS, value -> {
                if (mVerifying || isFinishing()) return;
                String token = "";
                int height = 0;
                try {
                    JSONArray reading = new JSONArray(value);
                    token = reading.optString(0, "");
                    height = reading.optInt(1, 0);
                } catch (Exception ignored) {}
                if (token == null) token = "";
                token = token.trim();
                if (!token.isEmpty() && !"null".equals(token)) {
                    verify(token);
                    return;
                }
                boolean needsTap = height > SHOWN_HEIGHT_PX;
                long waited = System.currentTimeMillis() - mStartedAt;
                if (!mUiShown && (needsTap || waited > INVISIBLE_WINDOW_MS)) {
                    if (mSilent) {
                        finish();
                        return;
                    }
                    showUi();
                }
                mHandler.postDelayed(mPoll, POLL_MS);
            });
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (sRunning) {
            finish();
            return;
        }
        sRunning = true;
        mSilent = getIntent() != null && getIntent().getBooleanExtra(EXTRA_SILENT, false);

        mWeb = new WebView(getApplicationContext());
        WebSettings settings = mWeb.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setUserAgentString(USER_AGENT);
        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(mWeb, true);
        mWeb.setBackgroundColor(Color.TRANSPARENT);
        mWeb.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return request.isForMainFrame();
            }
        });
        // laid out at card size while detached, so the quiet check runs unseen
        float density = getResources().getDisplayMetrics().density;
        int width = Math.round(CARD_W_DP * density);
        int height = Math.round(CARD_H_DP * density);
        mWeb.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        mWeb.layout(0, 0, width, height);

        mStartedAt = System.currentTimeMillis();
        mWeb.loadUrl(CHALLENGE);
        mHandler.postDelayed(mPoll, 600L);
    }

    private void showUi() {
        if (mUiShown || isFinishing()) return;
        mUiShown = true;
        setContentView(R.layout.activity_monochrome_check);
        com.termux.app.home.KaimuxWallpaper.INSTANCE.attach(this);
        mStatus = findViewById(R.id.monochrome_status);
        mRetry = findViewById(R.id.monochrome_retry);
        View placeholder = findViewById(R.id.monochrome_webview);
        ViewGroup parent = (ViewGroup) placeholder.getParent();
        int index = parent.indexOfChild(placeholder);
        ViewGroup.LayoutParams params = placeholder.getLayoutParams();
        parent.removeView(placeholder);
        parent.addView(mWeb, index, params);

        findViewById(R.id.monochrome_back).setOnClickListener(v -> finish());
        findViewById(R.id.monochrome_cancel).setOnClickListener(v -> finish());
        mRetry.setOnClickListener(v -> restart());
    }

    private void restart() {
        mVerifying = false;
        mStartedAt = System.currentTimeMillis();
        if (mRetry != null) mRetry.setVisibility(View.GONE);
        if (mStatus != null) mStatus.setText(R.string.kaimux_music_monochrome_check_waiting);
        if (mWeb != null) mWeb.loadUrl(CHALLENGE);
        mHandler.removeCallbacks(mPoll);
        mHandler.postDelayed(mPoll, 600L);
    }

    private void verify(String token) {
        mVerifying = true;
        if (mStatus != null) mStatus.setText(R.string.kaimux_music_monochrome_check_verifying);
        new Thread(() -> {
            String session = null;
            long expires = 0L;
            try {
                byte[] body = new JSONObject().put("token", token)
                    .toString().getBytes(StandardCharsets.UTF_8);
                HttpURLConnection connection =
                    (HttpURLConnection) new URL(SESSION).openConnection();
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(20000);
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setRequestProperty("User-Agent", USER_AGENT);
                connection.setRequestProperty("Accept", "application/json");
                connection.setRequestProperty("Content-Type", "application/json");
                try (OutputStream out = connection.getOutputStream()) {
                    out.write(body);
                }
                int code = connection.getResponseCode();
                InputStream stream = code >= 200 && code < 300
                    ? connection.getInputStream() : connection.getErrorStream();
                String text = read(stream);
                connection.disconnect();
                if (code >= 200 && code < 300) {
                    JSONObject root = new JSONObject(text);
                    session = root.optString("session").trim();
                    expires = root.optLong("expires");
                }
            } catch (Exception ignored) {}

            String value = session == null ? "" : session;
            long until = expires > System.currentTimeMillis() / 1000L
                ? expires : System.currentTimeMillis() / 1000L + 3L * 60L * 60L;
            runOnUiThread(() -> {
                if (value.isEmpty()) {
                    mVerifying = false;
                    if (mSilent) {
                        finish();
                    } else {
                        showUi();
                        fail();
                    }
                    return;
                }
                MusicProviders.saveMonochromeSession(this, value, until);
                setResult(RESULT_OK);
                finish();
            });
        }, "MonochromeSession").start();
    }

    private void fail() {
        mVerifying = false;
        if (mStatus != null) mStatus.setText(R.string.kaimux_music_monochrome_check_failed);
        if (mRetry != null) mRetry.setVisibility(View.VISIBLE);
        mHandler.removeCallbacks(mPoll);
    }

    private static String read(InputStream stream) throws Exception {
        if (stream == null) return "";
        try (InputStream in = stream) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    @Override
    protected void onDestroy() {
        sRunning = false;
        mHandler.removeCallbacks(mPoll);
        if (mWeb != null) {
            if (mWeb.getParent() instanceof ViewGroup) {
                ((ViewGroup) mWeb.getParent()).removeView(mWeb);
            }
            mWeb.loadUrl("about:blank");
            mWeb.destroy();
            mWeb = null;
        }
        super.onDestroy();
    }
}
