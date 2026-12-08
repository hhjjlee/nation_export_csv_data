package com.subtitlemaker.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

/** 완료된 작업 화면. 편집기는 Task 12에서 붙인다. */
@Composable
fun DoneRoute(jobId: Long, onBack: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("자막이 완성됐어요.") }
}
