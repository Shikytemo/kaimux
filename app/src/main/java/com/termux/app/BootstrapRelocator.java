package com.termux.app;

import android.content.Context;
import android.content.res.AssetManager;
import android.os.Build;
import android.system.Os;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Termux packages are compiled for /data/data/com.termux. Kaimux installs under
 * /data/data/com.kaimux, so the extracted bootstrap and every later .deb have to
 * be rewritten. The native helper does the byte-level work; this class installs
 * it together with the apt hook that rewrites packages before dpkg sees them.
 */
final class BootstrapRelocator {

    private static final String LOG_TAG = "BootstrapRelocator";
    private static final String OLD_PREFIX = "/data/data/com.termux";
    private static final String NEW_PREFIX = "/data/data/com.kaimux";

    private BootstrapRelocator() {}

    static void relocate(Context context, File prefixDir) throws Exception {
        AssetManager assets = context.getAssets();
        String abi = pickAbi();
        File tool = new File(context.getFilesDir(), "kaimux-relocate");
        copyAsset(assets, "kaimux-relocate/" + abi, tool);
        Os.chmod(tool.getAbsolutePath(), 0700);

        Log.i(LOG_TAG, "Rewriting bootstrap prefix in " + prefixDir.getAbsolutePath());
        ProcessBuilder builder = new ProcessBuilder(tool.getAbsolutePath(), prefixDir.getAbsolutePath());
        builder.redirectErrorStream(true);
        Process process = builder.start();
        String output = readAll(process.getInputStream());
        int exit = process.waitFor();
        if (!output.isEmpty()) Log.i(LOG_TAG, output.trim());
        if (exit != 0) throw new RuntimeException("kaimux-relocate failed with exit " + exit + ": " + output);

        File libexec = new File(prefixDir, "libexec");
        if (!libexec.isDirectory() && !libexec.mkdirs())
            throw new RuntimeException("Cannot create " + libexec);
        File installedTool = new File(libexec, "kaimux-relocate");
        copyFile(tool, installedTool);
        Os.chmod(installedTool.getAbsolutePath(), 0700);

        writeScript(new File(libexec, "kaimux-rewrite-debs"), rewriteDeBsScript());
        writeScript(new File(libexec, "kaimux-rewrite-deb"), rewriteDebScript());

        File aptConfDir = new File(prefixDir, "etc/apt/apt.conf.d");
        if (!aptConfDir.isDirectory() && !aptConfDir.mkdirs())
            throw new RuntimeException("Cannot create " + aptConfDir);
        File aptConf = new File(aptConfDir, "99kaimux");
        writeText(aptConf,
            "// Rewrite Termux-built .debs for the Kaimux prefix before dpkg unpacks them.\n" +
            "DPkg::Pre-Install-Pkgs {\"" + NEW_PREFIX + "/files/usr/libexec/kaimux-rewrite-debs\";};\n");
        Log.i(LOG_TAG, "Installed prefix relocation hooks under " + prefixDir);
    }

    private static String pickAbi() {
        String[] supported = Build.SUPPORTED_ABIS;
        if (supported != null) {
            for (String abi : supported) {
                if ("arm64-v8a".equals(abi) || "armeabi-v7a".equals(abi)
                    || "x86".equals(abi) || "x86_64".equals(abi)) return abi;
            }
        }
        String abi = Build.CPU_ABI;
        if ("arm64-v8a".equals(abi) || "armeabi-v7a".equals(abi)
            || "x86".equals(abi) || "x86_64".equals(abi)) return abi;
        return "armeabi-v7a";
    }

    private static String rewriteDeBsScript() {
        return "#!/data/data/com.kaimux/files/usr/bin/bash\n" +
            "PREFIX=/data/data/com.kaimux/files/usr\n" +
            "while IFS= read -r deb; do\n" +
            "  [ -n \"$deb\" ] || continue\n" +
            "  [ -f \"$deb\" ] || continue\n" +
            "  \"$PREFIX/libexec/kaimux-rewrite-deb\" \"$deb\" >>\"$PREFIX/var/log/kaimux-apt.log\" 2>&1\n" +
            "done\n" +
            "exit 0\n";
    }

    private static String rewriteDebScript() {
        return "#!/data/data/com.kaimux/files/usr/bin/bash\n" +
            "PREFIX=/data/data/com.kaimux/files/usr\n" +
            "deb=\"$1\"\n" +
            "tmp=\"${deb}.unpack.$$\"\n" +
            "umask 0022\n" +
            "export PATH=\"$PREFIX/bin:$PATH\"\n" +
            "rm -rf \"$tmp\" \"${deb}.new\"\n" +
            "if ! dpkg-deb -R \"$deb\" \"$tmp\"; then rm -rf \"$tmp\"; exit 1; fi\n" +
            "\"$PREFIX/libexec/kaimux-relocate\" \"$tmp\" >>\"$PREFIX/var/log/kaimux-apt.log\" 2>&1\n" +
            "rc=$?\n" +
            "echo \"relocate rc=$rc deb=$deb\" >>\"$PREFIX/var/log/kaimux-apt.log\"\n" +
            "if [ \"$rc\" -ne 0 ]; then rm -rf \"$tmp\"; exit 1; fi\n" +
            "for script in postinst preinst prerm postrm config; do\n" +
            "  [ -f \"$tmp/DEBIAN/$script\" ] && chmod 0755 \"$tmp/DEBIAN/$script\"\n" +
            "done\n" +
            "if dpkg-deb -Zgzip -z1 --root-owner-group -b \"$tmp\" \"${deb}.new\"; then\n" +
            "  mv -f \"${deb}.new\" \"$deb\"\n" +
            "  rm -rf \"$tmp\"\n" +
            "  exit 0\n" +
            "fi\n" +
            "rm -rf \"$tmp\" \"${deb}.new\"\n" +
            "exit 1\n";
    }

    private static void writeScript(File file, String content) throws Exception {
        writeText(file, content);
        Os.chmod(file.getAbsolutePath(), 0700);
    }

    private static void writeText(File file, String content) throws Exception {
        try (OutputStream out = new FileOutputStream(file)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void copyAsset(AssetManager assets, String name, File target) throws Exception {
        try (InputStream in = assets.open(name);
             OutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
        }
    }

    private static void copyFile(File source, File target) throws Exception {
        try (InputStream in = new java.io.FileInputStream(source);
             OutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
        }
    }

    private static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
