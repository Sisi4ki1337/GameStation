package com.example.client.input

import android.content.Context
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import com.example.core.input.MouseButtons
import com.example.core.input.RemoteInputStateTracker
import com.example.core.input.TouchMappingEvaluator
import com.example.core.input.TouchMappingLibrary
import com.example.core.network.InputResetDto
import com.example.core.network.InputStateSyncDto
import com.example.core.network.KeyInputDto
import com.example.core.network.MouseButtonInputDto
import com.example.core.network.MouseMoveInputDto
import com.example.core.network.MouseScrollInputDto
import com.example.core.network.TouchResetDto
import com.example.core.network.TouchSlotsBatchDto
import com.example.core.model.InputDeviceStatus
import com.example.core.model.MouseMode
import com.example.core.model.RemoteHostInputStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Captures physical USB/Bluetooth keyboards and mice (and screen touch/cursor input) on CLIENT:
 * - Toggles Pointer Capture on middle mouse button click (wheel press) WITHOUT forwarding the
 *   middle click into the game or HOST.
 * - Accumulates relative (dx, dy) deltas during capture so 120 Hz throttling never drops motion.
 * - Routes mapped keys/mouse/camera deltas through TouchMappingEvaluator into multi-touch batches.
 * - Releases stuck mouse buttons, keys, and touch slots on capture exit, focus loss, stream stop,
 *   or disconnect.
 */
class ClientInputManager(context: Context) {

  interface TransportDelegate {
    fun sendMouseMove(dto: MouseMoveInputDto)
    fun sendMouseButton(dto: MouseButtonInputDto)
    fun sendMouseScroll(dto: MouseScrollInputDto)
    fun sendKey(dto: KeyInputDto)
    fun sendStateSync(dto: InputStateSyncDto)
    fun sendInputReset(dto: InputResetDto)
    fun sendTouchSlots(dto: TouchSlotsBatchDto) = Unit
    fun sendTouchReset(dto: TouchResetDto) = Unit
  }

  private val appContext = context.applicationContext
  private val inputManager = appContext.getSystemService(Context.INPUT_SERVICE) as? InputManager
  private val tracker = RemoteInputStateTracker()
  private val touchEvaluator = TouchMappingEvaluator()

  @Volatile
  var transportDelegate: TransportDelegate? = null

  @Volatile
  var touchMappingProvider: () -> TouchMappingLibrary = { TouchMappingLibrary() }

  private val _deviceStatus = MutableStateFlow(scanConnectedInputDevices())
  val deviceStatus: StateFlow<InputDeviceStatus> = _deviceStatus.asStateFlow()

  private val _inputForwardingEnabled = MutableStateFlow(true)
  val inputForwardingEnabled: StateFlow<Boolean> = _inputForwardingEnabled.asStateFlow()

  private val _pointerCaptureEnabled = MutableStateFlow(false)
  val pointerCaptureEnabled: StateFlow<Boolean> = _pointerCaptureEnabled.asStateFlow()

  private val _systemPointerCaptureActive = MutableStateFlow(false)
  val systemPointerCaptureActive: StateFlow<Boolean> = _systemPointerCaptureActive.asStateFlow()

  private val _cursorVisible = MutableStateFlow(true)
  val cursorVisible: StateFlow<Boolean> = _cursorVisible.asStateFlow()

  private val _captureRequestEpoch = MutableStateFlow(0)
  val captureRequestEpoch: StateFlow<Int> = _captureRequestEpoch.asStateFlow()

  private val _releaseRequestEpoch = MutableStateFlow(0)
  val releaseRequestEpoch: StateFlow<Int> = _releaseRequestEpoch.asStateFlow()

  private val _pointerCaptureNotice = MutableStateFlow<String?>(null)
  val pointerCaptureNotice: StateFlow<String?> = _pointerCaptureNotice.asStateFlow()

  private val _mouseMode = MutableStateFlow(MouseMode.CURSOR)
  val mouseMode: StateFlow<MouseMode> = _mouseMode.asStateFlow()

  private val _aimSensitivityX = MutableStateFlow(1.2f)
  val aimSensitivityX: StateFlow<Float> = _aimSensitivityX.asStateFlow()

  private val _aimSensitivityY = MutableStateFlow(1.2f)
  val aimSensitivityY: StateFlow<Float> = _aimSensitivityY.asStateFlow()

  private val _remoteHostStatus = MutableStateFlow(RemoteHostInputStatus())
  val remoteHostStatus: StateFlow<RemoteHostInputStatus> = _remoteHostStatus.asStateFlow()

  private val _heldInputsCount = MutableStateFlow(0)
  val heldInputsCount: StateFlow<Int> = _heldInputsCount.asStateFlow()

  private val _activeTouchSlotsCount = MutableStateFlow(0)
  val activeTouchSlotsCount: StateFlow<Int> = _activeTouchSlotsCount.asStateFlow()

  private var lastMouseMoveSentMs: Long = 0L
  private var lastNormX: Float = 0.5f
  private var lastNormY: Float = 0.5f
  private var lastButtonStateMask: Int = 0
  private var pendingRelDx: Float = 0f
  private var pendingRelDy: Float = 0f
  private var hasPendingAbsMove: Boolean = false
  private var pendingAbsXNorm: Float = 0.5f
  private var pendingAbsYNorm: Float = 0.5f
  private var pendingAbsDx: Float = 0f
  private var pendingAbsDy: Float = 0f
  private val absFlushHandler: Handler? by lazy {
    runCatching { Handler(Looper.getMainLooper()) }.getOrNull()
  }
  private val absFlushRunnable = Runnable {
    flushPendingAbsMove()
  }
  private var middleButtonDownForToggle: Boolean = false
  private var hasSystemPointerCapture: Boolean = false
  private var deviceListenerRegistered: Boolean = false
  private var currentClockMs: () -> Long = {
    runCatching { SystemClock.uptimeMillis() }.getOrElse { System.currentTimeMillis() }
  }

  private fun syncCursorVisibilityLocked() {
    val shouldBeVisible = !_pointerCaptureEnabled.value && _mouseMode.value != MouseMode.CROSSHAIR
    _cursorVisible.value = shouldBeVisible
  }

  private fun logInputState(event: String) {
    val activeModeLabel = when {
      _pointerCaptureEnabled.value -> "CAPTURED/${_mouseMode.value.name}"
      else -> _mouseMode.value.name
    }
    runCatching {
      Log.d(
        TAG,
        "event=$event | pointerCaptured=${_pointerCaptureEnabled.value} (sys=$hasSystemPointerCapture) | cursorVisible=${_cursorVisible.value} | activeInputMode=$activeModeLabel | touchInputEnabled=${_inputForwardingEnabled.value}",
      )
    }
  }

  internal fun setClockForTests(clock: () -> Long) {
    currentClockMs = clock
  }

  private val deviceListener = object : InputManager.InputDeviceListener {
    override fun onInputDeviceAdded(deviceId: Int) = refreshDevices()
    override fun onInputDeviceRemoved(deviceId: Int) = refreshDevices()
    override fun onInputDeviceChanged(deviceId: Int) = refreshDevices()
  }

  fun startDeviceMonitoring() {
    val manager = inputManager
    if (!deviceListenerRegistered && manager != null) {
      runCatching {
        manager.registerInputDeviceListener(deviceListener, null)
        deviceListenerRegistered = true
      }
    }
    refreshDevices()
  }

  fun stopDeviceMonitoring() {
    val manager = inputManager
    if (deviceListenerRegistered && manager != null) {
      runCatching { manager.unregisterInputDeviceListener(deviceListener) }
      deviceListenerRegistered = false
    }
  }

  fun refreshDevices() {
    _deviceStatus.value = scanConnectedInputDevices()
  }

  fun setInputForwardingEnabled(enabled: Boolean) {
    _inputForwardingEnabled.value = enabled
    if (!enabled) {
      _mouseMode.value = MouseMode.CURSOR
      emergencyReleasePointerCapture("Передача ввода выключена на CLIENT")
      resetAll("Передача ввода выключена на CLIENT")
    } else {
      syncCursorVisibilityLocked()
      logInputState("setInputForwardingEnabled(true)")
    }
  }

  fun setPointerCaptureEnabled(enabled: Boolean, reason: String? = null) {
    val wasEnabled = _pointerCaptureEnabled.value
    if (wasEnabled == enabled) {
      if (!enabled) {
        // Always force OS release + cursor restoration even if logical flag was already false.
        hasSystemPointerCapture = false
        _systemPointerCaptureActive.value = false
        _releaseRequestEpoch.value += 1
        releaseMouseButtonsAndCamera(reason ?: "Захват мыши снят")
        syncCursorVisibilityLocked()
        logInputState("forceReleasePointerCapture(alreadyFalse)")
      } else {
        // Explicit repeated user tap to capture re-requests capture cleanly
        _captureRequestEpoch.value += 1
        syncCursorVisibilityLocked()
        logInputState("reRequestPointerCapture")
      }
      return
    }

    // Release any held mouse buttons before mode switch so nothing stays stuck
    releaseMouseButtonsAndCamera(
      if (enabled) "Переключение в режим захвата мыши" else (reason ?: "Захват мыши освобождён"),
    )
    pendingRelDx = 0f
    pendingRelDy = 0f
    if (enabled) {
      _pointerCaptureEnabled.value = true
      _captureRequestEpoch.value += 1
    } else {
      _pointerCaptureEnabled.value = false
      hasSystemPointerCapture = false
      _systemPointerCaptureActive.value = false
      _releaseRequestEpoch.value += 1
    }
    syncCursorVisibilityLocked()
    _pointerCaptureNotice.value = reason ?: if (enabled) {
      "Мышь захвачена (СКМ — освободить)"
    } else {
      "Мышь освобождена"
    }
    logInputState(if (enabled) "pointerCaptureEnabled(true)" else "pointerCaptureEnabled(false)")
  }

  fun setMouseMode(mode: MouseMode) {
    val previous = _mouseMode.value
    pendingRelDx = 0f
    pendingRelDy = 0f
    if (previous == mode) {
      if (mode == MouseMode.CURSOR && _pointerCaptureEnabled.value) {
        setPointerCaptureEnabled(false, "Режим «Курсор»: мышь освобождена")
      } else {
        syncCursorVisibilityLocked()
        logInputState("setMouseMode(same=${mode.name})")
      }
      return
    }
    if (previous == MouseMode.CROSSHAIR && mode == MouseMode.CURSOR) {
      val camUps = touchEvaluator.releaseCamera()
      if (camUps.isNotEmpty()) {
        transportDelegate?.sendTouchSlots(
          TouchSlotsBatchDto(
            seq = tracker.nextSequence(),
            slots = camUps,
            hideCursor = false,
          ),
        )
      }
      refreshHeldCount()
    }
    _mouseMode.value = mode
    if (mode == MouseMode.CURSOR) {
      // Returning to normal cursor mode MUST release pointer capture and restore visible system cursor
      if (_pointerCaptureEnabled.value || hasSystemPointerCapture) {
        _pointerCaptureEnabled.value = false
        hasSystemPointerCapture = false
        _systemPointerCaptureActive.value = false
        _releaseRequestEpoch.value += 1
      } else {
        _releaseRequestEpoch.value += 1
      }
      syncCursorVisibilityLocked()
      _pointerCaptureNotice.value = "Режим «Курсор»: свободное движение указателя"
    } else {
      lastNormX = 0.5f
      lastNormY = 0.5f
      syncCursorVisibilityLocked()
      _pointerCaptureNotice.value = "Режим «Прицел»: мышь вращает камеру без границ экрана"
    }
    logInputState("setMouseMode($previous->${mode.name})")
  }

  fun toggleMouseMode(): MouseMode {
    val next = if (_mouseMode.value == MouseMode.CURSOR) MouseMode.CROSSHAIR else MouseMode.CURSOR
    setMouseMode(next)
    return next
  }

  fun setAimSensitivity(sensX: Float, sensY: Float) {
    _aimSensitivityX.value = sensX.coerceIn(0.15f, 4.0f)
    _aimSensitivityY.value = sensY.coerceIn(0.15f, 4.0f)
  }

  fun togglePointerCaptureByMiddleClick(): Boolean {
    val next = !_pointerCaptureEnabled.value
    setPointerCaptureEnabled(
      enabled = next,
      reason = if (next) {
        "Захват мыши включён (колёсико)"
      } else {
        "Захват мыши отключён (колёсико)"
      },
    )
    return next
  }

  fun onSystemPointerCaptureChanged(hasCapture: Boolean) {
    val hadSystem = hasSystemPointerCapture
    hasSystemPointerCapture = hasCapture
    _systemPointerCaptureActive.value = hasCapture
    if (hasCapture) {
      if (_pointerCaptureEnabled.value) {
        _pointerCaptureNotice.value = "Системный захват мыши активен (СКМ — освободить)"
      } else {
        // OS still held capture when user did NOT want it -> force immediate release!
        _releaseRequestEpoch.value += 1
        _pointerCaptureNotice.value = "Освобождение системного захвата мыши…"
      }
    } else if (_pointerCaptureEnabled.value && hadSystem) {
      // OS genuinely held and then revoked capture (e.g. Escape or system gesture)
      setPointerCaptureEnabled(false, "Система освободила захват мыши")
      return
    } else if (_pointerCaptureEnabled.value) {
      _pointerCaptureNotice.value = "Захват мыши ожидает системного подтверждения (СКМ — выход)"
    }
    syncCursorVisibilityLocked()
    logInputState("onSystemPointerCaptureChanged($hasCapture, hadSystem=$hadSystem)")
  }

  fun onWindowFocusLost() {
    if (_pointerCaptureEnabled.value || hasSystemPointerCapture) {
      emergencyReleasePointerCapture("Потеря фокуса окна")
    }
    resetAll("Потеря фокуса окна")
  }

  fun emergencyReleasePointerCapture(reason: String) {
    val hadCapture = _pointerCaptureEnabled.value || hasSystemPointerCapture
    _pointerCaptureEnabled.value = false
    hasSystemPointerCapture = false
    _systemPointerCaptureActive.value = false
    _releaseRequestEpoch.value += 1
    middleButtonDownForToggle = false
    pendingRelDx = 0f
    pendingRelDy = 0f
    releaseMouseButtonsAndCamera(reason)
    syncCursorVisibilityLocked()
    if (hadCapture) {
      _pointerCaptureNotice.value = "Мышь освобождена: $reason"
    }
    logInputState("emergencyReleasePointerCapture($reason)")
  }

  fun updateRemoteHostStatus(status: RemoteHostInputStatus) {
    _remoteHostStatus.value = status
  }

  fun handleMotionEvent(
    event: MotionEvent,
    viewWidth: Int,
    viewHeight: Int,
  ): Boolean {
    if (!_inputForwardingEnabled.value) return false
    if (viewWidth <= 0 || viewHeight <= 0) return false

    val isMouse = isMouseEvent(event)
    val isRelative = isRelativeMouseEvent(event)
    val isCrosshair = _mouseMode.value == MouseMode.CROSSHAIR
    val captureActive = _pointerCaptureEnabled.value || isRelative || isCrosshair

    val normX = (event.x / viewWidth.toFloat()).coerceIn(0f, 1f)
    val normY = (event.y / viewHeight.toFloat()).coerceIn(0f, 1f)

    return when (event.actionMasked) {
      MotionEvent.ACTION_HOVER_MOVE,
      MotionEvent.ACTION_MOVE -> {
        val rawDx: Float
        val rawDy: Float
        if (isRelative) {
          var sumDx = 0f
          var sumDy = 0f
          val historyCount = event.historySize
          for (i in 0 until historyCount) {
            sumDx += event.getHistoricalX(i)
            sumDy += event.getHistoricalY(i)
          }
          sumDx += event.x
          sumDy += event.y
          rawDx = sumDx
          rawDy = sumDy
        } else {
          rawDx = (normX - lastNormX) * viewWidth
          rawDy = (normY - lastNormY) * viewHeight
          if (!isCrosshair) {
            lastNormX = normX
            lastNormY = normY
          }
        }

        if (captureActive) {
          handleCapturedRelativeMove(rawDx, rawDy, viewWidth, viewHeight)
        } else {
          throttledSendCursorMove(
            xNorm = lastNormX,
            yNorm = lastNormY,
            dx = rawDx,
            dy = rawDy,
          )
        }
        true
      }

      MotionEvent.ACTION_SCROLL -> {
        val scrollY = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
        val scrollX = event.getAxisValue(MotionEvent.AXIS_HSCROLL)
        if (!isRelative && !isCrosshair) {
          lastNormX = normX
          lastNormY = normY
        }
        transportDelegate?.sendMouseScroll(
          MouseScrollInputDto(
            seq = tracker.nextSequence(),
            scrollX = scrollX,
            scrollY = scrollY,
            xNorm = if (isCrosshair) 0.5f else lastNormX,
            yNorm = if (isCrosshair) 0.5f else lastNormY,
          ),
        )
        true
      }

      MotionEvent.ACTION_BUTTON_PRESS -> {
        val isMiddle = isMiddleButtonPressEvent(event)
        val btn = if (isMiddle) MouseButtons.MIDDLE else mapAndroidButton(event.actionButton)
        lastButtonStateMask = event.buttonState
        if (!isRelative && !isCrosshair) {
          lastNormX = normX
          lastNormY = normY
        }
        if (isMiddle) {
          consumeMiddleButtonPress()
          return true
        }
        val targetX = if (isCrosshair) 0.5f else lastNormX
        val targetY = if (isCrosshair) 0.5f else lastNormY
        dispatchMouseButton(btn, isDown = true, xNorm = targetX, yNorm = targetY)
        true
      }

      MotionEvent.ACTION_BUTTON_RELEASE -> {
        val isMiddle = event.actionButton == MotionEvent.BUTTON_TERTIARY ||
          (middleButtonDownForToggle && (event.buttonState and MotionEvent.BUTTON_TERTIARY) == 0 &&
            (event.actionButton == 0 || lastButtonStateMask and MotionEvent.BUTTON_TERTIARY != 0))
        val btn = if (isMiddle) MouseButtons.MIDDLE else mapAndroidButton(event.actionButton)
        lastButtonStateMask = event.buttonState
        if (!isRelative && !isCrosshair) {
          lastNormX = normX
          lastNormY = normY
        }
        if ((event.buttonState and MotionEvent.BUTTON_TERTIARY) == 0 || isMiddle) {
          middleButtonDownForToggle = false
        }
        if (isMiddle) {
          return true
        }
        val targetX = if (isCrosshair) 0.5f else lastNormX
        val targetY = if (isCrosshair) 0.5f else lastNormY
        dispatchMouseButton(btn, isDown = false, xNorm = targetX, yNorm = targetY)
        true
      }

      MotionEvent.ACTION_DOWN -> {
        val isMiddle = isMouse && (event.buttonState and MotionEvent.BUTTON_TERTIARY) != 0
        val btn = when {
          isMiddle -> MouseButtons.MIDDLE
          isMouse && event.buttonState != 0 -> diffButtonFromMask(event.buttonState, pressed = true)
          else -> MouseButtons.LEFT
        }
        lastButtonStateMask = event.buttonState
        if (!isRelative && !isCrosshair) {
          lastNormX = normX
          lastNormY = normY
        }
        if (isMiddle) {
          consumeMiddleButtonPress()
          return true
        }
        val targetX = if (isCrosshair) 0.5f else lastNormX
        val targetY = if (isCrosshair) 0.5f else lastNormY
        dispatchMouseButton(btn, isDown = true, xNorm = targetX, yNorm = targetY)
        true
      }

      MotionEvent.ACTION_UP,
      MotionEvent.ACTION_CANCEL -> {
        val middleReleased = middleButtonDownForToggle &&
          (event.buttonState and MotionEvent.BUTTON_TERTIARY) == 0
        val btn = when {
          isMouse && (lastButtonStateMask and MotionEvent.BUTTON_TERTIARY) != 0 &&
            (event.buttonState and MotionEvent.BUTTON_TERTIARY) == 0 -> MouseButtons.MIDDLE
          isMouse && lastButtonStateMask != 0 -> diffButtonFromMask(event.buttonState, pressed = false)
          middleReleased -> MouseButtons.MIDDLE
          else -> MouseButtons.LEFT
        }
        lastButtonStateMask = event.buttonState
        if (!isRelative && !isCrosshair) {
          lastNormX = normX
          lastNormY = normY
        }
        // Always release middle-click latch on UP/CANCEL when BUTTON_TERTIARY is no longer held,
        // even if an intermediate ACTION_MOVE(buttonState=0) cleared lastButtonStateMask on Android 14-16.
        if (middleReleased || btn == MouseButtons.MIDDLE) {
          middleButtonDownForToggle = false
        }
        if (btn == MouseButtons.MIDDLE) {
          return true
        }
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
          releaseMouseButtonsAndCamera("Отмена события мыши/касания")
        } else {
          val targetX = if (isCrosshair) 0.5f else lastNormX
          val targetY = if (isCrosshair) 0.5f else lastNormY
          dispatchMouseButton(btn, isDown = false, xNorm = targetX, yNorm = targetY)
        }
        true
      }

      else -> false
    }
  }

  fun handleKeyEvent(event: KeyEvent): Boolean {
    if (!_inputForwardingEnabled.value) return false
    val keyCode = event.keyCode
    if (keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
      keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
      keyCode == KeyEvent.KEYCODE_VOLUME_MUTE ||
      keyCode == KeyEvent.KEYCODE_POWER
    ) {
      return false
    }

    val isDown = when (event.action) {
      KeyEvent.ACTION_DOWN -> true
      KeyEvent.ACTION_UP -> false
      else -> return false
    }

    // Track key state strictly to prevent stuck keys
    if (isDown && event.repeatCount == 0 && keyCode in tracker.getPressedKeysSnapshot()) {
      return true
    }

    val library = touchMappingProvider()
    if (library.enabled) {
      val mapped = touchEvaluator.processKey(library.activeProfile(), keyCode, isDown)
      if (mapped.consumed) {
        tracker.onKeyChanged(keyCode, isDown)
        refreshHeldCount()
        if (mapped.slots.isNotEmpty()) {
          transportDelegate?.sendTouchSlots(
            TouchSlotsBatchDto(
              seq = tracker.nextSequence(),
              slots = mapped.slots,
              hideCursor = _pointerCaptureEnabled.value || _mouseMode.value == MouseMode.CROSSHAIR,
            ),
          )
        }
        return true
      }
    }

    tracker.onKeyChanged(keyCode, isDown)
    refreshHeldCount()

    transportDelegate?.sendKey(
      KeyInputDto(
        seq = tracker.nextSequence(),
        keyCode = keyCode,
        scanCode = event.scanCode,
        unicodeChar = event.unicodeChar,
        metaState = event.metaState,
        isDown = isDown,
        isRepeat = event.repeatCount > 0,
      ),
    )
    return true
  }

  fun sendStateSyncIfNeeded() {
    val keys = tracker.getPressedKeysSnapshot()
    val buttons = tracker.getPressedButtonsSnapshot()
    if (keys.isNotEmpty() || buttons.isNotEmpty()) {
      transportDelegate?.sendStateSync(
        InputStateSyncDto(
          seq = tracker.nextSequence(),
          pressedKeys = keys,
          pressedButtons = buttons,
        ),
      )
    }
  }

  fun resetAll(reason: String = "Сброс состояний ввода") {
    val hadCapture = _pointerCaptureEnabled.value || hasSystemPointerCapture
    _pointerCaptureEnabled.value = false
    _mouseMode.value = MouseMode.CURSOR
    hasSystemPointerCapture = false
    _systemPointerCaptureActive.value = false
    _releaseRequestEpoch.value += 1
    middleButtonDownForToggle = false
    pendingRelDx = 0f
    pendingRelDy = 0f
    hasPendingAbsMove = false
    runCatching { absFlushHandler?.removeCallbacks(absFlushRunnable) }
    val profile = touchMappingProvider().activeProfile()
    val touchUps = touchEvaluator.resetAll(profile)
    tracker.resetAll()
    lastButtonStateMask = 0
    refreshHeldCount()
    syncCursorVisibilityLocked()
    if (touchUps.isNotEmpty()) {
      transportDelegate?.sendTouchSlots(
        TouchSlotsBatchDto(
          seq = tracker.nextSequence(),
          slots = touchUps,
          hideCursor = false,
        ),
      )
    }
    transportDelegate?.sendTouchReset(TouchResetDto(reason = reason))
    transportDelegate?.sendInputReset(InputResetDto(reason = reason))
    if (hadCapture) {
      _pointerCaptureNotice.value = "Мышь освобождена: $reason"
    }
    logInputState("resetAll($reason)")
  }

  private fun consumeMiddleButtonPress() {
    // Latch prevents duplicate ACTION_BUTTON_PRESS + ACTION_DOWN for the same wheel click
    if (!middleButtonDownForToggle) {
      middleButtonDownForToggle = true
      togglePointerCaptureByMiddleClick()
    }
  }

  private fun handleCapturedRelativeMove(
    dx: Float,
    dy: Float,
    viewWidth: Int,
    viewHeight: Int,
  ) {
    if (dx == 0f && dy == 0f) return
    pendingRelDx += dx
    pendingRelDy += dy

    val now = currentClockMs()
    if (now - lastMouseMoveSentMs < 8L) return
    lastMouseMoveSentMs = now

    val sendDx = pendingRelDx
    val sendDy = pendingRelDy
    pendingRelDx = 0f
    pendingRelDy = 0f

    val library = touchMappingProvider()
    val profile = library.activeProfile()
    val isCrosshair = _mouseMode.value == MouseMode.CROSSHAIR
    if (isCrosshair) {
      // Crosshair mode never moves/clamps the screen cursor; relative deltas drive camera touch directly
      val slot = touchEvaluator.processCameraDelta(
        profile = profile,
        dx = sendDx,
        dy = sendDy,
        forceEnabled = true,
        overrideSensX = _aimSensitivityX.value,
        overrideSensY = _aimSensitivityY.value,
      )
      if (slot != null) {
        refreshHeldCount()
        transportDelegate?.sendTouchSlots(
          TouchSlotsBatchDto(
            seq = tracker.nextSequence(),
            slots = listOf(slot),
            hideCursor = true,
          ),
        )
      }
      return
    }

    if (library.enabled && profile.cameraLook.enabled) {
      val slot = touchEvaluator.processCameraDelta(
        profile = profile,
        dx = sendDx,
        dy = sendDy,
        overrideSensX = _aimSensitivityX.value,
        overrideSensY = _aimSensitivityY.value,
      )
      if (slot != null) {
        refreshHeldCount()
        transportDelegate?.sendTouchSlots(
          TouchSlotsBatchDto(
            seq = tracker.nextSequence(),
            slots = listOf(slot),
            hideCursor = true,
          ),
        )
        return
      }
    }

    lastNormX = (lastNormX + sendDx / viewWidth.toFloat()).coerceIn(0f, 1f)
    lastNormY = (lastNormY + sendDy / viewHeight.toFloat()).coerceIn(0f, 1f)
    transportDelegate?.sendMouseMove(
      MouseMoveInputDto(
        seq = tracker.nextSequence(),
        xNorm = lastNormX,
        yNorm = lastNormY,
        dx = sendDx,
        dy = sendDy,
        isRelative = true,
        pointerCaptureActive = _pointerCaptureEnabled.value,
      ),
    )
  }

  private fun throttledSendCursorMove(
    xNorm: Float,
    yNorm: Float,
    dx: Float,
    dy: Float,
  ) {
    val now = currentClockMs()
    val elapsed = now - lastMouseMoveSentMs
    if (elapsed < 8L) {
      pendingAbsXNorm = xNorm
      pendingAbsYNorm = yNorm
      pendingAbsDx += dx
      pendingAbsDy += dy
      hasPendingAbsMove = true
      val delayMs = (8L - elapsed).coerceIn(1L, 8L)
      runCatching {
        absFlushHandler?.removeCallbacks(absFlushRunnable)
        absFlushHandler?.postDelayed(absFlushRunnable, delayMs)
      }
      return
    }
    runCatching { absFlushHandler?.removeCallbacks(absFlushRunnable) }
    val sendDx = if (hasPendingAbsMove) pendingAbsDx + dx else dx
    val sendDy = if (hasPendingAbsMove) pendingAbsDy + dy else dy
    hasPendingAbsMove = false
    pendingAbsDx = 0f
    pendingAbsDy = 0f
    lastMouseMoveSentMs = now
    transportDelegate?.sendMouseMove(
      MouseMoveInputDto(
        seq = tracker.nextSequence(),
        xNorm = xNorm,
        yNorm = yNorm,
        dx = sendDx,
        dy = sendDy,
        isRelative = false,
        pointerCaptureActive = false,
      ),
    )
  }

  internal fun flushPendingAbsMove() {
    if (!hasPendingAbsMove) return
    val x = pendingAbsXNorm
    val y = pendingAbsYNorm
    val dx = pendingAbsDx
    val dy = pendingAbsDy
    hasPendingAbsMove = false
    pendingAbsDx = 0f
    pendingAbsDy = 0f
    lastMouseMoveSentMs = currentClockMs()
    transportDelegate?.sendMouseMove(
      MouseMoveInputDto(
        seq = tracker.nextSequence(),
        xNorm = x,
        yNorm = y,
        dx = dx,
        dy = dy,
        isRelative = false,
        pointerCaptureActive = false,
      ),
    )
  }

  private fun dispatchMouseButton(button: Int, isDown: Boolean, xNorm: Float, yNorm: Float) {
    if (button == 0 || button == MouseButtons.MIDDLE) return

    val library = touchMappingProvider()
    if (library.enabled) {
      val mapped = touchEvaluator.processMouseButton(library.activeProfile(), button, isDown)
      if (mapped.consumed) {
        tracker.onMouseButtonChanged(button, isDown)
        refreshHeldCount()
        if (mapped.slots.isNotEmpty()) {
          transportDelegate?.sendTouchSlots(
            TouchSlotsBatchDto(
              seq = tracker.nextSequence(),
              slots = mapped.slots,
              hideCursor = _pointerCaptureEnabled.value || _mouseMode.value == MouseMode.CROSSHAIR,
            ),
          )
        }
        return
      }
    }

    sendRawMouseButton(button, isDown, xNorm, yNorm)
  }

  private fun sendRawMouseButton(button: Int, isDown: Boolean, xNorm: Float, yNorm: Float) {
    tracker.onMouseButtonChanged(button, isDown)
    refreshHeldCount()
    transportDelegate?.sendMouseButton(
      MouseButtonInputDto(
        seq = tracker.nextSequence(),
        button = button,
        isDown = isDown,
        xNorm = xNorm,
        yNorm = yNorm,
      ),
    )
  }

  private fun releaseMouseButtonsAndCamera(reason: String) {
    val heldButtons = tracker.getPressedButtonsSnapshot()
    val library = touchMappingProvider()
    val touchUps = touchEvaluator.releaseMouseBindings(library.activeProfile())
    if (touchUps.isNotEmpty()) {
      transportDelegate?.sendTouchSlots(
        TouchSlotsBatchDto(
          seq = tracker.nextSequence(),
          slots = touchUps,
          hideCursor = _mouseMode.value == MouseMode.CROSSHAIR,
        ),
      )
    }
    heldButtons.forEach { btn ->
      if (btn != MouseButtons.MIDDLE) {
        sendRawMouseButton(btn, isDown = false, xNorm = lastNormX, yNorm = lastNormY)
      }
    }
    lastButtonStateMask = 0
    refreshHeldCount()
    if (touchUps.isNotEmpty() || heldButtons.isNotEmpty()) {
      _pointerCaptureNotice.value = reason
    }
  }

  private fun refreshHeldCount() {
    _heldInputsCount.value =
      tracker.getPressedKeysSnapshot().size + tracker.getPressedButtonsSnapshot().size
    _activeTouchSlotsCount.value = touchEvaluator.activeSlotCount()
  }

  private fun isMouseEvent(event: MotionEvent): Boolean {
    return event.isFromSource(InputDevice.SOURCE_MOUSE) ||
      isRelativeMouseEvent(event) ||
      (event.pointerCount > 0 && event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE)
  }

  private fun isRelativeMouseEvent(event: MotionEvent): Boolean {
    return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
      event.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE)
  }

  private fun isMiddleButtonPressEvent(event: MotionEvent): Boolean {
    return event.actionButton == MotionEvent.BUTTON_TERTIARY ||
      (event.actionButton == 0 && (event.buttonState and MotionEvent.BUTTON_TERTIARY) != 0)
  }

  private fun mapAndroidButton(actionButton: Int): Int = when (actionButton) {
    MotionEvent.BUTTON_PRIMARY -> MouseButtons.LEFT
    MotionEvent.BUTTON_SECONDARY -> MouseButtons.RIGHT
    MotionEvent.BUTTON_TERTIARY -> MouseButtons.MIDDLE
    MotionEvent.BUTTON_BACK -> MouseButtons.BACK
    MotionEvent.BUTTON_FORWARD -> MouseButtons.FORWARD
    else -> MouseButtons.LEFT
  }

  private fun diffButtonFromMask(newMask: Int, pressed: Boolean): Int {
    val changed = newMask xor lastButtonStateMask
    val bit = if (pressed) (changed and newMask) else (changed and lastButtonStateMask)
    return when {
      (bit and MotionEvent.BUTTON_TERTIARY) != 0 -> MouseButtons.MIDDLE
      (bit and MotionEvent.BUTTON_SECONDARY) != 0 -> MouseButtons.RIGHT
      (bit and MotionEvent.BUTTON_BACK) != 0 -> MouseButtons.BACK
      (bit and MotionEvent.BUTTON_FORWARD) != 0 -> MouseButtons.FORWARD
      else -> MouseButtons.LEFT
    }
  }

  private fun scanConnectedInputDevices(): InputDeviceStatus {
    val deviceIds = runCatching { InputDevice.getDeviceIds() }.getOrDefault(intArrayOf())
    val mice = mutableListOf<String>()
    val keyboards = mutableListOf<String>()
    var hasRemoteDpad = false

    for (id in deviceIds) {
      val dev = InputDevice.getDevice(id) ?: continue
      if (dev.isVirtual) continue
      val sources = dev.sources
      val isMouse = (sources and InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE ||
        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
          (sources and InputDevice.SOURCE_MOUSE_RELATIVE) == InputDevice.SOURCE_MOUSE_RELATIVE)
      val isKeyboard = (sources and InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD &&
        dev.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC
      val isDpad = (sources and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD ||
        ((sources and InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD &&
          dev.keyboardType == InputDevice.KEYBOARD_TYPE_NON_ALPHABETIC)

      if (isMouse) mice.add(dev.name ?: "USB/BT Mouse")
      if (isKeyboard) keyboards.add(dev.name ?: "USB/BT Keyboard")
      if (isDpad) hasRemoteDpad = true
    }

    return InputDeviceStatus(
      hasMouse = mice.isNotEmpty(),
      hasKeyboard = keyboards.isNotEmpty(),
      hasTvRemoteDpad = hasRemoteDpad,
      mouseNames = mice.distinct(),
      keyboardNames = keyboards.distinct(),
    )
  }

  companion object {
    private const val TAG = "GameStationInput"
  }
}
