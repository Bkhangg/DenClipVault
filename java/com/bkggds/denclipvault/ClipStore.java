package com.bkggds.denclipvault;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Offline storage over SQLite plus the capture rules (dedupe, smart folder routing).
 * Every method here is synchronous: call it on {@link #io}, then the UI is refreshed
 * through {@link Listener} posted to the main thread.
 */
class ClipStore {

    interface Listener {
        void onChanged();

        void onMessage(String text);
    }

    private static final String DB_NAME = "denclipvault.db";
    private static final int DB_VERSION = 1;
    private static final int MAX_CLIPS = 1000;
    private static final long SELF_COPY_WINDOW_MS = 5000L;

    private static ClipStore instance;

    static synchronized ClipStore get(Context context) {
        if (instance == null) instance = new ClipStore(LocaleHelper.app(context));
        else instance.app = LocaleHelper.app(context);   // language may have changed (recreate)
        return instance;
    }

    /** Already in the app's chosen language; refreshed whenever get() is called. */
    private volatile Context app;
    private final Db db;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    final ExecutorService io = Executors.newSingleThreadExecutor();

    private volatile String selfCopy;
    private volatile long selfCopyAt;

    private ClipStore(Context c) {
        app = c;
        db = new Db(c);
        prefs = c.getSharedPreferences("denclipvault", Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------------ plumbing

    void addListener(Listener l) {
        if (!listeners.contains(l)) listeners.add(l);
    }

    void removeListener(Listener l) {
        listeners.remove(l);
    }

    void onMain(Runnable r) {
        main.post(r);
    }

    void postMessage(final String text) {
        main.post(() -> {
            for (Listener l : listeners) l.onMessage(text);
        });
    }

    void changed() {
        main.post(() -> {
            for (Listener l : listeners) l.onChanged();
        });
    }

    // ------------------------------------------------------------------- capture

    void markSelfCopy(String text) {
        selfCopy = text == null ? null : text.trim();
        selfCopyAt = System.currentTimeMillis();
    }

    /** @return true when a new row was saved. Runs on a background thread. */
    boolean capture(String raw) {
        if (raw == null) return false;
        final String text = raw.trim();
        if (text.isEmpty()) return false;
        if (!autoCapture()) return false;

        String lastSelf = selfCopy;
        if (lastSelf != null && lastSelf.equals(text)
                && System.currentTimeMillis() - selfCopyAt < SELF_COPY_WINDOW_MS) {
            return false;
        }

        Clip latest = latest();
        if (latest != null && latest.content.trim().equals(text)) return false;

        String type = U.detectType(text);
        insert(text, type, folderFor(type), "clipboard");
        trim();
        changed();
        return true;
    }

    long addManual(String raw, Long folderId) {
        String text = raw == null ? "" : raw.trim();
        if (text.isEmpty()) return -1;
        String type = U.detectType(text);
        long id = insert(text, type, folderId, "manual");   // no folder unless chosen
        trim();
        changed();
        return id;
    }

    private long insert(String text, String type, Long folderId, String source) {
        ContentValues v = new ContentValues();
        v.put("content", text);
        v.put("type", type);
        v.put("source", source);
        v.put("pinned", 0);
        v.put("created_at", System.currentTimeMillis());
        if (folderId != null) v.put("folder_id", folderId);
        try {
            return db.getWritableDatabase().insert("clips", null, v);
        } catch (Throwable t) {
            v.remove("folder_id");
            return db.getWritableDatabase().insert("clips", null, v);
        }
    }

    private void trim() {
        try {
            db.getWritableDatabase().execSQL(
                    "DELETE FROM clips WHERE pinned = 0 AND id NOT IN " +
                            "(SELECT id FROM clips WHERE pinned = 0 ORDER BY created_at DESC, id DESC LIMIT " + MAX_CLIPS + ")");
        } catch (Throwable ignored) {
        }
    }

    private Long folderFor(String type) {
        Long def = defaultFolderId();
        if (def != null) return def;
        int wanted = 0;
        if (U.OTP.equals(type)) wanted = R.string.folder_otp_name;
        else if (U.LINK.equals(type)) wanted = R.string.folder_links_name;
        if (wanted != 0) {
            Long id = folderByName(wanted);
            if (id != null) return id;
        }
        return defaultFolderRowId();
    }

    /**
     * Finds a seeded folder by its name resource, trying every supported language.
     * The database keeps whatever names were seeded when it was first created, so an
     * English lookup must still match a Vietnamese row (and the other way round).
     */
    private Long folderByName(int nameRes) {
        for (String name : namesOf(nameRes)) {
            Long id = folderIdByName(name);
            if (id != null) return id;
        }
        return null;
    }

    /** All translations of a seeded folder name (en, vi) plus the legacy literal. */
    private java.util.List<String> namesOf(int nameRes) {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        for (String lang : new String[]{LocaleHelper.EN, LocaleHelper.VI}) {
            try {
                android.content.res.Configuration cfg =
                        new android.content.res.Configuration(app.getResources().getConfiguration());
                cfg.setLocale(new java.util.Locale(lang));
                out.add(app.createConfigurationContext(cfg).getString(nameRes));
            } catch (Throwable ignored) {
            }
        }
        try {
            out.add(app.getString(nameRes));
        } catch (Throwable ignored) {
        }
        // names seeded by earlier builds before the strings were localized
        if (nameRes == R.string.folder_links_name) out.add("Liên kết");
        if (nameRes == R.string.folder_otp_name) out.add("Mã OTP");
        if (nameRes == R.string.folder_work_name) out.add("Công việc");
        if (nameRes == R.string.folder_notes_name) out.add("Ghi chú");
        if (nameRes == R.string.folder_default_name) out.add("Mặc định");
        return new java.util.ArrayList<>(out);
    }

    private Clip latest() {
        try (Cursor c = db.getReadableDatabase().query("clips", null, null, null, null, null,
                "created_at DESC, id DESC", "1")) {
            if (c.moveToFirst()) return fromCursor(c);
        } catch (Throwable ignored) {
        }
        return null;
    }

    // --------------------------------------------------------------------- reads

    List<Clip> clips(String query, Long folderId, String type, String sort) {
        StringBuilder where = new StringBuilder("1=1");
        List<String> args = new ArrayList<>();
        if (query != null && !query.trim().isEmpty()) {
            where.append(" AND content LIKE ?");
            args.add("%" + query.trim() + "%");
        }
        if (folderId != null) {
            where.append(" AND folder_id = ?");
            args.add(String.valueOf(folderId));
        }
        if (type != null) {
            where.append(" AND type = ?");
            args.add(type);
        }
        String order;
        if ("oldest".equals(sort)) order = "pinned DESC, created_at ASC, id ASC";
        else if ("az".equals(sort)) order = "pinned DESC, content COLLATE NOCASE ASC";
        else order = "pinned DESC, created_at DESC, id DESC";

        List<Clip> out = new ArrayList<>();
        try (Cursor c = db.getReadableDatabase().query("clips", null, where.toString(),
                args.isEmpty() ? null : args.toArray(new String[0]), null, null, order)) {
            while (c.moveToNext()) out.add(fromCursor(c));
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** Shows the seeded folders in the current UI language, whatever language seeded them. */
    private String localizedSeedName(String name) {
        if (name == null) return null;
        int[] res = {R.string.folder_default_name, R.string.folder_work_name,
                R.string.folder_links_name, R.string.folder_otp_name, R.string.folder_notes_name};
        for (int id : res) {
            for (String candidate : namesOf(id)) {
                if (candidate.equalsIgnoreCase(name)) return app.getString(id);
            }
        }
        return name;
    }

    List<Folder> folders() {
        List<Folder> out = new ArrayList<>();
        try (Cursor c = db.getReadableDatabase().query("folders", null, null, null, null, null,
                "is_default DESC, name COLLATE NOCASE ASC")) {
            while (c.moveToNext()) {
                Folder f = new Folder();
                f.id = c.getLong(c.getColumnIndexOrThrow("id"));
                f.name = localizedSeedName(c.getString(c.getColumnIndexOrThrow("name")));
                f.color = c.getInt(c.getColumnIndexOrThrow("color"));
                f.isDefault = c.getInt(c.getColumnIndexOrThrow("is_default")) == 1;
                out.add(f);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    Map<Long, String> folderNames() {
        Map<Long, String> map = new HashMap<>();
        for (Folder f : folders()) map.put(f.id, f.name);
        return map;
    }

    Map<Long, Integer> counts() {
        Map<Long, Integer> map = new HashMap<>();
        try (Cursor c = db.getReadableDatabase().rawQuery(
                "SELECT folder_id, COUNT(*) FROM clips WHERE folder_id IS NOT NULL GROUP BY folder_id", null)) {
            while (c.moveToNext()) map.put(c.getLong(0), c.getInt(1));
        } catch (Throwable ignored) {
        }
        return map;
    }

    int total() {
        try (Cursor c = db.getReadableDatabase().rawQuery("SELECT COUNT(*) FROM clips", null)) {
            if (c.moveToFirst()) return c.getInt(0);
        } catch (Throwable ignored) {
        }
        return 0;
    }

    private Clip fromCursor(Cursor c) {
        Clip clip = new Clip();
        clip.id = c.getLong(c.getColumnIndexOrThrow("id"));
        clip.content = c.getString(c.getColumnIndexOrThrow("content"));
        int fi = c.getColumnIndexOrThrow("folder_id");
        clip.folderId = c.isNull(fi) ? null : c.getLong(fi);
        clip.type = c.getString(c.getColumnIndexOrThrow("type"));
        clip.pinned = c.getInt(c.getColumnIndexOrThrow("pinned")) == 1;
        clip.createdAt = c.getLong(c.getColumnIndexOrThrow("created_at"));
        int si = c.getColumnIndexOrThrow("source");
        clip.source = c.getString(si);
        return clip;
    }

    // -------------------------------------------------------------------- update

    void updateClip(Clip clip, String text, Long folderId) {
        String clean = text == null ? "" : text.trim();
        if (clean.isEmpty()) return;
        ContentValues v = new ContentValues();
        v.put("content", clean);
        v.put("type", U.detectType(clean));
        if (folderId == null) v.putNull("folder_id");
        else v.put("folder_id", folderId);
        try {
            db.getWritableDatabase().update("clips", v, "id = ?", new String[]{String.valueOf(clip.id)});
        } catch (Throwable ignored) {
        }
        changed();
    }

    void setPinned(Clip clip, boolean pinned) {
        ContentValues v = new ContentValues();
        v.put("pinned", pinned ? 1 : 0);
        db.getWritableDatabase().update("clips", v, "id = ?", new String[]{String.valueOf(clip.id)});
        changed();
    }

    void move(Clip clip, Long folderId) {
        ContentValues v = new ContentValues();
        if (folderId == null) v.putNull("folder_id");
        else v.put("folder_id", folderId);
        try {
            db.getWritableDatabase().update("clips", v, "id = ?", new String[]{String.valueOf(clip.id)});
        } catch (Throwable ignored) {
        }
        changed();
    }

    void delete(Clip clip) {
        db.getWritableDatabase().delete("clips", "id = ?", new String[]{String.valueOf(clip.id)});
        changed();
    }

    void restore(Clip clip) {
        ContentValues v = new ContentValues();
        v.put("id", clip.id);
        v.put("content", clip.content);
        v.put("type", clip.type);
        v.put("source", clip.source);
        v.put("pinned", clip.pinned ? 1 : 0);
        v.put("created_at", clip.createdAt);
        if (clip.folderId == null) v.putNull("folder_id");
        else v.put("folder_id", clip.folderId);
        try {
            db.getWritableDatabase().insertWithOnConflict("clips", null, v, SQLiteDatabase.CONFLICT_REPLACE);
        } catch (Throwable t) {
            v.remove("folder_id");
            try {
                db.getWritableDatabase().insertWithOnConflict("clips", null, v, SQLiteDatabase.CONFLICT_REPLACE);
            } catch (Throwable ignored) {
            }
        }
        changed();
    }

    /** Inserts n varied sample rows so the long list can be checked quickly. */
    int addSamples(int n) {
        Long work = folderByName(R.string.folder_work_name);
        Long links = folderByName(R.string.folder_links_name);
        Long otp = folderByName(R.string.folder_otp_name);
        Long notes = folderByName(R.string.folder_notes_name);
        Long def = defaultFolderRowId();
        for (int i = 1; i <= n; i++) {
            String text;
            Long folder;
            int mod = i % 5;
            if (mod == 0) {
                text = app.getString(R.string.demo_item, i);
                folder = notes != null ? notes : def;
            } else if (mod == 1) {
                text = "https://example.com/saved-link-" + i;
                folder = links != null ? links : def;
            } else if (mod == 2) {
                text = String.format(java.util.Locale.US, "%06d", 100000 + i);
                folder = otp != null ? otp : def;
            } else if (mod == 3) {
                text = String.format(java.util.Locale.US, "+84 90 123 %04d", i);
                folder = work != null ? work : def;
            } else {
                text = app.getString(R.string.demo_item, i);
                folder = work != null ? work : def;
            }
            insert(text, U.detectType(text), folder, "sample");
        }
        trim();
        changed();
        return n;
    }

    void deleteAll() {
        db.getWritableDatabase().delete("clips", null, null);
        changed();
    }

    // ------------------------------------------------------------------- folders

    boolean addFolder(String name, int color) {
        String clean = name == null ? "" : name.trim();
        if (clean.isEmpty()) {
            postMessage(app.getString(R.string.msg_folder_name_empty));
            return false;
        }
        if (folderIdByName(clean) != null) {
            postMessage(app.getString(R.string.msg_folder_exists, clean));
            return false;
        }
        ContentValues v = new ContentValues();
        v.put("name", clean);
        v.put("color", color);
        v.put("is_default", 0);
        v.put("created_at", System.currentTimeMillis());
        db.getWritableDatabase().insertWithOnConflict("folders", null, v, SQLiteDatabase.CONFLICT_IGNORE);
        changed();
        return true;
    }

    /**
     * Finds a folder typed by the user, creating it on the spot when it is new, so saving an
     * item can put it in any folder name without leaving the editor first.
     */
    Long ensureFolder(String name) {
        String clean = name == null ? "" : name.trim();
        if (clean.isEmpty()) return null;
        Long existing = folderIdByName(clean);
        if (existing != null) return existing;
        int color = U.FOLDER_COLORS[folderCount() % U.FOLDER_COLORS.length];
        ContentValues v = new ContentValues();
        v.put("name", clean);
        v.put("color", color);
        v.put("is_default", 0);
        v.put("created_at", System.currentTimeMillis());
        long id = db.getWritableDatabase().insertWithOnConflict("folders", null, v,
                SQLiteDatabase.CONFLICT_IGNORE);
        changed();
        return id > 0 ? id : folderIdByName(clean);
    }

    private int folderCount() {
        try (Cursor c = db.getReadableDatabase().rawQuery("SELECT COUNT(*) FROM folders", null)) {
            if (c.moveToFirst()) return c.getInt(0);
        } catch (Throwable ignored) {
        }
        return 0;
    }

    boolean renameFolder(Folder folder, String name) {
        String clean = name == null ? "" : name.trim();
        if (clean.isEmpty()) {
            postMessage(app.getString(R.string.msg_folder_name_empty));
            return false;
        }
        Long existing = folderIdByName(clean);
        if (existing != null && existing.longValue() != folder.id) {
            postMessage(app.getString(R.string.msg_folder_exists, clean));
            return false;
        }
        ContentValues v = new ContentValues();
        v.put("name", clean);
        db.getWritableDatabase().update("folders", v, "id = ?", new String[]{String.valueOf(folder.id)});
        changed();
        return true;
    }

    boolean deleteFolder(Folder folder) {
        if (folder.isDefault) {
            postMessage(app.getString(R.string.msg_folder_default_nodelete));
            return false;
        }
        db.getWritableDatabase().delete("folders", "id = ? AND is_default = 0",
                new String[]{String.valueOf(folder.id)});
        if (folder.id == defaultFolderIdSafe()) setDefaultFolder(null);
        changed();
        return true;
    }

    Long folderIdByName(String name) {
        try (Cursor c = db.getReadableDatabase().query("folders", new String[]{"id"},
                "name = ?", new String[]{name}, null, null, null, "1")) {
            if (c.moveToFirst()) return c.getLong(0);
        } catch (Throwable ignored) {
        }
        return null;
    }

    private Long defaultFolderRowId() {
        try (Cursor c = db.getReadableDatabase().query("folders", new String[]{"id"},
                "is_default = 1", null, null, null, null, "1")) {
            if (c.moveToFirst()) return c.getLong(0);
        } catch (Throwable ignored) {
        }
        return null;
    }

    void seedIfEmpty() {
        try (Cursor c = db.getReadableDatabase().rawQuery("SELECT COUNT(*) FROM folders", null)) {
            if (c.moveToFirst() && c.getInt(0) > 0) return;
        } catch (Throwable ignored) {
            return;
        }
        insertFolder(app.getString(R.string.folder_default_name), 0xFF4F46E5, 1);
        insertFolder(app.getString(R.string.folder_work_name), 0xFF2563EB, 0);
        insertFolder(app.getString(R.string.folder_links_name), 0xFF0284C7, 0);
        insertFolder(app.getString(R.string.folder_otp_name), 0xFFB45309, 0);
        insertFolder(app.getString(R.string.folder_notes_name), 0xFF16A34A, 0);
        changed();
    }

    private void insertFolder(String name, int color, int isDefault) {
        ContentValues v = new ContentValues();
        v.put("name", name);
        v.put("color", color);
        v.put("is_default", isDefault);
        v.put("created_at", System.currentTimeMillis());
        db.getWritableDatabase().insertWithOnConflict("folders", null, v, SQLiteDatabase.CONFLICT_IGNORE);
    }

    // ------------------------------------------------------------------ settings

    boolean autoCapture() {
        return prefs.getBoolean("auto", true);
    }

    void setAutoCapture(boolean on) {
        prefs.edit().putBoolean("auto", on).apply();
    }

    boolean monitorEnabled() {
        return prefs.getBoolean("monitor", false);
    }

    void setMonitorEnabled(boolean on) {
        prefs.edit().putBoolean("monitor", on).apply();
    }

    Long defaultFolderId() {
        long v = prefs.getLong("default_folder", -1L);
        return v < 0 ? null : v;
    }

    private long defaultFolderIdSafe() {
        return prefs.getLong("default_folder", -1L);
    }

    void setDefaultFolder(Long id) {
        prefs.edit().putLong("default_folder", id == null ? -1L : id).apply();
        changed();
    }

    // ----------------------------------------------------------------- database

    private static class Db extends SQLiteOpenHelper {
        Db(Context c) {
            super(c, DB_NAME, null, DB_VERSION);
        }

        @Override
        public void onConfigure(SQLiteDatabase db) {
            super.onConfigure(db);
            db.setForeignKeyConstraintsEnabled(true);
        }

        @Override
        public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE folders (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                    "name TEXT NOT NULL UNIQUE," +
                    "color INTEGER NOT NULL," +
                    "is_default INTEGER NOT NULL DEFAULT 0," +
                    "created_at INTEGER NOT NULL)");
            db.execSQL("CREATE TABLE clips (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                    "content TEXT NOT NULL," +
                    "folder_id INTEGER REFERENCES folders(id) ON DELETE SET NULL," +
                    "type TEXT NOT NULL," +
                    "pinned INTEGER NOT NULL DEFAULT 0," +
                    "created_at INTEGER NOT NULL," +
                    "source TEXT NOT NULL DEFAULT 'clipboard')");
            db.execSQL("CREATE INDEX idx_clips_created ON clips(created_at)");
            db.execSQL("CREATE INDEX idx_clips_folder ON clips(folder_id)");
        }

        @Override
        public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
            db.execSQL("DROP TABLE IF EXISTS clips");
            db.execSQL("DROP TABLE IF EXISTS folders");
            onCreate(db);
        }
    }
}
