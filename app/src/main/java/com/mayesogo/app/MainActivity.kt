package com.mayesogo.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.mayesogo.app.ui.navigation.MayesoGoNavHost
import com.mayesogo.app.ui.theme.MayesoGoTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MayesoGoTheme {
                MayesoGoNavHost()
            }
        }
    }
}
