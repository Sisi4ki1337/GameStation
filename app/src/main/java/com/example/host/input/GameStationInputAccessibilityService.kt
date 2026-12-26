package com.example.host.input

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.InputMethod
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.annotation.RequiresApi
import com.example.core.input.MouseButtons
import com.example.core.input.TouchMappingEvaluator
import com.example.core.network.KeyInputDto
import com.example.core.network.MouseButtonInputDto
import com.example.core.network.MouseMoveInputDto
import com.example.core.network.MouseScrollInputDto
import com.example.core.network.TouchSlotDto
import com.example.core.network.TouchSlotsBatchDto

/**
 * User-enabled AccessibilityService on HOST for non-root, non-ADB remote mouse, keyboard,
 * and best-effort Touch Mapping input.
 * - Hides the virtual cursor overlay automatically while client Pointer Capture is active.
 * - Combines active touch slots into one GestureDescription batch (API 26+ continueStroke) up
 *   to GestureDescription.getMaxStrokeCount(), honestly noting Android non-root limits.
 * - Uses AccessibilityService.InputMethod (API 33+) with AccessibilityNodeInfo fallback on API 24-32.
 */
@SuppressLint("AccessibilityPolicy")
class GameStationInputAccessibilityService : AccessibilityService() {

  data class DispatchOutcome(
    val cursorXNorm: Float,
    val cursorYNorm: Float,
    val summary: String,
    val limitationNotice: String? = null,
  )

  data class TouchBatchOutcome(
    val activeSlotsCount: Int,
    val summary: String,
    val limitationNotice: String? = null,
  )

  private data class ActiveTouchSlot(
    val slotId: String,
    var prevX: Float,
    var prevY: Float,
    var targetX: Float,
    var targetY: Float,
    val isCamera: Boolean,
    val anchorX: Float,
    val anchorY: Float,
    var releasePending: Boolean = false,
    var needsReCenter: Boolean = false,
    var stroke: GestureDescription.StrokeDescription? = null,
  )

  private val mainHandler = Handler(Looper.getMainLooper())
  private var windowManager: WindowManager? = null
  private var cursorOverlay: CursorPointerView? = null
  private var cursorParams: WindowManager.LayoutParams? = null
  private var imeHelper: GameStationInputMethod? = null

  @Volatile
  private var cursorXNorm: Float = 0.5f

  @Volatile
  private var cursorYNorm: Float = 0.5f

  @Volatile
  private var isLeftDragging: Boolean = false
  private var activeStroke: GestureDescription.StrokeDescription? = null
  private var lastDragX: Float = 0f
  private var lastDragY: Float = 0f
  private var lastDragUpdateMs: Long = 0L

  private val activeTouchSlots = linkedMapOf<String, ActiveTouchSlot>()
  private var touchFlushScheduled = false
  private val touchFlushRunnable = Runnable {
    touchFlushScheduled = false
    flushTouchSlotsFrame()
  }

  private val hideCursorRunnable = Runnable {
    cursorOverlay?.visibility = View.GONE
  }
  private var pendingCursorX: Int = 0
  private var pendingCursorY: Int = 0
  private var lastAppliedCursorX: Int = Int.MIN_VALUE
  private var lastAppliedCursorY: Int = Int.MIN_VALUE
  private var cursorUpdateScheduled: Boolean = false
  private var lastCursorHideResetMs: Long = 0L
  private val cursorUpdateRunnable = Runnable {
    cursorUpdateScheduled = false
    applyCursorOverlayLayoutNow(pendingCursorX, pendingCursorY)
  }

  override fun onServiceConnected() {
    super.onServiceConnected()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      serviceInfo = serviceInfo?.apply {
        flags = flags or AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR
      }
    }
    windowManager = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    mainHandler.post { ensureCursorOverlay() }
    HostInputServiceBridge.attachService(this)
  }

  override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

  override fun onInterrupt() = Unit

  @RequiresApi(Build.VERSION_CODES.TIRAMISU)
  override fun onCreateInputMethod(): InputMethod {
    return GameStationInputMethod(this).also { imeHelper = it }
  }

  override fun onDestroy() {
    HostInputServiceBridge.detachService(this)
    mainHandler.removeCallbacks(touchFlushRunnable)
    mainHandler.removeCallbacks(cursorUpdateRunnable)
    cursorUpdateScheduled = false
    mainHandler.post { removeCursorOverlay() }
    imeHelper = null
    super.onDestroy()
  }

  fun handleMouseMove(dto: MouseMoveInputDto): Pair<Float, Float> {
    val (screenW, screenH) = screenDimensionsPx()
    if (dto.isRelative) {
      cursorXNorm = (cursorXNorm + dto.dx / screenW.toFloat()).coerceIn(0f, 1f)
      cursorYNorm = (cursorYNorm + dto.dy / screenH.toFloat()).coerceIn(0f, 1f)
    } else {
      cursorXNorm = dto.xNorm.coerceIn(0f, 1f)
      cursorYNorm = dto.yNorm.coerceIn(0f, 1f)
    }
    val px = (cursorXNorm * (screenW - 1)).coerceIn(0f, (screenW - 1).toFloat())
    val py = (cursorYNorm * (screenH - 1)).coerceIn(0f, (screenH - 1).toFloat())

    mainHandler.post {
      if (dto.pointerCaptureActive) {
        hideCursorOverlayNow()
      } else {
        updateCursorOverlayPosition(px, py)
      }
      if (isLeftDragging && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val now = SystemClock.uptimeMillis()
        if (now - lastDragUpdateMs >= 28L) {
          continueDragStroke(px, py)
          lastDragUpdateMs = now
        }
      }
    }
    return cursorXNorm to cursorYNorm
  }

  fun handleMouseButton(dto: MouseButtonInputDto): DispatchOutcome {
    if (dto.xNorm in 0f..1f && dto.yNorm in 0f..1f) {
      cursorXNorm = dto.xNorm.coerceIn(0f, 1f)
      cursorYNorm = dto.yNorm.coerceIn(0f, 1f)
    }
    val (screenW, screenH) = screenDimensionsPx()
    val px = (cursorXNorm * (screenW - 1)).coerceIn(0f, (screenW - 1).toFloat())
    val py = (cursorYNorm * (screenH - 1)).coerceIn(0f, (screenH - 1).toFloat())

    mainHandler.post { updateCursorOverlayPosition(px, py) }

    return when (dto.button) {
      MouseButtons.LEFT -> {
        if (dto.isDown) {
          isLeftDragging = true
          lastDragX = px
          lastDragY = py
          lastDragUpdateMs = SystemClock.uptimeMillis()
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            mainHandler.post { startDragStroke(px, py) }
          }
          DispatchOutcome(cursorXNorm, cursorYNorm, "ЛКМ нажата")
        } else {
          val wasDragging = isLeftDragging
          isLeftDragging = false
          mainHandler.post {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activeStroke != null) {
              finishDragStroke(px, py)
            } else if (wasDragging) {
              dispatchTapGesture(px, py)
            }
          }
          DispatchOutcome(cursorXNorm, cursorYNorm, "ЛКМ клик/отпускание")
        }
      }
      MouseButtons.RIGHT -> {
        if (!dto.isDown) {
          performGlobalAction(GLOBAL_ACTION_BACK)
          DispatchOutcome(cursorXNorm, cursorYNorm, "ПКМ → Назад (Back)")
        } else {
          DispatchOutcome(cursorXNorm, cursorYNorm, "ПКМ нажата")
        }
      }
      MouseButtons.MIDDLE -> {
        // Middle click is reserved on CLIENT to toggle Pointer Capture; ignore safely on HOST
        DispatchOutcome(cursorXNorm, cursorYNorm, "СКМ зарезервирована под захват мыши")
      }
      MouseButtons.BACK -> {
        if (!dto.isDown) performGlobalAction(GLOBAL_ACTION_BACK)
        DispatchOutcome(cursorXNorm, cursorYNorm, "Кнопка Назад")
      }
      MouseButtons.FORWARD -> {
        if (!dto.isDown) performGlobalAction(GLOBAL_ACTION_RECENTS)
        DispatchOutcome(cursorXNorm, cursorYNorm, "Кнопка Обзор")
      }
      else -> DispatchOutcome(cursorXNorm, cursorYNorm, "Кнопка мыши ${dto.button}")
    }
  }

  fun handleMouseScroll(dto: MouseScrollInputDto): DispatchOutcome {
    val (screenW, screenH) = screenDimensionsPx()
    val cx = (cursorXNorm * (screenW - 1)).coerceIn(20f, (screenW - 20).toFloat())
    val cy = (cursorYNorm * (screenH - 1)).coerceIn(20f, (screenH - 20).toFloat())
    val dx = (dto.scrollX * 140f).coerceIn(-360f, 360f)
    val dy = (dto.scrollY * 180f).coerceIn(-420f, 420f)
    if (dx == 0f && dy == 0f) {
      return DispatchOutcome(cursorXNorm, cursorYNorm, "Прокрутка: 0")
    }
    val endX = (cx + dx).coerceIn(10f, (screenW - 10).toFloat())
    val endY = (cy + dy).coerceIn(10f, (screenH - 10).toFloat())
    mainHandler.post {
      updateCursorOverlayPosition(cx, cy)
      val path = Path().apply {
        moveTo(cx, cy)
        lineTo(endX, endY)
      }
      val gesture = GestureDescription.Builder()
        .addStroke(GestureDescription.StrokeDescription(path, 0L, 90L))
        .build()
      dispatchGesture(gesture, null, mainHandler)
    }
    return DispatchOutcome(cursorXNorm, cursorYNorm, "Прокрутка колеса (${dy.toInt()} px)")
  }

  fun handleKeyInput(dto: KeyInputDto): DispatchOutcome {
    if (dto.isDown && !dto.isRepeat) {
      when (dto.keyCode) {
        KeyEvent.KEYCODE_HOME -> {
          performGlobalAction(GLOBAL_ACTION_HOME)
          return DispatchOutcome(cursorXNorm, cursorYNorm, "Клавиша Home")
        }
        KeyEvent.KEYCODE_APP_SWITCH -> {
          performGlobalAction(GLOBAL_ACTION_RECENTS)
          return DispatchOutcome(cursorXNorm, cursorYNorm, "Клавиша Обзор")
        }
      }
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      val ic = runCatching { (imeHelper ?: inputMethod)?.currentInputConnection }.getOrNull()
      if (ic != null) {
        val now = SystemClock.uptimeMillis()
        val action = if (dto.isDown) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP
        val event = KeyEvent(
          now,
          now,
          action,
          dto.keyCode,
          if (dto.isRepeat) 1 else 0,
          dto.metaState,
          KeyCharacterMap.VIRTUAL_KEYBOARD,
          dto.scanCode,
        )
        runCatching { ic.sendKeyEvent(event) }
        return DispatchOutcome(
          cursorXNorm,
          cursorYNorm,
          "IME KeyEvent #${dto.keyCode} (${if (dto.isDown) "DOWN" else "UP"})",
        )
      }
    }

    if (!dto.isDown) {
      return DispatchOutcome(cursorXNorm, cursorYNorm, "Клавиша #${dto.keyCode} отпущена")
    }

    if (dto.keyCode == KeyEvent.KEYCODE_ESCAPE || dto.keyCode == KeyEvent.KEYCODE_BACK) {
      performGlobalAction(GLOBAL_ACTION_BACK)
      return DispatchOutcome(cursorXNorm, cursorYNorm, "Клавиша Esc/Back → Назад")
    }

    val root = runCatching { rootInActiveWindow }.getOrNull()
    val focusedInput = root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
    if (focusedInput != null) {
      val handled = applyNodeKeyFallback(focusedInput, dto)
      if (handled) {
        return DispatchOutcome(cursorXNorm, cursorYNorm, "Accessibility-ввод #${dto.keyCode}")
      }
    }

    if (dto.keyCode == KeyEvent.KEYCODE_ENTER || dto.keyCode == KeyEvent.KEYCODE_DPAD_CENTER) {
      val focusedNode = root?.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY) ?: focusedInput
      if (focusedNode != null && focusedNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
        return DispatchOutcome(cursorXNorm, cursorYNorm, "Enter → Нажатие элемента")
      }
    }

    return DispatchOutcome(
      cursorXNorm = cursorXNorm,
      cursorYNorm = cursorYNorm,
      summary = "Клавиша #${dto.keyCode} не принята окном",
      limitationNotice = "Стороннее приложение/игра без текстового фокуса может игнорировать клавиши без root/ADB (ограничение ОС Android).",
    )
  }

  fun handleTouchSlotsBatch(dto: TouchSlotsBatchDto): TouchBatchOutcome {
    if (dto.hideCursor) {
      mainHandler.post { hideCursorOverlayNow() }
    }
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
      // Android 7.0-7.1 lacks StrokeDescription.continueStroke()
      mainHandler.post {
        val (w, h) = screenDimensionsPx()
        dto.slots.filter { it.phase == TouchMappingEvaluator.PHASE_DOWN }.forEach { slot ->
          dispatchTapGesture(
            (slot.xNorm * (w - 1)).coerceIn(2f, (w - 2).toFloat()),
            (slot.yNorm * (h - 1)).coerceIn(2f, (h - 2).toFloat()),
          )
        }
      }
      return TouchBatchOutcome(
        activeSlotsCount = 0,
        summary = "Touch Mapping (API 24-25: только одиночные нажатия)",
        limitationNotice = "На Android 7.0–7.1 удержание и одновременный мультитач недоступны без API 26+ continueStroke().",
      )
    }

    mainHandler.post {
      applyIncomingTouchSlots(dto.slots)
      scheduleTouchFlush()
    }

    val liveCount = synchronized(activeTouchSlots) {
      activeTouchSlots.values.count { !it.releasePending }
    }
    return TouchBatchOutcome(
      activeSlotsCount = liveCount,
      summary = "Touch Mapping: ${dto.slots.size} соб. • слотов: $liveCount",
      limitationNotice = "AccessibilityService выполняет мультитач пакетами жестов (best-effort): часть игр может кратковременно прерывать удержание при смене числа пальцев.",
    )
  }

  fun resetTouchSlots(hideCursor: Boolean) {
    mainHandler.post {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activeTouchSlots.isNotEmpty()) {
        val snapshot = synchronized(activeTouchSlots) {
          activeTouchSlots.values.forEach { it.releasePending = true }
          activeTouchSlots.values.toList()
        }
        if (snapshot.isNotEmpty()) {
          flushTouchSlotsFrame()
        }
      }
      synchronized(activeTouchSlots) { activeTouchSlots.clear() }
      if (hideCursor) hideCursorOverlayNow()
    }
  }

  fun resetOngoingGestures(hideCursor: Boolean) {
    isLeftDragging = false
    mainHandler.post {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activeStroke != null) {
        finishDragStroke(lastDragX, lastDragY)
      }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activeTouchSlots.isNotEmpty()) {
        synchronized(activeTouchSlots) {
          activeTouchSlots.values.forEach { it.releasePending = true }
        }
        flushTouchSlotsFrame()
      }
      if (hideCursor) {
        hideCursorOverlayNow()
      }
    }
  }

  private fun applyIncomingTouchSlots(slots: List<TouchSlotDto>) {
    val (screenW, screenH) = screenDimensionsPx()
    val w = screenW.toFloat()
    val h = screenH.toFloat()
    val margin = 36f

    synchronized(activeTouchSlots) {
      slots.forEach { slot ->
        when (slot.phase) {
          TouchMappingEvaluator.PHASE_DOWN -> {
            val anchorX = (slot.xNorm * (w - 1f)).coerceIn(8f, w - 8f)
            val anchorY = (slot.yNorm * (h - 1f)).coerceIn(8f, h - 8f)
            val targetX = if (slot.isCamera) (anchorX + slot.dx).coerceIn(8f, w - 8f) else anchorX
            val targetY = if (slot.isCamera) (anchorY + slot.dy).coerceIn(8f, h - 8f) else anchorY
            activeTouchSlots[slot.slotId] = ActiveTouchSlot(
              slotId = slot.slotId,
              prevX = anchorX,
              prevY = anchorY,
              targetX = targetX,
              targetY = targetY,
              isCamera = slot.isCamera,
              anchorX = anchorX,
              anchorY = anchorY,
            )
          }

          TouchMappingEvaluator.PHASE_MOVE -> {
            val existing = activeTouchSlots[slot.slotId]
            if (existing != null && !existing.releasePending) {
              if (slot.isCamera) {
                val nx = existing.targetX + slot.dx
                val ny = existing.targetY + slot.dy
                if (nx < margin || nx > w - margin || ny < margin || ny > h - margin) {
                  // Re-center camera stroke cleanly on next frame for continuous 360° look
                  existing.needsReCenter = true
                  existing.targetX = nx.coerceIn(8f, w - 8f)
                  existing.targetY = ny.coerceIn(8f, h - 8f)
                } else {
                  existing.targetX = nx
                  existing.targetY = ny
                }
              } else {
                existing.targetX = (slot.xNorm * (w - 1f)).coerceIn(8f, w - 8f)
                existing.targetY = (slot.yNorm * (h - 1f)).coerceIn(8f, h - 8f)
              }
            } else if (slot.isCamera) {
              val anchorX = (slot.xNorm * (w - 1f)).coerceIn(8f, w - 8f)
              val anchorY = (slot.yNorm * (h - 1f)).coerceIn(8f, h - 8f)
              activeTouchSlots[slot.slotId] = ActiveTouchSlot(
                slotId = slot.slotId,
                prevX = anchorX,
                prevY = anchorY,
                targetX = (anchorX + slot.dx).coerceIn(8f, w - 8f),
                targetY = (anchorY + slot.dy).coerceIn(8f, h - 8f),
                isCamera = true,
                anchorX = anchorX,
                anchorY = anchorY,
              )
            }
          }

          TouchMappingEvaluator.PHASE_UP -> {
            val existing = activeTouchSlots[slot.slotId]
            if (existing != null) {
              existing.releasePending = true
            }
          }
        }
      }
    }
  }

  private fun scheduleTouchFlush() {
    if (touchFlushScheduled) return
    touchFlushScheduled = true
    mainHandler.postDelayed(touchFlushRunnable, 24L)
  }

  @RequiresApi(Build.VERSION_CODES.O)
  private fun flushTouchSlotsFrame() {
    val maxStrokes = runCatching { GestureDescription.getMaxStrokeCount() }.getOrDefault(10).coerceAtLeast(1)
    val builder = GestureDescription.Builder()
    var strokeCount = 0
    val toRemove = mutableListOf<String>()
    val toRecenter = mutableListOf<ActiveTouchSlot>()
    var needsKeepAlive = false

    synchronized(activeTouchSlots) {
      val iter = activeTouchSlots.values.iterator()
      while (iter.hasNext() && strokeCount < maxStrokes) {
        val slot = iter.next()
        val willContinue = !slot.releasePending && !slot.needsReCenter
        val path = Path().apply {
          moveTo(slot.prevX, slot.prevY)
          lineTo(slot.targetX, slot.targetY)
        }
        val duration = if (willContinue) 28L else 12L
        val nextStroke = if (slot.stroke == null) {
          GestureDescription.StrokeDescription(path, 0L, duration, willContinue)
        } else {
          runCatching {
            slot.stroke!!.continueStroke(path, 0L, duration, willContinue)
          }.getOrElse {
            GestureDescription.StrokeDescription(path, 0L, duration, willContinue)
          }
        }

        runCatching { builder.addStroke(nextStroke) }.onSuccess {
          strokeCount++
          slot.prevX = slot.targetX
          slot.prevY = slot.targetY
          if (slot.releasePending) {
            slot.stroke = null
            toRemove.add(slot.slotId)
          } else if (slot.needsReCenter) {
            slot.stroke = null
            slot.needsReCenter = false
            slot.prevX = slot.anchorX
            slot.prevY = slot.anchorY
            slot.targetX = slot.anchorX
            slot.targetY = slot.anchorY
            toRecenter.add(slot)
            needsKeepAlive = true
          } else {
            slot.stroke = nextStroke
            needsKeepAlive = true
          }
        }
      }
      toRemove.forEach { activeTouchSlots.remove(it) }
    }

    if (strokeCount == 0) return

    val gesture = builder.build()
    dispatchGesture(
      gesture,
      object : GestureResultCallback() {
        override fun onCancelled(gestureDescription: GestureDescription?) {
          synchronized(activeTouchSlots) {
            activeTouchSlots.values.forEach { it.stroke = null }
          }
        }
      },
      mainHandler,
    )

    if (needsKeepAlive && activeTouchSlots.isNotEmpty()) {
      scheduleTouchFlush()
    }
  }

  private fun applyNodeKeyFallback(node: AccessibilityNodeInfo, dto: KeyInputDto): Boolean {
    if (!node.isEditable) {
      return when (dto.keyCode) {
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER ->
          node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        else -> false
      }
    }
    val currentText = node.text?.toString().orEmpty()
    val newText = when {
      dto.keyCode == KeyEvent.KEYCODE_DEL -> {
        if (currentText.isNotEmpty()) currentText.dropLast(1) else ""
      }
      dto.keyCode == KeyEvent.KEYCODE_SPACE -> "$currentText "
      dto.keyCode == KeyEvent.KEYCODE_ENTER -> "$currentText\n"
      dto.unicodeChar > 0 && !Character.isISOControl(dto.unicodeChar) -> {
        currentText + dto.unicodeChar.toChar()
      }
      else -> return false
    }
    val args = Bundle().apply {
      putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, newText)
    }
    return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
  }

  @RequiresApi(Build.VERSION_CODES.O)
  private fun startDragStroke(x: Float, y: Float) {
    val path = Path().apply { moveTo(x, y) }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 40L, true)
    activeStroke = stroke
    lastDragX = x
    lastDragY = y
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    dispatchGesture(
      gesture,
      object : GestureResultCallback() {
        override fun onCancelled(gestureDescription: GestureDescription?) {
          if (activeStroke === stroke) activeStroke = null
        }
      },
      mainHandler,
    )
  }

  @RequiresApi(Build.VERSION_CODES.O)
  private fun continueDragStroke(x: Float, y: Float) {
    val prev = activeStroke ?: return
    val path = Path().apply {
      moveTo(lastDragX, lastDragY)
      lineTo(x, y)
    }
    val next = runCatching { prev.continueStroke(path, 0L, 30L, true) }.getOrNull() ?: return
    activeStroke = next
    lastDragX = x
    lastDragY = y
    val gesture = GestureDescription.Builder().addStroke(next).build()
    dispatchGesture(
      gesture,
      object : GestureResultCallback() {
        override fun onCancelled(gestureDescription: GestureDescription?) {
          if (activeStroke === next) activeStroke = null
        }
      },
      mainHandler,
    )
  }

  @RequiresApi(Build.VERSION_CODES.O)
  private fun finishDragStroke(x: Float, y: Float) {
    val prev = activeStroke
    activeStroke = null
    if (prev == null) return
    val path = Path().apply {
      moveTo(lastDragX, lastDragY)
      lineTo(x, y)
    }
    val endStroke = runCatching { prev.continueStroke(path, 0L, 15L, false) }.getOrNull() ?: return
    val gesture = GestureDescription.Builder().addStroke(endStroke).build()
    dispatchGesture(gesture, null, mainHandler)
  }

  private fun dispatchTapGesture(x: Float, y: Float) {
    val path = Path().apply { moveTo(x, y) }
    val gesture = GestureDescription.Builder()
      .addStroke(GestureDescription.StrokeDescription(path, 0L, 35L))
      .build()
    dispatchGesture(gesture, null, mainHandler)
  }

  private fun screenDimensionsPx(): Pair<Int, Int> {
    val wm = windowManager
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
      val bounds = wm.currentWindowMetrics.bounds
      if (bounds.width() > 0 && bounds.height() > 0) {
        return bounds.width() to bounds.height()
      }
    }
    val dm = resources.displayMetrics
    return dm.widthPixels.coerceAtLeast(320) to dm.heightPixels.coerceAtLeast(320)
  }

  private fun ensureCursorOverlay() {
    if (cursorOverlay != null || windowManager == null) return
    val density = resources.displayMetrics.density
    val sizePx = (24f * density).toInt().coerceAtLeast(24)
    val view = CursorPointerView(this).apply { visibility = View.GONE }
    val params = WindowManager.LayoutParams(
      sizePx,
      sizePx,
      WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
      WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
      PixelFormat.TRANSLUCENT,
    ).apply {
      gravity = Gravity.TOP or Gravity.START
      x = 0
      y = 0
    }
    runCatching {
      windowManager?.addView(view, params)
      cursorOverlay = view
      cursorParams = params
    }
  }

  private fun updateCursorOverlayPosition(px: Float, py: Float) {
    pendingCursorX = px.toInt()
    pendingCursorY = py.toInt()
    if (cursorUpdateScheduled) return
    cursorUpdateScheduled = true
    mainHandler.postDelayed(cursorUpdateRunnable, CURSOR_LAYOUT_INTERVAL_MS)
  }

  private fun applyCursorOverlayLayoutNow(targetX: Int, targetY: Int) {
    if (cursorOverlay == null) ensureCursorOverlay()
    val overlay = cursorOverlay ?: return
    val params = cursorParams ?: return
    val wasHidden = overlay.visibility != View.VISIBLE
    if (wasHidden || params.x != targetX || params.y != targetY ||
      lastAppliedCursorX != targetX || lastAppliedCursorY != targetY
    ) {
      params.x = targetX
      params.y = targetY
      lastAppliedCursorX = targetX
      lastAppliedCursorY = targetY
      if (wasHidden) overlay.visibility = View.VISIBLE
      runCatching { windowManager?.updateViewLayout(overlay, params) }
    }
    val now = SystemClock.uptimeMillis()
    if (wasHidden || now - lastCursorHideResetMs >= CURSOR_HIDE_REFRESH_MS) {
      lastCursorHideResetMs = now
      mainHandler.removeCallbacks(hideCursorRunnable)
      mainHandler.postDelayed(hideCursorRunnable, 8000L)
    }
  }

  private fun hideCursorOverlayNow() {
    mainHandler.removeCallbacks(cursorUpdateRunnable)
    cursorUpdateScheduled = false
    mainHandler.removeCallbacks(hideCursorRunnable)
    cursorOverlay?.visibility = View.GONE
  }

  private fun removeCursorOverlay() {
    mainHandler.removeCallbacks(cursorUpdateRunnable)
    cursorUpdateScheduled = false
    mainHandler.removeCallbacks(hideCursorRunnable)
    cursorOverlay?.let { view ->
      runCatching { windowManager?.removeViewImmediate(view) }
    }
    cursorOverlay = null
    cursorParams = null
  }

  companion object {
    private const val CURSOR_LAYOUT_INTERVAL_MS = 33L
    private const val CURSOR_HIDE_REFRESH_MS = 500L
  }

  @RequiresApi(Build.VERSION_CODES.TIRAMISU)
  private class GameStationInputMethod(service: AccessibilityService) : InputMethod(service)

  private class CursorPointerView(context: Context) : View(context) {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.parseColor("#38E4FF")
      style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.parseColor("#0B0F17")
      style = Paint.Style.STROKE
      strokeWidth = 3f
    }
    private val arrowPath = Path()

    override fun onDraw(canvas: Canvas) {
      super.onDraw(canvas)
      val w = width.toFloat()
      val h = height.toFloat()
      arrowPath.reset()
      arrowPath.moveTo(2f, 2f)
      arrowPath.lineTo(w * 0.25f, h * 0.88f)
      arrowPath.lineTo(w * 0.45f, h * 0.62f)
      arrowPath.lineTo(w * 0.82f, h * 0.65f)
      arrowPath.close()
      canvas.drawPath(arrowPath, fillPaint)
      canvas.drawPath(arrowPath, strokePaint)
    }
  }
}
