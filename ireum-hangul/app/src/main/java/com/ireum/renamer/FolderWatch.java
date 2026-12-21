package com.ireum.renamer;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore.Images.Media;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 폴더 자동 정리: 고른 사진 폴더에 새 사진이 생기면 알림을 띄운다. 이름은 알림을 눌러 미리보기에서 확인한 뒤에만 바뀐다.
 * 안드로이드 7(API 24)부터 쓰는 "사진 보관함이 바뀌면 깨우기" 작업으로 동작해, 앱을 열어 두지 않아도 된다.
 */
final class FolderWatch {
    static final String ACTION_OPEN = "com.ireum.renamer.album.FOLDER_WATCH";
    static final int LIMIT = 200;
    static final String TEXT = "눌러서 한글 이름을 지어요. 적용은 확인한 뒤에 해요.";
    private static final int JOB = 4701;
    private static final int NOTICE = 4702;
    private static final String CHANNEL = "folder_watch";
    private static final String PREFS = "folder_watch";

    static final class Folder {
        final String id;
        final String name;
        final int count;

        Folder(String id, String name, int count) {
            this.id = id;
            this.name = name;
            this.count = count;
        }
    }

    private FolderWatch() { }

    static boolean supported(int sdk) {
        return sdk >= 24;
    }

    static String selection(int folders) {
        StringBuilder marks = new StringBuilder();
        for (int i = 0; i < folders; i++) marks.append(i == 0 ? "?" : ",?");
        return Media.BUCKET_ID + " IN (" + marks + ") AND " + Media.DATE_ADDED + " > ?";
    }

    static String[] arguments(Set<String> folders, long sinceSeconds) {
        List<String> args = new ArrayList<>(folders);
        args.add(Long.toString(sinceSeconds));
        return args.toArray(new String[0]);
    }

    static String title(int count) {
        return "새 사진 " + count + "장";
    }

    static boolean enabled(Context context) {
        return prefs(context).getBoolean("enabled", false) && !folders(context).isEmpty();
    }

    static Set<String> folders(Context context) {
        return new HashSet<>(prefs(context).getStringSet("buckets", Collections.emptySet()));
    }

    /** 켜면 지금부터 생기는 사진만 본다. */
    static void enable(Context context, Set<String> folders) {
        prefs(context).edit().putBoolean("enabled", !folders.isEmpty())
                .putStringSet("buckets", new HashSet<>(folders))
                .putLong("since", System.currentTimeMillis() / 1000).apply();
        schedule(context);
    }

    static void disable(Context context) {
        prefs(context).edit().putBoolean("enabled", false).apply();
        if (supported(Build.VERSION.SDK_INT)) {
            JobScheduler jobs = context.getSystemService(JobScheduler.class);
            if (jobs != null) jobs.cancel(JOB);
        }
        context.getSystemService(NotificationManager.class).cancel(NOTICE);
    }

    static boolean canRead(Context context) {
        String permission = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_IMAGES
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    /** 사진 보관함이 바뀌면 깨워 달라고 한다. 한 번 깨우면 끝나므로 깨어날 때마다 다시 건다. */
    static void schedule(Context context) {
        if (Build.VERSION.SDK_INT < 24 || !enabled(context)) return;
        JobScheduler jobs = context.getSystemService(JobScheduler.class);
        if (jobs == null) return;
        JobInfo job = new JobInfo.Builder(JOB, new ComponentName(context, FolderWatchJob.class))
                .addTriggerContentUri(new JobInfo.TriggerContentUri(Media.EXTERNAL_CONTENT_URI,
                        JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
                .setTriggerContentUpdateDelay(5_000)
                .setTriggerContentMaxDelay(60_000)
                .build();
        try {
            jobs.schedule(job);
        } catch (RuntimeException ignored) {
            // 작업을 더 걸 수 없는 상태면 다음에 앱을 열 때 다시 건다.
        }
    }

    /** 마지막으로 확인한 뒤 고른 폴더에 생긴 사진(최근 것부터 [LIMIT]장). */
    static List<Uri> newPhotos(Context context) {
        List<Uri> found = new ArrayList<>();
        Set<String> folders = folders(context);
        if (folders.isEmpty() || !canRead(context)) return found;
        long since = prefs(context).getLong("since", System.currentTimeMillis() / 1000);
        try (Cursor cursor = context.getContentResolver().query(Media.EXTERNAL_CONTENT_URI,
                new String[]{Media._ID}, selection(folders.size()), arguments(folders, since),
                Media.DATE_ADDED + " DESC")) {
            while (cursor != null && cursor.moveToNext() && found.size() < LIMIT) {
                found.add(ContentUris.withAppendedId(Media.EXTERNAL_CONTENT_URI, cursor.getLong(0)));
            }
        } catch (RuntimeException ignored) {
            // 권한이 바뀌었거나 보관함이 잠시 잠겨 있으면 다음에 다시 본다.
        }
        Collections.reverse(found);
        return found;
    }

    /** 알림을 눌러 목록에 올렸으면 그 뒤에 생기는 사진만 다시 센다. */
    static void markSeen(Context context) {
        prefs(context).edit().putLong("since", System.currentTimeMillis() / 1000).apply();
        context.getSystemService(NotificationManager.class).cancel(NOTICE);
    }

    static void check(Context context) {
        if (!enabled(context)) return;
        List<Uri> photos = newPhotos(context);
        NotificationManager notices = context.getSystemService(NotificationManager.class);
        if (photos.isEmpty()) {
            notices.cancel(NOTICE);
            return;
        }
        if (Build.VERSION.SDK_INT >= 26) {
            notices.createNotificationChannel(new NotificationChannel(CHANNEL, "폴더 자동 정리",
                    NotificationManager.IMPORTANCE_DEFAULT));
        }
        Intent open = new Intent(context, MainActivity.class).setAction(ACTION_OPEN)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent tap = PendingIntent.getActivity(context, NOTICE, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(context, CHANNEL) : new Notification.Builder(context);
        builder.setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title(photos.size()))
                .setContentText(TEXT)
                .setContentIntent(tap)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true);
        try {
            notices.notify(NOTICE, builder.build());
        } catch (SecurityException ignored) {
            // 알림이 꺼져 있으면 앱을 열 때 목록에 올린다.
        }
    }

    /** 사진이 있는 폴더 목록(사진 많은 순). */
    static List<Folder> list(ContentResolver resolver) {
        Map<String, String> names = new LinkedHashMap<>();
        Map<String, Integer> counts = new LinkedHashMap<>();
        try (Cursor cursor = resolver.query(Media.EXTERNAL_CONTENT_URI,
                new String[]{Media.BUCKET_ID, Media.BUCKET_DISPLAY_NAME}, null, null, null)) {
            while (cursor != null && cursor.moveToNext()) {
                if (cursor.isNull(0)) continue;
                String id = cursor.getString(0);
                String name = cursor.getString(1);
                names.put(id, name == null || name.isEmpty() ? "기타" : name);
                Integer count = counts.get(id);
                counts.put(id, count == null ? 1 : count + 1);
            }
        }
        List<Folder> folders = new ArrayList<>();
        for (Map.Entry<String, String> entry : names.entrySet()) {
            folders.add(new Folder(entry.getKey(), entry.getValue(), counts.get(entry.getKey())));
        }
        Collections.sort(folders, (a, b) -> Integer.compare(b.count, a.count));
        return folders;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
