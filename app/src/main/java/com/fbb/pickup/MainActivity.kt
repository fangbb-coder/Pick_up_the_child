package com.fbb.pickup

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.fbb.pickup.ui.AppRoot
import com.fbb.pickup.ui.PickupTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PickupTheme {
                AppRoot()
            }
        }
    }
}
