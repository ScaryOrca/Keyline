package com.keyline.ime

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowInsetsController

/** Whether the phone is in dark mode. */
internal val Context.isNight: Boolean
    get() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

/**
 * Makes the navigation bar's icons dark, for a light background, or light; and the
 * status bar's too, if the window reaches under it ([status]).
 */
@Suppress("DEPRECATION")
internal fun Window.setDarkBarIcons(dark: Boolean, status: Boolean) {
    // By way of the decor view: the window itself has no controller before its content is set.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        var bars = WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        if (status) bars = bars or WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
        decorView.windowInsetsController?.setSystemBarsAppearance(if (dark) bars else 0, bars)
    } else {
        var bars = View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        if (status) bars = bars or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        val others = decorView.systemUiVisibility and bars.inv()
        decorView.systemUiVisibility = if (dark) others or bars else others
    }
}
