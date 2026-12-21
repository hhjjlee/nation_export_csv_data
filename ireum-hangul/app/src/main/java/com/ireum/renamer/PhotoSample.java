package com.ireum.renamer;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** AI에 보낼 사진을 줄인다. 원본은 건드리지 않고, 긴 변을 {@link #MAX_SIDE} 이하로 줄인 JPEG만 만든다. */
final class PhotoSample {
    static final int MAX_SIDE = 1280;

    private PhotoSample() { }

    /** 긴 변이 [maxSide] 이하가 되도록 하는 2의 거듭제곱 축소 배율. */
    static int sampleSize(int width, int height, int maxSide) {
        int size = 1;
        int longSide = Math.max(width, height);
        while (longSide / (size * 2) >= maxSide) size *= 2;
        return size;
    }

    /** 모양을 지키면서 긴 변을 [maxSide] 이하로 맞춘 {가로, 세로}. 작은 사진은 그대로 둔다. */
    static int[] fit(int width, int height, int maxSide) {
        int longSide = Math.max(width, height);
        if (longSide <= maxSide) return new int[] {width, height};
        return new int[] {Math.max(1, Math.round(width * (float) maxSide / longSide)),
                Math.max(1, Math.round(height * (float) maxSide / longSide))};
    }

    static byte[] jpeg(ContentResolver resolver, Uri uri) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = resolver.openInputStream(uri)) {
            if (in == null) throw new IOException("사진을 열 수 없어요.");
            BitmapFactory.decodeStream(in, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new IOException("사진을 읽을 수 없어요.");
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, MAX_SIDE);
        Bitmap bitmap;
        try (InputStream in = resolver.openInputStream(uri)) {
            if (in == null) throw new IOException("사진을 열 수 없어요.");
            bitmap = BitmapFactory.decodeStream(in, null, options);
        }
        if (bitmap == null) throw new IOException("사진을 읽을 수 없어요.");
        int[] size = fit(bitmap.getWidth(), bitmap.getHeight(), MAX_SIDE);
        if (size[0] != bitmap.getWidth() || size[1] != bitmap.getHeight()) {
            Bitmap scaled = Bitmap.createScaledBitmap(bitmap, size[0], size[1], true);
            if (scaled != bitmap) bitmap.recycle();
            bitmap = scaled;
        }
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out);
            return out.toByteArray();
        } finally {
            bitmap.recycle();
        }
    }
}
