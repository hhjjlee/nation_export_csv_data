package com.subtitlemaker.app.sync

import com.subtitlemaker.app.model.Segment
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 자동 싱크 맞추기의 기준값은 가상의 영상 수천 편을 돌려 보는 실험으로 정했다. 여기서는 그 실험에 쓴 계산과 앱의 계산이
 * 같은 답을 내는지 대조한다: 실험에서 뽑은 67가지 경우(말소리, 맞추기 전 자막, 맞춘 뒤의 시작 시각)가
 * `sync/reference.txt`에 들어 있다. 오차 유형(일정하게 밀림·조금씩 밀림·초 단위로만 찍힘 등)과 말소리 검출의 정확도를
 * 바꿔 가며 만든 것이다.
 */
class SubtitleSyncReferenceTest {
    private class Case(val name: String, val speech: SpeechActivity, val lines: List<Segment>, val expected: List<Long>)

    private fun cases(): List<Case> {
        val text = checkNotNull(javaClass.getResourceAsStream("/sync/reference.txt")) { "reference.txt가 없어요" }.bufferedReader().use { it.readText() }
        return text.split("case ").filter { it.isNotBlank() }.map { block ->
            val rows = block.lines()
            fun row(key: String) = rows.first { it.startsWith("$key ") || it == key }.removePrefix(key).trim().split(' ').filter { it.isNotEmpty() }
            val speech = BooleanArray(row("frames").single().toInt())
            row("runs").forEach { run -> run.split('-').let { (a, b) -> speech.fill(true, a.toInt(), b.toInt()) } }
            val lines = row("lines").mapIndexed { i, cell -> cell.split(':').let { (a, b) -> Segment(i, a.toLong(), b.toLong(), "line $i") } }
            Case(rows.first().trim(), SpeechActivity(speech), lines, row("expect").map { it.toLong() })
        }
    }

    @Test fun reference_isTheWholeSet() {
        val all = cases()
        assertEquals(67, all.size)
        assertEquals(2519, all.sumOf { it.lines.size })
        // 대조할 거리가 충분해야 한다: 절반 넘는 줄이 옮겨지는 자료다.
        assertEquals(1483, all.sumOf { c -> c.lines.indices.count { c.lines[it].startMs != c.expected[it] } })
    }

    @Test fun everyLineLandsWhereTheExperimentPutIt() {
        val wrong = ArrayList<String>()
        for (c in cases()) {
            val result = SubtitleSync.align(c.lines, c.speech).segments
            assertEquals(c.name, c.lines.size, result.size)
            for (i in result.indices) {
                // 실험은 같은 시각에 시작하는 줄을 1ms씩 벌려 놓지만 앱은 그대로 둔다: 그 차이만 눈감아 준다.
                if (abs(result[i].startMs - c.expected[i]) > 5) wrong += "${c.name} line $i: ${c.lines[i].startMs} -> ${result[i].startMs}, expected ${c.expected[i]}"
            }
        }
        assertTrue("${wrong.size} lines differ:\n" + wrong.take(20).joinToString("\n"), wrong.isEmpty())
    }
}
