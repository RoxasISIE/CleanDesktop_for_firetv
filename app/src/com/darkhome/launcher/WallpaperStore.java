package com.darkhome.launcher;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.os.FileObserver;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.WindowManager;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Wallpaper-Ordner auf dem Stick, aktuelle Auswahl und Farbregler.
 * Ordner: /sdcard/Android/data/com.cleandesktop.launcher/files/Wallpapers
 */
final class WallpaperStore {
    private WallpaperStore() { }

    static final String BUILTIN_BLACK = "builtin_black";  // Onyx
    static final String BUILTIN_DARK = "builtin_dark";    // Dunkel (Standard, wie das dunkle Claude-Design)
    enum Type { IMAGE, GIF, VIDEO }

    static final class Entry {
        String id, name;
        File file;          // null bei eingebauten Wallpapern
        Type type;
        boolean builtin;
        boolean solid;      // reine Farbflaeche (Onyx/Dunkel)
        int color;
        long modified;
    }

    private static Entry solid(String id, String name, int color) {
        Entry e = new Entry();
        e.id = id; e.name = name; e.type = Type.IMAGE; e.builtin = true; e.solid = true; e.color = color;
        return e;
    }

    interface Listener { void onWallpapersChanged(); }

    private static final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static FileObserver observer;

    // ---- Ordner & Dateien ----------------------------------------------------

    static File dir(Context c) {
        File base = c.getExternalFilesDir(null);
        if (base == null) base = c.getFilesDir();
        File d = new File(base, "Wallpapers");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    static Type typeOf(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        int dot = n.lastIndexOf('.');
        if (dot < 0) return null;
        String ext = n.substring(dot + 1);
        switch (ext) {
            case "jpg": case "jpeg": case "png": case "webp": case "bmp": case "heic": case "heif":
                return Type.IMAGE;
            case "gif":
                return Type.GIF;
            case "mp4": case "m4v": case "webm": case "mkv": case "3gp": case "mov":
                return Type.VIDEO;
            default:
                return null;
        }
    }

    /** Erlaubte, ungefaehrliche Dateinamen: keine Pfade, keine versteckten Dateien. */
    static boolean safeName(String name) {
        if (name == null || name.isEmpty() || name.length() > 160) return false;
        if (name.startsWith(".") || name.contains("/") || name.contains("\\") || name.contains("..")) return false;
        for (char ch : name.toCharArray()) if (ch < 32 || ch == ':' || ch == '*' || ch == '?' || ch == '"' || ch == '<' || ch == '>' || ch == '|') return false;
        return typeOf(name) != null;
    }

    /** "CoolWallpaper.jpg" -> "CoolWallpaper" */
    static String displayName(String file) {
        int dot = file.lastIndexOf('.');
        return dot > 0 ? file.substring(0, dot) : file;
    }

    static List<Entry> list(Context c) {
        List<Entry> out = new ArrayList<>();
        out.add(solid(BUILTIN_DARK, "Dunkel", 0xFF262624));   // Standard
        out.add(solid(BUILTIN_BLACK, "Onyx", 0xFF000000));

        File[] files = dir(c).listFiles();
        if (files == null) return out;
        List<File> fl = new ArrayList<>(Arrays.asList(files));
        Collections.sort(fl, (x, y) -> Long.compare(y.lastModified(), x.lastModified()));
        for (File f : fl) {
            if (!f.isFile() || f.length() == 0 || !safeName(f.getName())) continue;
            Entry e = new Entry();
            e.id = "file:" + f.getName();
            e.name = displayName(f.getName());
            e.file = f;
            e.type = typeOf(f.getName());
            e.modified = f.lastModified();
            out.add(e);
        }
        return out;
    }

    static Entry current(Context c) {
        String id = prefs(c).getString("wp", BUILTIN_DARK);
        for (Entry e : list(c)) if (e.id.equals(id)) return e;
        return list(c).get(0);   // Datei geloescht -> Standard (Dunkel)
    }



    static void select(Context c, String id) {
        prefs(c).edit().putString("wp", id).apply();
        notifyChanged();
    }



    static int[] physicalSize(Context c) {
        Display.Mode m = ((WindowManager) c.getSystemService(Context.WINDOW_SERVICE)).getDefaultDisplay().getMode();
        return new int[]{Math.max(m.getPhysicalWidth(), m.getPhysicalHeight()), Math.min(m.getPhysicalWidth(), m.getPhysicalHeight())};
    }

    // ---- Regler ---------------------------------------------------------------

    static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences("darkhome", Context.MODE_PRIVATE);
    }

    // Anpassungen gelten pro Wallpaper. Ohne eigene Werte gelten die alten, gemeinsamen Werte.
    private static float f(Context c, String key, String id, float def) {
        SharedPreferences p = prefs(c);
        return p.getFloat(key + ":" + id, p.getFloat(key, def));
    }
    static String curId(Context c) { return current(c).id; }

    /** -1 … +1 */
    static float brightness(Context c, String id) { return f(c, "wp_bri", id, 0f); }
    static float contrast(Context c, String id)   { return f(c, "wp_con", id, 0f); }
    static float saturation(Context c, String id) { return f(c, "wp_sat", id, 0f); }
    /** 0.25 … 2.0 */
    static float speed(Context c, String id)      { return f(c, "wp_spd", id, 1f); }
    static float brightness(Context c) { return brightness(c, curId(c)); }
    static float contrast(Context c)   { return contrast(c, curId(c)); }
    static float saturation(Context c) { return saturation(c, curId(c)); }
    static float speed(Context c)      { return speed(c, curId(c)); }

    static void setAdjust(Context c, String id, float bri, float con, float sat, float spd) {
        prefs(c).edit().putFloat("wp_bri:" + id, bri).putFloat("wp_con:" + id, con)
                .putFloat("wp_sat:" + id, sat).putFloat("wp_spd:" + id, spd).apply();
    }

    // ---- Favoriten & Filter -------------------------------------------------------

    static java.util.Set<String> favorites(Context c) {
        return new java.util.HashSet<>(prefs(c).getStringSet("wp_favs", new java.util.HashSet<>()));
    }

    static boolean isFavorite(Context c, String id) { return favorites(c).contains(id); }

    static void setFavorite(Context c, String id, boolean fav) {
        java.util.Set<String> s = favorites(c);
        if (fav) s.add(id); else s.remove(id);
        prefs(c).edit().putStringSet("wp_favs", s).apply();
    }

    /** 0 = kein Filter, 1 = nur Bilder, 2 = nur Videos/GIFs */
    static final int FILTER_ALL = 0, FILTER_IMAGES = 1, FILTER_VIDEOS = 2;
    static int filterMode(Context c) { return prefs(c).getInt("wp_filter", FILTER_ALL); }
    static void setFilterMode(Context c, int m) { prefs(c).edit().putInt("wp_filter", m).apply(); }

    static boolean matchesFilter(Entry e, int mode) {
        if (mode == FILTER_IMAGES) return e.type == Type.IMAGE;
        if (mode == FILTER_VIDEOS) return e.type == Type.VIDEO || e.type == Type.GIF;
        return true;
    }

    /** Video-Ton pro Wallpaper: Lautstaerke 0 … 1, standardmaessig stumm. */
    static float volume(Context c, String id) { return f(c, "wp_vol", id, 0.5f); }
    static boolean muted(Context c, String id) {
        SharedPreferences p = prefs(c);
        return p.getBoolean("wp_mute:" + id, p.getBoolean("wp_mute", true));
    }
    static float volume(Context c) { return volume(c, curId(c)); }
    static boolean muted(Context c) { return muted(c, curId(c)); }
    static void setAudio(Context c, String id, float vol, boolean mute) {
        prefs(c).edit().putFloat("wp_vol:" + id, vol).putBoolean("wp_mute:" + id, mute).apply();
    }

    static ColorMatrixColorFilter filter(Context c) { return filter(c, curId(c)); }
    static ColorMatrixColorFilter filter(Context c, String id) {
        return filter(brightness(c, id), contrast(c, id), saturation(c, id));
    }

    static ColorMatrixColorFilter filter(float bri, float con, float sat) {
        ColorMatrix m = new ColorMatrix();
        m.setSaturation(Math.max(0f, 1f + sat));
        float scale = 1f + con, shift = 128f * (1f - scale) + bri * 110f;
        ColorMatrix cb = new ColorMatrix(new float[]{
                scale, 0, 0, 0, shift,
                0, scale, 0, 0, shift,
                0, 0, scale, 0, shift,
                0, 0, 0, 1, 0});
        m.postConcat(cb);
        return new ColorMatrixColorFilter(m);
    }

    // ---- Aenderungen melden -----------------------------------------------------

    static void addListener(Listener l) { listeners.add(l); }
    static void removeListener(Listener l) { listeners.remove(l); }

    private static final Runnable fire = () -> { for (Listener l : listeners) l.onWallpapersChanged(); };

    /** Gebuendelt melden (viele Dateiereignisse beim Kopieren = ein Refresh). */
    static void notifyChanged() {
        main.removeCallbacks(fire);
        main.postDelayed(fire, 600);
    }

    /** Ueberwacht den Ordner: neue/geloeschte Dateien loesen automatisch einen Refresh aus. */
    @SuppressWarnings("deprecation")
    static synchronized void watch(Context c) {
        if (observer != null) return;
        File d = dir(c);
        observer = new FileObserver(d.getAbsolutePath(),
                FileObserver.CLOSE_WRITE | FileObserver.MOVED_TO | FileObserver.MOVED_FROM
                        | FileObserver.DELETE | FileObserver.CREATE) {
            @Override public void onEvent(int event, String path) {
                if (path != null && !path.startsWith(".")) notifyChanged();
            }
        };
        observer.startWatching();
    }
}
