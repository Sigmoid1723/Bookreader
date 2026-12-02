package com.sigmoid1723.bookreader

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

internal fun Accent.launcherComponent(context: Context): ComponentName =
    ComponentName(context.packageName, "${context.packageName}.Launcher$label")

internal fun updateLauncherIcon(context: Context, selected: Accent) {
    val packages = context.packageManager
    val selectedComponent = selected.launcherComponent(context)
    val changes = Accent.entries.mapNotNull { accent ->
        val component = accent.launcherComponent(context)
        val state = when {
            accent == Accent.GREEN -> if (accent == selected) PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            accent == selected -> PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            else -> PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        }
        (component to state).takeIf { packages.getComponentEnabledSetting(component) != state }
    }
    if (changes.isEmpty()) return

    val flags = PackageManager.DONT_KILL_APP
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        packages.setComponentEnabledSettings(changes.map { (component, state) ->
            PackageManager.ComponentEnabledSetting(component, state, flags)
        })
    } else {
        // Make the new icon available before disabling the previous launcher entry.
        for ((component, state) in changes.sortedBy { it.first != selectedComponent }) {
            packages.setComponentEnabledSetting(component, state, flags)
        }
    }
}
