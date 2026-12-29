package com.subtitlemaker.app.transcribe

import java.io.File
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WhisperModelManagerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val server = MockWebServer()

    @Before fun setUp() = server.start()
    @After fun tearDown() = server.close()

    @Test fun download_writesFile_andReportsProgress() = runTest {
        server.enqueue(MockResponse.Builder().body(Buffer().write(ByteArray(1000))).build())
        val m = WhisperModelManager(tmp.root, baseUrl = server.url("/"), minBytesOverride = 900)
        val p = mutableListOf<Float>()
        m.download(WhisperModel.BASE) { p += it }
        assertTrue(m.isDownloaded(WhisperModel.BASE))
        assertEquals(1000L, m.file(WhisperModel.BASE).length())
        assertEquals(1f, p.last())
        assertEquals("/ggml-base.bin", server.takeRequest().url.encodedPath)
    }

    @Test fun truncatedDownload_failsAndLeavesNoFile() = runTest {
        server.enqueue(MockResponse.Builder().body(Buffer().write(ByteArray(100))).build())
        val m = WhisperModelManager(tmp.root, baseUrl = server.url("/"), minBytesOverride = 900)
        try {
            m.download(WhisperModel.SMALL) {}
            fail("expected failure")
        } catch (_: Exception) {
        }
        assertFalse(m.isDownloaded(WhisperModel.SMALL))
        assertFalse(File(tmp.root, "ggml-small.bin.part").exists())
        assertFalse(m.file(WhisperModel.SMALL).exists())
    }

    @Test fun delete_removesModel() = runTest {
        server.enqueue(MockResponse.Builder().body(Buffer().write(ByteArray(1000))).build())
        val m = WhisperModelManager(tmp.root, baseUrl = server.url("/"), minBytesOverride = 900)
        m.download(WhisperModel.BASE) {}
        m.delete(WhisperModel.BASE)
        assertFalse(m.isDownloaded(WhisperModel.BASE))
    }

    @Test fun missingModel_throwsLocalModelMissing() {
        try {
            LocalWhisperTranscriber(File(tmp.root, "none.bin"))
            fail("expected LocalModelMissingException")
        } catch (_: LocalModelMissingException) {
        }
    }

    @Test fun cpuFeatures_requireHalfPrecision() {
        val modern = "processor\t: 0\nFeatures\t: fp asimd evtstrm aes pmull sha1 sha2 crc32 atomics fphp asimdhp cpuid asimdrdm lrcpc dcpop asimddp\n"
        val old = "processor\t: 0\nFeatures\t: fp asimd evtstrm aes pmull sha1 sha2 crc32 cpuid\n"
        assertTrue(CpuFeatures.supportsFp16(modern))
        assertFalse(CpuFeatures.supportsFp16(old))
        assertFalse(CpuFeatures.supportsFp16(""))
    }
}
