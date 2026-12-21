package com.ireum.renamer;

import android.os.CancellationSignal;

import net.ladenthin.llama.LlamaModel;
import net.ladenthin.llama.callback.CancellationToken;
import net.ladenthin.llama.parameters.InferenceParameters;
import net.ladenthin.llama.parameters.ModelParameters;

import java.io.File;
import java.util.Locale;

/** Loaded once per batch on a supported 64-bit device. Both Hy-MT models use the same chat format. */
final class QualityTranslator implements AutoCloseable {
    final File file;
    private final LlamaModel model;

    QualityTranslator(File file, CancellationSignal cancellation) {
        this.file = file;
        int threads = Math.min(4, Runtime.getRuntime().availableProcessors());
        ModelParameters parameters = new ModelParameters()
                .setModel(file.getAbsolutePath()).setOffline(true)
                .setCtxSize(1024).setParallel(1).setGpuLayers(0)
                .setBatchSize(256).setUbatchSize(128)
                .setThreads(threads).setThreadsBatch(threads).disableLog();
        model = new LlamaModel(parameters, progress -> !cancellation.isCanceled());
    }

    String translate(String title, String tag, CancellationSignal cancellation) {
        String language = tag == null ? "" : Locale.forLanguageTag(tag).getDisplayName(Locale.ENGLISH) + " ";
        String prompt = "<｜hy_begin▁of▁sentence｜><｜hy_User｜>Translate the following " + language
                + "title into natural Korean. Only output the translated result, without any extra explanation.\n\n"
                + title.replace("<｜", "＜｜") + "<｜hy_Assistant｜>";
        InferenceParameters options = new InferenceParameters(prompt).withCachePrompt(true)
                .withNPredict(160).withTopK(20).withTopP(0.6f).withTemperature(0.7f)
                .withRepeatPenalty(1.05f).withSeed(42)
                .withStopStrings("<｜hy_place▁holder▁no▁2｜>", "<｜hy_User｜>", "\n");
        CancellationToken token = new CancellationToken();
        cancellation.setOnCancelListener(token::cancel);
        try {
            cancellation.throwIfCanceled();
            String result = model.complete(options, token);
            cancellation.throwIfCanceled();
            return result.trim();
        } finally {
            cancellation.setOnCancelListener(null);
        }
    }

    @Override
    public void close() {
        model.close();
    }
}
