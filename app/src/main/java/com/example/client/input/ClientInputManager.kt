package com.example.client.input

import android.content.Context
import android.hardware.input.InputManager
import android.os.Build
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import com.example.core.input.MouseButtons
import com.example.core.input.RemoteInputStateTracker
import com.example.core.model.InputDeviceStatus
import com.example.core.model.RemoteHostInputStatus
import com.example.core.network.InputResetDto
import com.example.core.network.InputStateSyncDto
import com.example.core.network.KeyInputDto
import com.example.core.network.MouseButtonInputDto
import com.example.core.network.MouseMoveInputDto
import com.example.core.network.MouseScrollInputDto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Captures physical USB/Bluetooth keyboards and mice (as well as screen cursor/touch input)
 * on CLIENT, maintains synchronized key/button state, coalesces mouse moves for low latency,
 * and dispatches encrypted input commands through ClientSessionController.
 */
class ClientInputManager(context: Context) {

  interface TransportDelegate {
    fun sendMouseMove(dto: MouseMoveInputDto)
    fun sendMouseButton(dto: MouseButtonInputDto)
    fun sendMouseScroll(dto: MouseScrollInputDto)
    fun sendKey(dto: KeyInputDto)
    fun sendStateSync(dto: InputStateSyncDto)
    fun sendInputReset(dto: InputResetDto)
  }

  private val appContext = context.applicationContext
  private val inputManager = appContext.getSystemService(Context.INPUT_SERVICE) as? InputManager
  private val tracker = RemoteInputStateTracker()

  @Volatile
  var transportDelegate: TransportDelegate? = null

  private val _deviceStatus = MutableStateFlow(scanConnectedInputDevices())
  val deviceStatus: StateFlow<InputDeviceStatus> = _deviceStatus.asStateFlow()

  private val _inputForwardingEnabled = MutableStateFlow(true)
  val inputForwardingEnabled: StateFlow<Boolean> = _inputForwardingEnabled.asStateFlow()

  private val _pointerCaptureEnabled = MutableStateFlow(false)
  val pointerCaptureEnabled: StateFlow<Boolean> = _pointerCaptureEnabled.asStateFlow()

  private val _remoteHostStatus = MutableStateFlow(RemoteHostInputStatus())
  val remoteHostStatus: StateFlow<RemoteHostInputStatus> = _remoteHostStatus.asStateFlow()

  private val _heldInputsCount = MutableStateFlow(0)
  val heldInputsCount: StateFlow<Int> = _heldInputsCount.asStateFlow()

  private var lastMouseMoveSentMs: Long = 0L
  private var lastNormX: Float = 0.5f
  private var lastNormY: Float = 0.5f
  private var lastButtonStateMask: Int = 0
  private var deviceListenerRegistered: Boolean = false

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
      resetAll("Передача ввода выключена на CLIENT")
    }
  }

  fun setPointerCaptureEnabled(enabled: Boolean) {
    _pointerCaptureEnabled.value = enabled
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

    val isMouse = event.isFromSource(InputDevice.SOURCE_MOUSE) ||
      (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
        event.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE)) ||
      event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE

    val isRelative = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
      event.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE)

    val normX = (event.x / viewWidth.toFloat()).coerceIn(0f, 1f)
    val normY = (event.y / viewHeight.toFloat()).coerceIn(0f, 1f)

    return when (event.actionMasked) {
      MotionEvent.ACTION_HOVER_MOVE,
      MotionEvent.ACTION_MOVE -> {
        val dx = if (isRelative) event.x else (normX - lastNormX) * viewWidth
        val dy = if (isRelative) event.y else (normY - lastNormY) * viewHeight
        if (!isRelative) {
          lastNormX = normX
          lastNormY = normY
        } else {
          lastNormX = (lastNormX + dx / viewWidth.toFloat()).coerceIn(0f, 1f)
          lastNormY = (lastNormY + dy / viewHeight.toFloat()).coerceIn(0f, 1f)
        }
        throttledSendMouseMove(
          xNorm = lastNormX,
          yNorm = lastNormY,
          dx = dx,
          dy = dy,
          isRelative = isRelative,
        )
        true
      }
      MotionEvent.ACTION_SCROLL -> {
        val scrollY = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
        val scrollX = event.getAxisValue(MotionEvent.AXIS_HSCROLL)
        if (!isRelative) {
          lastNormX = normX
          lastNormY = normY
        }
        transportDelegate?.sendMouseScroll(
          MouseScrollInputDto(
            seq = tracker.nextSequence(),
            scrollX = scrollX,
            scrollY = scrollY,
            xNorm = lastNormX,
            yNorm = lastNormY,
          ),
        )
        true
      }
      MotionEvent.ACTION_BUTTON_PRESS -> {
        val btn = mapAndroidButton(event.actionButton)
        lastButtonStateMask = event.buttonState
        if (!isRelative) {
          lastNormX = normX
          lastNormY = normY
        }
        sendMouseButton(btn, isDown = true, xNorm = lastNormX, yNorm = lastNormY)
        true
      }
      MotionEvent.ACTION_BUTTON_RELEASE -> {
        val btn = mapAndroidButton(event.actionButton)
        lastButtonStateMask = event.buttonState
        if (!isRelative) {
          lastNormX = normX
          lastNormY = normY
        }
        sendMouseButton(btn, isDown = false, xNorm = lastNormX, yNorm = lastNormY)
        true
      }
      MotionEvent.ACTION_DOWN -> {
        val btn = if (isMouse && event.buttonState != 0) {
          diffButtonFromMask(event.buttonState, pressed = true)
        } else {
          MouseButtons.LEFT
        }
        lastButtonStateMask = event.buttonState
        if (!isRelative) {
          lastNormX = normX
          lastNormY = normY
        }
        sendMouseButton(btn, isDown = true, xNorm = lastNormX, yNorm = lastNormY)
        true
      }
      MotionEvent.ACTION_UP,
      MotionEvent.ACTION_CANCEL -> {
        val btn = if (isMouse && lastButtonStateMask != 0) {
          diffButtonFromMask(event.buttonState, pressed = false)
        } else {
          MouseButtons.LEFT
        }
        lastButtonStateMask = event.buttonState
        if (!isRelative) {
          lastNormX = normX
          lastNormY = normY
        }
        sendMouseButton(btn, isDown = false, xNorm = lastNormX, yNorm = lastNormY)
        true
      }
      else -> false
    }
  }

  fun handleKeyEvent(event: KeyEvent): Boolean {
    if (!_inputForwardingEnabled.value) return false
    // Keep Android TV / system Back or Volume controls functional locally unless forwarded explicitly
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

    if (isDown && event.repeatCount == 0 && keyCode in tracker.getPressedKeysSnapshot()) {
      return true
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
    val delta = tracker.resetAll()
    lastButtonStateMask = 0
    refreshHeldCount()
    if (delta.keysToRelease.isNotEmpty() || delta.buttonsToRelease.isNotEmpty()) {
      transportDelegate?.sendInputReset(InputResetDto(reason = reason))
    } else {
      transportDelegate?.sendInputReset(InputResetDto(reason = reason))
    }
  }

  private fun sendMouseButton(button: Int, isDown: Boolean, xNorm: Float, yNorm: Float) {
    if (button == 0) return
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

  private fun throttledSendMouseMove(
    xNorm: Float,
    yNorm: Float,
    dx: Float,
    dy: Float,
    isRelative: Boolean,
  ) {
    val now = android.os.SystemClock.uptimeMillis()
    if (now - lastMouseMoveSentMs < 8L) return // ~120 Hz max cadence
    lastMouseMoveSentMs = now
    transportDelegate?.sendMouseMove(
      MouseMoveInputDto(
        seq = tracker.nextSequence(),
        xNorm = xNorm,
        yNorm = yNorm,
        dx = dx,
        dy = dy,
        isRelative = isRelative,
      ),
    )
  }

  private fun refreshHeldCount() {
    _heldInputsCount.value =
      tracker.getPressedKeysSnapshot().size + tracker.getPressedButtonsSnapshot().size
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
      (bit and MotionEvent.BUTTON_SECONDARY) != 0 -> MouseButtons.RIGHT
      (bit and MotionEvent.BUTTON_TERTIARY) != 0 -> MouseButtons.MIDDLE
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
}
