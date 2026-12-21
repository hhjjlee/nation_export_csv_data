package com.ireum.renamer;

import android.content.ContentResolver;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.webkit.MimeTypeMap;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

final class DocumentCopies {
    private DocumentCopies() { }

    static final class Result {
        final Uri uri;
        final String name;
        final String error;

        Result(Uri uri, String name, String error) {
            this.uri = uri;
            this.name = name;
            this.error = error;
        }

        static Result failed(String message) {
            return new Result(null, null, message);
        }
    }

    static Destination destination(ContentResolver resolver, Uri tree) {
        return new Destination(resolver, tree);
    }

    /** Used on a single storage worker for one batch. */
    static final class Destination {
        private final ContentResolver resolver;
        private final Uri parent;
        private final Set<String> occupied = new HashSet<>();
        private final Set<String> existingIds = new HashSet<>();
        private final Map<String, Integer> nextSuffix = new HashMap<>();
        private final byte[] buffer = new byte[256 * 1024];

        Destination(ContentResolver resolver, Uri tree) {
            this.resolver = resolver;
            Uri target = null;
            try {
                String id = DocumentsContract.getTreeDocumentId(tree);
                target = DocumentsContract.buildDocumentUriUsingTree(tree, id);
                indexChildren(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id));
            } catch (RuntimeException ignored) {
                // A malformed result is reported by copy(), so the batch still completes.
            }
            parent = target;
        }

        private void indexChildren(Uri children) {
            String[] columns = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME};
            try (Cursor cursor = resolver.query(children, columns, null, null, null)) {
                if (cursor == null) {
                    return;
                }
                int idColumn = cursor.getColumnIndex(Document.COLUMN_DOCUMENT_ID);
                int nameColumn = cursor.getColumnIndex(Document.COLUMN_DISPLAY_NAME);
                while (cursor.moveToNext()) {
                    if (idColumn >= 0) {
                        existingIds.add(cursor.getString(idColumn));
                    }
                    String name = nameColumn < 0 ? null : cursor.getString(nameColumn);
                    if (name != null) {
                        occupied.add(key(name));
                    }
                }
            } catch (RuntimeException ignored) {
                // Some providers grant create access but no folder listing. SAF createDocument
                // allocates a fresh document and resolves any remaining name conflicts.
            }
        }

        Result copy(DocumentFiles.Entry source, String requested) {
            if (parent == null) {
                return Result.failed("사본을 저장할 수 있는 하위 폴더를 다시 골라 주세요.");
            }
            Uri created = null;
            boolean safeToDelete = false;
            try (AssetFileDescriptor descriptor = resolver.openAssetFileDescriptor(source.uri, "r")) {
                if (descriptor == null) {
                    return Result.failed("원본을 열 수 없어요. 파일을 다시 선택해 주세요.");
                }
                long expected = descriptor.getLength();
                String name = uniqueName(requested);
                String mime = mimeType(source.uri, requested);
                try (InputStream input = descriptor.createInputStream()) {
                    created = DocumentsContract.createDocument(resolver, parent, mime, name);
                    if (created == null) {
                        return Result.failed("이 폴더에 파일을 만들 수 없어요. 다른 폴더를 골라 주세요.");
                    }
                    String newId = DocumentsContract.getDocumentId(created);
                    if (newId == null || !parent.getAuthority().equals(created.getAuthority())
                            || existingIds.contains(newId) || sameFile(created, source.uri)
                            || sameFile(created, parent)) {
                        return Result.failed("기존 파일을 보호하기 위해 중단했어요. 다른 저장 폴더를 골라 주세요.");
                    }
                    safeToDelete = true;
                    try (OutputStream output = resolver.openOutputStream(created, "w")) {
                        if (output == null) {
                            throw new IOException("사본을 쓸 수 없어요.");
                        }
                        long written = transfer(input, output);
                        if (expected >= 0 && expected != written) {
                            throw new IOException("원본의 일부만 읽었어요.");
                        }
                    }
                    existingIds.add(newId);
                }
                String actual = DocumentFiles.read(resolver, created).name;
                String saved = actual == null ? name : actual;
                occupied.add(key(saved));
                return new Result(created, saved, null);
            } catch (SecurityException denied) {
                String message = created == null
                        ? "원본과 저장 폴더의 접근 권한을 확인하고 다시 선택해 주세요."
                        : "이 폴더에 저장할 권한이 없어요. 다른 폴더를 골라 주세요.";
                return cleanup(safeToDelete ? created : null, message);
            } catch (IOException | RuntimeException error) {
                return cleanup(safeToDelete ? created : null, "사본을 저장할 수 없어요. 저장 공간과 폴더를 확인해 주세요.");
            }
        }

        private long transfer(InputStream input, OutputStream output) throws IOException {
            long bytes = 0;
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
                bytes += count;
            }
            return bytes;
        }

        private Result cleanup(Uri created, String message) {
            if (created != null) {
                try {
                    if (DocumentsContract.deleteDocument(resolver, created)) {
                        return Result.failed(message);
                    }
                } catch (IOException | RuntimeException ignored) {
                    // Only fresh documents from this operation may be removed.
                }
                message += " 저장 폴더에 불완전한 사본이 남았을 수 있어요.";
            }
            return Result.failed(message);
        }

        private String mimeType(Uri source, String name) {
            try {
                String type = resolver.getType(source);
                if (type != null && type.indexOf('/') > 0 && !type.contains("*")
                        && !Document.MIME_TYPE_DIR.equals(type)) {
                    return type;
                }
            } catch (RuntimeException ignored) {
                // Fall back to the original extension.
            }
            int dot = name.lastIndexOf('.');
            String type = dot < 0 ? null : MimeTypeMap.getSingleton()
                    .getMimeTypeFromExtension(name.substring(dot + 1).toLowerCase(Locale.ROOT));
            return type == null ? "application/octet-stream" : type;
        }

        private String uniqueName(String requested) throws IOException {
            String key = key(requested);
            if (!occupied.contains(key)) {
                return requested;
            }
            String extension = FilenameRules.extension(requested);
            String base = requested.substring(0, requested.length() - extension.length());
            Integer previous = nextSuffix.get(key);
            int number = previous == null ? 1 : previous;
            String candidate;
            do {
                String suffix = " (" + number++ + ")" + extension;
                while (!base.isEmpty() && (base + suffix).getBytes(StandardCharsets.UTF_8).length > 255) {
                    base = base.substring(0, base.offsetByCodePoints(base.length(), -1));
                }
                if (base.isEmpty()) {
                    throw new IOException("파일 이름이 너무 길어요.");
                }
                candidate = base + suffix;
            } while (occupied.contains(key(candidate)));
            nextSuffix.put(key, number);
            return candidate;
        }
    }

    private static boolean sameFile(Uri left, Uri right) {
        if (left.equals(right)) {
            return true;
        }
        if (!left.getAuthority().equals(right.getAuthority())) {
            return false;
        }
        try {
            String leftId = DocumentsContract.getDocumentId(left);
            String rightId = DocumentsContract.getDocumentId(right);
            return DocumentFiles.EXTERNAL_STORAGE.equals(left.getAuthority())
                    ? key(leftId).equals(key(rightId)) : leftId.equals(rightId);
        } catch (IllegalArgumentException notADocument) {
            return false;
        }
    }

    private static String key(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    }
}
