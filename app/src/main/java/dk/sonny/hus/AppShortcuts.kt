package dk.sonny.hus

import android.content.Context
import android.content.Intent

/** Buttons that open other apps on the phone, for devices Hus can't control directly. */
object AppShortcuts {
    data class Shortcut(val label: String, val packageName: String)

    // App names (start of the name) to look for. Add more here, e.g. "Roborock".
    private val WANTED = listOf("BSK")

    fun find(context: Context): List<Shortcut> {
        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(launcher, 0)
            .mapNotNull { info ->
                val label = info.loadLabel(pm).toString()
                if (WANTED.any { label.startsWith(it, ignoreCase = true) }) Shortcut(label, info.activityInfo.packageName) else null
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label }
    }

    fun open(context: Context, packageName: String) {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
