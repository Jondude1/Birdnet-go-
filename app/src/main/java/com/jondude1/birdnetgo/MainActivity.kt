package com.jondude1.birdnetgo

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.jondude1.birdnetgo.ui.AppRoot
import com.jondude1.birdnetgo.ui.BirdTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { BirdTheme { AppRoot() } }
    }
}
