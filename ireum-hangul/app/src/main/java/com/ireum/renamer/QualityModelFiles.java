package com.ireum.renamer;

import android.os.CancellationSignal;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

final class QualityModelFiles {
    private static final class Model {
        final String filename;
        final String url;
        final long size;
        final String digest;

        Model(String name, String revision, long size, String digest) {
            filename = name + "-Q4_K_M.gguf";
            url = "https://huggingface.co/tencent/" + name + "-GGUF/resolve/" + revision + "/" + filename;
            this.size = size;
            this.digest = digest;
        }
    }

    private static final Model MT2 = new Model("Hy-MT2-1.8B",
            "6c541cd9ceb0f6ae60efb2c29fb597a498203db1", 1_133_080_448L,
            "dc5f44fcf1fa496ee7ad725982c0c8c553a4de00259b53af84c4b89fb0c06699");
    private static final Model MT3 = new Model("Hy-MT3-1.8B",
            "02969629feae5b30a9c084179517a5de188f8862", 1_348_432_160L,
            "bae6e591103654ff43ef0de7d1492f6e6df1f955505f6bb2cc52e86fc399a942");
    private static final String DOWNLOAD_ERROR = "번역 모델을 내려받을 수 없어요. 인터넷 연결과 저장 공간을 확인해 주세요.";
    private final File directory;

    QualityModelFiles(File directory) {
        this.directory = directory;
    }

    private Model info(String engine) {
        switch (engine) {
            case "hy-mt2": return MT2;
            case "hy-mt3": return MT3;
            default: throw new IllegalArgumentException("지원하지 않는 번역 모델이에요.");
        }
    }

    File model(String engine) {
        return new File(directory, info(engine).filename);
    }

    private File partial(String engine) {
        return new File(directory, info(engine).filename + ".part");
    }

    boolean installed(String engine) {
        return model(engine).length() == info(engine).size;
    }

    void remove(String engine) throws IOException {
        for (File file : new File[]{model(engine), partial(engine)}) {
            if (file.exists() && !file.delete()) {
                throw new IOException("모델 파일을 지우지 못했어요. 다시 시도해 주세요.");
            }
        }
    }

    void download(String engine, CancellationSignal cancellation, TranslationEngine.Progress progress)
            throws Exception {
        if (installed(engine)) {
            return;
        }
        File part = partial(engine);
        Model spec = info(engine);
        if (part.length() > spec.size && !part.delete()) {
            throw new IOException(DOWNLOAD_ERROR);
        }
        byte[] buffer = new byte[128 * 1024];
        if (part.length() < spec.size) {
            try {
                transfer(spec, part, cancellation, progress, buffer);
            } catch (IOException failure) {
                cancellation.throwIfCanceled();
                throw new IOException(DOWNLOAD_ERROR, failure);
            }
        }
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        try (InputStream input = new FileInputStream(part)) {
            int length;
            while ((length = input.read(buffer)) != -1) {
                cancellation.throwIfCanceled();
                sha.update(buffer, 0, length);
            }
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : sha.digest()) {
            hex.append(Character.forDigit((b >>> 4) & 15, 16));
            hex.append(Character.forDigit(b & 15, 16));
        }
        if (part.length() != spec.size || !spec.digest.contentEquals(hex)) {
            remove(engine);
            throw new IOException("내려받은 모델이 손상됐어요. 다시 내려받아 주세요.");
        }
        cancellation.throwIfCanceled();
        if (!part.renameTo(model(engine))) {
            throw new IOException("모델을 저장하지 못했어요. 저장 공간을 확인해 주세요.");
        }
    }

    private void transfer(Model spec, File part, CancellationSignal cancellation,
                          TranslationEngine.Progress progress, byte[] buffer) throws IOException {
        long offset = part.length();
        HttpURLConnection connection = (HttpURLConnection) new URL(spec.url).openConnection();
        connection.setConnectTimeout(20_000);
        connection.setReadTimeout(30_000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("Accept-Encoding", "identity");
        if (offset > 0) {
            connection.setRequestProperty("Range", "bytes=" + offset + "-");
        }
        try {
            int status = connection.getResponseCode();
            if (status == HttpURLConnection.HTTP_OK) {
                offset = 0;
            } else if (status == HttpURLConnection.HTTP_PARTIAL) {
                String range = connection.getHeaderField("Content-Range");
                if (range == null || !range.startsWith("bytes " + offset + "-")) {
                    throw new IOException(DOWNLOAD_ERROR);
                }
            } else {
                throw new IOException(DOWNLOAD_ERROR);
            }
            if (!"https".equals(connection.getURL().getProtocol())
                    || directory.getUsableSpace() < spec.size - offset) {
                throw new IOException(DOWNLOAD_ERROR);
            }
            int last = -1;
            try (InputStream in = new BufferedInputStream(connection.getInputStream());
                 FileOutputStream out = new FileOutputStream(part, offset != 0)) {
                int count;
                while ((count = in.read(buffer)) != -1) {
                    cancellation.throwIfCanceled();
                    offset += count;
                    if (offset > spec.size) {
                        throw new IOException(DOWNLOAD_ERROR);
                    }
                    out.write(buffer, 0, count);
                    int percent = (int) (offset * 99L / spec.size);
                    if (percent != last) {
                        progress.update(percent);
                        last = percent;
                    }
                }
                out.getFD().sync();
            }
            if (offset != spec.size) {
                throw new IOException(DOWNLOAD_ERROR);
            }
        } finally {
            connection.disconnect();
        }
    }
}
