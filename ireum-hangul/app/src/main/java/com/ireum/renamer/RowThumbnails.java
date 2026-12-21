package com.ireum.renamer;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.util.Size;
import android.widget.ImageView;

import java.io.InputStream;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** 작업 목록의 그리드·사진형에서 쓰는 작은 그림. 파일마다 한 번만 읽고 메모리에 잠시 둔다. */
final class RowThumbnails {
    private final ContentResolver resolver;
    private final int side;
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>());
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<Uri, Bitmap> cache;
    private volatile boolean closed;

    RowThumbnails(ContentResolver resolver, int side) {
        this.resolver = resolver;
        this.side = Math.min(640, Math.max(128, side));
        int budget = (int) Math.min(24L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 10);
        cache = new LruCache<Uri, Bitmap>(budget) {
            @Override protected int sizeOf(Uri key, Bitmap value) {
                return value.getAllocationByteCount();
            }
        };
    }

    void show(ImageView view, Uri primary, Uri backup) {
        Request old = (Request) view.getTag();
        if (old != null && old.primary.equals(primary)) return;
        clear(view);
        Bitmap cached = cache.get(primary);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        Request job = new Request(view, primary, backup);
        view.setTag(job);
        workers.execute(job);
    }

    void clear(ImageView view) {
        Request job = (Request) view.getTag();
        if (job != null) {
            view.setTag(null);
            workers.remove(job);
            job.stop.cancel();
        }
        view.setImageDrawable(null);
    }

    void close() {
        closed = true;
        workers.shutdownNow();
        main.removeCallbacksAndMessages(null);
        cache.evictAll();
    }

    private Bitmap load(Uri uri, CancellationSignal stop) {
        if (uri == null) return null;
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                Bitmap thumb = resolver.loadThumbnail(uri, new Size(side, side), stop);
                if (thumb != null) return thumb;
            } catch (Exception ignored) {
                // 미리보기를 주지 않는 저장소도 있다. 아래에서 직접 줄여 읽는다.
            }
        }
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = resolver.openInputStream(uri)) {
                BitmapFactory.decodeStream(in, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || stop.isCanceled()) return null;
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = PhotoSample.sampleSize(bounds.outWidth, bounds.outHeight, side);
            try (InputStream in = resolver.openInputStream(uri)) {
                return BitmapFactory.decodeStream(in, null, options);
            }
        } catch (Exception | OutOfMemoryError ignored) {
            return null;
        }
    }

    private final class Request implements Runnable {
        final ImageView target;
        final Uri primary;
        final Uri backup;
        final CancellationSignal stop = new CancellationSignal();

        Request(ImageView target, Uri primary, Uri backup) {
            this.target = target;
            this.primary = primary;
            this.backup = backup;
        }

        @Override public void run() {
            if (closed || stop.isCanceled()) return;
            Bitmap result = load(primary, stop);
            if (result == null && backup != null && !backup.equals(primary) && !stop.isCanceled()) {
                result = load(backup, stop);
            }
            if (closed || stop.isCanceled()) return;
            Bitmap image = result;
            if (image != null) cache.put(primary, image);
            main.post(() -> {
                if (!closed && target.getTag() == this) {
                    if (image != null) target.setImageBitmap(image);
                    else target.setImageResource(android.R.drawable.ic_menu_gallery);
                }
            });
        }
    }
}
