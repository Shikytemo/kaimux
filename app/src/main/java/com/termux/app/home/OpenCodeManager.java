package com.termux.app.home;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.system.Os;

import com.termux.shared.termux.TermuxConstants;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;

/**
 * Manages OpenCode CLI binary download, extraction, runtime wiring,
 * verification, and lifecycle inside Kaimux without bundling the binary
 * in the APK.
 */
public final class OpenCodeManager {

    private static final String PREFS = "kaimux_opencode";
    private static final String KEY_VERSION = "installed_version";
    private static final String KEY_SOURCE = "installed_source";
    private static final String KEY_ARCH = "installed_arch";
    private static final String KEY_INSTALLED_AT = "installed_at";
    private static final String KEY_LAST_CHECK_VER = "last_check_version";
    private static final String KEY_LAST_CHECK_AT = "last_check_at";
    private static final String KEY_CHANNEL = "preferred_channel";
    private static final String KEY_LAST_ERROR = "last_error";

    public static final String CHANNEL_AUTO = "auto";
    public static final String CHANNEL_GITHUB = "github";
    public static final String CHANNEL_NPM = "npm";

    private static final String API_NPM_LATEST = "https://opencode.ai/update/api/latest/cli/npm";
    private static final String API_GITHUB_LATEST = "https://api.github.com/repos/anomalyco/opencode/releases/latest";
    private static final String REPO_SLUG = "anomalyco/opencode";

    private static final long MIN_ARCHIVE_BYTES = 2L * 1024L * 1024L; // 2 MB sanity floor
    private static final int CONNECT_TIMEOUT_MS = 20_000;
    private static final int READ_TIMEOUT_MS = 60_000;
    private static final int MAX_REDIRECTS = 8;

    private OpenCodeManager() {}

    public static final class Status {
        public final boolean installed;
        public final String version;
        public final String source;
        public final long sizeBytes;
        public final long installedAtMs;
        public final String arch;
        public final boolean abiSupported;
        public final boolean hasGlibc;
        public final boolean hasPatchelf;
        public final boolean hasResolvShim;
        public final boolean hasCaBundle;
        public final boolean launcherReady;
        public final boolean prefixLinked;
        public final String binaryPath;
        public final String launcherPath;
        public final String prefixBinPath;
        public final String glibcLoaderPath;
        public final String latestKnownVersion;
        public final String lastError;
        public final String channel;

        Status(boolean installed, String version, String source, long sizeBytes,
               long installedAtMs, String arch, boolean abiSupported,
               boolean hasGlibc, boolean hasPatchelf, boolean hasResolvShim,
               boolean hasCaBundle, boolean launcherReady, boolean prefixLinked,
               String binaryPath, String launcherPath, String prefixBinPath,
               String glibcLoaderPath, String latestKnownVersion, String lastError,
               String channel) {
            this.installed = installed;
            this.version = version;
            this.source = source;
            this.sizeBytes = sizeBytes;
            this.installedAtMs = installedAtMs;
            this.arch = arch;
            this.abiSupported = abiSupported;
            this.hasGlibc = hasGlibc;
            this.hasPatchelf = hasPatchelf;
            this.hasResolvShim = hasResolvShim;
            this.hasCaBundle = hasCaBundle;
            this.launcherReady = launcherReady;
            this.prefixLinked = prefixLinked;
            this.binaryPath = binaryPath;
            this.launcherPath = launcherPath;
            this.prefixBinPath = prefixBinPath;
            this.glibcLoaderPath = glibcLoaderPath;
            this.latestKnownVersion = latestKnownVersion;
            this.lastError = lastError;
            this.channel = channel;
        }

        public boolean isReadyToRun() {
            return installed && abiSupported && hasGlibc && launcherReady;
        }

        public boolean hasUpdate() {
            if (!installed || latestKnownVersion == null || latestKnownVersion.isEmpty()) return false;
            if (version == null || version.isEmpty()) return true;
            return compareVersions(latestKnownVersion, version) > 0;
        }
    }

    public static final class Candidate {
        public final String url;
        public final String source;
        public final String label;
        public final long expectedSize;

        Candidate(String url, String source, String label, long expectedSize) {
            this.url = url;
            this.source = source;
            this.label = label;
            this.expectedSize = expectedSize;
        }
    }

    public static final class ReleaseInfo {
        public final String version;
        public final String arch;
        public final List<Candidate> candidates;

        ReleaseInfo(String version, String arch, List<Candidate> candidates) {
            this.version = version;
            this.arch = arch;
            this.candidates = candidates;
        }
    }

    public static final class Progress {
        public final String phase; // check, download, extract, install, verify, done, error, cancelled
        public final long bytesRead;
        public final long totalBytes;
        public final int percent; // 0..100 or -1 indeterminate
        public final String message;

        public Progress(String phase, long bytesRead, long totalBytes, int percent, String message) {
            this.phase = phase;
            this.bytesRead = bytesRead;
            this.totalBytes = totalBytes;
            this.percent = percent;
            this.message = message;
        }
    }

    public interface ProgressCallback {
        void onProgress(Progress progress);
    }

    public static final class VerifyResult {
        public final boolean ok;
        public final String version;
        public final String output;
        public final int exitCode;

        VerifyResult(boolean ok, String version, String output, int exitCode) {
            this.ok = ok;
            this.version = version;
            this.output = output;
            this.exitCode = exitCode;
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static File baseDir() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".kaimux/opencode");
    }

    public static File binaryFile() {
        return new File(baseDir(), "opencode");
    }

    public static File launcherFile() {
        return new File(baseDir(), "launcher.sh");
    }

    public static File prefixBinFile() {
        return new File(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH, "opencode");
    }

    public static String prefixDir() {
        return TermuxConstants.TERMUX_PREFIX_DIR_PATH;
    }

    public static String detectArch() {
        String[] abis = Build.SUPPORTED_ABIS;
        if (abis != null && abis.length > 0) {
            String primary = abis[0];
            if ("arm64-v8a".equalsIgnoreCase(primary)) return "arm64";
            if ("x86_64".equalsIgnoreCase(primary)) return "x64";
        }
        String osArch = System.getProperty("os.arch", "");
        if (osArch != null) {
            String lower = osArch.toLowerCase(Locale.US);
            if (lower.contains("aarch64") || lower.contains("arm64")) return "arm64";
            if (lower.contains("x86_64") || lower.contains("amd64")) return "x64";
        }
        if (abis != null) {
            for (String abi : abis) {
                if ("arm64-v8a".equalsIgnoreCase(abi)) return "arm64";
                if ("x86_64".equalsIgnoreCase(abi)) return "x64";
            }
        }
        return (abis != null && abis.length > 0) ? abis[0] : "unknown";
    }

    public static boolean isAbiSupported(String arch) {
        return "arm64".equals(arch) || "x64".equals(arch);
    }

    public static File findGlibcLoader(String arch) {
        String pfx = prefixDir();
        if ("arm64".equals(arch)) {
            File[] candidates = {
                new File(pfx, "glibc/lib/ld-linux-aarch64.so.1"),
                new File("/lib/ld-linux-aarch64.so.1")
            };
            for (File f : candidates) if (f.exists() && f.canRead()) return f;
            return candidates[0];
        } else if ("x64".equals(arch)) {
            File[] candidates = {
                new File(pfx, "glibc/lib/ld-linux-x86-64.so.2"),
                new File(pfx, "glibc/lib64/ld-linux-x86-64.so.2"),
                new File("/lib64/ld-linux-x86-64.so.2")
            };
            for (File f : candidates) if (f.exists() && f.canRead()) return f;
            return candidates[0];
        }
        return new File(pfx, "glibc/lib/ld-linux-aarch64.so.1");
    }

    public static File findPatchelf() {
        String pfx = prefixDir();
        File[] candidates = {
            new File(pfx, "glibc/bin/patchelf"),
            new File(pfx, "bin/patchelf")
        };
        for (File f : candidates) if (f.exists() && f.canExecute()) return f;
        return null;
    }

    public static File findResolvShim() {
        File f = new File(prefixDir(), "lib/claude-resolvfix.so");
        return f.exists() ? f : null;
    }

    public static File findCaBundle() {
        File[] candidates = {
            new File(prefixDir(), "etc/tls/cert.pem"),
            new File(prefixDir(), "etc/tls/certs/ca-certificates.crt")
        };
        for (File f : candidates) if (f.exists() && f.canRead()) return f;
        return null;
    }

    public static String getChannel(Context context) {
        String ch = prefs(context).getString(KEY_CHANNEL, CHANNEL_AUTO);
        if (CHANNEL_GITHUB.equals(ch) || CHANNEL_NPM.equals(ch)) return ch;
        return CHANNEL_AUTO;
    }

    public static void setChannel(Context context, String channel) {
        String val = CHANNEL_GITHUB.equals(channel) || CHANNEL_NPM.equals(channel)
            ? channel : CHANNEL_AUTO;
        prefs(context).edit().putString(KEY_CHANNEL, val).apply();
    }

    public static String installRuntimeCommand() {
        return "pkg update -y && pkg install -y glibc-repo && pkg install -y glibc-runner patchelf";
    }

    public static String launchCommand() {
        File prefixLink = prefixBinFile();
        if (prefixLink.exists() && prefixLink.canExecute()) {
            return "opencode";
        }
        return "'" + launcherFile().getAbsolutePath() + "'";
    }

    public static Status getStatus(Context context) {
        SharedPreferences sp = prefs(context);
        String arch = detectArch();
        boolean supported = isAbiSupported(arch);
        File bin = binaryFile();
        File launcher = launcherFile();
        File prefixLink = prefixBinFile();
        File gld = findGlibcLoader(arch);
        File pe = findPatchelf();
        File shim = findResolvShim();
        File ca = findCaBundle();

        boolean installed = bin.isFile() && bin.length() > MIN_ARCHIVE_BYTES;
        boolean launcherReady = launcher.isFile() && launcher.canExecute();
        boolean prefixLinked = false;
        try {
            if (prefixLink.exists()) {
                String canon = prefixLink.getCanonicalPath();
                prefixLinked = canon.equals(launcher.getCanonicalPath()) || prefixLink.canExecute();
            }
        } catch (Exception ignored) {
            prefixLinked = prefixLink.exists();
        }

        return new Status(
            installed,
            sp.getString(KEY_VERSION, ""),
            sp.getString(KEY_SOURCE, ""),
            installed ? bin.length() : 0L,
            sp.getLong(KEY_INSTALLED_AT, 0L),
            arch,
            supported,
            gld.exists() && gld.canRead(),
            pe != null,
            shim != null,
            ca != null,
            launcherReady,
            prefixLinked,
            bin.getAbsolutePath(),
            launcher.getAbsolutePath(),
            prefixLink.getAbsolutePath(),
            gld.getAbsolutePath(),
            sp.getString(KEY_LAST_CHECK_VER, ""),
            sp.getString(KEY_LAST_ERROR, ""),
            getChannel(context)
        );
    }

    /** Fetches latest OpenCode release info and ordered download candidates. */
    public static ReleaseInfo fetchLatestRelease(Context context, String preferredChannel) throws Exception {
        String arch = detectArch();
        if (!isAbiSupported(arch)) {
            throw new IOException("Arsitektur perangkat (" + arch + ") belum didukung oleh binary resmi OpenCode. Diperlukan arm64-v8a atau x86_64.");
        }

        String channel = (preferredChannel == null || preferredChannel.isEmpty())
            ? getChannel(context) : preferredChannel;

        String npmVersion = "";
        String ghVersion = "";
        List<Candidate> ghCandidates = new ArrayList<>();
        List<Candidate> npmCandidates = new ArrayList<>();
        List<String> errors = new ArrayList<>();

        // 1) Try GitHub Releases API (gives exact asset URLs + file sizes)
        try {
            String json = httpGetText(API_GITHUB_LATEST, "application/vnd.github+json");
            JSONObject obj = new JSONObject(json);
            String tag = obj.optString("tag_name", "").trim();
            ghVersion = normalizeVersion(tag);
            JSONArray assets = obj.optJSONArray("assets");
            if (assets != null) {
                String wantedPrimary = "opencode-linux-" + arch + ".tar.gz";
                String wantedBaseline = "x64".equals(arch) ? "opencode-linux-x64-baseline.tar.gz" : "";
                String wantedMusl = "opencode-linux-" + arch + "-musl.tar.gz";

                Candidate primary = null;
                Candidate baseline = null;
                Candidate musl = null;
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.getJSONObject(i);
                    String name = a.optString("name", "");
                    String url = a.optString("browser_download_url", "");
                    long size = a.optLong("size", -1L);
                    if (url.isEmpty()) continue;
                    if (name.equals(wantedPrimary)) {
                        primary = new Candidate(url, "github_glibc", "GitHub (" + name + ")", size);
                    } else if (!wantedBaseline.isEmpty() && name.equals(wantedBaseline)) {
                        baseline = new Candidate(url, "github_baseline", "GitHub (" + name + ")", size);
                    } else if (name.equals(wantedMusl)) {
                        musl = new Candidate(url, "github_musl", "GitHub (" + name + ")", size);
                    }
                }
                if (primary != null) ghCandidates.add(primary);
                if (baseline != null) ghCandidates.add(baseline);
                if (musl != null) ghCandidates.add(musl);
            }
        } catch (Exception e) {
            errors.add("GitHub: " + e.getMessage());
        }

        // 2) Try OpenCode v2 channel API (npm tarball)
        try {
            String json = httpGetText(API_NPM_LATEST, "application/json");
            JSONObject obj = new JSONObject(json);
            npmVersion = normalizeVersion(obj.optString("version", ""));
            if (!npmVersion.isEmpty()) {
                npmCandidates.add(new Candidate(
                    "https://registry.npmjs.org/@opencode/cli-linux-" + arch + "/-/cli-linux-" + arch + "-" + npmVersion + ".tgz",
                    "npm_v2",
                    "npm (@opencode/cli-linux-" + arch + "@" + npmVersion + ")",
                    -1L
                ));
                npmCandidates.add(new Candidate(
                    "https://registry.npmjs.org/@opencode-ai/cli-linux-" + arch + "/-/cli-linux-" + arch + "-" + npmVersion + ".tgz",
                    "npm_v2_legacy",
                    "npm (@opencode-ai/cli-linux-" + arch + "@" + npmVersion + ")",
                    -1L
                ));
            }
        } catch (Exception e) {
            errors.add("npm API: " + e.getMessage());
        }

        List<Candidate> ordered = new ArrayList<>();
        String bestVersion;
        if (CHANNEL_NPM.equals(channel)) {
            ordered.addAll(npmCandidates);
            ordered.addAll(ghCandidates);
            bestVersion = !npmVersion.isEmpty() ? npmVersion : ghVersion;
        } else {
            // AUTO and GITHUB prefer GitHub releases because they provide exact Content-Length & checksums.
            ordered.addAll(ghCandidates);
            ordered.addAll(npmCandidates);
            bestVersion = !ghVersion.isEmpty() ? ghVersion : npmVersion;
        }

        // If GitHub API rate-limited but npm version is known, synthesize GitHub release URL as fallback.
        if (ghCandidates.isEmpty() && !bestVersion.isEmpty()) {
            String name = "opencode-linux-" + arch + ".tar.gz";
            ordered.add(new Candidate(
                "https://github.com/" + REPO_SLUG + "/releases/download/v" + bestVersion + "/" + name,
                "github_direct",
                "GitHub (v" + bestVersion + " " + name + ")",
                -1L
            ));
        }

        if (ordered.isEmpty()) {
            throw new IOException("Tidak menemukan paket OpenCode terbaru. "
                + android.text.TextUtils.join(" · ", errors));
        }

        prefs(context).edit()
            .putString(KEY_LAST_CHECK_VER, bestVersion)
            .putLong(KEY_LAST_CHECK_AT, System.currentTimeMillis())
            .apply();

        return new ReleaseInfo(bestVersion, arch, ordered);
    }

    /** Downloads, extracts, wires launcher, optionally patches ELF, and verifies the binary. */
    public static Status downloadAndInstall(
            Context context,
            String preferredChannel,
            AtomicBoolean cancelled,
            ProgressCallback callback) throws Exception {

        emit(callback, "check", 0, -1, -1, "Mengecek versi terbaru OpenCode...");
        checkCancelled(cancelled);

        ReleaseInfo release;
        try {
            release = fetchLatestRelease(context, preferredChannel);
        } catch (Exception e) {
            saveError(context, e.getMessage());
            throw e;
        }

        File cacheDir = new File(context.getCacheDir(), "opencode_dl");
        if (!cacheDir.exists() && !cacheDir.mkdirs()) {
            throw new IOException("Gagal membuat folder cache unduhan: " + cacheDir.getAbsolutePath());
        }
        File archivePart = new File(cacheDir, "opencode.tar.gz.part");
        File archiveFile = new File(cacheDir, "opencode.tar.gz");

        Candidate used = null;
        Exception lastErr = null;
        for (Candidate candidate : release.candidates) {
            checkCancelled(cancelled);
            try {
                emit(callback, "download", 0, candidate.expectedSize, 0,
                    "Mengunduh dari " + candidate.label + "...");
                downloadFile(candidate.url, archivePart, candidate.expectedSize, cancelled, callback);
                if (archivePart.length() < MIN_ARCHIVE_BYTES) {
                    throw new IOException("Ukuran file tidak wajar (" + formatBytes(archivePart.length()) + ")");
                }
                if (archiveFile.exists()) archiveFile.delete();
                if (!archivePart.renameTo(archiveFile)) {
                    throw new IOException("Gagal memindahkan arsip unduhan.");
                }
                used = candidate;
                break;
            } catch (InterruptedException ie) {
                cleanupQuietly(archivePart);
                throw ie;
            } catch (Exception e) {
                lastErr = e;
                cleanupQuietly(archivePart);
                emit(callback, "download", 0, -1, -1,
                    "Sumber gagal (" + e.getMessage() + "), mencoba fallback...");
            }
        }

        if (used == null) {
            String msg = lastErr != null ? lastErr.getMessage() : "Semua sumber unduhan gagal.";
            saveError(context, msg);
            throw new IOException(msg);
        }

        checkCancelled(cancelled);
        File dir = baseDir();
        if (!dir.exists() && !dir.mkdirs()) {
            cleanupQuietly(archiveFile);
            throw new IOException("Gagal membuat folder instalasi: " + dir.getAbsolutePath());
        }

        File extractedTmp = new File(dir, "opencode.new");
        File finalBin = binaryFile();
        try {
            emit(callback, "extract", 0, -1, -1, "Mengekstrak binary opencode...");
            extractOpenCodeBinary(archiveFile, extractedTmp, cancelled, callback);
            if (!extractedTmp.exists() || extractedTmp.length() < MIN_ARCHIVE_BYTES) {
                throw new IOException("Binary opencode tidak ditemukan atau rusak di dalam arsip.");
            }
            makeExecutable(extractedTmp);

            if (finalBin.exists() && !finalBin.delete()) {
                // On some Android FS, replacing an executable directly fails unless renamed away.
                File old = new File(dir, "opencode.old");
                old.delete();
                finalBin.renameTo(old);
            }
            if (!extractedTmp.renameTo(finalBin)) {
                throw new IOException("Gagal memasang binary ke " + finalBin.getAbsolutePath());
            }
            makeExecutable(finalBin);
        } finally {
            cleanupQuietly(archiveFile);
            cleanupQuietly(extractedTmp);
            File old = new File(dir, "opencode.old");
            if (old.exists()) cleanupQuietly(old);
        }

        emit(callback, "install", 0, -1, -1, "Menyiapkan launcher & symlink Kaimux...");
        ensureLauncherAndLink(release.arch);

        // Patch ELF interpreter in-place when patchelf + glibc are present.
        File pe = findPatchelf();
        File gld = findGlibcLoader(release.arch);
        if (pe != null && gld.exists()) {
            tryPatchElf(pe, gld, finalBin);
        }

        String verifiedVersion = release.version;
        if (gld.exists()) {
            emit(callback, "verify", 0, -1, -1, "Memverifikasi binary (opencode --version)...");
            VerifyResult vr = verifyBinary(context);
            if (vr.ok && !vr.version.isEmpty()) {
                verifiedVersion = vr.version;
            }
        }

        prefs(context).edit()
            .putString(KEY_VERSION, verifiedVersion)
            .putString(KEY_SOURCE, used.source)
            .putString(KEY_ARCH, release.arch)
            .putLong(KEY_INSTALLED_AT, System.currentTimeMillis())
            .remove(KEY_LAST_ERROR)
            .apply();

        Status st = getStatus(context);
        String doneMsg = st.hasGlibc
            ? "OpenCode v" + (verifiedVersion.isEmpty() ? "?" : verifiedVersion) + " siap dipakai!"
            : "Binary terunduh. Pasang glibc runtime agar bisa dijalankan.";
        emit(callback, "done", st.sizeBytes, st.sizeBytes, 100, doneMsg);
        return st;
    }

    /** Re-writes launcher.sh and $PREFIX/bin/opencode symlink without re-downloading. */
    public static void ensureLauncherAndLink(String arch) throws IOException {
        File dir = baseDir();
        if (!dir.exists()) dir.mkdirs();
        File launcher = launcherFile();
        File bin = binaryFile();
        String pfx = prefixDir();
        String loaderName = "x64".equals(arch) ? "ld-linux-x86-64.so.2" : "ld-linux-aarch64.so.1";

        String script = "#!/system/bin/sh\n"
            + "# Kaimux native OpenCode launcher\n"
            + "PREFIX=\"" + pfx + "\"\n"
            + "BIN=\"" + bin.getAbsolutePath() + "\"\n"
            + "if [ ! -f \"$BIN\" ]; then\n"
            + "  echo \"[opencode] Binary belum diunduh. Buka Pengaturan -> OpenCode di Kaimux.\" >&2\n"
            + "  exit 127\n"
            + "fi\n"
            + "GLD=\"\"\n"
            + "for cand in \"$PREFIX/glibc/lib/" + loaderName + "\" \"$PREFIX/glibc/lib64/" + loaderName + "\" \"/lib64/" + loaderName + "\" \"/lib/" + loaderName + "\"; do\n"
            + "  if [ -r \"$cand\" ]; then GLD=\"$cand\"; break; fi\n"
            + "done\n"
            + "if [ -z \"$GLD\" ]; then\n"
            + "  echo \"[opencode] Runtime glibc belum terpasang (butuh " + loaderName + ").\" >&2\n"
            + "  echo \"[opencode] Jalankan: " + installRuntimeCommand() + "\" >&2\n"
            + "  exit 126\n"
            + "fi\n"
            + "LIB_DIR=\"$(dirname \"$GLD\")\"\n"
            + "SHIM=\"$PREFIX/lib/claude-resolvfix.so\"\n"
            + "CA=\"$PREFIX/etc/tls/cert.pem\"\n"
            + "if [ ! -r \"$CA\" ] && [ -r \"$PREFIX/etc/tls/certs/ca-certificates.crt\" ]; then\n"
            + "  CA=\"$PREFIX/etc/tls/certs/ca-certificates.crt\"\n"
            + "fi\n"
            + "PE=\"\"\n"
            + "if [ -x \"$PREFIX/glibc/bin/patchelf\" ]; then PE=\"$PREFIX/glibc/bin/patchelf\";\n"
            + "elif [ -x \"$PREFIX/bin/patchelf\" ]; then PE=\"$PREFIX/bin/patchelf\"; fi\n"
            + "if [ -n \"$PE\" ]; then\n"
            + "  CUR_INTERP=\"$(LD_PRELOAD= \"$PE\" --print-interpreter \"$BIN\" 2>/dev/null || true)\"\n"
            + "  if [ \"$CUR_INTERP\" != \"$GLD\" ]; then\n"
            + "    LD_PRELOAD= \"$PE\" --set-interpreter \"$GLD\" \"$BIN\" 2>/dev/null || true\n"
            + "  fi\n"
            + "fi\n"
            + "export LD_LIBRARY_PATH=\"$LIB_DIR${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}\"\n"
            + "if [ -r \"$SHIM\" ]; then export LD_PRELOAD=\"$SHIM\"; fi\n"
            + "if [ -r \"$CA\" ]; then export SSL_CERT_FILE=\"$CA\"; fi\n"
            + "if [ -n \"$PE\" ] && [ \"$(LD_PRELOAD= \"$PE\" --print-interpreter \"$BIN\" 2>/dev/null || true)\" = \"$GLD\" ]; then\n"
            + "  exec \"$BIN\" \"$@\"\n"
            + "fi\n"
            + "exec \"$GLD\" --library-path \"$LIB_DIR\" \"$BIN\" \"$@\"\n";

        try (FileOutputStream fos = new FileOutputStream(launcher)) {
            fos.write(script.getBytes(StandardCharsets.UTF_8));
        }
        makeExecutable(launcher);

        // Link into $PREFIX/bin/opencode so typing `opencode` in Terminal works directly.
        File prefixBinDir = new File(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH);
        if (prefixBinDir.isDirectory() && prefixBinDir.canWrite()) {
            File link = prefixBinFile();
            try {
                if (link.exists()) link.delete();
                Os.symlink(launcher.getAbsolutePath(), link.getAbsolutePath());
            } catch (Throwable t) {
                // Fallback: copy a tiny exec shim if symlink isn't permitted
                try (FileOutputStream fos = new FileOutputStream(link)) {
                    fos.write(("#!/system/bin/sh\nexec \"" + launcher.getAbsolutePath() + "\" \"$@\"\n")
                        .getBytes(StandardCharsets.UTF_8));
                }
                makeExecutable(link);
            }
        }
    }

    /** Executes `opencode --version` via our launcher to verify end-to-end health. */
    public static VerifyResult verifyBinary(Context context) {
        File bin = binaryFile();
        if (!bin.isFile()) {
            return new VerifyResult(false, "", "Binary belum terpasang.", -1);
        }
        String arch = detectArch();
        File gld = findGlibcLoader(arch);
        if (!gld.exists()) {
            return new VerifyResult(false, "",
                "Runtime glibc belum terpasang (" + gld.getName() + " tidak ditemukan).", 126);
        }
        try {
            ensureLauncherAndLink(arch);
            File launcher = launcherFile();
            String shell = new File(prefixDir(), "bin/sh").exists()
                ? new File(prefixDir(), "bin/sh").getAbsolutePath()
                : "/system/bin/sh";
            ProcessBuilder pb = new ProcessBuilder(shell, launcher.getAbsolutePath(), "--version");
            pb.redirectErrorStream(true);
            pb.directory(new File(TermuxConstants.TERMUX_HOME_DIR_PATH));
            pb.environment().put("HOME", TermuxConstants.TERMUX_HOME_DIR_PATH);
            pb.environment().put("PREFIX", prefixDir());
            pb.environment().put("PATH", prefixDir() + "/bin:/system/bin");
            Process proc = pb.start();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            Thread reader = new Thread(() -> {
                try (InputStream is = proc.getInputStream()) {
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = is.read(buf)) != -1 && out.size() < 32_768) {
                        out.write(buf, 0, n);
                    }
                } catch (IOException ignored) {}
            });
            reader.start();
            boolean finished = proc.waitFor(15, TimeUnit.SECONDS);
            if (!finished) {
                proc.destroyForcibly();
                return new VerifyResult(false, "", "Timeout menjalankan opencode --version (>15 dtk).", -2);
            }
            reader.join(1500);
            String text = out.toString(StandardCharsets.UTF_8.name()).trim();
            int code = proc.exitValue();
            String ver = normalizeVersion(text);
            if (code == 0 && !ver.isEmpty()) {
                prefs(context).edit()
                    .putString(KEY_VERSION, ver)
                    .remove(KEY_LAST_ERROR)
                    .apply();
                return new VerifyResult(true, ver, text, code);
            }
            String errMsg = text.isEmpty() ? ("Exit code " + code) : text;
            saveError(context, errMsg);
            return new VerifyResult(false, ver, errMsg, code);
        } catch (Exception e) {
            saveError(context, e.getMessage());
            return new VerifyResult(false, "", e.getMessage() != null ? e.getMessage() : "Gagal menjalankan opencode", -1);
        }
    }

    /** Removes downloaded binary, launcher, and symlink created by Kaimux. */
    public static boolean deleteBinary(Context context) {
        boolean ok = true;
        File bin = binaryFile();
        File launcher = launcherFile();
        File link = prefixBinFile();
        if (bin.exists()) ok &= bin.delete();
        if (launcher.exists()) ok &= launcher.delete();
        try {
            if (link.exists()) {
                String target = link.getCanonicalPath();
                if (target.contains(".kaimux/opencode")) {
                    link.delete();
                }
            }
        } catch (Exception ignored) {
            // Leave foreign symlink intact.
        }
        prefs(context).edit()
            .remove(KEY_VERSION)
            .remove(KEY_SOURCE)
            .remove(KEY_ARCH)
            .remove(KEY_INSTALLED_AT)
            .remove(KEY_LAST_ERROR)
            .apply();
        return ok;
    }

    private static void tryPatchElf(File patchelf, File glibcLoader, File binary) {
        try {
            ProcessBuilder pb = new ProcessBuilder(
                patchelf.getAbsolutePath(),
                "--set-interpreter", glibcLoader.getAbsolutePath(),
                binary.getAbsolutePath()
            );
            pb.environment().remove("LD_PRELOAD");
            pb.redirectErrorStream(true);
            Process p = pb.start();
            p.waitFor(10, TimeUnit.SECONDS);
        } catch (Exception ignored) {
            // Launcher falls back to invoking ld-linux directly.
        }
    }

    private static void downloadFile(
            String urlStr,
            File dest,
            long hintTotal,
            AtomicBoolean cancelled,
            ProgressCallback callback) throws Exception {

        HttpURLConnection conn = openFollowingRedirects(urlStr, "application/octet-stream");
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code + " dari " + conn.getURL().getHost());
            }
            long total = conn.getContentLengthLong();
            if (total <= 0) total = hintTotal;

            try (InputStream in = new BufferedInputStream(conn.getInputStream(), 65_536);
                 OutputStream out = new BufferedOutputStream(new FileOutputStream(dest), 65_536)) {
                byte[] buf = new byte[65_536];
                long readTotal = 0;
                long lastUiMs = 0;
                int n;
                while ((n = in.read(buf)) != -1) {
                    checkCancelled(cancelled);
                    out.write(buf, 0, n);
                    readTotal += n;
                    long now = System.currentTimeMillis();
                    if (now - lastUiMs >= 120 || (total > 0 && readTotal >= total)) {
                        lastUiMs = now;
                        int pct = total > 0 ? (int) Math.min(100, (readTotal * 100L) / total) : -1;
                        String msg = total > 0
                            ? formatBytes(readTotal) + " / " + formatBytes(total)
                            : formatBytes(readTotal);
                        emit(callback, "download", readTotal, total, pct, msg);
                    }
                }
                out.flush();
            }
        } finally {
            conn.disconnect();
        }
    }

    /** Pure-Java POSIX TAR + GZIP extractor that pulls out only the `opencode` executable. */
    private static void extractOpenCodeBinary(
            File tarGz,
            File dest,
            AtomicBoolean cancelled,
            ProgressCallback callback) throws Exception {

        try (FileInputStream fis = new FileInputStream(tarGz);
             BufferedInputStream bis = new BufferedInputStream(fis, 65_536);
             GZIPInputStream gzis = new GZIPInputStream(bis, 65_536)) {

            byte[] header = new byte[512];
            String pendingLongName = null;
            boolean found = false;

            while (true) {
                checkCancelled(cancelled);
                int read = readFully(gzis, header, 0, 512);
                if (read < 512) break;
                if (isAllZero(header)) break;

                String name = readTarString(header, 0, 100);
                String prefix = readTarString(header, 345, 155);
                if (pendingLongName != null) {
                    name = pendingLongName;
                    pendingLongName = null;
                } else if (!prefix.isEmpty()) {
                    name = prefix + "/" + name;
                }
                long size = parseOctal(header, 124, 12);
                byte typeFlag = header[156];

                if (typeFlag == 'L') {
                    // GNU LongName entry
                    byte[] nameBuf = new byte[(int) Math.max(0, size)];
                    if (size > 0) readFully(gzis, nameBuf, 0, nameBuf.length);
                    skipPadding(gzis, size);
                    int end = nameBuf.length;
                    while (end > 0 && nameBuf[end - 1] == 0) end--;
                    pendingLongName = new String(nameBuf, 0, end, StandardCharsets.UTF_8);
                    continue;
                }

                boolean isRegularFile = (typeFlag == 0 || typeFlag == '0');
                String baseName = name.contains("/") ? name.substring(name.lastIndexOf('/') + 1) : name;
                if (isRegularFile && "opencode".equals(baseName)) {
                    try (OutputStream out = new BufferedOutputStream(new FileOutputStream(dest), 65_536)) {
                        byte[] buf = new byte[65_536];
                        long remaining = size;
                        long copied = 0;
                        long lastUi = 0;
                        while (remaining > 0) {
                            checkCancelled(cancelled);
                            int want = (int) Math.min(buf.length, remaining);
                            int got = gzis.read(buf, 0, want);
                            if (got < 0) throw new IOException("Arsip tar.gz terpotong saat ekstraksi.");
                            out.write(buf, 0, got);
                            remaining -= got;
                            copied += got;
                            long now = System.currentTimeMillis();
                            if (now - lastUi >= 150 || remaining == 0) {
                                lastUi = now;
                                int pct = size > 0 ? (int) Math.min(100, (copied * 100L) / size) : -1;
                                emit(callback, "extract", copied, size, pct,
                                    "Mengekstrak " + formatBytes(copied) + " / " + formatBytes(size));
                            }
                        }
                        out.flush();
                    }
                    found = true;
                    break;
                }

                // Skip entry payload + 512-byte alignment padding
                skipFully(gzis, size);
                skipPadding(gzis, size);
            }

            if (!found) {
                throw new IOException("File executable 'opencode' tidak ditemukan di dalam arsip.");
            }
        }
    }

    private static HttpURLConnection openFollowingRedirects(String urlStr, String accept) throws IOException {
        String current = urlStr;
        for (int i = 0; i <= MAX_REDIRECTS; i++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", "Kaimux-OpenCode/1.0");
            if (accept != null && !accept.isEmpty()) {
                conn.setRequestProperty("Accept", accept);
            }
            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_MOVED_PERM
                || code == HttpURLConnection.HTTP_MOVED_TEMP
                || code == HttpURLConnection.HTTP_SEE_OTHER
                || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.isEmpty()) {
                    throw new IOException("Redirect tanpa header Location (" + code + ")");
                }
                current = new URL(new URL(current), loc).toString();
                continue;
            }
            return conn;
        }
        throw new IOException("Terlalu banyak redirect saat mengakses " + urlStr);
    }

    private static String httpGetText(String urlStr, String accept) throws IOException {
        HttpURLConnection conn = openFollowingRedirects(urlStr, accept);
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code);
            }
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(
                new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line).append('\n');
            }
            return sb.toString();
        } finally {
            conn.disconnect();
        }
    }

    private static int readFully(InputStream in, byte[] buf, int off, int len) throws IOException {
        int total = 0;
        while (total < len) {
            int n = in.read(buf, off + total, len - total);
            if (n < 0) return total == 0 ? -1 : total;
            total += n;
        }
        return total;
    }

    private static void skipFully(InputStream in, long bytes) throws IOException {
        long remaining = bytes;
        byte[] trash = new byte[8192];
        while (remaining > 0) {
            long skipped = in.skip(remaining);
            if (skipped > 0) {
                remaining -= skipped;
            } else {
                int r = in.read(trash, 0, (int) Math.min(trash.length, remaining));
                if (r < 0) break;
                remaining -= r;
            }
        }
    }

    private static void skipPadding(InputStream in, long size) throws IOException {
        long rem = size % 512L;
        if (rem != 0) skipFully(in, 512L - rem);
    }

    private static boolean isAllZero(byte[] buf) {
        for (byte b : buf) if (b != 0) return false;
        return true;
    }

    private static String readTarString(byte[] buf, int off, int len) {
        int end = off;
        int limit = off + len;
        while (end < limit && buf[end] != 0) end++;
        return new String(buf, off, end - off, StandardCharsets.UTF_8).trim();
    }

    private static long parseOctal(byte[] buf, int off, int len) {
        long value = 0;
        int end = off + len;
        int i = off;
        while (i < end && (buf[i] == ' ' || buf[i] == 0)) i++;
        while (i < end && buf[i] >= '0' && buf[i] <= '7') {
            value = (value << 3) + (buf[i] - '0');
            i++;
        }
        return value;
    }

    private static void makeExecutable(File file) {
        file.setReadable(true, false);
        file.setWritable(true, true);
        file.setExecutable(true, false);
        try {
            Os.chmod(file.getAbsolutePath(), 0755);
        } catch (Throwable ignored) {}
    }

    private static void saveError(Context context, String msg) {
        if (msg == null) msg = "Terjadi kesalahan.";
        prefs(context).edit().putString(KEY_LAST_ERROR, msg).apply();
    }

    private static void checkCancelled(AtomicBoolean cancelled) throws InterruptedException {
        if (cancelled != null && cancelled.get()) {
            throw new InterruptedException("Unduhan dibatalkan.");
        }
    }

    private static void emit(ProgressCallback cb, String phase, long read, long total, int pct, String msg) {
        if (cb != null) cb.onProgress(new Progress(phase, read, total, pct, msg));
    }

    private static void cleanupQuietly(File file) {
        if (file != null && file.exists()) {
            try { file.delete(); } catch (Exception ignored) {}
        }
    }

    public static String normalizeVersion(String raw) {
        if (raw == null) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern
            .compile("(\\d+\\.\\d+(?:\\.\\d+)?)")
            .matcher(raw);
        return m.find() ? m.group(1) : "";
    }

    public static int compareVersions(String a, String b) {
        String[] pa = normalizeVersion(a).split("\\.");
        String[] pb = normalizeVersion(b).split("\\.");
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int va = i < pa.length && !pa[i].isEmpty() ? safeInt(pa[i]) : 0;
            int vb = i < pb.length && !pb[i].isEmpty() ? safeInt(pb[i]) : 0;
            if (va != vb) return Integer.compare(va, vb);
        }
        return 0;
    }

    private static int safeInt(String s) {
        try { return Integer.parseInt(s); } catch (Exception e) { return 0; }
    }

    public static String formatBytes(long bytes) {
        if (bytes < 0) return "?";
        if (bytes < 1024L) return bytes + " B";
        if (bytes < 1024L * 1024L) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024L * 1024L) return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
        return String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    public static List<String> availableChannels() {
        return Arrays.asList(CHANNEL_AUTO, CHANNEL_GITHUB, CHANNEL_NPM);
    }

    public static String channelLabel(String ch) {
        if (CHANNEL_GITHUB.equals(ch)) return "GitHub Releases";
        if (CHANNEL_NPM.equals(ch)) return "npm (v2.x)";
        return "Otomatis (GitHub + fallback npm)";
    }
}
