package com.photorenamer.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import com.photorenamer.desktop.ui.AppTheme

fun main() = application {
    Window(onCloseRequest = ::exitApplication, title = "사진 이름 정리") {
        AppTheme {
            Surface(Modifier.fillMaxSize()) {
                Box(contentAlignment = Alignment.Center) { Text("사진 이름 정리") }
            }
        }
    }
}
