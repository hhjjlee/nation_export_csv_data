package com.ireum.renamer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Map;

public class ClaudeTitlesTest {
    @Test public void requestBody_sendsThePhotoFirstAndAsksForJson() throws Exception {
        JSONObject body = new JSONObject(ClaudeTitles.requestBody("QUJD", "image/jpeg"));
        assertEquals("claude-opus-5-5", body.getString("model"));
        assertTrue(body.getInt("max_tokens") >= 1024);
        JSONArray content = body.getJSONArray("messages").getJSONObject(0).getJSONArray("content");
        JSONObject image = content.getJSONObject(0);
        assertEquals("image", image.getString("type"));
        assertEquals("base64", image.getJSONObject("source").getString("type"));
        assertEquals("image/jpeg", image.getJSONObject("source").getString("media_type"));
        assertEquals("QUJD", image.getJSONObject("source").getString("data"));
        assertEquals("text", content.getJSONObject(1).getString("type"));
        JSONObject format = body.getJSONObject("output_config").getJSONObject("format");
        assertEquals("json_schema", format.getString("type"));
        JSONObject schema = format.getJSONObject("schema");
        assertEquals("string", schema.getJSONObject("properties").getJSONObject("title").getString("type"));
        assertEquals("title", schema.getJSONArray("required").getString(0));
        assertFalse(schema.getBoolean("additionalProperties"));
        assertEquals("default", body.getString("fallbacks"));
        assertTrue(body.getString("system").contains("한국어"));
    }

    @Test public void requestBody_leavesOutSettingsTheModelRejects() throws Exception {
        JSONObject body = new JSONObject(ClaudeTitles.requestBody("QUJD", "image/jpeg"));
        assertFalse(body.has("temperature"));
        assertFalse(body.has("top_p"));
        assertFalse(body.has("top_k"));
        assertFalse(body.has("thinking"));
    }

    @Test public void headers_carryKeyVersionAndFallbackBeta() {
        Map<String, String> headers = ClaudeTitles.headers("sk-ant-test-0000000000000000");
        assertEquals("sk-ant-test-0000000000000000", headers.get("x-api-key"));
        assertEquals("2026-10-21", headers.get("anthropic-version"));
        assertEquals("server-side-fallback-2026-07-01", headers.get("anthropic-beta"));
    }

    @Test public void parseTitle_readsTheTextBlockAndSkipsThinking() throws Exception {
        String raw = "{\"stop_reason\":\"end_turn\",\"content\":["
                + "{\"type\":\"thinking\",\"thinking\":\"\",\"signature\":\"x\"},"
                + "{\"type\":\"text\",\"text\":\"{\\\"title\\\":\\\"해변 노을\\\"}\"}]}";
        assertEquals("해변 노을", ClaudeTitles.parseTitle(raw));
    }

    @Test public void parseTitle_cleansTheTitleForAFileName() throws Exception {
        assertEquals("가족 모임", ClaudeTitles.parseTitle(answer("  가족/모임. ")));
    }

    @Test public void parseTitle_refusalFailsOnlyThisPhoto() {
        try {
            ClaudeTitles.parseTitle("{\"stop_reason\":\"refusal\",\"content\":[]}");
            fail();
        } catch (GeminiTitles.Failure failure) {
            assertFalse(failure.stopsBatch);
            assertTrue(failure.getMessage().contains("직접"));
        }
    }

    @Test public void parseTitle_rejectsEmptyNullOrBrokenAnswers() throws Exception {
        for (String raw : new String[]{
                "{\"stop_reason\":\"max_tokens\",\"content\":[{\"type\":\"thinking\",\"thinking\":\"\"}]}",
                answer(""),
                "{\"stop_reason\":\"end_turn\",\"content\":[{\"type\":\"text\",\"text\":\"{\\\"title\\\":null}\"}]}",
                "{\"stop_reason\":\"end_turn\",\"content\":[{\"type\":\"text\",\"text\":\"not json\"}]}",
                "nonsense"}) {
            try {
                ClaudeTitles.parseTitle(raw);
                fail(raw);
            } catch (GeminiTitles.Failure expected) {
                assertFalse(expected.getMessage().contains("null"));
            }
        }
    }

    @Test public void failure_keyAndBillingProblemsStopTheBatch() {
        assertTrue(ClaudeTitles.failure(401, "").stopsBatch);
        assertTrue(ClaudeTitles.failure(403, "").stopsBatch);
        GeminiTitles.Failure credit = ClaudeTitles.failure(400,
                "{\"type\":\"error\",\"error\":{\"type\":\"invalid_request_error\","
                        + "\"message\":\"Your credit balance is too low to access the Anthropic API.\"}}");
        assertTrue(credit.stopsBatch);
        assertTrue(credit.getMessage().contains("크레딧"));
        assertTrue(ClaudeTitles.failure(404, "").stopsBatch);
    }

    @Test public void failure_rateLimitWaitsAndOverloadRetriesPerPhoto() {
        GeminiTitles.Failure limit = ClaudeTitles.failure(429, "");
        assertTrue(limit.stopsBatch);
        assertTrue(limit.retryLater);
        assertFalse(ClaudeTitles.failure(529, "").stopsBatch);
        assertFalse(ClaudeTitles.failure(500, "").stopsBatch);
        assertFalse(ClaudeTitles.failure(400, "{\"error\":{\"message\":\"Could not process image\"}}").stopsBatch);
        assertNull(ClaudeTitles.failure(200, ""));
    }

    @Test public void failure_neverEchoesTheServerText() {
        String secret = "sk-ant-api03-SECRET";
        for (int status : new int[]{400, 401, 403, 404, 429, 500, 529, 418}) {
            assertFalse(ClaudeTitles.failure(status, secret).getMessage().contains("SECRET"));
        }
    }

    private static String answer(String title) throws Exception {
        String inner = new JSONObject().put("title", title).toString();
        return new JSONObject().put("stop_reason", "end_turn").put("content", new JSONArray()
                .put(new JSONObject().put("type", "text").put("text", inner))).toString();
    }
}
