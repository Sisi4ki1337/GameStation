package com.example.core.input

import com.example.core.network.TouchSlotDto
import kotlin.math.hypot

/**
 * Pure deterministic evaluator mapping physical keyboard/mouse inputs into virtual multi-touch
 * gesture slots according to the active TouchMappingProfile:
 * - WASD directional virtual joystick with normalized 8-way diagonal vector
 * - Key & mouse button bindings for simultaneous touch buttons
 * - Captured mouse relative camera movement on configured camera look zone
 */
class TouchMappingEvaluator {

  data class EvaluationResult(
    val consumed: Boolean,
    val slots: List<TouchSlotDto>,
  )

  private val lock = Any()
  private val heldKeyCodes = linkedSetOf<Int>()
  private val heldMouseButtons = linkedSetOf<Int>()
  private val activeButtonSlotIds = linkedSetOf<String>()
  private var stickActive: Boolean = false
  private var stickNormX: Float = 0f
  private var stickNormY: Float = 0f
  private var cameraActive: Boolean = false
  private var lastCameraAnchorX: Float = 0.72f
  private var lastCameraAnchorY: Float = 0.45f

  fun processKey(
    profile: TouchMappingProfile,
    keyCode: Int,
    isDown: Boolean,
  ): EvaluationResult = synchronized(lock) {
    val joy = profile.wasdJoystick
    val isJoyKey = joy.enabled && (
      keyCode == joy.upKeyCode ||
        keyCode == joy.downKeyCode ||
        keyCode == joy.leftKeyCode ||
        keyCode == joy.rightKeyCode
      )

    val matchedButtons = profile.buttons.filter {
      it.triggerType == TouchTriggerType.KEY && it.triggerCode == keyCode
    }

    if (!isJoyKey && matchedButtons.isEmpty()) {
      return EvaluationResult(consumed = false, slots = emptyList())
    }

    if (isDown) {
      heldKeyCodes.add(keyCode)
    } else {
      heldKeyCodes.remove(keyCode)
    }

    val emitted = mutableListOf<TouchSlotDto>()
    if (isJoyKey) {
      updateJoystickLocked(joy, emitted)
    }
    matchedButtons.forEach { btn ->
      val slotId = buttonSlotId(btn.id)
      val stillHeld = isButtonHeldLocked(btn)
      if (stillHeld && !activeButtonSlotIds.contains(slotId)) {
        activeButtonSlotIds.add(slotId)
        emitted.add(
          TouchSlotDto(
            slotId = slotId,
            phase = PHASE_DOWN,
            xNorm = btn.xNorm.coerceIn(0.02f, 0.98f),
            yNorm = btn.yNorm.coerceIn(0.02f, 0.98f),
          ),
        )
      } else if (!stillHeld && activeButtonSlotIds.remove(slotId)) {
        emitted.add(
          TouchSlotDto(
            slotId = slotId,
            phase = PHASE_UP,
            xNorm = btn.xNorm.coerceIn(0.02f, 0.98f),
            yNorm = btn.yNorm.coerceIn(0.02f, 0.98f),
          ),
        )
      }
    }

    EvaluationResult(consumed = true, slots = emitted)
  }

  fun processMouseButton(
    profile: TouchMappingProfile,
    button: Int,
    isDown: Boolean,
  ): EvaluationResult = synchronized(lock) {
    val matchedButtons = profile.buttons.filter {
      it.triggerType == TouchTriggerType.MOUSE_BUTTON && it.triggerCode == button
    }
    if (matchedButtons.isEmpty()) {
      return EvaluationResult(consumed = false, slots = emptyList())
    }

    if (isDown) {
      heldMouseButtons.add(button)
    } else {
      heldMouseButtons.remove(button)
    }

    val emitted = mutableListOf<TouchSlotDto>()
    matchedButtons.forEach { btn ->
      val slotId = buttonSlotId(btn.id)
      val stillHeld = isButtonHeldLocked(btn)
      if (stillHeld && !activeButtonSlotIds.contains(slotId)) {
        activeButtonSlotIds.add(slotId)
        emitted.add(
          TouchSlotDto(
            slotId = slotId,
            phase = PHASE_DOWN,
            xNorm = btn.xNorm.coerceIn(0.02f, 0.98f),
            yNorm = btn.yNorm.coerceIn(0.02f, 0.98f),
          ),
        )
      } else if (!stillHeld && activeButtonSlotIds.remove(slotId)) {
        emitted.add(
          TouchSlotDto(
            slotId = slotId,
            phase = PHASE_UP,
            xNorm = btn.xNorm.coerceIn(0.02f, 0.98f),
            yNorm = btn.yNorm.coerceIn(0.02f, 0.98f),
          ),
        )
      }
    }
    EvaluationResult(consumed = true, slots = emitted)
  }

  fun processCameraDelta(
    profile: TouchMappingProfile,
    dx: Float,
    dy: Float,
    forceEnabled: Boolean = false,
    overrideSensX: Float? = null,
    overrideSensY: Float? = null,
  ): TouchSlotDto? = synchronized(lock) {
    val cam = profile.cameraLook
    if (!forceEnabled && !cam.enabled) return null
    if (dx == 0f && dy == 0f) return null
    val sensX = (overrideSensX ?: cam.sensitivityX).coerceIn(0.15f, 4.0f)
    val sensY = (overrideSensY ?: cam.sensitivityY).coerceIn(0.15f, 4.0f)
    val scaledDx = dx * sensX
    val scaledDy = (if (cam.invertY) -dy else dy) * sensY
    val anchorX = cam.anchorX.coerceIn(0.1f, 0.95f)
    val anchorY = cam.anchorY.coerceIn(0.1f, 0.90f)
    lastCameraAnchorX = anchorX
    lastCameraAnchorY = anchorY
    val phase = if (!cameraActive) {
      cameraActive = true
      PHASE_DOWN
    } else {
      PHASE_MOVE
    }
    TouchSlotDto(
      slotId = SLOT_CAMERA_LOOK,
      phase = phase,
      xNorm = anchorX,
      yNorm = anchorY,
      dx = scaledDx,
      dy = scaledDy,
      isCamera = true,
    )
  }

  fun releaseCamera(): List<TouchSlotDto> = synchronized(lock) {
    if (!cameraActive) return emptyList()
    cameraActive = false
    listOf(
      TouchSlotDto(
        slotId = SLOT_CAMERA_LOOK,
        phase = PHASE_UP,
        xNorm = lastCameraAnchorX,
        yNorm = lastCameraAnchorY,
        isCamera = true,
      ),
    )
  }

  fun releaseMouseBindings(profile: TouchMappingProfile): List<TouchSlotDto> = synchronized(lock) {
    if (heldMouseButtons.isEmpty() && !cameraActive) return emptyList()
    heldMouseButtons.clear()
    val emitted = mutableListOf<TouchSlotDto>()
    profile.buttons
      .filter { it.triggerType == TouchTriggerType.MOUSE_BUTTON }
      .forEach { btn ->
        val slotId = buttonSlotId(btn.id)
        if (activeButtonSlotIds.remove(slotId)) {
          emitted.add(
            TouchSlotDto(
              slotId = slotId,
              phase = PHASE_UP,
              xNorm = btn.xNorm.coerceIn(0.02f, 0.98f),
              yNorm = btn.yNorm.coerceIn(0.02f, 0.98f),
            ),
          )
        }
      }
    if (cameraActive) {
      cameraActive = false
      emitted.add(
        TouchSlotDto(
          slotId = SLOT_CAMERA_LOOK,
          phase = PHASE_UP,
          xNorm = profile.cameraLook.anchorX,
          yNorm = profile.cameraLook.anchorY,
          isCamera = true,
        ),
      )
    }
    emitted
  }

  fun resetAll(profile: TouchMappingProfile? = null): List<TouchSlotDto> = synchronized(lock) {
    val emitted = mutableListOf<TouchSlotDto>()
    if (stickActive) {
      stickActive = false
      emitted.add(
        TouchSlotDto(
          slotId = SLOT_WASD_STICK,
          phase = PHASE_UP,
          xNorm = stickNormX,
          yNorm = stickNormY,
        ),
      )
    }
    if (cameraActive) {
      cameraActive = false
      emitted.add(
        TouchSlotDto(
          slotId = SLOT_CAMERA_LOOK,
          phase = PHASE_UP,
          xNorm = profile?.cameraLook?.anchorX ?: 0.72f,
          yNorm = profile?.cameraLook?.anchorY ?: 0.45f,
          isCamera = true,
        ),
      )
    }
    activeButtonSlotIds.forEach { slotId ->
      val btn = profile?.buttons?.firstOrNull { buttonSlotId(it.id) == slotId }
      emitted.add(
        TouchSlotDto(
          slotId = slotId,
          phase = PHASE_UP,
          xNorm = btn?.xNorm ?: 0.5f,
          yNorm = btn?.yNorm ?: 0.5f,
        ),
      )
    }
    activeButtonSlotIds.clear()
    heldKeyCodes.clear()
    heldMouseButtons.clear()
    emitted
  }

  fun isStickActive(): Boolean = synchronized(lock) { stickActive }
  fun activeSlotCount(): Int = synchronized(lock) {
    (if (stickActive) 1 else 0) + (if (cameraActive) 1 else 0) + activeButtonSlotIds.size
  }

  private fun isButtonHeldLocked(btn: TouchButtonMapping): Boolean = when (btn.triggerType) {
    TouchTriggerType.KEY -> btn.triggerCode in heldKeyCodes
    TouchTriggerType.MOUSE_BUTTON -> btn.triggerCode in heldMouseButtons
  }

  private fun updateJoystickLocked(
    joy: VirtualJoystickConfig,
    emitted: MutableList<TouchSlotDto>,
  ) {
    var vx = 0f
    var vy = 0f
    if (joy.leftKeyCode in heldKeyCodes) vx -= 1f
    if (joy.rightKeyCode in heldKeyCodes) vx += 1f
    if (joy.upKeyCode in heldKeyCodes) vy -= 1f
    if (joy.downKeyCode in heldKeyCodes) vy += 1f

    if (vx == 0f && vy == 0f) {
      if (stickActive) {
        stickActive = false
        stickNormX = joy.centerX.coerceIn(0.05f, 0.95f)
        stickNormY = joy.centerY.coerceIn(0.05f, 0.95f)
        emitted.add(
          TouchSlotDto(
            slotId = SLOT_WASD_STICK,
            phase = PHASE_UP,
            xNorm = stickNormX,
            yNorm = stickNormY,
          ),
        )
      }
      return
    }

    val mag = hypot(vx, vy)
    val nx = vx / mag
    val ny = vy / mag
    val targetX = (joy.centerX + nx * joy.radiusNorm).coerceIn(0.02f, 0.98f)
    val targetY = (joy.centerY + ny * joy.radiusNorm).coerceIn(0.02f, 0.98f)

    if (!stickActive) {
      stickActive = true
      stickNormX = joy.centerX.coerceIn(0.05f, 0.95f)
      stickNormY = joy.centerY.coerceIn(0.05f, 0.95f)
      emitted.add(
        TouchSlotDto(
          slotId = SLOT_WASD_STICK,
          phase = PHASE_DOWN,
          xNorm = stickNormX,
          yNorm = stickNormY,
        ),
      )
      stickNormX = targetX
      stickNormY = targetY
      emitted.add(
        TouchSlotDto(
          slotId = SLOT_WASD_STICK,
          phase = PHASE_MOVE,
          xNorm = targetX,
          yNorm = targetY,
        ),
      )
    } else if (targetX != stickNormX || targetY != stickNormY) {
      stickNormX = targetX
      stickNormY = targetY
      emitted.add(
        TouchSlotDto(
          slotId = SLOT_WASD_STICK,
          phase = PHASE_MOVE,
          xNorm = targetX,
          yNorm = targetY,
        ),
      )
    }
  }

  companion object {
    const val PHASE_DOWN = "DOWN"
    const val PHASE_MOVE = "MOVE"
    const val PHASE_UP = "UP"
    const val SLOT_WASD_STICK = "wasd_stick"
    const val SLOT_CAMERA_LOOK = "camera_look"

    fun buttonSlotId(buttonId: String): String = "btn_$buttonId"
  }
}
