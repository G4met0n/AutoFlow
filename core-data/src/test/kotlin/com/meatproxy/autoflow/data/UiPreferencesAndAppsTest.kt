package com.meatproxy.autoflow.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.meatproxy.autoflow.data.prefs.AndroidInstalledAppCatalog
import com.meatproxy.autoflow.data.prefs.SharedPrefsUiPreferences
import com.meatproxy.autoflow.engine.spi.UiMode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UiPreferencesAndAppsTest {

    @Test
    fun `SharedPrefsUiPreferences defaults to GUIDED and persists LEGACY across instances`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.getSharedPreferences(SharedPrefsUiPreferences.PREFS_NAME, 0).edit().clear().commit()

        val first = SharedPrefsUiPreferences(app)
        assertEquals(UiMode.GUIDED, first.uiMode.value)

        first.setUiMode(UiMode.LEGACY)
        assertEquals(UiMode.LEGACY, first.uiMode.value)

        // New instance simulates app restart
        val second = SharedPrefsUiPreferences(app)
        assertEquals(UiMode.LEGACY, second.uiMode.value)

        second.setUiMode(UiMode.GUIDED)
        assertEquals(UiMode.GUIDED, SharedPrefsUiPreferences(app).uiMode.value)
    }

    @Test
    fun `AndroidInstalledAppCatalog executes cleanly on Robolectric`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val catalog = AndroidInstalledAppCatalog(app)
        val apps = catalog.listLaunchableApps(includeSystem = true)
        assertNotNull(apps)
    }
}
