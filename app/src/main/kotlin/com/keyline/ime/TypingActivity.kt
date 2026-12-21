package com.keyline.ime

import android.app.AlertDialog
import android.content.Context
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams.MATCH_PARENT
import android.widget.TextView
import com.keyline.R
import java.text.NumberFormat

/** Autocorrect, the user's shortcuts and words, links, and what Keyline has learned. */
internal class TypingActivity : Screen() {
    /** What it has learned: the words known and the taps seen. */
    private lateinit var stats: List<TextView>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        show(R.string.typing) {
            addView(group().apply {
                addView(choice(R.string.setup_language, Language.entries, LANGUAGE_NAMES, Prefs::language) {
                    Prefs.setLanguage(context, it)
                    Engine.get(context).use(it) // now, so the numbers below are this language's
                    whenLoaded(::showStats)
                })
                addView(toggle(R.string.setup_autocorrect, R.string.setup_autocorrect_sub, Prefs::autocorrect, Prefs::setAutocorrect))
                addView(link(R.string.shortcuts, R.string.setup_shortcuts_sub) { open(ShortcutsActivity::class.java) })
                addView(link(R.string.words, R.string.setup_words_sub) { open(WordsActivity::class.java) })
                addView(toggle(R.string.setup_clean_links, R.string.setup_clean_links_sub, Prefs::cleanLinks, Prefs::setCleanLinks))
            }, inset())
            addView(header(R.string.typing_learned))
            addView(learned(), inset())
            addView(forgetButton(), inset(top = 10))
        }
    }

    override fun onResume() {
        super.onResume()
        whenLoaded(::showStats)
    }

    /** What it has learned, in numbers. */
    private fun learned(): View {
        stats = List(2) { label("–", 22, bold) { it.text }.apply { maxLines = 1 } }
        val names = listOf(R.string.setup_stat_words, R.string.setup_stat_taps)
        return LinearLayout(this).apply {
            for ((i, number) in stats.withIndex()) {
                val box = vertical().apply {
                    painted { fillWith(palette.surface) }
                    pad(10, 14, 10, 14)
                    addView(number)
                    addView(label(getString(names[i]), 12, regular) { it.dim })
                }
                addView(box, fill(MATCH_PARENT).apply { if (i > 0) leftMargin = dp(10) })
            }
        }
    }

    private fun showStats() {
        val decoder = Engine.get(this).decoder ?: return
        val count = NumberFormat.getIntegerInstance()
        val (words, taps) = stats
        words.text = count.format(decoder.languageModel.known)
        taps.text = count.format(decoder.touchModel.observations)
    }

    private fun forgetButton(): View = label(getString(R.string.setup_reset), 15, semibold) { it.danger }.apply {
        gravity = Gravity.CENTER
        pad(0, 13, 0, 13)
        painted { outline(palette.line) }
        setOnClickListener {
            AlertDialog.Builder(context)
                .setMessage(R.string.setup_reset_confirm)
                .setPositiveButton(R.string.setup_reset_action) { _, _ ->
                    Engine.get(context).resetLearning()
                    whenLoaded(::showStats)
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    companion object {
        private val LANGUAGE_NAMES = mapOf(
            Language.ENGLISH to R.string.language_english,
            Language.SPANISH to R.string.language_spanish,
        )

        /** The language, whether it corrects, and how many shortcuts there are. */
        fun summary(c: Context): String {
            val shortcuts = Shortcuts.get(c).items.size
            return listOf(
                c.getString(LANGUAGE_NAMES.getValue(Prefs.language(c))),
                c.getString(if (Prefs.autocorrect(c)) R.string.typing_autocorrect_on else R.string.typing_autocorrect_off),
                if (shortcuts == 0) c.getString(R.string.typing_no_shortcuts)
                else c.resources.getQuantityString(R.plurals.typing_shortcuts, shortcuts, shortcuts),
            ).joinToString()
        }
    }
}
