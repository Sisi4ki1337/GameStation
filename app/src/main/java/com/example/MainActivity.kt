package com.example

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.client.ClientViewModel
import com.example.core.model.DeviceRole
import com.example.host.HostViewModel
import com.example.ui.client.ClientDashboardScreen
import com.example.ui.host.HostDashboardScreen
import com.example.ui.role.RoleSelectionScreen
import com.example.ui.theme.GameStationTheme
import com.example.ui.theme.ObsidianBg

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
    )
    setContent {
      GameStationTheme {
        GameStationApp()
      }
    }
  }
}

private object Routes {
  const val ROLE_SELECTION = "role_selection"
  const val HOST_DASHBOARD = "host_dashboard"
  const val CLIENT_DASHBOARD = "client_dashboard"
}

@Composable
fun GameStationApp() {
  val navController = rememberNavController()

  Scaffold(
    modifier = Modifier.fillMaxSize(),
    containerColor = ObsidianBg,
    contentWindowInsets = WindowInsets(0, 0, 0, 0),
  ) { innerPadding ->
    NavHost(
      navController = navController,
      startDestination = Routes.ROLE_SELECTION,
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding),
    ) {
      composable(Routes.ROLE_SELECTION) {
        Scaffold(
          containerColor = ObsidianBg,
        ) { rolePadding ->
          Box(modifier = Modifier.padding(rolePadding)) {
            RoleSelectionScreen(
              onSelectRole = { role ->
                when (role) {
                  DeviceRole.HOST -> navController.navigate(Routes.HOST_DASHBOARD)
                  DeviceRole.CLIENT -> navController.navigate(Routes.CLIENT_DASHBOARD)
                }
              },
            )
          }
        }
      }

      composable(Routes.HOST_DASHBOARD) {
        val hostViewModel: HostViewModel = viewModel()
        Scaffold(
          containerColor = ObsidianBg,
        ) { hostPadding ->
          Box(modifier = Modifier.padding(hostPadding)) {
            HostDashboardScreen(
              viewModel = hostViewModel,
              onSwitchRole = {
                hostViewModel.stopServerOnExit()
                navController.popBackStack(Routes.ROLE_SELECTION, inclusive = false)
              },
            )
          }
        }
      }

      composable(Routes.CLIENT_DASHBOARD) {
        val clientViewModel: ClientViewModel = viewModel()
        val clientState by clientViewModel.uiState.collectAsStateWithLifecycle()
        if (clientState.isFullscreen) {
          ClientDashboardScreen(
            viewModel = clientViewModel,
            onSwitchRole = {
              clientViewModel.disconnect()
              clientViewModel.stopDiscovery()
              navController.popBackStack(Routes.ROLE_SELECTION, inclusive = false)
            },
          )
        } else {
          Scaffold(
            containerColor = ObsidianBg,
          ) { clientPadding ->
            Box(modifier = Modifier.padding(clientPadding)) {
              ClientDashboardScreen(
                viewModel = clientViewModel,
                onSwitchRole = {
                  clientViewModel.disconnect()
                  clientViewModel.stopDiscovery()
                  navController.popBackStack(Routes.ROLE_SELECTION, inclusive = false)
                },
              )
            }
          }
        }
      }
    }
  }
}
