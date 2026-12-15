package com.photorenamer.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.photorenamer.app.ui.AppNav
import com.photorenamer.app.ui.theme.PhotoRenamerTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            PhotoRenamerTheme { AppNav() }
        }
    }
}
