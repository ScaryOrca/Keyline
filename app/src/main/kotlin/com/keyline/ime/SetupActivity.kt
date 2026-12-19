package com.keyline.ime

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.LayoutParams.MATCH_PARENT
import android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
import android.widget.ScrollView
import com.keyline.R

/**
 * The launcher screen, in the keyboard's own look: setup (turn it on, switch to
 * it) until done, a field to try it, and a menu of the other screens.
 */
internal class SetupActivity : Screen() {
    private lateinit var setupSlot: FrameLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setupSlot = FrameLayout(this)
        val page = vertical().apply {
            addView(hero())
            addView(StripView(context, ::palette, regular), LayoutParams(MATCH_PARENT, dp(84)))
            addView(setupSlot, inset(top = 14))
            addView(tryField(), inset(top = 10))
            addView(group().apply {
                addView(menu(Glyph.APPEARANCE, R.string.appearance, AppearanceActivity::class.java) { AppearanceActivity.summary(it) })
                addView(menu(Glyph.KEYBOARD, R.string.keyboard, KeyboardActivity::class.java) { KeyboardActivity.summary(it) })
                addView(menu(Glyph.TYPING, R.string.typing, TypingActivity::class.java) { TypingActivity.summary(it) })
                addView(menu(Glyph.BACKUP, R.string.backup, BackupActivity::class.java) { it.getString(R.string.backup_sub) })
            }, inset(top = 10))
            addView(group().apply {
                addView(menu(Glyph.TAP, R.string.gestures, GesturesActivity::class.java) { it.getString(R.string.gestures_sub) })
                addView(menu(Glyph.ABOUT, R.string.about, AboutActivity::class.java) { AboutActivity.summary(it) })
            }, inset(top = 10, bottom = 20))
        }
        setContentView(edgeToEdge(ScrollView(this).apply { addView(page) }))
    }

    override fun onResume() {
        super.onResume()
        showSetup()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Back from the keyboard picker (a dialog, so no onResume).
        if (hasFocus) showSetup()
    }

    /** A row that opens [screen], with what is chosen there as it is now. */
    private fun menu(icon: Glyph, title: Int, screen: Class<out Activity>, summary: (Context) -> String): View =
        row().apply {
            addView(LineIcon(context, ::palette, icon), LayoutParams(dp(28), dp(28)).apply { rightMargin = dp(14) })
            addView(titled(getString(title)) { summary(context) }, fill())
            addView(
                LineIcon(context, ::palette, Glyph.NEXT) { it.dim },
                LayoutParams(dp(20), dp(20)).apply { leftMargin = dp(10) },
            )
            setOnClickListener { open(screen) }
        }

    /** The name; the strip goes below, as someone types "keyline" on it. */
    private fun hero(): View = vertical().apply {
        pad(22, 28, 22, 22)
        addView(label(getString(R.string.app_name), 40, bold) { it.text })
        addView(label(getString(R.string.setup_tagline), 16, regular) { it.dim })
    }

    /** Setup's two steps, ticked as they're done; once both are, one line saying so. */
    private fun showSetup() {
        setupSlot.removeAllViews()
        val enabled = isEnabled()
        setupSlot.addView(if (enabled && isCurrent()) readyRow() else setupSteps(enabled))
    }

    private fun readyRow(): View = row().apply {
        val dot = View(context).painted { fillWith(palette.accent) }
        addView(dot, LayoutParams(dp(10), dp(10)).apply { rightMargin = dp(14) })
        addView(titled(R.string.setup_ready, R.string.setup_ready_sub), fill())
        addView(label(getString(R.string.setup_switch_action), 14, semibold) { it.accent }.apply {
            pad(12, 8, 0, 8)
            setOnClickListener { showPicker() }
        })
    }

    private fun setupSteps(enabled: Boolean): View = group().apply {
        addView(
            step(
                1, enabled, R.string.setup_enable_title, R.string.setup_enable_sub,
                R.string.setup_enable_action.takeUnless { enabled },
            ) { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) },
        )
        addView(
            step(
                2, false, R.string.setup_switch_title, R.string.setup_switch_sub,
                R.string.setup_switch_action.takeIf { enabled },
            ) { showPicker() },
        )
    }

    private fun step(n: Int, done: Boolean, title: Int, sub: Int, action: Int?, onClick: () -> Unit): View =
        row().apply {
            val number = label(if (done) "✓" else "$n", 14, bold) { if (done) it.accentText else it.dim }
            number.gravity = Gravity.CENTER
            number.painted { if (done) fillWith(palette.accent) else outline(palette.dim) }
            addView(number, LayoutParams(dp(28), dp(28)).apply { rightMargin = dp(14) })
            addView(titled(title, sub), fill())
            if (action != null) {
                val button = label(getString(action), 14, bold) { it.accentText }
                button.painted { fillWith(palette.accent) }
                button.pad(14, 9, 14, 9)
                button.setOnClickListener { onClick() }
                addView(button, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(10) })
            }
        }

    private fun showPicker() {
        getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
    }

    private fun isEnabled(): Boolean =
        getSystemService(InputMethodManager::class.java).enabledInputMethodList.any { it.packageName == packageName }

    /** Whether Keyline is the keyboard in use. */
    private fun isCurrent(): Boolean =
        Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.startsWith("$packageName/") == true
}
