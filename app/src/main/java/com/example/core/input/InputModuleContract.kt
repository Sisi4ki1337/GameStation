package com.example.core.input

import android.os.Build
import com.example.core.model.AndroidCompatibilityReport
import com.example.core.model.HostAccessibilityStatus
import com.example.core.model.InputDeviceStatus
import com.example.core.model.ModuleReadiness

object MouseButtons {
  const val LEFT = 1
  const val RIGHT = 2
  const val MIDDLE = 4
  const val BACK = 8
  const val FORWARD = 16
}

/**
 * Contract for GameStation remote mouse and keyboard input module.
 * Reports real non-root, non-ADB Android platform status on Android 9 (API 28) through Android 16.
 */
interface InputEngineContract {
  fun inspectReadiness(
    hostStatus: HostAccessibilityStatus? = null,
    clientDevices: InputDeviceStatus? = null,
    isClientConnected: Boolean = false,
  ): ModuleReadiness
}

class AndroidInputCapabilityInspector : InputEngineContract {
  override fun inspectReadiness(
    hostStatus: HostAccessibilityStatus?,
    clientDevices: InputDeviceStatus?,
    isClientConnected: Boolean,
  ): ModuleReadiness {
    val compat = AndroidCompatibilityChecker.inspect()

    val isActive = when {
      hostStatus != null -> hostStatus.isServiceConnected
      clientDevices != null -> isClientConnected && (clientDevices.hasMouse || clientDevices.hasKeyboard)
      else -> false
    }

    val statusText = when {
      hostStatus != null -> when {
        hostStatus.isServiceConnected -> "Активен (${hostStatus.eventsProcessed} соб.)"
        hostStatus.isServiceEnabledInSettings -> "Включён, ожидание службы"
        else -> "Отключён (нужно Accessibility)"
      }
      clientDevices != null -> {
        val parts = buildList {
          if (clientDevices.hasMouse) add("Мышь")
          if (clientDevices.hasKeyboard) add("Клавиатура")
        }
        when {
          !isClientConnected -> if (parts.isEmpty()) "Готов (сенсор/пульт)" else "Готов: ${parts.joinToString("+")}"
          parts.isNotEmpty() -> "Подключено: ${parts.joinToString("+")}"
          else -> "Готов (сенсор/пульт)"
        }
      }
      else -> "Реализован"
    }

    val detail = buildString {
      append("Шифрование WebSocket (AES-256-GCM). ")
      if (hostStatus != null) {
        if (hostStatus.isServiceConnected) {
          append("Жесты и курсор: API ${compat.sdkInt}. ")
          append(
            if (compat.supportsAccessibilityIme) {
              "IME KeyEvents (API 33+) доступны."
            } else {
              "На Android ${compat.androidVersion} ввод текста через AccessibilityNodeInfo."
            },
          )
        } else {
          append("Включите службу GameStation в разделе Специальные возможности для приёма кликов и клавиш без root/ADB.")
        }
      } else {
        append("Захват USB/Bluetooth мыши и клавиатуры (InputManager) + экранный ввод. Без root часть игр на HOST может игнорировать события.")
      }
    }

    return ModuleReadiness(
      id = "input",
      title = "Input (Мышь и клавиатура)",
      statusText = statusText,
      detail = detail,
      isActive = isActive,
      isSupportedOnDevice = compat.supportsGestureDispatch,
    )
  }
}

/**
 * Deterministic key/mouse button state tracker preventing stuck keys on disconnect, focus loss,
 * or dropped packets.
 */
class RemoteInputStateTracker {
  private val lock = Any()
  private val pressedKeys = linkedSetOf<Int>()
  private val pressedButtons = linkedSetOf<Int>()
  private val sessionKeys = mutableMapOf<String, MutableSet<Int>>()
  private val sessionButtons = mutableMapOf<String, MutableSet<Int>>()
  private var nextSeq: Long = 1L

  fun nextSequence(): Long = synchronized(lock) {
    nextSeq++
  }

  fun onKeyChanged(keyCode: Int, isDown: Boolean, sessionId: String = DEFAULT_SESSION): Boolean = synchronized(lock) {
    if (keyCode <= 0) return false
    val perSession = sessionKeys.getOrPut(sessionId) { linkedSetOf() }
    if (isDown) {
      perSession.add(keyCode)
      pressedKeys.add(keyCode)
    } else {
      perSession.remove(keyCode)
      pressedKeys.remove(keyCode)
      true
    }
  }

  fun onMouseButtonChanged(button: Int, isDown: Boolean, sessionId: String = DEFAULT_SESSION): Boolean = synchronized(lock) {
    if (button == 0) return false
    val perSession = sessionButtons.getOrPut(sessionId) { linkedSetOf() }
    if (isDown) {
      perSession.add(button)
      pressedButtons.add(button)
    } else {
      perSession.remove(button)
      pressedButtons.remove(button)
      true
    }
  }

  fun getPressedKeysSnapshot(): List<Int> = synchronized(lock) { pressedKeys.toList() }

  fun getPressedButtonsSnapshot(): List<Int> = synchronized(lock) { pressedButtons.toList() }

  data class ReleaseDelta(
    val keysToRelease: List<Int>,
    val buttonsToRelease: List<Int>,
  )

  fun reconcileWithRemote(
    remotePressedKeys: Set<Int>,
    remotePressedButtons: Set<Int>,
  ): ReleaseDelta = synchronized(lock) {
    val staleKeys = pressedKeys.filterNot { it in remotePressedKeys }
    val staleButtons = pressedButtons.filterNot { it in remotePressedButtons }
    staleKeys.forEach { key ->
      pressedKeys.remove(key)
      sessionKeys.values.forEach { it.remove(key) }
    }
    staleButtons.forEach { btn ->
      pressedButtons.remove(btn)
      sessionButtons.values.forEach { it.remove(btn) }
    }
    ReleaseDelta(keysToRelease = staleKeys, buttonsToRelease = staleButtons)
  }

  fun releaseSession(sessionId: String): ReleaseDelta = synchronized(lock) {
    val keys = sessionKeys.remove(sessionId)?.toList().orEmpty()
    val buttons = sessionButtons.remove(sessionId)?.toList().orEmpty()
    keys.forEach { key ->
      val stillHeldElsewhere = sessionKeys.values.any { key in it }
      if (!stillHeldElsewhere) pressedKeys.remove(key)
    }
    buttons.forEach { btn ->
      val stillHeldElsewhere = sessionButtons.values.any { btn in it }
      if (!stillHeldElsewhere) pressedButtons.remove(btn)
    }
    ReleaseDelta(keysToRelease = keys, buttonsToRelease = buttons)
  }

  fun resetAll(): ReleaseDelta = synchronized(lock) {
    val keys = pressedKeys.toList()
    val buttons = pressedButtons.toList()
    pressedKeys.clear()
    pressedButtons.clear()
    sessionKeys.clear()
    sessionButtons.clear()
    ReleaseDelta(keysToRelease = keys, buttonsToRelease = buttons)
  }

  private companion object {
    const val DEFAULT_SESSION = "__local__"
  }
}

object AndroidCompatibilityChecker {
  fun inspect(): AndroidCompatibilityReport {
    val sdk = Build.VERSION.SDK_INT
    val version = Build.VERSION.RELEASE ?: sdk.toString()
    val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
    val inTargetRange = sdk >= Build.VERSION_CODES.P // Android 9+ primary target (minSdk 24 supported)
    val supportsProjection = sdk >= Build.VERSION_CODES.LOLLIPOP
    val supportsGestures = sdk >= Build.VERSION_CODES.N
    val supportsDragContinue = sdk >= Build.VERSION_CODES.O
    val supportsIme = sdk >= Build.VERSION_CODES.TIRAMISU

    val summary = buildString {
      append("Android $version (API $sdk) • $abi")
      if (!inTargetRange) {
        append(" • ниже целевого Android 9 (API 28)")
      }
      if (!supportsIme) {
        append(" • KeyEvents ограничены без API 33+")
      }
    }

    return AndroidCompatibilityReport(
      sdkInt = sdk,
      androidVersion = version,
      primaryAbi = abi,
      isSupportedRange = inTargetRange,
      supportsMediaProjection = supportsProjection,
      supportsGestureDispatch = supportsGestures,
      supportsDragContinuation = supportsDragContinue,
      supportsAccessibilityIme = supportsIme,
      summary = summary,
    )
  }
}
