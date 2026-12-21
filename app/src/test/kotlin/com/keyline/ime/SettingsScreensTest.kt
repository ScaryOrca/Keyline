package com.keyline.ime

import android.app.Activity
import android.app.AlertDialog
import android.content.DialogInterface
import android.graphics.Insets
import android.graphics.drawable.ColorDrawable
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.EditText
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDialog

/**
 * The settings app: the home screen's pages and their summaries, and choices
 * on the pages reaching the settings and the summaries.
 */
@RunWith(RobolectricTestRunner::class)
class SettingsScreensTest {
    private val app = RuntimeEnvironment.getApplication()

    private val pages = listOf(
        "Appearance" to AppearanceActivity::class.java,
        "Keyboard" to KeyboardActivity::class.java,
        "Typing" to TypingActivity::class.java,
        "Backup" to BackupActivity::class.java,
        "Gestures" to GesturesActivity::class.java,
        "About" to AboutActivity::class.java,
    )

    @Before
    fun start() {
        RuntimeEnvironment.setQualifiers("w392dp-h850dp-xxhdpi")
        // The app's one engine and shortcuts belong to an earlier test's app.
        for (type in listOf(Engine::class.java, Shortcuts::class.java)) {
            type.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        }
        Prefs.setTheme(app, Theme.DARK)
        loadedEngine()
    }

    private fun idle(ms: Long = 0) {
        if (ms > 0) Thread.sleep(ms)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun loadedEngine(): Engine {
        val engine = Engine.get(app)
        repeat(600) {
            if (engine.decoder != null) return engine
            idle(25)
        }
        error("Timed out")
    }

    private fun views(v: View): List<View> =
        listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()

    private fun Activity.views() = views(window.decorView)

    /** The row with [text], as tapped. */
    private fun Activity.row(text: String): View {
        var v = views().first { it is TextView && it.text.toString() == text }
        while (!v.hasOnClickListeners()) v = v.parent as View
        return v
    }

    private fun Activity.shows(text: String) = views().any { it is TextView && it.text.toString() == text && it.isShown }

    private fun Activity.described(text: String) = views().first { it.contentDescription == text && it.isShown }

    private fun <T : Activity> open(type: Class<T>): T {
        val activity = Robolectric.buildActivity(type).setup().get()
        settle(activity)
        return activity
    }

    private fun settle(a: Activity) {
        idle(50)
        val d = a.window.decorView
        d.measure(View.MeasureSpec.makeMeasureSpec(d.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(d.height, View.MeasureSpec.EXACTLY))
        d.layout(0, 0, d.width, d.height)
        idle()
    }

    @Test
    fun eachPageOpensAndGoesBack() {
        val home = open(SetupActivity::class.java)
        for ((name, type) in pages) {
            home.row(name).performClick()
            assertEquals(type.name, shadowOf(home).nextStartedActivity.component!!.className)
            val page = open(type)
            assertTrue(name, page.shows(name))
            page.described("Back").performClick()
            assertTrue(page.isFinishing)
        }
    }

    @Test
    fun theHomeScreenSummarizesEachPage() {
        val home = open(SetupActivity::class.java)
        val version = AboutActivity.version(app)
        for (summary in listOf(
            "Dark, cyan, normal keys",
            "Standard, no number row",
            "English, autocorrect on, no shortcuts",
            "Export or import a file",
            "Version $version, credits",
        )) {
            assertTrue("$summary in ${home.views().filterIsInstance<TextView>().map { it.text }}", home.shows(summary))
        }
    }

    @Test
    fun choicesReachTheSettingsAndTheSummaries() {
        val ctl = Robolectric.buildActivity(SetupActivity::class.java).setup()
        val home = ctl.get()
        settle(home)
        fun background() = (home.findViewById<ViewGroup>(android.R.id.content).getChildAt(0).background as ColorDrawable).color
        val dark = background()
        ctl.pause().stop()

        val looks = open(AppearanceActivity::class.java)
        looks.row("Light").performClick()
        idle(400)
        looks.row("Tall").performClick()
        looks.described("Coral").performClick()
        idle(400)

        val keyboard = open(KeyboardActivity::class.java)
        for (row in listOf("Compact", "Number row", "Hide the comma key", "Swipe up-right for enter", "Swipe guide", "Strong")) {
            keyboard.row(row).performClick()
        }
        assertTrue(Prefs.compact(app))
        assertTrue(Prefs.numberRow(app))
        assertTrue(Prefs.hideComma(app))
        assertTrue(Prefs.enterGesture(app))
        assertFalse(Prefs.swipeGuide(app))
        assertEquals(Vibration.STRONG, Prefs.vibration(app))

        open(TypingActivity::class.java).row("Autocorrect").performClick()
        assertFalse(Prefs.autocorrect(app))
        Shortcuts.get(app).put(Shortcuts.Item("omw", "on my way"))

        ctl.start().resume()
        settle(home)
        for (summary in listOf("Light, coral, tall keys", "Compact, number row", "English, autocorrect off, 1 shortcut")) {
            assertTrue(summary, home.shows(summary))
        }
        assertNotEquals("the home screen in the new theme", dark, background())

        Shortcuts.get(app).put(Shortcuts.Item("brb", "be right back"))
        ctl.pause().stop().start().resume()
        assertTrue(home.shows("English, autocorrect off, 2 shortcuts"))
    }

    @Test
    fun resetForgetsWordsButKeepsShortcuts() {
        val typing = open(TypingActivity::class.java)
        Shortcuts.get(app).put(Shortcuts.Item("omw", "on my way"))
        val engine = loadedEngine()
        engine.decoder!!.languageModel.learn("zorblax", null)
        typing.row("Reset what it's learned").performClick()
        idle()
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idle(200)
        assertFalse(engine.decoder!!.languageModel.knows("zorblax"))
        assertEquals(1, Shortcuts.get(app).items.size)
    }

    @Test
    fun spanishCanBeChosen() {
        val ctl = Robolectric.buildActivity(SetupActivity::class.java).setup()
        val home = ctl.get()
        settle(home)
        ctl.pause().stop()
        val typing = open(TypingActivity::class.java)
        typing.row("Español").performClick()
        for (i in 0 until 400) {
            if (Engine.get(app).decoder?.languageModel?.knows("también") == true) break
            idle(25)
        }
        assertEquals(Language.SPANISH, Prefs.language(app))
        ctl.start().resume()
        settle(home)
        assertTrue(home.shows("Español, autocorrect on, no shortcuts"))
    }

    @Test
    fun gesturesCanAllBeShown() {
        val gestures = open(GesturesActivity::class.java)
        gestures.row("All gestures").performClick()
        settle(gestures)
        assertTrue(gestures.shows("Fewer gestures"))
    }

    @Suppress("DEPRECATION")
    @Test
    fun theAppearancePagesFieldStaysAboveTheKeyboard() {
        val looks = open(AppearanceActivity::class.java)
        val keyboardHeight = 900
        val insets = WindowInsets.Builder().setSystemWindowInsets(Insets.of(0, 90, 0, keyboardHeight)).build()
        looks.findViewById<ViewGroup>(android.R.id.content).getChildAt(0).dispatchApplyWindowInsets(insets)
        settle(looks)
        val field = looks.views().filterIsInstance<EditText>().single()
        val at = IntArray(2)
        field.getLocationInWindow(at)
        assertTrue("field bottom ${at[1] + field.height}", at[1] + field.height <= looks.window.decorView.height - keyboardHeight)
    }
}
