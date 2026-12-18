package com.keyline.ime

import android.content.Context
import android.graphics.Paint

/** Runs [action] on each line of the asset [name]. */
internal fun Context.forEachAssetLine(name: String, action: (String) -> Unit) =
    assets.open(name).bufferedReader().use { it.forEachLine(action) }

/** The emoji in a space-separated [list] that this phone's fonts can draw. */
internal fun Paint.drawable(list: String): Array<String> =
    list.split(' ').filter { it.isNotEmpty() && hasGlyph(it) }.toTypedArray()
