package com.keyline.ime

/**
 * What Keyline has learned and how it is set up, as one text file to move to
 * another phone or install: a heading, then a section each for the settings, the
 * touch model, the learned words (a section for each language), the shortcuts and (if the user chose to) the
 * pinned clips, in the forms the app itself keeps them in. The last line marks the file as whole.
 */
internal class Backup(
    /** As [Prefs.export] gives them. */
    val settings: Map<String, String>,
    /** As [com.keyline.engine.TouchModel.serialize] writes it. */
    val touch: String,
    /** By language, as [com.keyline.engine.LanguageModel.writeUserData] writes them. */
    val words: Map<Language, String>,
    val shortcuts: List<Shortcuts.Item>,
    val clips: List<ClipHistory.Item>,
) {
    fun write(): String = buildString {
        appendLine(HEADING)
        appendLine(SETTINGS)
        for ((key, value) in settings) appendLine("$key\t$value")
        appendLine(TOUCH)
        appendLine(touch)
        // English under the name it had before there were other languages.
        appendLine(WORDS)
        append(words[Language.ENGLISH].orEmpty())
        for ((language, learned) in words) {
            val name = language.backupName ?: continue
            appendLine("[words $name]")
            append(learned)
        }
        appendLine(SHORTCUTS)
        for (shortcut in shortcuts) appendLine(shortcut.toLine())
        appendLine(CLIPS)
        for (clip in clips) appendLine(clip.toLine())
        appendLine(END)
    }

    companion object {
        /** The number goes up if an older Keyline couldn't read the file. */
        const val HEADING = "Keyline backup 1"
        private const val SETTINGS = "[settings]"
        private const val TOUCH = "[touch]"
        private const val WORDS = "[words]"
        private const val SHORTCUTS = "[shortcuts]"
        private const val CLIPS = "[clips]"
        private const val END = "[end]"

        /** Reads what [write] wrote; null if it's something else, or was cut short. */
        fun read(text: String): Backup? {
            val lines = text.lines().dropLastWhile { it.isEmpty() }
            if (lines.firstOrNull() != HEADING || lines.last() != END) return null
            val sections = HashMap<String, MutableList<String>>()
            var section = ArrayList<String>().also { sections[""] = it }
            for (line in lines) {
                // No line within a section starts with a bracket.
                if (line.startsWith("[")) section = ArrayList<String>().also { sections[line] = it } else section += line
            }
            return Backup(
                settings = sections[SETTINGS].orEmpty().filter { '\t' in it }
                    .associate { it.substringBefore('\t') to it.substringAfter('\t') },
                touch = sections[TOUCH]?.firstOrNull().orEmpty(),
                words = Language.entries.mapNotNull { language ->
                    val section = language.backupName?.let { "[words $it]" } ?: WORDS
                    sections[section]?.let { language to it.joinToString("\n") }
                }.toMap(),
                // None in a file from before there were any.
                shortcuts = sections[SHORTCUTS].orEmpty().mapNotNull(Shortcuts.Item::fromLine),
                clips = sections[CLIPS].orEmpty().mapNotNull(ClipHistory.Item::fromLine).filter { it.pinned },
            )
        }
    }
}
