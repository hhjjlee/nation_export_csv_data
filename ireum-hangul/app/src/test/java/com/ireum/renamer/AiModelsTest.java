package com.ireum.renamer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

public class AiModelsTest {
    @Test public void geminiListKeepsOnlyModelsThatGenerateContent() throws Exception {
        String raw = "{\"models\":["
                + "{\"name\":\"models/gemini-flash-latest\",\"displayName\":\"Gemini Flash Latest\","
                + "\"supportedGenerationMethods\":[\"generateContent\",\"countTokens\"]},"
                + "{\"name\":\"models/text-embedding-004\",\"supportedGenerationMethods\":[\"embedContent\"]},"
                + "{\"name\":\"models/gemini-4-neon\",\"supportedGenerationMethods\":[\"generateContent\"]}]}";
        List<AiModels.Model> models = AiModels.parseGemini(raw);
        assertEquals(2, models.size());
        assertEquals("gemini-flash-latest", models.get(0).id);
        assertEquals("Gemini Flash Latest", models.get(0).label);
        assertEquals("gemini-4-neon", models.get(1).id);
        assertEquals("gemini-4-neon", models.get(1).label);
    }

    @Test public void claudeListReadsIdsAndNames() throws Exception {
        String raw = "{\"data\":[{\"type\":\"model\",\"id\":\"claude-opus-5-5\",\"display_name\":\"Claude Opus 5.5\"},"
                + "{\"type\":\"model\",\"id\":\"claude-haiku-5-5\"}],\"has_more\":false}";
        List<AiModels.Model> models = AiModels.parseClaude(raw);
        assertEquals(Arrays.asList("claude-opus-5-5", "claude-haiku-5-5"),
                Arrays.asList(models.get(0).id, models.get(1).id));
        assertEquals("Claude Opus 5.5", models.get(0).label);
        assertEquals("claude-haiku-5-5", models.get(1).label);
    }

    @Test public void brokenListsGiveNothing() {
        assertTrue(AiModels.parseGemini("nonsense").isEmpty());
        assertTrue(AiModels.parseClaude("{\"data\":null}").isEmpty());
    }

    @Test public void typedModelNamesMustBeSafeInARequest() {
        assertTrue(AiModels.validModel("gemini-4-neon"));
        assertTrue(AiModels.validModel("claude-opus-5-5"));
        assertTrue(AiModels.validModel("gemini-2.5-flash"));
        assertFalse(AiModels.validModel(""));
        assertFalse(AiModels.validModel("gemini flash"));
        assertFalse(AiModels.validModel("../models"));
        assertFalse(AiModels.validModel("a/b"));
        assertFalse(AiModels.validModel("x?key=1"));
    }

    @Test public void listShowsTheStoredModelEvenWhenTheServerDoesNot() {
        List<AiModels.Model> merged = AiModels.withChoice(
                Arrays.asList(new AiModels.Model("gemini-flash-latest", "Flash")), "gemini-4-neon");
        assertEquals("gemini-4-neon", merged.get(0).id);
        assertEquals(2, merged.size());
        assertEquals(1, AiModels.withChoice(merged, "gemini-flash-latest").size() - 1);
    }

    @Test public void eachServiceHasADefaultModel() {
        assertEquals("gemini-flash-latest", AiProvider.GEMINI.defaultModel);
        assertEquals("claude-opus-5-5", AiProvider.CLAUDE.defaultModel);
    }
}
