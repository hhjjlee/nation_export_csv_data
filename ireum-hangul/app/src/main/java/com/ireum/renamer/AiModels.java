package com.ireum.renamer;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** 입력한 API 키로 그 회사에서 지금 쓸 수 있는 모델 목록을 받는다. */
final class AiModels {
    private static final Pattern MODEL = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,99}");

    static final class Model {
        final String id;
        final String label;

        Model(String id, String label) {
            this.id = id;
            this.label = label == null || label.isEmpty() ? id : label;
        }
    }

    private AiModels() { }

    /** 요청 주소와 본문에 그대로 넣어도 되는 이름인지(글자·숫자·점·붙임표·밑줄만). */
    static boolean validModel(String model) {
        return model != null && MODEL.matcher(model).matches() && !model.contains("..");
    }

    static List<Model> parseGemini(String raw) {
        List<Model> models = new ArrayList<>();
        try {
            JSONArray list = new JSONObject(raw).optJSONArray("models");
            for (int i = 0; list != null && i < list.length(); i++) {
                JSONObject item = list.optJSONObject(i);
                if (item == null) continue;
                JSONArray methods = item.optJSONArray("supportedGenerationMethods");
                boolean generates = false;
                for (int j = 0; methods != null && j < methods.length(); j++) {
                    if ("generateContent".equals(methods.optString(j))) generates = true;
                }
                String id = item.optString("name", "").replaceFirst("^models/", "");
                if (generates && validModel(id)) models.add(new Model(id, item.optString("displayName", "")));
            }
        } catch (JSONException ignored) {
            // 목록을 못 읽으면 빈 목록. 화면에서 기본 모델과 직접 입력을 보여 준다.
        }
        return models;
    }

    static List<Model> parseClaude(String raw) {
        List<Model> models = new ArrayList<>();
        try {
            JSONArray list = new JSONObject(raw).optJSONArray("data");
            for (int i = 0; list != null && i < list.length(); i++) {
                JSONObject item = list.optJSONObject(i);
                String id = item == null ? "" : item.optString("id", "");
                if (validModel(id)) models.add(new Model(id, item.optString("display_name", "")));
            }
        } catch (JSONException ignored) {
            // 위와 같다.
        }
        return models;
    }

    /** 지금 고른 모델이 목록에 없으면(직접 입력한 모델 등) 맨 앞에 넣는다. */
    static List<Model> withChoice(List<Model> models, String chosen) {
        List<Model> merged = new ArrayList<>(models);
        boolean present = false;
        for (Model model : models) if (model.id.equals(chosen)) present = true;
        if (!present && validModel(chosen)) merged.add(0, new Model(chosen, chosen));
        return merged;
    }

    /** 작업 스레드에서만 부른다. */
    static List<Model> fetch(AiProvider provider, String key) throws IOException, GeminiTitles.Failure {
        if (!GeminiTitles.validKey(key)) throw new GeminiTitles.Failure(provider.label + " API 키를 먼저 입력하세요.");
        boolean claude = provider == AiProvider.CLAUDE;
        URL url = new URL(claude ? "https://api.anthropic.com/v1/models?limit=100"
                : "https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        try {
            connection.setConnectTimeout(15_000);
            connection.setReadTimeout(30_000);
            connection.setInstanceFollowRedirects(false);
            if (claude) {
                connection.setRequestProperty("x-api-key", key);
                connection.setRequestProperty("anthropic-version", ClaudeTitles.VERSION);
            } else {
                connection.setRequestProperty("x-goog-api-key", key);
            }
            int status = connection.getResponseCode();
            if (status == 401 || status == 403 || (!claude && status == 400)) {
                throw new GeminiTitles.Failure(provider.label + " API 키를 확인하세요.");
            }
            if (status < 200 || status >= 300) throw new GeminiTitles.Failure("모델 목록을 받지 못했어요. (" + status + ")");
            String body = GeminiTitles.read(connection.getInputStream());
            return claude ? parseClaude(body) : parseGemini(body);
        } finally {
            connection.disconnect();
        }
    }
}
