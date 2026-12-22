package com.termux.app.home;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

@RunWith(RobolectricTestRunner.class)
public class HomeLauncherTest {

    @Test
    public void defaultsMatchTheReferenceLayout() {
        List<HomeLauncher.Item> items = HomeLauncher.defaults();
        assertEquals(9, items.size());
        assertTrue(items.get(0).isFolder());
        assertEquals("Server", items.get(0).label);
        assertEquals(4, items.get(0).apps.size());
        assertTrue(items.get(1).isFolder());
        assertEquals("Berkas", items.get(1).label);
        assertEquals(3, items.get(1).apps.size());
        for (int i = 2; i < items.size(); i++) {
            assertFalse(items.get(i).isFolder());
            assertTrue(items.get(i).apps.isEmpty());
        }
        HomeLauncher.Item paket = HomeLauncher.find(items, "a-paket");
        assertNotNull(paket);
        assertEquals("Paket", paket.label);
        assertEquals("pkg_update", paket.action);
    }

    @Test
    public void addFolderAppendsNumberedFolderWithDefaultApps() {
        List<HomeLauncher.Item> items = HomeLauncher.defaults();
        HomeLauncher.Item created = HomeLauncher.addFolder(items);
        assertEquals(10, items.size());
        assertEquals("Folder 3", created.label);
        assertTrue(created.isFolder());
        assertEquals(2, created.apps.size());
        assertEquals("terminal", created.apps.get(0).action);
        assertEquals("ai", created.apps.get(1).action);
    }

    @Test
    public void addFolderIdsAreUnique() {
        List<HomeLauncher.Item> items = HomeLauncher.defaults();
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < 20; i++) {
            ids.add(HomeLauncher.addFolder(items).id);
        }
        assertEquals(20, ids.size());
    }

    @Test
    public void removeDropsOnlyTheMatchingItem() {
        List<HomeLauncher.Item> items = HomeLauncher.defaults();
        HomeLauncher.remove(items, "f-berkas");
        assertEquals(8, items.size());
        for (HomeLauncher.Item item : items) {
            assertFalse("f-berkas".equals(item.id));
        }
    }

    @Test
    public void renameFallsBackToFolderWhenBlank() {
        List<HomeLauncher.Item> items = HomeLauncher.defaults();
        HomeLauncher.rename(items, "f-server", "  Server & Dev  ");
        assertEquals("Server & Dev", items.get(0).label);
        HomeLauncher.rename(items, "f-server", "   ");
        assertEquals("Folder", items.get(0).label);
    }

    @Test
    public void jsonRoundTripKeepsFoldersAndApps() {
        List<HomeLauncher.Item> items = HomeLauncher.defaults();
        HomeLauncher.addFolder(items);
        HomeLauncher.rename(items, "f-server", "Server & Dev");
        String json = HomeLauncher.toJson(items);
        List<HomeLauncher.Item> parsed = HomeLauncher.fromJson(json);
        assertEquals(items.size(), parsed.size());
        assertEquals("Server & Dev", parsed.get(0).label);
        assertTrue(parsed.get(0).isFolder());
        assertEquals(4, parsed.get(0).apps.size());
        assertEquals("SSH", parsed.get(0).apps.get(0).label);
        assertEquals("ssh", parsed.get(0).apps.get(0).action);
        assertEquals("Folder 3", parsed.get(9).label);
        assertEquals("Terminal", parsed.get(9).apps.get(0).label);
        assertEquals("Terminal", parsed.get(2).label);
        assertFalse(parsed.get(2).isFolder());
    }

    @Test
    public void fromJsonIgnoresBrokenPayload() {
        assertTrue(HomeLauncher.fromJson("not json").isEmpty());
        assertTrue(HomeLauncher.fromJson("").isEmpty());
        assertTrue(HomeLauncher.fromJson("[]").isEmpty());
    }

    @Test
    public void addAppSkipsDuplicatesAndAppendsNewTile() {
        List<HomeLauncher.Item> items = HomeLauncher.defaults();
        assertTrue(HomeLauncher.hasTile(items, "terminal"));
        HomeLauncher.Item dup = HomeLauncher.addApp(items, new HomeLauncher.App("Terminal", "terminal", "terminal"));
        assertNull(dup);
        assertEquals(9, items.size());
        int before = items.size();
        HomeLauncher.Item created = HomeLauncher.addApp(items, new HomeLauncher.App("Log", "article", "log"));
        assertNotNull(created);
        assertEquals(before + 1, items.size());
        assertEquals("Log", items.get(items.size() - 1).label);
        assertFalse(items.get(items.size() - 1).isFolder());
        assertTrue(items.get(items.size() - 1).id.startsWith("a-"));
    }

    @Test
    public void addAppToFolderSkipsDuplicates() {
        List<HomeLauncher.Item> items = HomeLauncher.defaults();
        HomeLauncher.Item server = items.get(0);
        assertTrue(HomeLauncher.folderHas(server, "ssh"));
        assertFalse(HomeLauncher.addAppToFolder(items, server.id,
            new HomeLauncher.App("SSH", "dns", "ssh")));
        assertEquals(4, server.apps.size());
        assertTrue(HomeLauncher.addAppToFolder(items, server.id,
            new HomeLauncher.App("Files", "folder", "files")));
        assertEquals(5, server.apps.size());
    }

    @Test
    public void removeAppFromFolderIgnoresBadIndex() {
        List<HomeLauncher.Item> items = HomeLauncher.defaults();
        HomeLauncher.Item server = items.get(0);
        HomeLauncher.removeAppFromFolder(items, server.id, 0);
        assertEquals(3, server.apps.size());
        assertEquals("Layanan", server.apps.get(0).label);
        HomeLauncher.removeAppFromFolder(items, server.id, 99);
        HomeLauncher.removeAppFromFolder(items, server.id, -1);
        assertEquals(3, server.apps.size());
    }

    @Test
    public void moveSwapsNeighboursAndRespectsEdges() {
        List<HomeLauncher.Item> items = HomeLauncher.defaults();
        String terminalId = items.get(2).id;
        assertTrue(HomeLauncher.move(items, terminalId, -1));
        assertEquals(terminalId, items.get(1).id);
        assertEquals("Berkas", items.get(2).label);
        assertFalse(HomeLauncher.move(items, items.get(0).id, -1));
        assertFalse(HomeLauncher.move(items, items.get(items.size() - 1).id, 1));
    }

    @Test
    public void moveToFolderMovesTileInside() {
        List<HomeLauncher.Item> items = HomeLauncher.defaults();
        HomeLauncher.Item server = items.get(0);
        String sftpId = items.get(4).id; // Musik tile at index 4
        int before = items.size();
        assertTrue(HomeLauncher.moveToFolder(items, sftpId, server.id));
        assertEquals(before - 1, items.size());
        assertEquals(5, server.apps.size());
        assertNull(HomeLauncher.find(items, sftpId));
    }

    @Test
    public void catalogActionsAreLaunchable() {
        Set<String> known = new HashSet<>();
        known.add("terminal");
        known.add("ai");
        known.add("music");
        known.add("ssh");
        known.add("services");
        known.add("log");
        known.add("vault");
        known.add("files");
        known.add("sftp");
        known.add("github");
        known.add("pkg_update");
        known.add("settings");
        List<HomeLauncher.App> catalog = HomeLauncher.catalog();
        assertEquals(known.size(), catalog.size());
        for (HomeLauncher.App app : catalog) {
            assertTrue(app.action, known.contains(app.action));
            assertFalse(app.label.isEmpty());
            assertFalse(app.icon.isEmpty());
        }
    }

    @Test
    public void copyIsDeepAndIndependent() {
        List<HomeLauncher.Item> items = HomeLauncher.defaults();
        HomeLauncher.Item original = items.get(0);
        HomeLauncher.Item clone = HomeLauncher.copy(original);
        assertNotNull(clone.apps);
        clone.label = "Changed";
        clone.apps.get(0).label = "Changed app";
        assertEquals("Server", original.label);
        assertEquals("SSH", original.apps.get(0).label);
        assertEquals(9, HomeLauncher.copyAll(items).size());
    }
}
