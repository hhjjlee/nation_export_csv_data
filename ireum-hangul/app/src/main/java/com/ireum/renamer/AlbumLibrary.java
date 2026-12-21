package com.ireum.renamer;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.CancellationSignal;
import android.provider.MediaStore;
import android.provider.MediaStore.Images.Media;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

final class AlbumLibrary {
    static final class Album {
        final String key;
        final String title;
        final Uri collection;
        final List<Photo> photos = new ArrayList<>();

        Album(String key, String title, Uri collection) {
            this.key = key;
            this.title = title;
            this.collection = collection;
        }
    }

    static final class Photo {
        final Album album;
        final long id;
        final String name;
        final long time;
        final int day;
        final long size;
        final int width;
        final int height;

        Photo(Album album, long id, String name, long time, TimeZone zone, long size, int width, int height) {
            this.album = album;
            this.id = id;
            this.name = name;
            this.time = time;
            day = localDay(time, zone);
            this.size = size;
            this.width = width;
            this.height = height;
        }

        Uri uri() {
            return ContentUris.withAppendedId(album.collection, id);
        }
    }

    final Album all = new Album("", "전체", Media.EXTERNAL_CONTENT_URI);
    final List<Album> albums = new ArrayList<>();

    static int localDay(long time, TimeZone zone) {
        return (int) ((time + zone.getOffset(time)) / 86_400_000L);
    }

    static AlbumLibrary read(ContentResolver resolver, CancellationSignal stop) {
        AlbumLibrary library = new AlbumLibrary();
        Map<String, Album> buckets = new HashMap<>();
        TimeZone zone = TimeZone.getDefault();
        List<String> columns = new ArrayList<>();
        Collections.addAll(columns, Media._ID, Media.DISPLAY_NAME, Media.BUCKET_ID, Media.BUCKET_DISPLAY_NAME,
                Media.DATE_TAKEN, Media.DATE_ADDED, Media.SIZE, Media.WIDTH, Media.HEIGHT);
        if (Build.VERSION.SDK_INT >= 29) {
            columns.add(MediaStore.MediaColumns.VOLUME_NAME);
        }
        try (Cursor cursor = resolver.query(Media.EXTERNAL_CONTENT_URI, columns.toArray(new String[0]),
                null, null, null, stop)) {
            if (cursor == null) {
                throw new IllegalStateException("사진 보관함을 열 수 없어요.");
            }
            while (cursor.moveToNext()) {
                stop.throwIfCanceled();
                long id = cursor.getLong(0);
                String name = cursor.getString(1);
                String bucketName = cursor.getString(3);
                String volume = Build.VERSION.SDK_INT >= 29 ? cursor.getString(9) : null;
                String key = volume + "/" + (cursor.isNull(2) ? bucketName : cursor.getString(2));
                Album album = buckets.get(key);
                if (album == null) {
                    String title = bucketName == null || bucketName.isEmpty() ? "기타" : bucketName;
                    Uri source = volume == null ? Media.EXTERNAL_CONTENT_URI : Media.getContentUri(volume);
                    album = new Album(key, title, source);
                    buckets.put(key, album);
                }
                long time = cursor.getLong(4);
                if (time <= 0) {
                    time = cursor.getLong(5) * 1000L;
                }
                library.all.photos.add(new Photo(album, id, name == null ? "사진 " + id : name, time, zone,
                        cursor.getLong(6), cursor.getInt(7), cursor.getInt(8)));
            }
        }
        Collections.sort(library.all.photos, (left, right) -> {
            int timeOrder = Long.compare(right.time, left.time);
            return timeOrder == 0 ? Long.compare(right.id, left.id) : timeOrder;
        });
        library.albums.add(library.all);
        for (Photo photo : library.all.photos) {
            if (photo.album.photos.isEmpty()) {
                library.albums.add(photo.album);
            }
            photo.album.photos.add(photo);
        }
        return library;
    }
}
