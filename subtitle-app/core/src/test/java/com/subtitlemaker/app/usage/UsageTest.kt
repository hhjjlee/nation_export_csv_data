package com.subtitlemaker.app.usage

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PriceBookTest {
    @Test fun longestPrefixWins() {
        assertEquals(0.10, PriceBook.priceFor("gemini-2.5-flash-lite", emptyMap())!!.inPerM, 1e-9)
        assertEquals(0.30, PriceBook.priceFor("gemini-2.5-flash", emptyMap())!!.inPerM, 1e-9)
        assertEquals(0.30, PriceBook.priceFor("gemini-2.5-flash-preview-09", emptyMap())!!.inPerM, 1e-9)
        assertEquals(1.25, PriceBook.priceFor("gemini-2.5-pro", emptyMap())!!.inPerM, 1e-9)
        assertEquals(0.04, PriceBook.priceFor("whisper-large-v3-turbo", emptyMap())!!.perHour, 1e-9)
        assertEquals(0.111, PriceBook.priceFor("whisper-large-v3", emptyMap())!!.perHour, 1e-9)
        assertNull(PriceBook.priceFor("mystery-model", emptyMap()))
    }

    @Test fun overridesBeatDefaults() {
        val o = mapOf("gemini-2.5-flash" to Price(inPerM = 9.0, outPerM = 9.0))
        assertEquals(9.0, PriceBook.priceFor("gemini-2.5-flash", o)!!.inPerM, 1e-9)
        assertEquals(9.0, PriceBook.priceFor("gemini-2.5-flash-001", o)!!.inPerM, 1e-9)
        // 더 긴 기본값이 있어도 직접 고친 값이 먼저.
        assertEquals(9.0, PriceBook.priceFor("gemini-2.5-flash-lite", mapOf("gemini-2.5-flash-lite" to Price(inPerM = 9.0)))!!.inPerM, 1e-9)
    }

    @Test fun costOfRecords() {
        // 받아쓰기(오디오 입력 가격) 100만 입력 + 10만 출력: 1.00 + 0.25
        val t = UsageRecord(0, Engine.GEMINI, "gemini-2.5-flash", Purpose.TRANSCRIBE, input = 1_000_000, output = 100_000)
        assertEquals(1.25, PriceBook.usd(t, emptyMap())!!, 1e-9)
        // 번역은 글 입력 가격.
        val tr = t.copy(purpose = Purpose.TRANSLATE)
        assertEquals(0.55, PriceBook.usd(tr, emptyMap())!!, 1e-9)
        // Groq: 시간당. 30분 = 0.02
        val g = UsageRecord(0, Engine.GROQ, "whisper-large-v3-turbo", Purpose.TRANSCRIBE, audioMs = 30 * 60_000)
        assertEquals(0.02, PriceBook.usd(g, emptyMap())!!, 1e-9)
        // Groq는 최소 10초씩 받는다.
        val short = g.copy(audioMs = 2_000)
        assertEquals(0.04 * 10 / 3600, PriceBook.usd(short, emptyMap())!!, 1e-12)
        val c = UsageRecord(0, Engine.CLAUDE, "claude-haiku-5-5", Purpose.TRANSLATE, input = 2_000_000, output = 1_000_000)
        assertEquals(0.70, PriceBook.usd(c, emptyMap())!!, 1e-9)
        assertNull(PriceBook.usd(c.copy(model = "unknown"), emptyMap()))
    }
}

class UsageReportTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private fun at(y: Int, m: Int, d: Int, h: Int = 12) = ZonedDateTime.of(y, m, d, h, 0, 0, 0, zone).toInstant().toEpochMilli()
    private val recs = listOf(
        UsageRecord(at(2026, 11, 30), Engine.GEMINI, "gemini-2.5-flash", Purpose.TRANSLATE, input = 1_000_000, jobId = 1),
        UsageRecord(at(2026, 12, 1), Engine.GEMINI, "gemini-2.5-flash", Purpose.TRANSLATE, input = 1_000_000, jobId = 2),
        UsageRecord(at(2026, 12, 21, 1), Engine.GEMINI, "gemini-2.5-flash", Purpose.TRANSLATE, output = 1_000_000, jobId = 2),
        UsageRecord(at(2026, 12, 21, 23), Engine.GROQ, "whisper-large-v3-turbo", Purpose.TRANSCRIBE, audioMs = 3_600_000, jobId = 3),
        UsageRecord(at(2026, 12, 21, 23), Engine.CLAUDE, "mystery", Purpose.TRANSLATE, input = 10, jobId = 3),
    )
    private val now = at(2026, 12, 21, 23)

    @Test fun periodStarts() {
        assertEquals(at(2026, 12, 21, 0), UsageReport.start(Period.TODAY, now, zone))
        assertEquals(at(2026, 12, 1, 0), UsageReport.start(Period.MONTH, now, zone))
        assertEquals(0L, UsageReport.start(Period.ALL, now, zone))
    }

    @Test fun rowsPerEngineAndModel() {
        val month = UsageReport.rows(recs, UsageReport.start(Period.MONTH, now, zone), emptyMap())
        assertEquals(3, month.size)
        val gem = month.first { it.model == "gemini-2.5-flash" }
        assertEquals(2, gem.calls)
        assertEquals(1_000_000, gem.input)
        assertEquals(1_000_000, gem.output)
        assertEquals(0.30 + 2.50, gem.usd!!, 1e-9)
        val unknown = month.first { it.model == "mystery" }
        assertNull(unknown.usd)
        // 비싼 것부터.
        assertEquals("gemini-2.5-flash", month.first().model)
        assertEquals(2.80 + 0.04, UsageReport.total(month), 1e-9)
        val today = UsageReport.rows(recs, UsageReport.start(Period.TODAY, now, zone), emptyMap())
        assertEquals(2.50 + 0.04, UsageReport.total(today), 1e-9)
    }

    @Test fun dailyBuckets() {
        val days = UsageReport.daily(recs, now, zone, 31, emptyMap())
        assertEquals(31, days.size)
        assertEquals(LocalDate.of(2026, 12, 21), days.last().first)
        assertEquals(2.54, days.last().second, 1e-9)
        assertEquals(0.30, days.first { it.first == LocalDate.of(2026, 12, 1) }.second, 1e-9)
        assertEquals(0.30, days.first { it.first == LocalDate.of(2026, 11, 30) }.second, 1e-9)
        assertEquals(0.0, days.first { it.first == LocalDate.of(2026, 12, 2) }.second, 1e-9)
    }

    @Test fun perJob() {
        assertEquals(0.30 + 2.50, UsageReport.jobUsd(recs, 2, emptyMap()), 1e-9)
        assertEquals(0.0, UsageReport.jobUsd(recs, 99, emptyMap()), 1e-9)
    }
}

class UsageLimitTest {
    @Test fun alertsOncePerLevel() {
        assertNull(UsageLimit.level(5_000.0, 10_000))
        assertEquals(80, UsageLimit.level(8_000.0, 10_000))
        assertEquals(100, UsageLimit.level(12_000.0, 10_000))
        assertNull(UsageLimit.level(12_000.0, 0))
        // 이번 달에 이미 알린 단계면 다시 알리지 않는다.
        assertTrue(UsageLimit.shouldAlert(80, "2026-12", alerted = null))
        assertFalse(UsageLimit.shouldAlert(80, "2026-12", alerted = "2026-12:80"))
        assertTrue(UsageLimit.shouldAlert(100, "2026-12", alerted = "2026-12:80"))
        assertFalse(UsageLimit.shouldAlert(80, "2026-12", alerted = "2026-12:100"))
        assertTrue(UsageLimit.shouldAlert(80, "2027-01", alerted = "2026-12:100"))
    }
}

class MoneyTest {
    @Test fun formats() {
        assertEquals("₩1,235", Money.krw(1234.6))
        assertEquals("₩0", Money.krw(0.2))
        assertEquals("$0.0123", Money.usd(0.012345))
        assertEquals("$12.35", Money.usd(12.345))
        assertEquals("1.2만", Money.tokens(12_345))
        assertEquals("987", Money.tokens(987))
        assertEquals("150만", Money.tokens(1_500_000))
        assertEquals("2.5억", Money.tokens(250_000_000))
    }
}

class UsageLogTest {
    @Test fun roundTripSkipsBrokenLines() {
        val a = UsageRecord(1, Engine.GEMINI, "m", Purpose.TRANSCRIBE, 1, 2, 3, 4)
        val text = UsageLog.line(a) + "\n{broken\n" + UsageLog.line(a.copy(at = 2)) + "\n"
        assertEquals(listOf(a, a.copy(at = 2)), UsageLog.parse(text))
    }

    @Test fun meterTagsJob() = runBlocking {
        val got = mutableListOf<UsageRecord>()
        Usage.meter = UsageMeter { got += it }
        try {
            withContext(UsageTag(7, Purpose.TRANSLATE)) { Usage.record(Engine.CLAUDE, "claude-haiku-5-5", input = 5, output = 6) }
            Usage.record(Engine.GROQ, "w", audioMs = 1000)
        } finally {
            Usage.meter = UsageMeter.NONE
        }
        assertEquals(7L, got[0].jobId)
        assertEquals(Purpose.TRANSLATE, got[0].purpose)
        assertEquals(5L, got[0].input)
        assertNull(got[1].jobId)
        assertEquals(Purpose.TRANSCRIBE, got[1].purpose)
    }
}
