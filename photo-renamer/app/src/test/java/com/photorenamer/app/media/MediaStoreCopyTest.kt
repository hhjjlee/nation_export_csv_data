package com.photorenamer.app.media

import android.graphics.Bitmap
import android.graphics.Color
import android.provider.MediaStore
import com.photorenamer.app.testing.FakeMediaProvider
import com.photorenamer.app.testing.FakeMediaProvider.Row
import com.photorenamer.app.testing.FakeSharingProvider
import com.photorenamer.app.testing.FakeSharingProvider.Item
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 갤러리에 원본이 없는 사진을 사본으로 저장하는 실제 코드를, 시스템 갤러리 흉내([FakeMediaProvider])와
 * 사진을 넘겨주는 다른 앱 흉내([FakeSharingProvider])를 상대로 돌려 본다. 진짜 이미지 파일을 쓴다.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class MediaStoreCopyTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var gallery: FakeMediaProvider
    private lateinit var other: FakeSharingProvider
    private lateinit var gateway: MediaStoreGateway

    @Before fun setUp() {
        gallery = Robolectric.setupContentProvider(FakeMediaProvider::class.java, MediaStore.AUTHORITY)
        other = Robolectric.setupContentProvider(FakeSharingProvider::class.java, "com.other.files")
        gateway = MediaStoreGateway(RuntimeEnvironment.getApplication().contentResolver)
    }

    private fun image(format: Bitmap.CompressFormat, color: Int = Color.RED): File {
        val file = tmp.newFile()
        val bitmap = Bitmap.createBitmap(16, 12, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        file.outputStream().use { bitmap.compress(format, 90, it) }
        return file
    }

    private fun shared(file: File, name: String? = "KakaoTalk_1.jpg", mime: String? = "image/jpeg") =
        other.put("content://com.other.files/${other.items.size + 1}", Item(file, name, mime))

    private val savedRows get() = gallery.rows.filter { it.own }

    // ── 사본 저장 ──────────────────────────────────────────────

    @Test fun saveCopy_putsAnExactCopyInTheCopyFolder_underTheNewName() = runBlocking {
        val source = image(Bitmap.CompressFormat.JPEG)

        val saved = gateway.saveCopy(shared(source), "모임 안내_2026-11-03.jpg")

        val row = savedRows.single()
        assertEquals("모임 안내_2026-11-03.jpg", row.name)
        assertEquals(CopyFolder.PATH, row.path)
        assertEquals(MediaStore.VOLUME_EXTERNAL_PRIMARY, row.volume)
        assertEquals("image/jpeg", row.mime)
        assertFalse("다 쓴 뒤에는 '작성 중'이 아니어야 갤러리에 보인다", row.pending)
        // 다시 압축하지 않고 그대로 복사한다(화질·사진 정보 유지).
        assertArrayEquals(source.readBytes(), row.file!!.readBytes())
        assertEquals("content://media/external_primary/images/media/${row.id}", saved.uri)
        assertEquals("모임 안내_2026-11-03.jpg", saved.name)
        assertEquals(CopyFolder.KEY, saved.folderKey)
        assertEquals(CopyFolder.ALBUM, saved.albumName)
        assertFalse(saved.copy)
    }

    @Test fun saveCopy_keepsOtherImageKinds() = runBlocking {
        val source = image(Bitmap.CompressFormat.PNG)

        val saved = gateway.saveCopy(shared(source, "Screenshot.png", "image/png"), "이체 확인.png")

        assertEquals("이체 확인.png", saved.name)
        assertEquals("image/png", savedRows.single().mime)
        assertArrayEquals(source.readBytes(), savedRows.single().file!!.readBytes())
    }

    /** 같은 이름이 이미 있으면 시스템이 번호를 붙인다. 그때는 실제로 붙은 이름을 돌려준다. */
    @Test fun saveCopy_whenTheNameIsTaken_returnsTheNameTheSystemGave() = runBlocking {
        gallery.rows += Row(1, "모임 안내.jpg", CopyFolder.PATH)

        val saved = gateway.saveCopy(shared(image(Bitmap.CompressFormat.JPEG)), "모임 안내.jpg")

        assertEquals("모임 안내 (1).jpg", saved.name)
        assertEquals("모임 안내.jpg", gallery.rows.first { it.id == 1L }.name)
    }

    /** 확장자만으로 종류를 알 수 없으면 파일 내용에서 알아낸 종류로 등록한다. */
    @Test fun saveCopy_withAnUnknownExtension_usesTheKindFoundInTheFile() = runBlocking {
        val saved = gateway.saveCopy(shared(image(Bitmap.CompressFormat.PNG), "사진.dat", null), "새 이름.dat")

        assertEquals("image/png", savedRows.single().mime)
        assertEquals("새 이름.dat.png", saved.name)
    }

    @Test fun saveCopy_refusesWhatIsNotAnImage_andLeavesNothingBehind() {
        val text = tmp.newFile().apply { writeText("이미지가 아닌 파일") }

        assertThrows(NotAnImage::class.java) { runBlocking { gateway.saveCopy(shared(text, "문서.jpg"), "새 이름.jpg") } }

        assertTrue(savedRows.isEmpty())
    }

    @Test fun saveCopy_whenTheSharedPhotoCannotBeOpened_failsAndLeavesNothingBehind() {
        assertThrows(Exception::class.java) { runBlocking { gateway.saveCopy("content://com.other.files/없는-사진", "새 이름.jpg") } }

        assertTrue(savedRows.isEmpty())
    }

    /** 저장 도중 실패하면 만들다 만 파일을 지운다. */
    @Test fun saveCopy_whenWritingFails_removesTheUnfinishedPhoto() {
        gallery.failWrite = true

        assertThrows(Exception::class.java) {
            runBlocking { gateway.saveCopy(shared(image(Bitmap.CompressFormat.JPEG)), "새 이름.jpg") }
        }

        assertTrue(savedRows.isEmpty())
    }

    @Test fun saveCopy_whenFinishingFails_removesTheUnfinishedPhoto() {
        gallery.failPublish = true

        assertThrows(Exception::class.java) {
            runBlocking { gateway.saveCopy(shared(image(Bitmap.CompressFormat.JPEG)), "새 이름.jpg") }
        }

        assertTrue(savedRows.isEmpty())
    }

    /** 실패 조건: 갤러리에 이미 있던 사진은 어떤 경우에도 건드리지 않는다. */
    @Test fun saveCopy_neverTouchesPhotosAlreadyInTheGallery() = runBlocking {
        val existing = image(Bitmap.CompressFormat.JPEG, Color.BLUE)
        val before = existing.readBytes()
        gallery.rows += Row(1, "새 이름.jpg", CopyFolder.PATH, file = existing)

        gateway.saveCopy(shared(image(Bitmap.CompressFormat.JPEG)), "새 이름.jpg")

        assertEquals("새 이름.jpg", gallery.rows.first { it.id == 1L }.name)
        assertArrayEquals(before, existing.readBytes())
    }

    // ── 이름·크기로 찾기 (넘겨받은 사진의 원본 후보) ───────────

    @Test fun findByName_returnsPhotosWithThatNameAndSize() = runBlocking {
        val a = image(Bitmap.CompressFormat.JPEG)
        val b = tmp.newFile().apply { writeBytes(a.readBytes() + 1) }
        gallery.rows += Row(1, "IMG_1.jpg", "DCIM/Camera/", file = a)
        gallery.rows += Row(2, "IMG_1.jpg", "Download/", file = b)
        gallery.rows += Row(3, "IMG_2.jpg", "DCIM/Camera/", file = a)

        assertEquals(listOf("content://media/external_primary/images/media/1"), gateway.findByName("IMG_1.jpg", a.length()).map { it.uri })
        assertEquals(2, gateway.findByName("IMG_1.jpg", null).size)
        assertTrue(gateway.findByName("없는 이름.jpg", null).isEmpty())
    }
}
