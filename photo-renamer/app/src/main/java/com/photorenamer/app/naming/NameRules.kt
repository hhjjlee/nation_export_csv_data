package com.photorenamer.app.naming

/** 새 이름의 모양. */
enum class NamePattern { TITLE_DATE, DATE_TITLE, TITLE_ONLY }

/** 이름에 넣는 날짜의 형식. */
enum class DateStyle(val pattern: String) {
    DASHED("yyyy-MM-dd"),
    COMPACT("yyyyMMdd"),
    SHORT("yyMMdd"),
}

/** 이름에 넣을 날짜를 어디서 가져올지. */
enum class DateSource {
    /** 촬영 시각 → 수정 시각 → 추가된 시각. */
    FILE,

    /** 사진 안에 글자로 적힌 날짜가 있으면 그것을, 없으면 [FILE]과 같게. */
    CONTENT_FIRST,
}

/** 이름을 지을 때 쓰는 설정 묶음. */
data class NameRules(
    val pattern: NamePattern = NamePattern.TITLE_DATE,
    val dateStyle: DateStyle = DateStyle.DASHED,
    val dateSource: DateSource = DateSource.FILE,
)
