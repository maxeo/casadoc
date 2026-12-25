package net.maxeo.casadoc.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppStoreTest {
    private val stores = setOf("com.android.vending", "org.fdroid.fdroid")

    private fun of(installer: String?) = AppStore.of(installer) { it in stores }

    @Test fun theStoreIsTheOneThatInstalledIt() {
        assertEquals("com.android.vending", of("com.android.vending"))
        assertEquals("org.fdroid.fdroid", of("org.fdroid.fdroid"))
        assertEquals("market://details?id=a.b", AppStore.address("a.b"))
    }

    @Test fun withoutAStoreThereIsNothingToOpen() {
        // da un apk: nessuno, o l'installatore di Android, che non ha pagine
        assertNull(of(null))
        assertNull(of(""))
        assertNull(of("com.google.android.packageinstaller"))
    }
}
