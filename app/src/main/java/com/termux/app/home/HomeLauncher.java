package com.termux.app.home;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Editable Ruang Kerja launcher: folders and app tiles on the home screen,
 * persisted as JSON in the same prefs file the home already owns.
 */
public final class HomeLauncher {

    private static final String PREFS = "kaimux_home";
    private static final String KEY_ITEMS = "launcher_items";

    public static final String TYPE_FOLDER = "folder";
    public static final String TYPE_APP = "app";

    /** One tappable entry inside a folder or on the grid. */
    public static final class App {
        public String label;
        public String icon;
        public String action;

        public App(String label, String icon, String action) {
            this.label = label;
            this.icon = icon;
            this.action = action;
        }
    }

    /** A grid cell: either a folder (with apps) or a single app shortcut. */
    public static final class Item {
        public String id;
        public String type;
        public String label;
        public String icon;
        public String action;
        public List<App> apps;

        public boolean isFolder() {
            return TYPE_FOLDER.equals(type);
        }
    }

    private HomeLauncher() {}

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static Item folder(String id, String label, App... apps) {
        Item item = new Item();
        item.id = id;
        item.type = TYPE_FOLDER;
        item.label = label;
        item.apps = new ArrayList<>();
        for (App app : apps) item.apps.add(app);
        return item;
    }

    private static Item app(String id, String label, String icon, String action) {
        Item item = new Item();
        item.id = id;
        item.type = TYPE_APP;
        item.label = label;
        item.icon = icon;
        item.action = action;
        item.apps = new ArrayList<>();
        return item;
    }

    /** The layout from the Stitch reference: two folders + app tiles. */
    public static List<Item> defaults() {
        List<Item> items = new ArrayList<>();
        items.add(folder("f-server", "Server",
            new App("SSH", "dns", "ssh"),
            new App("Layanan", "deployed_code", "services"),
            new App("Log", "article", "log"),
            new App("Brankas", "key", "vault")));
        items.add(folder("f-berkas", "Berkas",
            new App("Files", "folder", "files"),
            new App("SFTP", "cloud_sync", "sftp"),
            new App("GitHub", "github", "github")));
        items.add(app("a-terminal", "Terminal", "terminal", "terminal"));
        items.add(app("a-agnes", "Agnes", "smart_toy", "ai"));
        items.add(app("a-musik", "Musik", "music_note", "music"));
        items.add(app("a-paket", "Paket", "extension", "pkg_update"));
        items.add(app("a-ssh", "SSH", "dns", "ssh"));
        items.add(app("a-vault", "Brankas", "key", "vault"));
        items.add(app("a-setelan", "Setelan", "tune", "settings"));
        return items;
    }

    public static synchronized List<Item> load(Context context) {
        String raw = prefs(context).getString(KEY_ITEMS, null);
        if (raw == null || raw.isEmpty()) return defaults();
        List<Item> parsed = fromJson(raw);
        return parsed.isEmpty() ? defaults() : parsed;
    }

    public static synchronized void save(Context context, List<Item> items) {
        prefs(context).edit().putString(KEY_ITEMS, toJson(items)).apply();
    }

    /** Append a new folder with the default Terminal + Agent entries. */
    public static Item addFolder(List<Item> items) {
        int count = 0;
        for (Item item : items) if (item.isFolder()) count++;
        Item created = folder("f-" + UUID.randomUUID(), "Folder " + (count + 1),
            new App("Terminal", "terminal", "terminal"),
            new App("Agnes", "smart_toy", "ai"));
        items.add(created);
        return created;
    }

    public static void remove(List<Item> items, String id) {
        for (int i = items.size() - 1; i >= 0; i--) {
            if (items.get(i).id.equals(id)) items.remove(i);
        }
    }

    /** Rename an item; blank names fall back to "Folder" (matches the mockup). */
    public static void rename(List<Item> items, String id, String label) {
        String clean = label == null ? "" : label.trim();
        if (clean.isEmpty()) clean = "Folder";
        for (Item item : items) {
            if (item.id.equals(id)) item.label = clean;
        }
    }

    /** Every destination the home can launch, used by the "Tambah" pickers. */
    public static List<App> catalog() {
        List<App> apps = new ArrayList<>();
        apps.add(new App("Terminal", "terminal", "terminal"));
        apps.add(new App("Agnes", "smart_toy", "ai"));
        apps.add(new App("Musik", "music_note", "music"));
        apps.add(new App("SSH", "dns", "ssh"));
        apps.add(new App("Layanan", "deployed_code", "services"));
        apps.add(new App("Log", "article", "log"));
        apps.add(new App("Brankas", "key", "vault"));
        apps.add(new App("Files", "folder", "files"));
        apps.add(new App("SFTP", "cloud_sync", "sftp"));
        apps.add(new App("GitHub", "github", "github"));
        apps.add(new App("Paket", "extension", "pkg_update"));
        apps.add(new App("Setelan", "tune", "settings"));
        return apps;
    }

    public static Item find(List<Item> items, String id) {
        if (items == null || id == null) return null;
        for (Item item : items) {
            if (id.equals(item.id)) return item;
        }
        return null;
    }

    public static int indexOf(List<Item> items, String id) {
        if (items == null || id == null) return -1;
        for (int i = 0; i < items.size(); i++) {
            if (id.equals(items.get(i).id)) return i;
        }
        return -1;
    }

    public static boolean hasTile(List<Item> items, String action) {
        if (items == null || action == null) return false;
        for (Item item : items) {
            if (!item.isFolder() && action.equals(item.action)) return true;
        }
        return false;
    }

    public static boolean folderHas(Item folder, String action) {
        if (folder == null || folder.apps == null || action == null) return false;
        for (App app : folder.apps) {
            if (action.equals(app.action)) return true;
        }
        return false;
    }

    /** Add an app shortcut tile; no-op when the same action already has a tile. */
    public static Item addApp(List<Item> items, App source) {
        if (source == null) return null;
        if (hasTile(items, source.action)) return null;
        Item created = app("a-" + UUID.randomUUID(), source.label, source.icon, source.action);
        items.add(created);
        return created;
    }

    /** Add an app inside a folder; no-op when the folder already holds it. */
    public static boolean addAppToFolder(List<Item> items, String folderId, App source) {
        Item folder = find(items, folderId);
        if (folder == null || !folder.isFolder() || source == null) return false;
        if (folder.apps == null) folder.apps = new ArrayList<>();
        if (folderHas(folder, source.action)) return false;
        folder.apps.add(new App(source.label, source.icon, source.action));
        return true;
    }

    public static void removeAppFromFolder(List<Item> items, String folderId, int index) {
        Item folder = find(items, folderId);
        if (folder == null || folder.apps == null) return;
        if (index >= 0 && index < folder.apps.size()) folder.apps.remove(index);
    }

    /** Swap an item with its neighbour; dir is -1 (left) or +1 (right). */
    public static boolean move(List<Item> items, String id, int dir) {
        int from = indexOf(items, id);
        if (from < 0) return false;
        int to = from + (dir < 0 ? -1 : 1);
        if (to < 0 || to >= items.size()) return false;
        Item moving = items.remove(from);
        items.add(to, moving);
        return true;
    }

    /** Turn an app tile into an entry of an existing folder. */
    public static boolean moveToFolder(List<Item> items, String id, String folderId) {
        Item tile = find(items, id);
        Item folder = find(items, folderId);
        if (tile == null || folder == null || tile.isFolder() || !folder.isFolder()) return false;
        if (!addAppToFolder(items, folderId, new App(tile.label, tile.icon, tile.action))) {
            return false;
        }
        items.remove(tile);
        return true;
    }

    /** Deep copy so Compose can replace a list item without mutating state. */
    public static Item copy(Item src) {
        Item out = new Item();
        out.id = src.id;
        out.type = src.type;
        out.label = src.label;
        out.icon = src.icon;
        out.action = src.action;
        out.apps = new ArrayList<>();
        if (src.apps != null) {
            for (App app : src.apps) out.apps.add(new App(app.label, app.icon, app.action));
        }
        return out;
    }

    public static List<Item> copyAll(List<Item> items) {
        List<Item> out = new ArrayList<>();
        for (Item item : items) out.add(copy(item));
        return out;
    }

    public static String toJson(List<Item> items) {
        JSONArray arr = new JSONArray();
        try {
            for (Item item : items) {
                JSONObject obj = new JSONObject();
                obj.put("id", item.id);
                obj.put("type", item.type);
                obj.put("label", item.label);
                if (item.icon != null) obj.put("icon", item.icon);
                if (item.action != null) obj.put("action", item.action);
                if (item.isFolder()) {
                    JSONArray apps = new JSONArray();
                    if (item.apps != null) {
                        for (App app : item.apps) {
                            JSONObject a = new JSONObject();
                            a.put("label", app.label);
                            a.put("icon", app.icon);
                            a.put("action", app.action);
                            apps.put(a);
                        }
                    }
                    obj.put("apps", apps);
                }
                arr.put(obj);
            }
        } catch (Exception ignored) {
        }
        return arr.toString();
    }

    public static List<Item> fromJson(String raw) {
        List<Item> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null) continue;
                Item item = new Item();
                item.id = obj.optString("id");
                item.type = obj.optString("type", TYPE_APP);
                item.label = obj.optString("label");
                item.icon = obj.optString("icon", "");
                item.action = obj.optString("action", "");
                item.apps = new ArrayList<>();
                JSONArray apps = obj.optJSONArray("apps");
                if (apps != null) {
                    for (int j = 0; j < apps.length(); j++) {
                        JSONObject a = apps.optJSONObject(j);
                        if (a == null) continue;
                        item.apps.add(new App(a.optString("label"), a.optString("icon"),
                            a.optString("action")));
                    }
                }
                if (item.id.isEmpty() || item.label.isEmpty()) continue;
                out.add(item);
            }
        } catch (Exception ignored) {
        }
        return out;
    }
}
