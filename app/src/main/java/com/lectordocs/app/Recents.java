package com.lectordocs.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Lista de documentos abiertos recientemente (guardada en el teléfono, nunca sale de él). */
final class Recents {
    private Recents() {}

    static final int MAX = 40;

    static final class Item {
        String uri, name, kind;
        long time;
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("lector", Context.MODE_PRIVATE);
    }

    static List<Item> load(Context c) {
        List<Item> list = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs(c).getString("recents", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Item it = new Item();
                it.uri = o.getString("uri");
                it.name = o.optString("name", "Documento");
                it.kind = o.optString("kind", "");
                it.time = o.optLong("time", 0);
                list.add(it);
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    private static void save(Context c, List<Item> list) {
        JSONArray a = new JSONArray();
        try {
            for (Item it : list) {
                JSONObject o = new JSONObject();
                o.put("uri", it.uri);
                o.put("name", it.name);
                o.put("kind", it.kind);
                o.put("time", it.time);
                a.put(o);
            }
        } catch (Exception ignored) {
        }
        prefs(c).edit().putString("recents", a.toString()).apply();
    }

    static void add(Context c, String uri, String name, String kind) {
        List<Item> list = load(c);
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).uri.equals(uri)) list.remove(i);
        }
        Item it = new Item();
        it.uri = uri;
        it.name = name;
        it.kind = kind;
        it.time = System.currentTimeMillis();
        list.add(0, it);
        while (list.size() > MAX) list.remove(list.size() - 1);
        save(c, list);
    }

    static void remove(Context c, String uri) {
        List<Item> list = load(c);
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).uri.equals(uri)) list.remove(i);
        }
        save(c, list);
    }

    static void clear(Context c) {
        save(c, new ArrayList<>());
    }
}
