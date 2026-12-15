package com.photorenamer.app.media

import android.graphics.Bitmap
import android.graphics.Color
import android.provider.MediaStore
import coil3.BitmapImage
import coil3.ImageLoader
import coil3.fetch.ImageFetchResult
import coil3.request.Options
import coil3.size.Size
import coil3.toUri
import com.photorenamer.app.testing.FakeMediaProvider
import com.photorenamer.app.testing.FakeMediaProvider.Row
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

/** 갤러리 썸네일은 원본을 통째로 풀지 않고, 시스템에 "작은 그림"을 달라고 해서 받는다. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class MediaThumbnailFetcherTest {
    @get:Rule val tmp = TemporaryFolder()
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var gallery: FakeMediaProvider
    private val factory = MediaThumbnailFetcher.Factory()
    private fun options() = Options(context, size = Size(200, 200))
    private val loader by lazy { ImageLoader(context) }

    @Before fun setUp() {
        gallery = Robolectric.setupContentProvider(FakeMediaProvider::class.java, MediaStore.AUTHORITY)
    }

    @Test fun galleryPhoto_isLoadedAsASmallPicture() {
        val file = File(tmp.root, "big.jpg")
        Bitmap.createBitmap(2000, 1500, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
            .let { big -> file.outputStream().use { big.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
        gallery.rows += Row(1, "big.jpg", "DCIM/Camera/", file = file)

        val fetcher = factory.create("content://media/external_primary/images/media/1".toUri(), options(), loader)
        assertNotNull(fetcher)
        val result = runBlocking { fetcher!!.fetch() } as ImageFetchResult

        val bitmap = (result.image as BitmapImage).bitmap
        // 2000×1500 원본 그대로가 아니라, 요청한 200칸 근처로 줄어든 그림이어야 한다.
        assertTrue("${bitmap.width}×${bitmap.height}", bitmap.width in 100..400 && bitmap.height in 75..300)
        val middle = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
        assertTrue(Color.green(middle) > 200 && Color.red(middle) < 60 && Color.blue(middle) < 60)
    }

    @Test fun missingPhoto_fails_soTheScreenCanFallBack() {
        val fetcher = factory.create("content://media/external_primary/images/media/404".toUri(), options(), loader)

        assertThrows(Exception::class.java) { runBlocking { fetcher!!.fetch() } }
    }

    /** 시스템 갤러리의 사진이 아니면 손대지 않고, 원래 방식에 맡긴다. */
    @Test fun otherAddresses_areLeftToTheDefaultLoader() {
        assertNull(factory.create("https://example.com/a.jpg".toUri(), options(), loader))
        assertNull(factory.create("content://com.other.app/images/1".toUri(), options(), loader))
        assertNull(factory.create("content://media/external_primary/video/media/1".toUri(), options(), loader))
    }
}
