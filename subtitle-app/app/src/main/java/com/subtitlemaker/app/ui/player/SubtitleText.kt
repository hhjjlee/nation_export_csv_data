package com.subtitlemaker.app.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.BiasAlignment
import com.subtitlemaker.app.model.SubtitleLayout
import com.subtitlemaker.app.model.SubtitleStyle
import com.subtitlemaker.app.ui.SubtitleTypefaces

/**
 * 영상 상자([boxWidthPx]×[boxHeightPx]) 안에 자막을 자막 입힌 동영상과 같은 비율·위치로 그린다.
 * 테두리는 검은 획을 먼저 그리고 그 위에 흰 글자를 겹친다.
 */
@Composable
fun SubtitleText(text: String, style: SubtitleStyle, boxWidthPx: Int, boxHeightPx: Int, modifier: Modifier = Modifier) {
    if (text.isBlank() || boxWidthPx <= 0 || boxHeightPx <= 0) return
    val context = LocalContext.current
    val density = LocalDensity.current
    val family = remember(style.font, style.customFontName, SubtitleTypefaces.customFile(context).lastModified()) { FontFamily(SubtitleTypefaces.of(context, style)) }
    val sizePx = SubtitleLayout.textSizePx(style, boxWidthPx, boxHeightPx)
    val fontSize = with(density) { sizePx.toSp() }
    val bg = Color.Black.copy(alpha = SubtitleLayout.backgroundAlpha(style.background) / 255f)
    val base = TextStyle(fontSize = fontSize, fontFamily = family, textAlign = TextAlign.Center)
    Box(modifier.fillMaxSize(), contentAlignment = BiasAlignment(0f, SubtitleLayout.verticalBias(style))) {
        val pad = with(density) { (boxWidthPx * 0.05f).toDp() }
        Box(Modifier.padding(horizontal = pad).background(bg).padding(horizontal = with(density) { (sizePx * 0.2f).toDp() })) {
            if (style.outline) {
                Text(
                    text,
                    style = base.copy(color = Color.Black, drawStyle = Stroke(width = sizePx * 0.12f, join = StrokeJoin.Round)),
                )
            }
            Text(text, style = base.copy(color = Color.White))
        }
    }
}
