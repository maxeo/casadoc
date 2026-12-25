package net.maxeo.casadoc.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class AppPermissionTest {
    @Test fun unknownNamesBecomeReadable() {
        assertEquals("Registrazione audio", AppPermission.label("android.permission.RECORD_AUDIO", "registrazione audio"))
        assertEquals("Read apps", AppPermission.label("com.example.READ_APPS", "com.example.READ_APPS"))
        assertEquals("Read apps", AppPermission.label("com.example.READ_APPS", null))
        assertEquals("Messaggi interni dell'app", AppPermission.label("com.example.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION", null))
    }
}
