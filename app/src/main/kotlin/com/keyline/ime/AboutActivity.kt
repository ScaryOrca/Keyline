package com.keyline.ime

import android.content.Context
import android.os.Bundle
import com.keyline.R
import java.text.DateFormat
import java.util.Date

/** The version, and whose work the keyboard is made with. */
internal class AboutActivity : Screen() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Our own package is always there. When it was installed tells one build of a version from another.
        val time = packageManager.getPackageInfo(packageName, 0).lastUpdateTime
        val installed = DateFormat.getDateTimeInstance().format(Date(time))
        show(R.string.about) {
            addView(row().apply {
                val version = getString(R.string.about_version, version(context))
                addView(titled(version) { getString(R.string.about_installed, installed) }, fill())
            }, inset(bottom = 8))
            addView(note(R.string.about_private))
            addView(header(R.string.about_credits))
            addView(note(R.string.setup_credits))
        }
    }

    companion object {
        fun version(c: Context): String = c.packageManager.getPackageInfo(c.packageName, 0).versionName.orEmpty()

        fun summary(c: Context): String = c.getString(R.string.about_sub, version(c))
    }
}
