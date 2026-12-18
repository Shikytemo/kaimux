package com.termux.app.home;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/**
 * Regression tests for the downgrade-offer bug (Kaii 2026-12-18):
 * release v0.118.0+e975264 was offered over installed 991e135 because a
 * different tag SHA was treated as newer. Only compare status "ahead"
 * may offer an update.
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
}
