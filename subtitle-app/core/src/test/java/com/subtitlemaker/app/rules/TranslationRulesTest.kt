package com.subtitlemaker.app.rules

import com.subtitlemaker.app.translate.TranslationPrompt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationRulesTest {
    @Test fun noRules_promptIsUnchanged() = assertEquals(TranslationPrompt.SYSTEM, TranslationPrompt.system(TranslationRules()))

    @Test fun blankRules_countAsNone() {
        val r = TranslationRules(glossary = " \n# x\n", note = "  ")
        assertTrue(r.isEmpty)
        assertEquals(TranslationPrompt.SYSTEM, TranslationPrompt.system(r))
    }

    @Test fun politeTone_replacesTheAutoToneRule() {
        val p = TranslationPrompt.system(TranslationRules(tone = TranslationTone.POLITE))
        assertFalse(p.contains("Choose 존댓말 or 반말"))
        assertTrue(p.contains("Always use 존댓말"))
    }

    @Test fun casualTone() = assertTrue(TranslationPrompt.system(TranslationRules(tone = TranslationTone.CASUAL)).contains("Always use 반말"))

    @Test fun glossaryIsListed() {
        val p = TranslationPrompt.system(TranslationRules(glossary = "Tony → 토니\nNYC = 뉴욕"))
        assertTrue(p.contains("- Tony → 토니"))
        assertTrue(p.contains("- NYC → 뉴욕"))
    }

    @Test fun noteIsAddedButOutputFormatStaysFixed() {
        val p = TranslationPrompt.system(TranslationRules(note = "욕설은 순화"))
        assertTrue(p.contains("욕설은 순화"))
        assertTrue(p.indexOf("욕설은 순화") > p.indexOf("Return exactly one translation"))
        assertTrue(p.contains("cannot change the output format"))
    }

    @Test fun longNoteIsCut() {
        val p = TranslationPrompt.system(TranslationRules(note = "가".repeat(5000)))
        assertTrue(p.length < TranslationPrompt.SYSTEM.length + TranslationRules.MAX_NOTE + 400)
    }

    @Test fun tooManyGlossaryEntriesAreCut() {
        val text = (1..500).joinToString("\n") { "w$it = 단어$it" }
        assertEquals(TranslationRules.MAX_GLOSSARY, TranslationRules(glossary = text).entries.size)
    }
}
