package com.example

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.example.ui.SketchToImageApp
import com.example.ui.SketchViewModel
import com.example.ui.theme.SketchToImageTheme

class MainActivity : ComponentActivity() {

    private val sketchViewModel: SketchViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        setContent {
            SketchToImageTheme {
                SketchToImageApp(viewModel = sketchViewModel)
            }
        }
    }
}
