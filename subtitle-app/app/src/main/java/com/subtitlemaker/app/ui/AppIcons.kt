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

    private fun icon(name: String, path: String, fill: PathFillType = PathFillType.NonZero): ImageVector =
        ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(pathData = addPathNodes(path), pathFillType = fill, fill = SolidColor(Color.Black))
            .build()
}
