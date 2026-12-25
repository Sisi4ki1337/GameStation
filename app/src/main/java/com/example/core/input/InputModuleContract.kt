package com.example.core.input

import android.os.Build
import com.example.core.model.ModuleReadiness

/**
 * Contract for Stage 2 remote input (mouse/keyboard/gamepad) module.
 * Accurately reports non-root, non-ADB Android platform constraints on Android 9 through 16.
 */
interface InputEngineContract {
  fun inspectReadiness(): ModuleReadiness
}

class AndroidInputCapabilityInspector : InputEngineContract {
  override fun inspectReadiness(): ModuleReadiness {
    val gestureSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
    val detail = if (gestureSupported) {
      "Удалённый ввод без root/ADB использует AccessibilityService (dispatchGesture API 24+) и каналы команд WebSocket; на сторонних играх возможны ограничения ОС Android."
    } else {
      "Требуется Android 7.0+ (API 24+)"
    }

    return ModuleReadiness(
      id = "input",
      title = "Input (Мышь и клавиатура)",
      statusText = "Следующий этап",
      detail = detail,
      isActive = false,
      isSupportedOnDevice = gestureSupported,
    )
  }
}
