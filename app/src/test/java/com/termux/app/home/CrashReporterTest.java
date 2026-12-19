package com.termux.app.home;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

/**
 * Crash/bug auto-report (Kaii 2026-12-19): reports go to the public
 * Shikytemo/kaimux repo as GitHub issues, so redaction, dedupe and the
 * offline queue must be proven before this ships.
 */
@RunWith(RobolectricTestRunner.class)
public class CrashReporterTest {

    private Context context;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("kaimux_crash_report", Context.MODE_PRIVATE)
            .edit().clear().commit();
    }

    @Test
    public void redactMasksSecrets() {
        String dirty = "token ghp_" + "1234567890abcdefghij1234 and "
            + "github_pat_" + "11ABCDEFG0aBcDeFgHiJkL_mNoPqRsTuVwXyZ "
            + "key sk-ant-" + "api03-abcdefghijklmnop123456 "
            + "Authorization: Bearer abcdef1234567890 "
            + "password=hunter2 api_key: xyzsecret "
            + "clone https://user:s3cretpass@github.com/x/y.git "
            + "mail kaii@example.com";
        String clean = CrashReporter.redact(dirty);
        assertFalse(clean.contains("ghp_1234"));
        assertFalse(clean.contains("github_pat_11"));
        assertFalse(clean.contains("sk-ant-api03"));
        assertFalse(clean.contains("abcdef1234567890"));
        assertFalse(clean.contains("hunter2"));
        assertFalse(clean.contains("xyzsecret"));
        assertFalse(clean.contains("s3cretpass"));
        assertFalse(clean.contains("kaii@example.com"));
    }

    @Test
    public void redactMasksHomePathKeepsStackShape() {
        String stack = "java.lang.RuntimeException: boom\n"
            + "\tat com.termux.app.home.AiActivity.onCreate(AiActivity.kt:1114)\n"
            + "file /data/data/com.kaimux/files/home/.config/kaimux/github_token";
        String clean = CrashReporter.redact(stack);
        assertTrue(clean.contains("AiActivity.kt:1114"));
        assertTrue(clean.contains("~/.config/kaimux/github_token"));
        assertFalse(clean.contains("/data/data/com.kaimux"));
    }

    @Test
    public void dedupeHashSameCrashSameHash() {
        String stackA = "java.lang.IllegalStateException: x\n"
            + "\tat android.os.Handler.handleCallback(Handler.java:1)\n"
            + "\tat com.termux.app.home.LogActivity.onCreate(LogActivity.kt:90)";
        String stackB = "java.lang.IllegalStateException: different message\n"
            + "\tat android.os.Handler.handleCallback(Handler.java:2)\n"
            + "\tat com.termux.app.home.LogActivity.onCreate(LogActivity.kt:91)";
        String stackC = "java.lang.IllegalStateException: x\n"
            + "\tat com.termux.app.home.MusicActivity.onCreate(MusicActivity.kt:10)";
        assertEquals(
            CrashReporter.dedupeHash("java.lang.IllegalStateException", stackA),
            CrashReporter.dedupeHash("java.lang.IllegalStateException", stackB));
        assertFalse(
            CrashReporter.dedupeHash("java.lang.IllegalStateException", stackA)
                .equals(CrashReporter.dedupeHash(
                    "java.lang.IllegalStateException", stackC)));
    }

    @Test
    public void titlesCarryMarkers() {
        assertEquals("[Crash] UnknownFormatConversionException @ 0.118.0+20a9dd7",
            CrashReporter.crashTitle("UnknownFormatConversionException", "0.118.0+20a9dd7"));
        assertEquals("[Bug] Musik berhenti", CrashReporter.bugTitle("  Musik   berhenti "));
    }

    @Test
    public void queueDedupesAndCaps() {
        for (int i = 0; i < CrashReporter.MAX_QUEUE + 5; i++) {
            CrashReporter.enqueue(context, "crash", "[Crash] E" + i,
                "body " + i, "hash" + i);
        }
        assertEquals(CrashReporter.MAX_QUEUE, CrashReporter.pendingCount(context));
        // Same hash again: no duplicate.
        assertFalse(CrashReporter.enqueue(context, "crash", "[Crash] dup",
            "body", "hash24"));
        assertEquals(CrashReporter.MAX_QUEUE, CrashReporter.pendingCount(context));
    }

    @Test
    public void enqueueCrashQueuesOnceRedacted() {
        RuntimeException crash = new RuntimeException("boom password=hunter2");
        assertTrue(CrashReporter.enqueueCrash(context, crash));
        assertFalse(CrashReporter.enqueueCrash(context, crash));
        assertEquals(1, CrashReporter.pendingCount(context));
        String text = CrashReporter.queueAsText(context);
        assertTrue(text.startsWith("[Crash] RuntimeException @ "));
        assertFalse(text.contains("hunter2"));
    }

    @Test
    public void payloadHasLabelsAndFallback() throws Exception {
        JSONObject item = new JSONObject();
        item.put("kind", "crash");
        item.put("title", "[Crash] X @ 0.118.0");
        item.put("body", "stack");
        JSONObject withLabels = CrashReporter.issuePayload(item, true);
        assertEquals("[Crash] X @ 0.118.0", withLabels.getString("title"));
        assertEquals("crash", withLabels.getJSONArray("labels").getString(0));
        assertEquals("auto-report", withLabels.getJSONArray("labels").getString(1));
        assertFalse(CrashReporter.issuePayload(item, false).has("labels"));
    }

    @Test
    public void systemNoiseFromPhoneReportsIsFiltered() {
        // Exact tags/messages from Kaii's phone reports (issues #5/#6,
        // 2026-12-19): these filled Log Sistem as "140 baris bug"/"49 bug".
        assertTrue(CrashReporter.isSystemNoise("BLASTBufferQueue",
            "(f:0,a:4) destructor()"));
        assertTrue(CrashReporter.isSystemNoise("BufferQueueConsumer",
            "[](id:396700000015,api:0,p:-1,c:14695) disconnect"));
        assertTrue(CrashReporter.isSystemNoise("InputTransport",
            "Destroy ARC handle: 0x7662bb46c0"));
        assertTrue(CrashReporter.isSystemNoise("AutofillManager",
            "view not autofillable - has multiline input type"));
        assertTrue(CrashReporter.isSystemNoise("WindowOnBackDispatcher",
            "sendCancelIfRunning: isInProgress=falsecallback=x"));
        assertTrue(CrashReporter.isSystemNoise("ImeBackDispatcher",
            "Ime callback not found. Ignoring unregisterReceivedCallback."));
        assertTrue(CrashReporter.isSystemNoise("OpenGLRenderer",
            "Unable to match the desired swap behavior."));
        assertTrue(CrashReporter.isSystemNoise("ScrollIdentify", "on fling"));
        assertTrue(CrashReporter.isSystemNoise("VRI[LogActivity]",
            "hardware acceleration = true"));
        assertTrue(CrashReporter.isSystemNoise("View",
            "[Warning] assignParent to null: this = DecorView@60cdc51[LogActivity]"));
        // Real problems are never hidden.
        assertFalse(CrashReporter.isSystemNoise("AndroidRuntime",
            "FATAL EXCEPTION: main"));
        assertFalse(CrashReporter.isSystemNoise("OpenGLRenderer",
            "java.lang.RuntimeException: gl boom"));
        assertFalse(CrashReporter.isSystemNoise("com.kaimux",
            "Background young concurrent mark compact GC freed 12MB"));
        assertFalse(CrashReporter.isSystemNoise("View", "real view problem"));
    }

    @Test
    public void filterNoiseLinesKeepsOnlyAppLines() {
        String raw = "12-19 11:47:04.757 14695 14695 W WindowOnBackDispatcher: sendCancelIfRunning\n"
            + "12-19 11:47:04.995 14695 15969 E OpenGLRenderer: Unable to match the desired swap behavior.\n"
            + "12-19 11:47:42.674 14695 15945 I com.kaimux: Background GC freed 12MB\n"
            + "12-19 11:47:43.000 14695 14695 E AndroidRuntime: FATAL EXCEPTION: main\n";
        String filtered = CrashReporter.filterNoiseLines(raw);
        assertFalse(filtered.contains("WindowOnBackDispatcher"));
        assertFalse(filtered.contains("swap behavior"));
        assertTrue(filtered.contains("Background GC"));
        assertTrue(filtered.contains("FATAL EXCEPTION"));
        assertTrue(filtered.contains("2 baris noise sistem disaring"));
        // All-noise tail says so honestly instead of listing framework lines.
        String onlyNoise = CrashReporter.filterNoiseLines(
            "12-19 11:47:04.758 14695 14695 D AutofillManager: view not autofillable\n");
        assertTrue(onlyNoise.contains("tidak ada baris error aplikasi"));
        assertFalse(onlyNoise.contains("AutofillManager"));
    }

    @Test
    public void transsionVendorNoiseFromIssue7IsFiltered() {
        // Exact lines from Kaii's phone report (issue #7, build 643806c):
        // "56baris error" was vendor Tran* noise, no app exception.
        assertTrue(CrashReporter.isSystemNoise("TranClassInfo",
            "Caused by: java.lang.ClassNotFoundException: Didn't find class "
                + "\"com.transsion.display.multidisplay.core.MultiDisplayCoreComponentImpl\""));
        assertTrue(CrashReporter.isSystemNoise("TranClassInfo",
            "\tat android.app.Activity.attach(Activity.java:8562)"));
        assertTrue(CrashReporter.isSystemNoise("TranClassInfo",
            "instance successfully. com.transsion.hubcore.app.TranAppImpl@168d2e6"));
        assertTrue(CrashReporter.isSystemNoise("TranChoreographerImpl",
            "skippedFrames: 118"));
        assertTrue(CrashReporter.isSystemNoise("Codec2Client",
            "query -- param skipped: index = 1107298332."));
        assertTrue(CrashReporter.isSystemNoise("CCodecConfig",
            "query failed after returning 7 values (BAD_INDEX)"));
        assertTrue(CrashReporter.isSystemNoise("CompatibilityChangeReporter",
            "Compat change id reported: 289878283; UID 10313; state: DISABLED"));
        // Never over-filter: our own package and real failures stay.
        assertFalse(CrashReporter.isSystemNoise("TranClassInfo",
            "java.lang.RuntimeException at com.kaimux.app.Main"));
        assertFalse(CrashReporter.isSystemNoise("com.kaimux",
            "E playback failed: decoder error"));
        assertFalse(CrashReporter.isSystemNoise("AndroidRuntime",
            "FATAL EXCEPTION: main"));
        assertFalse(CrashReporter.isSystemNoise("Codec2Client",
            "decode failed: ERROR_IO"));
        assertFalse(CrashReporter.isSystemNoise("Kaimux Crash",
            "Crash: java.lang.IllegalStateException"));
    }

    @Test
    public void filterNoiseLinesIssue7TailKeepsAppAndCrashLines() {
        String raw = "12-19 13:26:22.109 13983 13983 W TranClassInfo: "
                + "Caused by: java.lang.ClassNotFoundException: com.transsion.X\n"
            + "12-19 13:26:24.638 13983 13983 E TranChoreographerImpl: skippedFrames: 118\n"
            + "12-19 13:26:29.410 13983 17469 I com.kaimux: Compiler allocated 4329KB\n"
            + "12-19 13:26:30.000 13983 13983 E AndroidRuntime: FATAL EXCEPTION: main\n";
        String filtered = CrashReporter.filterNoiseLines(raw);
        assertFalse(filtered.contains("TranClassInfo"));
        assertFalse(filtered.contains("skippedFrames"));
        assertTrue(filtered.contains("Compiler allocated"));
        assertTrue(filtered.contains("FATAL EXCEPTION"));
        assertTrue(filtered.contains("2 baris noise sistem disaring"));
    }

    @Test
    public void filterNoiseLinesIssue8TailLeavesNoAppErrors() {
        // Raw lines from Kaii's phone report issue #8 (build fe164a9).
        String raw = "12-19 13:48:52.590 26416 26416 W TranClassInfo: instance failed. "
                + "com.transsion.display.multidisplay.core.MultiDisplayCoreComponentImpl\n"
            + "12-19 13:48:52.590 26416 26416 W TranClassInfo: java.lang.ClassNotFoundException: "
                + "com.transsion.display.multidisplay.core.MultiDisplayCoreComponentImpl\n"
            + "12-19 13:48:52.590 26416 26416 W TranClassInfo: \tat android.app.Activity.attach(Activity.java:8562)\n"
            + "12-19 13:48:52.590 26416 26416 W TranClassInfo: Caused by: java.lang.ClassNotFoundException: "
                + "Didn't find class \"com.transsion.X\"\n"
            + "12-19 13:48:53.405 26416 26416 E TranChoreographerImpl: skippedFrames: 34\n"
            + "12-19 13:49:37.561 26416 26416 D CompatibilityChangeReporter: Compat change id reported: "
                + "163400105; UID 10313; state: DISABLED\n";
        String filtered = CrashReporter.filterNoiseLines(raw);
        assertTrue(filtered.contains("tidak ada baris error aplikasi"));
        assertFalse(filtered.contains("TranClassInfo"));
        assertFalse(filtered.contains("skippedFrames"));
        assertFalse(filtered.contains("Compat change"));
    }

    @Test
    public void filterNoiseLinesDropsContinuationOfNoiseFromIssues5And6() {
        // Issues #5/#6 tails contained headerless fragments ("xy@251ed78",
        // "s=falsecallback=...") that slipped past the filter because the
        // raw logcat message had newlines and only the first line carried
        // the noise tag. A continuation belongs to the line before it.
        String raw = "12-19 11:47:04.757 14695 14695 W WindowOnBackDispatcher: "
                + "sendCancelIfRunning: isInProgress=falsecallback="
                + "android.view.ViewRootImpl$$ExternalSyntheticLambda20@d96645f\n"
            + "xy@251ed78\n"
            + "12-19 11:47:42.674 14695 15945 I com.kaimux: Background GC freed 12MB\n"
            + "12-19 11:47:44.000 14695 14695 E OpenGLRenderer: Unable to match the desired swap behavior.\n"
            + "s=falsecallback=android.view.ViewRootImpl$$ExternalSyntheticLambda20@a21a7\n"
            + "12-19 11:47:45.000 14695 14695 E com.kaimux: real app failure\n"
            + "continuation of an app error stays\n";
        String filtered = CrashReporter.filterNoiseLines(raw);
        assertFalse(filtered.contains("xy@251ed78"));
        assertFalse(filtered.contains("s=falsecallback"));
        assertFalse(filtered.contains("swap behavior"));
        assertTrue(filtered.contains("Background GC freed"));
        assertTrue(filtered.contains("real app failure\ncontinuation of an app error stays"));
        assertTrue(filtered.contains("4 baris noise sistem disaring"));
    }

    @Test
    public void statusHonestWhenNotLoggedIn() {
        CrashReporter.enqueue(context, "bug", "[Bug] x", "body", "h1");
        assertTrue(CrashReporter.statusText(context).contains("menunggu"));
        assertTrue(CrashReporter.autoSendEnabled(context));
    }
}
