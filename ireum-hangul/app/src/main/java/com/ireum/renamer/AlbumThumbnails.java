package com.ireum.renamer;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore.Images.Thumbnails;
import android.util.LruCache;
import android.util.Size;
import android.widget.ImageView;

import java.io.IOException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

final class AlbumThumbnails {
    private final ContentResolver resolver;
    private final int side;
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(3, 3, 0, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>());
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<AlbumLibrary.Photo, Bitmap> cache;
    private volatile boolean closed;

    AlbumThumbnails(ContentResolver resolver, int side) {
        this.resolver = resolver;
        this.side = Math.min(384, Math.max(128, side));
        int budget = (int) Math.min(32L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 8);
        cache = new LruCache<AlbumLibrary.Photo, Bitmap>(budget) {
            @Override protected int sizeOf(AlbumLibrary.Photo key, Bitmap value) {
                return value.getAllocationByteCount();
            }
        };
    }

    void show(ImageView view, AlbumLibrary.Photo photo) {
        clear(view);
        Bitmap cached = cache.get(photo);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        Request job = new Request(view, photo);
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

    private final class Request implements Runnable {
        final ImageView target;
        final AlbumLibrary.Photo photo;
        final CancellationSignal stop = new CancellationSignal();

        Request(ImageView target, AlbumLibrary.Photo photo) {
            this.target = target;
            this.photo = photo;
        }

        @Override public void run() {
            if (closed || stop.isCanceled()) {
                return;
            }
            Bitmap result = null;
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    result = resolver.loadThumbnail(photo.uri(), new Size(side, side), stop);
                } else {
                    result = Thumbnails.getThumbnail(resolver, photo.id, Thumbnails.MINI_KIND, new BitmapFactory.Options());
                }
            } catch (IOException | RuntimeException ignored) {
                // A disappearing or inaccessible item should not interrupt the rest of the album.
            }
            if (closed || stop.isCanceled()) {
                return;
            }
            Bitmap image = result;
            if (image != null) {
                cache.put(photo, image);
            }
            main.post(() -> {
                if (!closed && target.getTag() == this) {
                    target.setTag(null);
                    if (image != null) {
                        target.setImageBitmap(image);
                    } else {
                        target.setImageResource(android.R.drawable.ic_menu_gallery);
                    }
                }
            });
        }
    }
}
