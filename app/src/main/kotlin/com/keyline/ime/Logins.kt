package com.keyline.ime

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Size
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InlineSuggestion
import android.view.inputmethod.InlineSuggestionsRequest
import android.widget.inline.InlineContentView
import android.widget.inline.InlinePresentationSpec
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.common.ImageViewStyle
import androidx.autofill.inline.common.TextViewStyle
import androidx.autofill.inline.common.ViewStyle
import androidx.autofill.inline.v1.InlineSuggestionUi
import com.keyline.R

/**
 * What the phone's password manager offers for a field (Android 11 and up).
 *
 * Android asks the keyboard how entries should look ([request]), and the password
 * manager for the entries. Each comes back as a view that another process draws
 * and takes the taps on: the keyboard can place it, but not read it, and filling
 * in the app is between Android and the password manager.
 */
internal class Logins(private val context: Context, private val onChange: () -> Unit) {
    /** The entries to show, best first. */
    var entries: List<View> = emptyList()
        private set

    /** Counts the answers, to drop the views of one that a later one has replaced. */
    private var answer = 0

    @SuppressLint("UseRequiresApi") // that one is in AndroidX
    @TargetApi(Build.VERSION_CODES.R)
    fun receive(suggestions: List<InlineSuggestion>) {
        if (suggestions.isEmpty()) {
            clear()
            return
        }
        val turn = ++answer
        val views = arrayOfNulls<InlineContentView>(suggestions.size)
        var left = suggestions.size
        suggestions.forEachIndexed { i, suggestion ->
            val size = Size(ViewGroup.LayoutParams.WRAP_CONTENT, suggestion.info.inlinePresentationSpec.maxSize.height)
            suggestion.inflate(context, size, context.mainExecutor) { view -> // null if it failed
                views[i] = view
                // All together, so that they don't shift as they arrive.
                if (--left == 0 && turn == answer) set(views.filterNotNull())
            }
        }
    }

    fun clear() {
        answer++
        if (entries.isNotEmpty()) set(emptyList())
    }

    private fun set(views: List<View>) {
        entries = views
        onChange()
    }

    companion object {
        private const val MIN_WIDTH = 44
        private const val MAX_WIDTH = 300

        /** Asks for entries as tall as the suggestion bar, flat on it and in its colors. */
        @SuppressLint("UseRequiresApi") // that one is in AndroidX
        @TargetApi(Build.VERSION_CODES.R)
        fun request(c: Context): InlineSuggestionsRequest {
            val look = Look(c)
            val height = look.sizes.bar.toInt()
            val spec = InlinePresentationSpec.Builder(
                Size(look.pen.dp(MIN_WIDTH).toInt(), height),
                Size(look.pen.dp(MAX_WIDTH).toInt(), height),
            )
            val style = UiVersions.newStylesBuilder().addStyle(style(c, look)).build()
            return InlineSuggestionsRequest.Builder(listOf(spec.setStyle(style).build())).build()
        }

        @SuppressLint("UseRequiresApi") // that one is in AndroidX
        @TargetApi(Build.VERSION_CODES.R)
        private fun style(c: Context, look: Look): InlineSuggestionUi.Style {
            fun dp(n: Int) = look.pen.dp(n).toInt()
            val colors = look.colors
            val entry = ViewStyle.Builder()
                .setBackground(Icon.createWithResource(c, R.drawable.login_entry))
                .setPadding(dp(14), 0, dp(14), 0)
                .build()
            val icon = ImageViewStyle.Builder().setMaxWidth(dp(20)).setMaxHeight(dp(20)).apply {
                // Icons are colored for the phone's light or dark mode: on the other, they may not show.
                if (colors.isDark != c.isNight) setTintList(ColorStateList.valueOf(colors.accent))
            }.build()
            fun text(size: Float, color: Int, left: Int, family: String) = TextViewStyle.Builder()
                .setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
                .setTextColor(color)
                .setTypeface(family, 0)
                .setLayoutMargin(left, 0, 0, 0)
                .build()
            return InlineSuggestionUi.newStyleBuilder()
                .setLayoutDirection(c.resources.configuration.layoutDirection)
                .setChipStyle(entry)
                .setSingleIconChipStyle(entry)
                .setStartIconStyle(icon)
                .setSingleIconChipIconStyle(icon)
                .setTitleStyle(text(16f, colors.text, dp(8), "sans-serif-medium"))
                .setSubtitleStyle(text(14f, colors.textDim, dp(8), "sans-serif"))
                .build()
        }
    }
}
