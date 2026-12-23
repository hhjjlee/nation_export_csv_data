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
    val FastRewind: ImageVector by lazy { icon("FastRewind", "M11,18V6l-8.5,6 8.5,6z M11.5,12l8.5,6V6l-8.5,6z") }
    val FastForward: ImageVector by lazy { icon("FastForward", "M4,18l8.5,-6L4,6v12z M13,6v12l8.5,-6L13,6z") }

    /** 사진기: 장면 캡처. */
    val Camera: ImageVector by lazy {
        icon(
            "Camera",
            "M12,8.8a3.2,3.2 0 1,0 0,6.4a3.2,3.2 0 1,0 0,-6.4z M9,2L7.17,4H4c-1.1,0 -2,0.9 -2,2v12c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V6c0,-1.1 -0.9,-2 -2,-2h-3.17L15,2H9z " +
                "M12,17c-2.76,0 -5,-2.24 -5,-5s2.24,-5 5,-5 5,2.24 5,5 -2.24,5 -5,5z",
        )
    }

    /** 가위: 동영상 편집. */
    val Cut: ImageVector by lazy {
        icon(
            "Cut",
            "M9.64,7.64c0.23,-0.5 0.36,-1.05 0.36,-1.64 0,-2.21 -1.79,-4 -4,-4S2,3.79 2,6s1.79,4 4,4c0.59,0 1.14,-0.13 1.64,-0.36L10,12l-2.36,2.36C7.14,14.13 6.59,14 6,14c-2.21,0 -4,1.79 -4,4s1.79,4 4,4 4,-1.79 4,-4c0,-0.59 -0.13,-1.14 -0.36,-1.64L12,14l7,7h3v-1L9.64,7.64z " +
                "M6,8c-1.1,0 -2,-0.89 -2,-2s0.9,-2 2,-2 2,0.89 2,2 -0.9,2 -2,2z M6,20c-1.1,0 -2,-0.89 -2,-2s0.9,-2 2,-2 2,0.89 2,2 -0.9,2 -2,2z " +
                "M12,12.5c-0.28,0 -0.5,-0.22 -0.5,-0.5s0.22,-0.5 0.5,-0.5 0.5,0.22 0.5,0.5 -0.22,0.5 -0.5,0.5z M19,3l-6,6 2,2 7,-7V3z",
        )
    }

    /** 시계 방향 화살표: 화면 돌리기. */
    val RotateRight: ImageVector by lazy {
        icon(
            "RotateRight",
            "M15.55,5.55L11,1v3.07C7.06,4.56 4,7.92 4,12s3.05,7.44 7,7.93v-2.02c-2.84,-0.48 -5,-2.94 -5,-5.91s2.16,-5.43 5,-5.91V10l4.55,-4.45z " +
                "M19.93,11c-0.17,-1.39 -0.72,-2.73 -1.62,-3.89l-1.42,1.42c0.54,0.75 0.88,1.6 1.02,2.47h2.02z " +
                "M13,17.9v2.02c1.39,-0.17 2.74,-0.71 3.9,-1.61l-1.44,-1.44c-0.75,0.54 -1.59,0.89 -2.46,1.03z " +
                "M16.89,15.48l1.42,1.41c0.9,-1.16 1.45,-2.5 1.62,-3.89h-2.02c-0.14,0.87 -0.48,1.72 -1.02,2.48z",
        )
    }

    /** 좌우 뒤집기. */
    val Flip: ImageVector by lazy {
        icon(
            "Flip",
            "M15,21h2v-2h-2v2z M19,9h2V7h-2v2z M3,5v14c0,1.1 0.9,2 2,2h4v-2H5V5h4V3H5c-1.1,0 -2,0.9 -2,2z M19,3v2h2c0,-1.1 -0.9,-2 -2,-2z " +
                "M11,23h2V1h-2v22z M19,17h2v-2h-2v2z M15,5h2V3h-2v2z M19,13h2v-2h-2v2z M19,21c1.1,0 2,-0.9 2,-2h-2v2z",
        )
    }
    val Close: ImageVector by lazy { icon("Close", "M19,6.41L17.59,5 12,10.59 6.41,5 5,6.41 10.59,12 5,17.59 6.41,19 12,13.41 17.59,19 19,17.59 13.41,12z") }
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
