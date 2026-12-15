package com.photorenamer.app.share

import android.content.ClipData
import android.content.Intent
import android.content.pm.ProviderInfo
import android.net.Uri
import android.os.Bundle
import android.os.Parcelable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** 다른 앱이 "공유"로 보낸 것에서 받을 사진 주소를 추리는 규칙. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SharedIntentsTest {
    private val a = "content://com.other.files/photos/1"
    private val b = "content://com.other.files/photos/2"
    private val c = "content://com.other.files/photos/3"

    private fun send(uri: String?) = Intent(Intent.ACTION_SEND).setType("image/jpeg").apply {
        if (uri != null) putExtra(Intent.EXTRA_STREAM, Uri.parse(uri))
    }

    private fun sendMany(vararg uris: String) = Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/*")
        .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris.map(Uri::parse)))

    private fun read(intent: Intent?, isOwn: (String) -> Boolean = { false }) = SharedIntents.read(intent, isOwn)

    @Test fun ordinaryLaunch_isNotAShare() {
        assertNull(read(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)))
        assertNull(read(null))
    }

    @Test fun onePhoto() {
        assertEquals(SharedBatch(listOf(a)), read(send(a)))
    }

    @Test fun manyPhotos_keepTheOrderTheyCameIn() {
        assertEquals(SharedBatch(listOf(c, a, b)), read(sendMany(c, a, b)))
    }

    /** 주소를 덧붙임 자료(클립)에만 담아 보내는 앱도 있다. */
    @Test fun photosCarriedOnlyAsClipData_areAccepted() {
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/*")
        intent.clipData = ClipData.newRawUri(null, Uri.parse(a)).apply { addItem(ClipData.Item(Uri.parse(b))) }

        assertEquals(SharedBatch(listOf(a, b)), read(intent))
    }

    @Test fun sameAddressMoreThanOnce_isTakenOnce() {
        val intent = sendMany(a, b, a)
        intent.clipData = ClipData.newRawUri(null, Uri.parse(b)).apply { addItem(ClipData.Item(Uri.parse(c))) }

        assertEquals(SharedBatch(listOf(a, b, c)), read(intent))
    }

    @Test fun addressesThatAreNotContentAddresses_areDropped() {
        val batch = read(sendMany("file:///sdcard/DCIM/1.jpg", a, "https://example.com/1.jpg", "/sdcard/2.jpg"))

        assertEquals(SharedBatch(listOf(a), unusable = 3), batch)
    }

    /** 이 앱의 내부 파일이 "넘겨받은 사진"으로 둔갑해 갤러리로 복사되는 일을 막는다. */
    @Test fun thisAppsOwnFiles_areNeverAccepted() {
        val isOwn = { authority: String -> authority == "com.photorenamer.app.files" }

        val batch = read(sendMany("content://com.photorenamer.app.files/secret/1", a, "content://0@com.photorenamer.app.files/secret/2"), isOwn)

        assertEquals(SharedBatch(listOf(a), unusable = 2), batch)
    }

    @Test fun moreThanAHundred_keepsTheFirstHundred_andCountsTheRest() {
        val uris = (1..130).map { "content://com.other.files/photos/$it" }

        val batch = read(sendMany(*uris.toTypedArray()))!!

        assertEquals(uris.take(100), batch.uris)
        assertEquals(30, batch.overLimit)
        assertEquals(0, batch.unusable)
    }

    /** 상한은 받을 수 있는 주소만 센다. 버려진 주소가 자리를 차지하지 않는다. */
    @Test fun droppedAddresses_doNotUseUpTheLimit() {
        val bad = (1..5).map { "file:///sdcard/$it.jpg" }
        val good = (1..100).map { "content://com.other.files/photos/$it" }

        val batch = read(sendMany(*(bad + good).toTypedArray()))!!

        assertEquals(good, batch.uris)
        assertEquals(0, batch.overLimit)
        assertEquals(5, batch.unusable)
    }

    /** 공유이긴 한데 받을 사진이 없으면, 화면이 그 사실을 알릴 수 있게 빈 묶음으로 받는다. */
    @Test fun shareWithoutAnyPhoto_isAnEmptyBatch() {
        assertEquals(SharedBatch(emptyList()), read(send(null)))
        assertEquals(SharedBatch(emptyList()), read(Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/*")))
    }

    /** 최근 앱 목록에서 다시 열면 시스템이 예전 공유를 그대로 다시 준다. 그때는 읽기 권한이 이미 사라졌으므로 받지 않는다. */
    @Test fun reopeningFromRecents_doesNotRepeatAnOldShare() {
        assertNull(read(send(a).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)))
    }

    @Test fun malformedExtras_doNotCrash() {
        val one = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, "주소가 아닌 글자")
        val many = Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/*").putExtra(Intent.EXTRA_STREAM, Uri.parse(a))

        assertEquals(SharedBatch(emptyList()), read(one))
        assertEquals(SharedBatch(emptyList()), read(many))
    }

    /**
     * 안드로이드 13 이하에서는 목록에 주소가 아닌 것이 섞여 와도 시스템이 걸러 주지 않는다.
     * 주소만 받고, 앱이 죽으면 안 된다.
     */
    @Config(sdk = [33])
    @Test fun listWithThingsThatAreNotAddresses_onOlderAndroid_takesOnlyTheAddresses() {
        val mixed = arrayListOf<Parcelable>(Bundle(), Uri.parse(a), Intent("com.other.SOMETHING"))
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/*").putParcelableArrayListExtra(Intent.EXTRA_STREAM, mixed)

        assertEquals(SharedBatch(listOf(a)), read(intent))
    }

    // ── 보낸 앱이 읽을 권한을 함께 넘겨줬는지 ─────────────────

    private val gallery7 = "content://media/external/images/media/7"
    private val gallery8 = "content://0@media/external/images/media/8"

    /**
     * 이 앱은 갤러리 사진을 자기 권한으로 읽을 수 있다. 그래서 보낸 앱이 읽을 권한을 함께 넘겨주지 않은 갤러리 주소는,
     * 보낸 앱이 그 사진을 읽을 수 있었는지(사용자가 거기서 고른 사진인지) 알 길이 없다. 몇 장인지 세어 둔다.
     * 다른 앱의 주소는 권한을 받지 못했으면 어차피 읽을 수 없으니 세지 않는다.
     */
    @Test fun galleryAddresses_theSenderGaveNoReadAccessTo_areCounted() {
        val batch = SharedIntents.read(sendMany(gallery7, a, gallery8), isOwn = { false }, sharedWithReadAccess = { false })

        assertEquals(SharedBatch(listOf(gallery7, a, gallery8), unvouched = 2), batch)
    }

    @Test fun galleryAddresses_theSenderGaveReadAccessTo_areNotCounted() {
        val batch = SharedIntents.read(sendMany(gallery7, a, gallery8), isOwn = { false }, sharedWithReadAccess = { it != Uri.parse(gallery8) })

        assertEquals(SharedBatch(listOf(gallery7, a, gallery8), unvouched = 1), batch)
    }

    // ── 이 앱의 주소인지 ───────────────────────────────────────

    private val context get() = RuntimeEnvironment.getApplication()

    @Test fun addressesUnderThisAppsName_areItsOwn() {
        assertTrue(ownsProvider(context, "com.photorenamer.app"))
        assertTrue(ownsProvider(context, "com.photorenamer.app.androidx-startup"))
    }

    @Test fun providersDeclaredByThisApp_areItsOwn_whateverTheirName() {
        val info = ProviderInfo().apply {
            authority = "files.of.the.renamer"
            name = "com.photorenamer.app.SomeProvider"
            packageName = context.packageName
        }
        shadowOf(context.packageManager).addOrUpdateProvider(info)

        assertTrue(ownsProvider(context, "files.of.the.renamer"))
    }

    @Test fun otherAppsAddresses_areNotItsOwn() {
        assertFalse(ownsProvider(context, "media"))
        assertFalse(ownsProvider(context, "com.other.files"))
        // 이름이 비슷하게 시작할 뿐인 다른 앱.
        assertFalse(ownsProvider(context, "com.photorenamer.application.files"))
    }
}
