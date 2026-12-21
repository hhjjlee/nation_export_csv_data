package com.ireum.renamer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import org.junit.Test;

public class AiProviderTest {
    @Test public void storedIdsMapBackAndUnknownFallsBackToGemini() {
        assertEquals(AiProvider.CLAUDE, AiProvider.from("claude"));
        assertEquals(AiProvider.GEMINI, AiProvider.from("gemini"));
        assertEquals(AiProvider.GEMINI, AiProvider.from(null));
        assertEquals(AiProvider.GEMINI, AiProvider.from("other"));
    }

    @Test public void existingGeminiKeyAndConsentKeepTheirStorageNames() {
        assertEquals("gemini_key", AiProvider.GEMINI.keyPref);
        assertEquals("consent", AiProvider.GEMINI.consentPref);
    }

    @Test public void eachServiceHasItsOwnKeyAndConsent() {
        assertNotEquals(AiProvider.GEMINI.keyPref, AiProvider.CLAUDE.keyPref);
        assertNotEquals(AiProvider.GEMINI.consentPref, AiProvider.CLAUDE.consentPref);
    }
}
