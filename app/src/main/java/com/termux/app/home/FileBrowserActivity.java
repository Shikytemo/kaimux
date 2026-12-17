package com.termux.app.home;

import android.app.ProgressDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.MimeTypeMap;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.termux.R;
import com.termux.shared.activity.media.AppCompatActivityUtils;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.theme.NightMode;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Minimal file manager for Termux home and shared storage. */
public class FileBrowserActivity extends AppCompatActivity {

    public static final String EXTRA_START_PATH = "com.termux.app.home.EXTRA_START_PATH";

    private static final int ACTION_OPEN = 1;
    private static final int ACTION_EDIT = 2;
    private static final int ACTION_RENAME = 3;
    private static final int ACTION_MOVE = 4;
    private static final int ACTION_DELETE = 5;
    private static final int ACTION_SHARE = 6;
    private static final int ACTION_INFO = 7;
    private static final int ACTION_TERMINAL = 8;

    private MaterialToolbar mToolbar;
    private ListView mList;
    private TextView mPath;
    private TextView mCount;
    private TextView mEmptyText;
    private View mEmpty;
    private View mProgress;
    private int mLoadGen;
    private MaterialButton mNew;
    private MaterialButton mUpload;

    private File mCurrentDir;
    private File mStartDir;
    private final List<File> mFiles = new ArrayList<>();
    private FileAdapter mAdapter;
    private SimpleDateFormat mDate;

    private final ActivityResultLauncher<String[]> mUploadPicker =
        registerForActivityResult(new ActivityResultContracts.OpenMultipleDocuments(), uris -> {
            if (uris == null || uris.isEmpty()) return;
            copyUploads(new ArrayList<>(uris));
        });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        com.termux.app.home.Kaimux2026.INSTANCE.applyGlassOverlay(this);
        AppCompatActivityUtils.setNightMode(this, NightMode.getAppNightMode().getName(), true);
        setContentView(R.layout.activity_kaimux_file_browser);
        KaimuxSystemBars.apply(this);
        ((KaimuxBottomNav) findViewById(R.id.files_bottom_nav)).setActive(R.id.nav_files);

        mToolbar = findViewById(R.id.files_toolbar);
        mList = findViewById(R.id.files_list);
        mPath = findViewById(R.id.files_path);
        mCount = findViewById(R.id.files_count);
        mEmptyText = findViewById(R.id.files_empty_text);
        mEmpty = findViewById(R.id.files_empty);
        mProgress = findViewById(R.id.files_progress);
        mNew = findViewById(R.id.files_new);
        mUpload = findViewById(R.id.files_upload);
        mDate = new SimpleDateFormat("d MMM yyyy, HH.mm", IdFormat.LOCALE);

        mToolbar.setNavigationContentDescription(R.string.kaimux_back);
        mToolbar.setNavigationOnClickListener(v -> onBackPressed());
        mToolbar.inflateMenu(R.menu.menu_kaimux_files);
        KaimuxToolbarLabels.apply(mToolbar);
        mToolbar.setOnMenuItemClickListener(this::onMenuItem);

        mAdapter = new FileAdapter();
        mList.setAdapter(mAdapter);
        mList.setOnItemClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= mFiles.size()) return;
            open(mFiles.get(position));
        });
        mList.setOnItemLongClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= mFiles.size()) return true;
            showActions(mFiles.get(position));
            return true;
        });

        mNew.setOnClickListener(v -> showNewDialog());
        mUpload.setOnClickListener(v -> mUploadPicker.launch(new String[]{"*/*"}));

        String requested = savedInstanceState == null ? null
            : savedInstanceState.getString("current_dir");
        if (requested == null) requested = getIntent().getStringExtra(EXTRA_START_PATH);
        File start = TextUtils.isEmpty(requested) ? null : new File(requested);
        if (start == null || !start.isDirectory())
            start = new File(TermuxConstants.TERMUX_HOME_DIR_PATH);
        if (!start.isDirectory()) start = getFilesDir();

        // Restored session keeps the original start dir so back still
        // walks up to it instead of exiting from a restored subfolder.
        String savedStart = savedInstanceState == null ? null
            : savedInstanceState.getString("start_dir");
        File startDir = TextUtils.isEmpty(savedStart) ? null : new File(savedStart);
        mStartDir = startDir != null && startDir.isDirectory() ? startDir : start;
        loadDir(start);
    }

    private boolean onMenuItem(MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_files_up) {
            File parent = mCurrentDir == null ? null : mCurrentDir.getParentFile();
            if (parent != null) loadDir(parent);
            return true;
        }
        if (id == R.id.action_files_refresh) {
            loadDir(mCurrentDir);
            return true;
        }
        if (id == R.id.action_files_home) {
            File home = new File(TermuxConstants.TERMUX_HOME_DIR_PATH);
            if (home.isDirectory()) loadDir(home);
            else toast(R.string.kaimux_files_error);
            return true;
        }
        if (id == R.id.action_files_downloads) {
            File downloads = Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS);
            if (downloads.isDirectory()) loadDir(downloads);
            else toast(R.string.kaimux_files_error);
            return true;
        }
        if (id == R.id.action_files_storage) {
            File storage = Environment.getExternalStorageDirectory();
            if (storage.isDirectory()) loadDir(storage);
            else toast(R.string.kaimux_files_error);
            return true;
        }
        return false;
    }

    @Override
    protected void onSaveInstanceState(android.os.Bundle outState) {
        super.onSaveInstanceState(outState);
        if (mCurrentDir != null) outState.putString("current_dir", mCurrentDir.getAbsolutePath());
        if (mStartDir != null) outState.putString("start_dir", mStartDir.getAbsolutePath());
    }

    @Override
    public void onBackPressed() {
        File parent = mCurrentDir == null ? null : mCurrentDir.getParentFile();
        if (mCurrentDir != null && parent != null && !mCurrentDir.equals(mStartDir)) {
            loadDir(parent);
        } else {
            super.onBackPressed();
        }
    }

    private void loadDir(File dir) {
        if (dir == null || !dir.isDirectory()) {
            toast(R.string.kaimux_files_error);
            return;
        }
        // Folder besar jangan membekukan UI: list di thread, indikator jujur.
        final int gen = ++mLoadGen;
        if (mProgress != null) {
            mProgress.setVisibility(View.VISIBLE);
            mProgress.setContentDescription(getString(R.string.kaimux_files_loading));
        }
        new Thread(() -> {
            File[] listed;
            try {
                listed = dir.listFiles();
            } catch (Exception e) {
                listed = null;
            }
            final File[] result = listed;
            runOnUiThread(() -> {
                if (gen != mLoadGen || isFinishing()) return;
                if (mProgress != null) mProgress.setVisibility(View.GONE);
                if (result == null) {
                    toast(R.string.kaimux_files_error);
                    return;
                }
                applyDir(dir, result);
            });
        }, "kaimux-files-load").start();
    }

    private void applyDir(File dir, File[] listed) {

        mCurrentDir = dir;
        mFiles.clear();
        mFiles.addAll(Arrays.asList(listed));
        Collections.sort(mFiles, (left, right) -> {
            if (left.isDirectory() != right.isDirectory())
                return left.isDirectory() ? -1 : 1;
            return left.getName().compareToIgnoreCase(right.getName());
        });

        mPath.setText(displayPath(dir));
        long free = mCurrentDir.getFreeSpace();
        long total = mCurrentDir.getTotalSpace();
        mCount.setText(getResources().getQuantityString(
            R.plurals.kaimux_files_count, mFiles.size(), IdFormat.number(mFiles.size())));
        mCount.append(getString(R.string.kaimux_files_free_of,
            IdFormat.bytes(free),
            IdFormat.bytes(total)));
        mAdapter.notifyDataSetChanged();
        mList.setSelection(0);

        mEmptyText.setText(R.string.kaimux_files_empty);
        mEmpty.setVisibility(mFiles.isEmpty() ? View.VISIBLE : View.GONE);
        mList.setVisibility(mFiles.isEmpty() ? View.INVISIBLE : View.VISIBLE);

        MenuItem up = mToolbar.getMenu().findItem(R.id.action_files_up);
        if (up != null) up.setEnabled(dir.getParentFile() != null);
    }

    private String displayPath(File dir) {
        String path = dir.getAbsolutePath();
        String home = TermuxConstants.TERMUX_HOME_DIR_PATH;
        if (path.equals(home)) return "~";
        if (path.startsWith(home + "/")) return "~" + path.substring(home.length());
        return path;
    }

    private void open(File file) {
        if (file.isDirectory()) {
            loadDir(file);
        } else if (isTextFile(file)) {
            openEditor(file);
        } else {
            openWith(file);
        }
    }

    private void openEditor(File file) {
        Intent intent = new Intent(this, TextEditorActivity.class);
        intent.putExtra(TextEditorActivity.EXTRA_FILE_PATH, file.getAbsolutePath());
        startActivity(intent);
    }

    private void openWith(File file) {
        try {
            Uri uri = fileUri(file);
            Intent intent = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, mimeType(file))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(intent, getString(R.string.kaimux_files_open_with)));
        } catch (ActivityNotFoundException e) {
            toast(R.string.kaimux_files_no_app);
        } catch (Exception e) {
            toast(R.string.kaimux_files_error);
        }
    }

    private void showActions(File file) {
        List<String> labels = new ArrayList<>();
        List<Integer> actions = new ArrayList<>();

        if (file.isDirectory()) {
            labels.add(getString(R.string.kaimux_files_open_item));
            actions.add(ACTION_OPEN);
        } else if (isTextFile(file)) {
            labels.add(getString(R.string.kaimux_files_edit));
            actions.add(ACTION_EDIT);
        } else {
            labels.add(getString(R.string.kaimux_files_open_with));
            actions.add(ACTION_OPEN);
        }
        labels.add(getString(R.string.kaimux_files_rename));
        actions.add(ACTION_RENAME);
        labels.add(getString(R.string.kaimux_files_move));
        actions.add(ACTION_MOVE);
        labels.add(getString(R.string.kaimux_files_delete));
        actions.add(ACTION_DELETE);
        if (!file.isDirectory()) {
            labels.add(getString(R.string.kaimux_files_share));
            actions.add(ACTION_SHARE);
        }
        labels.add("Buka di Terminal");
        actions.add(ACTION_TERMINAL);
        labels.add(getString(R.string.kaimux_files_info));
        actions.add(ACTION_INFO);

        new MaterialAlertDialogBuilder(this)
            .setTitle(file.getName())
            .setItems(labels.toArray(new String[0]), (dialog, which) -> {
                int action = actions.get(which);
                if (action == ACTION_OPEN) open(file);
                else if (action == ACTION_EDIT) openEditor(file);
                else if (action == ACTION_RENAME) rename(file);
                else if (action == ACTION_MOVE) move(file);
                else if (action == ACTION_DELETE) delete(file);
                else if (action == ACTION_SHARE) share(file);
                else if (action == ACTION_TERMINAL) openInTerminal(file);
                else if (action == ACTION_INFO) info(file);
            })
            .show();
    }

    private void openInTerminal(File file) {
        File targetDir = file.isDirectory() ? file : file.getParentFile();
        if (targetDir == null) targetDir = mCurrentDir;
        String path = targetDir.getAbsolutePath().replace("'", "'\\''");
        Intent term = new Intent(this, com.termux.app.TermuxActivity.class);
        term.putExtra(com.termux.app.TermuxActivity.EXTRA_QUICK_COMMAND, "cd '" + path + "'");
        startActivity(term);
    }

    private void showNewDialog() {
        String[] options = {
            getString(R.string.kaimux_files_new_folder),
            getString(R.string.kaimux_files_new_file)
        };
        new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.kaimux_files_new)
            .setItems(options, (dialog, which) -> {
                if (which == 0) newFolder();
                else newFile();
            })
            .show();
    }

    private void newFolder() {
        promptInput(R.string.kaimux_files_new_folder, "", R.string.kaimux_files_folder_name,
            false, value -> {
                File target = new File(mCurrentDir, value);
                if (target.exists()) {
                    toast(R.string.kaimux_files_exists);
                } else if (target.mkdirs()) {
                    loadDir(mCurrentDir);
                } else {
                    toast(R.string.kaimux_files_create_failed);
                }
            });
    }

    private void newFile() {
        promptInput(R.string.kaimux_files_new_file, "", R.string.kaimux_files_file_name,
            false, value -> {
                File target = new File(mCurrentDir, value);
                if (target.exists()) {
                    toast(R.string.kaimux_files_exists);
                    return;
                }
                try {
                    if (target.createNewFile()) {
                        loadDir(mCurrentDir);
                        openEditor(target);
                    } else {
                        toast(R.string.kaimux_files_create_failed);
                    }
                } catch (IOException e) {
                    toast(R.string.kaimux_files_create_failed);
                }
            });
    }

    private void rename(File file) {
        promptInput(R.string.kaimux_files_rename, file.getName(), R.string.kaimux_files_file_name,
            false, value -> {
                if (value.equals(file.getName())) return;
                File target = new File(mCurrentDir, value);
                if (target.exists()) {
                    toast(R.string.kaimux_files_exists);
                    return;
                }
                if (!file.renameTo(target)) {
                    toast(R.string.kaimux_files_rename_failed);
                } else {
                    loadDir(mCurrentDir);
                }
            });
    }

    private void move(File file) {
        promptInput(R.string.kaimux_files_move, "", R.string.kaimux_files_move_hint, true, value -> {
            File destination = value.startsWith("/")
                ? new File(value) : new File(mCurrentDir, value);
            if (destination.exists() && !destination.isDirectory()) {
                toast(R.string.kaimux_files_not_directory);
                return;
            }
            if (!destination.exists() && !destination.mkdirs()) {
                toast(R.string.kaimux_files_move_failed);
                return;
            }
            File target = new File(destination, file.getName());
            String sourcePath = file.getAbsolutePath();
            String targetPath = target.getAbsolutePath();
            if (targetPath.startsWith(sourcePath + File.separator)) {
                toast(R.string.kaimux_files_move_into_self);
                return;
            }
            if (target.exists()) {
                toast(R.string.kaimux_files_exists);
                return;
            }
            if (file.renameTo(target)) {
                loadDir(mCurrentDir);
                return;
            }
            try {
                copyRecursive(file, target);
                deleteRecursive(file);
                loadDir(mCurrentDir);
            } catch (Exception e) {
                toast(R.string.kaimux_files_move_failed);
            }
        });
    }

    private void delete(File file) {
        new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.kaimux_files_delete)
            .setMessage(getString(R.string.kaimux_files_delete_confirm, file.getName()))
            .setNegativeButton(R.string.kaimux_cancel, null)
            .setPositiveButton(R.string.kaimux_files_delete, (dialog, which) -> {
                if (deleteRecursive(file)) {
                    toast(R.string.kaimux_files_deleted);
                    loadDir(mCurrentDir);
                } else {
                    toast(R.string.kaimux_files_delete_failed);
                }
            })
            .show();
    }

    private void share(File file) {
        try {
            Uri uri = fileUri(file);
            Intent intent = new Intent(Intent.ACTION_SEND)
                .setType(mimeType(file))
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.setClipData(android.content.ClipData.newRawUri(file.getName(), uri));
            startActivity(Intent.createChooser(intent, getString(R.string.kaimux_files_share)));
        } catch (Exception e) {
            toast(R.string.kaimux_files_error);
        }
    }

    private void info(File file) {
        String size = file.isDirectory() ? getString(R.string.kaimux_files_folder)
            : IdFormat.bytes(file.length());
        String modified = mDate.format(new Date(file.lastModified()));
        String message = getString(R.string.kaimux_files_details,
            file.getAbsolutePath(), size, modified,
            file.canRead() ? getString(R.string.kaimux_yes) : getString(R.string.kaimux_no),
            file.canWrite() ? getString(R.string.kaimux_yes) : getString(R.string.kaimux_no));
        new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.kaimux_files_info)
            .setMessage(message)
            .setPositiveButton(R.string.kaimux_ok, null)
            .show();
    }

    private void copyUploads(List<Uri> uris) {
        if (mCurrentDir == null) return;
        final File destinationDir = mCurrentDir;
        ProgressDialog dialog = ProgressDialog.show(this, null,
            getString(R.string.kaimux_files_uploading), true, false);
        new Thread(() -> {
            int copied = 0;
            String firstError = null;
            for (Uri uri : uris) {
                try {
                    String name = displayName(uri);
                    if (TextUtils.isEmpty(name)) name = "upload-" + System.currentTimeMillis();
                    File target = uniqueFile(destinationDir, name);
                    try (InputStream in = getContentResolver().openInputStream(uri);
                         OutputStream out = new FileOutputStream(target)) {
                        if (in == null) throw new IOException("Tidak bisa membuka sumber");
                        byte[] buffer = new byte[8192];
                        int read;
                        while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
                    }
                    copied++;
                } catch (Exception e) {
                    if (firstError == null)
                        firstError = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                }
            }
            int finalCopied = copied;
            String finalError = firstError;
            runOnUiThread(() -> {
                dialog.dismiss();
                loadDir(destinationDir);
                if (finalCopied > 0)
                    Toast.makeText(this, getResources().getQuantityString(
                            R.plurals.kaimux_files_upload_done, finalCopied, IdFormat.number(finalCopied)),
                        Toast.LENGTH_SHORT).show();
                if (finalError != null)
                    Toast.makeText(this, getString(R.string.kaimux_files_upload_failed, finalError),
                        Toast.LENGTH_LONG).show();
            });
        }, "kaimux-upload").start();
    }

    private String displayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri,
            new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) return cursor.getString(index);
            }
        } catch (Exception ignored) {}
        return uri.getLastPathSegment();
    }

    private File uniqueFile(File dir, String name) {
        File candidate = new File(dir, name);
        if (!candidate.exists()) return candidate;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String extension = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; i < 10000; i++) {
            candidate = new File(dir, base + " (" + i + ")" + extension);
            if (!candidate.exists()) return candidate;
        }
        return new File(dir, base + "-" + System.currentTimeMillis() + extension);
    }

    private void promptInput(int titleRes, String initial, int hintRes, boolean allowPath,
                             ValueCallback callback) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
            | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        input.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);
        input.setText(initial);
        input.setSelection(initial.length());
        input.setHint(hintRes);
        input.setBackgroundResource(com.termux.shared.R.drawable.bg_glass_input);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        input.setTextSize(14);
        input.setMinHeight(dp(48));
        input.setContentDescription(getString(titleRes));

        FrameLayout container = new FrameLayout(this);
        int padding = dp(20);
        container.setPadding(padding, dp(8), padding, 0);
        container.addView(input, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(this)
            .setTitle(titleRes)
            .setView(container)
            .setNegativeButton(R.string.kaimux_cancel, null)
            .setPositiveButton(R.string.kaimux_ok, (d, which) -> {
                String value = input.getText() == null ? "" : input.getText().toString().trim();
                if (TextUtils.isEmpty(value) || (!allowPath && value.contains("/"))
                    || value.equals(".") || value.equals("..")) {
                    toast(R.string.kaimux_files_invalid_name);
                    return;
                }
                callback.onValue(value);
            })
            .create();
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                    .performClick();
                return true;
            }
            return false;
        });
        dialog.setOnShowListener(d -> {
            input.requestFocus();
            android.view.inputmethod.InputMethodManager imm =
                (android.view.inputmethod.InputMethodManager)
                    getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(input,
                android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        });
        dialog.show();
    }

    private interface ValueCallback {
        void onValue(String value);
    }

    private boolean isTextFile(File file) {
        String name = file.getName().toLowerCase(Locale.US);
        String[] extensions = {"txt", "md", "markdown", "json", "xml", "yml", "yaml", "ini",
            "conf", "cfg", "properties", "sh", "bash", "zsh", "fish", "py", "js", "ts", "jsx",
            "tsx", "java", "kt", "c", "h", "cpp", "hpp", "cs", "go", "rs", "rb", "php", "pl",
            "lua", "html", "htm", "css", "scss", "sql", "gradle", "toml", "log", "csv", "tsv",
            "gitignore", "env", "rc", "tex"};
        for (String extension : extensions) {
            if (name.endsWith("." + extension)) return true;
        }
        if (file.length() > 2 * 1024 * 1024) return false;
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] sample = new byte[512];
            int read = in.read(sample);
            if (read <= 0) return true;
            for (int i = 0; i < read; i++) {
                if (sample[i] == 0) return false;
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private Uri fileUri(File file) {
        return FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", file);
    }

    private String mimeType(File file) {
        String name = file.getName();
        int dot = name.lastIndexOf('.');
        if (dot >= 0) {
            String extension = name.substring(dot + 1).toLowerCase(Locale.US);
            String type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
            if (!TextUtils.isEmpty(type)) return type;
        }
        return "*/*";
    }

    private boolean deleteRecursive(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    if (!deleteRecursive(child)) return false;
                }
            }
        }
        return file.delete();
    }

    private void copyRecursive(File source, File target) throws IOException {
        if (source.isDirectory()) {
            if (!target.exists() && !target.mkdirs())
                throw new IOException("Tidak bisa membuat " + target);
            File[] children = source.listFiles();
            if (children != null) {
                for (File child : children)
                    copyRecursive(child, new File(target, child.getName()));
            }
        } else {
            File parent = target.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs())
                throw new IOException("Tidak bisa membuat " + parent);
            try (InputStream in = new FileInputStream(source);
                 OutputStream out = new FileOutputStream(target)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
            }
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void toast(int res) {
        Toast.makeText(this, res, Toast.LENGTH_SHORT).show();
    }

    private class FileAdapter extends BaseAdapter {
        private final LayoutInflater mInflater = LayoutInflater.from(FileBrowserActivity.this);

        @Override public int getCount() { return mFiles.size(); }
        @Override public Object getItem(int position) { return mFiles.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View view = convertView;
            if (view == null)
                view = mInflater.inflate(R.layout.item_kaimux_file, parent, false);

            File file = mFiles.get(position);
            TextView name = view.findViewById(R.id.file_name);
            TextView meta = view.findViewById(R.id.file_meta);
            ImageView icon = view.findViewById(R.id.file_icon);
            ImageView chevron = view.findViewById(R.id.file_chevron);

            name.setText(file.getName());
            boolean directory = file.isDirectory();
            icon.setImageResource(directory ? R.drawable.ic_kaimux_folder : R.drawable.ic_kaimux_file);
            chevron.setVisibility(directory ? View.VISIBLE : View.INVISIBLE);

            if (directory) {
                meta.setText(R.string.kaimux_files_folder);
            } else {
                String size = IdFormat.bytes(file.length());
                String date = mDate.format(new Date(file.lastModified()));
                meta.setText(getString(R.string.kaimux_files_size, size, date));
            }
            return view;
        }
    }
}
