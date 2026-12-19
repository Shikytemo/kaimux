package com.termux.app.activities;

import android.content.Context;
import android.os.Bundle;
import android.os.Environment;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;

import com.termux.R;
import com.termux.shared.activities.ReportActivity;
import com.termux.shared.file.FileUtils;
import com.termux.shared.models.ReportInfo;
import com.termux.app.models.UserAction;
import com.termux.shared.termux.settings.preferences.TermuxAPIAppSharedPreferences;
import com.termux.shared.termux.settings.preferences.TermuxFloatAppSharedPreferences;
import com.termux.shared.termux.settings.preferences.TermuxTaskerAppSharedPreferences;
import com.termux.shared.termux.settings.preferences.TermuxWidgetAppSharedPreferences;
import com.termux.shared.android.AndroidUtils;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.TermuxUtils;
import com.termux.shared.activity.media.AppCompatActivityUtils;
import com.termux.shared.theme.NightMode;

public class SettingsActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        com.termux.app.home.Kaimux2026.INSTANCE.applyGlassOverlay(this);

        AppCompatActivityUtils.setNightMode(this, NightMode.getAppNightMode().getName(), true);

        setContentView(R.layout.activity_settings);
        com.termux.app.home.BlurFocus.enter(this);
        com.termux.app.home.KaimuxSystemBars.apply(this);
        wireStitchSettings();
        wireSetelanExtras();
    }

    private void wireStitchSettings() {
        findViewById(R.id.set_back).setOnClickListener(v -> finish());
        com.termux.app.home.Kaimux2026.INSTANCE.init(this);
        boolean glass = com.termux.app.home.Kaimux2026.INSTANCE.getGlassTheme();
        android.widget.TextView temaDefault = findViewById(R.id.set_tema_default);
        android.widget.TextView temaGlass = findViewById(R.id.set_tema_glass);
        int activeBg = glass ? android.graphics.Color.WHITE : 0xFFB1F2CA;
        android.graphics.drawable.GradientDrawable activePill =
            new android.graphics.drawable.GradientDrawable();
        activePill.setCornerRadius(18 * getResources().getDisplayMetrics().density);
        activePill.setColor(activeBg);
        temaDefault.setBackground(glass ? null : activePill);
        temaDefault.setTextColor(glass ? android.graphics.Color.WHITE : android.graphics.Color.BLACK);
        android.graphics.drawable.GradientDrawable glassPill =
            new android.graphics.drawable.GradientDrawable();
        glassPill.setCornerRadius(18 * getResources().getDisplayMetrics().density);
        glassPill.setColor(android.graphics.Color.WHITE);
        temaGlass.setBackground(glass ? glassPill : null);
        temaGlass.setTextColor(glass ? android.graphics.Color.BLACK : android.graphics.Color.WHITE);
        temaDefault.setOnClickListener(v -> {
            com.termux.app.home.Kaimux2026.INSTANCE.setGlassTheme(this, false);
            recreate();
        });
        temaGlass.setOnClickListener(v -> {
            com.termux.app.home.Kaimux2026.INSTANCE.setGlassTheme(this, true);
            recreate();
        });
        // Wallpaper: same picker + pref as Home, right here in Settings.
        androidx.activity.result.ActivityResultLauncher<String[]> wallpaperPicker =
            registerForActivityResult(
                new androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
                uri -> {
                    if (uri == null) return;
                    try {
                        getContentResolver().takePersistableUriPermission(uri,
                            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    } catch (Exception ignored) {
                    }
                    getSharedPreferences("kaimux_home", MODE_PRIVATE).edit()
                        .putString("wallpaper_uri", uri.toString()).apply();
                    android.widget.Toast.makeText(this,
                        "Wallpaper Home diganti", android.widget.Toast.LENGTH_SHORT).show();
                });
        findViewById(R.id.set_wallpaper).setOnClickListener(v ->
            com.termux.app.home.KaimuxDialogs.builder(this)
                .setTitle("Wallpaper")
                .setItems(new CharSequence[]{"Pilih gambar", "Reset wallpaper"}, (d, w) -> {
                    if (w == 0) {
                        wallpaperPicker.launch(new String[]{"image/*"});
                    } else {
                        getSharedPreferences("kaimux_home", MODE_PRIVATE).edit()
                            .remove("wallpaper_uri").apply();
                        android.widget.Toast.makeText(this,
                            "Wallpaper direset", android.widget.Toast.LENGTH_SHORT).show();
                    }
                }).show());
        // Foto Home: portrait photo + position/size, same prefs Home reads.
        androidx.activity.result.ActivityResultLauncher<String[]> fotoPicker =
            registerForActivityResult(
                new androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
                uri -> {
                    if (uri == null) return;
                    try {
                        getContentResolver().takePersistableUriPermission(uri,
                            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    } catch (Exception ignored) {
                    }
                    getSharedPreferences("kaimux_home", MODE_PRIVATE).edit()
                        .putString("portrait_uri", uri.toString()).apply();
                    updateFotoSub();
                    android.widget.Toast.makeText(this,
                        "Foto Home diganti", android.widget.Toast.LENGTH_SHORT).show();
                });
        updateFotoSub();
        findViewById(R.id.set_foto).setOnClickListener(v ->
            com.termux.app.home.KaimuxDialogs.builder(this)
                .setTitle("Foto Home")
                .setItems(new CharSequence[]{"Setup nama & foto", "Pilih foto", "Atur posisi & ukuran", "Reset foto"}, (d, w) -> {
                    if (w == 0) {
                        android.content.Intent setup = new android.content.Intent(this,
                            com.termux.app.home.OnboardingActivity.class);
                        setup.putExtra(com.termux.app.home.OnboardingActivity.EXTRA_REENTRY, true);
                        startActivity(setup);
                    } else if (w == 1) {
                        fotoPicker.launch(new String[]{"image/*"});
                    } else if (w == 2) {
                        showFotoPositionDialog();
                    } else {
                        getSharedPreferences("kaimux_home", MODE_PRIVATE).edit()
                            .remove("portrait_uri").remove("portrait_scale")
                            .remove("portrait_offset_x").remove("portrait_offset_y").apply();
                        updateFotoSub();
                        android.widget.Toast.makeText(this,
                            "Foto Home direset ke dummy", android.widget.Toast.LENGTH_SHORT).show();
                    }
                }).show());
        // Font terminal: real list, applies the bundled font file.
        String[] fontEntries = getResources().getStringArray(R.array.kaimux_font_entries);
        String[] fontValues = getResources().getStringArray(R.array.kaimux_font_values);
        String storedFont = getSharedPreferences("kaimux_music", MODE_PRIVATE)
            .getString("terminal_font", "system");
        for (int i = 0; i < fontValues.length; i++) {
            if (fontValues[i].equals(storedFont)) {
                ((android.widget.TextView) findViewById(R.id.set_font_sub))
                    .setText(fontEntries[i]);
            }
        }
        findViewById(R.id.set_font).setOnClickListener(v ->
            com.termux.app.home.KaimuxDialogs.builder(this)
                .setTitle("Font terminal")
                .setItems(fontEntries, (d, w) -> {
                    getSharedPreferences("kaimux_music", MODE_PRIVATE).edit()
                        .putString("terminal_font", fontValues[w]).apply();
                    ((android.widget.TextView) findViewById(R.id.set_font_sub))
                        .setText(fontEntries[w]);
                    new Thread(() -> {
                        try {
                            java.io.File target = TermuxConstants.TERMUX_FONT_FILE;
                            if ("system".equals(fontValues[w])) {
                                if (target.exists()) target.delete();
                                return;
                            }
                            java.io.File parent = target.getParentFile();
                            if (parent != null) parent.mkdirs();
                            try (java.io.InputStream in = getAssets()
                                    .open("fonts/" + fontValues[w] + ".ttf");
                                 java.io.OutputStream out =
                                    new java.io.FileOutputStream(target)) {
                                byte[] buffer = new byte[65536];
                                int read;
                                while ((read = in.read(buffer)) != -1) {
                                    out.write(buffer, 0, read);
                                }
                            }
                        } catch (Exception ignored) {
                        }
                    }).start();
                }).show());
        // Ukuran teks: writes the real Termux font-size property.
        findViewById(R.id.set_ukuran).setOnClickListener(v -> {
            String[] sizes = {"10", "12", "14", "16", "18", "20", "24"};
            com.termux.app.home.KaimuxDialogs.builder(this)
                .setTitle("Ukuran teks terminal")
                .setItems(sizes, (d, w) -> {
                    try {
                        java.io.File file = new java.io.File(
                            TermuxConstants.TERMUX_PROPERTIES_PRIMARY_FILE_PATH);
                        java.util.List<String> lines = new java.util.ArrayList<>();
                        if (file.exists()) {
                            lines.addAll(java.nio.file.Files.readAllLines(file.toPath()));
                        }
                        lines.removeIf(l -> l.trim().startsWith("terminal-font-size"));
                        lines.add("terminal-font-size = " + sizes[w]);
                        java.io.File parent = file.getParentFile();
                        if (parent != null) parent.mkdirs();
                        java.nio.file.Files.write(file.toPath(), lines);
                        ((android.widget.TextView) findViewById(R.id.set_ukuran_sub))
                            .setText(sizes[w] + " px");
                        android.widget.Toast.makeText(this,
                            "Ukuran teks " + sizes[w] + " px, buka ulang terminal",
                            android.widget.Toast.LENGTH_SHORT).show();
                    } catch (Exception e) {
                        android.widget.Toast.makeText(this,
                            "Gagal: " + e.getMessage(), android.widget.Toast.LENGTH_LONG).show();
                    }
                }).show();
        });
        // Warna: real night-mode choice, same property the old settings wrote.
        String[] themeEntries = getResources().getStringArray(R.array.kaimux_theme_entries);
        String[] themeValues = getResources().getStringArray(R.array.kaimux_theme_values);
        findViewById(R.id.set_warna).setOnClickListener(v ->
            com.termux.app.home.KaimuxDialogs.builder(this)
                .setTitle("Warna")
                .setItems(themeEntries, (d, w) -> {
                    String mode = themeValues[w];
                    NightMode.setAppNightMode(mode);
                    androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(
                        NightMode.modeOf(mode, NightMode.SYSTEM).getMode());
                    ((android.widget.TextView) findViewById(R.id.set_warna_sub))
                        .setText(themeEntries[w]);
                    recreate();
                }).show());
        android.view.View.OnClickListener openAi = v ->
            startActivity(new android.content.Intent(this,
                com.termux.app.home.AiActivity.class)
                .putExtra(com.termux.app.home.AiActivity.EXTRA_OPEN_PANEL, "profiles"));
        findViewById(R.id.set_provider).setOnClickListener(openAi);
        findViewById(R.id.set_model).setOnClickListener(openAi);
        findViewById(R.id.set_apikey).setOnClickListener(openAi);
        updateAgentRows();
        findViewById(R.id.set_agent_settings).setOnClickListener(v ->
            startActivity(new android.content.Intent(this,
                com.termux.app.home.AgentSettingsActivity.class)));
        findViewById(R.id.set_opencode).setOnClickListener(v ->
            startActivity(new android.content.Intent(this,
                com.termux.app.home.OpenCodeSettingsActivity.class)));
        findViewById(R.id.set_agent_name).setOnClickListener(v -> {
            android.widget.EditText input = new android.widget.EditText(this);
            input.setSingleLine(true);
            input.setHint(com.termux.app.home.AgentSettings.agentName(this));
            if (com.termux.app.home.AgentSettings.hasManualName(this)) {
                input.setText(com.termux.app.home.AgentSettings.agentName(this));
            }
            com.termux.app.home.KaimuxDialogs.builder(this)
                .setTitle("Nama Agent")
                .setMessage("Kosongkan untuk balik ke default <namamu> Agent.")
                .setView(input)
                .setPositiveButton("Simpan", (d, w) -> {
                    com.termux.app.home.AgentSettings.setAgentName(
                        this, input.getText().toString());
                    updateAgentRows();
                    android.widget.Toast.makeText(this, "Tersimpan",
                        android.widget.Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Batal", null)
                .show();
        });
        String login = com.termux.app.home.GitHubAuth.getLogin(this);
        ((android.widget.TextView) findViewById(R.id.set_github_sub)).setText(
            login == null || login.isEmpty() ? "Belum terhubung" : "@" + login + " · Tersinkronisasi");
        findViewById(R.id.set_github).setOnClickListener(v ->
            startActivity(new android.content.Intent(this,
                com.termux.app.home.GitHubActivity.class)));
        ((android.widget.TextView) findViewById(R.id.set_versi_sub)).setText(
            com.termux.app.home.UpdateChecker.installedVersion(this));
        findViewById(R.id.set_cek).setOnClickListener(v ->
            com.termux.app.home.UpdateFlow.checkAndShow(this, false, null));
        findViewById(R.id.set_tentang).setOnClickListener(v ->
            com.termux.app.home.KaimuxDialogs.builder(this)
                .setTitle("Tentang Kaimux")
                .setMessage("Kaimux, fork Termux dengan glass dashboard, musik, GitHub, dan "
                    + com.termux.app.home.AgentSettings.agentName(this) + ".\n\nVersi "
                    + com.termux.app.home.UpdateChecker.installedVersion(this))
                .setPositiveButton("Tutup", null).show());
    }


    private void updateAgentRows() {
        String agentName = com.termux.app.home.AgentSettings.agentName(this);
        ((android.widget.TextView) findViewById(R.id.set_ai_group))
            .setText(agentName.toUpperCase(java.util.Locale.US));
        ((android.widget.TextView) findViewById(R.id.set_agent_name_sub))
            .setText(agentName);
        com.termux.app.home.AiProfile profile =
            com.termux.app.home.AiProviderStore.active(this);
        ((android.widget.TextView) findViewById(R.id.set_provider_sub))
            .setText(com.termux.app.home.AiProfile.displayLabel(profile.name));
        ((android.widget.TextView) findViewById(R.id.set_model_sub))
            .setText(com.termux.app.home.AiProfile.displayLabel(profile.model));
        String key = profile.apiKey == null ? "" : profile.apiKey.trim();
        ((android.widget.TextView) findViewById(R.id.set_apikey_sub)).setText(
            key.isEmpty() ? "belum ada API key"
                : "••••" + key.substring(Math.max(0, key.length() - 4)));
        android.widget.TextView ocSub = findViewById(R.id.set_opencode_sub);
        if (ocSub != null) {
            com.termux.app.home.OpenCodeManager.Status oc =
                com.termux.app.home.OpenCodeManager.getStatus(this);
            if (!oc.abiSupported) {
                ocSub.setText("ABI " + oc.arch + " tidak didukung");
            } else if (oc.isReadyToRun()) {
                ocSub.setText("v" + (oc.version.isEmpty() ? "?" : oc.version) + " · siap dipakai");
            } else if (oc.installed) {
                ocSub.setText("v" + (oc.version.isEmpty() ? "?" : oc.version) + " · perlu glibc runtime");
            } else {
                ocSub.setText("Belum diunduh · ketuk untuk unduh");
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (findViewById(R.id.set_agent_name_sub) != null) updateAgentRows();
    }

    private void updateFotoSub() {
        android.content.SharedPreferences prefs =
            getSharedPreferences("kaimux_home", MODE_PRIVATE);
        String uri = prefs.getString("portrait_uri", null);
        float scale = prefs.getFloat("portrait_scale", 1f);
        ((android.widget.TextView) findViewById(R.id.set_foto_sub)).setText(
            uri == null || uri.isEmpty()
                ? "Belum ada foto · skala " + String.format(java.util.Locale.US, "%.2f", scale)
                : "Foto sendiri · skala " + String.format(java.util.Locale.US, "%.2f", scale));
    }

    private void showFotoPositionDialog() {
        android.content.SharedPreferences prefs =
            getSharedPreferences("kaimux_home", MODE_PRIVATE);
        float density = getResources().getDisplayMetrics().density;
        android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        int pad = (int) (20 * density);
        box.setPadding(pad, pad / 2, pad, 0);

        android.widget.TextView scaleLabel = new android.widget.TextView(this);
        android.widget.SeekBar scaleBar = new android.widget.SeekBar(this);
        scaleBar.setMax(120); // 0.60 .. 1.80 step 0.01
        scaleBar.setProgress(Math.round((prefs.getFloat("portrait_scale", 1f) - 0.6f) * 100));
        android.widget.TextView xLabel = new android.widget.TextView(this);
        android.widget.SeekBar xBar = new android.widget.SeekBar(this);
        xBar.setMax(80); // -40 .. 40 dp
        xBar.setProgress(Math.round(prefs.getFloat("portrait_offset_x", 0f)) + 40);
        android.widget.TextView yLabel = new android.widget.TextView(this);
        android.widget.SeekBar yBar = new android.widget.SeekBar(this);
        yBar.setMax(80);
        yBar.setProgress(Math.round(prefs.getFloat("portrait_offset_y", 0f)) + 40);

        Runnable refreshLabels = () -> {
            scaleLabel.setText("Ukuran: " + String.format(java.util.Locale.US, "%.2fx",
                0.6f + scaleBar.getProgress() / 100f));
            xLabel.setText("Geser horizontal: " + (xBar.getProgress() - 40) + " dp");
            yLabel.setText("Geser vertikal: " + (yBar.getProgress() - 40) + " dp");
        };
        android.widget.SeekBar.OnSeekBarChangeListener listener =
            new android.widget.SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(android.widget.SeekBar bar,
                        int progress, boolean fromUser) {
                    if (!fromUser) return;
                    prefs.edit()
                        .putFloat("portrait_scale", 0.6f + scaleBar.getProgress() / 100f)
                        .putFloat("portrait_offset_x", xBar.getProgress() - 40f)
                        .putFloat("portrait_offset_y", yBar.getProgress() - 40f)
                        .apply();
                    refreshLabels.run();
                    updateFotoSub();
                }
                @Override public void onStartTrackingTouch(android.widget.SeekBar bar) { }
                @Override public void onStopTrackingTouch(android.widget.SeekBar bar) { }
            };
        scaleBar.setOnSeekBarChangeListener(listener);
        xBar.setOnSeekBarChangeListener(listener);
        yBar.setOnSeekBarChangeListener(listener);
        refreshLabels.run();
        box.addView(scaleLabel); box.addView(scaleBar);
        box.addView(xLabel); box.addView(xBar);
        box.addView(yLabel); box.addView(yBar);

        com.termux.app.home.KaimuxDialogs.builder(this)
            .setTitle("Posisi & ukuran foto")
            .setView(box)
            .setPositiveButton("Selesai", null)
            .setNeutralButton("Reset posisi", (d, w) -> {
                prefs.edit().remove("portrait_scale")
                    .remove("portrait_offset_x").remove("portrait_offset_y").apply();
                updateFotoSub();
            })
            .show();
    }

    @Override
    public boolean onSupportNavigateUp() {
        onBackPressed();
        return true;
    }

    public static class RootPreferencesFragment extends PreferenceFragmentCompat {
        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            Context context = getContext();
            if (context == null) return;

            setPreferencesFromResource(R.xml.root_preferences, rootKey);
            // Row icons ship white for dark chrome; tint them to the brand green here.
            for (String key : new String[]{"termux", "about", "kaimux_theme_mode", "kaimux_glass_theme", "kaimux_terminal_font", "kaimux_developer", "kaimux_version"}) {
                Preference preference = findPreference(key);
                if (preference != null && preference.getIcon() != null) {
                    android.graphics.drawable.Drawable icon = preference.getIcon().mutate();
                    android.util.TypedValue value = new android.util.TypedValue();
                    context.getTheme().resolveAttribute(
                        com.google.android.material.R.attr.colorPrimary, value, true);
                    com.termux.app.home.Kaimux2026.INSTANCE.init(context);
                    icon.setTint(com.termux.app.home.Kaimux2026.INSTANCE.getGlassTheme()
                        ? android.graphics.Color.WHITE : value.data);
                    preference.setIcon(icon);
                }
            }

            configureKaimuxPreferences(context);
            androidx.preference.SwitchPreferenceCompat glassPreference =
                findPreference("kaimux_glass_theme");
            if (glassPreference != null) {
                com.termux.app.home.Kaimux2026.INSTANCE.init(context);
                glassPreference.setChecked(
                    com.termux.app.home.Kaimux2026.INSTANCE.getGlassTheme());
                glassPreference.setOnPreferenceChangeListener((preference, newValue) -> {
                    com.termux.app.home.Kaimux2026.INSTANCE.setGlassTheme(
                        context, Boolean.TRUE.equals(newValue));
                    if (getActivity() != null) getActivity().recreate();
                    return true;
                });
            }

            new Thread() {
                @Override
                public void run() {
                    configureTermuxAPIPreference(context);
                    configureTermuxFloatPreference(context);
                    configureTermuxTaskerPreference(context);
                    configureTermuxWidgetPreference(context);
                    configureAboutPreference(context);
                }
            }.start();
        }

        @Override
        public void onViewCreated(@NonNull android.view.View view, Bundle savedInstanceState) {
            super.onViewCreated(view, savedInstanceState);
            // Let the glass panel show through and separate rows with hairlines.
            view.setBackgroundColor(android.graphics.Color.TRANSPARENT);
            androidx.recyclerview.widget.RecyclerView list = getListView();
            if (list != null && getContext() != null) {
                list.setBackgroundColor(android.graphics.Color.TRANSPARENT);
                androidx.recyclerview.widget.DividerItemDecoration divider =
                    new androidx.recyclerview.widget.DividerItemDecoration(
                        getContext(), androidx.recyclerview.widget.DividerItemDecoration.VERTICAL);
                android.graphics.drawable.Drawable dividerDrawable =
                    androidx.core.content.ContextCompat.getDrawable(getContext(), R.drawable.bg_kaimux_divider);
                if (dividerDrawable != null) divider.setDrawable(dividerDrawable);
                list.addItemDecoration(divider);
            }
        }

        private void configureTermuxAPIPreference(@NonNull Context context) {
            Preference termuxAPIPreference = findPreference("termux_api");
            if (termuxAPIPreference != null) {
                TermuxAPIAppSharedPreferences preferences = TermuxAPIAppSharedPreferences.build(context, false);
                // If failed to get app preferences, then likely app is not installed, so do not show its preference
                termuxAPIPreference.setVisible(preferences != null);
            }
        }

        private void configureTermuxFloatPreference(@NonNull Context context) {
            Preference termuxFloatPreference = findPreference("termux_float");
            if (termuxFloatPreference != null) {
                TermuxFloatAppSharedPreferences preferences = TermuxFloatAppSharedPreferences.build(context, false);
                // If failed to get app preferences, then likely app is not installed, so do not show its preference
                termuxFloatPreference.setVisible(preferences != null);
            }
        }

        private void configureTermuxTaskerPreference(@NonNull Context context) {
            Preference termuxTaskerPreference = findPreference("termux_tasker");
            if (termuxTaskerPreference != null) {
                TermuxTaskerAppSharedPreferences preferences = TermuxTaskerAppSharedPreferences.build(context, false);
                // If failed to get app preferences, then likely app is not installed, so do not show its preference
                termuxTaskerPreference.setVisible(preferences != null);
            }
        }

        private void configureTermuxWidgetPreference(@NonNull Context context) {
            Preference termuxWidgetPreference = findPreference("termux_widget");
            if (termuxWidgetPreference != null) {
                TermuxWidgetAppSharedPreferences preferences = TermuxWidgetAppSharedPreferences.build(context, false);
                // If failed to get app preferences, then likely app is not installed, so do not show its preference
                termuxWidgetPreference.setVisible(preferences != null);
            }
        }

        /** Theme mode, developer credit and version rows. */
        private void configureKaimuxPreferences(@NonNull Context context) {
            androidx.preference.ListPreference themePreference =
                findPreference("kaimux_theme_mode");
            if (themePreference != null) {
                // Stale night-mode values (unknown alias from an older build or
                // a hand-edited properties file) resolve to Sistem at startup
                // but stayed in the file forever, and re-picking Sistem was a
                // no-op that never cleaned them. Rewrite the resolved value.
                String resolvedTheme = NightMode.getAppNightMode().getName();
                String rawTheme = readNightModeProperty();
                if (rawTheme != null && !rawTheme.equals(resolvedTheme)) {
                    writeNightModeProperty(resolvedTheme);
                }
                themePreference.setValue(resolvedTheme);
                themePreference.setSummaryProvider(
                    androidx.preference.ListPreference.SimpleSummaryProvider.getInstance());
                themePreference.setOnPreferenceChangeListener((preference, newValue) -> {
                    String mode = String.valueOf(newValue);
                    writeNightModeProperty(mode);
                    NightMode.setAppNightMode(mode);
                    androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(
                        NightMode.modeOf(mode, NightMode.SYSTEM).getMode());
                    if (getActivity() != null) getActivity().recreate();
                    return true;
                });
            }

            androidx.preference.ListPreference fontPreference =
                findPreference("kaimux_terminal_font");
            if (fontPreference != null) {
                // Unknown stored font (removed in a newer build) left the row
                // with a blank summary and no selection. Prune to system.
                String storedFont = context
                    .getSharedPreferences("kaimux_music", Context.MODE_PRIVATE)
                    .getString("terminal_font", "system");
                boolean knownFont = false;
                if (storedFont != null && fontPreference.getEntryValues() != null) {
                    for (CharSequence value : fontPreference.getEntryValues()) {
                        if (storedFont.equals(String.valueOf(value))) knownFont = true;
                    }
                }
                if (!knownFont) {
                    storedFont = "system";
                    context.getSharedPreferences("kaimux_music", Context.MODE_PRIVATE)
                        .edit().putString("terminal_font", storedFont).apply();
                    applyTerminalFont(context, storedFont);
                }
                fontPreference.setValue(storedFont);
                fontPreference.setSummaryProvider(
                    androidx.preference.ListPreference.SimpleSummaryProvider.getInstance());
                fontPreference.setOnPreferenceChangeListener((preference, newValue) -> {
                    String font = String.valueOf(newValue);
                    context.getSharedPreferences("kaimux_music", Context.MODE_PRIVATE)
                        .edit().putString("terminal_font", font).apply();
                    applyTerminalFont(context, font);
                    return true;
                });
            }

            Preference developerPreference = findPreference("kaimux_developer");
            if (developerPreference != null) {
                developerPreference.setOnPreferenceClickListener(preference -> {
                    try {
                        startActivity(new android.content.Intent(
                            android.content.Intent.ACTION_VIEW,
                            android.net.Uri.parse("https://github.com/Shikytemo/kaimux")));
                    } catch (Exception ignored) {
                    }
                    return true;
                });
            }

            Preference versionPreference = findPreference("kaimux_version");
            if (versionPreference != null) {
                try {
                    String version = context.getPackageManager()
                        .getPackageInfo(context.getPackageName(), 0).versionName;
                    versionPreference.setSummary("Kaimux " + version
                        + " · oleh Kaii (Shikytemo)");
                } catch (Exception ignored) {
                }
            }
        }

        /** Copy the chosen bundled Nerd Font to ~/.termux/font.ttf. */
        private void applyTerminalFont(@NonNull Context context, String font) {
            new Thread(() -> {
                try {
                    java.io.File target = TermuxConstants.TERMUX_FONT_FILE;
                    if ("system".equals(font)) {
                        if (target.exists()) target.delete();
                        return;
                    }
                    java.io.File parent = target.getParentFile();
                    if (parent != null) parent.mkdirs();
                    try (java.io.InputStream in = context.getAssets()
                            .open("fonts/" + font + ".ttf");
                         java.io.OutputStream out =
                            new java.io.FileOutputStream(target)) {
                        byte[] buffer = new byte[65536];
                        int read;
                        while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
                    }
                } catch (Exception ignored) {
                }
            }).start();
        }

        /** Raw night-mode value from termux.properties, or null if unset. */
        private String readNightModeProperty() {
            try {
                java.io.File file = new java.io.File(
                    TermuxConstants.TERMUX_PROPERTIES_PRIMARY_FILE_PATH);
                if (!file.exists()) return null;
                for (String line : java.nio.file.Files.readAllLines(file.toPath())) {
                    String trimmed = line.trim();
                    if (trimmed.startsWith("night-mode")) {
                        int eq = trimmed.indexOf('=');
                        return eq >= 0 ? trimmed.substring(eq + 1).trim().toLowerCase()
                            : trimmed;
                    }
                }
            } catch (Exception ignored) {
            }
            return null;
        }

        /** Persist night-mode in termux.properties, where startup reads it. */
        private void writeNightModeProperty(String mode) {
            new Thread(() -> {
                try {
                    java.io.File file = new java.io.File(
                        TermuxConstants.TERMUX_PROPERTIES_PRIMARY_FILE_PATH);
                    java.util.List<String> lines = new java.util.ArrayList<>();
                    boolean replaced = false;
                    if (file.exists()) {
                        for (String line : java.nio.file.Files.readAllLines(file.toPath())) {
                            if (line.trim().startsWith("night-mode")) {
                                if (!replaced) lines.add("night-mode = " + mode);
                                replaced = true;
                            } else {
                                lines.add(line);
                            }
                        }
                    }
                    if (!replaced) lines.add("night-mode = " + mode);
                    java.io.File parent = file.getParentFile();
                    if (parent != null) parent.mkdirs();
                    java.nio.file.Files.write(file.toPath(), lines);
                } catch (Exception ignored) {
                }
            }).start();
        }

        private void configureAboutPreference(@NonNull Context context) {
            Preference aboutPreference = findPreference("about");
            if (aboutPreference != null) {
                aboutPreference.setOnPreferenceClickListener(preference -> {
                    new Thread() {
                        @Override
                        public void run() {
                            String title = "Tentang";

                            StringBuilder aboutString = new StringBuilder();
                            aboutString.append("Kaimux oleh Kaii (Shikytemo)\n")
                                .append("https://github.com/Shikytemo/kaimux\n\n");
                            aboutString.append(TermuxUtils.getAppInfoMarkdownString(context, TermuxUtils.AppInfoMode.TERMUX_AND_PLUGIN_PACKAGES));
                            aboutString.append("\n\n").append(AndroidUtils.getDeviceInfoMarkdownString(context, true));
                            aboutString.append("\n\n").append(TermuxUtils.getImportantLinksMarkdownString(context));

                            String userActionName = UserAction.ABOUT.getName();

                            ReportInfo reportInfo = new ReportInfo(userActionName,
                                TermuxConstants.TERMUX_APP.TERMUX_SETTINGS_ACTIVITY_NAME, title);
                            reportInfo.setReportString(aboutString.toString());
                            reportInfo.setReportSaveFileLabelAndPath(userActionName,
                                Environment.getExternalStorageDirectory() + "/" +
                                    FileUtils.sanitizeFileName(TermuxConstants.TERMUX_APP_NAME + "-" + userActionName + ".log", true, true));

                            ReportActivity.startReportActivity(context, reportInfo);
                        }
                    }.start();

                    return true;
                });
            }
        }

    }


    // Setelan design extras (Kaii 2026-12-18): profile, glass/haptic switches,
    // biometric lock, background session, backup/restore/reset.
    private void wireSetelanExtras() {
        android.content.SharedPreferences settings =
            com.termux.app.home.SettingsExtras.prefs(this);
        // Header version label, real app version.
        String version = "-";
        try {
            version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) {}
        android.widget.TextView osLabel = findViewById(R.id.set_os_label);
        if (osLabel != null) osLabel.setText("KAIMUX OS \u00b7 V" + version);
        // Profile row: real name, GitHub username or home path, Ubah -> Setup.
        android.widget.TextView profileSub = findViewById(R.id.set_profile_sub);
        String profileName = com.termux.app.home.MusicProviders.profileName(this);
        String sub = profileName == null || profileName.isEmpty()
            ? "Belum diatur \u00b7 ketuk Ubah"
            : profileName + " \u00b7 " + com.termux.shared.termux.TermuxConstants.TERMUX_HOME_DIR_PATH;
        if (profileSub != null) profileSub.setText(sub);
        android.view.View profileRow = findViewById(R.id.set_profile);
        if (profileRow != null) profileRow.setOnClickListener(v ->
            startActivity(new android.content.Intent(this,
                com.termux.app.home.OnboardingActivity.class)));
        // Glass switch mirrors Tema Default/Glass.
        android.widget.Switch glassSwitch = findViewById(R.id.set_glass_switch);
        if (glassSwitch != null) {
            glassSwitch.setChecked(
                com.termux.app.home.Kaimux2026.INSTANCE.getGlassTheme());
            glassSwitch.setOnCheckedChangeListener((button, checked) -> {
                com.termux.app.home.Kaimux2026.INSTANCE.setGlassTheme(this, checked);
                recreate();
            });
        }
        // Haptic switch.
        android.widget.Switch hapticSwitch = findViewById(R.id.set_haptic_switch);
        if (hapticSwitch != null) {
            hapticSwitch.setChecked(settings.getBoolean(
                com.termux.app.home.SettingsExtras.KEY_HAPTIC, true));
            hapticSwitch.setOnCheckedChangeListener((button, checked) -> {
                settings.edit().putBoolean(
                    com.termux.app.home.SettingsExtras.KEY_HAPTIC, checked).apply();
                if (checked) button.performHapticFeedback(
                    android.view.HapticFeedbackConstants.KEYBOARD_TAP);
            });
        }
        // Biometric lock: honest capability check.
        android.widget.Switch biometricSwitch = findViewById(R.id.set_biometric_switch);
        android.widget.TextView biometricSub = findViewById(R.id.set_biometric_sub);
        int canAuth = androidx.biometric.BiometricManager.from(this).canAuthenticate(
            androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
                | androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL);
        boolean biometricAvailable =
            canAuth == androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS;
        if (biometricSwitch != null) {
            biometricSwitch.setChecked(biometricAvailable && settings.getBoolean(
                com.termux.app.home.SettingsExtras.KEY_BIOMETRIC, false));
            biometricSwitch.setEnabled(biometricAvailable);
            if (!biometricAvailable && biometricSub != null) {
                biometricSub.setText("Perangkat tidak mendukung / belum ada PIN");
            }
            biometricSwitch.setOnCheckedChangeListener((button, checked) ->
                settings.edit().putBoolean(
                    com.termux.app.home.SettingsExtras.KEY_BIOMETRIC, checked).apply());
        }
        // Background session: foreground service keeps SSH/tunnels alive.
        android.widget.Switch backgroundSwitch = findViewById(R.id.set_background_switch);
        if (backgroundSwitch != null) {
            backgroundSwitch.setChecked(settings.getBoolean(
                com.termux.app.home.SettingsExtras.KEY_BACKGROUND, false));
            backgroundSwitch.setOnCheckedChangeListener((button, checked) -> {
                settings.edit().putBoolean(
                    com.termux.app.home.SettingsExtras.KEY_BACKGROUND, checked).apply();
                try {
                    if (checked) com.termux.app.home.AgentForegroundService.start(this);
                    else com.termux.app.home.AgentForegroundService.stop(this);
                } catch (Exception e) {
                    android.widget.Toast.makeText(this,
                        "Sesi latar gagal: " + e.getMessage(),
                        android.widget.Toast.LENGTH_LONG).show();
                }
            });
        }
        // Backup export (no secrets) via CreateDocument.
        androidx.activity.result.ActivityResultLauncher<String> backupLauncher =
            registerForActivityResult(
                new androidx.activity.result.contract.ActivityResultContracts.CreateDocument(
                    "application/json"),
                uri -> {
                    if (uri == null) return;
                    try {
                        String json = com.termux.app.home.SettingsExtras.exportBackup(this);
                        try (java.io.OutputStream out =
                                 getContentResolver().openOutputStream(uri)) {
                            out.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                        }
                        android.widget.Toast.makeText(this,
                            "Cadangan tersimpan (tanpa secret)",
                            android.widget.Toast.LENGTH_SHORT).show();
                    } catch (Exception e) {
                        android.widget.Toast.makeText(this,
                            "Cadangan gagal: " + e.getMessage(),
                            android.widget.Toast.LENGTH_LONG).show();
                    }
                });
        android.view.View backupRow = findViewById(R.id.set_backup);
        if (backupRow != null) backupRow.setOnClickListener(v ->
            backupLauncher.launch("kaimux-backup.json"));
        // Restore via OpenDocument.
        androidx.activity.result.ActivityResultLauncher<String[]> restoreLauncher =
            registerForActivityResult(
                new androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
                uri -> {
                    if (uri == null) return;
                    try {
                        String json;
                        try (java.io.InputStream in =
                                 getContentResolver().openInputStream(uri)) {
                            json = new String(in.readAllBytes(),
                                java.nio.charset.StandardCharsets.UTF_8);
                        }
                        int applied = com.termux.app.home.SettingsExtras
                            .importBackup(this, json);
                        android.widget.Toast.makeText(this,
                            "Cadangan dipulihkan: " + applied + " nilai",
                            android.widget.Toast.LENGTH_LONG).show();
                        recreate();
                    } catch (Exception e) {
                        android.widget.Toast.makeText(this,
                            "Pulihkan gagal: " + e.getMessage(),
                            android.widget.Toast.LENGTH_LONG).show();
                    }
                });
        android.view.View restoreRow = findViewById(R.id.set_restore);
        if (restoreRow != null) restoreRow.setOnClickListener(v ->
            restoreLauncher.launch(new String[]{"application/json", "*/*"}));
        // Crash/bug reports to Adit (Kaii 2026-12-19): toggle, status, report.
        android.widget.Switch crashAutoSwitch = findViewById(R.id.set_crash_auto_switch);
        if (crashAutoSwitch != null) {
            crashAutoSwitch.setChecked(
                com.termux.app.home.CrashReporter.autoSendEnabled(this));
            crashAutoSwitch.setOnCheckedChangeListener((button, checked) -> {
                com.termux.app.home.CrashReporter.setAutoSendEnabled(this, checked);
                updateCrashStatusSub();
                if (checked) {
                    com.termux.app.home.CrashReporter.flushAsync(this, false,
                        (sent, remaining, url, message) -> updateCrashStatusSub());
                }
            });
        }
        updateCrashStatusSub();
        android.view.View crashStatusRow = findViewById(R.id.set_crash_status);
        if (crashStatusRow != null) crashStatusRow.setOnClickListener(v ->
            com.termux.app.home.CrashReporter.showQueueDialog(this,
                this::updateCrashStatusSub));
        android.view.View laporBugRow = findViewById(R.id.set_lapor_bug);
        if (laporBugRow != null) laporBugRow.setOnClickListener(v ->
            com.termux.app.home.CrashReporter.showBugDialog(this,
                this::updateCrashStatusSub));
        // Reset with glass confirmation.
        android.view.View resetRow = findViewById(R.id.set_reset);
        if (resetRow != null) resetRow.setOnClickListener(v ->
            com.termux.app.home.KaimuxDialogs.builder(this)
                .setTitle("Reset pengaturan awal?")
                .setMessage("Preferensi (tema, nama agent, profil Home) kembali ke awal. "
                    + "File, sesi terminal, host SSH/SFTP, dan kunci tidak dihapus.")
                .setPositiveButton("Reset", (d, w) -> {
                    com.termux.app.home.SettingsExtras.resetSettings(this);
                    android.widget.Toast.makeText(this,
                        "Pengaturan direset ke awal",
                        android.widget.Toast.LENGTH_SHORT).show();
                    recreate();
                })
                .setNegativeButton("Batal", null)
                .show());
    }

    private void updateCrashStatusSub() {
        android.widget.TextView sub = findViewById(R.id.set_crash_status_sub);
        if (sub != null) {
            sub.setText(com.termux.app.home.CrashReporter.statusText(this));
        }
    }
}
