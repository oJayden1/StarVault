package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.repository.StarVaultRepository
import com.example.ui.StarVaultApp
import com.example.ui.StarVaultViewModel
import com.example.ui.theme.StarVaultTheme

class MainActivity : ComponentActivity() {

    private val repository by lazy {
        StarVaultRepository.getInstance(applicationContext)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            StarVaultTheme {
                val vm: StarVaultViewModel = viewModel(
                    factory = StarVaultViewModel.Factory(repository)
                )
                StarVaultApp(viewModel = vm)
            }
        }
    }
}
