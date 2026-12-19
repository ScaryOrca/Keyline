package com.keyline.ime

import android.app.AlertDialog
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.ScrollView
import com.keyline.R

/** The text shortcuts, to add, change and delete. */
internal class ShortcutsActivity : Screen() {
    private lateinit var shortcuts: Shortcuts
    private lateinit var list: FrameLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        shortcuts = Shortcuts.get(this)
        list = FrameLayout(this)
        val add = label(getString(R.string.shortcuts_add), 15, bold) { it.accentText }.apply {
            gravity = Gravity.CENTER
            pad(0, 15, 0, 15)
            painted { fillWith(palette.accent) }
            setOnClickListener { edit(null) }
        }
        val page = vertical().apply {
            addView(note(R.string.shortcuts_about))
            addView(list, inset())
            addView(add, inset(top = 10, bottom = 24))
        }
        setContentView(edgeToEdge(ScrollView(this).apply { addView(page) }, titleBar(R.string.shortcuts)))
        show()
    }

    private fun show() {
        list.removeAllViews()
        val items = shortcuts.items
        if (items.isEmpty()) return
        list.addView(group().apply { for (item in items) addView(itemRow(item)) })
    }

    private fun itemRow(item: Shortcuts.Item): View = row().apply {
        val texts = vertical().apply {
            addView(label(item.name, 16, semibold) { it.text })
            addView(label(item.text, 13, regular) { it.dim }.apply {
                pad(0, 3, 0, 0)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        addView(texts, fill())
        setOnClickListener { edit(item) }
    }

    /** Asks for a new shortcut, or changes to [old]. */
    private fun edit(old: Shortcuts.Item?) {
        // Typed exactly: the full keyboard, and no suggestions.
        val name = field(
            R.string.shortcuts_name,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            MAX_NAME_TYPED,
        )
        val text = field(
            R.string.shortcuts_text,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
            Shortcuts.MAX_TEXT,
        ).apply { maxLines = 5 }
        // To stand out from the dialog, which is white in a light theme, as fields are.
        for (field in listOf(name, text)) field.painted { fillWith(palette.bg) }
        name.setText(old?.name)
        text.setText(old?.text)
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (old == null) R.string.shortcuts_add else R.string.shortcuts_edit)
            .setView(vertical().apply {
                val below = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }
                pad(24, 16, 24, 0)
                addView(name)
                addView(text, below)
            })
            .setPositiveButton(R.string.shortcuts_save, null) // below, so that it can refuse
            .setNegativeButton(android.R.string.cancel, null)
        if (old != null) {
            dialog.setNeutralButton(R.string.shortcuts_delete) { _, _ ->
                shortcuts.remove(old)
                done()
            }
        }
        val shown = dialog.create()
        shown.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        shown.show()
        val save = shown.getButton(AlertDialog.BUTTON_POSITIVE)
        fun check() {
            save.isEnabled = name.text.isNotBlank() && text.text.isNotBlank()
        }
        val onChange = object : Changed() {
            override fun afterTextChanged(s: Editable) = check()
        }
        name.addTextChangedListener(onChange)
        text.addTextChangedListener(onChange)
        check()
        save.setOnClickListener {
            val item = Shortcuts.Item(name.text.trim().toString(), text.text.trim().toString())
            val same = shortcuts.find(item.name)
            when {
                !Shortcuts.isName(item.name) -> name.error = getString(R.string.shortcuts_one_word, Shortcuts.MAX_NAME)
                same != null && same !== old -> name.error = getString(R.string.shortcuts_taken)
                else -> {
                    if (old != null) shortcuts.remove(old)
                    shortcuts.put(item)
                    done()
                    shown.dismiss()
                }
            }
        }
        name.requestFocus()
    }

    private fun done() {
        shortcuts.save()
        show()
    }

    private companion object {
        /** Longer than a name may be, so that too long a one is refused, not cut short unseen. */
        const val MAX_NAME_TYPED = 100
    }
}
