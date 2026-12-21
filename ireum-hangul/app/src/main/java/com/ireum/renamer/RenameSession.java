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
        SELECTING, TRANSLATING, NAMING, MODEL_DOWNLOAD, MODEL_REMOVAL, RENAMING, COPYING,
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
        boolean ai;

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
        /** 내용으로 이름 짓기의 대상인가. 사용자가 직접 넣은 이름과 AI가 이미 지은 이름은 보내지 않는다. */
        boolean wantsContentName() {
            return canEdit() && !ai && GeminiTitles.isPhoto(originalName) && (proposedStem == null || automatic);
        }
        boolean hasChange() {
            return canEdit() && proposedStem != null && !document.name.equals(proposedName());
        }
    }

    final SharedPreferences prefs;
    final TitlePreferences titles;
    final RenameHistory history;
    private final SharedPreferences aiPrefs;
    private Map<String, RenameHistory.Entry> undoPlan;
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
    private boolean queuedAuto;
    /** 지금 작업이 끝나면 이어서 할 일(바로 이름 짓기: 받기 → AI → 번역). 중지하면 버린다. */
    private Runnable followUp;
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
        aiPrefs = context.getSharedPreferences("ai", Context.MODE_PRIVATE);
        SharedPreferences historyPrefs = context.getSharedPreferences("rename_history", Context.MODE_PRIVATE);
        history = new RenameHistory(new RenameHistory.Store() {
            @Override public String load() { return historyPrefs.getString("entries", ""); }
            @Override public void save(String value) { historyPrefs.edit().putString("entries", value).apply(); }
        });
        translator = new TranslationEngine(context);
    }

    AiProvider aiProvider() { return AiProvider.from(aiPrefs.getString("provider", AiProvider.GEMINI.id)); }
    void setAiProvider(AiProvider provider) { aiPrefs.edit().putString("provider", provider.id).apply(); }
    String aiKey(AiProvider provider) { return aiPrefs.getString(provider.keyPref, ""); }
    boolean hasAiKey(AiProvider provider) { return GeminiTitles.validKey(aiKey(provider)); }
    boolean hasAiKey() { return hasAiKey(aiProvider()); }

    String aiModel(AiProvider provider) {
        String model = aiPrefs.getString(provider.modelPref(), provider.defaultModel);
        return AiModels.validModel(model) ? model : provider.defaultModel;
    }

    void setAiModel(AiProvider provider, String model) {
        if (model == null || model.equals(provider.defaultModel)) aiPrefs.edit().remove(provider.modelPref()).apply();
        else if (AiModels.validModel(model)) aiPrefs.edit().putString(provider.modelPref(), model).apply();
    }

    /** 지금 이름 짓기에 쓰는 서비스와 모델. 화면에 "이름 짓기: Claude (claude-opus-5-5)"처럼 보인다. */
    String namingLabel;
    boolean aiConsent() { return aiPrefs.getBoolean(aiProvider().consentPref, false); }

    void setAiKey(AiProvider provider, String key) {
        aiPrefs.edit().putString(provider.keyPref, GeminiTitles.tidyKey(key)).apply();
    }

    void setAiConsent(AiProvider provider, boolean allowed) {
        aiPrefs.edit().putBoolean(provider.consentPref, allowed).apply();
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
        boolean cancelled = cancellation != null && cancellation.isCanceled();
        activity = null;
        notice = timedOut ? "안드로이드의 백그라운드 작업 시간이 끝났어요. 남은 파일을 확인하세요." : message;
        cancellation = null;
        pending = null;
        request = null;
        permissionEnd = 0;
        changed();
        Runnable next = followUp;
        followUp = null;
        if (!queued.isEmpty()) {
            List<Uri> items = new ArrayList<>(queued);
            Map<Uri, String> names = new HashMap<>(queuedNames);
            boolean auto = queuedAuto;
            queued.clear();
            queuedNames.clear();
            queuedAuto = false;
            select(items, names, auto);
        } else if (next != null && !cancelled && !timedOut) {
            main.post(next);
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
        select(uris, knownNames, false);
    }

    /** [autoName]이면 받은 뒤 바로 이름을 짓는다(AI가 준비됐으면 사진은 AI로, 나머지는 번역). 적용은 사용자가 한다. */
    void select(Collection<Uri> uris, Map<Uri, String> knownNames, boolean autoName) {
        if (uris.isEmpty()) return;
        if (activity != null) {
            queued.addAll(uris);
            queuedNames.putAll(knownNames);
            queuedAuto |= autoName;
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
            main.post(() -> merge(loaded, autoName));
        });
    }

    private void merge(List<Row> loaded, boolean autoName) {
        List<Row> received = new ArrayList<>();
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
                received.add(incoming);
                existing.put(incoming.document.uri, incoming);
                if (incoming.mediaUri != null) existing.put(incoming.mediaUri, incoming);
            } else if (incoming.originalName != null) {
                // Re-selecting the same URI can grant write access. Preserve a valid manual preview.
                if (!incoming.originalName.equals(previous.originalName)) {
                    previous.proposedStem = null;
                    previous.google = previous.remember = previous.automatic = previous.ai = false;
                }
                previous.originalName = incoming.originalName;
                previous.document = incoming.document;
                previous.mediaUri = incoming.mediaUri;
                previous.error = null;
                previous.preferCopy = false;
                received.add(previous);
            }
        }
        if (autoName && undoPlan == null && !received.isEmpty()) followUp = () -> autoName(received);
        if (undoPlan != null) {
            finish(applyUndoPlan(loaded));
            return;
        }
        finish(loaded.isEmpty() ? "파일을 읽지 못했어요. 파일 선택기에서 다시 골라 주세요." : null);
    }

    /**
     * 되돌리기: 기록의 옛 이름을 새 이름 제안으로 넣는다. 지금 이름이 기록의 새 이름과 다르면(그 뒤에 또 바꿨거나 지웠으면)
     * 건드리지 않는다. 적용은 평소처럼 미리보기를 확인한 뒤 사용자가 누른다.
     */
    private String applyUndoPlan(List<Row> loaded) {
        Map<String, RenameHistory.Entry> plan = undoPlan;
        undoPlan = null;
        batchRows.clear();
        int ready = 0;
        int unreadable = 0;
        for (Row incoming : loaded) {
            Row row = null;
            for (Row candidate : rows) {
                if (candidate == incoming || candidate.document.uri.equals(incoming.document.uri)) row = candidate;
            }
            if (row == null) continue;
            RenameHistory.Entry entry = plan.get(row.document.uri.toString());
            if (entry == null && row.mediaUri != null) entry = plan.get(row.mediaUri.toString());
            if (entry == null) continue;
            if (row.originalName == null) {
                // 읽지 못한 파일은 목록에 남겨 봐야 할 수 있는 일이 없다.
                rows.remove(row);
                unreadable++;
                continue;
            }
            String stem = row.done ? null : entry.undoStem(row.originalName);
            if (stem == null) continue;
            row.proposedStem = stem;
            row.language = null;
            row.google = row.remember = row.automatic = row.ai = false;
            row.error = null;
            batchRows.add(row);
            ready++;
        }
        int left = plan.size() - ready;
        String why = unreadable > 0 ? "앱이 더는 접근할 수 없는 파일은 '파일 선택'으로 다시 골라 이름을 직접 고쳐 주세요."
                : "그 뒤에 이름이 다시 바뀐 파일은 되돌리지 않아요.";
        if (ready == 0) return "되돌릴 수 있는 파일이 없어요. " + why;
        return "옛 이름 " + ready + "개를 확인하고 '원본 이름 수정'을 누르세요."
                + (left <= 0 ? "" : " · 되돌리지 못한 파일 " + left + "개: " + why);
    }

    /** 기록에서 고른 항목의 옛 이름을 미리보기로 올린다. */
    void undo(List<RenameHistory.Entry> entries) {
        if (activity != null || entries.isEmpty()) return;
        Map<String, RenameHistory.Entry> plan = new HashMap<>();
        List<Uri> uris = new ArrayList<>();
        for (RenameHistory.Entry entry : entries) {
            // 같은 파일을 여러 번 바꿨다면 가장 최근 기록(목록 앞쪽)만 쓴다.
            if (!plan.containsKey(entry.uri)) {
                plan.put(entry.uri, entry);
                uris.add(Uri.parse(entry.uri));
            }
        }
        undoPlan = plan;
        select(uris, Collections.emptyMap());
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
        row.google = row.automatic = row.ai = false;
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
            if (row.automatic && !row.done && !row.ai) {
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
            if (!row.done && row.automatic && !row.ai) {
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
                            row.ai = false;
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

    /** 내용으로 이름을 지을 사진. 직접 넣은 이름과 AI가 이미 지은 이름은 빼므로, 한도에 걸려 멈춘 뒤 다시 누르면 남은 사진만 보낸다. */
    List<Row> contentTargets() {
        List<Row> targets = new ArrayList<>();
        for (Row row : workRows()) {
            if (row.wantsContentName()) targets.add(row);
        }
        return targets;
    }

    /** 바로 이름 짓기. 사진을 보내는 데 동의한 적이 있는 AI만 쓰고, 처음이면 번역만 한다. */
    private void autoName(List<Row> received) {
        List<Row> current = new ArrayList<>();
        for (Row row : received) if (rows.contains(row)) current.add(row);
        AiProvider provider = aiProvider();
        List<Row> photos = AutoNaming.aiTargets(current, hasAiKey(provider) && aiConsent());
        Runnable translateRest = () -> {
            List<Row> waiting = new ArrayList<>();
            for (Row row : AutoNaming.translateTargets(current)) if (rows.contains(row)) waiting.add(row);
            if (!waiting.isEmpty()) translate(waiting, language());
        };
        if (photos.isEmpty()) {
            translateRest.run();
            return;
        }
        nameByContent(photos, provider);
        if (activity == Activity.NAMING) followUp = translateRest;
        else translateRest.run();
    }

    /** 사진 내용을 보고 한국어 제목을 짓는다. 줄인 사진이 고른 AI 서비스(Google 또는 Anthropic)로 전송된다. */
    void nameByContent(List<Row> confirmed, AiProvider provider) {
        if (activity != null || !hasAiKey(provider)) return;
        // 사용자가 확인 창에서 본 사진만 보낸다. 창이 떠 있는 동안 목록에서 빠졌거나 바뀐 것은 뺀다.
        List<Row> selection = new ArrayList<>();
        for (Row row : confirmed) {
            if (rows.contains(row) && row.wantsContentName()) selection.add(row);
        }
        if (selection.isEmpty()) return;
        String key = aiKey(provider);
        String model = aiModel(provider);
        namingLabel = provider.label + " (" + model + ")";
        start(Activity.NAMING, selection.size());
        CancellationSignal signal = cancellation;
        worker.execute(() -> {
            int count = 0;
            int errors = 0;
            String stopped = null;
            boolean waited = false;
            long last = SystemClock.elapsedRealtime();
            List<Runnable> results = new ArrayList<>();
            try {
                for (Row row : selection) {
                    if (signal.isCanceled() || stopped != null) break;
                    try {
                        byte[] jpeg;
                        try {
                            jpeg = readPhoto(row);
                        } catch (Exception unreadable) {
                            throw new GeminiTitles.Failure("사진을 열 수 없어요. 파일을 다시 골라 주세요.");
                        }
                        String title;
                        try {
                            title = provider.title(key, model, jpeg, signal);
                        } catch (GeminiTitles.Failure busy) {
                            // 분당 한도는 잠깐 기다리면 풀린다. 한 번만 기다렸다가 다시 보낸다.
                            if (!busy.retryLater || waited || !pause(signal, 35_000)) throw busy;
                            waited = true;
                            title = provider.title(key, model, jpeg, signal);
                        }
                        // 기다린 뒤에 풀렸으면 다음에 또 걸렸을 때 다시 한 번 기다려 준다.
                        waited = false;
                        String stem = FilenameRules.describedStem(FilenameRules.stem(row.originalName),
                                titles.after(title));
                        String error = FilenameRules.validationError(stem, row.extension());
                        if (error != null) throw new IllegalArgumentException(error);
                        UsageDialog.recordTranslation(context, provider.id);
                        results.add(() -> {
                            row.proposedStem = stem;
                            row.language = null;
                            row.google = row.remember = false;
                            row.automatic = row.ai = true;
                            row.error = null;
                        });
                    } catch (GeminiTitles.Failure failure) {
                        if (signal.isCanceled()) break;
                        String message = failure.getMessage();
                        if (failure.stopsBatch) {
                            // 이 사진의 잘못이 아니므로 사진에는 오류를 달지 않고 작업만 멈춘다.
                            stopped = message;
                            break;
                        }
                        errors++;
                        results.add(() -> row.error = message);
                    } catch (Exception e) {
                        if (signal.isCanceled()) break;
                        errors++;
                        String message = e instanceof IllegalArgumentException && e.getMessage() != null
                                ? e.getMessage() : "사진을 보내지 못했어요. 인터넷 연결을 확인하세요.";
                        results.add(() -> row.error = message);
                    }
                    count++;
                    if (SystemClock.elapsedRealtime() - last >= 150 || results.size() >= 256) {
                        publish(results, count);
                        last = SystemClock.elapsedRealtime();
                    }
                }
            } finally {
                publish(results, count);
                int done = count - errors;
                String summary = signal.isCanceled() ? "이름 짓기를 중지했어요."
                        : stopped != null ? stopped + (done > 0 ? " (" + done + "장은 이름을 지었어요.)" : "")
                        : errors > 0 ? "이름을 짓지 못한 사진 " + errors + "개를 확인하세요." : "새 이름을 확인하고 적용하세요.";
                main.post(() -> finish(summary));
            }
        });
    }

    /** 사용자가 골라 준 주소로 먼저 읽는다. 그 주소의 권한만 있고 미디어 보관함 권한은 없을 수 있다. */
    private byte[] readPhoto(Row row) throws java.io.IOException {
        try {
            return PhotoSample.jpeg(resolver, row.document.uri);
        } catch (java.io.IOException | RuntimeException first) {
            if (row.mediaUri == null || row.mediaUri.equals(row.document.uri)) throw first;
            return PhotoSample.jpeg(resolver, row.mediaUri);
        }
    }

    /** [millis] 동안 기다린다. 중지를 누르면 바로 false로 끝난다. */
    private static boolean pause(CancellationSignal signal, long millis) {
        long end = SystemClock.elapsedRealtime() + millis;
        while (SystemClock.elapsedRealtime() < end) {
            if (signal.isCanceled()) return false;
            SystemClock.sleep(250);
        }
        return !signal.isCanceled();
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
            // 한 번에 바꾼 파일은 같은 시각으로 기록해 되돌리기 화면에서 한 묶음으로 보인다.
            long startedAt = System.currentTimeMillis();
            List<RenameHistory.Entry> renamed = new ArrayList<>();
            long last = SystemClock.elapsedRealtime();
            for (Row row : selection) {
                if (signal.isCanceled()) break;
                String requested = row.proposedName();
                DocumentFiles.Entry result = saveOne(row, requested, destination);
                if (result.error == null) {
                    successes++;
                    if (!requested.equals(result.name)) adjusted++;
                    if (row.remember) titles.remember(FilenameRules.stem(row.originalName), row.language, row.proposedStem);
                    if (!copy && result.uri != null && !row.originalName.equals(result.name)) {
                        Uri where = row.mediaUri != null ? row.mediaUri : result.uri;
                        renamed.add(new RenameHistory.Entry(startedAt, where.toString(),
                                row.originalName, result.name));
                    }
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
                // 작업 도중 앱이 꺼져도 이미 바꾼 파일은 되돌릴 수 있게 중간중간 적어 둔다.
                if (renamed.size() >= 50) {
                    history.addAll(renamed);
                    renamed.clear();
                }
            }
            history.addAll(renamed);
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
