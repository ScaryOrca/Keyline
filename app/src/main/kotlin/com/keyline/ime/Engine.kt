package com.keyline.ime

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.keyline.engine.Decoder
import com.keyline.engine.LanguageModel
import com.keyline.engine.TouchModel
import java.io.File
import java.io.IOException
import java.io.StringWriter
import java.util.concurrent.Executors

/**
 * The decoder and what it has learned, shared by the keyboard service and the
 * setup screen (one process), in the language the settings have. Loading happens
 * off the main thread; everything else is called on the main thread only.
 */
class Engine private constructor(private val app: Context) {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val onReady = ArrayList<() -> Unit>()
    private val touchFile = File(app.filesDir, "touch_model.txt")

    /** Where the taps land, learned in any language: the same fingers type them all. */
    private val touch = TouchModel()

    /** The language loaded, or being loaded. */
    internal var language = Prefs.language(app)
        private set

    // Kept here, as the preferences hold only a weak reference to it.
    private val languageChanged = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Prefs.LANGUAGE) use(Prefs.language(app))
    }

    /** Emoji suggested for a word (lower case), best first; only ones this phone can draw. */
    private var emojiKeywords: Map<String, Array<String>> = emptyMap()
    private var unsavedChanges = 0

    /** The decoder, or null while the dictionary is still loading. */
    var decoder: Decoder? = null
        private set

    init {
        Prefs.prefs(app).registerOnSharedPreferenceChangeListener(languageChanged)
        // Last, with everything above in place.
        io.execute {
            loadTouch()
            load(language)
        }
    }

    /** Emoji to suggest for [word], best first; empty if none (or not loaded yet). */
    fun emojiFor(word: String?): Array<String> {
        if (!language.emojiKeywords) return emptyArray()
        return word?.lowercase()?.let { emojiKeywords[it] ?: emojiKeywords[LanguageModel.plain(it)] } ?: emptyArray()
    }

    /** Switches to [other]'s words, keeping what was learned in this one. The settings switch it too. */
    internal fun use(other: Language) {
        if (other == language) return
        save()
        language = other
        decoder = null
        io.execute { load(other) }
    }

    private fun userFile(language: Language) = File(app.filesDir, language.userFile)

    /** Runs [action] on the main thread once the dictionary is loaded. */
    fun whenReady(action: () -> Unit) {
        if (decoder != null) action() else onReady += action
    }

    private fun loadTouch() {
        if (!touchFile.exists()) return
        try {
            touch.deserialize(touchFile.readText())
        } catch (e: IOException) {
            Log.w(TAG, "Could not read the touch model", e)
        }
    }

    private fun load(language: Language) {
        val words = LanguageModel(language.layout)
        val dir = language.assets
        try {
            app.assets.open("${dir}words.txt").reader().use(words::loadBase)
        } catch (e: IOException) {
            Log.e(TAG, "Could not load the dictionary", e)
        }
        try {
            app.assets.open("${dir}bigrams.txt").reader().use(words::loadBigrams)
        } catch (e: IOException) {
            Log.w(TAG, "Could not load word pairs", e)
        }
        if (language != Language.ENGLISH) {
            try {
                app.assets.open("${dir}ends.txt").reader().use(words::loadEnds)
            } catch (e: IOException) {
                Log.w(TAG, "Could not load how words end sentences", e)
            }
        }
        val userFile = userFile(language)
        if (userFile.exists()) {
            try {
                userFile.reader().use(words::readUserData)
            } catch (e: IOException) {
                Log.w(TAG, "Could not read learned words", e)
            }
        }
        val loaded = Decoder(words, touch)
        val keywords = if (emojiKeywords.isEmpty()) loadEmojiKeywords() else emojiKeywords
        main.post {
            if (language != this.language) return@post // switched again while loading
            decoder = loaded
            emojiKeywords = keywords
            for (action in onReady) action()
            onReady.clear()
        }
    }

    /** assets/emoji_keywords.txt ("keyword TAB emoji emoji ..."), built by tools/build_emoji_keywords.py. */
    private fun loadEmojiKeywords(): Map<String, Array<String>> {
        val map = HashMap<String, Array<String>>()
        val probe = Paint()
        try {
            app.forEachAssetLine("emoji_keywords.txt") { line ->
                val tab = line.indexOf('\t')
                if (tab <= 0) return@forEachAssetLine
                val kept = probe.drawable(line.substring(tab + 1))
                if (kept.isNotEmpty()) map[line.substring(0, tab)] = kept
            }
        } catch (e: IOException) {
            Log.w(TAG, "Could not load emoji keywords", e)
        }
        return map
    }

    /** Call after each change to what is learned, taking a word back too; saves every so often. */
    fun noteChange() {
        if (++unsavedChanges >= 10) save()
    }

    /** Changes what is known by hand, off the keyboard, and saves it. */
    fun edit(change: LanguageModel.() -> Unit) = whenReady {
        decoder?.languageModel?.change()
        unsavedChanges++
        save()
    }

    /** Snapshots the learned data on the main thread and writes it in the background. */
    fun save() {
        if (unsavedChanges == 0) return
        val (words, touch) = learned() ?: return
        val userFile = userFile(language)
        unsavedChanges = 0
        io.execute {
            writeAtomically(userFile, words)
            writeAtomically(touchFile, touch)
        }
    }

    /** What has been learned in this language: the words, then the touch model. Null while loading. */
    fun learned(): Pair<String, String>? = decoder?.let {
        StringWriter().also(it.languageModel::writeUserData).toString() to it.touchModel.serialize()
    }

    /**
     * What has been learned, for a backup: the words in each language that has any,
     * then the touch model. Null while loading.
     */
    internal fun learnedEverywhere(): Pair<Map<Language, String>, String>? {
        val (words, touch) = learned() ?: return null
        val all = Language.entries.associateWith { other ->
            if (other == language) {
                words
            } else {
                val file = userFile(other)
                try {
                    if (file.exists()) file.readText() else ""
                } catch (e: IOException) {
                    Log.w(TAG, "Could not read the words learned in ${other.name}", e)
                    ""
                }
            }
        }
        return all.filter { (language, learned) -> language == Language.ENGLISH || learned.isNotBlank() } to touch
    }

    /** Replaces everything learned, in every language, with what [learnedEverywhere] gave. */
    internal fun replaceLearned(words: Map<Language, String>, touch: String) = whenReady {
        decoder?.let {
            it.languageModel.clearUserData()
            words[language]?.let { learned -> it.languageModel.readUserData(learned.reader()) }
            it.touchModel.reset()
            it.touchModel.deserialize(touch)
        }
        val others = Language.entries.filter { it != language }
        io.execute {
            for (other in others) {
                val learned = words[other]
                if (learned.isNullOrBlank()) userFile(other).delete() else writeAtomically(userFile(other), learned)
            }
        }
        unsavedChanges++
        save()
    }

    /** Forgets every learned word, bigram and touch adjustment. */
    fun resetLearning() = whenReady {
        decoder?.let {
            it.languageModel.clearUserData()
            it.touchModel.reset()
        }
        unsavedChanges = 0
        io.execute {
            for (language in Language.entries) userFile(language).delete()
            touchFile.delete()
        }
    }

    companion object {
        private const val TAG = "Keyline"

        @SuppressLint("StaticFieldLeak") // the application context, which lives as long as the app
        private var instance: Engine? = null

        @Synchronized
        fun get(context: Context): Engine =
            instance ?: Engine(context.applicationContext).also { instance = it }

        private fun writeAtomically(target: File, content: String) {
            val tmp = File(target.path + ".tmp")
            try {
                tmp.writeText(content)
            } catch (e: IOException) {
                Log.w(TAG, "Could not save ${target.name}", e)
                return
            }
            if (!tmp.renameTo(target)) Log.w(TAG, "Could not replace ${target.name}")
        }
    }
}
