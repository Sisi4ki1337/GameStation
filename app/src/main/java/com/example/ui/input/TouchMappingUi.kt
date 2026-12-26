package com.example.ui.input

import android.view.KeyEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.core.input.TouchButtonMapping
import com.example.core.input.TouchMappingDefaults
import com.example.core.input.TouchMappingLibrary
import com.example.core.input.TouchMappingProfile
import com.example.core.input.TouchTriggerType
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.ElectricCyanContainer
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldPulse
import com.example.ui.theme.HostCoral
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceHigh
import com.example.ui.theme.OutlineSubtle
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.util.UUID
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TouchMappingCard(
  library: TouchMappingLibrary,
  activeSlotsCount: Int,
  onToggleEnabled: (Boolean) -> Unit,
  onSelectProfile: (String) -> Unit,
  onOpenEditor: () -> Unit,
  onCreateProfile: (String) -> Unit,
  onDeleteProfile: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val activeProfile = library.activeProfile()
  var showNewProfileField by remember { mutableStateOf(false) }
  var newProfileName by remember { mutableStateOf("") }

  Surface(
    modifier = modifier.fillMaxWidth(),
    color = ObsidianSurface,
    shape = MaterialTheme.shapes.large,
    border = BorderStroke(
      width = 1.dp,
      color = if (library.enabled) ElectricCyan.copy(alpha = 0.55f) else OutlineSubtle,
    ),
  ) {
    Column(
      modifier = Modifier.padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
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
          Icon(
            imageVector = Icons.Default.Gamepad,
            contentDescription = null,
            tint = if (library.enabled) ElectricCyan else TextSecondary,
            modifier = Modifier.size(20.dp),
          )
          Text(
            text = "Touch Mapping (Профили игр)",
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
          )
        }
        Surface(
          color = if (library.enabled) EmeraldContainer else ObsidianSurfaceHigh,
          shape = RoundedCornerShape(6.dp),
        ) {
          Text(
            text = if (library.enabled) "Активно ($activeSlotsCount)" else "Выкл",
            style = MaterialTheme.typography.labelSmall,
            color = if (library.enabled) EmeraldPulse else TextSecondary,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
          )
        }
      }

      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        FilterChip(
          selected = library.enabled,
          onClick = { onToggleEnabled(!library.enabled) },
          label = {
            Text(
              text = if (library.enabled) "Touch Mapping: ВКЛ" else "Touch Mapping: ВЫКЛ",
              style = MaterialTheme.typography.labelMedium,
            )
          },
          colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = EmeraldContainer,
            selectedLabelColor = EmeraldPulse,
            containerColor = ObsidianSurfaceHigh,
            labelColor = TextSecondary,
          ),
          modifier = Modifier.testTag("touch_mapping_toggle"),
        )

        library.profiles.forEach { profile ->
          val selected = profile.id == activeProfile.id
          FilterChip(
            selected = selected,
            onClick = { onSelectProfile(profile.id) },
            label = {
              Text(
                text = profile.name.take(24),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            },
            colors = FilterChipDefaults.filterChipColors(
              selectedContainerColor = ElectricCyanContainer,
              selectedLabelColor = ElectricCyan,
              containerColor = ObsidianSurfaceHigh,
              labelColor = TextSecondary,
            ),
            modifier = Modifier.testTag("touch_profile_chip_${profile.id}"),
          )
        }
      }

      if (showNewProfileField) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          OutlinedTextField(
            value = newProfileName,
            onValueChange = { newProfileName = it },
            label = { Text("Название профиля") },
            singleLine = true,
            modifier = Modifier
              .weight(1f)
              .testTag("touch_new_profile_name"),
          )
          Button(
            onClick = {
              onCreateProfile(newProfileName)
              newProfileName = ""
              showNewProfileField = false
            },
            colors = ButtonDefaults.buttonColors(
              containerColor = ElectricCyan,
              contentColor = Color(0xFF081018),
            ),
            modifier = Modifier.testTag("touch_create_profile_confirm"),
          ) {
            Text("Создать")
          }
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Button(
          onClick = onOpenEditor,
          colors = ButtonDefaults.buttonColors(
            containerColor = ElectricCyan,
            contentColor = Color(0xFF081018),
          ),
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
          modifier = Modifier
            .weight(1f)
            .testTag("touch_mapping_open_editor"),
        ) {
          Icon(
            imageVector = Icons.Default.Edit,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text("Редактор кнопок", style = MaterialTheme.typography.labelLarge)
        }

        OutlinedButton(
          onClick = { showNewProfileField = !showNewProfileField },
          border = BorderStroke(1.dp, OutlineSubtle),
          contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
          modifier = Modifier.testTag("touch_mapping_new_profile"),
        ) {
          Icon(
            imageVector = Icons.Default.Add,
            contentDescription = "Новый профиль",
            tint = ElectricCyan,
            modifier = Modifier.size(18.dp),
          )
        }

        if (library.profiles.size > 1) {
          OutlinedButton(
            onClick = { onDeleteProfile(activeProfile.id) },
            border = BorderStroke(1.dp, CrimsonError.copy(alpha = 0.5f)),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
            modifier = Modifier.testTag("touch_mapping_delete_profile"),
          ) {
            Icon(
              imageVector = Icons.Default.Delete,
              contentDescription = "Удалить профиль",
              tint = CrimsonError,
              modifier = Modifier.size(18.dp),
            )
          }
        }
      }

      Text(
        text = "Android (без root): слоты WASD, камеры и кнопок отправляются пакетами жестов через AccessibilityService (API 26+ continueStroke). Это best-effort режим — Android не гарантирует независимую аппаратную эмуляцию мультитач для всех игр.",
        style = MaterialTheme.typography.labelSmall,
        color = AmberWarn,
      )
    }
  }
}

/**
 * Non-interactive translucent overlay rendered over the fullscreen WebRTC stream when
 * Touch Mapping is active so players can see their WASD stick, camera zone, and bindings.
 */
@Composable
fun TouchMappingOverlayPreview(
  profile: TouchMappingProfile,
  modifier: Modifier = Modifier,
) {
  BoxWithConstraints(modifier = modifier.fillMaxSize()) {
    val density = LocalDensity.current
    val wPx = with(density) { maxWidth.toPx() }
    val hPx = with(density) { maxHeight.toPx() }

    Canvas(modifier = Modifier.fillMaxSize()) {
      val minDim = size.minDimension
      if (profile.wasdJoystick.enabled) {
        val cx = profile.wasdJoystick.centerX * size.width
        val cy = profile.wasdJoystick.centerY * size.height
        val r = profile.wasdJoystick.radiusNorm * minDim
        drawCircle(
          color = ElectricCyan.copy(alpha = 0.14f),
          radius = r,
          center = Offset(cx, cy),
        )
        drawCircle(
          color = ElectricCyan.copy(alpha = 0.45f),
          radius = r,
          center = Offset(cx, cy),
          style = Stroke(width = 2.dp.toPx()),
        )
        drawCircle(
          color = ElectricCyan.copy(alpha = 0.38f),
          radius = r * 0.35f,
          center = Offset(cx, cy),
        )
      }

      if (profile.cameraLook.enabled) {
        val cx = profile.cameraLook.anchorX * size.width
        val cy = profile.cameraLook.anchorY * size.height
        val r = profile.cameraLook.radiusNorm * minDim
        drawCircle(
          color = HostCoral.copy(alpha = 0.08f),
          radius = r,
          center = Offset(cx, cy),
        )
        drawCircle(
          color = HostCoral.copy(alpha = 0.38f),
          radius = r,
          center = Offset(cx, cy),
          style = Stroke(width = 1.5.dp.toPx()),
        )
      }

      profile.buttons.forEach { btn ->
        val cx = btn.xNorm * size.width
        val cy = btn.yNorm * size.height
        val r = btn.radiusNorm * minDim
        drawCircle(
          color = ObsidianSurface.copy(alpha = 0.45f),
          radius = r,
          center = Offset(cx, cy),
        )
        drawCircle(
          color = ElectricCyan.copy(alpha = 0.55f),
          radius = r,
          center = Offset(cx, cy),
          style = Stroke(width = 1.5.dp.toPx()),
        )
      }
    }

    profile.buttons.forEach { btn ->
      val label = TouchMappingDefaults.triggerLabel(btn.triggerType, btn.triggerCode)
      Box(
        modifier = Modifier.offset {
          IntOffset(
            x = (btn.xNorm * wPx - 36f).roundToInt(),
            y = (btn.yNorm * hPx - 14f).roundToInt(),
          )
        },
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = label,
          style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
          color = TextPrimary.copy(alpha = 0.78f),
        )
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TouchMappingEditorDialog(
  initialProfile: TouchMappingProfile,
  onSave: (TouchMappingProfile) -> Unit,
  onDismiss: () -> Unit,
) {
  var draft by remember(initialProfile) { mutableStateOf(initialProfile) }
  var selectedTarget by remember { mutableStateOf("wasd") } // "wasd", "camera", or button id

  val selectedButton: TouchButtonMapping? = draft.buttons.firstOrNull { it.id == selectedTarget }

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Surface(
      modifier = Modifier
        .fillMaxSize()
        .safeDrawingPadding()
        .padding(12.dp),
      color = ObsidianBg,
      shape = RoundedCornerShape(18.dp),
      border = BorderStroke(1.dp, OutlineSubtle),
    ) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .padding(14.dp)
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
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
            Icon(
              imageVector = Icons.Default.TouchApp,
              contentDescription = null,
              tint = ElectricCyan,
            )
            Text(
              text = "Редактор Touch Mapping",
              style = MaterialTheme.typography.titleLarge,
              color = TextPrimary,
            )
          }

          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
              onClick = {
                onSave(draft)
                onDismiss()
              },
              colors = ButtonDefaults.buttonColors(
                containerColor = ElectricCyan,
                contentColor = Color(0xFF081018),
              ),
              modifier = Modifier.testTag("touch_editor_save"),
            ) {
              Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Text("Сохранить")
            }
            IconButton(
              onClick = onDismiss,
              modifier = Modifier.testTag("touch_editor_close"),
            ) {
              Icon(Icons.Default.Close, contentDescription = "Закрыть", tint = TextSecondary)
            }
          }
        }

        OutlinedTextField(
          value = draft.name,
          onValueChange = { draft = draft.copy(name = it) },
          label = { Text("Название игрового профиля") },
          singleLine = true,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("touch_editor_profile_name"),
        )

        // Interactive 16:9 drag-and-drop canvas
        BoxWithConstraints(
          modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(12.dp))
            .background(ObsidianSurface)
            .testTag("touch_editor_canvas"),
        ) {
          val density = LocalDensity.current
          val cw = with(density) { maxWidth.toPx().coerceAtLeast(1f) }
          val ch = with(density) { maxHeight.toPx().coerceAtLeast(1f) }

          Canvas(modifier = Modifier.fillMaxSize()) {
            val stepX = size.width / 8f
            val stepY = size.height / 4f
            for (i in 1..7) {
              drawLine(
                color = OutlineSubtle.copy(alpha = 0.28f),
                start = Offset(i * stepX, 0f),
                end = Offset(i * stepX, size.height),
                strokeWidth = 1.dp.toPx(),
              )
            }
            for (j in 1..3) {
              drawLine(
                color = OutlineSubtle.copy(alpha = 0.28f),
                start = Offset(0f, j * stepY),
                end = Offset(size.width, j * stepY),
                strokeWidth = 1.dp.toPx(),
              )
            }
          }

          if (draft.wasdJoystick.enabled) {
            DraggablePadNode(
              label = "WASD",
              xNorm = draft.wasdJoystick.centerX,
              yNorm = draft.wasdJoystick.centerY,
              canvasWidthPx = cw,
              canvasHeightPx = ch,
              sizeDp = 76.dp,
              accent = ElectricCyan,
              selected = selectedTarget == "wasd",
              onClick = { selectedTarget = "wasd" },
              onDrag = { dx, dy ->
                val joy = draft.wasdJoystick
                draft = draft.copy(
                  wasdJoystick = joy.copy(
                    centerX = (joy.centerX + dx / cw).coerceIn(0.06f, 0.94f),
                    centerY = (joy.centerY + dy / ch).coerceIn(0.08f, 0.92f),
                  ),
                )
              },
            )
          }

          if (draft.cameraLook.enabled) {
            DraggablePadNode(
              label = "Камера",
              xNorm = draft.cameraLook.anchorX,
              yNorm = draft.cameraLook.anchorY,
              canvasWidthPx = cw,
              canvasHeightPx = ch,
              sizeDp = 80.dp,
              accent = HostCoral,
              selected = selectedTarget == "camera",
              onClick = { selectedTarget = "camera" },
              onDrag = { dx, dy ->
                val cam = draft.cameraLook
                draft = draft.copy(
                  cameraLook = cam.copy(
                    anchorX = (cam.anchorX + dx / cw).coerceIn(0.10f, 0.94f),
                    anchorY = (cam.anchorY + dy / ch).coerceIn(0.10f, 0.90f),
                  ),
                )
              },
            )
          }

          draft.buttons.forEach { btn ->
            DraggablePadNode(
              label = TouchMappingDefaults.triggerLabel(btn.triggerType, btn.triggerCode),
              xNorm = btn.xNorm,
              yNorm = btn.yNorm,
              canvasWidthPx = cw,
              canvasHeightPx = ch,
              sizeDp = 50.dp,
              accent = EmeraldPulse,
              selected = selectedTarget == btn.id,
              onClick = { selectedTarget = btn.id },
              onDrag = { dx, dy ->
                draft = draft.copy(
                  buttons = draft.buttons.map { item ->
                    if (item.id == btn.id) {
                      item.copy(
                        xNorm = (item.xNorm + dx / cw).coerceIn(0.05f, 0.95f),
                        yNorm = (item.yNorm + dy / ch).coerceIn(0.06f, 0.94f),
                      )
                    } else {
                      item
                    }
                  },
                )
              },
            )
          }
        }

        // Quick toggles & add button
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          FilterChip(
            selected = draft.wasdJoystick.enabled,
            onClick = {
              draft = draft.copy(
                wasdJoystick = draft.wasdJoystick.copy(enabled = !draft.wasdJoystick.enabled),
              )
              selectedTarget = "wasd"
            },
            label = { Text("Джойстик WASD") },
          )
          FilterChip(
            selected = draft.cameraLook.enabled,
            onClick = {
              draft = draft.copy(
                cameraLook = draft.cameraLook.copy(enabled = !draft.cameraLook.enabled),
              )
              selectedTarget = "camera"
            },
            label = { Text("Камера мышью") },
          )
          OutlinedButton(
            onClick = {
              val newBtn = TouchButtonMapping(
                id = "btn_${UUID.randomUUID().toString().take(6)}",
                label = "Кнопка ${draft.buttons.size + 1}",
                triggerType = TouchTriggerType.KEY,
                triggerCode = KeyEvent.KEYCODE_F,
                xNorm = 0.50f,
                yNorm = 0.50f,
              )
              draft = draft.copy(buttons = draft.buttons + newBtn)
              selectedTarget = newBtn.id
            },
            border = BorderStroke(1.dp, OutlineSubtle),
            modifier = Modifier.testTag("touch_editor_add_button"),
          ) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text("Добавить кнопку")
          }
        }

        // Context panel for selected element
        Surface(
          modifier = Modifier.fillMaxWidth(),
          color = ObsidianSurface,
          shape = MaterialTheme.shapes.medium,
          border = BorderStroke(1.dp, OutlineSubtle),
        ) {
          Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            when {
              selectedTarget == "wasd" -> {
                Text(
                  text = "Настройка джойстика WASD (радиус: ${(draft.wasdJoystick.radiusNorm * 100).roundToInt()}%)",
                  style = MaterialTheme.typography.labelLarge,
                  color = ElectricCyan,
                )
                Slider(
                  value = draft.wasdJoystick.radiusNorm,
                  onValueChange = {
                    draft = draft.copy(wasdJoystick = draft.wasdJoystick.copy(radiusNorm = it))
                  },
                  valueRange = 0.06f..0.20f,
                )
              }

              selectedTarget == "camera" -> {
                Text(
                  text = "Камера X: ${String.format("%.2f×", draft.cameraLook.sensitivityX)}  •  Y: ${String.format("%.2f×", draft.cameraLook.sensitivityY)}",
                  style = MaterialTheme.typography.labelLarge,
                  color = HostCoral,
                )
                Text(
                  text = "Чувствительность X",
                  style = MaterialTheme.typography.labelSmall,
                  color = TextSecondary,
                )
                Slider(
                  value = draft.cameraLook.sensitivityX,
                  onValueChange = { nextX ->
                    val avg = ((nextX + draft.cameraLook.sensitivityY) / 2f)
                    draft = draft.copy(
                      cameraLook = draft.cameraLook.copy(
                        sensitivityX = nextX,
                        sensitivity = avg,
                      ),
                    )
                  },
                  valueRange = 0.2f..3.5f,
                  modifier = Modifier.testTag("touch_editor_sens_x_slider"),
                )
                Text(
                  text = "Чувствительность Y",
                  style = MaterialTheme.typography.labelSmall,
                  color = TextSecondary,
                )
                Slider(
                  value = draft.cameraLook.sensitivityY,
                  onValueChange = { nextY ->
                    val avg = ((draft.cameraLook.sensitivityX + nextY) / 2f)
                    draft = draft.copy(
                      cameraLook = draft.cameraLook.copy(
                        sensitivityY = nextY,
                        sensitivity = avg,
                      ),
                    )
                  },
                  valueRange = 0.2f..3.5f,
                  modifier = Modifier.testTag("touch_editor_sens_y_slider"),
                )
                FilterChip(
                  selected = draft.cameraLook.invertY,
                  onClick = {
                    draft = draft.copy(
                      cameraLook = draft.cameraLook.copy(invertY = !draft.cameraLook.invertY),
                    )
                  },
                  label = { Text("Инверсия оси Y") },
                )
              }

              selectedButton != null -> {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Text(
                    text = "Кнопка: ${selectedButton.label}",
                    style = MaterialTheme.typography.labelLarge,
                    color = EmeraldPulse,
                  )
                  OutlinedButton(
                    onClick = {
                      draft = draft.copy(
                        buttons = draft.buttons.filterNot { it.id == selectedButton.id },
                      )
                      selectedTarget = "wasd"
                    },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = CrimsonError),
                    border = BorderStroke(1.dp, CrimsonError.copy(alpha = 0.5f)),
                  ) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Удалить")
                  }
                }
                Text(
                  text = "Назначьте клавишу или кнопку мыши:",
                  style = MaterialTheme.typography.labelSmall,
                  color = TextSecondary,
                )
                FlowRow(
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                  verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                  TouchMappingDefaults.quickPresetTriggers.forEach { preset: Pair<TouchTriggerType, Int> ->
                    val type = preset.first
                    val code = preset.second
                    val isCurrent = selectedButton.triggerType == type && selectedButton.triggerCode == code
                    FilterChip(
                      selected = isCurrent,
                      onClick = {
                        draft = draft.copy(
                          buttons = draft.buttons.map { item ->
                            if (item.id == selectedButton.id) {
                              item.copy(triggerType = type, triggerCode = code)
                            } else {
                              item
                            }
                          },
                        )
                      },
                      label = {
                        Text(
                          text = TouchMappingDefaults.triggerLabel(type, code),
                          style = MaterialTheme.typography.labelSmall,
                        )
                      },
                    )
                  }
                }
              }
            }
          }
        }

        Surface(
          color = ObsidianSurfaceHigh,
          shape = MaterialTheme.shapes.small,
          border = BorderStroke(1.dp, AmberWarn.copy(alpha = 0.5f)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            text = "Техническое ограничение Android: профили сохраняются локально на CLIENT. Без root/ADB отправка нескольких касаний на HOST реализуется через AccessibilityService.dispatchGesture() и не гарантирует аппаратную точность мультитач во всех 3D-играх.",
            style = MaterialTheme.typography.labelSmall,
            color = AmberWarn,
            modifier = Modifier.padding(10.dp),
          )
        }
        Spacer(modifier = Modifier.height(6.dp))
      }
    }
  }
}

@Composable
private fun DraggablePadNode(
  label: String,
  xNorm: Float,
  yNorm: Float,
  canvasWidthPx: Float,
  canvasHeightPx: Float,
  sizeDp: androidx.compose.ui.unit.Dp,
  accent: Color,
  selected: Boolean,
  onClick: () -> Unit,
  onDrag: (Float, Float) -> Unit,
) {
  val sizePx = with(LocalDensity.current) { sizeDp.toPx() }
  Surface(
    onClick = onClick,
    shape = CircleShape,
    color = if (selected) accent.copy(alpha = 0.36f) else accent.copy(alpha = 0.18f),
    border = BorderStroke(if (selected) 2.5.dp else 1.5.dp, accent),
    modifier = Modifier
      .offset {
        IntOffset(
          x = (xNorm * canvasWidthPx - sizePx / 2f).roundToInt(),
          y = (yNorm * canvasHeightPx - sizePx / 2f).roundToInt(),
        )
      }
      .size(sizeDp)
      .pointerInput(label) {
        detectDragGestures { change, dragAmount ->
          change.consume()
          onDrag(dragAmount.x, dragAmount.y)
        }
      },
  ) {
    Box(contentAlignment = Alignment.Center) {
      Text(
        text = label,
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
        color = TextPrimary,
        maxLines = 1,
      )
    }
  }
}
