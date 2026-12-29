package com.raceiq.pro

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.raceiq.pro.data.EnginePreferencesRepository
import com.raceiq.pro.ui.RaceIQApp
import com.raceiq.pro.ui.RaceIQTheme
import com.raceiq.pro.ui.RaceIQViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val repository = EnginePreferencesRepository(applicationContext)

        setContent {
            RaceIQTheme {
                val vm: RaceIQViewModel = viewModel(
                    factory = RaceIQViewModel.Factory(repository)
                )
                RaceIQApp(viewModel = vm)
            }
        }
    }
}
