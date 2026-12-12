package com.sigmoid1723.bookreader

import android.app.Activity
import android.app.ActivityManager.TaskDescription
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
import android.content.pm.PackageManager.DONT_KILL_APP
import android.os.Build
import android.util.Log
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

// The original aliases remain the System variants so existing shortcuts keep working.
// Their adaptive layers follow uiMode even when Bookreader is not running.
internal enum class LauncherIcon(val accent: Accent, val mode: DisplayMode, @DrawableRes val resource: Int) {
    Pine(Accent.GREEN, DisplayMode.SYSTEM, R.mipmap.ic_launcher),
    PineLight(Accent.GREEN, DisplayMode.LIGHT, R.mipmap.ic_launcher_light),
    PineDark(Accent.GREEN, DisplayMode.DARK, R.mipmap.ic_launcher_dark),
    Teal(Accent.TEAL, DisplayMode.SYSTEM, R.mipmap.ic_launcher_teal),
    TealLight(Accent.TEAL, DisplayMode.LIGHT, R.mipmap.ic_launcher_teal_light),
    TealDark(Accent.TEAL, DisplayMode.DARK, R.mipmap.ic_launcher_teal_dark),
    Indigo(Accent.BLUE, DisplayMode.SYSTEM, R.mipmap.ic_launcher_indigo),
    IndigoLight(Accent.BLUE, DisplayMode.LIGHT, R.mipmap.ic_launcher_indigo_light),
    IndigoDark(Accent.BLUE, DisplayMode.DARK, R.mipmap.ic_launcher_indigo_dark),
    Plum(Accent.PURPLE, DisplayMode.SYSTEM, R.mipmap.ic_launcher_plum),
    PlumLight(Accent.PURPLE, DisplayMode.LIGHT, R.mipmap.ic_launcher_plum_light),
    PlumDark(Accent.PURPLE, DisplayMode.DARK, R.mipmap.ic_launcher_plum_dark),
    Crimson(Accent.CRIMSON, DisplayMode.SYSTEM, R.mipmap.ic_launcher_crimson),
    CrimsonLight(Accent.CRIMSON, DisplayMode.LIGHT, R.mipmap.ic_launcher_crimson_light),
    CrimsonDark(Accent.CRIMSON, DisplayMode.DARK, R.mipmap.ic_launcher_crimson_dark),
    Walnut(Accent.SEPIA, DisplayMode.SYSTEM, R.mipmap.ic_launcher_walnut),
    WalnutLight(Accent.SEPIA, DisplayMode.LIGHT, R.mipmap.ic_launcher_walnut_light),
    WalnutDark(Accent.SEPIA, DisplayMode.DARK, R.mipmap.ic_launcher_walnut_dark),
    Olive(Accent.OLIVE, DisplayMode.SYSTEM, R.mipmap.ic_launcher_olive),
    OliveLight(Accent.OLIVE, DisplayMode.LIGHT, R.mipmap.ic_launcher_olive_light),
    OliveDark(Accent.OLIVE, DisplayMode.DARK, R.mipmap.ic_launcher_olive_dark),
    Slate(Accent.CHARCOAL, DisplayMode.SYSTEM, R.mipmap.ic_launcher_slate),
    SlateLight(Accent.CHARCOAL, DisplayMode.LIGHT, R.mipmap.ic_launcher_slate_light),
    SlateDark(Accent.CHARCOAL, DisplayMode.DARK, R.mipmap.ic_launcher_slate_dark);

    fun component(context: Context) = ComponentName(context, "${context.packageName}.launcher.$name")
}

internal val Appearance.launcherIcon: LauncherIcon
    get() = LauncherIcon.entries.single { it.accent == accent && it.mode == theme }

// One writer per application. Conflate rapid choices and keep package-manager IPC off the UI thread.
internal class LauncherIcons(private val context: Context) {
    private val requests = MutableStateFlow<LauncherIcon?>(null)

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            requests.filterNotNull().collect { icon ->
                try {
                    select(icon)
                } catch (e: RuntimeException) {
                    Log.w("LauncherIcons", "Launcher rejected icon change", e)
                    requests.compareAndSet(icon, null)
                }
            }
        }
    }

    fun request(icon: LauncherIcon) {
        requests.value = icon
    }

    private fun select(icon: LauncherIcon) {
        val pm = context.packageManager
        val changes = LauncherIcon.entries.mapNotNull { candidate ->
            val component = candidate.component(context)
            val enabled = when (pm.getComponentEnabledSetting(component)) {
                COMPONENT_ENABLED_STATE_DEFAULT -> candidate == LauncherIcon.Pine
                COMPONENT_ENABLED_STATE_ENABLED -> true
                else -> false
            }
            val wanted = candidate == icon
            if (enabled == wanted) null else component to
                if (wanted) COMPONENT_ENABLED_STATE_ENABLED else COMPONENT_ENABLED_STATE_DISABLED
        }
        if (changes.isEmpty()) return
        if (Build.VERSION.SDK_INT >= 33) {
            pm.setComponentEnabledSettings(changes.map { (component, state) ->
                PackageManager.ComponentEnabledSetting(component, state, DONT_KILL_APP)
            })
        } else {
            // Older Android has no batch operation. Never disable the last working entry.
            for ((component, state) in changes.sortedByDescending { it.second == COMPONENT_ENABLED_STATE_ENABLED }) {
                pm.setComponentEnabledSetting(component, state, DONT_KILL_APP)
            }
        }
    }
}

@Suppress("DEPRECATION")
internal fun Activity.applyBookIcon(appearance: Appearance) {
    val icon = appearance.launcherIcon
    (application as BookreaderApp).launcherIcons.request(icon)
    val label = applicationInfo.loadLabel(packageManager).toString()
    setTaskDescription(when {
        Build.VERSION.SDK_INT >= 33 -> TaskDescription.Builder().setLabel(label).setIcon(icon.resource).build()
        Build.VERSION.SDK_INT >= 28 -> TaskDescription(label, icon.resource)
        else -> TaskDescription(label, getDrawable(icon.resource)?.toBitmap(96, 96))
    })
}

@Composable
internal fun LauncherPreview(icon: LauncherIcon, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val drawable = remember(context, icon, LocalConfiguration.current.uiMode) {
        requireNotNull(context.getDrawable(icon.resource))
    }
    Canvas(modifier) {
        drawable.setBounds(0, 0, size.width.toInt(), size.height.toInt())
        drawable.draw(drawContext.canvas.nativeCanvas)
    }
}
