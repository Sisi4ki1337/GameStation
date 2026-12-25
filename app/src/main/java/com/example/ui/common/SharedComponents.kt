package com.example.ui.common

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.model.DeviceProfile
import com.example.core.model.DeviceRole
import com.example.core.model.HostAppInfo
import com.example.core.model.LaunchFeedback
import com.example.core.model.ModuleReadiness
import com.example.host.AppCategoryFilter
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.ElectricCyanContainer
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldPulse
import com.example.ui.theme.HostCoral
import com.example.ui.theme.HostCoralContainer
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceBright
import com.example.ui.theme.ObsidianSurfaceHigh
import com.example.ui.theme.OutlineFocus
import com.example.ui.theme.OutlineSubtle
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun GameStationTopBar(
  role: DeviceRole,
  onSwitchRole: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val roleColor = if (role == DeviceRole.HOST) HostCoral else ElectricCyan
  val roleContainer = if (role == DeviceRole.HOST) HostCoralContainer else ElectricCyanContainer
  val roleTitle = if (role == DeviceRole.HOST) {
    stringResource(R.string.role_host_title)
  } else {
    stringResource(R.string.role_client_title)
  }

  Row(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      IconButton(
        onClick = onSwitchRole,
        modifier = Modifier.testTag("switch_role_button"),
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Filled.ArrowBack,
          contentDescription = stringResource(R.string.switch_role),
          tint = TextPrimary,
        )
      }

      Column {
        Text(
          text = stringResource(R.string.app_name),
          style = MaterialTheme.typography.titleLarge,
          color = TextPrimary,
        )
        Surface(
          color = roleContainer,
          shape = RoundedCornerShape(6.dp),
        ) {
          Text(
            text = roleTitle,
            style = MaterialTheme.typography.labelSmall,
            color = roleColor,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
          )
        }
      }
    }

    OutlinedButton(
      onClick = onSwitchRole,
      contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
      border = BorderStroke(1.dp, OutlineSubtle),
      modifier = Modifier.testTag("change_role_pill"),
    ) {
      Text(
        text = stringResource(R.string.switch_role),
        style = MaterialTheme.typography.labelLarge,
        color = TextPrimary,
      )
    }
  }
}

@Composable
fun DeviceProfileStrip(
  profile: DeviceProfile,
  onRefresh: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier.fillMaxWidth(),
    color = ObsidianSurface,
    shape = MaterialTheme.shapes.medium,
    border = BorderStroke(1.dp, OutlineSubtle),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(14.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(
            imageVector = if (profile.isTv) Icons.Default.Tv else Icons.Default.Dns,
            contentDescription = stringResource(R.string.device_profile_label),
            tint = ElectricCyan,
            modifier = Modifier.size(18.dp),
          )
          Text(
            text = profile.deviceName,
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Text(
          text = "Android ${profile.androidVersion} (API ${profile.sdkInt}) • ${profile.primaryAbi} • ${if (profile.isTv) "Android TV" else "Mobile"}",
          style = MaterialTheme.typography.bodyMedium,
          color = TextSecondary,
        )
        val ipText = if (profile.localIpAddresses.isNotEmpty()) {
          "LAN IP: ${profile.localIpAddresses.joinToString(", ")}"
        } else {
          "LAN IP: не найден (проверьте Wi-Fi / Ethernet)"
        }
        Text(
          text = ipText,
          style = MaterialTheme.typography.labelMedium,
          color = if (profile.localIpAddresses.isNotEmpty()) EmeraldPulse else AmberWarn,
        )
      }
      if (onRefresh != null) {
        IconButton(
          onClick = onRefresh,
          modifier = Modifier.testTag("refresh_network_button"),
        ) {
          Icon(
            imageVector = Icons.Default.Refresh,
            contentDescription = "Обновить сеть",
            tint = ElectricCyan,
          )
        }
      }
    }
  }
}

@Composable
fun AppIconTile(
  iconBase64: String?,
  isGame: Boolean,
  label: String,
  modifier: Modifier = Modifier,
) {
  val bitmap = remember(iconBase64) {
    if (iconBase64.isNullOrBlank()) {
      null
    } else {
      runCatching {
        val bytes = Base64.decode(iconBase64, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
      }.getOrNull()
    }
  }

  Box(
    modifier = modifier
      .size(48.dp)
      .clip(RoundedCornerShape(12.dp))
      .background(ObsidianSurfaceBright),
    contentAlignment = Alignment.Center,
  ) {
    if (bitmap != null) {
      Image(
        bitmap = bitmap,
        contentDescription = label,
        contentScale = ContentScale.Crop,
        modifier = Modifier.size(48.dp),
      )
    } else {
      Icon(
        imageVector = if (isGame) Icons.Default.SportsEsports else Icons.Default.Apps,
        contentDescription = label,
        tint = if (isGame) HostCoral else ElectricCyan,
        modifier = Modifier.size(26.dp),
      )
    }
  }
}

@Composable
fun HostAppCard(
  app: HostAppInfo,
  actionLabel: String,
  accentColor: Color,
  onAction: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var isFocused by remember { mutableStateOf(false) }

  Card(
    modifier = modifier
      .fillMaxWidth()
      .onFocusChanged { isFocused = it.isFocused }
      .border(
        width = if (isFocused) 2.dp else 1.dp,
        color = if (isFocused) OutlineFocus else OutlineSubtle,
        shape = MaterialTheme.shapes.medium,
      ),
    colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
    shape = MaterialTheme.shapes.medium,
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      AppIconTile(
        iconBase64 = app.iconBase64,
        isGame = app.isGame,
        label = app.label,
      )

      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = app.label,
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
          )
          if (app.isGame) {
            BadgePill(text = "ИГРА", textColor = HostCoral, containerColor = HostCoralContainer)
          }
          if (app.isTvOptimized) {
            BadgePill(text = "TV", textColor = ElectricCyan, containerColor = ElectricCyanContainer)
          }
        }
        Text(
          text = "${app.packageName} • v${app.versionName}",
          style = MaterialTheme.typography.labelSmall,
          color = TextSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }

      Button(
        onClick = onAction,
        colors = ButtonDefaults.buttonColors(
          containerColor = accentColor,
          contentColor = Color(0xFF081018),
        ),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        modifier = Modifier.testTag("launch_app_${app.packageName}"),
      ) {
        Icon(
          imageVector = Icons.Default.PlayArrow,
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
          text = actionLabel,
          style = MaterialTheme.typography.labelLarge,
        )
      }
    }
  }
}

@Composable
fun BadgePill(
  text: String,
  textColor: Color,
  containerColor: Color,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier,
    color = containerColor,
    shape = RoundedCornerShape(6.dp),
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.labelSmall,
      color = textColor,
      modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppFilterBar(
  searchQuery: String,
  onSearchQueryChange: (String) -> Unit,
  selectedFilter: AppCategoryFilter,
  onFilterSelected: (AppCategoryFilter) -> Unit,
  totalCount: Int,
  gamesCount: Int,
  tvCount: Int,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    OutlinedTextField(
      value = searchQuery,
      onValueChange = onSearchQueryChange,
      placeholder = {
        Text(
          text = stringResource(R.string.host_search_apps),
          style = MaterialTheme.typography.bodyMedium,
          color = TextSecondary,
        )
      },
      leadingIcon = {
        Icon(
          imageVector = Icons.Default.Search,
          contentDescription = null,
          tint = TextSecondary,
        )
      },
      trailingIcon = {
        if (searchQuery.isNotEmpty()) {
          IconButton(onClick = { onSearchQueryChange("") }) {
            Icon(
              imageVector = Icons.Default.Close,
              contentDescription = "Очистить поиск",
              tint = TextSecondary,
            )
          }
        }
      },
      singleLine = true,
      shape = MaterialTheme.shapes.medium,
      colors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = ElectricCyan,
        unfocusedBorderColor = OutlineSubtle,
        focusedContainerColor = ObsidianSurface,
        unfocusedContainerColor = ObsidianSurface,
        focusedTextColor = TextPrimary,
        unfocusedTextColor = TextPrimary,
      ),
      modifier = Modifier
        .fillMaxWidth()
        .testTag("apps_search_input"),
    )

    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      val filters = listOf(
        Triple(AppCategoryFilter.ALL, "${stringResource(R.string.filter_all)} ($totalCount)", "filter_all"),
        Triple(AppCategoryFilter.GAMES, "${stringResource(R.string.filter_games)} ($gamesCount)", "filter_games"),
        Triple(AppCategoryFilter.APPS, stringResource(R.string.filter_apps), "filter_apps"),
        Triple(AppCategoryFilter.TV, "${stringResource(R.string.filter_tv)} ($tvCount)", "filter_tv"),
      )
      filters.forEach { (filter, label, tag) ->
        FilterChip(
          selected = selectedFilter == filter,
          onClick = { onFilterSelected(filter) },
          label = { Text(text = label, style = MaterialTheme.typography.labelLarge) },
          colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = ElectricCyanContainer,
            selectedLabelColor = ElectricCyan,
            containerColor = ObsidianSurfaceHigh,
            labelColor = TextSecondary,
          ),
          border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selectedFilter == filter,
            borderColor = OutlineSubtle,
            selectedBorderColor = ElectricCyan,
          ),
          modifier = Modifier.testTag(tag),
        )
      }
    }
  }
}

@Composable
fun LaunchFeedbackBanner(
  feedback: LaunchFeedback,
  modifier: Modifier = Modifier,
) {
  val bg = if (feedback.success) EmeraldContainer else CrimsonContainer
  val fg = if (feedback.success) EmeraldPulse else CrimsonError
  Surface(
    modifier = modifier.fillMaxWidth(),
    color = bg,
    shape = MaterialTheme.shapes.medium,
    border = BorderStroke(1.dp, fg.copy(alpha = 0.5f)),
  ) {
    Row(
      modifier = Modifier.padding(12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Icon(
        imageVector = Icons.Default.CheckCircle,
        contentDescription = null,
        tint = fg,
        modifier = Modifier.size(20.dp),
      )
      Text(
        text = feedback.message,
        style = MaterialTheme.typography.bodyMedium,
        color = TextPrimary,
      )
    }
  }
}

@Composable
fun ModuleReadinessSection(
  modules: List<ModuleReadiness>,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier.fillMaxWidth(),
    color = ObsidianSurface,
    shape = MaterialTheme.shapes.medium,
    border = BorderStroke(1.dp, OutlineSubtle),
  ) {
    Column(
      modifier = Modifier.padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Text(
        text = "Модули архитектуры",
        style = MaterialTheme.typography.titleMedium,
        color = TextPrimary,
      )
      modules.forEach { module ->
        val dotColor = when {
          module.isActive -> EmeraldPulse
          module.isSupportedOnDevice -> AmberWarn
          else -> CrimsonError
        }
        Surface(
          color = ObsidianSurfaceHigh,
          shape = MaterialTheme.shapes.small,
          modifier = Modifier
            .fillMaxWidth()
            .focusable(),
        ) {
          Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Box(
                  modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor),
                )
                Text(
                  text = module.title,
                  style = MaterialTheme.typography.labelLarge,
                  color = TextPrimary,
                )
              }
              Text(
                text = module.statusText,
                style = MaterialTheme.typography.labelSmall,
                color = dotColor,
              )
            }
            Text(
              text = module.detail,
              style = MaterialTheme.typography.bodyMedium,
              color = TextSecondary,
            )
          }
        }
      }
    }
  }
}
