package com.example.locushelper.ui.review

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Button
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Placeholder; full group review UI lands in the next batch. */
@Composable
fun ReviewScreen(
    viewModel: ImportViewModel,
    onBack: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("整理分组") },
                navigationIcon = {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回",
                        modifier = Modifier.padding(8.dp),
                    )
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            Text("Review screen pending")
            Button(onClick = onBack) { Text("返回") }
            Button(onClick = onOpenAccessibilitySettings) { Text("无障碍设置") }
            Button(onClick = { viewModel.deselectAllGroups() }) { Text("deselect all (stub)") }
        }
    }
}
