package com.ireum.renamer;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;

public final class OperationService extends Service {
    private static final String CHANNEL = "file_operations";
    private static final int ONGOING = 401;
    private static final int RESULT = 402;
    private static final long UPDATE_INTERVAL_MS = 500L;

    private RenameApplication app;
    private RenameSession session;
    private NotificationManager notifications;
    private PendingIntent openApp;
    private RenameSession.Activity lastActivity;
    private long lastNotification;
    private int latestStartId;

    static boolean hasWork(RenameSession session) {
        if (session == null) {
            return false;
        }
        RenameSession.Activity activity = session.activity;
        return activity == RenameSession.Activity.TRANSLATING
                || activity == RenameSession.Activity.NAMING
                || activity == RenameSession.Activity.MODEL_DOWNLOAD
                || activity == RenameSession.Activity.RENAMING
                || activity == RenameSession.Activity.COPYING;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        app = (RenameApplication) getApplication();
        session = app.session();
        notifications = getSystemService(NotificationManager.class);
        if (Build.VERSION.SDK_INT >= 26) {
            notifications.createNotificationChannel(new NotificationChannel(
                    CHANNEL, "파일 작업과 번역", NotificationManager.IMPORTANCE_LOW));
        }
        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        openApp = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        latestStartId = startId;
        app.attach(this);
        // A small batch may already have finished while Android was creating the service.
        // Fulfill startForegroundService's contract before stopping even in this case.
        try {
            Notification notification = progressNotification();
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(ONGOING, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(ONGOING, notification);
            }
        } catch (IllegalStateException | SecurityException error) {
            Log.w("OperationService", "Foreground execution unavailable", error);
            app.detach(this);
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        if (hasWork(session)) {
            notifications.cancel(RESULT);
        } else {
            stopOperation();
        }
        // Replaying a partially committed file batch could create duplicate copies.
        return START_NOT_STICKY;
    }

    void refresh() {
        if (!hasWork(session)) {
            boolean report = session.listener == null && session.activity == null;
            stopOperation();
            if (report && canNotify()) {
                String message = session.notice == null ? "앱에서 처리 결과를 확인하세요." : session.notice;
                notifications.notify(RESULT, builder("이름한글", message).setAutoCancel(true).build());
            }
            return;
        }
        if (session.activity != lastActivity
                || SystemClock.elapsedRealtime() - lastNotification >= UPDATE_INTERVAL_MS) {
            if (canNotify()) {
                notifications.notify(ONGOING, progressNotification());
            }
        }
    }

    private Notification progressNotification() {
        lastActivity = session.activity;
        lastNotification = SystemClock.elapsedRealtime();
        String title = "이름한글";
        if (lastActivity == RenameSession.Activity.TRANSLATING) {
            title = "파일 이름 번역 중";
        } else if (lastActivity == RenameSession.Activity.NAMING) {
            title = "사진 내용으로 이름 짓는 중";
        } else if (lastActivity == RenameSession.Activity.MODEL_DOWNLOAD) {
            title = "번역 모델 다운로드 중";
        } else if (lastActivity == RenameSession.Activity.RENAMING) {
            title = "원본 이름 수정 중";
        } else if (lastActivity == RenameSession.Activity.COPYING) {
            title = "사본 저장 중";
        }
        String message = lastActivity == RenameSession.Activity.MODEL_DOWNLOAD
                ? session.progress + "%" : session.progress + " / " + session.total + "개 처리됨";
        return builder(title, message)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setOngoing(true)
                .setProgress(session.total, session.progress, session.total <= 0)
                .build();
    }

    private boolean canNotify() {
        return Build.VERSION.SDK_INT < 33
                || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    @SuppressWarnings("deprecation")
    private Notification.Builder builder(String title, String message) {
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        return builder.setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(message)
                .setContentIntent(openApp)
                .setOnlyAlertOnce(true)
                .setShowWhen(false);
    }

    @SuppressWarnings("deprecation")
    private void stopOperation() {
        app.detach(this);
        if (Build.VERSION.SDK_INT >= 24) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
        stopSelf(latestStartId);
    }

    @Override
    public void onTimeout(int startId, int foregroundServiceType) {
        stopOperation();
        session.backgroundTimedOut();
    }

    @Override
    public void onDestroy() {
        app.detach(this);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
