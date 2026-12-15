package com.photorenamer.app.media

import android.provider.MediaStore
import com.photorenamer.app.testing.FakeMediaProvider
import com.photorenamer.app.testing.FakeMediaProvider.Row
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 시스템 갤러리 흉내([FakeMediaProvider])를 상대로 실제 조회·이름 변경 코드를 돌려 본다. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MediaStoreGatewayTest {
    private lateinit var provider: FakeMediaProvider
    private lateinit var gateway: MediaStoreGateway

    private val primary = "content://media/external_primary/images/media"
    private val camera = "DCIM/Camera/"
    private val shots = "Pictures/Screenshots/"

    @Before fun setUp() {
        provider = Robolectric.setupContentProvider(FakeMediaProvider::class.java, MediaStore.AUTHORITY)
        gateway = MediaStoreGateway(RuntimeEnvironment.getApplication().contentResolver)
    }

    // ── 조회 ───────────────────────────────────────────────────

    @Test fun listPhotos_isNewestFirst_usingTakenTimeOrElseModifiedTime() = runBlocking {
        provider.rows += Row(1, "IMG_1.jpg", camera, taken = 2_000, modified = 9)
        provider.rows += Row(2, "Screenshot_2.png", shots, taken = null, modified = 5)
        provider.rows += Row(3, "IMG_3.jpg", camera, taken = 0, modified = 3)

        val photos = gateway.listPhotos()

        // 2번: 수정 5초 = 5000, 3번: 촬영 시각이 0이라 수정 3초 = 3000, 1번: 촬영 2000
        assertEquals(listOf("Screenshot_2.png", "IMG_3.jpg", "IMG_1.jpg"), photos.map { it.name })
        assertEquals(listOf(null, null, 2_000L), photos.map { it.takenMs })
    }

    @Test fun listPhotos_fillsAddressFolderAndAlbum() = runBlocking {
        provider.rows += Row(7, "IMG_7.jpg", camera, bucket = "Camera", taken = 1_000, modified = 11, added = 12)
        provider.rows += Row(8, "sd.jpg", "DCIM/", volume = "1a2b-3c4d", bucket = "DCIM")
        provider.rows += Row(9, "root.jpg", "", bucket = null)

        val byName = gateway.listPhotos().associateBy { it.name }

        // 저장소 이름이 들어간 주소여야 수정 허용 요청과 이름 변경에 그대로 쓸 수 있다.
        assertEquals(
            Photo("$primary/7", "IMG_7.jpg", "external_primary:DCIM/Camera/", "Camera", 1_000, 11, 12),
            byName["IMG_7.jpg"],
        )
        assertEquals("content://media/1a2b-3c4d/images/media/8", byName["sd.jpg"]?.uri)
        assertEquals("1a2b-3c4d:DCIM/", byName["sd.jpg"]?.folderKey)
        assertEquals("기타", byName["root.jpg"]?.albumName)
        assertEquals("external_primary:", byName["root.jpg"]?.folderKey)
    }

    @Test fun listPhotos_skipsRowsWithoutAName() = runBlocking {
        provider.rows += Row(1, null, camera)
        provider.rows += Row(2, " ", camera)
        provider.rows += Row(3, "ok.jpg", camera)

        assertEquals(listOf("ok.jpg"), gateway.listPhotos().map { it.name })
    }

    @Test fun listPhotos_whenGalleryIsEmpty_isEmpty() = runBlocking {
        assertEquals(emptyList<Photo>(), gateway.listPhotos())
    }

    @Test fun find_returnsThatPhoto_orNullWhenItIsGone() = runBlocking {
        provider.rows += Row(1, "a.jpg", camera)
        provider.rows += Row(2, "b.jpg", camera)

        assertEquals("b.jpg", gateway.find("$primary/2")?.name)
        assertEquals("$primary/2", gateway.find("$primary/2")?.uri)
        assertNull(gateway.find("$primary/99"))
    }

    @Test fun namesInFolder_isLowercased_andOnlyThatFolderOnThatStorage() = runBlocking {
        provider.rows += Row(1, "IMG_1.JPG", camera)
        provider.rows += Row(2, "영수증.jpg", camera)
        provider.rows += Row(3, "other.png", shots)
        provider.rows += Row(4, "sdcard.jpg", camera, volume = "1a2b-3c4d")

        assertEquals(setOf("img_1.jpg", "영수증.jpg"), gateway.namesInFolder("external_primary:$camera"))
        assertEquals(setOf("sdcard.jpg"), gateway.namesInFolder("1a2b-3c4d:$camera"))
        assertEquals(emptySet<String>(), gateway.namesInFolder("external_primary:Download/"))
    }

    // ── 이름 바꾸기 ────────────────────────────────────────────

    @Test fun rename_changesOnlyThatFilesName() = runBlocking {
        provider.rows += Row(1, "IMG_1.jpg", camera)
        provider.rows += Row(2, "IMG_2.jpg", camera)

        val actual = gateway.rename("$primary/1", "스타벅스 영수증_2026-12-10.jpg")

        assertEquals("스타벅스 영수증_2026-12-10.jpg", actual)
        assertEquals(listOf("스타벅스 영수증_2026-12-10.jpg", "IMG_2.jpg"), provider.rows.map { it.name })
    }

    /** 시스템이 같은 이름을 피해 번호를 붙이면, 요청한 이름이 아니라 실제로 붙은 이름을 돌려준다(기록·되돌리기에 쓰인다). */
    @Test fun rename_returnsTheNameTheSystemActuallyGave() = runBlocking {
        provider.rows += Row(1, "IMG_1.jpg", camera)
        provider.rows += Row(2, "영수증.jpg", camera)

        val actual = gateway.rename("$primary/1", "영수증.jpg")

        assertEquals("영수증 (1).jpg", actual)
        assertEquals(listOf("영수증 (1).jpg", "영수증.jpg"), provider.rows.map { it.name })
    }

    @Test fun rename_whenTheSystemDoesNotChangeIt_fails() {
        provider.rows += Row(1, "IMG_1.jpg", camera)
        provider.ignoreUpdates = true

        assertThrows(IllegalStateException::class.java) { runBlocking { gateway.rename("$primary/1", "새 이름.jpg") } }
        assertEquals("IMG_1.jpg", provider.rows.single().name)
    }

    @Test fun rename_ofAMissingFile_fails() {
        assertThrows(IllegalStateException::class.java) { runBlocking { gateway.rename("$primary/5", "새 이름.jpg") } }
    }

    @Test fun rename_withoutTheUsersConsent_fails_andChangesNothing() {
        provider.rows += Row(1, "IMG_1.jpg", camera)
        provider.writable = false

        assertThrows(SecurityException::class.java) { runBlocking { gateway.rename("$primary/1", "새 이름.jpg") } }
        assertEquals("IMG_1.jpg", provider.rows.single().name)
    }
}
