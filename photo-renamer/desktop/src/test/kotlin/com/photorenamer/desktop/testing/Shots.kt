package com.photorenamer.desktop.testing

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onFirst
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO

/** 화면을 그림 파일로 남긴다(`desktop/build/shots/<이름>.png`). 통과·실패를 가리는 데 쓰지 않고, 사람이 눈으로 보는 용도다. */
object Shots {
    private val dir: Path = Path.of("build", "shots")

    fun save(rule: ComposeTestRule, name: String) {
        rule.waitForIdle()
        // 창 위에 뜬 것(대화 상자)까지 함께 찍히도록 창 전체에 해당하는 첫 뿌리를 찍는다.
        val image = rule.onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage()
        Files.createDirectories(dir)
        ImageIO.write(image, "png", dir.resolve("$name.png").toFile())
    }
}
