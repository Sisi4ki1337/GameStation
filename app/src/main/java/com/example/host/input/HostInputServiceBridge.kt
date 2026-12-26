package com.example.host.input

import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import com.example.core.input.RemoteInputStateTracker
import com.example.core.model.HostAccessibilityStatus
import com.example.core.network.InputStateSyncDto
import com.example.core.network.KeyInputDto
import com.example.core.network.MouseButtonInputDto
import com.example.core.network.MouseMoveInputDto
import com.example.core.network.MouseScrollInputDto
import com.example.core.network.TouchSlotsBatchDto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference

/**
 * Thread-safe bridge between the encrypted WebSocket server and the user-enabled
 * GameStationInputAccessibilityService. Tracks active keys/buttons/touch slots per client session
 * and ensures clean release on client disconnect or stream stop.
 */
object HostInputServiceBridge {

  private val tracker = RemoteInputStateTracker()

  private val _status = MutableStateFlow(
    HostAccessibilityStatus(
      supportsDragContinueApi26 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O,
      supportsImeKeyEventsApi33 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
      maxGestureStrokes = runCatching { GestureDescription.getMaxStrokeCount() }.getOrDefault(0),
    ),
  )
  val status: StateFlow<HostAccessibilityStatus> = _status.asStateFlow()

  @Volatile
  private var serviceRef: WeakReference<GameStationInputAccessibilityService>? = null

  @Volatile
  private var lastMoveTelemetryMs: Long = 0L
  private const val MOVE_TELEMETRY_INTERVAL_MS = 120L

  fun attachService(service: GameStationInputAccessibilityService) {
    serviceRef = WeakReference(service)
    _status.value = _status.value.copy(
      isServiceConnected = true,
      isServiceEnabledInSettings = true,
      supportsDragContinueApi26 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O,
      supportsImeKeyEventsApi33 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
      maxGestureStrokes = runCatching { GestureDescription.getMaxStrokeCount() }.getOrDefault(0),
      lastEventSummary = "AccessibilityService подключён и готов к удалённому вводу",
      lastLimitationNotice = null,
    )
  }

  fun detachService(service: GameStationInputAccessibilityService) {
    if (serviceRef?.get() === service) {
      serviceRef = null
    }
    resetAll("AccessibilityService отключён")
    _status.value = _status.value.copy(
      isServiceConnected = false,
      activeTouchSlotsCount = 0,
      lastEventSummary = "AccessibilityService отключён",
    )
  }

  fun refreshSystemStatus(context: Context) {
    val enabledInSettings = isAccessibilityServiceEnabled(context)
    val attached = serviceRef?.get() != null
    _status.value = _status.value.copy(
      isServiceEnabledInSettings = enabledInSettings,
      isServiceConnected = attached,
      supportsDragContinueApi26 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O,
      supportsImeKeyEventsApi33 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
      maxGestureStrokes = runCatching { GestureDescription.getMaxStrokeCount() }.getOrDefault(0),
    )
  }

  fun onMouseMove(sessionId: String, dto: MouseMoveInputDto) {
    val service = serviceRef?.get()
    if (service == null) {
      recordUnavailable("Движение мыши не выполнено: включите AccessibilityService на HOST")
      return
    }
    val (cx, cy) = service.handleMouseMove(dto)
    val now = System.currentTimeMillis()
    if (now - lastMoveTelemetryMs < MOVE_TELEMETRY_INTERVAL_MS) return
    lastMoveTelemetryMs = now
    val summary = if (dto.pointerCaptureActive) {
      "Обзор (захват мыши): dx=${dto.dx.toInt()}, dy=${dto.dy.toInt()}"
    } else {
      "Курсор: ${(cx * 100).toInt()}%, ${(cy * 100).toInt()}%"
    }
    updateTelemetry(
      cursorX = cx,
      cursorY = cy,
      summary = summary,
      limitation = null,
    )
  }

  fun onMouseButton(sessionId: String, dto: MouseButtonInputDto) {
    tracker.onMouseButtonChanged(dto.button, dto.isDown, sessionId)
    val service = serviceRef?.get()
    if (service == null) {
      recordUnavailable("Клик мыши не выполнен: включите AccessibilityService на HOST")
      return
    }
    val result = service.handleMouseButton(dto)
    updateTelemetry(
      cursorX = result.cursorXNorm,
      cursorY = result.cursorYNorm,
      summary = result.summary,
      limitation = result.limitationNotice,
    )
  }

  fun onMouseScroll(sessionId: String, dto: MouseScrollInputDto) {
    val service = serviceRef?.get()
    if (service == null) {
      recordUnavailable("Прокрутка не выполнена: включите AccessibilityService на HOST")
      return
    }
    val result = service.handleMouseScroll(dto)
    updateTelemetry(
      cursorX = result.cursorXNorm,
      cursorY = result.cursorYNorm,
      summary = result.summary,
      limitation = result.limitationNotice,
    )
  }

  fun onKeyInput(sessionId: String, dto: KeyInputDto) {
    tracker.onKeyChanged(dto.keyCode, dto.isDown, sessionId)
    val service = serviceRef?.get()
    if (service == null) {
      recordUnavailable("Клавиша #${dto.keyCode} не выполнена: включите AccessibilityService на HOST")
      return
    }
    val result = service.handleKeyInput(dto)
    updateTelemetry(
      summary = result.summary,
      limitation = result.limitationNotice,
    )
  }

  fun onTouchSlotsBatch(sessionId: String, dto: TouchSlotsBatchDto) {
    val service = serviceRef?.get()
    if (service == null) {
      recordUnavailable("Touch Mapping не выполнен: включите AccessibilityService на HOST")
      return
    }
    val result = service.handleTouchSlotsBatch(dto)
    val prev = _status.value
    _status.value = prev.copy(
      activeTouchSlotsCount = result.activeSlotsCount,
      eventsProcessed = prev.eventsProcessed + dto.slots.size.toLong(),
      lastEventSummary = result.summary,
      lastLimitationNotice = result.limitationNotice ?: prev.lastLimitationNotice,
    )
  }

  fun onTouchReset(sessionId: String, reason: String) {
    serviceRef?.get()?.resetTouchSlots(hideCursor = false)
    _status.value = _status.value.copy(
      activeTouchSlotsCount = 0,
      lastEventSummary = reason,
    )
  }

  fun onInputSync(sessionId: String, dto: InputStateSyncDto) {
    val delta = tracker.reconcileWithRemote(
      remotePressedKeys = dto.pressedKeys.toSet(),
      remotePressedButtons = dto.pressedButtons.toSet(),
    )
    releaseStaleDelta(delta)
  }

  fun onClientDisconnected(sessionId: String) {
    val delta = tracker.releaseSession(sessionId)
    releaseStaleDelta(delta)
    if (tracker.getPressedKeysSnapshot().isEmpty() && tracker.getPressedButtonsSnapshot().isEmpty()) {
      serviceRef?.get()?.resetOngoingGestures(hideCursor = true)
      _status.value = _status.value.copy(activeTouchSlotsCount = 0)
    }
  }

  fun resetAll(reason: String) {
    val delta = tracker.resetAll()
    releaseStaleDelta(delta)
    serviceRef?.get()?.resetOngoingGestures(hideCursor = true)
    _status.value = _status.value.copy(
      heldKeysCount = 0,
      heldButtonsCount = 0,
      activeTouchSlotsCount = 0,
      lastEventSummary = reason,
    )
  }

  private fun releaseStaleDelta(delta: RemoteInputStateTracker.ReleaseDelta) {
    val service = serviceRef?.get()
    if (service != null) {
      delta.buttonsToRelease.forEach { button ->
        service.handleMouseButton(
          MouseButtonInputDto(
            seq = 0L,
            button = button,
            isDown = false,
            xNorm = _status.value.cursorXNorm,
            yNorm = _status.value.cursorYNorm,
          ),
        )
      }
      delta.keysToRelease.forEach { keyCode ->
        service.handleKeyInput(
          KeyInputDto(
            seq = 0L,
            keyCode = keyCode,
            isDown = false,
          ),
        )
      }
    }
    _status.value = _status.value.copy(
      heldKeysCount = tracker.getPressedKeysSnapshot().size,
      heldButtonsCount = tracker.getPressedButtonsSnapshot().size,
    )
  }

  private fun recordUnavailable(message: String) {
    _status.value = _status.value.copy(
      heldKeysCount = tracker.getPressedKeysSnapshot().size,
      heldButtonsCount = tracker.getPressedButtonsSnapshot().size,
      lastLimitationNotice = message,
    )
  }

  private fun updateTelemetry(
    cursorX: Float = _status.value.cursorXNorm,
    cursorY: Float = _status.value.cursorYNorm,
    summary: String,
    limitation: String?,
  ) {
    val prev = _status.value
    _status.value = prev.copy(
      cursorXNorm = cursorX,
      cursorYNorm = cursorY,
      heldKeysCount = tracker.getPressedKeysSnapshot().size,
      heldButtonsCount = tracker.getPressedButtonsSnapshot().size,
      eventsProcessed = prev.eventsProcessed + 1L,
      lastEventSummary = summary,
      lastLimitationNotice = limitation ?: prev.lastLimitationNotice,
    )
  }

  fun isAccessibilityServiceEnabled(context: Context): Boolean {
    val expected = ComponentName(context, GameStationInputAccessibilityService::class.java)
    val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
    val enabledFromManager = am
      ?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
      ?.any { info ->
        val svcInfo = info.resolveInfo?.serviceInfo
        svcInfo != null &&
          svcInfo.packageName == expected.packageName &&
          svcInfo.name == expected.className
      } == true
    if (enabledFromManager) return true

    val enabledSetting = runCatching {
      Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
      )
    }.getOrNull().orEmpty()

    return enabledSetting.split(':').any { entry ->
      val cn = ComponentName.unflattenFromString(entry.trim())
      cn == expected
    }
  }
}
