package com.photorenamer.app.share

import android.graphics.Bitmap
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
import android.provider.MediaStore
import com.photorenamer.app.media.CopyFolder
import com.photorenamer.app.media.MediaStoreGateway
import com.photorenamer.app.media.Photo
import com.photorenamer.app.testing.FakeMediaProvider
import com.photorenamer.app.testing.FakeMediaProvider.Row
import com.photorenamer.app.testing.FakeSharingProvider
import com.photorenamer.app.testing.FakeSharingProvider.Item
import com.photorenamer.app.testing.SEOUL
import java.io.File
import java.time.LocalDateTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 다른 앱에서 넘겨받은 사진의 "원본"을 갤러리에서 찾는 실제 코드를, 시스템 갤러리 흉내와 다른 앱 흉내를 상대로 돌려 본다.
 *
 * 가장 중요한 것: **넘겨받은 사진이 아닌 다른 사진을 원본으로 잡으면 안 된다.** 확실하지 않으면 사본으로 저장하는 쪽이다.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class MediaStoreSharedResolverTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var gallery: FakeMediaProvider
    private lateinit var other: FakeSharingProvider

    /** 사용자 번호가 붙은 갤러리 주소(삼성 폰 등)에 답하는 쪽. */
    private lateinit var sameUser: FakeSharingProvider
    private lateinit var otherUser: FakeSharingProvider
    private lateinit var googlePhotos: FakeSharingProvider
    private var readOriginals = true
    private val nowMs = LocalDateTime.of(2026, 12, 15, 9, 0).atZone(SEOUL).toInstant().toEpochMilli()

    private val resolver by lazy {
        val content = RuntimeEnvironment.getApplication().contentResolver
        MediaStoreSharedResolver(content, MediaStoreGateway(content), ownUserId = 0, canReadOriginals = { readOriginals }, zone = SEOUL, now = { nowMs })
    }

    @Before fun setUp() {
        gallery = Robolectric.setupContentProvider(FakeMediaProvider::class.java, MediaStore.AUTHORITY)
        other = Robolectric.setupContentProvider(FakeSharingProvider::class.java, "com.other.files")
        sameUser = Robolectric.setupContentProvider(FakeSharingProvider::class.java, "0@media")
        otherUser = Robolectric.setupContentProvider(FakeSharingProvider::class.java, "10@media")
        googlePhotos = Robolectric.setupContentProvider(FakeSharingProvider::class.java, GOOGLE_PHOTOS)
    }

    private fun bytes(size: Int, seed: Int): File {
        val file = tmp.newFile()
        file.writeBytes(ByteArray(size) { (it * 31 + seed).toByte() })
        return file
    }

    private fun copyOf(source: File): File {
        val file = tmp.newFile()
        file.writeBytes(source.readBytes())
        return file
    }

    private fun resolve(uri: String): Photo? = runBlocking { resolver.resolve(uri) }

    /**
     * 사용자 번호가 붙은 갤러리 주소로 사진을 넘겨준다.
     * 테스트 환경은 이런 주소의 파일 열기를 "주소와 제공자가 안 맞는다"며 막으므로(실제 폰에서는 시스템이 번호를 떼고 전달한다),
     * 내용 읽기는 테스트 환경에 직접 등록해 둔다.
     */
    private fun FakeSharingProvider.share(uri: String, item: Item): String {
        shadowOf(RuntimeEnvironment.getApplication().contentResolver)
            .registerInputStreamSupplier(Uri.parse(uri)) { item.file.inputStream() }
        return put(uri, item)
    }

    private val camera = "DCIM/Camera/"
    private fun galleryUri(id: Long) = "content://media/external_primary/images/media/$id"

    // ── ① 갤러리 주소 그대로 ───────────────────────────────────

    @Test fun galleryAddress_isTheOriginal() {
        gallery.rows += Row(7, "IMG_7.jpg", camera, bucket = "Camera", taken = 1_000, file = bytes(500, 1))

        val photo = resolve("content://media/external/images/media/7")

        assertEquals(Photo(galleryUri(7), "IMG_7.jpg", "external_primary:DCIM/Camera/", "Camera", 1_000, 0, 0), photo)
        assertFalse(photo!!.copy)
    }

    @Test fun galleryAddress_withTheSameUserNumberInFront_isTheOriginal() {
        val file = bytes(500, 1)
        gallery.rows += Row(7, "IMG_7.jpg", camera, file = file)
        val shared = sameUser.share("content://0@media/external/images/media/7", Item(file, "IMG_7.jpg"))

        assertEquals(galleryUri(7), resolve(shared)?.uri)
    }

    /** 업무 프로필·보안 폴더의 갤러리는 다른 갤러리다. 번호가 같아도 이쪽 갤러리의 사진을 건드리면 안 된다. */
    @Test fun galleryAddress_ofAnotherUser_neverPointsAtThisGallery() {
        gallery.rows += Row(7, "IMG_7.jpg", camera, file = bytes(500, 1))
        val shared = otherUser.share("content://10@media/external/images/media/7", Item(bytes(500, 2), "IMG_7.jpg"))

        val photo = resolve(shared)

        assertTrue(photo!!.copy)
        assertEquals(shared, photo.uri)
    }

    @Test fun fileListAddress_ofAPhoto_isTheOriginal() {
        gallery.rows += Row(7, "IMG_7.jpg", camera, file = bytes(500, 1))

        assertEquals(galleryUri(7), resolve("content://media/external/file/7")?.uri)
    }

    @Test fun fileListAddress_ofSomethingThatIsNotAPhoto_isNotAccepted() {
        gallery.rows += Row(8, "문서.pdf", "Download/", file = bytes(500, 1), mime = "application/pdf", image = false)

        assertNull(resolve("content://media/external/file/8"))
    }

    /**
     * 공유가 준 읽기 권한은 넘겨받은 그 주소에만 통한다. 이 앱이 평소 보는 갤러리에 그 사진이 없으면
     * ("선택한 사진만 허용"에서 빠진 사진 등) 이름을 바꿀 수 없으므로 사본으로 저장한다.
     */
    @Test fun galleryAddress_ofAPhotoThisAppCannotSee_becomesACopy() {
        val shared = sameUser.share("content://0@media/external/images/media/9", Item(bytes(500, 1), "IMG_9.jpg"))

        val photo = resolve(shared)

        assertTrue(photo!!.copy)
        assertEquals("IMG_9.jpg", photo.name)
    }

    /**
     * 갤러리 앱이 갤러리 주소 그대로 넘겨주면, 이 앱의 사진 접근 범위 밖의 사진("선택한 사진만 허용"에서 빠졌거나 권한을 거절함)도
     * 넘겨받은 읽기 권한 덕분에 **그 주소로는** 조회가 된다. 그래도 이 앱의 갤러리 목록에는 없는 사진이라
     * 이름을 바꿀 수도 다른 주소로 열 수도 없으니, 원본으로 보지 말고 사본으로 저장해야 한다.
     */
    @Test fun galleryAddress_readableOnlyThroughTheShare_becomesACopy() {
        val shared = "content://media/external/images/media/9"
        gallery.rows += Row(9, "IMG_9.jpg", camera, file = bytes(500, 1), hidden = true)
        gallery.granted += Uri.parse(shared)

        val photo = resolve(shared)

        assertTrue(photo!!.copy)
        assertEquals(shared, photo.uri)
        assertEquals("IMG_9.jpg", photo.name)
    }

    /** 주소의 번호가 가리키는 사진과 넘겨준 앱이 말하는 이름이 다르면, 번호를 믿지 않는다. */
    @Test fun galleryAddress_whenTheNameDoesNotMatch_isNotTrusted() {
        gallery.rows += Row(7, "IMG_7.jpg", camera, file = bytes(500, 1))
        val shared = sameUser.share("content://0@media/external/images/media/7", Item(bytes(500, 2), "전혀 다른 사진.jpg"))

        val photo = resolve(shared)

        assertTrue(photo!!.copy)
        assertEquals("전혀 다른 사진.jpg", photo.name)
    }

    // ── ② 주소 안에 갤러리 주소가 들어 있는 경우 (구글 포토) ──

    private fun googleUri(id: Long) =
        "content://$GOOGLE_PHOTOS/-1/1/content%3A%2F%2Fmedia%2Fexternal%2Fimages%2Fmedia%2F$id/ORIGINAL/NONE/image%2Fjpeg/123"

    @Test fun addressCarryingAGalleryAddress_isTheOriginal() {
        val file = bytes(500, 1)
        gallery.rows += Row(7, "IMG_7.jpg", camera, file = file)
        val shared = googlePhotos.put(googleUri(7), Item(file, "IMG_7.jpg"))

        assertEquals(galleryUri(7), resolve(shared)?.uri)
    }

    @Test fun addressCarryingAGalleryAddress_whenTheNameDoesNotMatch_isNotTrusted() {
        gallery.rows += Row(7, "IMG_7.jpg", camera, file = bytes(500, 1))
        val shared = googlePhotos.put(googleUri(7), Item(bytes(500, 2), "편집한 사진.jpg"))

        assertTrue(resolve(shared)!!.copy)
    }

    // ── ③ 이름·크기가 같고 내용이 똑같은 사진 찾기 ─────────────

    private fun fromOtherApp(file: File, name: String? = "KakaoTalk_1.jpg", mime: String? = "image/jpeg", reportsSize: Boolean = true) =
        other.put("content://com.other.files/${other.items.size + 1}", Item(file, name, mime, reportsSize))

    @Test fun sameNameSizeAndContent_exactlyOnePhoto_isTheOriginal() {
        val file = bytes(4_000, 1)
        gallery.rows += Row(3, "KakaoTalk_1.jpg", "Pictures/KakaoTalk/", file = file)

        val photo = resolve(fromOtherApp(copyOf(file)))

        assertEquals(galleryUri(3), photo?.uri)
        assertFalse(photo!!.copy)
    }

    /** 실패 조건: 이름과 크기가 같아도 내용이 다르면 다른 사진이다. */
    @Test fun sameNameAndSize_butDifferentContent_isNotTheOriginal() {
        gallery.rows += Row(3, "KakaoTalk_1.jpg", "Pictures/KakaoTalk/", file = bytes(4_000, 1))
        val different = bytes(4_000, 1).apply { writeBytes(readBytes().also { it[3_999] = 0x55 }) }

        val shared = fromOtherApp(different)

        assertTrue(resolve(shared)!!.copy)
    }

    /** 똑같은 사진이 여러 폴더에 있으면 어느 것이 넘겨받은 사진인지 알 수 없다. 아무것도 고르지 않는다. */
    @Test fun identicalPhotoInTwoPlaces_isAmbiguous_soItBecomesACopy() {
        val file = bytes(4_000, 1)
        gallery.rows += Row(3, "KakaoTalk_1.jpg", "Pictures/KakaoTalk/", file = file)
        gallery.rows += Row(4, "KakaoTalk_1.jpg", "Download/", file = copyOf(file))

        assertTrue(resolve(fromOtherApp(copyOf(file)))!!.copy)
    }

    @Test fun sameName_butAnotherSize_isNotACandidate() {
        gallery.rows += Row(3, "KakaoTalk_1.jpg", "Pictures/KakaoTalk/", file = bytes(4_001, 1))

        assertTrue(resolve(fromOtherApp(bytes(4_000, 1)))!!.copy)
    }

    /** 넘겨준 앱이 크기를 알려 주지 않아도, 이름으로 후보를 찾고 내용을 끝까지 견준다. */
    @Test fun whenTheSizeIsNotReported_contentStillDecides() {
        val file = bytes(4_000, 1)
        gallery.rows += Row(3, "KakaoTalk_1.jpg", "Pictures/KakaoTalk/", file = file)
        gallery.rows += Row(4, "KakaoTalk_1.jpg", "Download/", file = bytes(3_000, 2))

        assertEquals(galleryUri(3), resolve(fromOtherApp(copyOf(file), reportsSize = false))?.uri)
    }

    @Test fun whenTheNameIsNotReported_thereIsNothingToLookFor() {
        val file = bytes(4_000, 1)
        gallery.rows += Row(3, "KakaoTalk_1.jpg", "Pictures/KakaoTalk/", file = file)

        val photo = resolve(fromOtherApp(copyOf(file), name = null))

        assertTrue(photo!!.copy)
        assertEquals("넘겨받은 사진.jpg", photo.name)
    }

    /**
     * 시스템은 위치 정보 접근 권한이 없는 앱에게 사진 속 위치를 지운 내용을 준다. 그러면 내용이 어긋나 보이므로,
     * 권한이 있으면 원본 그대로 읽어서 견준다.
     */
    @Test fun photoWithALocationInside_isMatchedByReadingTheOriginalBytes() {
        val original = bytes(4_000, 1)
        val redacted = bytes(4_000, 1).apply { writeBytes(readBytes().also { for (i in 100..140) it[i] = 0 }) }
        gallery.rows += Row(3, "IMG_3.jpg", camera, file = original, redacted = redacted)
        val shared = fromOtherApp(copyOf(original), "IMG_3.jpg")

        readOriginals = true
        assertEquals(galleryUri(3), resolve(shared)?.uri)
    }

    /** 권한이 없으면 그런 사진은 원본을 찾지 못한다. 그래도 다른 사진을 잡는 일은 없고, 사본으로 저장될 뿐이다. */
    @Test fun photoWithALocationInside_withoutThatPermission_becomesACopy() {
        val original = bytes(4_000, 1)
        val redacted = bytes(4_000, 1).apply { writeBytes(readBytes().also { for (i in 100..140) it[i] = 0 }) }
        gallery.rows += Row(3, "IMG_3.jpg", camera, file = original, redacted = redacted)
        val shared = fromOtherApp(copyOf(original), "IMG_3.jpg")

        readOriginals = false
        assertTrue(resolve(shared)!!.copy)
    }

    /** 사진 접근 권한이 없으면 갤러리를 볼 수 없다. 앱이 죽지 않고 모두 사본이 된다. */
    @Test fun withoutPhotoAccess_everythingBecomesACopy() {
        val file = bytes(4_000, 1)
        gallery.rows += Row(3, "KakaoTalk_1.jpg", "Pictures/KakaoTalk/", file = file)
        gallery.denyQueries = true

        assertTrue(resolve(fromOtherApp(copyOf(file)))!!.copy)
    }

    // ── 사본으로 저장할 사진의 정보 ────────────────────────────

    @Test fun copy_keepsTheSharedAddressAndName_andGoesToTheCopyFolder() {
        val shared = fromOtherApp(bytes(100, 1), "KakaoTalk_20261103.jpg")

        val photo = resolve(shared)!!

        assertEquals(shared, photo.uri)
        assertEquals("KakaoTalk_20261103.jpg", photo.name)
        assertEquals(CopyFolder.KEY, photo.folderKey)
        assertEquals(CopyFolder.ALBUM, photo.albumName)
        assertTrue(photo.copy)
    }

    @Test fun copy_withoutAnExtension_getsOneFromTheImageKind() {
        assertEquals("IMG_0042.png", resolve(fromOtherApp(bytes(100, 1), "IMG_0042", "image/png"))!!.name)
        assertEquals("넘겨받은 사진.webp", resolve(fromOtherApp(bytes(100, 2), null, "image/webp"))!!.name)
    }

    /** 경로가 섞인 이름이 와도 파일 이름만 쓴다. */
    @Test fun copy_usesOnlyTheFileNamePart() {
        assertEquals("a.jpg", resolve(fromOtherApp(bytes(100, 1), "../../Download/a.jpg"))!!.name)
    }

    /** 종류를 "모르는 파일"이라고만 알려 주는 앱도 있다. 이름이 이미지 확장자면 받는다. */
    @Test fun copy_isAcceptedByItsImageExtension_whenTheKindIsVague() {
        assertNotNull(resolve(fromOtherApp(bytes(100, 1), "a.jpg", "application/octet-stream")))
        assertNotNull(resolve(fromOtherApp(bytes(100, 2), "b.PNG", null)))
    }

    @Test fun whatIsNotAnImage_isNotAccepted() {
        assertNull(resolve(fromOtherApp(bytes(100, 1), "문서.pdf", "application/pdf")))
        assertNull(resolve(fromOtherApp(bytes(100, 2), "이름만 있음", null)))
        assertNull(resolve(fromOtherApp(bytes(100, 3), "메모.txt", "application/octet-stream")))
    }

    @Test fun sharedPhotoThatCannotBeOpened_isNotAccepted() {
        assertNull(resolve("content://com.other.files/없는-사진"))
        assertNull(resolve("content://아무도.없는.앱/1"))
    }

    /** 사본의 날짜: 사진 안에 기록된 촬영 시각이 있으면 그것, 없으면 지금. */
    @Test fun copy_takesItsDateFromInsideThePhoto() {
        val jpeg = tmp.newFile("with-date.jpg")
        jpeg.outputStream().use { Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        ExifInterface(jpeg.path).apply {
            setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2026:11:03 14:22:10")
            saveAttributes()
        }

        val photo = resolve(fromOtherApp(jpeg, "KakaoTalk_1.jpg"))!!

        assertEquals(LocalDateTime.of(2026, 11, 3, 14, 22, 10).atZone(SEOUL).toInstant().toEpochMilli(), photo.takenMs)
    }

    @Test fun copy_withoutADateInside_usesNow() {
        assertEquals(nowMs, resolve(fromOtherApp(bytes(100, 1)))!!.takenMs)
    }

    private companion object {
        const val GOOGLE_PHOTOS = "com.google.android.apps.photos.contentprovider"
    }
}
