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
    public void statusHonestWhenNotLoggedIn() {
        CrashReporter.enqueue(context, "bug", "[Bug] x", "body", "h1");
        assertTrue(CrashReporter.statusText(context).contains("menunggu"));
        assertTrue(CrashReporter.autoSendEnabled(context));
    }
}
