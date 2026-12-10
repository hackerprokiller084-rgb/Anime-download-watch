package com.example

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.AxionAppShell
import com.example.ui.AxionTab
import com.example.ui.AxionViewModel
import com.example.ui.theme.AxionAnimeTheme

class MainActivity : ComponentActivity() {

    companion object {
        const val EXTRA_TARGET_TAB = "extra_target_tab"
        const val TAB_DOWNLOADS = "downloads"
        const val TAB_HISTORY = "history"
    }

    private val viewModel: AxionViewModel by viewModels {
        val app = application as AxionAnimeApp
        AxionViewModel.Factory(app.container)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        handleNavigationIntent(intent)

        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()

            LaunchedEffect(settings.darkThemeEnabled) {
                if (settings.darkThemeEnabled) {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
                    )
                } else {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    )
                }
            }

            AxionAnimeTheme(darkTheme = settings.darkThemeEnabled) {
                AxionAppShell(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleNavigationIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshNetwork()
    }

    private fun handleNavigationIntent(intent: Intent?) {
        when (intent?.getStringExtra(EXTRA_TARGET_TAB)) {
            TAB_DOWNLOADS -> viewModel.selectTab(AxionTab.DOWNLOADS)
            TAB_HISTORY -> viewModel.selectTab(AxionTab.HISTORY)
        }
    }
}
