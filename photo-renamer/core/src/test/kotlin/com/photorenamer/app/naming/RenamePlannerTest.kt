package com.photorenamer.app.naming

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RenamePlannerTest {
    // ── 중복 번호 ──────────────────────────────────────────────

    @Test fun unique_freeNameIsUsedAsIs() = assertEquals("a.jpg", Deduper.unique("a", ".jpg", emptySet()))

    @Test fun unique_addsNumberBeforeExtension() = assertEquals("a (2).jpg", Deduper.unique("a", ".jpg", setOf("a.jpg")))

    @Test fun unique_skipsNumbersAlreadyTaken() =
        assertEquals("a (3).JPG", Deduper.unique("a", ".JPG", setOf("a.jpg", "a (2).jpg")))

    @Test fun unique_comparesWithoutCase() = assertEquals("A (2).jpg", Deduper.unique("A", ".jpg", setOf("a.jpg")))

    @Test fun unique_worksWithoutExtension() = assertEquals("a (2)", Deduper.unique("a", "", setOf("a")))

    // ── 묶음 계획 ──────────────────────────────────────────────

    private fun req(uri: String, current: String, base: String, folder: String = "f") = RenameRequest(uri, current, folder, base)

    @Test fun plan_keepsOriginalExtension() {
        val plan = RenamePlanner.plan(listOf(req("u1", "IMG_1.JPG", "스타벅스 영수증_2026-12-10")), mapOf("f" to setOf("img_1.jpg")))
        assertEquals(mapOf("u1" to "스타벅스 영수증_2026-12-10.JPG"), plan)
    }

    @Test fun plan_numbersNameAlreadyInFolder() {
        val existing = setOf("img_1.jpg", "영수증.jpg")
        assertEquals(mapOf("u1" to "영수증 (2).jpg"), RenamePlanner.plan(listOf(req("u1", "IMG_1.jpg", "영수증")), mapOf("f" to existing)))
    }

    @Test fun plan_numbersNamesThatCollideInsideTheSameBatch() {
        val plan = RenamePlanner.plan(
            listOf(req("u1", "IMG_1.jpg", "영수증"), req("u2", "IMG_2.jpg", "영수증"), req("u3", "IMG_3.png", "영수증")),
            mapOf("f" to setOf("img_1.jpg", "img_2.jpg", "img_3.png")),
        )
        assertEquals(mapOf("u1" to "영수증.jpg", "u2" to "영수증 (2).jpg", "u3" to "영수증.png"), plan)
    }

    @Test fun plan_sameNameInDifferentFoldersDoesNotCollide() {
        val plan = RenamePlanner.plan(
            listOf(req("u1", "IMG_1.jpg", "영수증", "a"), req("u2", "IMG_2.jpg", "영수증", "b")),
            mapOf("a" to setOf("img_1.jpg"), "b" to setOf("img_2.jpg")),
        )
        assertEquals(mapOf("u1" to "영수증.jpg", "u2" to "영수증.jpg"), plan)
    }

    @Test fun plan_doesNotTakeTheNameOfAnotherFileBeingRenamedInTheBatch() {
        // u2의 지금 이름이 "영수증.jpg". u1이 그 이름을 가져가면 실행 순서에 따라 덮어쓸 수 있으므로 번호를 붙인다.
        val plan = RenamePlanner.plan(
            listOf(req("u1", "IMG_1.jpg", "영수증"), req("u2", "영수증.jpg", "계약서")),
            mapOf("f" to setOf("img_1.jpg", "영수증.jpg")),
        )
        assertEquals(mapOf("u1" to "영수증 (2).jpg", "u2" to "계약서.jpg"), plan)
    }

    @Test fun plan_ownCurrentNameDoesNotCountAsTaken() {
        // 이미 "영수증 (2).jpg"인 파일에 "영수증"을 주면, 자기 이름과 겹친다고 (3)을 만들지 않는다.
        val plan = RenamePlanner.plan(listOf(req("u1", "영수증 (2).jpg", "영수증")), mapOf("f" to setOf("영수증 (2).jpg")))
        assertEquals(mapOf("u1" to "영수증.jpg"), plan)
    }

    @Test fun plan_skipsWhenNewNameEqualsCurrentName() {
        val plan = RenamePlanner.plan(listOf(req("u1", "영수증.jpg", "영수증")), mapOf("f" to setOf("영수증.jpg")))
        assertFalse(plan.containsKey("u1"))
    }

    @Test fun plan_skipsBlankOrUnusableNames() {
        val plan = RenamePlanner.plan(listOf(req("u1", "a.jpg", "   "), req("u2", "b.jpg", "///")), mapOf("f" to setOf("a.jpg", "b.jpg")))
        assertEquals(emptyMap<String, String>(), plan)
    }

    @Test fun plan_cleansWhatTheUserTyped() {
        val plan = RenamePlanner.plan(listOf(req("u1", "a.jpg", " 영수증: 스타벅스/강남 ")), mapOf("f" to setOf("a.jpg")))
        assertEquals(mapOf("u1" to "영수증 스타벅스강남.jpg"), plan)
    }

    @Test fun plan_worksWhenFolderListingIsMissing() =
        assertEquals(mapOf("u1" to "영수증.jpg"), RenamePlanner.plan(listOf(req("u1", "a.jpg", "영수증")), emptyMap()))

    /** 폰의 저장소는 대소문자를 구분하지 않는다. 대소문자만 다른 이름으로 바꾸려 하면 시스템이 "같은 이름이 있다"고 보고 번호를 붙여 버린다. */
    @Test fun plan_skipsNamesThatDifferOnlyInCase() =
        assertEquals(
            emptyMap<String, String>(),
            RenamePlanner.plan(listOf(req("u1", "img_1.jpg", "IMG_1")), mapOf("f" to setOf("img_1.jpg"))),
        )


    // ── 사본으로 저장할 사진 (갤러리에 원본이 없는 사진) ──────

    private fun copyReq(uri: String, current: String, base: String) = RenameRequest(uri, current, "사본 폴더", base, copy = true)

    /** 사본은 새로 생기는 파일이라, 저장될 폴더에 같은 이름이 있으면 무조건 번호를 붙인다(넘겨받은 이름과 같아도). */
    @Test fun plan_copy_numbersAgainstEveryNameInTheTargetFolder() {
        val plan = RenamePlanner.plan(
            listOf(copyReq("s1", "영수증.jpg", "영수증"), copyReq("s2", "b.jpg", "풍경")),
            mapOf("사본 폴더" to setOf("영수증.jpg")),
        )
        assertEquals(mapOf("s1" to "영수증 (2).jpg", "s2" to "풍경.jpg"), plan)
    }

    /** 이름이 넘겨받은 그대로여도 사본은 저장한다(갤러리에 없던 사진을 넣는 일이므로). */
    @Test fun plan_copy_isKeptEvenWhenTheNameDidNotChange() {
        assertEquals(mapOf("s1" to "a.jpg"), RenamePlanner.plan(listOf(copyReq("s1", "a.jpg", "a")), emptyMap()))
    }

    @Test fun plan_copiesAndRenamesInTheSameFolder_doNotCollide() {
        val plan = RenamePlanner.plan(
            listOf(RenameRequest("u1", "IMG_1.jpg", "사본 폴더", "영수증"), copyReq("s1", "x.jpg", "영수증")),
            mapOf("사본 폴더" to setOf("img_1.jpg")),
        )
        assertEquals(mapOf("u1" to "영수증.jpg", "s1" to "영수증 (2).jpg"), plan)
    }
}
