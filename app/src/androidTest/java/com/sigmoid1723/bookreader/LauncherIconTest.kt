package com.sigmoid1723.bookreader

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 26)
class LauncherIconTest {
    private fun icon(night: Int, variant: LauncherIcon = LauncherIcon.Pine): AdaptiveIconDrawable {
        val config = Configuration(app.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
        }
        return app.createConfigurationContext(config).getDrawable(variant.resource) as AdaptiveIconDrawable
    }

    private fun Drawable.render(): Bitmap {
        val bitmap = Bitmap.createBitmap(108, 108, Bitmap.Config.ARGB_8888)
        setBounds(0, 0, bitmap.width, bitmap.height)
        draw(Canvas(bitmap))
        return bitmap
    }

    @Test fun fixedEditionsIgnorePhoneModeAndSystemFollowsIt() {
        val art = mutableListOf<Bitmap>()
        for (accent in Accent.entries) {
            val choice = Appearance(accent = accent)
            val light = choice.copy(theme = DisplayMode.LIGHT).launcherIcon
            val dark = choice.copy(theme = DisplayMode.DARK).launcherIcon
            val system = choice.copy(theme = DisplayMode.SYSTEM).launcherIcon
            val day = icon(Configuration.UI_MODE_NIGHT_NO, light)
            val night = icon(Configuration.UI_MODE_NIGHT_YES, dark)
            assertFalse(day.background.render().sameAs(night.background.render()))
            assertFalse(day.foreground.render().sameAs(night.foreground.render()))
            for (mode in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
                assertTrue(day.render().sameAs(icon(mode, light).render()))
                assertTrue(night.render().sameAs(icon(mode, dark).render()))
                val expected = if (mode == Configuration.UI_MODE_NIGHT_YES) night else day
                assertTrue(expected.render().sameAs(icon(mode, system).render()))
            }
            for (edition in listOf(day, night)) {
                val foreground = edition.foreground.render()
                assertTrue("Duplicate art for $accent", art.none { it.sameAs(foreground) })
                art.add(foreground)
            }
        }
    }

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BookreaderApp

    private fun awaitLauncher(icon: LauncherIcon) {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(app.packageName)
        val deadline = SystemClock.elapsedRealtime() + 10_000
        while (SystemClock.elapsedRealtime() < deadline) {
            val info = app.packageManager.queryIntentActivities(launcher, 0).singleOrNull()?.activityInfo
            if (info?.name == icon.component(app).className && info.icon == icon.resource &&
                info.targetActivity == LauncherActivity::class.java.name) return
            SystemClock.sleep(25)
        }
        error("Expected one launcher entry for $icon")
    }

    private fun select(icon: LauncherIcon) {
        app.launcherIcons.request(icon)
        awaitLauncher(icon)
    }

    @Test fun switchingAccentsAndModesKeepsOneLauncher() {
        val original = Appearance.load(app).launcherIcon
        try {
            LauncherIcon.entries.forEach(::select)
        } finally {
            select(original)
        }
    }

    @Test fun restoringSavedIconAtLaunchKeepsLibraryOpen() {
        val original = Appearance.load(app).launcherIcon
        val stale = LauncherIcon.entries.first { it != original }
        try {
            select(stale)
            app.startActivity(Intent.makeMainActivity(stale.component(app)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            awaitLauncher(original)
            // Android delivers the disabled-component event after the package change.
            SystemClock.sleep(1800)
            instrumentation.runOnMainSync {
                val library = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>().single()
                assertFalse(library.isFinishing)
                library.finish()
            }
        } finally {
            select(original)
        }
    }

    @Test @SdkSuppress(minSdkVersion = 33)
    fun themedIconKeepsTheSpineOpen() {
        for (variant in LauncherIcon.entries) {
            val mask = requireNotNull(icon(Configuration.UI_MODE_NIGHT_NO, variant).monochrome).render()
            fun opaque(x: Int) = mask.getPixel(x, 62) ushr 24 > 127
            assertTrue(opaque(40))
            assertFalse(opaque(54))
            assertTrue(opaque(70))
        }
    }
}
