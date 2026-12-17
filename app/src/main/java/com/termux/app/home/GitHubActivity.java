package com.termux.app.home;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.imageview.ShapeableImageView;
import com.termux.R;
import com.termux.shared.activity.media.AppCompatActivityUtils;
import com.termux.shared.theme.NightMode;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

public class GitHubActivity extends AppCompatActivity {

    private ListView mList;
    private ProgressBar mProgress;
    private View mEmpty;
    private TextView mEmptyText;
    private TextView mName;
    private TextView mLogin;
    private TextView mStats;
    private ShapeableImageView mAvatar;
    private EditText mSearch;

    private final List<JSONObject> mAllRepos = new ArrayList<>();
    private final List<JSONObject> mVisibleRepos = new ArrayList<>();
    private RepoAdapter mAdapter;
    private int mLoadGen;
    private boolean mShowingStarred;
    private final android.os.Handler mMain = new android.os.Handler(android.os.Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        com.termux.app.home.Kaimux2026.INSTANCE.applyGlassOverlay(this);
        AppCompatActivityUtils.setNightMode(this, NightMode.getAppNightMode().getName(), true);
        setContentView(R.layout.activity_kaimux_github);
        KaimuxSystemBars.apply(this);

        if (!GitHubAuth.isConnected(this)) {
            startActivity(new Intent(this, GitHubConnectActivity.class));
            finish();
            return;
        }

        ((KaimuxBottomNav) findViewById(R.id.github_bottom_nav)).setActive(R.id.nav_github);

        MaterialToolbar toolbar = findViewById(R.id.github_toolbar);
        toolbar.setNavigationContentDescription(R.string.kaimux_back);
        toolbar.setNavigationOnClickListener(v -> finish());
        toolbar.inflateMenu(R.menu.menu_kaimux_github);
        KaimuxToolbarLabels.apply(toolbar);
        toolbar.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == R.id.action_github_create_repo) {
                showCreateRepoDialog();
                return true;
            }
            if (id == R.id.action_github_refresh) {
                loadRepos();
                return true;
            }
            if (id == R.id.action_github_starred) {
                mShowingStarred = !mShowingStarred;
                item.setTitle(mShowingStarred ? "Semua Repo" : "Repo Berbintang");
                loadRepos();
                return true;
            }
            if (id == R.id.action_github_notifications) {
                showNotificationsDialog();
                return true;
            }
            if (id == R.id.action_github_accounts) {
                showAccountsDialog();
                return true;
            }
            if (id == R.id.action_github_profile) {
                openUrl(GitHubAuth.getHtmlUrl(this));
                return true;
            }
            if (id == R.id.action_github_disconnect) {
                confirmDisconnect();
                return true;
            }
            return false;
        });

        mList = findViewById(R.id.github_list);
        mProgress = findViewById(R.id.github_progress);
        mEmpty = findViewById(R.id.github_empty);
        mEmptyText = findViewById(R.id.github_empty_text);
        mName = findViewById(R.id.github_name);
        mLogin = findViewById(R.id.github_login);
        mStats = findViewById(R.id.github_stats);
        mAvatar = findViewById(R.id.github_avatar);
        mSearch = findViewById(R.id.github_search);

        mAdapter = new RepoAdapter();
        mList.setAdapter(mAdapter);
        mList.setOnItemClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= mVisibleRepos.size()) return;
            JSONObject repo = mVisibleRepos.get(position);
            Intent detail = new Intent(this, GitHubRepoActivity.class);
            detail.putExtra(GitHubRepoActivity.EXTRA_FULL_NAME, repo.optString("full_name"));
            detail.putExtra(GitHubRepoActivity.EXTRA_DEFAULT_BRANCH, repo.optString("default_branch", "main"));
            detail.putExtra(GitHubRepoActivity.EXTRA_DESC, repo.optString("description", ""));
            detail.putExtra(GitHubRepoActivity.EXTRA_HTML_URL, repo.optString("html_url", ""));
            startActivity(detail);
        });
        mList.setOnItemLongClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= mVisibleRepos.size()) return true;
            showRepoActions(mVisibleRepos.get(position));
            return true;
        });

        mSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                filter(s == null ? "" : s.toString());
            }
        });

        if (savedInstanceState != null) {
            String filter = savedInstanceState.getString("filter", "");
            if (!filter.isEmpty()) {
                mSearch.setText(filter);
                mSearch.setSelection(filter.length());
            }
        }
        bindProfile();
        loadRepos();
    }

    @Override
    protected void onSaveInstanceState(android.os.Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString("filter",
            mSearch == null || mSearch.getText() == null ? "" : mSearch.getText().toString());
    }

    @Override
    public void onBackPressed() {
        if (mSearch != null && mSearch.getText() != null
                && mSearch.getText().length() > 0) {
            mSearch.setText("");
        } else {
            super.onBackPressed();
        }
    }

    private void bindProfile() {
        String login = GitHubAuth.getLogin(this);
        mName.setText(GitHubAuth.getName(this));
        mLogin.setText("@" + login);
        int repos = GitHubAuth.getPublicRepos(this);
        int followers = GitHubAuth.getFollowers(this);
        mStats.setText(getString(R.string.kaimux_github_summary,
            getResources().getQuantityString(R.plurals.kaimux_github_repo_count, repos, IdFormat.number(repos)),
            getResources().getQuantityString(R.plurals.kaimux_github_follower_count, followers, IdFormat.number(followers))));

        String avatarUrl = GitHubAuth.getAvatarUrl(this);
        if (!TextUtils.isEmpty(avatarUrl)) loadAvatar(avatarUrl);
    }

    private void loadAvatar(String url) {
        new Thread(() -> {
            HttpURLConnection connection = null;
            try {
                connection = (HttpURLConnection) new URL(url).openConnection();
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(20000);
                connection.setRequestProperty("User-Agent", "Kaimux");
                try (InputStream in = connection.getInputStream()) {
                    Bitmap bitmap = BitmapFactory.decodeStream(in);
                    if (bitmap != null) {
                        runOnUiThread(() -> {
                            mAvatar.setPadding(0, 0, 0, 0);
                            mAvatar.setImageBitmap(bitmap);
                        });
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (connection != null) connection.disconnect();
            }
        }, "kaimux-avatar").start();
    }

    private void loadRepos() {
        final int gen = ++mLoadGen;
        mProgress.setVisibility(View.VISIBLE);
        mProgress.setContentDescription(getString(R.string.kaimux_github_loading));
        mList.setVisibility(View.INVISIBLE);
        showEmpty(getString(R.string.kaimux_github_loading));
        // Anti spinner abadi: copy lambat lalu timeout state.
        mMain.postDelayed(() -> {
            if (gen == mLoadGen && mProgress.getVisibility() == View.VISIBLE)
                showEmpty(getString(R.string.kaimux_github_loading_slow));
        }, 20000L);
        mMain.postDelayed(() -> {
            if (gen == mLoadGen && mProgress.getVisibility() == View.VISIBLE) {
                mLoadGen++;
                mProgress.setVisibility(View.GONE);
                showEmpty(getString(R.string.kaimux_github_loading_timeout));
            }
        }, 40000L);
        GitHubClient.Callback repoCallback = new GitHubClient.Callback() {
            @Override
            public void onSuccess(Object result) {
                if (gen != mLoadGen) return;
                mProgress.setVisibility(View.GONE);
                mEmpty.setVisibility(View.GONE);
                mList.setVisibility(View.VISIBLE);
                mAllRepos.clear();
                if (result instanceof JSONArray) {
                    JSONArray array = (JSONArray) result;
                    for (int i = 0; i < array.length(); i++) {
                        JSONObject repo = array.optJSONObject(i);
                        if (repo != null) mAllRepos.add(repo);
                    }
                }
                filter(mSearch.getText() == null ? "" : mSearch.getText().toString());
            }

            @Override
            public void onError(String message) {
                if (gen != mLoadGen) return;
                mProgress.setVisibility(View.GONE);
                mList.setVisibility(View.INVISIBLE);
                showEmpty(getString(R.string.kaimux_github_load_error, message));
            }
        };
        if (mShowingStarred) {
            GitHubClient.getStarredRepos(GitHubAuth.getToken(this), repoCallback);
        } else {
            GitHubClient.getRepos(GitHubAuth.getToken(this), repoCallback);
        }
    }

    private void filter(String query) {
        String needle = query == null ? "" : query.trim().toLowerCase();
        mVisibleRepos.clear();
        for (JSONObject repo : mAllRepos) {
            if (needle.isEmpty()) {
                mVisibleRepos.add(repo);
                continue;
            }
            String name = repo.optString("name", "").toLowerCase();
            String description = repo.optString("description", "").toLowerCase();
            String language = repo.optString("language", "").toLowerCase();
            if (name.contains(needle) || description.contains(needle) || language.contains(needle))
                mVisibleRepos.add(repo);
        }
        mAdapter.notifyDataSetChanged();

        if (mVisibleRepos.isEmpty()) {
            if (mAllRepos.isEmpty())
                showEmpty(getString(R.string.kaimux_github_no_repos));
            else
                showEmpty(getString(R.string.kaimux_github_no_repos));
        } else {
            mEmpty.setVisibility(View.GONE);
            mList.setVisibility(View.VISIBLE);
        }
    }

    private void showEmpty(String message) {
        mEmpty.setOnClickListener(v -> loadRepos());
        mEmptyText.setText(message);
        mEmpty.setVisibility(View.VISIBLE);
        mList.setVisibility(View.INVISIBLE);
    }

    private void showRepoActions(JSONObject repo) {
        String name = repo.optString("name", "");
        String fullName = repo.optString("full_name", name);
        String cloneUrl = "https://github.com/" + fullName + ".git";
        String[] actions = {
            "Clone di Terminal",
            getString(R.string.kaimux_github_open_browser),
            getString(R.string.kaimux_github_copy_clone),
            getString(R.string.kaimux_github_copy_name)
        };
        new MaterialAlertDialogBuilder(this)
            .setTitle(name)
            .setItems(actions, (dialog, which) -> {
                if (which == 0) {
                    Intent term = new Intent(this, com.termux.app.TermuxActivity.class);
                    term.putExtra(com.termux.app.TermuxActivity.EXTRA_QUICK_COMMAND,
                        "git clone " + cloneUrl);
                    startActivity(term);
                } else if (which == 1) {
                    openUrl(repo.optString("html_url", "https://github.com/" + fullName));
                } else if (which == 2) {
                    copy(cloneUrl);
                } else {
                    copy(fullName);
                }
            })
            .show();
    }

    private void copy(String value) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null)
            clipboard.setPrimaryClip(ClipData.newPlainText("GitHub", value));
        Toast.makeText(this, R.string.kaimux_github_copied, Toast.LENGTH_SHORT).show();
    }

    private void showCreateRepoDialog() {
        android.widget.LinearLayout root = new android.widget.LinearLayout(this);
        root.setOrientation(android.widget.LinearLayout.VERTICAL);
        int pad = (int) (18 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad / 2, pad, 0);

        EditText nameInput = new EditText(this);
        nameInput.setHint("Nama repository (mis. my-project)");
        nameInput.setSingleLine(true);
        root.addView(nameInput);

        EditText descInput = new EditText(this);
        descInput.setHint("Deskripsi (opsional)");
        root.addView(descInput);

        android.widget.CheckBox privBox = new android.widget.CheckBox(this);
        privBox.setText("Private repository");
        root.addView(privBox);

        new MaterialAlertDialogBuilder(this)
            .setTitle("Buat Repository Baru")
            .setView(root)
            .setPositiveButton("Buat", (d, w) -> {
                String name = nameInput.getText().toString().trim();
                if (name.isEmpty()) return;
                GitHubClient.createRepo(GitHubAuth.getToken(this), name,
                    descInput.getText().toString().trim(), privBox.isChecked(), true,
                    new GitHubClient.Callback() {
                        @Override public void onSuccess(Object result) {
                            Toast.makeText(GitHubActivity.this, "Repo dibuat: " + name, Toast.LENGTH_SHORT).show();
                            loadRepos();
                        }
                        @Override public void onError(String message) {
                            Toast.makeText(GitHubActivity.this, message, Toast.LENGTH_LONG).show();
                        }
                    });
            })
            .setNegativeButton(R.string.kaimux_cancel, null)
            .show();
    }

    private void showNotificationsDialog() {
        GitHubClient.getNotifications(GitHubAuth.getToken(this), new GitHubClient.Callback() {
            @Override public void onSuccess(Object result) {
                JSONArray arr = result instanceof JSONArray ? (JSONArray) result : new JSONArray();
                if (arr.length() == 0) {
                    Toast.makeText(GitHubActivity.this, "Tidak ada notifikasi baru", Toast.LENGTH_SHORT).show();
                    return;
                }
                List<String> lines = new ArrayList<>();
                List<String> urls = new ArrayList<>();
                for (int i = 0; i < Math.min(arr.length(), 20); i++) {
                    JSONObject n = arr.optJSONObject(i);
                    if (n == null) continue;
                    String repo = n.optJSONObject("repository") != null
                        ? n.optJSONObject("repository").optString("full_name") : "";
                    String title = n.optJSONObject("subject") != null
                        ? n.optJSONObject("subject").optString("title") : "";
                    lines.add(repo + "\n" + title);
                    urls.add("https://github.com/" + repo);
                }
                new MaterialAlertDialogBuilder(GitHubActivity.this)
                    .setTitle("Notifikasi GitHub")
                    .setItems(lines.toArray(new String[0]), (d, which) -> openUrl(urls.get(which)))
                    .setPositiveButton("Tutup", null)
                    .show();
            }
            @Override public void onError(String message) {
                Toast.makeText(GitHubActivity.this, message, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void showAccountsDialog() {
        List<JSONObject> accounts = GitHubAuth.listAccounts(this);
        String active = GitHubAuth.getLogin(this);
        List<String> labels = new ArrayList<>();
        for (JSONObject acc : accounts) {
            String login = acc.optString("login");
            labels.add("@" + login + (login.equalsIgnoreCase(active) ? " (aktif)" : ""));
        }
        labels.add("+ Tambah Akun Baru");
        new MaterialAlertDialogBuilder(this)
            .setTitle("Akun GitHub")
            .setItems(labels.toArray(new String[0]), (d, which) -> {
                if (which == accounts.size()) {
                    startActivity(new Intent(this, GitHubConnectActivity.class));
                } else {
                    String login = accounts.get(which).optString("login");
                    if (GitHubAuth.switchAccount(this, login)) {
                        bindProfile();
                        loadRepos();
                    }
                }
            })
            .show();
    }

    private void confirmDisconnect() {
        new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.kaimux_github_disconnect)
            .setMessage(R.string.kaimux_github_disconnect_confirm)
            .setNegativeButton(R.string.kaimux_cancel, null)
            .setPositiveButton(R.string.kaimux_github_disconnect, (dialog, which) -> {
                GitHubAuth.disconnect(this);
                Toast.makeText(this, R.string.kaimux_github_disconnected, Toast.LENGTH_SHORT).show();
                finish();
            })
            .show();
    }

    private void openUrl(String url) {
        if (TextUtils.isEmpty(url)) return;
        Uri uri = Uri.parse(url.trim());
        String host = uri.getHost();
        if (!"https".equals(uri.getScheme()) || host == null
                || !(host.equals("github.com") || host.endsWith(".github.com"))) {
            Toast.makeText(this, R.string.kaimux_github_link_invalid, Toast.LENGTH_LONG).show();
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (Exception e) {
            Toast.makeText(this, R.string.kaimux_github_no_browser, Toast.LENGTH_LONG).show();
        }
    }

    private class RepoAdapter extends BaseAdapter {
        private final LayoutInflater mInflater = LayoutInflater.from(GitHubActivity.this);

        @Override public int getCount() { return mVisibleRepos.size(); }
        @Override public Object getItem(int position) { return mVisibleRepos.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View view = convertView;
            if (view == null)
                view = mInflater.inflate(R.layout.item_kaimux_github_repo, parent, false);

            JSONObject repo = mVisibleRepos.get(position);
            TextView name = view.findViewById(R.id.repo_name);
            TextView description = view.findViewById(R.id.repo_description);
            TextView meta = view.findViewById(R.id.repo_meta);
            TextView stars = view.findViewById(R.id.repo_stars);
            TextView privateBadge = view.findViewById(R.id.repo_private);

            name.setText(repo.optString("name", ""));
            privateBadge.setVisibility(repo.optBoolean("private", false) ? View.VISIBLE : View.GONE);

            String summary = repo.optString("description", "");
            if (TextUtils.isEmpty(summary) || "null".equals(summary)) {
                description.setVisibility(View.GONE);
            } else {
                description.setVisibility(View.VISIBLE);
                description.setText(summary);
            }

            int starCount = repo.optInt("stargazers_count", 0);
            stars.setText(getString(R.string.kaimux_github_stars, String.valueOf(IdFormat.number(starCount))));

            String language = repo.optString("language", "");
            if ("null".equals(language)) language = "";
            if (language.isEmpty()) language = "code";
            String updated = IdFormat.dateOnlyIso(repo.optString("updated_at", ""));
            meta.setText(getString(R.string.kaimux_github_meta, language, updated));

            return view;
        }
    }
}
