package net.maxeo.casadoc.cloud

import net.maxeo.casadoc.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteStoresTest {
    @Test fun withoutTheAppIdTheServiceIsNotOffered() {
        val ids = mapOf(RemoteKind.GOOGLE_DRIVE to BuildConfig.CLOUD_GOOGLE_CLIENT_ID, RemoteKind.DROPBOX to BuildConfig.CLOUD_DROPBOX_APP_KEY, RemoteKind.ONEDRIVE to BuildConfig.CLOUD_ONEDRIVE_CLIENT_ID)
        assertEquals(RemoteKind.entries.filter { it.signIn }.toSet(), ids.keys)
        for ((kind, id) in ids) assertEquals("$kind", id.isNotEmpty(), kind in RemoteStores.available)
    }
}
