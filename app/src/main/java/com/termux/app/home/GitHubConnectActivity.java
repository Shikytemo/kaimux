package com.termux.app.home;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;
import com.termux.R;
import com.termux.shared.activity.media.AppCompatActivityUtils;
import com.termux.shared.theme.NightMode;

import org.json.JSONObject;

public class GitHubConnectActivity extends AppCompatActivity {

    private static final String TOKEN_URL =
        "https://github.com/settings/tokens/new?scopes=repo&description=Kaimux";

    private TextInputEditText mTokenInput;
    private MaterialButton mConnect;
    private ProgressBar mProgress;
    private TextView mError;

    private View mOAuthCodeBox;
    private TextView mOAuthUserCode;
    private TextView mOAuthStatus;
    private MaterialButton mOAuthStart;
    private MaterialButton mOAuthOpenBrowser;

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private String mDeviceCode;
    private String mUserCode;
    private String mVerificationUri;
    private int mPollIntervalSec = 5;
    private long mPollDeadlineMs;
    private boolean mPolling;

    private final Runnable mPollRunnable = this::pollOAuthOnce;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        com.termux.app.home.Kaimux2026.INSTANCE.applyGlassOverlay(this);
        AppCompatActivityUtils.setNightMode(this, NightMode.getAppNightMode().getName(), true);
        setContentView(R.layout.activity_kaimux_github_connect);
        com.termux.app.home.KaimuxWallpaper.INSTANCE.attach(this);
        KaimuxSystemBars.apply(this);
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

        MaterialToolbar toolbar = findViewById(R.id.github_connect_toolbar);
        toolbar.setNavigationContentDescription(R.string.kaimux_back);
        toolbar.setNavigationOnClickListener(v -> finish());

        mTokenInput = findViewById(R.id.github_token_input);
        mConnect = findViewById(R.id.github_connect_button);
        mProgress = findViewById(R.id.github_connect_progress);
        mError = findViewById(R.id.github_connect_error);

        mOAuthCodeBox = findViewById(R.id.github_oauth_code_box);
        mOAuthUserCode = findViewById(R.id.github_oauth_user_code);
        mOAuthStatus = findViewById(R.id.github_oauth_status);
        mOAuthStart = findViewById(R.id.github_oauth_start);
        mOAuthOpenBrowser = findViewById(R.id.github_oauth_open_browser);

        mOAuthStart.setOnClickListener(v -> startOAuthDeviceFlow());
        mOAuthOpenBrowser.setOnClickListener(v -> copyCodeAndOpenBrowser());

        mConnect.setOnClickListener(v -> connectWithTokenInput());
        findViewById(R.id.github_create_token).setOnClickListener(v -> openBrowser(TOKEN_URL));

        mTokenInput.setOnEditorActionListener((v, actionId, event) -> {
            connectWithTokenInput();
            return true;
        });
    }

    @Override
    protected void onDestroy() {
        mPolling = false;
        mHandler.removeCallbacks(mPollRunnable);
        super.onDestroy();
    }

    private void startOAuthDeviceFlow() {
        mPolling = false;
        mHandler.removeCallbacks(mPollRunnable);
        mError.setVisibility(View.GONE);
        mOAuthStart.setEnabled(false);
        mOAuthStart.setText("Meminta kode GitHub…");
        mProgress.setVisibility(View.VISIBLE);

        GitHubClient.startDeviceFlow(GitHubAuth.OAUTH_CLIENT_ID, new GitHubClient.Callback() {
            @Override
            public void onSuccess(Object result) {
                mProgress.setVisibility(View.GONE);
                mOAuthStart.setEnabled(true);
                mOAuthStart.setText("Minta Kode Ulang");
                if (!(result instanceof JSONObject)) {
                    showError("Respons OAuth tidak valid.");
                    return;
                }
                JSONObject json = (JSONObject) result;
                mDeviceCode = json.optString("device_code");
                mUserCode = json.optString("user_code");
                mVerificationUri = json.optString("verification_uri", "https://github.com/login/device");
                mPollIntervalSec = Math.max(5, json.optInt("interval", 5));
                int expiresIn = Math.max(60, json.optInt("expires_in", 900));

                if (TextUtils.isEmpty(mDeviceCode) || TextUtils.isEmpty(mUserCode)) {
                    showError(json.optString("error_description", "Gagal memulai GitHub OAuth."));
                    return;
                }

                mPollDeadlineMs = System.currentTimeMillis() + expiresIn * 1000L;
                mOAuthUserCode.setText(mUserCode);
                mOAuthStatus.setText("Menunggu otorisasi di browser…");
                mOAuthCodeBox.setVisibility(View.VISIBLE);
                mOAuthOpenBrowser.setVisibility(View.VISIBLE);
                copyCodeAndOpenBrowser();

                mPolling = true;
                mHandler.postDelayed(mPollRunnable, mPollIntervalSec * 1000L);
            }

            @Override
            public void onError(String message) {
                mProgress.setVisibility(View.GONE);
                mOAuthStart.setEnabled(true);
                mOAuthStart.setText("Masuk lewat GitHub OAuth");
                showError(message);
            }
        });
    }

    private void copyCodeAndOpenBrowser() {
        if (!TextUtils.isEmpty(mUserCode)) {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("GitHub Code", mUserCode));
                Toast.makeText(this, "Kode " + mUserCode + " disalin!", Toast.LENGTH_SHORT).show();
            }
        }
        openBrowser(TextUtils.isEmpty(mVerificationUri)
            ? "https://github.com/login/device" : mVerificationUri);
    }

    private void pollOAuthOnce() {
        if (!mPolling || isFinishing()) return;
        if (System.currentTimeMillis() >= mPollDeadlineMs) {
            mPolling = false;
            mOAuthStatus.setText("Kode kedaluwarsa. Klik Minta Kode Ulang.");
            return;
        }
        GitHubClient.pollDeviceToken(GitHubAuth.OAUTH_CLIENT_ID, mDeviceCode, new GitHubClient.Callback() {
            @Override
            public void onSuccess(Object result) {
                if (!mPolling || isFinishing()) return;
                if (!(result instanceof JSONObject)) {
                    mHandler.postDelayed(mPollRunnable, mPollIntervalSec * 1000L);
                    return;
                }
                JSONObject json = (JSONObject) result;
                String accessToken = json.optString("access_token");
                if (!TextUtils.isEmpty(accessToken)) {
                    mPolling = false;
                    mOAuthStatus.setText("Berhasil! Mengambil profil…");
                    verifyAndSaveToken(accessToken);
                    return;
                }
                String err = json.optString("error");
                if ("slow_down".equals(err)) {
                    mPollIntervalSec += 5;
                    mHandler.postDelayed(mPollRunnable, mPollIntervalSec * 1000L);
                } else if ("authorization_pending".equals(err)) {
                    mHandler.postDelayed(mPollRunnable, mPollIntervalSec * 1000L);
                } else if ("expired_token".equals(err)) {
                    mPolling = false;
                    mOAuthStatus.setText("Kode kedaluwarsa. Minta kode baru.");
                } else if ("access_denied".equals(err)) {
                    mPolling = false;
                    mOAuthStatus.setText("Otorisasi ditolak pengguna.");
                } else {
                    mPolling = false;
                    showError(json.optString("error_description", "OAuth gagal: " + err));
                }
            }

            @Override
            public void onError(String message) {
                if (!mPolling || isFinishing()) return;
                mHandler.postDelayed(mPollRunnable, mPollIntervalSec * 1000L);
            }
        });
    }

    private void openBrowser(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, R.string.kaimux_github_no_browser, Toast.LENGTH_LONG).show();
        }
    }

    private void connectWithTokenInput() {
        String token = mTokenInput.getText() == null ? "" : mTokenInput.getText().toString().trim();
        if (TextUtils.isEmpty(token)) {
            showError(getString(R.string.kaimux_github_token_required));
            return;
        }
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(mTokenInput.getWindowToken(), 0);
        verifyAndSaveToken(token);
    }

    private void verifyAndSaveToken(String token) {
        setBusy(true);
        GitHubClient.getUser(token, new GitHubClient.Callback() {
            @Override
            public void onSuccess(Object result) {
                if (!(result instanceof JSONObject)) {
                    setBusy(false);
                    showError(getString(R.string.kaimux_github_connect_failed,
                        getString(R.string.kaimux_github_unexpected)));
                    return;
                }
                String exportError = GitHubAuth.save(
                    GitHubConnectActivity.this, token, (JSONObject) result);
                mTokenInput.setText("");
                setBusy(false);
                if (exportError != null) {
                    Toast.makeText(GitHubConnectActivity.this, exportError, Toast.LENGTH_LONG).show();
                }
                Toast.makeText(GitHubConnectActivity.this,
                    getString(R.string.kaimux_github_connected,
                        GitHubAuth.getLogin(GitHubConnectActivity.this)),
                    Toast.LENGTH_SHORT).show();
                setResult(RESULT_OK);
                finish();
            }

            @Override
            public void onError(String message) {
                setBusy(false);
                showError(getString(R.string.kaimux_github_connect_failed, message));
            }
        });
    }

    private void setBusy(boolean busy) {
        mConnect.setEnabled(!busy);
        mTokenInput.setEnabled(!busy);
        mOAuthStart.setEnabled(!busy);
        mProgress.setVisibility(busy ? View.VISIBLE : View.GONE);
        if (busy) mError.setVisibility(View.GONE);
    }

    private void showError(String message) {
        mError.setText(message);
        mError.setVisibility(View.VISIBLE);
    }
}
