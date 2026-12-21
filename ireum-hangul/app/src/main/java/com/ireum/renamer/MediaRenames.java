package com.ireum.renamer;

import android.app.PendingIntent;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Process;
import android.provider.DocumentsContract;
import android.provider.MediaStore;

import java.io.IOException;
import java.util.Collection;
import java.util.List;

final class MediaRenames {
    private static final String MEDIA_DOCUMENTS = "com.android.providers.media.documents";
    private static final String DOWNLOAD_DOCUMENTS = "com.android.providers.downloads.documents";

    private MediaRenames() { }

    static Uri resolve(Context context, Uri source) {
        if (!ContentResolver.SCHEME_CONTENT.equals(source.getScheme())) {
            return null;
        }
        String authority = source.getAuthority();
        ContentResolver resolver = context.getContentResolver();
        try {
            if (MediaStore.AUTHORITY.equals(authority)) {
                return typedMediaUri(resolver, source, source);
            }
            if (MEDIA_DOCUMENTS.equals(authority)) {
                String id = DocumentsContract.getDocumentId(source);
                int split = id.indexOf(':');
                if (split > 0) {
                    String kind = id.substring(0, split);
                    return mediaItem("external", kind, id.substring(split + 1));
                }
            }
            boolean download = DOWNLOAD_DOCUMENTS.equals(authority);
            if (!download && !DocumentFiles.EXTERNAL_STORAGE.equals(authority)) {
                return null;
            }
            if (Build.VERSION.SDK_INT >= 29) {
                Uri converted = null;
                try {
                    converted = MediaStore.getMediaUri(context, source);
                } catch (RuntimeException ignored) {
                    // Some DownloadsProvider releases support only the msf document form.
                }
                if (converted != null) {
                    Uri item = typedMediaUri(resolver, converted, source);
                    if (item != null) {
                        return item;
                    }
                }
            }
            if (download && Build.VERSION.SDK_INT >= 29) {
                String id = DocumentsContract.getDocumentId(source);
                if (id.startsWith("msf:")) {
                    return mediaItem("external", mediaKind(resolver, source), id.substring(4));
                }
            }
        } catch (RuntimeException unavailable) {
            // Cloud shares and read-only providers still support saving a copy.
        }
        return null;
    }

    private static Uri typedMediaUri(ContentResolver resolver, Uri candidate, Uri source) {
        if (!MediaStore.AUTHORITY.equals(candidate.getAuthority())) {
            return null;
        }
        List<String> path = candidate.getPathSegments();
        if (path.size() == 4 && "media".equals(path.get(2))) {
            String kind = "images".equals(path.get(1)) ? "image" : path.get(1);
            return mediaItem(path.get(0), kind, path.get(3));
        }
        // createWriteRequest rejects generic file and download IDs for images and videos.
        if (path.size() == 3 && ("file".equals(path.get(1)) || "downloads".equals(path.get(1)))) {
            return mediaItem(path.get(0), mediaKind(resolver, source), path.get(2));
        }
        return null;
    }

    private static String mediaKind(ContentResolver resolver, Uri source) {
        String type = resolver.getType(source);
        if (type == null || type.indexOf('/') < 1) {
            return "";
        }
        return type.substring(0, type.indexOf('/'));
    }

    private static Uri mediaItem(String volume, String kind, String id) {
        if (volume.isEmpty() || id.isEmpty() || Long.parseLong(id) <= 0) {
            return null;
        }
        String collection;
        switch (kind) {
            case "image":
                collection = "images";
                break;
            case "audio":
            case "video":
                collection = kind;
                break;
            default:
                return null;
        }
        return new Uri.Builder().scheme(ContentResolver.SCHEME_CONTENT).authority(MediaStore.AUTHORITY)
                .appendPath(volume).appendPath(collection).appendPath("media").appendPath(id).build();
    }

    static boolean needsWriteApproval(Context context, Uri uri) {
        return Build.VERSION.SDK_INT >= 30 && context.checkUriPermission(uri, Process.myPid(), Process.myUid(),
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != PackageManager.PERMISSION_GRANTED;
    }

    static PendingIntent requestWrite(ContentResolver resolver, Collection<Uri> uris) {
        if (Build.VERSION.SDK_INT < 30) {
            throw new IllegalStateException("이 기기에서는 파일 선택기에서 원본을 골라 주세요.");
        }
        return MediaStore.createWriteRequest(resolver, uris);
    }

    static String rename(ContentResolver resolver, Uri item, String newName) throws IOException {
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, newName);
        if (resolver.update(item, values, null, null) != 1) {
            throw new IOException("선택한 원본의 이름을 변경할 수 없어요.");
        }
        return DocumentFiles.read(resolver, item).name;
    }
}
