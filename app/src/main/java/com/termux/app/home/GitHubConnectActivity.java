package com.termux.app.home;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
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

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AppCompatActivityUtils.setNightMode(this, NightMode.getAppNightMode().getName(), true);
        setContentView(R.layout.activity_kaimux_github_connect);
        KaimuxSystemBars.apply(this);
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

        MaterialToolbar toolbar = findViewById(R.id.github_connect_toolbar);
        toolbar.setNavigationContentDescription(R.string.kaimux_back);
        toolbar.setNavigationOnClickListener(v -> finish());

        mTokenInput = findViewById(R.id.github_token_input);
        mConnect = findViewById(R.id.github_connect_button);
        mProgress = findViewById(R.id.github_connect_progress);
        mError = findViewById(R.id.github_connect_error);

        mConnect.setOnClickListener(v -> connect());
        findViewById(R.id.github_create_token).setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(TOKEN_URL)));
            } catch (Exception e) {
                android.widget.Toast.makeText(this, R.string.kaimux_github_no_browser, android.widget.Toast.LENGTH_LONG).show();
            }
        });

        mTokenInput.setOnEditorActionListener((v, actionId, event) -> {
            connect();
            return true;
        });
    }

    private void connect() {
        String token = mTokenInput.getText() == null ? "" : mTokenInput.getText().toString().trim();
        if (TextUtils.isEmpty(token)) {
            showError(getString(R.string.kaimux_github_token_required));
            return;
        }

        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(mTokenInput.getWindowToken(), 0);

        setBusy(true);
        GitHubClient.getUser(token, new GitHubClient.Callback() {
            @Override
            public void onSuccess(Object result) {
                if (!(result instanceof JSONObject)) {
                    setBusy(false);
                    showError(getString(R.string.kaimux_github_connect_failed, getString(R.string.kaimux_github_unexpected)));
                    return;
                }
                String exportError = GitHubAuth.save(GitHubConnectActivity.this, token, (JSONObject) result);
                mTokenInput.setText("");
                setBusy(false);
                if (exportError != null) {
                    Toast.makeText(GitHubConnectActivity.this, exportError, Toast.LENGTH_LONG).show();
                }
                Toast.makeText(GitHubConnectActivity.this,
                    getString(R.string.kaimux_github_connected, GitHubAuth.getLogin(GitHubConnectActivity.this)),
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
        mProgress.setVisibility(busy ? View.VISIBLE : View.GONE);
        if (busy) mError.setVisibility(View.GONE);
    }

    private void showError(String message) {
        mError.setText(message);
        mError.setVisibility(View.VISIBLE);
    }
}
