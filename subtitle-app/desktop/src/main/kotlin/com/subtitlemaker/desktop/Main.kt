package com.subtitlemaker.desktop

import androidx.compose.material3.Text
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application

fun main() = application {
    Window(onCloseRequest = ::exitApplication, title = "자막 만들기") {
        Text("자막 만들기")
    }
}
