package com.photorenamer.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.photorenamer.app.net.Http
import com.photorenamer.app.rename.PlannedRename
import com.photorenamer.app.rename.RenameExecutor
import com.photorenamer.app.rename.RenameOutcome
import com.photorenamer.desktop.files.FolderGateway.Source
import com.photorenamer.desktop.shell.ShellLinks
import com.photorenamer.desktop.shell.SingleInstance
import com.photorenamer.desktop.store.AppDirs
import com.photorenamer.desktop.store.JsonFiles
import com.photorenamer.desktop.store.platformCipher
import com.photorenamer.desktop.ui.App
import com.photorenamer.desktop.ui.AppTheme
import java.awt.Color
import java.awt.GraphicsEnvironment
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.security.KeyPairGenerator
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import javax.net.ssl.SSLContext
import javax.swing.SwingUtilities
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * 만든 실행 파일이 이 PC에서 제대로 도는지 스스로 확인한다(`PhotoRenamer.exe --self-check=결과파일`).
 * 창을 띄워 쓰는 대신, 앱이 실제로 쓰는 부품들을 한 번씩 돌려 보고 결과를 한 줄씩 적는다.
 * 사진은 임시 폴더에 만든 것만 건드리고, 끝나면 만든 것을 모두 치운다. AI 서비스에는 아무것도 보내지 않는다.
 */
object SelfCheck {
    private sealed interface Outcome {
        val detail: String
    }

    private class Ran(override val detail: String) : Outcome

    /** 이 환경에서는 해 볼 수 없는 것(윈도우가 아니거나 화면이 없음). 실패로 치지 않는다. */
    private class Skipped(override val detail: String) : Outcome

    private class Context(val dataDir: Path, val work: Path, val picture: Path, val received: List<String>)

    private val checks: List<Pair<String, (Context) -> Outcome>> = listOf(
        "데이터 폴더에 쓰기" to ::dataFolder,
        "키 암호화" to { keyCipher() },
        "화면 그리기" to ::drawScreen,
        "한글 글자 그리기" to { drawHangul() },
        "창 띄우기" to { openWindow() },
        "이름 바꾸고 되돌리기" to ::renameAndUndo,
        "다른 실행에서 넘겨받기" to ::handOver,
        "보내기 바로 가기" to ::shortcut,
        "실행 인자로 받은 경로" to ::receivedPaths,
        "통신 준비" to { network() },
    )

    /** 점검 항목의 이름들. 결과 파일에는 이 순서대로 한 줄씩 적힌다. */
    val CHECKS: List<String> = checks.map { it.first }

    /**
     * 점검을 모두 돌리고 [report]에 항목마다 `OK`/`SKIP`/`FAIL`로 시작하는 한 줄을, 마지막에 `RESULT: OK`나 `RESULT: FAIL`을 적는다.
     * 그린 화면은 [report] 옆에 `self-check.png`로 남긴다.
     * @param received 점검 옵션과 함께 받은 경로들. 있으면 그 파일들이 실제로 있는지(경로가 깨지지 않고 왔는지) 본다.
     * @return 실패한 항목이 없으면 0, 있으면 1.
     */
    fun run(report: Path, dataDir: Path = AppDirs.dataDir(), received: List<String> = emptyList()): Int {
        report.toAbsolutePath().parent?.let { Files.createDirectories(it) }
        Files.write(report, ByteArray(0))
        val work = Files.createTempDirectory("photo-renamer-self-check")
        val context = Context(dataDir, work, report.resolveSibling("self-check.png"), received)
        var failed = 0
        try {
            for ((name, check) in checks) {
                val line = try {
                    when (val outcome = check(context)) {
                        is Ran -> "OK $name — ${outcome.detail}"
                        is Skipped -> "SKIP $name — ${outcome.detail}"
                    }
                } catch (e: Throwable) {
                    failed++
                    "FAIL $name — ${e::class.simpleName}: ${e.message}"
                }
                append(report, line)
            }
        } finally {
            deleteTree(work)
        }
        append(report, if (failed == 0) "RESULT: OK" else "RESULT: FAIL")
        return if (failed == 0) 0 else 1
    }

    private fun append(report: Path, line: String) {
        Files.write(report, (line.replace('\n', ' ').replace('\r', ' ') + "\n").toByteArray(Charsets.UTF_8), StandardOpenOption.APPEND)
    }

    // ── 점검 항목 ──────────────────────────────────────────────

    /** 설정과 기록을 둘 곳에, 앱이 쓰는 것과 같은 방법으로 쓰고 읽고 지워 본다. */
    private fun dataFolder(c: Context): Outcome {
        Files.createDirectories(c.dataDir)
        val probe = c.dataDir.resolve("self-check.tmp")
        try {
            JsonFiles.write(probe, "{\"점검\":true}")
            check(Files.readString(probe) == "{\"점검\":true}") { "쓴 것과 읽은 것이 달라요" }
        } finally {
            Files.deleteIfExists(probe)
        }
        return Ran(c.dataDir.toString())
    }

    /** API 키를 윈도우 계정으로 암호화했다가 풀어 본다(진짜 키는 쓰지 않는다). */
    private fun keyCipher(): Outcome {
        if (!isWindows()) return Skipped("윈도우에서만 확인해요")
        val cipher = checkNotNull(platformCipher()) { "윈도우의 암호화 기능을 쓸 수 없어요" }
        val plain = "자기-점검-0123456789"
        val enc = cipher.encrypt(plain)
        check(!enc.contains(plain)) { "암호화되지 않았어요" }
        check(cipher.decrypt(enc) == plain) { "풀었더니 다른 글이에요" }
        return Ran("암호화한 뒤 다시 풀림")
    }

    /** 앱의 첫 화면을 그려 그림으로 남긴다. 그림을 그리는 부품(Skia)이 이 PC에서 도는지 본다. */
    private fun drawScreen(c: Context): Outcome {
        val graph = AppGraph(c.work.resolve("그리기"), cipher = null)
        try {
            val image = render(WIDTH, HEIGHT) { App(graph, emptyFlow(), pickFolder = { null }) }
            ImageIO.write(image, "png", c.picture.toFile())
            val colors = colorsOf(image)
            check(colors >= MIN_COLORS) { "화면이 비어 있어요(색 ${colors}가지)" }
            return Ran("${image.width}×${image.height}, 색 ${colors}가지 → ${c.picture.fileName}")
        } finally {
            graph.close()
        }
    }

    /**
     * 한글이 네모(없는 글자 표시)로 나오지 않는지 본다. 글꼴에 한글이 없으면 어떤 글자든 같은 네모로 그려지므로,
     * 글자 수가 같은 서로 다른 두 낱말을 그려 그림이 다른지 비교한다.
     */
    private fun drawHangul(): Outcome {
        val one = pixelsOf(render(360, 80) { Sample("가나다라마바사") })
        val two = pixelsOf(render(360, 80) { Sample("아자차카타파하") })
        check(one.any { it != one[0] }) { "글자가 그려지지 않았어요" }
        check(!one.contentEquals(two)) { "한글이 네모로 그려져요(한글 글꼴을 찾지 못함)" }
        return Ran("서로 다른 글자가 다르게 그려짐")
    }

    /** 진짜 창을 잠깐 띄워 몇 장면이 그려지는지 본다. */
    private fun openWindow(): Outcome {
        if (GraphicsEnvironment.isHeadless()) return Skipped("화면이 없는 곳이라 건너뛰어요")
        val frames = AtomicInteger()
        var window: ComposeWindow? = null
        var api = ""
        SwingUtilities.invokeAndWait {
            window = ComposeWindow().apply {
                title = "사진 이름 정리 (자기 점검)"
                setSize(640, 400)
                setLocationRelativeTo(null)
                setContent {
                    Sample("자기 점검 중이에요. 곧 닫혀요.")
                    LaunchedEffect(Unit) {
                        while (true) {
                            withFrameNanos { }
                            frames.incrementAndGet()
                        }
                    }
                }
                isVisible = true
            }
        }
        try {
            val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(WINDOW_WAIT_SECONDS)
            while (frames.get() < WANTED_FRAMES && System.nanoTime() < until) Thread.sleep(50)
        } finally {
            SwingUtilities.invokeAndWait {
                api = window?.renderApi?.toString().orEmpty()
                window?.dispose()
            }
        }
        check(frames.get() >= WANTED_FRAMES) { "창이 그려지지 않았어요(${frames.get()}장면)" }
        return Ran("${frames.get()}장면 그림, 그리는 방식 $api")
    }

    /** 임시 폴더의 사진 한 장을, 앱이 쓰는 것과 같은 길로 이름을 바꾸고 기록에서 되돌려 본다. */
    private fun renameAndUndo(c: Context): Outcome {
        val folder = Files.createDirectories(c.work.resolve("사진 폴더"))
        val old = "자기 점검 사진.jpg"
        val new = "자기 점검_새 이름.jpg"
        ImageIO.write(samplePhoto(), "jpg", folder.resolve(old).toFile())
        val graph = AppGraph(c.work.resolve("이름 바꾸기"), cipher = null)
        try {
            runBlocking {
                graph.media.show(Source.Folder(folder))
                val photo = graph.media.listPhotos().single()
                val executor = RenameExecutor(graph.media, graph.history)
                val renamed = executor.rename(listOf(PlannedRename(photo.uri, photo.name, new)))
                check(renamed.all { it is RenameOutcome.Renamed } && namesIn(folder) == setOf(new)) { "이름이 바뀌지 않았어요: $renamed" }
                executor.undo(graph.history.observeAll().first())
                check(namesIn(folder) == setOf(old)) { "원래 이름으로 돌아오지 않았어요: ${namesIn(folder)}" }
            }
        } finally {
            graph.close()
        }
        return Ran("$old → $new → $old")
    }

    /** 프로그램을 한 번 더 켰을 때 떠 있는 창이 넘겨받는 길(이 PC 안에서만 통하는 연결)을 돌려 본다. */
    private fun handOver(c: Context): Outcome {
        val seat = c.work.resolve("자리")
        val got = CompletableFuture<List<String>>()
        SingleInstance(seat).use { first ->
            check(first.claim { got.complete(it) }) { "자리를 잡지 못했어요" }
            SingleInstance(seat).use { second ->
                check(!second.claim { }) { "두 번째 실행이 자리를 또 잡았어요" }
                check(second.handOver(listOf("사진.jpg"))) { "넘겨주지 못했어요" }
            }
            check(got.get(HAND_OVER_WAIT_SECONDS, TimeUnit.SECONDS) == listOf("사진.jpg")) { "다른 것이 넘어왔어요" }
        }
        return Ran("넘겨준 경로를 그대로 받음")
    }

    /** 탐색기 "보내기" 메뉴에 넣는 바로 가기를 임시 폴더에 만들어 보고, 가리키는 곳을 다시 읽어 본다. */
    private fun shortcut(c: Context): Outcome {
        if (!isWindows()) return Skipped("윈도우에서만 확인해요")
        // 실행 파일로 떴으면 그 파일을, 아니면(개발 중) 자바가 있는 폴더를 가리키게 해 본다.
        val exe = appPath()
        check(exe == null || Files.isRegularFile(exe)) { "이 프로그램의 실행 파일 위치를 잘못 알고 있어요: $exe" }
        val target = exe ?: Path.of(System.getProperty("java.home"))
        val link = c.work.resolve("보내기 점검.lnk")
        ShellLinks.create(link, target)
        val read = ShellLinks.targetOf(link)
        check(read.equals(target.toString(), ignoreCase = true)) { "바로 가기가 다른 곳을 가리켜요: $read" }
        return Ran("한글 경로에 만들고 다시 읽음")
    }

    /**
     * 탐색기 "보내기"나 실행 인자로 받은 경로가 온전한지 본다. 한글이나 그림 글자가 깨져서 오면 그 파일을 찾을 수 없다.
     * (점검할 때 `--self-check=…` 뒤에 실제로 있는 파일의 경로를 덧붙여 실행한다.)
     */
    private fun receivedPaths(c: Context): Outcome {
        if (c.received.isEmpty()) return Skipped("받은 경로가 없어요")
        val missing = c.received.filterNot { path ->
            try {
                Files.isRegularFile(Path.of(path))
            } catch (e: InvalidPathException) {
                false
            }
        }
        check(missing.isEmpty()) { "받은 경로에 파일이 없어요(경로가 깨져서 왔을 수 있음): $missing" }
        return Ran("${c.received.size}개 모두 찾음")
    }

    /** AI 서비스와 통신할 준비(보안 연결에 필요한 것)가 갖춰져 있는지 본다. 실제로 연결하지는 않는다. */
    private fun network(): Outcome {
        Http.client.dispatcher
        val protocols = SSLContext.getDefault().supportedSSLParameters.protocols.toList()
        check("TLSv1.3" in protocols || "TLSv1.2" in protocols) { "보안 연결을 쓸 수 없어요: $protocols" }
        KeyPairGenerator.getInstance("EC")
        return Ran(protocols.filter { it.startsWith("TLSv1.") }.joinToString(", "))
    }

    // ── 도구 ───────────────────────────────────────────────────

    @Composable
    private fun Sample(text: String) {
        AppTheme {
            Surface(Modifier.fillMaxSize()) {
                Box(contentAlignment = Alignment.Center) { Text(text) }
            }
        }
    }

    /** 창 없이 화면을 그린다. 처음 몇 장면은 화면이 자리를 잡는 데 쓰고, 마지막 장면을 돌려준다. */
    private fun render(width: Int, height: Int, content: @Composable () -> Unit): BufferedImage {
        val scene = ImageComposeScene(width, height, content = content)
        try {
            var image = scene.render()
            repeat(SETTLE_FRAMES) { i ->
                Thread.sleep(SETTLE_MS)
                image = scene.render((i + 1) * SETTLE_MS * 1_000_000)
            }
            return image.toComposeImageBitmap().toAwtImage()
        } finally {
            scene.close()
        }
    }

    private fun pixelsOf(image: BufferedImage): IntArray = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)

    private fun colorsOf(image: BufferedImage): Int = pixelsOf(image).toSet().size

    private fun samplePhoto(): BufferedImage = BufferedImage(64, 48, BufferedImage.TYPE_INT_RGB).also { image ->
        val g = image.createGraphics()
        g.color = Color(0x33, 0x66, 0x99)
        g.fillRect(0, 0, 64, 48)
        g.color = Color.ORANGE
        g.fillOval(16, 8, 32, 32)
        g.dispose()
    }

    private fun namesIn(dir: Path): Set<String> = Files.list(dir).use { s -> s.map { it.fileName.toString() }.toList().toSet() }

    private fun isWindows() = System.getProperty("os.name").orEmpty().startsWith("Windows")

    private fun appPath(): Path? = try {
        System.getProperty("jpackage.app-path")?.takeIf { it.isNotBlank() }?.let { Path.of(it) }
    } catch (e: InvalidPathException) {
        null
    }

    /** 점검하느라 만든 임시 폴더를 치운다. 치우지 못한 것은 임시 폴더에 남을 뿐이다. */
    private fun deleteTree(root: Path) {
        try {
            Files.walk(root).use { all -> all.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } }
        } catch (e: Exception) {
            // 임시 폴더라 남아도 해가 없다.
        }
    }

    private const val WIDTH = 1024
    private const val HEIGHT = 768
    private const val MIN_COLORS = 8
    private const val SETTLE_FRAMES = 4
    private const val SETTLE_MS = 100L
    private const val WANTED_FRAMES = 3
    private const val WINDOW_WAIT_SECONDS = 20L
    private const val HAND_OVER_WAIT_SECONDS = 5L
}

/**
 * 점검 옵션과 함께 받은 경로들. 경로로 쓸 수 없게 깨져서 온 것도 버리지 않고 그대로 둔다
 * (버리면 "받은 것이 없다"로 보여, 깨졌다는 사실이 가려진다).
 */
fun selfCheckReceived(args: List<String>): List<String> = args.filter { it.isNotBlank() && !it.startsWith("--") }

/** 실행 인자에 `--self-check=<결과 파일>`이 있으면 그 파일의 경로. 없거나 비어 있으면 null. */
fun selfCheckTarget(args: Array<String>): Path? {
    val value = args.firstOrNull { it.startsWith(SELF_CHECK_OPTION) }?.removePrefix(SELF_CHECK_OPTION)?.takeIf { it.isNotBlank() } ?: return null
    return try {
        Path.of(value)
    } catch (e: InvalidPathException) {
        null
    }
}

private const val SELF_CHECK_OPTION = "--self-check="
