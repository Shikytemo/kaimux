package com.termux.app.home;

import com.termux.app.terminal.TermuxTerminalSessionActivityClient;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Batch unit tests for Xu Mu prune/sanitize/copy logic. */
@RunWith(RobolectricTestRunner.class)
public class XuMuPruneLogicTest {

    // --- profile name ---
    @Test public void profileNameNullAndBlank() {
        assertEquals("", MusicProviders.sanitizeProfileName(null));
        assertEquals("", MusicProviders.sanitizeProfileName("  \n\t "));
    }

    @Test public void profileNameCollapsesControlAndSpace() {
        assertEquals("Ridho Lubis",
            MusicProviders.sanitizeProfileName("  Ridho\n\t Lubis  "));
        assertEquals("Ridho", MusicProviders.sanitizeProfileName("Ridho\u200b"));
    }

    @Test public void profileNameCaps24Codepoints() {
        String out = MusicProviders.sanitizeProfileName(
            "Ridho Ramadhan Lubis Panjang Sekali");
        assertTrue(out.codePointCount(0, out.length()) <= 24);
        assertEquals("Ridho Ramadhan Lubis Pan", out);
    }

    // --- tastes ---
    @Test public void tastesPruneUnknownAndVariantsCanonicalOrder() {
        assertEquals(Arrays.asList("indo", "phonk"),
            new java.util.ArrayList<>(AgnesAi.cleanTastes(
                new HashSet<>(Arrays.asList("phonk", "jazzlama", "Indo", " lofi", "indo")))));
        assertTrue(AgnesAi.cleanTastes(null).isEmpty());
        assertTrue(AgnesAi.cleanTastes(Collections.emptySet()).isEmpty());
    }

    // --- search history ---
    @Test public void searchHistoryPrunesDupBlankShortCap() {
        assertEquals(Arrays.asList("Hindia", "Tulus", "Nadin Amizah"),
            MusicProviders.cleanSearchHistory(Arrays.asList(
                "Hindia", " hindia ", "", "x", "Tulus", "TULUS", "Nadin Amizah")));
        assertEquals(8, MusicProviders.cleanSearchHistory(Arrays.asList(
            "aa","bb","cc","dd","ee","ff","gg","hh","ii","jj")).size());
        assertTrue(MusicProviders.cleanSearchHistory(null).isEmpty());
    }

    // --- track metadata ---
    @Test public void trackMetadataCleanOneLine() {
        Track t = new Track();
        t.title = "  Lagu\nBaru\t\u0001Sekali  ";
        t.artist = "<unknown>";
        t.album = "null";
        assertEquals("Lagu Baru Sekali", t.displayTitle());
        assertEquals("", t.displayArtist());
        assertEquals("", t.displayAlbum());
        t.title = null;
        assertEquals("Untitled", t.displayTitle());
        t.artist = "Hindia";
        assertEquals("Hindia", t.displayArtist());
    }

    @Test public void trackTitleCap80() {
        Track t = new Track();
        t.title = String.join("", Collections.nCopies(100, "a"));
        assertEquals(80, t.displayTitle().length());
    }

    // --- seed cache / parse ---
    @Test public void cleanSeedsDedupeCapOverlong() {
        List<String> out = AgnesAi.cleanSeeds(Arrays.asList(
            "Hindia", " hindia ", "", String.join("", Collections.nCopies(61, "x")),
            "Tulus", "a1","a2","a3","a4","a5","a6","a7","a8"));
        assertEquals(Arrays.asList("Hindia","Tulus","a1","a2","a3","a4","a5","a6"), out);
        assertTrue(AgnesAi.cleanSeeds(null).isEmpty());
    }

    @Test public void parseSeedsExtractsAndDedupes() {
        assertEquals(Arrays.asList("Hindia", "Tulus"),
            AgnesAi.parseSeeds("hasil: [\"Hindia\", \"hindia\", \"Tulus\"] selesai"));
        assertTrue(AgnesAi.parseSeeds(null).isEmpty());
        assertTrue(AgnesAi.parseSeeds("bukan json").isEmpty());
        assertTrue(AgnesAi.parseSeeds("[rusak").isEmpty());
    }

    // --- session name ---
    @Test public void sessionNameSanitize() {
        assertNull(TermuxTerminalSessionActivityClient.sanitizeSessionName(null));
        assertNull(TermuxTerminalSessionActivityClient.sanitizeSessionName(" \n "));
        assertEquals("sesi pagi",
            TermuxTerminalSessionActivityClient.sanitizeSessionName(" sesi\npagi\t"));
        String out = TermuxTerminalSessionActivityClient.sanitizeSessionName(
            String.join("", Collections.nCopies(60, "s")));
        assertEquals(40, out.length());
    }

    // --- Indonesian formatting ---
    @Test public void idNumberGroupsWithDots() {
        assertEquals("1.234", IdFormat.number(1234));
        assertEquals("1.234.567", IdFormat.number(1234567));
        assertEquals("85%", IdFormat.percent(85));
    }

    @Test public void idBytesUsesCommaDecimal() {
        assertEquals("512 B", IdFormat.bytes(512));
        assertEquals("1,5 KB", IdFormat.bytes(1536));
        assertEquals("1 GB", IdFormat.bytes(1073741824L));
    }

    @Test public void idDateAndUptime() {
        assertEquals("17 Des 2026", IdFormat.dateOnlyIso("2026-12-17T05:00:00Z"));
        assertEquals("2 hari 3 jam 5 mnt", IdFormat.uptime(2*86400 + 3*3600 + 5*60));
        assertEquals("5 mnt", IdFormat.uptime(300));
        assertEquals("3 menit 48 detik", IdFormat.durationSpoken(228000));
    }
}
