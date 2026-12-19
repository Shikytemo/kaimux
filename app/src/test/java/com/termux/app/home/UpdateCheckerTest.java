package com.termux.app.home;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/**
 * Regression tests for the downgrade-offer bug (Kaii 2026-12-18):
 * release v0.118.0+e975264 was offered over installed 991e135 because a
 * different tag SHA was treated as newer. Only compare status "ahead"
 * may offer an update.
 *
 * Also covers the buried-release bug (Kaii 2026-12-19): every OTA tag
 * pointed at master, so the newest beta release sat at position 27 of
 * the releases list and the old per_page=15 checker never saw it.
 */
@RunWith(RobolectricTestRunner.class)
public class UpdateCheckerTest {

    @Test
    public void onlyAheadIsNewer() {
        assertTrue(UpdateChecker.isNewerStatus("ahead"));
        assertFalse(UpdateChecker.isNewerStatus("behind"));
        assertFalse(UpdateChecker.isNewerStatus("diverged"));
        assertFalse(UpdateChecker.isNewerStatus("identical"));
        assertFalse(UpdateChecker.isNewerStatus(null));
        assertFalse(UpdateChecker.isNewerStatus(""));
    }

    @Test
    public void sameShaMatchesPrefix() {
        assertTrue(UpdateChecker.sameSha("991e135", "991e135"));
        assertTrue(UpdateChecker.sameSha("991e135", "991e135abcdef"));
        assertFalse(UpdateChecker.sameSha("991e135", "e975264"));
        assertFalse(UpdateChecker.sameSha("dev", "991e135"));
        assertFalse(UpdateChecker.sameSha("", "991e135"));
        assertFalse(UpdateChecker.sameSha(null, null));
    }

    @Test
    public void isShaRejectsNonHashes() {
        assertTrue(UpdateChecker.isSha("991e135"));
        assertTrue(UpdateChecker.isSha("e975264"));
        assertFalse(UpdateChecker.isSha("dev"));
        assertFalse(UpdateChecker.isSha(""));
        assertFalse(UpdateChecker.isSha(null));
        assertFalse(UpdateChecker.isSha("991e13")); // too short
    }

    private static JSONObject release(String tag, String publishedAt,
                                      boolean draft, boolean withApk) throws Exception {
        JSONObject r = new JSONObject();
        r.put("tag_name", tag);
        r.put("published_at", publishedAt);
        r.put("draft", draft);
        JSONArray assets = new JSONArray();
        if (withApk) {
            JSONObject a = new JSONObject();
            a.put("name", "termux-app_apt-android-7-debug_arm64-v8a.apk");
            a.put("browser_download_url", "https://example.invalid/x.apk");
            assets.put(a);
        }
        r.put("assets", assets);
        return r;
    }

    @Test
    public void pickNewestReleaseScansWholeUnorderedList() throws Exception {
        JSONArray arr = new JSONArray();
        // 26 older releases first, newest buried at position 27 like the
        // real list on 2026-12-19, then a draft and an APK-less release
        // with even newer timestamps that must be skipped.
        for (int i = 0; i < 26; i++) {
            arr.put(release("v0.118.0+old" + i, "2026-12-18T00:00:00Z", false, true));
        }
        arr.put(release("v0.118.0+643806c", "2026-12-19T05:47:07Z", false, true));
        arr.put(release("v0.118.0+draft00", "2026-12-19T06:00:00Z", true, true));
        arr.put(release("v0.118.0+noapk00", "2026-12-19T07:00:00Z", false, false));
        JSONObject picked = UpdateChecker.pickNewestRelease(arr);
        assertEquals("v0.118.0+643806c", picked.optString("tag_name"));
        assertNull(UpdateChecker.pickNewestRelease(new JSONArray()));
        assertNull(UpdateChecker.pickNewestRelease(null));
    }

    @Test
    public void releaseTagForBuildsWorkflowTag() {
        assertEquals("v0.118.0+643806c",
            UpdateChecker.releaseTagFor("0.118.0+c6aff57",
                "643806cc43ba08a931bdb517657a098dd8e2acf4"));
        assertEquals("v0.118.0+643806c",
            UpdateChecker.releaseTagFor("v0.118.0", "643806c"));
        assertEquals("", UpdateChecker.releaseTagFor("0.118.0", "dev"));
        assertEquals("", UpdateChecker.releaseTagFor("", "643806c"));
    }

    @Test
    public void decideOfferNeverOffersDowngradeOrSameHash() {
        // Ahead of installed c6aff57: offer.
        assertTrue(UpdateChecker.decideOffer(true, "c6aff57", "643806c", "ahead", false));
        // Same commit: never an update, whatever compare says.
        assertFalse(UpdateChecker.decideOffer(true, "643806c", "643806c", "ahead", true));
        assertFalse(UpdateChecker.decideOffer(true, "643806c", "643806cc43ba", "identical", true));
        // Downgrade / diverged: never offer.
        assertFalse(UpdateChecker.decideOffer(true, "643806c", "c6aff57", "behind", true));
        assertFalse(UpdateChecker.decideOffer(true, "643806c", "c6aff57", "diverged", true));
        assertFalse(UpdateChecker.decideOffer(true, "643806c", "c6aff57", null, true));
        // No APK: never offer. No SHA pair: numeric version decides.
        assertFalse(UpdateChecker.decideOffer(false, "c6aff57", "643806c", "ahead", true));
        assertTrue(UpdateChecker.decideOffer(true, "dev", "", null, true));
        assertFalse(UpdateChecker.decideOffer(true, "dev", "", null, false));
    }
}
