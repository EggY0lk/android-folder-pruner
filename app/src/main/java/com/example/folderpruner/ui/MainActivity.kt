package com.example.folderpruner.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import com.example.folderpruner.ui.screen.PrunerApp
import com.example.folderpruner.ui.theme.FolderPrunerTheme
import com.example.folderpruner.ui.viewmodel.ScanViewModel

class MainActivity : ComponentActivity() {
    private val viewModel: ScanViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { FolderPrunerTheme { PrunerApp(viewModel) } }
    }
}
