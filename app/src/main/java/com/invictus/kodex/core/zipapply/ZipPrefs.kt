package com.invictus.kodex.core.zipapply

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Which project "just replace files" mode writes to. */
enum class ZipProjectMode { AUTO, LAST, ASK }

/** Apply-zip settings. SharedPreferences (synchronous), Compose state so Settings recomposes. */
object ZipPrefs {
    const val PREFS = "zip_apply"
    const val KEY_ENABLED = "zip_enabled"
    const val KEY_INSTANT = "zip_instant"
    const val KEY_OPEN_GIT = "zip_open_git"
    const val KEY_PROJECT_MODE = "zip_project_mode"
    const val KEY_AUTO_STAGE = "zip_auto_stage"
    const val KEY_DELETE_AFTER = "zip_delete_after"
    const val KEY_COLLAPSE_LIST = "zip_collapse_list"
    private const val ACTIVITY = "com.invictus.kodex.feature.zipapply.ZipApplyActivity"

    var enabled by mutableStateOf(true)
        private set
    var instant by mutableStateOf(false)
        private set
    var openGit by mutableStateOf(false)
        private set
    var autoStage by mutableStateOf(false)
        private set
    var deleteAfter by mutableStateOf(false)
        private set
    var collapseList by mutableStateOf(false)
        private set
    var projectMode by mutableStateOf(ZipProjectMode.AUTO)
        private set

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun init(context: Context) {
        val p = prefs(context)
        enabled = p.getBoolean(KEY_ENABLED, true)
        instant = p.getBoolean(KEY_INSTANT, false)
        openGit = p.getBoolean(KEY_OPEN_GIT, false)
        projectMode = ZipProjectMode.entries.firstOrNull { it.name == p.getString(KEY_PROJECT_MODE, null) }
            ?: ZipProjectMode.AUTO
        autoStage = p.getBoolean(KEY_AUTO_STAGE, false)
        deleteAfter = p.getBoolean(KEY_DELETE_AFTER, false)
        collapseList = p.getBoolean(KEY_COLLAPSE_LIST, false)
        syncShareEntry(context)
    }

    fun setEnabled(context: Context, value: Boolean) {
        enabled = value
        prefs(context).edit().putBoolean(KEY_ENABLED, value).apply()
        syncShareEntry(context)
    }

    fun setInstant(context: Context, value: Boolean) {
        instant = value
        prefs(context).edit().putBoolean(KEY_INSTANT, value).apply()
    }

    fun setOpenGit(context: Context, value: Boolean) {
        openGit = value
        prefs(context).edit().putBoolean(KEY_OPEN_GIT, value).apply()
    }

    fun setAutoStage(context: Context, value: Boolean) {
        autoStage = value
        prefs(context).edit().putBoolean(KEY_AUTO_STAGE, value).apply()
    }

    fun setDeleteAfter(context: Context, value: Boolean) {
        deleteAfter = value
        prefs(context).edit().putBoolean(KEY_DELETE_AFTER, value).apply()
    }

    fun setCollapseList(context: Context, value: Boolean) {
        collapseList = value
        prefs(context).edit().putBoolean(KEY_COLLAPSE_LIST, value).apply()
    }

    fun setProjectMode(context: Context, value: ZipProjectMode) {
        projectMode = value
        prefs(context).edit().putString(KEY_PROJECT_MODE, value.name).apply()
    }

    /** Off = Kodex disappears from the share / "Open with" list for zips. */
    private fun syncShareEntry(context: Context) {
        val state = if (enabled) PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        val component = ComponentName(context.packageName, ACTIVITY)
        val pm = context.packageManager
        if (pm.getComponentEnabledSetting(component) != state) {
            pm.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
        }
    }
}
