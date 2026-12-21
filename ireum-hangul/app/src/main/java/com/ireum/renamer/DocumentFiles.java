package com.ireum.renamer;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;

import java.io.FileNotFoundException;
import java.io.IOException;

final class DocumentFiles {
    static final String EXTERNAL_STORAGE = "com.android.externalstorage.documents";
    private static final String ACCESS_ERROR = "파일 접근 권한이 필요해요. 파일을 다시 선택해 주세요.";
    private static final String READ_ERROR = "파일 정보를 읽을 수 없어요. 파일을 다시 선택해 주세요.";
    private static final String RENAME_ERROR = "같은 이름의 파일이 있는지 확인하고 다시 시도해 주세요.";
    private static final String[] NAME_AND_FLAGS = {Document.COLUMN_DISPLAY_NAME, Document.COLUMN_FLAGS};
    private static final String[] NAME = {Document.COLUMN_DISPLAY_NAME};

    private DocumentFiles() { }

    static final class Entry {
        final Uri uri;
        final String name;
        final boolean canRename;
        final String error;

        Entry(Uri uri, String name, boolean canRename, String error) {
            this.uri = uri;
            this.name = name;
            this.canRename = canRename;
            this.error = error;
        }

        Entry withError(String message) {
            return new Entry(uri, name, canRename, message);
        }

        Entry withoutRename() {
            return new Entry(uri, name, false, error);
        }

        static Entry copied(Uri uri, String name) {
            return new Entry(uri, name, false, null);
        }
    }

    static Entry read(ContentResolver resolver, Uri uri) {
        if (!"media".equals(uri.getAuthority())) {
            try {
                Entry result = metadata(resolver, uri, NAME_AND_FLAGS);
                if (result != null) {
                    return result;
                }
            } catch (RuntimeException ignored) {
                // Share providers may expose only OpenableColumns and reject document flags.
            }
        }
        try {
            Entry result = metadata(resolver, uri, NAME);
            return result != null ? result : new Entry(uri, null, false, READ_ERROR);
        } catch (SecurityException denied) {
            return new Entry(uri, null, false, ACCESS_ERROR);
        } catch (RuntimeException error) {
            return new Entry(uri, null, false, READ_ERROR);
        }
    }

    private static Entry metadata(ContentResolver resolver, Uri uri, String[] columns) {
        try (Cursor cursor = resolver.query(uri, columns, null, null, null)) {
            if (cursor == null || !cursor.moveToFirst()) {
                return null;
            }
            int index = cursor.getColumnIndex(Document.COLUMN_DISPLAY_NAME);
            String name = index < 0 ? null : cursor.getString(index);
            if (name == null || name.isEmpty()) {
                return null;
            }
            int flagColumn = cursor.getColumnIndex(Document.COLUMN_FLAGS);
            int flags = flagColumn < 0 ? 0 : cursor.getInt(flagColumn);
            return new Entry(uri, name, (flags & Document.FLAG_SUPPORTS_RENAME) != 0, null);
        }
    }

    static String siblingScope(Entry entry) {
        String directory = relativeDirectory(entry);
        return directory == null ? null : EXTERNAL_STORAGE + "/" + directory;
    }

    private static String relativeDirectory(Entry entry) {
        if (!EXTERNAL_STORAGE.equals(entry.uri.getAuthority())) {
            return null;
        }
        try {
            String id = DocumentsContract.getDocumentId(entry.uri);
            int volume = id.indexOf(':');
            int start = Math.max(volume, id.lastIndexOf('/')) + 1;
            return volume > 0 && id.substring(start).equals(entry.name) ? id.substring(0, start) : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    static Entry rename(ContentResolver resolver, Entry entry, String newName) {
        if (!entry.canRename) {
            return entry.withError("내장 저장공간이나 SD 카드에서 원본을 다시 선택해 주세요.");
        }
        if (newName.equals(entry.name)) {
            return entry.withError(null);
        }
        Uri result;
        try {
            result = DocumentsContract.renameDocument(resolver, entry.uri, newName);
        } catch (SecurityException | FileNotFoundException denied) {
            return entry.withError(ACCESS_ERROR);
        } catch (RuntimeException error) {
            return entry.withError(RENAME_ERROR);
        }
        if (result == null) {
            return entry.withError(RENAME_ERROR);
        }
        // ExternalStorageProvider encodes the final path in its returned document ID.
        String directory = relativeDirectory(entry);
        if (directory != null && EXTERNAL_STORAGE.equals(result.getAuthority())) {
            try {
                if ((directory + newName).equals(DocumentsContract.getDocumentId(result))) {
                    return new Entry(result, newName, true, null);
                }
            } catch (IllegalArgumentException ignored) {
                // A provider using opaque identifiers needs a metadata readback.
            }
        }
        Entry verified = read(resolver, result);
        if (verified.name == null) {
            return new Entry(result, entry.name, entry.canRename, "저장된 이름을 확인할 수 없어요. 파일을 다시 선택해 주세요.");
        }
        if (entry.name.equals(verified.name)) {
            return new Entry(result, entry.name, entry.canRename, "원본 이름이 바뀌지 않았어요. 원본 폴더에서 다시 선택해 주세요.");
        }
        return verified;
    }

    static Entry renameMedia(ContentResolver resolver, Entry entry, Uri mediaUri, String newName) {
        try {
            String actual = MediaRenames.rename(resolver, mediaUri, newName);
            if (actual == null && !mediaUri.equals(entry.uri)) {
                actual = read(resolver, entry.uri).name;
            }
            if (actual == null) {
                return entry.withError("저장된 이름을 확인할 수 없어요. 갤러리에서 파일을 다시 선택해 주세요.");
            }
            if (actual.equals(entry.name) && !actual.equals(newName)) {
                return entry.withError("이름이 바뀌지 않았어요. 파일 선택기에서 원본을 다시 선택해 주세요.");
            }
            return new Entry(mediaUri, actual, false, null);
        } catch (SecurityException denied) {
            return entry.withError("사진이나 동영상의 변경을 허용해 주세요. 파일 선택기에서도 원본을 고를 수 있어요.");
        } catch (IOException | RuntimeException error) {
            return entry.withError(RENAME_ERROR);
        }
    }
}
