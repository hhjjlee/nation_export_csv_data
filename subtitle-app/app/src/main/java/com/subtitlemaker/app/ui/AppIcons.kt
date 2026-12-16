package com.subtitlemaker.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** 기본 아이콘 묶음에 없어서 직접 그린 아이콘(24×24). */
object AppIcons {
    /** 과녁: 한 줄을 지금 재생 위치에 맞추기. */
    val Target: ImageVector by lazy {
        icon(
            "Target",
            "M12,4a8,8 0 1,0 0,16a8,8 0 1,0 0,-16z M12,6a6,6 0 1,1 0,12a6,6 0 1,1 0,-12z M12,9a3,3 0 1,0 0,6a3,3 0 1,0 0,-6z " +
                "M11,1h2v3h-2z M11,20h2v3h-2z M1,11h3v2h-3z M20,11h3v2h-3z",
            PathFillType.EvenOdd,
        )
    }

    /** 해: 라이트 모드로. */
    val Sun: ImageVector by lazy {
        icon(
            "Sun",
            "M12,8a4,4 0 1,0 0,8a4,4 0 1,0 0,-8z M11,2h2v3h-2z M11,19h2v3h-2z M2,11h3v2h-3z M19,11h3v2h-3z " +
                "M17.66,4.93l1.41,1.41l-2.12,2.12l-1.41,-1.41z M6.34,4.93l-1.41,1.41l2.12,2.12l1.41,-1.41z " +
                "M17.66,19.07l1.41,-1.41l-2.12,-2.12l-1.41,1.41z M6.34,19.07l-1.41,-1.41l2.12,-2.12l1.41,1.41z",
        )
    }

    /** 달: 다크 모드로. */
    val Moon: ImageVector by lazy { icon("Moon", "M12,3a9,9 0 1,0 9,9a7,7 0 0,1 -9,-9z") }

    /** 빗자루: 원본 지우기. */
    val Broom: ImageVector by lazy { icon("Broom", "M19.36,2.72l1.42,1.42l-5.72,5.71c1.07,1.54 1.22,3.39 0.32,4.59L9.06,8.12c1.2,-0.9 3.05,-0.75 4.59,0.32L19.36,2.72z M5.93,17.57c-2.01,-2.01 -3.24,-4.41 -3.58,-6.65l4.88,-2.09l7.44,7.44l-2.09,4.88C10.34,20.81 7.94,19.58 5.93,17.57z") }
    val Pause: ImageVector by lazy { icon("Pause", "M6,5h4v14h-4z M14,5h4v14h-4z") }
    val Fullscreen: ImageVector by lazy { icon("Fullscreen", "M7,14H5v5h5v-2H7v-3z M5,10h2V7h3V5H5v5z M17,17h-3v2h5v-5h-2v3z M14,5v2h3v3h2V5h-5z") }
    val FullscreenExit: ImageVector by lazy { icon("FullscreenExit", "M5,16h3v3h2v-5H5v2z M8,8H5v2h5V5H8v3z M14,19h2v-3h3v-2h-5v5z M16,8V5h-2v5h5V8h-3z") }
    val SkipPrevious: ImageVector by lazy { icon("SkipPrevious", "M6,6h2v12H6z M9.5,12l8.5,6V6z") }
    val SkipNext: ImageVector by lazy { icon("SkipNext", "M6,18l8.5,-6L6,6v12z M16,6v12h2V6h-2z") }
    val GridView: ImageVector by lazy { icon("GridView", "M3,3h8v8H3z M13,3h8v8h-8z M3,13h8v8H3z M13,13h8v8h-8z") }
    val ViewList: ImageVector by lazy { icon("ViewList", "M3,5h4v4H3z M9,5h12v4H9z M3,10h4v4H3z M9,10h12v4H9z M3,15h4v4H3z M9,15h12v4H9z") }
    val Sort: ImageVector by lazy { icon("Sort", "M3,18h6v-2H3v2z M3,6v2h18V6H3z M3,13h12v-2H3v2z") }
    val Pin: ImageVector by lazy { icon("Pin", "M16,9V4h1V2H7v2h1v5c0,1.66 -1.34,3 -3,3v2h5.97v7l1,1l1,-1v-7H19v-2C17.34,12 16,10.66 16,9z") }
    /** 맞춤 ↔ 채우기 전환. */
    val AspectRatio: ImageVector by lazy { icon("AspectRatio", "M19,12h-2v3h-3v2h5v-5z M7,9h3V7H5v5h2V9z M21,3H3C1.9,3 1,3.9 1,5v14c0,1.1 0.9,2 2,2h18c1.1,0 2,-0.9 2,-2V5C23,3.9 22.1,3 21,3z M21,19H3V5h18v14z") }

    private fun icon(name: String, path: String, fill: PathFillType = PathFillType.NonZero): ImageVector =
        ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(pathData = addPathNodes(path), pathFillType = fill, fill = SolidColor(Color.Black))
            .build()
}
