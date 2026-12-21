@file:OptIn(ExperimentalMaterial3Api::class)

package com.subtitlemaker.app.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.subtitlemaker.app.app
import com.subtitlemaker.app.usage.Money
import com.subtitlemaker.app.usage.Period
import com.subtitlemaker.app.usage.Price
import com.subtitlemaker.app.usage.PriceBook
import com.subtitlemaker.app.usage.UsageReport
import java.time.ZoneId
import kotlinx.coroutines.delay

/** 설정 → 사용량·금액: 앱이 API 요청마다 센 사용량과 가격표로 계산한 금액(추정). */
@Composable
fun UsageScreen(onBack: () -> Unit) {
    val store = LocalContext.current.app.usage
    val records by store.records.collectAsStateWithLifecycle()
    val config by store.config.collectAsStateWithLifecycle()
    var period by remember { mutableStateOf(Period.MONTH) }
    var editing by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    // 날짜가 바뀌어도 "오늘"이 맞게 1분마다 다시 센다(새 요청은 바로 반영된다).
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            now = System.currentTimeMillis()
        }
    }
    val zone = remember { ZoneId.systemDefault() }
    val rows = remember(records, config, period, now) { UsageReport.rows(records, UsageReport.start(period, maxOf(now, records.lastOrNull()?.at ?: 0), zone), config.prices) }
    val total = UsageReport.total(rows)
    val days = remember(records, config, now) { UsageReport.daily(records, maxOf(now, records.lastOrNull()?.at ?: 0), zone, 30, config.prices) }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("API 사용량·금액") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "뒤로") } },
        )
    }) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                Period.entries.forEachIndexed { i, p ->
                    SegmentedButton(selected = period == p, onClick = { period = p }, shape = SegmentedButtonDefaults.itemShape(i, Period.entries.size)) { Text(p.label) }
                }
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("${period.label} 금액", style = MaterialTheme.typography.labelLarge)
                    Text(Money.krw(config.krw(total)), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    Text("${Money.usd(total)} · 요청 ${rows.sumOf { it.calls }}번 · 1달러 = ${Money.krw(config.krwPerUsd)}", style = MaterialTheme.typography.bodySmall)
                    if (config.monthlyLimitKrw > 0) {
                        val month = UsageReport.total(UsageReport.rows(records, UsageReport.start(Period.MONTH, now, zone), config.prices))
                        val ratio = (config.krw(month) / config.monthlyLimitKrw).toFloat()
                        Spacer(Modifier.height(6.dp))
                        androidx.compose.material3.LinearProgressIndicator(progress = { ratio.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                        Text("이번 달 한도 ${Money.krw(config.monthlyLimitKrw.toDouble())}의 ${(ratio * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            Text("최근 30일 (날마다)", style = MaterialTheme.typography.titleSmall)
            DailyBars(days.map { it.second }, Modifier.fillMaxWidth().height(120.dp))
            Row(Modifier.fillMaxWidth()) {
                Text(days.first().first.let { "${it.monthValue}/${it.dayOfMonth}" }, style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.weight(1f))
                val max = days.maxOf { it.second }
                Text("가장 많은 날 ${Money.krw(config.krw(max))}", style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.weight(1f))
                Text("오늘", style = MaterialTheme.typography.labelSmall)
            }

            Text("엔진·모델별 (눌러서 가격 고치기)", style = MaterialTheme.typography.titleSmall)
            if (rows.isEmpty()) Text("아직 기록이 없어요. Gemini·Groq·Claude로 자막을 만들면 요청마다 여기에 쌓여요.", style = MaterialTheme.typography.bodyMedium)
            rows.forEach { r ->
                Column(Modifier.fillMaxWidth().clickable { editing = r.model }.padding(vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${r.engine.label} · ${r.model}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Text(r.usd?.let { Money.krw(config.krw(it)) } ?: "가격 모름", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                    }
                    val amount = if (r.audioMs > 0 && r.input + r.output == 0L) "소리 ${"%.1f".format(r.audioMs / 60_000.0)}분"
                    else "입력 ${Money.tokens(r.input)} · 출력 ${Money.tokens(r.output)} 토큰"
                    Text("요청 ${r.calls}번 · $amount" + (r.usd?.let { " · ${Money.usd(it)}" } ?: " · 가격을 넣어 주세요"), style = MaterialTheme.typography.bodySmall)
                }
                HorizontalDivider()
            }

            Text("설정", style = MaterialTheme.typography.titleSmall)
            NumberField("환율 (1달러당 원)", config.krwPerUsd.toBigDecimal().stripTrailingZeros().toPlainString()) { v ->
                v.toDoubleOrNull()?.takeIf { it > 0 }?.let { store.setConfig(config.copy(krwPerUsd = it)) }
            }
            NumberField("한 달 한도 (원, 0이면 알림 끔)", config.monthlyLimitKrw.toString()) { v ->
                v.toLongOrNull()?.takeIf { it >= 0 }?.let { store.setConfig(config.copy(monthlyLimitKrw = it, alerted = null)) }
            }
            Text("한도의 80%와 100%를 넘을 때 한 번씩 알림을 보내요.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = { editing = "" }) { Text("다른 모델 가격 넣기") }
            OutlinedButton(onClick = { confirmClear = true }) { Text("기록 모두 지우기") }
            Text(
                "금액은 앱이 요청마다 센 토큰·소리 길이에 가격표를 곱한 추정값이에요. 무료 사용량·할인·세금은 빠져 있고, 실제 청구액은 각 회사 콘솔이 기준이에요. " +
                    "기본 가격은 공개 가격을 바탕으로 한 값이라 바뀔 수 있으니 다르면 직접 고쳐 주세요. 폰 안 받아쓰기(whisper.cpp)는 무료라 세지 않아요.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    editing?.let { model ->
        PriceDialog(
            model = model,
            current = if (model.isEmpty()) null else config.prices[model] ?: PriceBook.priceFor(model, emptyMap()),
            custom = model in config.prices,
            onDismiss = { editing = null },
            onSave = { m, p -> store.setPrice(m, p); editing = null },
        )
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("사용 기록 지우기") },
            text = { Text("지금까지 센 사용량을 모두 지워요. 가격·환율·한도 설정은 그대로예요.") },
            confirmButton = { TextButton(onClick = { store.clear(); confirmClear = false }) { Text("지우기") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("취소") } },
        )
    }
}

@Composable
private fun DailyBars(values: List<Double>, modifier: Modifier) {
    val color = MaterialTheme.colorScheme.primary
    val base = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier) {
        val max = values.maxOrNull()?.takeIf { it > 0 } ?: 1.0
        val slot = size.width / values.size
        val bar = slot * 0.7f
        drawLine(base, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 2f)
        values.forEachIndexed { i, v ->
            val h = (v / max * (size.height - 4)).toFloat()
            if (h > 0) drawRect(color, Offset(i * slot + (slot - bar) / 2, size.height - h), Size(bar, h))
        }
    }
}

@Composable
private fun NumberField(label: String, value: String, onDone: (String) -> Unit) {
    var text by remember(value) { mutableStateOf(value) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            text, { text = it }, label = { Text(label) }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        TextButton(onClick = { onDone(text.trim()) }, enabled = text.trim() != value) { Text("저장") }
    }
}

@Composable
private fun PriceDialog(model: String, current: Price?, custom: Boolean, onDismiss: () -> Unit, onSave: (String, Price?) -> Unit) {
    var name by remember { mutableStateOf(model) }
    fun s(d: Double?) = d?.toBigDecimal()?.stripTrailingZeros()?.toPlainString() ?: ""
    var inp by remember { mutableStateOf(s(current?.inPerM)) }
    var out by remember { mutableStateOf(s(current?.outPerM)) }
    var audio by remember { mutableStateOf(s(current?.audioInPerM)) }
    var hour by remember { mutableStateOf(s(current?.perHour)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("가격 (달러)") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("모델 이름 (앞부분만 맞아도 돼요)") }, singleLine = true, enabled = model.isEmpty())
                listOf(
                    Triple("입력 100만 토큰당", inp) { v: String -> inp = v },
                    Triple("출력 100만 토큰당", out) { v: String -> out = v },
                    Triple("소리 입력 100만 토큰당 (받아쓰기, 비우면 입력값)", audio) { v: String -> audio = v },
                    Triple("소리 1시간당 (Groq)", hour) { v: String -> hour = v },
                ).forEach { (label, v, set) ->
                    OutlinedTextField(v, set, label = { Text(label) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                }
                Text("기본 가격은 대략값이에요. 각 회사 가격 페이지를 보고 고쳐 주세요.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val p = Price(inp.toDoubleOrNull() ?: 0.0, out.toDoubleOrNull() ?: 0.0, audio.toDoubleOrNull(), hour.toDoubleOrNull() ?: 0.0)
                if (name.isNotBlank()) onSave(name.trim(), p)
            }) { Text("저장") }
        },
        dismissButton = {
            Row {
                if (custom) TextButton(onClick = { onSave(model, null) }) { Text("기본값으로") }
                TextButton(onClick = onDismiss) { Text("취소") }
            }
        },
    )
}
