package com.local.multiplatformdownloader.core.ui

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View

// 沿用 Android 系統觸感設定；唔用額外震動權限，唔強制覆蓋用戶設定。
internal fun View.selectionHapticFeedback(longPress: Boolean = false) {
    if (!isHapticFeedbackEnabled) return

    // 長按用原生長按回饋；勾選用較輕嘅選取回饋，舊 Android 使用 CLOCK_TICK。
    val feedback = when {
        longPress -> HapticFeedbackConstants.LONG_PRESS
        Build.VERSION.SDK_INT >= 34 -> HapticFeedbackConstants.SEGMENT_TICK
        else -> HapticFeedbackConstants.CLOCK_TICK
    }
    performHapticFeedback(feedback)
}
