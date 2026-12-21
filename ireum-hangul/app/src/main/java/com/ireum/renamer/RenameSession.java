package com.ireum.renamer;

import android.app.PendingIntent;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class RenameSession {
    enum Activity {
        SELECTING, TRANSLATING, MODEL_DOWNLOAD, MODEL_REMOVAL, RENAMING, COPYING,
        AUTHORIZING, CHOOSING_FOLDER
    }

    static final class Row {
        DocumentFiles.Entry document;
        Uri mediaUri;
        String originalName;
        String proposedStem;
        String language;
        String error;
        boolean remember;
        boolean preferCopy;
        boolean google;
        boolean savedCopy;
        boolean done;
        boolean automatic;

        Row(DocumentFiles.Entry document, Uri mediaUri) {
            this.document = document;
            this.mediaUri = mediaUri;
            this.originalName = document.name;
            this.error = document.error;
        }

        boolean canEdit() { return originalName != null && !done; }
        boolean supportsRename() { return !preferCopy && (document.canRename || mediaUri != null); }
        String extension() { return FilenameRules.extension(originalName); }
        String proposedName() {
            return proposedStem == null ? null : FilenameRules.completeName(proposedStem, extension());
        }
        boolean hasChange() {
            return canEdit() && proposedStem != null && !document.name.equals(proposedName());
        }
    }

    final SharedPreferences prefs;
    final TitlePreferences titles;
    final TranslationEngine translator;
    final List<Row> rows = new ArrayList<>();
    final Set<Row> batchRows = new LinkedHashSet<>();
    List<Row> pending;
    PendingIntent request;
    Activity activity;
    int progress;
    int total;
    String notice;
    Runnable listener;
    Runnable backgroundListener;
    private final Context context;
    private final ContentResolver resolver;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Set<Uri> queued = new LinkedHashSet<>();
    private final Map<Uri, String> queuedNames = new HashMap<>();
    private final Set<Uri> recent = new LinkedHashSet<>();
    private CancellationSignal cancellation;
    private boolean timedOut;
    private int permissionEnd;
    private static final int CONSENT_LIMIT = 400;

    RenameSession(Context context) {
        this.context = context;
        resolver = context.getContentResolver();
        prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE);
        titles = new TitlePreferences(context);
        translator = new TranslationEngine(context);
    }

    String engine() { return prefs.getString("engine", "google"); }
    String language() { return prefs.getString("language", null); }
    boolean copyMode() { return prefs.getBoolean("copy", false); }
    List<Row> workRows() { return batchRows.isEmpty() ? rows : new ArrayList<>(batchRows); }

    void changed() {
        if (backgroundListener != null) backgroundListener.run();
        if (listener != null) listener.run();
    }

    private void start(Activity next, int size) {
        activity = next;
        progress = 0;
        total = size;
        notice = null;
        timedOut = false;
        cancellation = new CancellationSignal();
        changed();
    }

    private void finish(String message) {
        activity = null;
        notice = timedOut ? "안드로이드의 백그라운드 작업 시간이 끝났어요. 남은 파일을 확인하세요." : message;
        cancellation = null;
        pending = null;
        request = null;
        permissionEnd = 0;
        changed();
        if (!queued.isEmpty()) {
            List<Uri> items = new ArrayList<>(queued);
            Map<Uri, String> names = new HashMap<>(queuedNames);
            queued.clear();
            queuedNames.clear();
            select(items, names);
        }
    }

    void backgroundTimedOut() {
        timedOut = true;
        stop();
    }

    void stop() {
        if (cancellation != null) cancellation.cancel();
    }

    void select(Collection<Uri> uris, Map<Uri, String> knownNames) {
        if (uris.isEmpty()) return;
        if (activity != null) {
            queued.addAll(uris);
            queuedNames.putAll(knownNames);
            return;
        }
        Set<Uri> unique = new LinkedHashSet<>(uris);
        start(Activity.SELECTING, unique.size());
        worker.execute(() -> {
            List<Row> loaded = new ArrayList<>(unique.size());
            for (Uri uri : unique) {
                if (uri == null || !"content".equals(uri.getScheme())) continue;
                String name = knownNames.get(uri);
                if (name != null && "media".equals(uri.getAuthority()) && Build.VERSION.SDK_INT >= 30) {
                    // AlbumLibrary already obtained these fields from the image collection.
                    loaded.add(new Row(new DocumentFiles.Entry(uri, name, false, null), uri));
                    continue;
                }
                DocumentFiles.Entry entry = DocumentFiles.read(resolver, uri);
                boolean writable = context.checkUriPermission(uri, Process.myPid(), Process.myUid(),
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED;
                if (entry.canRename && !writable) entry = entry.withoutRename();
                Uri media = !entry.canRename && entry.name != null && (writable || Build.VERSION.SDK_INT >= 30)
                        ? MediaRenames.resolve(context, uri) : null;
                loaded.add(new Row(entry, media));
            }
            main.post(() -> merge(loaded));
        });
    }

    private void merge(List<Row> loaded) {
        Map<Uri, Row> existing = new HashMap<>();
        for (Row row : rows) {
            existing.put(row.document.uri, row);
            if (!row.done && row.mediaUri != null) existing.put(row.mediaUri, row);
        }
        if (rows.isEmpty()) recent.clear();
        batchRows.clear();
        for (Row incoming : loaded) {
            Row previous = existing.get(incoming.document.uri);
            if (previous == null && incoming.mediaUri != null) previous = existing.get(incoming.mediaUri);
            if (previous == null || previous.done) {
                if (previous != null) rows.remove(previous);
                rows.add(incoming);
                existing.put(incoming.document.uri, incoming);
                if (incoming.mediaUri != null) existing.put(incoming.mediaUri, incoming);
            } else if (incoming.originalName != null) {
                // Re-selecting the same URI can grant write access. Preserve a valid manual preview.
                if (!incoming.originalName.equals(previous.originalName)) {
                    previous.proposedStem = null;
                    previous.google = previous.remember = previous.automatic = false;
                }
                previous.originalName = incoming.originalName;
                previous.document = incoming.document;
                previous.mediaUri = incoming.mediaUri;
                previous.error = null;
                previous.preferCopy = false;
            }
        }
        finish(loaded.isEmpty() ? "파일을 읽지 못했어요. 파일 선택기에서 다시 골라 주세요." : null);
    }

    void remove(Row row) {
        if (activity != null) return;
        rows.remove(row);
        batchRows.remove(row);
        notice = null;
        changed();
    }

    void retryOriginal(Row row) {
        if (activity != null) return;
        row.preferCopy = false;
        row.error = null;
        row.document = row.document.withError(null);
        notice = null;
        changed();
    }

    void edit(Row row, String stem, boolean remember) {
        if (activity != null || !rows.contains(row) || !row.canEdit()
                || FilenameRules.validationError(stem, row.extension()) != null) return;
        manual(row, stem, remember);
        notice = null;
        changed();
    }

    private void manual(Row row, String stem, boolean remember) {
        if (row.proposedStem == null) row.language = language();
        row.proposedStem = stem;
        row.error = null;
        row.google = row.automatic = false;
        row.remember = remember;
    }

    List<String> batchNames(List<Row> selection, String base) {
        if (activity != null || selection.isEmpty() || FilenameRules.validationError(base, "") != null)
            return Collections.emptyList();
        Set<Row> available = new HashSet<>(rows);
        List<String> names = new ArrayList<>(selection.size());
        int digits = Math.max(2, Integer.toString(selection.size()).length());
        for (Row row : selection) {
            if (!available.remove(row) || !row.canEdit()) return Collections.emptyList();
            String number = Integer.toString(names.size() + 1);
            String name = selection.size() == 1 ? base
                    : base + " " + "0000000000".substring(0, digits - number.length()) + number;
            if (FilenameRules.validationError(name, row.extension()) != null) return Collections.emptyList();
            names.add(name);
        }
        return names;
    }

    void previewBatch(List<Row> selection, String base) {
        List<String> names = batchNames(selection, base);
        if (names.isEmpty()) return;
        batchRows.clear();
        batchRows.addAll(selection);
        for (int i = 0; i < names.size(); i++) manual(selection.get(i), names.get(i), false);
        notice = "선택한 " + selection.size() + "개의 새 이름을 확인하세요.";
        changed();
    }

    void setAutoClear(boolean enabled) {
        prefs.edit().putBoolean("auto_clear", enabled).apply();
        if (enabled) clearDone();
        changed();
    }

    void clearDone() {
        if (activity != null) return;
        List<Row> keep = new ArrayList<>();
        for (Row row : rows) {
            if (row.done) recent.add(row.document.uri);
            else keep.add(row);
        }
        rows.clear();
        rows.addAll(keep);
    }

    Set<Uri> completedFiles() {
        Set<Uri> result = new LinkedHashSet<>(recent);
        for (Row row : rows) if (row.done) result.add(row.document.uri);
        return result;
    }

    void selectEngine(String engine) {
        if (activity != null) return;
        prefs.edit().putString("engine", engine).remove("language").apply();
        rulesChanged();
    }

    void setLanguage(String tag) {
        if (activity != null) return;
        prefs.edit().putString("language", tag).apply();
        rulesChanged();
    }

    void rulesChanged() {
        if (activity != null) return;
        for (Row row : rows) {
            if (row.automatic && !row.done) {
                row.proposedStem = null;
                row.google = row.automatic = false;
                row.error = null;
            }
        }
        notice = null;
        changed();
    }

    void download(String model, String tag) {
        if (activity != null) return;
        start(Activity.MODEL_DOWNLOAD, 100);
        CancellationSignal signal = cancellation;
        worker.execute(() -> {
            long priorModelBytes = model.equals("hy-mt2") ? 1133080448L
                    : model.equals("hy-mt3") ? 1348432160L : 0L;
            try {
                translator.download(model, tag, signal, percent -> main.post(() -> {
                    if (cancellation == signal && progress != percent) {
                        progress = percent;
                        changed();
                    }
                }));
                signal.throwIfCanceled();
                main.post(() -> {
                    UsageDialog.recordDownload(context, model, priorModelBytes);
                    if (!model.equals("google")) {
                        prefs.edit().putString("engine", model).remove("language").apply();
                        invalidateTranslations();
                    }
                    finish("번역 모델을 준비했어요.");
                });
            } catch (Exception e) {
                main.post(() -> finish(signal.isCanceled() ? "다운로드를 중지했어요."
                        : "모델을 내려받지 못했어요. 인터넷 연결과 저장 공간을 확인하세요."));
            }
        });
    }

    private void invalidateTranslations() {
        for (Row row : rows) {
            if (!row.done && row.automatic) {
                row.proposedStem = null;
                row.google = row.automatic = false;
                row.error = null;
            }
        }
    }

    void removeModel(String model) {
        if (activity != null) return;
        start(Activity.MODEL_REMOVAL, 1);
        worker.execute(() -> {
            try {
                translator.remove(model);
                main.post(() -> {
                    if (model.equals(engine())) {
                        prefs.edit().putString("engine", "google").remove("language").apply();
                        invalidateTranslations();
                    }
                    finish("모델을 삭제했어요.");
                });
            } catch (Exception e) {
                main.post(() -> finish("모델을 삭제하지 못했어요."));
            }
        });
    }

    void translate(List<Row> selection, String tag) {
        if (activity != null || selection.isEmpty()) return;
        String model = engine();
        start(Activity.TRANSLATING, selection.size());
        CancellationSignal signal = cancellation;
        worker.execute(() -> {
            int count = 0;
            int errors = 0;
            long last = SystemClock.elapsedRealtime();
            List<Runnable> results = new ArrayList<>();
            try {
                for (Row row : selection) {
                    if (signal.isCanceled()) break;
                    String original = FilenameRules.stem(row.originalName);
                    try {
                        String recalled = titles.recall(original, tag);
                        String stem = recalled;
                        if (stem == null) {
                            String title = titles.before(FilenameRules.title(original));
                            String translated = translator.translate(title, tag, model, signal);
                            stem = FilenameRules.translatedStem(original, titles.after(translated));
                        }
                        String error = FilenameRules.validationError(stem, row.extension());
                        if (error != null) throw new IllegalArgumentException(error);
                        String value = stem;
                        UsageDialog.recordTranslation(context, model);
                        results.add(() -> {
                            row.proposedStem = value;
                            row.language = tag;
                            row.google = model.equals("google") && recalled == null;
                            row.remember = false;
                            row.automatic = true;
                            row.error = null;
                        });
                    } catch (Exception e) {
                        if (signal.isCanceled()) break;
                        errors++;
                        String error = e instanceof IllegalArgumentException && e.getMessage() != null
                                ? e.getMessage() : "번역할 수 없어요. 원본 언어를 고르거나 이름을 직접 입력하세요.";
                        results.add(() -> row.error = error);
                    }
                    count++;
                    if (SystemClock.elapsedRealtime() - last >= 150 || results.size() >= 256) {
                        publish(results, count);
                        last = SystemClock.elapsedRealtime();
                    }
                }
            } finally {
                publish(results, count);
                translator.close();
                String summary = signal.isCanceled() ? "번역을 중지했어요."
                        : errors > 0 ? "번역하지 못한 파일 " + errors + "개를 확인하세요." : "새 이름을 확인하고 적용하세요.";
                main.post(() -> finish(summary));
            }
        });
    }

    // Provider work runs in order. Grouping results keeps the main thread free while
    // a large batch is active and avoids rebuilding the full list after every file.
    private void publish(List<Runnable> results, int count) {
        if (results.isEmpty()) return;
        List<Runnable> ready = new ArrayList<>(results);
        results.clear();
        main.post(() -> {
            for (Runnable apply : ready) apply.run();
            progress = count;
            changed();
        });
    }

    Map<Row, String> conflicts(List<Row> scope) {
        Map<String, Row> existing = new HashMap<>();
        Map<String, Row> proposed = new HashMap<>();
        Map<Row, String> conflicts = new HashMap<>();
        for (Row row : rows) {
            String folder = DocumentFiles.siblingScope(row.document);
            if (folder != null) existing.put(key(folder, row.document.name), row);
        }
        for (Row row : scope) {
            if (!row.hasChange() || !row.supportsRename()) continue;
            String folder = DocumentFiles.siblingScope(row.document);
            if (folder == null) continue;
            String key = key(folder, row.proposedName());
            if (existing.containsKey(key) && existing.get(key) != row)
                conflicts.put(row, "같은 폴더에 이 이름의 파일이 있어요.");
            Row other = proposed.put(key, row);
            if (other != null) {
                conflicts.put(other, "같은 폴더에 저장할 이름이 겹쳐요.");
                conflicts.put(row, "같은 폴더에 저장할 이름이 겹쳐요.");
            }
        }
        return conflicts;
    }

    private String key(String folder, String name) {
        return Normalizer.normalize(folder + name, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    }

    void rename(List<Row> selected) {
        if (activity != null || selected.isEmpty()) return;
        pending = new ArrayList<>(selected);
        permissionEnd = 0;
        boolean hasMedia = false;
        for (Row row : selected) if (row.mediaUri != null) hasMedia = true;
        if (hasMedia && Build.VERSION.SDK_INT >= 30) {
            start(Activity.AUTHORIZING, selected.size());
            nextApproval();
        } else {
            applyNames(null);
        }
    }

    private void nextApproval() {
        List<Row> selection = pending;
        int startAt = permissionEnd;
        worker.execute(() -> {
            Set<Uri> grants = new LinkedHashSet<>();
            try {
                int pos = startAt;
                while (pos < selection.size() && grants.size() < CONSENT_LIMIT) {
                    Uri media = selection.get(pos++).mediaUri;
                    if (media != null && MediaRenames.needsWriteApproval(context, media)) grants.add(media);
                }
                int end = pos;
                PendingIntent approval = grants.isEmpty() ? null : MediaRenames.requestWrite(resolver, grants);
                main.post(() -> {
                    permissionEnd = end;
                    if (approval == null) applyNames(null);
                    else {
                        request = approval;
                        changed();
                    }
                });
            } catch (RuntimeException failure) {
                main.post(() -> finish("변경 권한을 요청하지 못했어요. 파일 선택기에서 원본을 다시 골라 주세요."));
            }
        });
    }

    void mediaApproval(boolean approved) {
        if (activity != Activity.AUTHORIZING || pending == null) return;
        request = null;
        if (!approved) {
            finish("원본 이름 수정이 취소됐어요. 변경 권한을 허용하면 다시 시도할 수 있어요.");
        } else if (permissionEnd < pending.size()) {
            nextApproval();
        } else {
            applyNames(null);
        }
    }

    void restoreApprovalIndex(int index) {
        if (pending != null) permissionEnd = Math.min(pending.size(), Math.max(0, index));
    }

    int approvalIndex() { return permissionEnd; }

    boolean chooseFolder(List<Row> selected) {
        if (activity != null || selected.isEmpty()) return false;
        pending = new ArrayList<>(selected);
        start(Activity.CHOOSING_FOLDER, pending.size());
        return true;
    }

    void folderResult(Uri folder, String error) {
        if (activity != Activity.CHOOSING_FOLDER || pending == null) return;
        if (folder == null) finish(error);
        else applyNames(folder);
    }

    private void applyNames(Uri folder) {
        List<Row> selection = pending;
        pending = null;
        boolean copy = folder != null;
        start(copy ? Activity.COPYING : Activity.RENAMING, selection.size());
        CancellationSignal signal = cancellation;
        worker.execute(() -> {
            DocumentCopies.Destination destination = copy ? DocumentCopies.destination(resolver, folder) : null;
            int successes = 0;
            int count = 0;
            int adjusted = 0;
            List<Runnable> updates = new ArrayList<>();
            long last = SystemClock.elapsedRealtime();
            for (Row row : selection) {
                if (signal.isCanceled()) break;
                String requested = row.proposedName();
                DocumentFiles.Entry result = saveOne(row, requested, destination);
                if (result.error == null) {
                    successes++;
                    if (!requested.equals(result.name)) adjusted++;
                    if (row.remember) titles.remember(FilenameRules.stem(row.originalName), row.language, row.proposedStem);
                }
                updates.add(() -> {
                    row.document = result;
                    row.error = result.error;
                    if (result.error == null) {
                        row.done = true;
                        row.savedCopy = copy;
                        batchRows.remove(row);
                        if (!requested.equals(result.name)) row.error = "저장된 이름을 확인하세요.";
                    } else if (!copy) row.preferCopy = true;
                });
                count++;
                if (SystemClock.elapsedRealtime() - last >= 150 || updates.size() >= 256) {
                    publish(updates, count);
                    last = SystemClock.elapsedRealtime();
                }
            }
            publish(updates, count);
            String status = successes + (copy ? "개 사본 저장 완료" : "개 원본 이름 수정 완료")
                    + (count == successes ? "" : " · 실패 " + (count - successes) + "개")
                    + (adjusted == 0 ? "" : " · 이름 조정 " + adjusted + "개")
                    + (count == selection.size() ? "" : " · 남은 파일 " + (selection.size() - count) + "개");
            main.post(() -> {
                activity = null;
                if (prefs.getBoolean("auto_clear", true)) clearDone();
                finish(status);
            });
        });
    }

    private DocumentFiles.Entry saveOne(Row row, String name, DocumentCopies.Destination destination) {
        try {
            if (destination != null) {
                DocumentCopies.Result copy = destination.copy(row.document, name);
                return copy.error == null ? DocumentFiles.Entry.copied(copy.uri, copy.name)
                        : row.document.withError(copy.error);
            }
            return row.mediaUri == null ? DocumentFiles.rename(resolver, row.document, name)
                    : DocumentFiles.renameMedia(resolver, row.document, row.mediaUri, name);
        } catch (RuntimeException error) {
            return row.document.withError("파일을 처리하지 못했어요. 접근 권한과 저장 공간을 확인하세요.");
        }
    }
}
