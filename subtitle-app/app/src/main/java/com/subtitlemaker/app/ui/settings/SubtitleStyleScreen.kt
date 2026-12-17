package com.subtitlemaker.app.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.subtitlemaker.app.app
import com.subtitlemaker.app.model.SubtitleBackground
import com.subtitlemaker.app.model.SubtitleFont
import com.subtitlemaker.app.model.SubtitleStyle
import com.subtitlemaker.app.ui.player.SubtitleText
import kotlin.math.roundToInt

private val FONT_TYPES = arrayOf("font/ttf", "font/otf", "application/x-font-ttf", "application/x-font-otf", "application/octet-stream")

/** 자막 크기·위치·글꼴·배경·테두리. 바꾸는 즉시 저장되고 위 미리보기에 보인다. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SubtitleStyleScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val vm: SettingsViewModel = viewModel { SettingsViewModel(context.app) }
    val s by vm.settings.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val style = s.subtitleStyle
    fun set(f: (SubtitleStyle) -> SubtitleStyle) = vm.update { it.copy(subtitleStyle = f(it.subtitleStyle)) }
    val pickFont = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::importFont) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    // 슬라이더는 끄는 동안 화면 값만 바꾸고, 손을 떼면 저장한다(끄는 동안 저장소를 계속 쓰지 않게).
    var size by remember(style.sizePercent) { mutableStateOf(style.sizePercent.toFloat()) }
    var vertical by remember(style.verticalPercent) { mutableStateOf(style.verticalPercent.toFloat()) }
    val shown = style.copy(sizePercent = size.roundToInt(), verticalPercent = vertical.roundToInt())

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            vm.message.value = null
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("자막 모양") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "뒤로") } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Box(
                Modifier.fillMaxWidth().padding(16.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF263238), Color(0xFF546E7A), Color(0xFF1B1B1B))))
                    .onSizeChanged { box = it },
            ) {
                SubtitleText("안녕하세요, 자막 미리보기예요.", shown, box.width, box.height)
            }
            Column(
                Modifier.fillMaxSize().padding(horizontal = 16.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Label("크기 ${shown.sizePercent}%")
                Slider(
                    value = size,
                    onValueChange = { size = it },
                    onValueChangeFinished = { set { it.copy(sizePercent = size.roundToInt()) } },
                    valueRange = SubtitleStyle.MIN_SIZE.toFloat()..SubtitleStyle.MAX_SIZE.toFloat(),
                    steps = (SubtitleStyle.MAX_SIZE - SubtitleStyle.MIN_SIZE) / 20 - 1,
                )

                Label("위치 (${positionLabel(shown.verticalPercent)})")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(SubtitleStyle.TOP to "위", SubtitleStyle.MIDDLE to "가운데", SubtitleStyle.BOTTOM to "아래").forEach { (v, label) ->
                        FilterChip(selected = shown.verticalPercent == v, onClick = { set { it.copy(verticalPercent = v) } }, label = { Text(label) })
                    }
                }
                Slider(
                    value = vertical,
                    onValueChange = { vertical = it },
                    onValueChangeFinished = { set { it.copy(verticalPercent = vertical.roundToInt()) } },
                    valueRange = 0f..100f,
                )

                Label("글꼴")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SubtitleFont.entries.forEach { f ->
                        if (f == SubtitleFont.CUSTOM && style.customFontName == null) return@forEach
                        FilterChip(
                            selected = style.font == f,
                            onClick = { set { it.copy(font = f) } },
                            label = { Text(fontLabel(style.copy(font = f))) },
                        )
                    }
                }
                OutlinedButton(onClick = { pickFont.launch(FONT_TYPES) }) { Text("글꼴 파일 불러오기 (.ttf·.otf)") }
                Text(
                    "기기에 따라 손글씨·고딕 굵게 글꼴이 비슷하게 보일 수 있어요.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Label("배경")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(SubtitleBackground.NONE to "없음", SubtitleBackground.TRANSLUCENT to "반투명", SubtitleBackground.SOLID to "진하게").forEach { (b, label) ->
                        FilterChip(selected = style.background == b, onClick = { set { it.copy(background = b) } }, label = { Text(label) })
                    }
                }

                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("글자 테두리")
                        Text("밝은 화면에서도 잘 보여요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = style.outline, onCheckedChange = { v -> set { it.copy(outline = v) } })
                }

                Text(
                    "편집 화면 미리보기와 자막 입힌 동영상에 똑같이 쓰여요. 이미 만든 동영상은 바뀌지 않아요.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = { set { SubtitleStyle(customFontName = it.customFontName) } }) { Text("기본값으로") }
                Box(Modifier.padding(bottom = 32.dp))
            }
        }
    }
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
}

internal fun positionLabel(v: Int): String = when {
    v <= 20 -> "위"
    v in 40..60 -> "가운데"
    v >= 80 -> "아래"
    else -> "$v%"
}

internal fun fontLabel(style: SubtitleStyle): String = when (style.font) {
    SubtitleFont.DEFAULT -> "기본"
    SubtitleFont.BOLD_SANS -> "고딕 굵게"
    SubtitleFont.SERIF -> "명조"
    SubtitleFont.HANDWRITING -> "손글씨"
    SubtitleFont.MONO -> "고정폭"
    SubtitleFont.CUSTOM -> style.customFontName?.substringBeforeLast('.') ?: "내 글꼴"
}
