package com.photorenamer.desktop.shell

import com.photorenamer.desktop.files.FolderGateway.Source
import com.photorenamer.desktop.testing.photoFile
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LaunchTest {
    @get:Rule val tmp = TemporaryFolder()

    private val seat: Path get() = tmp.root.toPath().resolve("자리")
    private val folder: Path get() = tmp.root.toPath().resolve("여행 사진")

    private fun next(launch: Launch): Intake = runBlocking { withTimeout(5_000) { launch.incoming.first() } }

    @Test fun firstLaunch_takesTheSeat_andShowsItsArguments() {
        val photo = photoFile(folder, "a.jpg")
        SingleInstance(seat).use { one ->
            val launch = Launch(one)

            assertTrue(launch.start(listOf(photo.toString()), lastFolder = { error("인자가 있으면 지난 폴더는 보지 않는다") }))

            assertEquals(Source.Files(listOf(photo)), next(launch).source)
        }
    }

    @Test fun firstLaunch_withoutArguments_reopensTheLastFolder() {
        Files.createDirectories(folder)
        SingleInstance(seat).use { one ->
            val launch = Launch(one)

            assertTrue(launch.start(emptyList(), lastFolder = { folder.toString() }))

            assertEquals(Intake(Source.Folder(folder)), next(launch))
        }
    }

    @Test fun firstLaunch_whenTheLastFolderIsGone_startsEmpty() {
        SingleInstance(seat).use { one ->
            val launch = Launch(one)

            assertTrue(launch.start(emptyList(), lastFolder = { folder.resolve("없어진 폴더").toString() }))

            assertEquals("없어진 폴더를 두고 안내를 띄우지 않는다", Intake(Source.None), next(launch))
        }
    }

    @Test fun secondLaunch_handsOver_andDoesNotOpenAWindow() {
        val photo = photoFile(folder, "a.jpg")
        val woken = AtomicInteger()
        SingleInstance(seat).use { one ->
            val first = Launch(one, onHandedOver = { woken.incrementAndGet() })
            assertTrue(first.start(emptyList()))
            assertEquals(Intake(Source.None), next(first))

            SingleInstance(seat).use { two ->
                assertFalse(Launch(two).start(listOf(photo.toString()), lastFolder = { error("넘겨주는 쪽은 설정을 읽지 않는다") }))
            }

            assertEquals(Source.Files(listOf(photo)), next(first).source)
            assertEquals("떠 있는 창을 앞으로 가져오라고 알린다", 1, woken.get())
        }
    }

    @Test fun secondLaunch_withoutArguments_onlyWakesTheOpenWindow() {
        val woken = AtomicInteger()
        SingleInstance(seat).use { one ->
            val first = Launch(one, onHandedOver = { woken.incrementAndGet() })
            assertTrue(first.start(emptyList()))
            next(first)

            SingleInstance(seat).use { two -> assertFalse(Launch(two).start(emptyList())) }

            assertEquals(Intake(Source.None), next(first))
            assertEquals(1, woken.get())
        }
    }

    @Test fun launchPaths_areAbsolute_andOptionsAreDropped() {
        val cwd = tmp.root.toPath().resolve("작업 폴더")
        val elsewhere = tmp.root.toPath().resolve("다른 곳").resolve("b.png").toString()

        val paths = launchPaths(listOf("a.jpg", "--self-check=x.txt", " ", elsewhere, "깨진\u0000이름"), cwd)

        // 넘겨받는 창은 다른 폴더에서 떠 있을 수 있으므로, 넘겨주기 전에 온전한 경로로 바꾼다.
        assertEquals(listOf(cwd.resolve("a.jpg").toString(), elsewhere), paths)
    }
}
