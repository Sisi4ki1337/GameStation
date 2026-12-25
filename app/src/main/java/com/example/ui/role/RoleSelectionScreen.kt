package com.example.ui.role

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.core.model.DeviceRole
import com.example.core.network.DeviceProfileProvider
import com.example.ui.common.DeviceProfileStrip
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.ElectricCyanContainer
import com.example.ui.theme.HostCoral
import com.example.ui.theme.HostCoralContainer
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.OutlineFocus
import com.example.ui.theme.OutlineSubtle
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun RoleSelectionScreen(
  onSelectRole: (DeviceRole) -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  var profile by remember { mutableStateOf(DeviceProfileProvider.getDeviceProfile(context)) }
  val scrollState = rememberScrollState()

  val heroPreview = if (LocalInspectionMode.current) {
    painterResource(R.drawable.img_hero_banner)
  } else {
    null
  }

  Column(
    modifier = modifier
      .fillMaxSize()
      .background(ObsidianBg)
      .verticalScroll(scrollState)
      .padding(horizontal = 16.dp, vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(18.dp),
  ) {
    // Hero Banner with asymmetric overlaid title
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(190.dp)
        .clip(MaterialTheme.shapes.large)
        .border(1.dp, OutlineSubtle, MaterialTheme.shapes.large),
    ) {
      AsyncImage(
        model = R.drawable.img_hero_banner,
        contentDescription = "GameStation banner",
        placeholder = heroPreview,
        error = heroPreview,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
      )
      Box(
        modifier = Modifier
          .fillMaxSize()
          .background(
            Brush.verticalGradient(
              colors = listOf(
                Color.Black.copy(alpha = 0.25f),
                ObsidianBg.copy(alpha = 0.92f),
              ),
            ),
          ),
      )
      Column(
        modifier = Modifier
          .align(Alignment.BottomStart)
          .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Surface(
          color = ElectricCyanContainer.copy(alpha = 0.9f),
          shape = RoundedCornerShape(6.dp),
        ) {
          Text(
            text = "UNIVERSAL ANDROID APK • LAN BRIDGE",
            style = MaterialTheme.typography.labelSmall,
            color = ElectricCyan,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
          )
        }
        Text(
          text = stringResource(R.string.app_name),
          style = MaterialTheme.typography.displaySmall,
          color = TextPrimary,
        )
        Text(
          text = stringResource(R.string.role_selection_subtitle),
          style = MaterialTheme.typography.bodyMedium,
          color = TextSecondary,
        )
      }
    }

    Text(
      text = stringResource(R.string.role_selection_title),
      style = MaterialTheme.typography.headlineSmall,
      color = TextPrimary,
    )

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
      val isWide = maxWidth >= 680.dp
      if (isWide) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
          RoleModeCard(
            title = stringResource(R.string.role_host_title),
            badge = stringResource(R.string.role_host_badge),
            description = stringResource(R.string.role_host_desc),
            buttonText = "Выбрать HOST",
            imageRes = R.drawable.img_role_host,
            icon = Icons.Default.CastConnected,
            accentColor = HostCoral,
            containerColor = HostCoralContainer,
            testTag = "role_host_card",
            onClick = { onSelectRole(DeviceRole.HOST) },
            modifier = Modifier.weight(1f),
          )
          RoleModeCard(
            title = stringResource(R.string.role_client_title),
            badge = stringResource(R.string.role_client_badge),
            description = stringResource(R.string.role_client_desc),
            buttonText = "Выбрать CLIENT",
            imageRes = R.drawable.img_role_client,
            icon = Icons.Default.Tv,
            accentColor = ElectricCyan,
            containerColor = ElectricCyanContainer,
            testTag = "role_client_card",
            onClick = { onSelectRole(DeviceRole.CLIENT) },
            modifier = Modifier.weight(1f),
          )
        }
      } else {
        Column(
          modifier = Modifier.fillMaxWidth(),
          verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
          RoleModeCard(
            title = stringResource(R.string.role_host_title),
            badge = stringResource(R.string.role_host_badge),
            description = stringResource(R.string.role_host_desc),
            buttonText = "Выбрать HOST",
            imageRes = R.drawable.img_role_host,
            icon = Icons.Default.CastConnected,
            accentColor = HostCoral,
            containerColor = HostCoralContainer,
            testTag = "role_host_card",
            onClick = { onSelectRole(DeviceRole.HOST) },
          )
          RoleModeCard(
            title = stringResource(R.string.role_client_title),
            badge = stringResource(R.string.role_client_badge),
            description = stringResource(R.string.role_client_desc),
            buttonText = "Выбрать CLIENT",
            imageRes = R.drawable.img_role_client,
            icon = Icons.Default.Tv,
            accentColor = ElectricCyan,
            containerColor = ElectricCyanContainer,
            testTag = "role_client_card",
            onClick = { onSelectRole(DeviceRole.CLIENT) },
          )
        }
      }
    }

    DeviceProfileStrip(
      profile = profile,
      onRefresh = { profile = DeviceProfileProvider.getDeviceProfile(context) },
    )

    Spacer(modifier = Modifier.height(8.dp))
  }
}

@Composable
private fun RoleModeCard(
  title: String,
  badge: String,
  description: String,
  buttonText: String,
  imageRes: Int,
  icon: ImageVector,
  accentColor: Color,
  containerColor: Color,
  testTag: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var isFocused by remember { mutableStateOf(false) }
  val previewPainter = if (LocalInspectionMode.current) {
    painterResource(imageRes)
  } else {
    null
  }

  Card(
    onClick = onClick,
    modifier = modifier
      .fillMaxWidth()
      .onFocusChanged { isFocused = it.isFocused }
      .testTag(testTag),
    shape = MaterialTheme.shapes.large,
    colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
    border = BorderStroke(
      width = if (isFocused) 2.dp else 1.dp,
      color = if (isFocused) OutlineFocus else OutlineSubtle,
    ),
  ) {
    Column(modifier = Modifier.fillMaxWidth()) {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .height(132.dp),
      ) {
        AsyncImage(
          model = imageRes,
          contentDescription = title,
          placeholder = previewPainter,
          error = previewPainter,
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize(),
        )
        Box(
          modifier = Modifier
            .fillMaxSize()
            .background(
              Brush.verticalGradient(
                colors = listOf(Color.Transparent, ObsidianSurface),
              ),
            ),
        )
        Surface(
          color = containerColor.copy(alpha = 0.92f),
          shape = RoundedCornerShape(8.dp),
          modifier = Modifier
            .align(Alignment.TopStart)
            .padding(12.dp),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(
              imageVector = icon,
              contentDescription = null,
              tint = accentColor,
              modifier = Modifier.size(16.dp),
            )
            Text(
              text = badge,
              style = MaterialTheme.typography.labelSmall,
              color = accentColor,
            )
          }
        }
      }

      Column(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text(
          text = title,
          style = MaterialTheme.typography.headlineSmall,
          color = TextPrimary,
        )
        Text(
          text = description,
          style = MaterialTheme.typography.bodyMedium,
          color = TextSecondary,
        )
        Button(
          onClick = onClick,
          colors = ButtonDefaults.buttonColors(
            containerColor = accentColor,
            contentColor = Color(0xFF081018),
          ),
          contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(text = buttonText, style = MaterialTheme.typography.labelLarge)
          Spacer(modifier = Modifier.width(8.dp))
          Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
        }
      }
    }
  }
}
