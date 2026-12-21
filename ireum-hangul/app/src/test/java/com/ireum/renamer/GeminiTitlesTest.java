package com.ireum.renamer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONObject;
import org.junit.Test;

public class GeminiTitlesTest {
    @Test public void requestBody_carriesThePhotoAndAskForJson() throws Exception {
        JSONObject body = new JSONObject(GeminiTitles.requestBody("QUJD", "image/jpeg"));
        JSONObject part = body.getJSONArray("contents").getJSONObject(0).getJSONArray("parts").getJSONObject(0);
        assertEquals("QUJD", part.getJSONObject("inlineData").getString("data"));
        assertEquals("image/jpeg", part.getJSONObject("inlineData").getString("mimeType"));
        JSONObject config = body.getJSONObject("generationConfig");
        assertEquals("application/json", config.getString("responseMimeType"));
        // 오래전부터 지원되는 responseSchema(대문자 형식)를 쓴다.
        assertEquals("OBJECT", config.getJSONObject("responseSchema").getString("type"));
        assertEquals("STRING", config.getJSONObject("responseSchema").getJSONObject("properties")
                .getJSONObject("title").getString("type"));
        assertTrue(body.getJSONObject("systemInstruction").toString().contains("한국어"));
    }

    @Test public void parseTitle_readsTheAnswerAndIgnoresThoughts() throws Exception {
        String raw = "{\"candidates\":[{\"content\":{\"parts\":["
                + "{\"thought\":true,\"text\":\"생각 중\"},"
                + "{\"text\":\"{\\\"title\\\":\\\"해변 노을\\\"}\"}]},\"finishReason\":\"STOP\"}]}";
        assertEquals("해변 노을", GeminiTitles.parseTitle(raw));
    }

    @Test public void parseTitle_cleansTheTitleForAFileName() throws Exception {
        assertEquals("가족 모임", GeminiTitles.parseTitle(answer("  가족/모임. ")));
        assertEquals("강아지 산책", GeminiTitles.parseTitle(answer("\"강아지: 산책\"")));
        assertTrue(GeminiTitles.parseTitle(answer("가".repeat(100))).length() <= GeminiTitles.MAX_TITLE);
    }

    @Test public void parseTitle_rejectsBlockedOrEmptyAnswers() {
        for (String raw : new String[] {
                "{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}",
                "{\"candidates\":[{\"finishReason\":\"SAFETY\"}]}",
                "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"{\\\"title\\\":\\\"  \\\"}\"}]}}]}",
                "not json"}) {
            try {
                GeminiTitles.parseTitle(raw);
                fail("받아들이면 안 되는 응답: " + raw);
            } catch (GeminiTitles.Failure expected) {
                assertFalse(expected.getMessage().isEmpty());
            } catch (Exception other) {
                fail("GeminiTitles.Failure여야 해요: " + other);
            }
        }
    }

    @Test public void keyAndQuotaErrors_stopTheWholeBatch() {
        String badKey = "{\"error\":{\"code\":400,\"message\":\"API key not valid. Please pass a valid API key.\","
                + "\"status\":\"INVALID_ARGUMENT\",\"details\":[{\"reason\":\"API_KEY_INVALID\"}]}}";
        GeminiTitles.Failure key = GeminiTitles.failure(400, badKey);
        assertTrue(key.stopsBatch);
        assertTrue(key.getMessage().contains("키"));
        assertTrue(GeminiTitles.failure(401, "").stopsBatch);
        assertTrue(GeminiTitles.failure(403, "").stopsBatch);
        GeminiTitles.Failure quota = GeminiTitles.failure(429, "");
        assertTrue(quota.stopsBatch);
        assertTrue(quota.retryLater);
        assertTrue(quota.getMessage().contains("한도"));
        assertTrue(GeminiTitles.failure(404, "").stopsBatch);
    }

    @Test public void onePhotoErrors_doNotStopTheBatch() {
        String badImage = "{\"error\":{\"code\":400,\"message\":\"Unable to process input image.\","
                + "\"status\":\"INVALID_ARGUMENT\"}}";
        GeminiTitles.Failure image = GeminiTitles.failure(400, badImage);
        assertFalse(image.stopsBatch);
        assertFalse(image.getMessage().contains("키"));
        GeminiTitles.Failure server = GeminiTitles.failure(503, "");
        assertFalse(server.stopsBatch);
        assertTrue(server.getMessage().contains("잠시"));
        assertNull(GeminiTitles.failure(200, ""));
    }

    @Test public void errorMessages_neverRepeatWhatTheServerSaid() {
        String echo = "{\"error\":{\"message\":\"key AIzaSECRETSECRETSECRET is wrong\"}}";
        for (int status : new int[] {400, 401, 403, 404, 429, 500}) {
            assertFalse(GeminiTitles.failure(status, echo).getMessage().contains("AIza"));
        }
    }

    @Test public void apiKey_mustBeAHeaderSafeToken() {
        assertTrue(GeminiTitles.validKey("AIzaSyA-1234567890abcdefghijklmnopqrstu"));
        assertFalse(GeminiTitles.validKey(""));
        assertFalse(GeminiTitles.validKey("short"));
        assertFalse(GeminiTitles.validKey("AIza with space 1234567890abcdefghijklmnopq"));
        assertFalse(GeminiTitles.validKey("AIza1234567890abcdefghijklmnopqrstu\nx"));
    }

    @Test public void photoExtensions_areRecognizedCaseInsensitively() {
        assertTrue(GeminiTitles.isPhoto("IMG_1.JPG"));
        assertTrue(GeminiTitles.isPhoto("a.heic"));
        assertTrue(GeminiTitles.isPhoto("a.webp"));
        assertFalse(GeminiTitles.isPhoto("report.pdf"));
        assertFalse(GeminiTitles.isPhoto("noextension"));
    }

    private static String answer(String title) throws Exception {
        String inner = new JSONObject().put("title", title).toString();
        return new JSONObject().put("candidates", new org.json.JSONArray().put(new JSONObject()
                .put("content", new JSONObject().put("parts", new org.json.JSONArray()
                        .put(new JSONObject().put("text", inner)))))).toString();
    }

    @Test public void parseTitle_rejectsANullTitle() {
        // 안드로이드의 JSON은 null 값을 "null"이라는 글자로 돌려준다. 그 글자가 파일 이름이 되면 안 된다.
        String raw = "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"{\\\"title\\\":null}\"}]}}]}";
        try {
            GeminiTitles.parseTitle(raw);
            fail("null 제목을 받아들였어요.");
        } catch (GeminiTitles.Failure expected) {
            assertFalse(expected.stopsBatch);
        }
    }

    @Test public void apiKey_acceptsEveryKeyShapeGoogleIssues() {
        // 새 형식의 키는 "AQ."로 시작하고 마침표가 들어간다(아래는 모양만 같은 가짜 값).
        assertTrue(GeminiTitles.validKey("AQ.Xx0xx0Xx0xXXXX_xXxxXxxxxXxXXxxX0xxxxxXXXxxxXxXx0Xx"));
        assertTrue(GeminiTitles.validKey("AQ.Xx0XX0Xx-X00xxxxxXXXX_XxX0xXXXXXxXXxxxxXxX0xxxXXX"));
        // 앞으로 다른 기호가 들어가도 헤더로 보낼 수 있는 글자면 받는다.
        assertTrue(GeminiTitles.validKey("key~with+other=symbols/0123456789"));
    }

    @Test public void apiKey_stillRejectsWhatCannotGoInAHeader() {
        assertFalse(GeminiTitles.validKey("AQ.Xx0xx0Xx0xXXXX xXxxXxxxxXxXXxxX0xxxxx"));
        assertFalse(GeminiTitles.validKey("AQ.Xx0xx0Xx0xXXXX\txXxxXxxxxXxXXxxX0xxxxx"));
        assertFalse(GeminiTitles.validKey("AQ.Xx0xx0Xx0xXXXX\r\nX-Injected: 1xxxxxxxxxxxx"));
        assertFalse(GeminiTitles.validKey("키키키키키키키키키키키키키키키키키키키키키키"));
        assertFalse(GeminiTitles.validKey(null));
    }

    @Test public void pastedKey_losesSurroundingBlanksAndLineBreaks() {
        // 붙여 넣을 때 앞뒤에 딸려 온 공백·줄바꿈 때문에 거부되면 안 된다.
        assertEquals("AQ.Xx0xx0Xx0xXXXX_xXxxXxxxxXxXX", GeminiTitles.tidyKey("  AQ.Xx0xx0Xx0xXXXX_xXxxXxxxxXxXX \n"));
        assertEquals("", GeminiTitles.tidyKey(null));
    }

    @Test public void endpoint_usesTheChosenModel() {
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-4-neon:generateContent",
                GeminiTitles.endpoint("gemini-4-neon"));
    }
}
