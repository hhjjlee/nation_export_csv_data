package com.subtitlemaker.app.share

/** 다른 앱에 "동영상을 골라 달라"고 부탁하는 방식. 앞에 있을수록 동영상만 보여 줘서 고르기 쉽다. */
enum class PickVariant {
    /** GET_CONTENT, video 형식. */
    GET_CONTENT_VIDEO,

    /** PICK, video 형식(갤러리류). */
    PICK_VIDEO,

    /** GET_CONTENT, 모든 형식(동영상만 따로 받지 않는 파일 관리자). */
    GET_CONTENT_ANY,

    /** GET_CONTENT를 file: 주소로만 받겠다고 적은 파일 관리자(주소 없이 불러도 대개 고르기 화면이 열린다). */
    GET_CONTENT_FILE,
}

/** "동영상 가져오기" 목록의 한 줄. [key]로 마지막에 쓴 곳을 기억한다. */
sealed interface VideoSource {
    val key: String
    val label: String

    /** 고른 파일을 돌려주는 앱(파일 관리자·갤러리). */
    data class Picker(val packageName: String, val activity: String, override val label: String, val variant: PickVariant) : VideoSource {
        override val key: String get() = "picker:$packageName"
    }

    /** 고르기 화면을 주지 않는 파일 관리자: 앱을 열어 주고, 거기서 "공유"·"다른 앱으로 열기"로 보내게 안내한다. */
    data class OpenApp(val packageName: String, override val label: String) : VideoSource {
        override val key: String get() = "app:$packageName"
    }

    /** 안드로이드 기본 파일 선택기(고른 파일은 앱을 다시 켜도 읽을 수 있다). */
    data object System : VideoSource {
        override val key: String get() = "system"
        override val label: String get() = "기본 파일 선택기"
    }
}

object VideoSources {
    /** 기본 파일 선택기 자체(따로 [VideoSource.System]으로 넣는다). */
    private val SYSTEM_PICKERS = setOf("com.android.documentsui", "com.google.android.documentsui")

    /** 이름이 알려진 파일 관리자. 고르기 화면이 없어도 앱을 열어 줄 수 있게 매니페스트의 queries에도 적는다. */
    val FILE_MANAGERS = listOf(
        "com.alphainventor.filemanager", // 파일관리자 +
        "com.sec.android.app.myfiles", // 삼성 내 파일
        "com.google.android.apps.nbu.files", // Files by Google
        "com.mi.android.globalFileexplorer",
        "com.android.fileexplorer",
        "com.coloros.filemanager",
        "com.cxinventor.file.explorer",
        "com.lonelycatgames.Xplore",
        "com.mixplorer",
        "com.mixplorer.silver",
        "pl.solidexplorer2",
        "com.ghisler.android.TotalCommander",
        "nextapp.fx",
        "me.zhanghai.android.files",
        "com.estrongs.android.pop",
        "com.rhmsoft.fm",
    )

    /**
     * 목록을 만든다: 파일 관리자의 고르기 화면 → 그 밖의 고르기 화면(갤러리 등) → 고르기 화면이 없는 파일 관리자(앱 열기)
     * → 기본 파일 선택기. 같은 앱은 한 번만(가장 알맞은 방식으로) 넣고, 이 앱과 기본 파일 선택기의 GET_CONTENT 항목은 뺀다.
     * 맨 앞에는 고정한 곳([pinned] 순서, 목록에 실제로 있는 것만), 그다음 마지막에 쓴 곳([last]: [VideoSource.key]).
     * [added]는 사용자가 직접 넣은 앱: 고르기 화면이 이미 있으면 그쪽을 쓰고, 없으면 앱 열기로 넣는다.
     */
    fun arrange(
        found: List<VideoSource.Picker>,
        fileManagers: List<VideoSource.OpenApp>,
        ownPackage: String,
        last: String?,
        pinned: List<String> = emptyList(),
        added: List<VideoSource.OpenApp> = emptyList(),
    ): List<VideoSource> {
        val pickers = found
            .filter { it.packageName != ownPackage && it.packageName !in SYSTEM_PICKERS }
            .groupBy { it.packageName }
            .map { (_, all) -> all.minBy { it.variant.ordinal } }
            .sortedWith(compareBy<VideoSource.Picker> { if (it.packageName in FILE_MANAGERS) 0 else 1 }.thenBy { it.label })
        val picking = pickers.map { it.packageName }.toSet()
        val apps = (fileManagers + added)
            .filter { it.packageName != ownPackage && it.packageName !in picking }
            .distinctBy { it.packageName }
            .sortedBy { it.label }
        val all = pickers + apps + VideoSource.System
        val byKey = all.associateBy { it.key }
        val front = (pinned + listOfNotNull(last)).distinct().mapNotNull { byKey[it] }
        return front + (all - front.toSet())
    }
}

/** "동영상 가져오기"에서 고정한 곳([VideoSource.key])의 순서. */
object Pins {
    /** 있으면 빼고, 없으면 끝에 넣는다. */
    fun toggle(pinned: List<String>, key: String): List<String> = if (key in pinned) pinned - key else pinned + key

    /** [key]를 [delta]칸 옮긴다(-1 위로, 1 아래로). 범위 밖이거나 없으면 그대로. */
    fun move(pinned: List<String>, key: String, delta: Int): List<String> {
        val i = pinned.indexOf(key)
        val j = i + delta
        if (i < 0 || j !in pinned.indices) return pinned
        return pinned.toMutableList().apply { add(j, removeAt(i)) }
    }
}
