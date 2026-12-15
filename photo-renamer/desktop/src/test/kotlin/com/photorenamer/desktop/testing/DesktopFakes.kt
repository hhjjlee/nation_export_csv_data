package com.photorenamer.desktop.testing

import com.photorenamer.app.ai.EncodedImage
import com.photorenamer.app.ai.PhotoNamer
import com.photorenamer.app.learn.RuleLearner
import com.photorenamer.app.media.ImageSource
import com.photorenamer.app.settings.SecretCipher
import com.photorenamer.app.testing.FakeNamer
import com.photorenamer.app.testing.FakeRuleLearner
import com.photorenamer.app.testing.ReverseBase64Cipher
import com.photorenamer.app.testing.SEOUL
import com.photorenamer.app.testing.result
import com.photorenamer.desktop.AppGraph
import com.photorenamer.desktop.shell.SendTo
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.time.LocalDate
import java.time.LocalDateTime

/** 화면 테스트의 "오늘". 날짜 묶음의 제목(오늘·어제)이 테스트를 돌리는 날에 따라 달라지지 않게 한다. */
val TODAY: LocalDate = LocalDate.of(2026, 12, 10)

/**
 * 화면 테스트가 쓰는 앱 부품. 폴더·기록·설정은 [root] 아래의 진짜 파일이고, AI만 가짜다.
 * 가짜 AI([FakeNamer])는 사진의 파일 이름을 받는다.
 * 그래서 화면에서 한 일이 디스크에 실제로 어떻게 남는지까지 확인할 수 있다.
 */
fun testGraph(
    root: Path,
    namer: PhotoNamer = FakeNamer { result("제목") },
    learner: RuleLearner = FakeRuleLearner(),
    cipher: SecretCipher? = ReverseBase64Cipher(),
    sendTo: SendTo? = null,
): AppGraph = AppGraph(
    dataDir = root.resolve("앱 데이터"),
    cipher = cipher,
    zone = SEOUL,
    today = { TODAY },
    namer = namer,
    ruleLearner = learner,
    sendTo = sendTo,
    // 진짜로 사진을 읽어 줄이되(그 길이 도는지 보려고), 가짜 AI에는 파일 이름을 건네 어느 사진인지 알게 한다.
    wrapImages = { real, media ->
        object : ImageSource {
            override suspend fun load(uri: String): EncodedImage {
                real.load(uri)
                return EncodedImage(base64 = media.pathOf(uri)?.fileName.toString())
            }
        }
    },
)

/**
 * [dir]에 작은 사진 파일을 만든다. 목록은 수정 시각으로 늘어서므로 [day]와 [hour]로 순서와 날짜 묶음을 정한다.
 * [width]를 서로 다르게 주면 파일 크기가 달라져, 같은 순간에 만든 파일들의 표시가 겹치지 않는다.
 */
fun photoFile(dir: Path, name: String, day: LocalDate = TODAY, hour: Int = 12, width: Int = 24): Path {
    Files.createDirectories(dir)
    val bytes = if (name.endsWith(".png", ignoreCase = true)) TestImages.png(width, 16) else TestImages.jpeg(width, 16)
    val file = Files.write(dir.resolve(name), bytes)
    val at = LocalDateTime.of(day.year, day.month, day.dayOfMonth, hour, 0).atZone(SEOUL).toInstant()
    Files.setLastModifiedTime(file, FileTime.from(at))
    return file
}

/** 폴더에 지금 있는 파일 이름들. */
fun namesIn(dir: Path): Set<String> = Files.list(dir).use { s -> s.map { it.fileName.toString() }.toList().toSet() }
