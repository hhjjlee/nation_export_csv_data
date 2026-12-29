package com.subtitlemaker.app.usage

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.subtitlemaker.app.pipeline.Notifications
import java.io.File
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * API 요청마다 앱이 직접 센 사용량(files/usage.jsonl)과 가격 설정(files/usage-config.json).
 * 금액은 가격표로 계산한 추정값이다(실제 청구액은 각 회사 콘솔이 기준).
 */
class UsageStore(private val context: Context) {
    private val log = File(context.filesDir, "usage.jsonl")
    private val configFile = File(context.filesDir, "usage-config.json")
    private val lock = Any()

    private val _records = MutableStateFlow(runCatching { UsageLog.parse(log.readText()) }.getOrDefault(emptyList()))
    val records: StateFlow<List<UsageRecord>> = _records

    private val _config = MutableStateFlow(if (configFile.isFile) UsageConfig.decode(configFile.readText()) else UsageConfig())
    val config: StateFlow<UsageConfig> = _config

    fun install() {
        Usage.meter = UsageMeter(::add)
    }

    fun add(r: UsageRecord) {
        synchronized(lock) {
            log.appendText(UsageLog.line(r) + "\n")
            _records.value = _records.value + r
        }
        checkLimit()
    }

    fun setConfig(c: UsageConfig) = synchronized(lock) {
        _config.value = c
        configFile.writeText(c.encode())
    }

    fun setPrice(model: String, price: Price?) {
        val c = _config.value
        setConfig(c.copy(prices = if (price == null) c.prices - model else c.prices + (model to price)))
    }

    /** 기록을 모두 지운다(가격 설정은 그대로). */
    fun clear() = synchronized(lock) {
        log.delete()
        _records.value = emptyList()
        setConfig(_config.value.copy(alerted = null))
    }

    private fun checkLimit() {
        val c = _config.value
        if (c.monthlyLimitKrw <= 0) return
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val month = Instant.ofEpochMilli(now).atZone(zone).let { "%04d-%02d".format(it.year, it.monthValue) }
        val usd = UsageReport.total(UsageReport.rows(_records.value, UsageReport.start(Period.MONTH, now, zone), c.prices))
        val level = UsageLimit.level(c.krw(usd), c.monthlyLimitKrw) ?: return
        if (!UsageLimit.shouldAlert(level, month, c.alerted)) return
        setConfig(c.copy(alerted = "$month:$level"))
        notify(level, c.money(usd), Money.krw(c.monthlyLimitKrw.toDouble()))
    }

    private fun notify(level: Int, spent: String, limit: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val text = if (level >= 100) "이번 달 API 사용 금액이 한도($limit)를 넘었어요: $spent" else "이번 달 API 사용 금액이 한도($limit)의 80%를 넘었어요: $spent"
        val n = NotificationCompat.Builder(context, Notifications.CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("API 사용량 알림")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle())
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(9_100 + level, n)
    }
}
