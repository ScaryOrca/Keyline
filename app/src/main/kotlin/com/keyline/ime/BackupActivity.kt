package com.keyline.ime

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.Toast
import com.keyline.R
import java.io.IOException
import java.time.LocalDate
import kotlin.concurrent.thread

/** Saving what Keyline has learned and its settings to a file, and bringing them back from one. */
internal class BackupActivity : Screen() {
    /** Whether the export being saved takes the pinned clips along. */
    private var exportClips = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        exportClips = savedInstanceState?.getBoolean(EXPORT_CLIPS) ?: false
        show(R.string.backup) {
            addView(note(R.string.backup_about))
            addView(backupRows(), inset())
        }
    }

    private fun backupRows(): View = group().apply {
        addView(link(R.string.setup_export, R.string.setup_export_sub) { askToExport() })
        addView(link(R.string.setup_import, R.string.setup_import_sub) {
            // Any type: a file that has been sent around may have lost its own.
            pickFile(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), IMPORT)
        })
    }

    /** Says that the file can be read by anyone, and offers to take the pinned clips (if any) along. */
    private fun askToExport() {
        val clips = CheckBox(this).apply { setText(R.string.setup_export_clips) }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.setup_export)
            .setMessage(R.string.setup_export_confirm)
            .setPositiveButton(R.string.setup_export_action) { _, _ ->
                exportClips = clips.isChecked
                val create = Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/plain")
                    .putExtra(Intent.EXTRA_TITLE, "keyline-${LocalDate.now()}.txt")
                pickFile(create, EXPORT)
            }
            .setNegativeButton(android.R.string.cancel, null)
        if (ClipHistory.get(this).pinned.isNotEmpty()) {
            dialog.setView(FrameLayout(this).apply {
                pad(18, 8, 18, 0)
                addView(clips)
            })
        }
        dialog.show()
    }

    @Suppress("DEPRECATION") // its replacement needs AndroidX
    private fun pickFile(intent: Intent, request: Int) {
        try {
            startActivityForResult(intent.addCategory(Intent.CATEGORY_OPENABLE), request)
        } catch (_: ActivityNotFoundException) {
            say(R.string.setup_no_files)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(EXPORT_CLIPS, exportClips)
    }

    @Deprecated("Its replacement needs AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val file = data?.data ?: return
        if (resultCode != RESULT_OK) return
        when (requestCode) {
            EXPORT -> whenLoaded { export(file) }
            IMPORT -> readBackup(file)
        }
    }

    private fun export(file: Uri) {
        val (words, touch) = Engine.get(this).learnedEverywhere() ?: return
        val clips = if (exportClips) ClipHistory.get(this).pinned else emptyList()
        val text = Backup(Prefs.export(this), touch, words, Shortcuts.get(this).items, clips).write()
        thread(name = "export") {
            val saved = withFile {
                // "wt": the file may be an older, longer one being replaced.
                val out = contentResolver.openOutputStream(file, "wt") ?: throw IOException("no file")
                out.bufferedWriter().use { it.write(text) }
            }
            runOnUiThread { say(if (saved != null) R.string.setup_exported else R.string.setup_export_failed) }
        }
    }

    /** Reads all of the backup before asking whether to use it. */
    private fun readBackup(file: Uri) {
        thread(name = "import") {
            val backup = withFile {
                contentResolver.openInputStream(file)?.bufferedReader()?.use { reader ->
                    // The heading first, so as not to read through some huge other file.
                    val heading = CharArray(Backup.HEADING.length)
                    var n = 0
                    while (n < heading.size) {
                        val read = reader.read(heading, n, heading.size - n)
                        if (read < 0) break
                        n += read
                    }
                    val start = String(heading, 0, n)
                    if (start == Backup.HEADING) Backup.read(start + reader.readText()) else null
                }
            }
            runOnUiThread {
                when {
                    isFinishing || isDestroyed -> {}
                    backup == null -> say(R.string.setup_import_failed)
                    else -> askToImport(backup)
                }
            }
        }
    }

    private fun askToImport(backup: Backup) {
        AlertDialog.Builder(this)
            .setTitle(R.string.setup_import)
            .setMessage(R.string.setup_import_confirm)
            .setPositiveButton(R.string.setup_import_action) { _, _ -> import(backup) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun import(backup: Backup) {
        Prefs.restore(this, backup.settings)
        ClipHistory.get(this).apply {
            restore(backup.clips)
            save()
        }
        Shortcuts.get(this).apply {
            restore(backup.shortcuts)
            save()
        }
        Engine.get(this).replaceLearned(backup.words, backup.touch)
        showChanges()
        whenLoaded { say(R.string.setup_imported) }
    }

    /** What [use] gives, or null if the file can't be read or written: other apps provide them, and fail in their own ways. */
    private fun <T> withFile(use: () -> T): T? = try {
        use()
    } catch (e: IOException) {
        Log.w(TAG, "Could not use the file", e)
        null
    } catch (e: RuntimeException) {
        Log.w(TAG, "Could not use the file", e)
        null
    }

    private fun say(message: Int) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private companion object {
        const val TAG = "Keyline"
        const val EXPORT = 1
        const val IMPORT = 2
        const val EXPORT_CLIPS = "export_clips"
    }
}
