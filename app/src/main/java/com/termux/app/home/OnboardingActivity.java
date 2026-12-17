package com.termux.app.home;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.termux.R;
import com.termux.app.TermuxActivity;

/**
 * First-run welcome. Shown once on a fresh install (see KaimuxHomeActivity):
 * what Kaimux is, an optional nickname for the Home/Music greeting, three
 * starting cards into the existing navigation, and a storage-permission
 * button instead of a manual termux-setup-storage instruction. Every exit
 * marks onboarding done; the terminal and bootstrap flow are untouched.
 */
public class OnboardingActivity extends AppCompatActivity {

    public static final String PREF_ONBOARDING_DONE = "onboarding_done";
    private static final int REQ_STORAGE = 41;

    private EditText mNameInput;
    private Button mStorageButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        KaimuxSystemBars.apply(this);

        float d = getResources().getDisplayMetrics().density;
        int pad = (int) (24 * d);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        root.setBackgroundColor(0xFF0B120E);

        root.addView(heading(text(R.string.kaimux_onboarding_welcome_title, 30, Color.WHITE, true)));
        root.addView(spacer(d, 10));
        root.addView(text(R.string.kaimux_onboarding_welcome_body, 16, 0xFFC7D2C9, false));
        root.addView(spacer(d, 8));
        root.addView(text(R.string.kaimux_onboarding_setup_body, 14, 0xFF8FA398, false));

        root.addView(spacer(d, 28));
        root.addView(heading(text(R.string.kaimux_onboarding_name_title, 20, Color.WHITE, true)));
        root.addView(spacer(d, 6));
        root.addView(text(R.string.kaimux_onboarding_name_body, 14, 0xFFC7D2C9, false));
        root.addView(spacer(d, 12));

        mNameInput = new EditText(this);
        mNameInput.setHint(R.string.kaimux_onboarding_name_hint);
        mNameInput.setContentDescription(getString(R.string.kaimux_onboarding_name_title));
        mNameInput.setMinHeight((int) (48 * d));
        mNameInput.setSingleLine(true);
        mNameInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT
            | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            | android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        mNameInput.setTextColor(Color.WHITE);
        mNameInput.setHintTextColor(0xFF8FA398);
        mNameInput.setBackground(cardBackground(d, 0xFF16211A));
        int inputPad = (int) (16 * d);
        mNameInput.setPadding(inputPad, inputPad, inputPad, inputPad);
        root.addView(mNameInput, matchWrap());

        root.addView(spacer(d, 12));
        LinearLayout nameRow = new LinearLayout(this);
        nameRow.setOrientation(LinearLayout.HORIZONTAL);
        Button save = button(R.string.kaimux_onboarding_name_save, true);
        save.setOnClickListener(v -> finishOnboarding(null));
        Button skipName = button(R.string.kaimux_onboarding_name_skip, false);
        skipName.setOnClickListener(v -> {
            mNameInput.setText("");
            finishOnboarding(null);
        });
        nameRow.addView(save, weighted(d));
        nameRow.addView(spacerWidth(d, 12));
        nameRow.addView(skipName, weighted(d));
        root.addView(nameRow, matchWrap());

        root.addView(spacer(d, 28));
        root.addView(heading(text(R.string.kaimux_onboarding_start_title, 20, Color.WHITE, true)));
        root.addView(spacer(d, 12));
        root.addView(card(d, R.string.kaimux_onboarding_start_terminal,
            R.string.kaimux_onboarding_start_terminal_body,
            v -> finishOnboarding(new Intent(this, TermuxActivity.class))));
        root.addView(spacer(d, 10));
        root.addView(card(d, R.string.kaimux_onboarding_start_music,
            R.string.kaimux_onboarding_start_music_body,
            v -> finishOnboarding(new Intent(this, MusicActivity.class))));
        root.addView(spacer(d, 10));
        root.addView(card(d, R.string.kaimux_onboarding_start_github,
            R.string.kaimux_onboarding_start_github_body,
            v -> finishOnboarding(new Intent(this,
                GitHubAuth.isConnected(this) ? GitHubActivity.class
                    : GitHubConnectActivity.class))));

        root.addView(spacer(d, 24));
        mStorageButton = button(R.string.kaimux_onboarding_storage_button, false);
        mStorageButton.setOnClickListener(v -> requestStorage());
        root.addView(mStorageButton, matchWrap());
        root.addView(spacer(d, 6));
        root.addView(text(R.string.kaimux_onboarding_storage_body, 13, 0xFF8FA398, false));
        refreshStorageButton();

        root.addView(spacer(d, 24));
        Button toHome = button(R.string.kaimux_onboarding_start_skip, false);
        toHome.setOnClickListener(v -> finishOnboarding(null));
        root.addView(toHome, matchWrap());

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFF0B120E);
        scroll.addView(root, new ScrollView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);
    }

    @Override
    public void onBackPressed() {
        finishOnboarding(null);
    }

    /** Every exit saves the nickname (if typed), marks onboarding done, then goes. */
    private void finishOnboarding(Intent destination) {
        String name = mNameInput == null ? "" : mNameInput.getText().toString().trim();
        if (!name.isEmpty()) {
            MusicProviders.prefs(this).edit().putString("profile_name", name).apply();
        }
        getSharedPreferences("kaimux_home", MODE_PRIVATE).edit()
            .putBoolean(PREF_ONBOARDING_DONE, true).apply();
        if (destination != null) startActivity(destination);
        finish();
    }

    private void requestStorage() {
        ActivityCompat.requestPermissions(this, new String[]{
            Manifest.permission.READ_EXTERNAL_STORAGE,
            Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_STORAGE) {
            refreshStorageButton();
            if (grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, R.string.kaimux_onboarding_storage_granted,
                    Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void refreshStorageButton() {
        boolean granted = ContextCompat.checkSelfPermission(this,
            Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
        mStorageButton.setEnabled(!granted);
        mStorageButton.setAlpha(granted ? 0.5f : 1f);
    }

    private TextView text(int resId, int sp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(resId);
        view.setTextSize(sp);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    private TextView heading(TextView view) {
        view.setAccessibilityHeading(true);
        return view;
    }

    private Button button(int resId, boolean primary) {
        Button button = new Button(this);
        button.setText(resId);
        button.setTextColor(Color.WHITE);
        button.setAllCaps(false);
        float d = getResources().getDisplayMetrics().density;
        button.setBackground(cardBackground(d, primary ? 0xFF1F6B45 : 0xFF223028));
        int pad = (int) (14 * d);
        button.setPadding(pad, pad, pad, pad);
        button.setMinHeight((int) (48 * d));
        return button;
    }

    private View card(float d, int titleRes, int bodyRes, View.OnClickListener onClick) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (18 * d);
        card.setPadding(pad, pad, pad, pad);
        card.setBackground(cardBackground(d, 0xFF16211A));
        card.setClickable(true);
        card.setFocusable(true);
        card.setContentDescription(getString(titleRes) + ". " + getString(bodyRes));
        card.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        card.setOnClickListener(onClick);
        TextView cardTitle = text(titleRes, 17, Color.WHITE, true);
        cardTitle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        card.addView(cardTitle);
        card.addView(spacer(d, 4));
        TextView cardBody = text(bodyRes, 14, 0xFFC7D2C9, false);
        cardBody.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        card.addView(cardBody);
        card.setLayoutParams(matchWrap());
        return card;
    }

    private GradientDrawable cardBackground(float d, int color) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(18 * d);
        return drawable;
    }

    private View spacer(float d, int dp) {
        View view = new View(this);
        view.setLayoutParams(new LinearLayout.LayoutParams(1, (int) (dp * d)));
        return view;
    }

    private View spacerWidth(float d, int dp) {
        View view = new View(this);
        view.setLayoutParams(new LinearLayout.LayoutParams((int) (dp * d), 1));
        return view;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams weighted(float d) {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }
}
