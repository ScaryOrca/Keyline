package com.keyline.ime

import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.HapticFeedbackConstants
import android.view.View

/** How the keys feel. Saved by name. */
internal enum class Vibration {
    OFF,

    /** As the phone's own settings have it. */
    PHONE,

    /** Always, whatever the phone's setting. */
    LIGHT, STRONG,
}

/** A step of something that moves in steps, such as the cursor. */
internal fun View.tick() = buzz(HapticFeedbackConstants.CLOCK_TICK, light = 0, strong = 1)

/** A key pressed. */
internal fun View.click() = buzz(HapticFeedbackConstants.KEYBOARD_TAP, light = 0, strong = 2)

/** Something held long enough. */
internal fun View.bump() = buzz(HapticFeedbackConstants.LONG_PRESS, light = 1, strong = 2)

/** [phone] is the system's own kind; [light] and [strong] are steps in [EFFECTS] and [LENGTHS_MS]. */
private fun View.buzz(phone: Int, light: Int, strong: Int) {
    val step = when (Prefs.vibration(context)) {
        Vibration.OFF -> return
        Vibration.PHONE -> {
            performHapticFeedback(phone)
            return
        }
        Vibration.LIGHT -> light
        Vibration.STRONG -> strong
    }
    val effect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        VibrationEffect.createPredefined(EFFECTS[step])
    } else {
        VibrationEffect.createOneShot(LENGTHS_MS[step], VibrationEffect.DEFAULT_AMPLITUDE)
    }
    context.getSystemService(Vibrator::class.java)?.vibrate(effect)
}

/** The phone maker's own effects, weakest first. The constants are from Android 10. */
private val EFFECTS
    get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        intArrayOf(VibrationEffect.EFFECT_TICK, VibrationEffect.EFFECT_CLICK, VibrationEffect.EFFECT_HEAVY_CLICK)
    } else {
        intArrayOf()
    }

/** Before those: how long to vibrate. */
private val LENGTHS_MS = longArrayOf(10, 18, 30)
