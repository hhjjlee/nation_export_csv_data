package com.subtitlemaker.app.translate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationPromptTest {
    @Test fun parse_ignoresUnknownDuplicateAndBlank() =
        assertEquals(
            mapOf(1 to "가", 2 to "나"),
            TranslationPrompt.parse(
                """{"items":[{"id":1,"ko":"가"},{"id":1,"ko":"X"},{"id":2,"ko":"나"},{"id":3,"ko":""},{"id":99,"ko":"Y"}]}""",
                setOf(1, 2, 3),
            ),
        )

    @Test fun parse_malformedJson_returnsEmpty() =
        assertEquals(emptyMap<Int, String>(), TranslationPrompt.parse("""{"items":[{"id":1,"ko":"가"""", setOf(1)))

    @Test fun userMessage_hasContextAndLines() {
        val msg = TranslationPrompt.userMessage(listOf(TranslationLine(7, "Hello \"you\"")), listOf(ContextLine(6, "Hi", "안녕")))
        assertEquals("""{"context":[{"id":6,"source":"Hi","ko":"안녕"}],"lines":[{"id":7,"text":"Hello \"you\""}]}""", msg)
    }

    @Test fun system_startsWithTranslatorRole() =
        assertTrue(TranslationPrompt.SYSTEM.startsWith("You are a professional subtitle translator."))
}
