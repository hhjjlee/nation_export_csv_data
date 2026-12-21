package com.ireum.renamer;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 원본 이름을 바꾼 기록. 최근 {@link #LIMIT}개만 남기고, 되돌리기 목록의 바탕이 된다.
 * [Entry.time]은 그 작업을 시작한 시각이라 한 번에 바꾼 파일은 모두 같은 값을 가진다.
 */
final class RenameHistory {
    static final int LIMIT = 2000;

    /** 한 파일의 이름 변경 한 번. [uri]는 바꾼 뒤에 그 파일을 다시 찾을 수 있는 주소다. */
    static final class Entry {
        final long time;
        final String uri;
        final String oldName;
        final String newName;

        Entry(long time, String uri, String oldName, String newName) {
            this.time = time;
            this.uri = uri;
            this.oldName = oldName;
            this.newName = newName;
        }

        /**
         * 되돌릴 때 제안할 옛 이름(확장자 제외). 파일의 지금 이름이 이 기록의 새 이름과 다르거나
         * (그 뒤에 또 바꿨거나 다른 파일), 이름만 바꿔서는 되돌릴 수 없으면 null이다.
         */
        String undoStem(String currentName) {
            if (currentName == null || !currentName.equals(newName) || oldName.equals(newName)) return null;
            String extension = FilenameRules.extension(newName);
            if (!extension.equals(FilenameRules.extension(oldName))) return null;
            String stem = FilenameRules.stem(oldName);
            return FilenameRules.validationError(stem, extension) == null ? stem : null;
        }

        @Override public boolean equals(Object other) {
            if (!(other instanceof Entry)) return false;
            Entry entry = (Entry) other;
            return time == entry.time && uri.equals(entry.uri) && oldName.equals(entry.oldName)
                    && newName.equals(entry.newName);
        }

        @Override public int hashCode() {
            return (int) (time * 31) ^ uri.hashCode() ^ oldName.hashCode() ^ newName.hashCode();
        }
    }

    interface Store {
        String load();
        void save(String value);
    }

    private final Store store;

    RenameHistory(Store store) {
        this.store = store;
    }

    /** 최근 것이 앞에 온다. */
    synchronized List<Entry> list() {
        List<Entry> entries = new ArrayList<>();
        try {
            String raw = store.load();
            JSONArray array = new JSONArray(raw == null || raw.isEmpty() ? "[]" : raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.getJSONObject(i);
                entries.add(new Entry(item.getLong("t"), item.getString("u"), item.getString("o"), item.getString("n")));
            }
        } catch (JSONException broken) {
            return new ArrayList<>();
        }
        return entries;
    }

    void add(Entry entry) {
        addAll(Collections.singletonList(entry));
    }

    /** 한 번에 바꾼 파일들을 순서대로 넣는다. 마지막 것이 가장 최근이 된다. */
    synchronized void addAll(List<Entry> added) {
        if (added.isEmpty()) return;
        List<Entry> entries = list();
        for (Entry entry : added) entries.add(0, entry);
        if (entries.size() > LIMIT) entries = new ArrayList<>(entries.subList(0, LIMIT));
        write(entries);
    }

    synchronized void clear() {
        write(Collections.<Entry>emptyList());
    }

    /** 한 번의 작업(같은 시각)으로 바꾼 파일끼리 묶는다. 최근 작업이 앞에 온다. */
    static List<List<Entry>> batches(List<Entry> entries) {
        List<List<Entry>> batches = new ArrayList<>();
        List<Entry> current = null;
        for (Entry entry : entries) {
            if (current == null || current.get(0).time != entry.time) {
                current = new ArrayList<>();
                batches.add(current);
            }
            current.add(entry);
        }
        return batches;
    }

    private void write(List<Entry> entries) {
        JSONArray array = new JSONArray();
        try {
            for (Entry entry : entries) {
                array.put(new JSONObject().put("t", entry.time).put("u", entry.uri)
                        .put("o", entry.oldName).put("n", entry.newName));
            }
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
        store.save(array.toString());
    }
}
