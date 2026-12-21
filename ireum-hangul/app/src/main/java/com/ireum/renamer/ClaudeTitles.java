package com.ireum.renamer;

import android.os.CancellationSignal;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 사진 내용을 보고 한국어 제목을 짓는 Claude(Messages API) 호출.
 * 안드로이드 6(API 23)까지 지원해야 해서 공식 Java SDK 대신 HttpURLConnection으로 직접 부른다.
 * 키는 요청 헤더로만 보내고 오류 글에는 절대 싣지 않는다.
 */
final class ClaudeTitles {
    static final String MODEL = "claude-opus-5-5";
    static final String VERSION = "2026-10-21";
    static final String FALLBACK_BETA = "server-side-fallback-2026-07-01";
    private static final String ENDPOINT = "https://api.anthropic.com/v1/messages";
    // 거절 시 서버가 다른 모델로 다시 돌리는 기능(fallbacks)을 받는 모델. 다른 모델에 보내면 400이 난다.
    private static final Pattern FALLBACK_MODELS =
            Pattern.compile("claude-(fable-5-[12]|opus-5(-5)?|sonnet-5-5)");
    // output_config.effort를 받는 모델(4.6 이후 세대).
    private static final Pattern EFFORT_MODELS =
            Pattern.compile("claude-((fable|mythos|opus|sonnet|haiku)-5(-\\d+)?|opus-4-[5-8]|sonnet-4-6)");

    static boolean supportsFallback(String model) {
        return FALLBACK_MODELS.matcher(model).matches();
    }

    static boolean supportsEffort(String model) {
        return EFFORT_MODELS.matcher(model).matches();
    }

    private ClaudeTitles() { }

    static Map<String, String> headers(String apiKey, String model) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("content-type", "application/json; charset=utf-8");
        headers.put("x-api-key", apiKey);
        headers.put("anthropic-version", VERSION);
        // 안전 분류기가 거절하면 같은 요청을 서버가 다른 모델로 다시 돌린다.
        if (supportsFallback(model)) headers.put("anthropic-beta", FALLBACK_BETA);
        return headers;
    }

    static String requestBody(String base64, String mimeType, String model) {
        try {
            JSONObject source = new JSONObject().put("type", "base64").put("media_type", mimeType).put("data", base64);
            JSONArray content = new JSONArray()
                    .put(new JSONObject().put("type", "image").put("source", source))
                    .put(new JSONObject().put("type", "text").put("text", "이 사진에 어울리는 제목을 지어 줘."));
            JSONObject schema = new JSONObject().put("type", "object")
                    .put("properties", new JSONObject().put("title", new JSONObject().put("type", "string")))
                    .put("required", new JSONArray().put("title"))
                    .put("additionalProperties", false);
            JSONObject output = new JSONObject()
                    .put("format", new JSONObject().put("type", "json_schema").put("schema", schema));
            // 짧은 제목 하나라 생각을 적게 시켜 빠르고 싸게 받는다.
            if (supportsEffort(model)) output.put("effort", "low");
            JSONObject body = new JSONObject()
                    .put("model", model)
                    .put("max_tokens", 2048)
                    .put("system", GeminiTitles.INSTRUCTION)
                    .put("messages", new JSONArray().put(new JSONObject().put("role", "user").put("content", content)))
                    .put("output_config", output);
            if (supportsFallback(model)) body.put("fallbacks", "default");
            return body.toString();
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    static String parseTitle(String raw) throws GeminiTitles.Failure {
        try {
            JSONObject root = new JSONObject(raw);
            if ("refusal".equals(root.optString("stop_reason"))) {
                throw new GeminiTitles.Failure("Claude가 이 사진의 이름 짓기를 거절했어요. 이름을 직접 입력하세요.");
            }
            JSONArray blocks = root.optJSONArray("content");
            StringBuilder text = new StringBuilder();
            for (int i = 0; blocks != null && i < blocks.length(); i++) {
                JSONObject block = blocks.optJSONObject(i);
                if (block != null && "text".equals(block.optString("type"))) text.append(block.optString("text", ""));
            }
            if (text.length() == 0) throw new GeminiTitles.Failure("AI가 제목을 만들지 못했어요.");
            JSONObject answer = new JSONObject(text.toString());
            String title = answer.isNull("title") ? "" : GeminiTitles.clean(answer.optString("title", ""));
            if (title.isEmpty()) throw new GeminiTitles.Failure("AI가 제목을 만들지 못했어요.");
            return title;
        } catch (JSONException e) {
            throw new GeminiTitles.Failure("AI 응답을 읽지 못했어요. 잠시 뒤 다시 시도하세요.");
        }
    }

    /** HTTP 응답에 맞는 실패. 성공(2xx)이면 null. [errorBody]는 원인을 가리는 데만 쓰고 보여 주지 않는다. */
    static GeminiTitles.Failure failure(int status, String errorBody) {
        if (status >= 200 && status < 300) return null;
        String body = errorBody == null ? "" : errorBody;
        if (status == 401 || status == 403) {
            return new GeminiTitles.Failure("Claude API 키를 확인하세요. 설정에서 키를 다시 입력할 수 있어요.", true, false);
        }
        if (status == 400 && body.contains("credit balance")) {
            return new GeminiTitles.Failure("Claude 크레딧이 부족해요. Claude Console에서 충전한 뒤 다시 시도하세요.",
                    true, false);
        }
        if (status == 400 && (body.contains("output_config") || body.contains("fallbacks")
                || body.contains("effort") || body.contains("json_schema"))) {
            return new GeminiTitles.Failure("이 모델에서는 쓸 수 없는 요청이에요. 설정에서 다른 모델을 고르세요.", true, false);
        }
        if (status == 400) return new GeminiTitles.Failure("이 사진은 AI가 처리하지 못했어요. 이름을 직접 입력하세요.");
        if (status == 404) {
            return new GeminiTitles.Failure("AI 모델을 찾을 수 없어요. 설정에서 다른 모델을 고르세요.", true, false);
        }
        if (status == 429) {
            return new GeminiTitles.Failure("Claude 사용 한도에 도달했어요. 잠시 뒤 남은 사진을 다시 시도하세요.", true, true);
        }
        if (status >= 500) return new GeminiTitles.Failure("Claude 서버가 바빠요. 잠시 뒤 다시 시도하세요.");
        return new GeminiTitles.Failure("Claude 요청에 실패했어요. (" + status + ")");
    }

    /** 사진 한 장의 제목을 받는다. 작업 스레드에서만 부른다. */
    static String title(String apiKey, String model, byte[] jpeg, CancellationSignal signal)
            throws GeminiTitles.Failure, IOException {
        if (!GeminiTitles.validKey(apiKey)) throw new GeminiTitles.Failure("Claude API 키를 먼저 입력하세요.");
        if (!AiModels.validModel(model)) model = MODEL;
        String body = requestBody(android.util.Base64.encodeToString(jpeg, android.util.Base64.NO_WRAP),
                "image/jpeg", model);
        HttpURLConnection connection = (HttpURLConnection) new URL(ENDPOINT).openConnection();
        try {
            connection.setConnectTimeout(15_000);
            connection.setReadTimeout(120_000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            for (Map.Entry<String, String> header : headers(apiKey, model).entrySet()) {
                connection.setRequestProperty(header.getKey(), header.getValue());
            }
            if (signal != null) signal.setOnCancelListener(() -> new Thread(connection::disconnect).start());
            try (OutputStream out = connection.getOutputStream()) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
            if (signal != null) signal.throwIfCanceled();
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                String detail = "";
                try {
                    InputStream error = connection.getErrorStream();
                    if (error != null) detail = GeminiTitles.read(error);
                } catch (IOException ignored) {
                    // 원인을 못 읽어도 상태 번호만으로 안내한다.
                }
                throw failure(status, detail);
            }
            return parseTitle(GeminiTitles.read(connection.getInputStream()));
        } finally {
            if (signal != null) signal.setOnCancelListener(null);
            connection.disconnect();
        }
    }
}
