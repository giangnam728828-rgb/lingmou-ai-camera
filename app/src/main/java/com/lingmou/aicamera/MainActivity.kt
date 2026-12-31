package com.lingmou.aicamera

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import com.lingmou.aicamera.ui.camera.CameraScreen
import com.lingmou.aicamera.ui.camera.CameraViewModel
import com.lingmou.aicamera.ui.theme.LingmouTheme

class MainActivity : ComponentActivity() {
    private val cameraViewModel: CameraViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            LingmouTheme {
                CameraScreen(viewModel = cameraViewModel)
            }
        }
    }
}
