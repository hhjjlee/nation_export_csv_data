package com.subtitlemaker.app.pipeline

import java.util.Locale

/**
 * 동영상 사본이 원본과 같은 크기로 끝까지 복사됐는지 확인한다. 파일이 크면(특히 10GB 넘는 긴 영상)
 * 복사하는 데 몇 분씩 걸려, 그사이 원본 접근 권한이 끊기거나 네트워크가 흔들리면 일부만 복사된다.
 * 복사 자체는 예외 없이 "끝났지만" 실제로는 잘린 파일이라, 그대로 두면 다음 단계(소리 추출)에서
 * "트랙을 찾지 못함" 같은 알 수 없는 오류로 보인다. 그래서 복사 직후, 여기서 걸러 낸다.
 */
object CopyCheck {
    /** 문제가 있으면 사용자에게 보여 줄 오류 문구를, 다 복사됐으면 null을 반환한다. */
    fun require(copiedBytes: Long, expectedBytes: Long): String? = when {
        copiedBytes <= 0L -> "동영상을 복사하지 못했어요(빈 파일). 원본에 다시 접근할 수 있는지 확인하고 다시 시도해 주세요."
        expectedBytes > 0 && copiedBytes < expectedBytes ->
            "동영상이 일부만 복사됐어요 (${describe(copiedBytes, expectedBytes)}). 파일이 커서 복사 중 연결이 끊겼을 수 있어요. " +
                "저장 공간과 네트워크를 확인하고 다시 시도해 주세요."
        else -> null
    }

    fun describe(copiedBytes: Long, expectedBytes: Long): String =
        "${formatBytes(copiedBytes)} / ${if (expectedBytes > 0) formatBytes(expectedBytes) else "크기 모름"}"

    private fun formatBytes(bytes: Long): String {
        val gb = bytes / 1_000_000_000.0
        return if (gb >= 0.1) String.format(Locale.ROOT, "%.1fGB", gb) else String.format(Locale.ROOT, "%.0fMB", bytes / 1_000_000.0)
    }
}
