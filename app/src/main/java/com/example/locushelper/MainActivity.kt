package com.example.locushelper

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.locushelper.ui.components.AttachmentCheckScreen
import com.example.locushelper.ui.home.HomeScreen
import com.example.locushelper.ui.review.ImportViewModel
import com.example.locushelper.ui.review.ReviewScreen
import java.io.File
import com.example.locushelper.ui.theme.LocusHelperTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val viewModel: ImportViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Immersive status/navigation bars; the theme canvas draws behind them.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        setContent {
            LocusHelperTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    AppNavigation()
                }
            }
        }
    }

    @Composable
    private fun AppNavigation() {
        val navController = rememberNavController()
        NavHost(navController = navController, startDestination = Routes.HOME) {
            composable(Routes.HOME) {
                HomeScreen(
                    viewModel = viewModel,
                    onStartReview = {
                        navController.navigate(Routes.REVIEW) { launchSingleTop = true }
                    },
                )
            }
            composable(Routes.ATTACHMENTS) {
                val state by viewModel.state.collectAsState()
                AttachmentCheckScreen(
                    state = state.attachmentCheck,
                    onDownload = viewModel::downloadAttachments,
                    onContinue = {
                        viewModel.confirmSelection(File(cacheDir, "groups"))
                        navController.popBackStack(Routes.REVIEW, inclusive = false)
                    },
                    onCancel = viewModel::cancelDownload,
                    onBack = { navController.popBackStack() },
                )
                LaunchedEffect(state.hasParsedFiles) {
                    if (!state.hasParsedFiles) navController.popBackStack(Routes.HOME, inclusive = false)
                }
            }
            composable(Routes.REVIEW) {
                ReviewScreen(
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() },
                    onOpenAccessibilitySettings = {
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                    onCheckAttachments = {
                        if (viewModel.openAttachmentCheck()) {
                            navController.navigate(Routes.ATTACHMENTS) { launchSingleTop = true }
                        } else {
                            viewModel.confirmSelection(File(cacheDir, "groups"))
                        }
                    },
                )
            }
        }
    }

    private object Routes {
        const val HOME = "home"
        const val ATTACHMENTS = "attachments"
        const val REVIEW = "review"
    }
}
