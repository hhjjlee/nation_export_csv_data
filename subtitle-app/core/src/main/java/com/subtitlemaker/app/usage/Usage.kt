package com.subtitlemaker.app.usage

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class Engine(val label: String) { GEMINI("Gemini"), GROQ("Groq"), CLAUDE("Claude") }

enum class Purpose(val label: String) { TRANSCRIBE("받아쓰기"), TRANSLATE("번역") }

/** API 요청 한 번. [audioMs]: 보낸 소리 길이(시간당 요금인 Groq). */
@Serializable
data class UsageRecord(
    val at: Long,
    val engine: Engine,
    val model: String,
    val purpose: Purpose,
    val input: Long = 0,
    val output: Long = 0,
    val audioMs: Long = 0,
    val jobId: Long? = null,
)

/**
 * 가격(달러). 토큰 요금은 100만 토큰당, [perHour]는 소리 1시간당.
 * [audioInPerM]: 소리를 넣을 때의 입력 가격(Gemini 받아쓰기). 없으면 [inPerM].
 */
@Serializable
data class Price(val inPerM: Double = 0.0, val outPerM: Double = 0.0, val audioInPerM: Double? = null, val perHour: Double = 0.0)

/** 기본 가격표(공개 가격을 바탕으로 한 대략값, 바뀔 수 있다) + 사용자가 고친 값. 모델 이름 앞부분이 가장 길게 맞는 것을 쓴다. */
object PriceBook {
    val DEFAULTS: Map<String, Price> = linkedMapOf(
        "gemini-2.5-pro" to Price(inPerM = 1.25, outPerM = 10.0),
        "gemini-2.5-flash" to Price(inPerM = 0.30, outPerM = 2.50, audioInPerM = 1.00),
        "gemini-2.5-flash-lite" to Price(inPerM = 0.10, outPerM = 0.40, audioInPerM = 0.30),
        "gemini-2.0-flash" to Price(inPerM = 0.10, outPerM = 0.40, audioInPerM = 0.70),
        "gemini-2.0-flash-lite" to Price(inPerM = 0.075, outPerM = 0.30),
        "gemini-3-pro" to Price(inPerM = 2.0, outPerM = 12.0),
        "gemini-3-flash" to Price(inPerM = 0.50, outPerM = 3.0, audioInPerM = 1.00),
        "claude-opus-5-5" to Price(inPerM = 4.0, outPerM = 20.0),
        "claude-sonnet-5-5" to Price(inPerM = 2.0, outPerM = 10.0),
        "claude-haiku-5-5" to Price(inPerM = 0.10, outPerM = 0.50),
        "whisper-large-v3" to Price(perHour = 0.111),
        "whisper-large-v3-turbo" to Price(perHour = 0.04),
        "distil-whisper" to Price(perHour = 0.02),
    )

    /** Groq는 요청마다 최소 10초로 센다. */
    private const val MIN_BILLED_MS = 10_000L

    fun priceFor(model: String, overrides: Map<String, Price>): Price? {
        val m = model.lowercase()
        fun best(map: Map<String, Price>) = map.entries.filter { m.startsWith(it.key.lowercase()) }.maxByOrNull { it.key.length }
        // 직접 고친 값은 기본값보다 짧게 맞아도 먼저 쓴다.
        return (best(overrides) ?: best(DEFAULTS))?.value
    }

    fun usd(r: UsageRecord, overrides: Map<String, Price>): Double? {
        val p = priceFor(r.model, overrides) ?: return null
        val inRate = if (r.purpose == Purpose.TRANSCRIBE) p.audioInPerM ?: p.inPerM else p.inPerM
        val audio = if (p.perHour > 0 && r.audioMs > 0) p.perHour * maxOf(r.audioMs, MIN_BILLED_MS) / 3_600_000.0 else 0.0
        return r.input * inRate / 1_000_000 + r.output * p.outPerM / 1_000_000 + audio
    }
}

enum class Period(val label: String) { TODAY("오늘"), MONTH("이번 달"), ALL("전체") }

object UsageReport {
    data class Row(val engine: Engine, val model: String, val calls: Int, val input: Long, val output: Long, val audioMs: Long, val usd: Double?)

    fun start(period: Period, now: Long, zone: ZoneId): Long {
        val day = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return when (period) {
            Period.TODAY -> day.atStartOfDay(zone).toInstant().toEpochMilli()
            Period.MONTH -> day.withDayOfMonth(1).atStartOfDay(zone).toInstant().toEpochMilli()
            Period.ALL -> 0L
        }
    }

    /** [from] 이후의 요청을 엔진·모델별로 묶는다(금액 큰 것부터). 가격을 모르는 모델은 금액 null. */
    fun rows(records: List<UsageRecord>, from: Long, overrides: Map<String, Price>): List<Row> =
        records.filter { it.at >= from }.groupBy { it.engine to it.model }.map { (k, list) ->
            val costs = list.map { PriceBook.usd(it, overrides) }
            Row(k.first, k.second, list.size, list.sumOf { it.input }, list.sumOf { it.output }, list.sumOf { it.audioMs },
                if (costs.any { it == null }) null else costs.sumOf { it!! })
        }.sortedWith(compareByDescending<Row> { it.usd ?: -1.0 }.thenBy { it.model })

    fun total(rows: List<Row>): Double = rows.sumOf { it.usd ?: 0.0 }

    /** 오늘까지 [days]일의 날마다 금액(오래된 날부터). */
    fun daily(records: List<UsageRecord>, now: Long, zone: ZoneId, days: Int, overrides: Map<String, Price>): List<Pair<LocalDate, Double>> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val byDay = records.groupBy { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() }
        return (days - 1 downTo 0).map { back ->
            val d = today.minusDays(back.toLong())
            d to (byDay[d].orEmpty().sumOf { PriceBook.usd(it, overrides) ?: 0.0 })
        }
    }

    fun jobUsd(records: List<UsageRecord>, jobId: Long, overrides: Map<String, Price>): Double =
        records.filter { it.jobId == jobId }.sumOf { PriceBook.usd(it, overrides) ?: 0.0 }
}

/** 한 달 한도 알림: 80%와 100%에서 한 번씩. [alerted]: "2026-12:80"처럼 이번 달 마지막으로 알린 단계. */
object UsageLimit {
    fun level(monthKrw: Double, limitKrw: Long): Int? = when {
        limitKrw <= 0 -> null
        monthKrw >= limitKrw -> 100
        monthKrw >= limitKrw * 0.8 -> 80
        else -> null
    }

    fun shouldAlert(level: Int, month: String, alerted: String?): Boolean {
        val (m, l) = alerted?.split(':')?.takeIf { it.size == 2 } ?: return true
        return m != month || (l.toIntOrNull() ?: 0) < level
    }
}

object Money {
    fun krw(v: Double): String = "₩" + "%,d".format(Locale.US, Math.round(v))
    fun usd(v: Double): String = if (v < 1) "$" + "%.4f".format(Locale.US, v) else "$" + "%,.2f".format(Locale.US, v)

    /** 토큰 수를 짧게: 987 · 1.2만 · 150만 · 2.5억. */
    fun tokens(n: Long): String = when {
        n < 10_000 -> "%,d".format(Locale.US, n)
        n < 100_000_000 -> short(n / 10_000.0) + "만"
        else -> short(n / 100_000_000.0) + "억"
    }

    private fun short(v: Double) = if (v >= 100) Math.round(v).toString() else "%.1f".format(Locale.US, v).removeSuffix(".0")
}

/** 기록 파일(한 줄에 요청 하나, JSON). 깨진 줄은 건너뛴다. */
object UsageLog {
    private val json = Json { ignoreUnknownKeys = true }
    fun line(r: UsageRecord): String = json.encodeToString(UsageRecord.serializer(), r)
    fun parse(text: String): List<UsageRecord> =
        text.lineSequence().filter { it.isNotBlank() }.mapNotNull { runCatching { json.decodeFromString(UsageRecord.serializer(), it) }.getOrNull() }.toList()
}

fun interface UsageMeter {
    fun record(r: UsageRecord)

    companion object {
        val NONE = UsageMeter { }
    }
}

/** 지금 하는 일이 어느 작업의 무엇인지(코루틴에 붙여 둔다). */
class UsageTag(val jobId: Long?, val purpose: Purpose) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<UsageTag>
}

/** API를 부르는 곳이 요청마다 알린다. 앱은 [meter]를 바꿔 끼워 기록한다(기본은 아무것도 안 함). */
object Usage {
    @Volatile var meter: UsageMeter = UsageMeter.NONE

    suspend fun record(engine: Engine, model: String, input: Long = 0, output: Long = 0, audioMs: Long = 0) {
        val tag = currentCoroutineContext()[UsageTag]
        val purpose = tag?.purpose ?: if (engine == Engine.CLAUDE) Purpose.TRANSLATE else Purpose.TRANSCRIBE
        record(UsageRecord(System.currentTimeMillis(), engine, model, purpose, input, output, audioMs, tag?.jobId))
    }

    fun record(r: UsageRecord) {
        if (r.input == 0L && r.output == 0L && r.audioMs == 0L) return
        runCatching { meter.record(r) }
    }
}

/** 사용량 설정: 직접 고친 가격, 환율(1달러당 원), 한 달 한도(원, 0이면 끔), 이번 달 마지막으로 알린 단계. */
@Serializable
data class UsageConfig(
    val prices: Map<String, Price> = emptyMap(),
    val krwPerUsd: Double = 1400.0,
    val monthlyLimitKrw: Long = 0,
    val alerted: String? = null,
) {
    fun krw(usd: Double) = usd * krwPerUsd

    /** "₩1,234 ($0.88)" */
    fun money(usd: Double) = "${Money.krw(krw(usd))} (${Money.usd(usd)})"

    fun encode(): String = Json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        fun decode(text: String): UsageConfig = runCatching { json.decodeFromString(serializer(), text) }.getOrDefault(UsageConfig())
    }
}
