package com.photorenamer.desktop.files

import com.photorenamer.desktop.testing.TestImages
import com.photorenamer.desktop.testing.TestImages.Exif
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExifMetaReaderTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun file(name: String, bytes: ByteArray) = Files.write(tmp.root.toPath().resolve(name), bytes)

    private fun ms(zone: String) = LocalDateTime.of(2026, 12, 10, 9, 30).atZone(ZoneId.of(zone)).toInstant().toEpochMilli()

    @Test fun takenTime_isReadInTheGivenZone() {
        val f = file("a.jpg", TestImages.jpeg(40, 20, Exif(taken = "2026:12:10 09:30:00")))

        assertEquals(ms("Asia/Seoul"), ExifMetaReader(ZoneId.of("Asia/Seoul")).read(f).takenMs)
        assertEquals(ms("America/New_York"), ExifMetaReader(ZoneId.of("America/New_York")).read(f).takenMs)
    }

    @Test fun orientation_isRead() {
        for (o in 1..8) {
            val f = file("o$o.jpg", TestImages.jpeg(40, 20, Exif(orientation = o)))

            assertEquals(PhotoMeta(null, o), ExifMetaReader().read(f))
        }
    }

    @Test fun takenTimeAndOrientation_together() {
        val f = file("a.jpg", TestImages.jpeg(40, 20, Exif(taken = "2026:12:10 09:30:00", orientation = 6)))

        assertEquals(PhotoMeta(ms("Asia/Seoul"), 6), ExifMetaReader(ZoneId.of("Asia/Seoul")).read(f))
    }

    @Test fun noExif_givesNoTakenTime() {
        assertEquals(PhotoMeta(null, 1), ExifMetaReader().read(file("a.jpg", TestImages.jpeg(40, 20))))
        assertEquals(PhotoMeta(null, 1), ExifMetaReader().read(file("b.png", TestImages.png(40, 20))))
    }

    @Test fun blankOrNonsenseValues_areIgnored() {
        val blank = file("a.jpg", TestImages.jpeg(40, 20, Exif(taken = "0000:00:00 00:00:00", orientation = 0)))
        val odd = file("b.jpg", TestImages.jpeg(40, 20, Exif(taken = "                   ", orientation = 9)))

        assertEquals(PhotoMeta(null, 1), ExifMetaReader().read(blank))
        assertEquals(PhotoMeta(null, 1), ExifMetaReader().read(odd))
    }

    @Test fun brokenFile_givesDefaults() {
        assertEquals(PhotoMeta(null, 1), ExifMetaReader().read(file("broken.jpg", byteArrayOf(1, 2, 3, 4, 5))))
        assertEquals(PhotoMeta(null, 1), ExifMetaReader().read(file("empty.jpg", ByteArray(0))))
        assertEquals(PhotoMeta(null, 1), ExifMetaReader().read(tmp.root.toPath().resolve("없는 파일.jpg")))
    }
}
