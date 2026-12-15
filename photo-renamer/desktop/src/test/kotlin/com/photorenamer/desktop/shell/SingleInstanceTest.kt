package com.photorenamer.desktop.shell

import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SingleInstanceTest {
    @get:Rule val tmp = TemporaryFolder()

    private val dir: Path get() = tmp.root.toPath().resolve("data")

    @Test fun secondInstance_handsItsPathsToTheFirst() {
        val got = CopyOnWriteArrayList<List<String>>()
        val arrived = CountDownLatch(2)
        SingleInstance(dir).use { first ->
            assertTrue(first.claim { got += it; arrived.countDown() })

            SingleInstance(dir).use { second ->
                assertFalse("이미 뜬 창이 있으면 자리를 잡지 못한다", second.claim { })
                assertTrue(second.handOver(listOf("C:\\사진\\여행 😀\\a.jpg", "D:\\b c.png")))
                assertTrue("인자 없이 다시 켠 경우도 알린다(창을 앞으로)", second.handOver(emptyList()))
            }

            assertTrue(arrived.await(5, TimeUnit.SECONDS))
            assertEquals(listOf(listOf("C:\\사진\\여행 😀\\a.jpg", "D:\\b c.png"), emptyList()), got.toList())
        }
    }

    @Test fun staleFile_fromACrashedRun_isIgnored() {
        Files.createDirectories(dir)
        Files.writeString(dir.resolve(SingleInstance.ADDRESS_FILE), "1\n0123abcd\n")

        SingleInstance(dir).use { later ->
            assertFalse("죽은 창에는 넘길 수 없다", later.handOver(listOf("a.jpg")))
            assertTrue("그 자리는 비어 있다", later.claim { })
        }
    }

    @Test fun connectionWithTheWrongKey_isDropped() {
        val got = CopyOnWriteArrayList<List<String>>()
        SingleInstance(dir).use { first ->
            assertTrue(first.claim { got += it })
            val port = Files.readAllLines(dir.resolve(SingleInstance.ADDRESS_FILE))[0].toInt()

            val answer = Socket(InetAddress.getLoopbackAddress(), port).use { s ->
                s.soTimeout = 3000
                // 틀린 열쇠를 본 쪽은 곧바로 끊는다. 그래서 나머지를 보내는 도중에 끊긴 것으로 나타날 수도 있다
                // (윈도우에서 실제로 그랬다). 답을 못 받은 것과 마찬가지로 "받아 주지 않음"이다.
                runCatching {
                    DataOutputStream(s.getOutputStream()).apply {
                        writeUTF("틀린 열쇠")
                        writeInt(1)
                        writeUTF("C:\\몰래.jpg")
                        flush()
                    }
                    DataInputStream(s.getInputStream()).readBoolean()
                }.getOrDefault(false)
            }

            assertFalse(answer)
            Thread.sleep(200)
            assertTrue(got.isEmpty())
            // 그 뒤에도 제대로 된 연결은 받는다.
            SingleInstance(dir).use { assertTrue(it.handOver(listOf("ok.jpg"))) }
        }
    }

    @Test fun close_releasesTheSeat() {
        val first = SingleInstance(dir)
        assertTrue(first.claim { })
        first.close()

        SingleInstance(dir).use { assertTrue(it.claim { }) }
    }
}
