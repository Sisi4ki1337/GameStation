package com.example.core.input

import android.view.KeyEvent
import com.squareup.moshi.JsonClass

enum class TouchTriggerType {
  KEY,
  MOUSE_BUTTON,
}

@JsonClass(generateAdapter = true)
data class VirtualJoystickConfig(
  val enabled: Boolean = true,
  val centerX: Float = 0.17f,
  val centerY: Float = 0.72f,
  val radiusNorm: Float = 0.11f,
  val upKeyCode: Int = KeyEvent.KEYCODE_W,
  val downKeyCode: Int = KeyEvent.KEYCODE_S,
  val leftKeyCode: Int = KeyEvent.KEYCODE_A,
  val rightKeyCode: Int = KeyEvent.KEYCODE_D,
)

@JsonClass(generateAdapter = true)
data class CameraLookConfig(
  val enabled: Boolean = true,
  val anchorX: Float = 0.72f,
  val anchorY: Float = 0.45f,
  val radiusNorm: Float = 0.16f,
  val sensitivity: Float = 1.15f,
  val sensitivityX: Float = sensitivity,
  val sensitivityY: Float = sensitivity,
  val invertY: Boolean = false,
)

@JsonClass(generateAdapter = true)
data class TouchButtonMapping(
  val id: String,
  val label: String,
  val triggerType: TouchTriggerType,
  val triggerCode: Int,
  val xNorm: Float,
  val yNorm: Float,
  val radiusNorm: Float = 0.045f,
)

@JsonClass(generateAdapter = true)
data class TouchMappingProfile(
  val id: String,
  val name: String,
  val packageNameHint: String = "",
  val wasdJoystick: VirtualJoystickConfig = VirtualJoystickConfig(),
  val cameraLook: CameraLookConfig = CameraLookConfig(),
  val buttons: List<TouchButtonMapping> = emptyList(),
  val updatedAtMs: Long = System.currentTimeMillis(),
)

@JsonClass(generateAdapter = true)
data class TouchMappingLibrary(
  val enabled: Boolean = false,
  val activeProfileId: String = TouchMappingDefaults.SHOOTER_PROFILE_ID,
  val profiles: List<TouchMappingProfile> = TouchMappingDefaults.builtInProfiles(),
) {
  fun activeProfile(): TouchMappingProfile {
    return profiles.firstOrNull { it.id == activeProfileId }
      ?: profiles.firstOrNull()
      ?: TouchMappingDefaults.shooterProfile()
  }
}

object TouchMappingDefaults {
  const val SHOOTER_PROFILE_ID = "preset_shooter_wasd"
  const val ACTION_RPG_PROFILE_ID = "preset_action_rpg"

  fun builtInProfiles(): List<TouchMappingProfile> = listOf(
    shooterProfile(),
    actionRpgProfile(),
  )

  fun shooterProfile(): TouchMappingProfile = TouchMappingProfile(
    id = SHOOTER_PROFILE_ID,
    name = "Шутер / Action (WASD + Камера)",
    wasdJoystick = VirtualJoystickConfig(
      enabled = true,
      centerX = 0.17f,
      centerY = 0.72f,
      radiusNorm = 0.11f,
    ),
    cameraLook = CameraLookConfig(
      enabled = true,
      anchorX = 0.72f,
      anchorY = 0.44f,
      radiusNorm = 0.16f,
      sensitivity = 1.2f,
      invertY = false,
    ),
    buttons = listOf(
      TouchButtonMapping(
        id = "btn_fire",
        label = "Огонь",
        triggerType = TouchTriggerType.MOUSE_BUTTON,
        triggerCode = MouseButtons.LEFT,
        xNorm = 0.85f,
        yNorm = 0.68f,
        radiusNorm = 0.052f,
      ),
      TouchButtonMapping(
        id = "btn_aim",
        label = "Прицел",
        triggerType = TouchTriggerType.MOUSE_BUTTON,
        triggerCode = MouseButtons.RIGHT,
        xNorm = 0.90f,
        yNorm = 0.46f,
        radiusNorm = 0.044f,
      ),
      TouchButtonMapping(
        id = "btn_jump",
        label = "Прыжок",
        triggerType = TouchTriggerType.KEY,
        triggerCode = KeyEvent.KEYCODE_SPACE,
        xNorm = 0.92f,
        yNorm = 0.79f,
        radiusNorm = 0.044f,
      ),
      TouchButtonMapping(
        id = "btn_reload",
        label = "Перезар.",
        triggerType = TouchTriggerType.KEY,
        triggerCode = KeyEvent.KEYCODE_R,
        xNorm = 0.76f,
        yNorm = 0.82f,
        radiusNorm = 0.042f,
      ),
      TouchButtonMapping(
        id = "btn_interact",
        label = "Действ.",
        triggerType = TouchTriggerType.KEY,
        triggerCode = KeyEvent.KEYCODE_E,
        xNorm = 0.66f,
        yNorm = 0.62f,
        radiusNorm = 0.042f,
      ),
    ),
  )

  fun actionRpgProfile(): TouchMappingProfile = TouchMappingProfile(
    id = ACTION_RPG_PROFILE_ID,
    name = "MOBA / ARPG (WASD + Скиллы)",
    wasdJoystick = VirtualJoystickConfig(
      enabled = true,
      centerX = 0.16f,
      centerY = 0.73f,
      radiusNorm = 0.10f,
    ),
    cameraLook = CameraLookConfig(
      enabled = false,
      anchorX = 0.68f,
      anchorY = 0.45f,
      radiusNorm = 0.14f,
      sensitivity = 1.0f,
      invertY = false,
    ),
    buttons = listOf(
      TouchButtonMapping(
        id = "btn_attack",
        label = "Атака",
        triggerType = TouchTriggerType.KEY,
        triggerCode = KeyEvent.KEYCODE_SPACE,
        xNorm = 0.87f,
        yNorm = 0.77f,
        radiusNorm = 0.052f,
      ),
      TouchButtonMapping(
        id = "btn_skill1",
        label = "Умение 1",
        triggerType = TouchTriggerType.KEY,
        triggerCode = KeyEvent.KEYCODE_1,
        xNorm = 0.74f,
        yNorm = 0.81f,
        radiusNorm = 0.042f,
      ),
      TouchButtonMapping(
        id = "btn_skill2",
        label = "Умение 2",
        triggerType = TouchTriggerType.KEY,
        triggerCode = KeyEvent.KEYCODE_2,
        xNorm = 0.79f,
        yNorm = 0.62f,
        radiusNorm = 0.042f,
      ),
      TouchButtonMapping(
        id = "btn_skill3",
        label = "Умение 3",
        triggerType = TouchTriggerType.KEY,
        triggerCode = KeyEvent.KEYCODE_3,
        xNorm = 0.90f,
        yNorm = 0.52f,
        radiusNorm = 0.042f,
      ),
    ),
  )

  fun triggerLabel(type: TouchTriggerType, code: Int): String = when (type) {
    TouchTriggerType.MOUSE_BUTTON -> when (code) {
      MouseButtons.LEFT -> "ЛКМ"
      MouseButtons.RIGHT -> "ПКМ"
      MouseButtons.BACK -> "Мышь Назад"
      MouseButtons.FORWARD -> "Мышь Вперёд"
      else -> "Мышь #$code"
    }
    TouchTriggerType.KEY -> when (code) {
      KeyEvent.KEYCODE_SPACE -> "Space"
      KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT -> "Shift"
      KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT -> "Ctrl"
      KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT -> "Alt"
      KeyEvent.KEYCODE_TAB -> "Tab"
      KeyEvent.KEYCODE_ENTER -> "Enter"
      KeyEvent.KEYCODE_DEL -> "Backsp"
      KeyEvent.KEYCODE_DPAD_CENTER -> "OK/Пульт"
      else -> KeyEvent.keyCodeToString(code)
        .removePrefix("KEYCODE_")
        .take(10)
    }
  }

  val quickPresetTriggers: List<Pair<TouchTriggerType, Int>> = listOf(
    TouchTriggerType.MOUSE_BUTTON to MouseButtons.LEFT,
    TouchTriggerType.MOUSE_BUTTON to MouseButtons.RIGHT,
    TouchTriggerType.KEY to KeyEvent.KEYCODE_SPACE,
    TouchTriggerType.KEY to KeyEvent.KEYCODE_E,
    TouchTriggerType.KEY to KeyEvent.KEYCODE_F,
    TouchTriggerType.KEY to KeyEvent.KEYCODE_R,
    TouchTriggerType.KEY to KeyEvent.KEYCODE_Q,
    TouchTriggerType.KEY to KeyEvent.KEYCODE_SHIFT_LEFT,
    TouchTriggerType.KEY to KeyEvent.KEYCODE_1,
    TouchTriggerType.KEY to KeyEvent.KEYCODE_2,
    TouchTriggerType.KEY to KeyEvent.KEYCODE_3,
    TouchTriggerType.KEY to KeyEvent.KEYCODE_4,
  )
}
