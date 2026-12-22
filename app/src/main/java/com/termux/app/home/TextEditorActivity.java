package com.termux.app.home;

import android.annotation.SuppressLint;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.MenuItem;
import android.view.View;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.termux.R;
import com.termux.shared.activity.media.AppCompatActivityUtils;
import com.termux.shared.theme.NightMode;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

public class TextEditorActivity extends AppCompatActivity {

    public static final String EXTRA_FILE_PATH = "com.termux.app.home.EXTRA_FILE_PATH";
    private static final String PREFS = "kaimux_editor";
    private static final String PREF_WRAP = "wrap";
    private static final int DRAFT_BUNDLE_LIMIT = 256 * 1024;

    private MaterialToolbar mToolbar;
    private EditText mEditor;
    private TextView mPathView;
    private TextView mStatusView;
    private ProgressBar mProgress;
    private File mFile;
    private String mOriginal = "";
    private boolean mLoaded;
    private boolean mSaving;
    private boolean mPendingSave;
    private boolean mPendingFinish;
    private boolean mWrap;
    private String mRestoredDraft;
    private int mRestoredSelection = -1;
    private boolean mRestoreDraftFromFile;
    private boolean mDiscardDraft;
    private volatile boolean mDestroyed;
    private final ExecutorService mIoExecutor = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        com.termux.app.home.Kaimux2026.INSTANCE.applyGlassOverlay(this);
        AppCompatActivityUtils.setNightMode(this, NightMode.getAppNightMode().getName(), true);
        setContentView(R.layout.activity_kaimux_text_editor);
        com.termux.app.home.KaimuxWallpaper.INSTANCE.attach(this);
        KaimuxSystemBars.apply(this);
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

        mToolbar = findViewById(R.id.editor_toolbar);
        mEditor = findViewById(R.id.editor_text);
        mPathView = findViewById(R.id.editor_path);
        mStatusView = findViewById(R.id.editor_status);
        mProgress = findViewById(R.id.editor_progress);

        mToolbar.setNavigationContentDescription(R.string.kaimux_back);
        mToolbar.setNavigationOnClickListener(v -> finishWithCheck());
        mToolbar.inflateMenu(R.menu.menu_kaimux_editor);
        KaimuxToolbarLabels.apply(mToolbar);
        mToolbar.setOnMenuItemClickListener(this::onMenuItem);

        String path = getIntent().getStringExtra(EXTRA_FILE_PATH);
        if (path == null || path.isEmpty()) {
            Toast.makeText(this, R.string.kaimux_editor_read_failed, Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        mFile = new File(path);
        mToolbar.setTitle(mFile.getName());
        mPathView.setText(mFile.getAbsolutePath());

        if (savedInstanceState != null) {
            mRestoredDraft = savedInstanceState.getString("draft");
            mRestoredSelection = savedInstanceState.getInt("selection", -1);
            mRestoreDraftFromFile = savedInstanceState.getBoolean("draftFile", false);
        }
        mWrap = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(PREF_WRAP, true);
        applyWrap();
        MenuItem wrapItem = mToolbar.getMenu().findItem(R.id.action_editor_wrap);
        if (wrapItem != null) wrapItem.setChecked(mWrap);

        mEditor.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                updateStatus();
            }
        });

        loadFile();
    }

    private boolean onMenuItem(MenuItem item) {
        if (item.getItemId() == R.id.action_editor_save) {
            saveFile(true);
            return true;
        }
        if (item.getItemId() == R.id.action_editor_wrap) {
            mWrap = !mWrap;
            item.setChecked(mWrap);
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(PREF_WRAP, mWrap).apply();
            applyWrap();
            return true;
        }
        return false;
    }

    private void applyWrap() {
        mEditor.setHorizontallyScrolling(!mWrap);
        mEditor.setSingleLine(false);
    }

    private boolean isGone() {
        return mDestroyed || isFinishing() || isDestroyed();
    }

    private String currentText() {
        return mEditor.getText() == null ? "" : mEditor.getText().toString();
    }

    private File draftFile() {
        if (mFile == null) return null;
        File dir = getCacheDir();
        return new File(dir, "kaimux-editor-draft-" +
            Integer.toHexString(mFile.getAbsolutePath().hashCode()) + ".txt");
    }

    private void clearDraftFile() {
        File draft = draftFile();
        if (draft != null) draft.delete();
    }

    private boolean writeDraftFile(String text) {
        File draft = draftFile();
        if (draft == null) return false;
        try {
            writeTextAtomic(draft, text);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private String readDraftFile() {
        File draft = draftFile();
        if (draft == null || !draft.isFile()) return null;
        try {
            return new String(readBytes(draft), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    private void persistLargeDraft() {
        if (!mLoaded || mDiscardDraft || isGone()) return;
        if (!hasChanges()) return;
        String text = currentText();
        if (text.length() <= DRAFT_BUNDLE_LIMIT) {
            clearDraftFile();
            return;
        }
        writeDraftFile(text);
    }

    private void loadFile() {
        if (isGone()) return;
        mProgress.setVisibility(View.VISIBLE);
        mProgress.setContentDescription(getString(R.string.kaimux_editor_loading));
        mEditor.setEnabled(false);
        final String restoredDraft = mRestoredDraft;
        final boolean restoreFromFile = mRestoreDraftFromFile;
        try {
            mIoExecutor.execute(() -> {
                try {
                    if (mDestroyed) return;
                    if (!mFile.isFile()) {
                        runOnUiThread(() -> {
                            if (isGone()) return;
                            mProgress.setVisibility(View.GONE);
                            Toast.makeText(this, R.string.kaimux_editor_file_missing, Toast.LENGTH_LONG).show();
                            finish();
                        });
                        return;
                    }
                    if (mFile.length() > 2 * 1024 * 1024) {
                        showLoadError(R.string.kaimux_editor_too_large);
                        return;
                    }
                    byte[] data = readBytes(mFile);
                    for (int i = 0; i < Math.min(data.length, 8192); i++) {
                        if (data[i] == 0) {
                            showLoadError(R.string.kaimux_editor_binary);
                            return;
                        }
                    }
                    String text = new String(data, StandardCharsets.UTF_8);
                    if (text.startsWith("\uFEFF")) text = text.substring(1);
                    String draft = restoredDraft;
                    if (draft == null && restoreFromFile) draft = readDraftFile();
                    String finalText = text;
                    String finalDraft = draft;
                    if (mDestroyed) return;
                    runOnUiThread(() -> {
                        if (isGone()) return;
                        mOriginal = finalText;
                        // Unsaved draft from before rotation/process death wins
                        // over the on-disk text; original stays for dirty check.
                        boolean restored = finalDraft != null && !finalDraft.equals(finalText);
                        mEditor.setText(restored ? finalDraft : finalText);
                        int sel = restored && mRestoredSelection >= 0
                            ? Math.min(mRestoredSelection, mEditor.getText().length()) : 0;
                        mEditor.setSelection(sel);
                        mRestoredDraft = null;
                        mRestoreDraftFromFile = false;
                        if (restoreFromFile && !restored) clearDraftFile();
                        mLoaded = true;
                        mEditor.setEnabled(true);
                        mProgress.setVisibility(View.GONE);
                        updateStatus();
                    });
                } catch (Exception e) {
                    showLoadError(R.string.kaimux_editor_read_failed);
                }
            });
        } catch (RejectedExecutionException e) {
            // Activity is being destroyed.
        }
    }

    private byte[] readBytes(File file) throws Exception {
        try (FileInputStream in = new FileInputStream(file);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
            return out.toByteArray();
        }
    }

    private void showLoadError(int messageRes) {
        runOnUiThread(() -> {
            if (isGone()) return;
            mProgress.setVisibility(View.GONE);
            new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.kaimux_editor_title)
                .setMessage(messageRes)
                .setNeutralButton(R.string.kaimux_music_retry, (dialog, which) -> {
                    if (!isGone()) loadFile();
                })
                .setPositiveButton(R.string.kaimux_ok, (dialog, which) -> finish())
                .show();
        });
    }

    private void updateStatus() {
        String text = currentText();
        int lines = text.isEmpty() ? 1 : text.split("\n", -1).length;
        String size = IdFormat.bytes(
            text.getBytes(StandardCharsets.UTF_8).length);
        mStatusView.setText(getResources().getQuantityString(
            R.plurals.kaimux_editor_status, lines, IdFormat.number(lines), size));
        if (mLoaded)
            mToolbar.setTitle((hasChanges() ? "• " : "") + mFile.getName());
    }

    private boolean hasChanges() {
        return !currentText().equals(mOriginal);
    }

    private static void writeTextAtomic(File target, String text) throws IOException {
        File absolute = target.getAbsoluteFile();
        File parent = absolute.getParentFile();
        if (parent == null) parent = new File(".").getAbsoluteFile();
        if (!parent.exists() && !parent.mkdirs()) {
            throw new IOException("Direktori tidak tersedia: " + parent);
        }
        File temp = File.createTempFile("kaimux-" + absolute.getName() + ".", ".tmp", parent);
        boolean moved = false;
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(text.getBytes(StandardCharsets.UTF_8));
                out.flush();
                out.getFD().sync();
            }
            if (!temp.renameTo(absolute)) {
                throw new IOException("Gagal mengganti file " + absolute.getName());
            }
            moved = true;
        } finally {
            if (!moved) temp.delete();
        }
    }

    private void saveFile(boolean finishAfter) {
        if (!mLoaded) return;
        if (mSaving) {
            mPendingSave = true;
            if (finishAfter) mPendingFinish = true;
            return;
        }
        startSave(currentText(), finishAfter);
    }

    private void startSave(String text, boolean finishAfter) {
        if (!mLoaded || isGone()) return;
        mSaving = true;
        mProgress.setVisibility(View.VISIBLE);
        try {
            mIoExecutor.execute(() -> {
                boolean ok = true;
                try {
                    writeTextAtomic(mFile, text);
                } catch (Exception e) {
                    ok = false;
                }
                boolean finalOk = ok;
                runOnUiThread(() -> {
                    if (isGone()) return;
                    mSaving = false;
                    mProgress.setVisibility(View.GONE);
                    if (!finalOk) {
                        mPendingSave = false;
                        mPendingFinish = false;
                        Toast.makeText(this, R.string.kaimux_editor_save_failed, Toast.LENGTH_LONG).show();
                        return;
                    }
                    mOriginal = text;
                    clearDraftFile();
                    String latest = currentText();
                    boolean newerEdits = !latest.equals(text);
                    boolean wantsFinish = finishAfter || mPendingFinish;
                    boolean wantsAnotherSave = mPendingSave || (wantsFinish && newerEdits);
                    mPendingSave = false;
                    mPendingFinish = false;
                    if (wantsAnotherSave) {
                        // Never finish on a stale snapshot: save the latest text first.
                        startSave(latest, wantsFinish);
                    } else {
                        Toast.makeText(this, R.string.kaimux_editor_saved, Toast.LENGTH_SHORT).show();
                        updateStatus();
                        if (wantsFinish) finish();
                    }
                });
            });
        } catch (RejectedExecutionException e) {
            mSaving = false;
            mProgress.setVisibility(View.GONE);
            Toast.makeText(this, R.string.kaimux_editor_save_failed, Toast.LENGTH_LONG).show();
        }
    }

    private void finishWithCheck() {
        if (!mLoaded || !hasChanges()) {
            finish();
            return;
        }
        new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.kaimux_editor_unsaved_title)
            .setMessage(R.string.kaimux_editor_unsaved_body)
            .setNegativeButton(R.string.kaimux_editor_cancel, null)
            .setNeutralButton(R.string.kaimux_editor_discard, (dialog, which) -> {
                mDiscardDraft = true;
                clearDraftFile();
                finish();
            })
            .setPositiveButton(R.string.kaimux_editor_save, (dialog, which) -> saveFile(true))
            .show();
    }

    @Override
    protected void onPause() {
        super.onPause();
        persistLargeDraft();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (!mLoaded || mDiscardDraft || !hasChanges()) return;
        String text = currentText();
        int selection = mEditor.getSelectionStart();
        if (text.length() <= DRAFT_BUNDLE_LIMIT) {
            outState.putString("draft", text);
            outState.putInt("selection", selection);
            outState.putBoolean("draftFile", false);
            clearDraftFile();
        } else if (writeDraftFile(text)) {
            outState.putInt("selection", selection);
            outState.putBoolean("draftFile", true);
        }
    }

    @Override
    protected void onDestroy() {
        mDestroyed = true;
        mIoExecutor.shutdownNow();
        super.onDestroy();
    }

    @SuppressLint("MissingSuperCall") // intentional: custom back handling
    @Override
    public void onBackPressed() {
        finishWithCheck();
    }
}
