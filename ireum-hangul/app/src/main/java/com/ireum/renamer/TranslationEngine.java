package com.ireum.renamer;

import android.content.Context;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.Process;
import android.util.LruCache;

import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.nl.languageid.LanguageIdentification;
import com.google.mlkit.nl.languageid.LanguageIdentifier;
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions;
import com.google.mlkit.nl.translate.TranslateLanguage;
import com.google.mlkit.nl.translate.Translation;
import com.google.mlkit.nl.translate.Translator;
import com.google.mlkit.nl.translate.TranslatorOptions;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Blocking operations run on the session worker. A batch reuses its loaded translators. */
final class TranslationEngine implements AutoCloseable {
    interface Progress {
        void update(int percent);
    }

    private static final String MT2_LANGUAGES = "zh en fr pt es ja tr ru ar ko th it de vi ms id tl hi "
            + "zh-Hant pl cs nl km my fa gu ur te mr he bn ta uk bo kk mn ug yue";
    private static final String MT3_LANGUAGES = MT2_LANGUAGES + " el cy si ro ca pa hu gl sd bg eu as sr "
            + "af or hr lb kn sk mt ml sl eo sa sq yi lo mk hy jv be ka su lt az ceb lv uz war et ky sw "
            + "fi tk am sv tg so da tt mg nb ba ht nn ku kk-Cyrl is ckb mn-Cyrl ga ps gd ne";

    private final LruCache<String, String> translatedTitles = new LruCache<>(512);
    private final QualityModelFiles files;
    private LanguageIdentifier identifier;
    private Translator translator;
    private String translatorSource;
    private QualityTranslator quality;

    TranslationEngine(Context context) {
        files = new QualityModelFiles(context.getNoBackupFilesDir());
    }

    static boolean qualitySupported() {
        return Build.VERSION.SDK_INT >= 28 && Process.is64Bit()
                && (Arrays.asList(Build.SUPPORTED_ABIS).contains("arm64-v8a")
                || Arrays.asList(Build.SUPPORTED_ABIS).contains("x86_64"));
    }

    String[] languageTags(String engine) {
        switch (engine) {
            case "hy-mt2":
                return MT2_LANGUAGES.split(" ");
            case "hy-mt3":
                return MT3_LANGUAGES.split(" ");
            default:
                return TranslateLanguage.getAllLanguages().toArray(new String[0]);
        }
    }

    boolean installed(String engine) {
        return "google".equals(engine) || (qualitySupported() && files.installed(engine));
    }

    synchronized void download(String engine, String sourceTag, CancellationSignal cancellation,
                               Progress progress) throws Exception {
        cancellation.throwIfCanceled();
        progress.update(0);
        if ("google".equals(engine)) {
            String language = sourceTag == null ? "en" : basicLanguage(sourceTag);
            prepareGoogle("ko".equals(language) ? "en" : language, cancellation);
        } else {
            checkDevice();
            files.download(engine, cancellation, progress);
        }
        cancellation.throwIfCanceled();
        progress.update(100);
    }

    synchronized void remove(String engine) throws IOException {
        if (!"google".equals(engine)) {
            releaseQuality();
            files.remove(engine);
            translatedTitles.evictAll();
        }
    }

    synchronized String translate(String title, String sourceTag, String engine,
                                  CancellationSignal cancellation) throws Exception {
        cancellation.throwIfCanceled();
        KoreanTitle input = new KoreanTitle(title);
        if (!input.needsTranslation() || "ko".equals(sourceTag)) {
            return title;
        }
        String key = engine + "\n" + sourceTag + "\n" + input.words;
        String result = translatedTitles.get(key);
        if (result == null) {
            result = input.curated(sourceTag);
            if (result == null && "google".equals(engine)) {
                String source = basicLanguage(sourceTag == null ? detect(input.words, cancellation) : sourceTag);
                if ("ko".equals(source)) {
                    return title;
                }
                prepareGoogle(source, cancellation);
                result = await(translator.translate(input.words), cancellation);
            } else if (result == null) {
                checkDevice();
                File model = files.model(engine);
                if (!files.installed(engine)) {
                    throw new IOException("설정에서 선택한 번역 모델을 먼저 내려받아 주세요.");
                }
                try {
                    if (quality == null || !quality.file.equals(model)) {
                        releaseQuality();
                        quality = new QualityTranslator(model, cancellation);
                    }
                    result = quality.translate(input.words, sourceTag, cancellation);
                } catch (LinkageError | RuntimeException error) {
                    cancellation.throwIfCanceled();
                    throw new IOException("고품질 번역을 실행할 수 없어요. 기기 메모리를 확인해 주세요.", error);
                }
            }
            cancellation.throwIfCanceled();
            if (result == null || result.trim().isEmpty()) {
                throw new IOException("번역 결과가 비어 있어요. 원본 언어를 선택해 주세요.");
            }
            result = KoreanTitle.refine(result);
            translatedTitles.put(key, result);
        }
        return input.complete(result);
    }

    private static void checkDevice() throws IOException {
        if (!qualitySupported()) {
            throw new IOException("이 번역 모델은 Android 9 이상의 64비트 기기에서 사용할 수 있어요.");
        }
    }

    private String detect(String words, CancellationSignal cancellation) throws Exception {
        if (identifier == null) {
            identifier = LanguageIdentification.getClient(new LanguageIdentificationOptions.Builder()
                    .setConfidenceThreshold(0.35f).build());
        }
        String tag = await(identifier.identifyLanguage(words), cancellation);
        if ("und".equals(tag)) {
            if (words.matches(".*[ぁ-ヿ].*")) {
                return "ja";
            }
            if (words.matches(".*[一-鿿].*")) {
                return "zh";
            }
            if (words.matches("[\\p{ASCII}]+")) {
                return "en";
            }
            throw new IOException("원본 언어를 자동으로 찾지 못했어요. 언어를 직접 선택해 주세요.");
        }
        return tag;
    }

    private static String basicLanguage(String tag) throws IOException {
        String language = TranslateLanguage.fromLanguageTag(tag);
        if (language == null) {
            throw new IOException("Google 번역에서 지원하지 않는 언어예요. 다른 번역 모델을 선택해 주세요.");
        }
        return language;
    }

    private void prepareGoogle(String source, CancellationSignal cancellation) throws Exception {
        if (source.equals(translatorSource)) {
            return;
        }
        closeGoogle();
        Translator client = Translation.getClient(new TranslatorOptions.Builder()
                .setSourceLanguage(source).setTargetLanguage(TranslateLanguage.KOREAN).build());
        try {
            await(client.downloadModelIfNeeded(new DownloadConditions.Builder().build()), cancellation);
            translator = client;
            translatorSource = source;
        } catch (Exception error) {
            client.close();
            cancellation.throwIfCanceled();
            throw new IOException("번역 모델을 준비할 수 없어요. 인터넷 연결과 저장 공간을 확인해 주세요.", error);
        }
    }

    private static <T> T await(Task<T> task, CancellationSignal cancellation) throws Exception {
        while (true) {
            cancellation.throwIfCanceled();
            try {
                return Tasks.await(task, 400, TimeUnit.MILLISECONDS);
            } catch (TimeoutException ignored) {
                // ML Kit downloads can outlive a cancelled batch.
            } catch (ExecutionException error) {
                throw new IOException("제목을 번역하지 못했어요. 원본 언어를 확인해 주세요.", error);
            }
        }
    }

    private void closeGoogle() {
        if (translator != null) {
            translator.close();
            translator = null;
            translatorSource = null;
        }
    }

    private void releaseQuality() {
        if (quality != null) {
            quality.close();
            quality = null;
        }
    }

    @Override
    public synchronized void close() {
        closeGoogle();
        releaseQuality();
        if (identifier != null) {
            identifier.close();
            identifier = null;
        }
    }
}
