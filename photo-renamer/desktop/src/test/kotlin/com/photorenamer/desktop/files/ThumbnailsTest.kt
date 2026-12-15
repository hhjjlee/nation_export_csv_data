package com.photorenamer.desktop.files

import com.photorenamer.desktop.files.FolderGateway.Source
import com.photorenamer.desktop.testing.TestImages
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ThumbnailsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val dir: Path get() = tmp.root.toPath()

    /** 내용을 몇 번 열었는지 센다. */
    private class CountingMeta : PhotoMetaReader {
        val reads = AtomicInteger()

        override fun read(file: Path): PhotoMeta {
            reads.incrementAndGet()
            return PhotoMeta(null, 1)
        }
    }

    private fun put(name: String, bytes: ByteArray): Path = Files.write(dir.resolve(name), bytes)

    @Test fun thumbnail_isAtMostSidePixels() = runBlocking {
        put("wide.jpg", TestImages.jpeg(2000, 1000))
        put("tall.png", TestImages.png(300, 3000))
        val g = FolderGateway(ExifMetaReader()).also { it.show(Source.Folder(dir)) }
        val thumbs = Thumbnails(g, ExifMetaReader(), side = 256)

        val wide = thumbs.load(g.listPhotos().single { it.name == "wide.jpg" }.uri)!!
        val tall = thumbs.load(g.listPhotos().single { it.name == "tall.png" }.uri)!!

        assertEquals(256 to 128, wide.width to wide.height)
        assertTrue("${tall.width}x${tall.height}", tall.width <= 256 && tall.height <= 256 && tall.height > 200)
    }

    @Test fun thumbnail_ofUnreadable_isNull() = runBlocking {
        put("broken.jpg", ByteArray(2000) { 3 })
        put("clip.heic", ByteArray(2000) { 4 })
        val g = FolderGateway(ExifMetaReader()).also { it.show(Source.Folder(dir)) }
        val thumbs = Thumbnails(g, ExifMetaReader())

        for (p in g.listPhotos()) assertNull(p.name, thumbs.load(p.uri))
        assertNull(thumbs.load("content://elsewhere/1"))
    }

    @Test fun thumbnail_isRememberedAndTheOldestIsForgotten() = runBlocking {
        repeat(3) { put("p$it.png", TestImages.png(40 + it, 20)) }
        val g = FolderGateway(ExifMetaReader()).also { it.show(Source.Folder(dir)) }
        val thumbs = Thumbnails(g, ExifMetaReader(), capacity = 2)
        val uris = g.listPhotos().sortedBy { it.name }.map { it.uri }

        val first = thumbs.load(uris[0])
        assertSame("기억해 둔 것을 다시 준다", first, thumbs.load(uris[0]))
        assertNotNull(thumbs.cached(uris[0]))
        thumbs.load(uris[1])
        thumbs.load(uris[2])

        assertNull("가장 오래 안 쓴 것은 잊는다", thumbs.cached(uris[0]))
        assertNotNull(thumbs.cached(uris[2]))
    }

    /** 클라우드에만 있는 파일은 작은 그림을 만들려고 열지 않는다(열면 내려받기가 시작된다). */
    @Test fun thumbnail_ofAnOnlineOnlyFile_isNull_andTheFileIsNotOpened() = runBlocking {
        put("cloud.jpg", TestImages.jpeg(400, 200))
        val meta = CountingMeta()
        val facts = FileFactsReader { p -> RealFileFacts.read(p)?.copy(onlineOnly = true) }
        val g = FolderGateway(meta, facts = facts).also { it.show(Source.Folder(dir)) }
        val uri = g.listPhotos().single().uri

        assertNull(Thumbnails(g, meta).load(uri))
        assertEquals(0, meta.reads.get())
    }
}
