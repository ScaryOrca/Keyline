package com.keyline.ime

import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import com.keyline.R
import com.keyline.engine.LanguageModel
import java.text.Collator

/**
 * The words the user has added to the dictionary by writing them, to remove, and
 * those of the dictionary's they have forgotten, to bring back.
 */
internal class WordsActivity : Screen() {
    private sealed interface Row {
        class Heading(val title: Int) : Row
        class Note(val text: Int) : Row
        class Added(val word: String, val times: Int) : Row
        class Forgotten(val word: String) : Row
    }

    private var rows: List<Row> = emptyList()
    private val adapter = Rows()
    private lateinit var find: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        find = field(R.string.words_find, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_FILTER)
        find.visibility = View.GONE
        val top = vertical().apply {
            addView(titleBar(R.string.words))
            addView(find, inset(top = 4, bottom = 8))
        }
        val list = ListView(this).apply {
            divider = null
            adapter = this@WordsActivity.adapter
        }
        setContentView(edgeToEdge(list, top))
        find.addTextChangedListener(object : Changed() {
            override fun afterTextChanged(s: Editable) = show()
        })
    }

    override fun onResume() {
        super.onResume()
        Engine.get(this).whenReady(::show)
    }

    private fun show() {
        val words = Engine.get(this).decoder?.languageModel ?: return
        val sought = LanguageModel.plain(find.text.trim().toString())
        fun isFound(word: String) = LanguageModel.plain(word).contains(sought, ignoreCase = true)
        val order = Collator.getInstance()
        val added = words.addedWords().sortedWith(compareBy(order) { it.first })
        val forgotten = words.forgottenWords().sortedWith(order)
        // Only worth its room in a long list.
        if (added.size + forgotten.size > FIND_FROM) find.visibility = View.VISIBLE
        val addedFound = added.filter { isFound(it.first) }
        val forgottenFound = forgotten.filter(::isFound)
        rows = buildList {
            if (sought.isEmpty()) add(Row.Note(if (added.isEmpty()) R.string.words_none else R.string.words_about))
            addedFound.mapTo(this) { (word, times) -> Row.Added(word, times) }
            if (forgottenFound.isNotEmpty()) {
                add(Row.Heading(R.string.words_forgotten))
                forgottenFound.mapTo(this) { Row.Forgotten(it) }
            }
            if (isEmpty()) add(Row.Note(R.string.words_not_found))
        }
        adapter.notifyDataSetChanged()
    }

    private fun change(change: LanguageModel.() -> Unit) {
        Engine.get(this).edit(change)
        show()
    }

    /** The rows, in views used again as they scroll: there may be thousands. */
    private inner class Rows : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(i: Int) = rows[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun areAllItemsEnabled() = false
        override fun isEnabled(i: Int) = false // only the buttons in them
        override fun getViewTypeCount() = 1
        override fun getItemViewType(i: Int) = if (rows[i] is Row.Added || rows[i] is Row.Forgotten) 0 else IGNORE_ITEM_VIEW_TYPE

        override fun getView(i: Int, old: View?, parent: ViewGroup): View = when (val row = rows[i]) {
            is Row.Heading -> header(row.title)
            is Row.Note -> note(row.text)
            is Row.Added -> (old as? WordRow ?: WordRow()).apply { show(row) }
            is Row.Forgotten -> (old as? WordRow ?: WordRow()).apply { show(row) }
        }
    }

    /** A word, how often it was written, and what can be done with it. */
    private inner class WordRow : LinearLayout(this@WordsActivity) {
        private val word = label("", 16, semibold) { it.text }
        private val times = label("", 13, regular) { it.dim }.apply { pad(0, 3, 0, 0) }
        private val allow = label(getString(R.string.words_allow), 14, semibold) { it.accent }.apply { pad(12, 16, 12, 16) }
        private val remove = iconButton(Glyph.REMOVE, "") {}

        init {
            val texts = vertical().apply {
                pad(16, 10, 8, 10)
                addView(word)
                addView(times)
            }
            val body = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(56)
                fillWith(palette.surface)
                addView(texts, fill())
                addView(allow)
                addView(remove)
            }
            addView(body, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(16), 0, dp(16), dp(1))
            })
        }

        fun show(row: Row.Added) {
            word.text = row.word
            times.text = resources.getQuantityString(R.plurals.words_times, row.times, row.times)
            set(added = true)
            remove.contentDescription = getString(R.string.words_remove, row.word)
            remove.setOnClickListener { change { forget(row.word) } }
        }

        fun show(row: Row.Forgotten) {
            word.text = row.word
            set(added = false)
            allow.contentDescription = getString(R.string.words_allow_word, row.word)
            allow.setOnClickListener { change { allow(row.word) } }
        }

        private fun set(added: Boolean) {
            times.visibility = if (added) View.VISIBLE else View.GONE
            remove.visibility = if (added) View.VISIBLE else View.GONE
            allow.visibility = if (added) View.GONE else View.VISIBLE
        }
    }

    private companion object {
        /** With more words than this, there is a field to find one. */
        const val FIND_FROM = 12
    }
}
