package com.ireum.renamer;

import android.content.Context;
import android.net.Uri;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Restores a picker or permission request. Only a new activity result can authorize the save. */
final class PendingSave {
    private static final int VERSION = 1;
    private static final long MAX_AGE = TimeUnit.DAYS.toMillis(1);

    private PendingSave() { }

    private static File directory(Context context) {
        return new File(context.getNoBackupFilesDir(), "pending-saves");
    }

    private static File checkpoint(Context context, String token) {
        if (token == null || !token.matches("[0-9a-f]{32}")) {
            return null;
        }
        return new File(directory(context), token);
    }

    static String save(Context context, RenameSession session) {
        if (session.pending == null || session.pending.isEmpty()
                || (session.activity != RenameSession.Activity.CHOOSING_FOLDER
                && session.activity != RenameSession.Activity.AUTHORIZING)) {
            return null;
        }
        File directory = directory(context);
        if (!directory.isDirectory() && !directory.mkdirs()) {
            return null;
        }
        File[] old = directory.listFiles();
        if (old != null) {
            long cutoff = System.currentTimeMillis() - MAX_AGE;
            for (File file : old) {
                if (file.lastModified() < cutoff) {
                    file.delete();
                }
            }
        }
        // The token is not published to savedInstanceState until the stream is closed.
        String token = UUID.randomUUID().toString().replace("-", "");
        File file = new File(directory, token);
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(file)))) {
            out.writeInt(VERSION);
            out.writeBoolean(session.activity == RenameSession.Activity.CHOOSING_FOLDER);
            out.writeInt(session.rows.size());
            Map<RenameSession.Row, Integer> indices = new IdentityHashMap<>();
            for (RenameSession.Row row : session.rows) {
                indices.put(row, indices.size());
                writeRow(out, row);
            }
            writeSelection(out, indices, session.pending);
            writeSelection(out, indices, session.batchRows);
        } catch (IOException | SecurityException error) {
            file.delete();
            return null;
        }
        return token;
    }

    static boolean restore(Context context, RenameSession session, String token) {
        File file = checkpoint(context, token);
        if (file == null || session.activity != null || !session.rows.isEmpty()) {
            return false;
        }
        if (file.lastModified() < System.currentTimeMillis() - MAX_AGE) {
            file.delete();
            return false;
        }
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
            if (in.readInt() != VERSION) {
                return false;
            }
            boolean copy = in.readBoolean();
            int size = in.readInt();
            if (size <= 0 || size > file.length() / 10) {
                return false;
            }
            List<RenameSession.Row> rows = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                rows.add(readRow(in));
            }
            List<RenameSession.Row> pending = readSelection(in, rows);
            List<RenameSession.Row> batch = readSelection(in, rows);
            if (pending.isEmpty() || in.read() != -1) {
                return false;
            }
            session.rows.addAll(rows);
            session.batchRows.addAll(batch);
            session.pending = pending;
            session.activity = copy ? RenameSession.Activity.CHOOSING_FOLDER : RenameSession.Activity.AUTHORIZING;
            session.progress = 0;
            session.total = pending.size();
            return true;
        } catch (IOException | SecurityException error) {
            return false;
        }
    }

    static void discard(Context context, String token) {
        File file = checkpoint(context, token);
        if (file != null) {
            file.delete();
        }
    }

    private static void writeSelection(DataOutputStream out, Map<RenameSession.Row, Integer> indices,
                                       Collection<RenameSession.Row> selection) throws IOException {
        out.writeInt(selection.size());
        for (RenameSession.Row row : selection) {
            Integer index = indices.get(row);
            if (index == null) {
                throw new IOException("Selection is no longer in the file list");
            }
            out.writeInt(index);
        }
    }

    private static List<RenameSession.Row> readSelection(DataInputStream in, List<RenameSession.Row> rows)
            throws IOException {
        int count = in.readInt();
        if (count < 0 || count > rows.size()) {
            throw new IOException("Invalid selection size");
        }
        Set<RenameSession.Row> selection = new LinkedHashSet<>();
        for (int i = 0; i < count; i++) {
            int index = in.readInt();
            if (index < 0 || index >= rows.size() || !selection.add(rows.get(index))) {
                throw new IOException("Invalid file index");
            }
        }
        return new ArrayList<>(selection);
    }

    private static void writeRow(DataOutputStream out, RenameSession.Row row) throws IOException {
        out.writeUTF(row.document.uri.toString());
        writeText(out, row.document.name);
        out.writeBoolean(row.document.canRename);
        writeText(out, row.document.error);
        writeText(out, row.mediaUri == null ? null : row.mediaUri.toString());
        writeText(out, row.originalName);
        writeText(out, row.proposedStem);
        writeText(out, row.language);
        writeText(out, row.error);
        out.writeBoolean(row.remember);
        out.writeBoolean(row.preferCopy);
        out.writeBoolean(row.google);
        out.writeBoolean(row.savedCopy);
        out.writeBoolean(row.done);
    }

    private static RenameSession.Row readRow(DataInputStream in) throws IOException {
        DocumentFiles.Entry entry = new DocumentFiles.Entry(Uri.parse(in.readUTF()), readText(in),
                in.readBoolean(), readText(in));
        String media = readText(in);
        RenameSession.Row row = new RenameSession.Row(entry, media == null ? null : Uri.parse(media));
        row.originalName = readText(in);
        row.proposedStem = readText(in);
        row.language = readText(in);
        row.error = readText(in);
        row.remember = in.readBoolean();
        row.preferCopy = in.readBoolean();
        row.google = in.readBoolean();
        row.savedCopy = in.readBoolean();
        row.done = in.readBoolean();
        return row;
    }

    private static void writeText(DataOutputStream out, String value) throws IOException {
        out.writeBoolean(value != null);
        if (value != null) {
            out.writeUTF(value);
        }
    }

    private static String readText(DataInputStream in) throws IOException {
        return in.readBoolean() ? in.readUTF() : null;
    }
}
