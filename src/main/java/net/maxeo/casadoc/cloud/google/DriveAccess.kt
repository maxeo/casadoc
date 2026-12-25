package net.maxeo.casadoc.cloud.google

import net.maxeo.casadoc.cloud.oauth.Api
import net.maxeo.casadoc.cloud.oauth.Http
import net.maxeo.casadoc.cloud.oauth.OAuthService
import net.maxeo.casadoc.cloud.oauth.Request
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.text

/** Come si entra in Google Drive. */
object DriveAccess {
    /** Tutto Drive: Google vuole la sua verifica, e finché non c'è avvisa chi entra e si ferma a 100 persone. */
    const val ALL = "https://www.googleapis.com/auth/drive"

    /** Solo i file creati dall'app o scelti nella pagina di Google: nessuna verifica. */
    const val PICKED = "https://www.googleapis.com/auth/drive.file"

    /** [redirect] funziona solo se nel client Android è acceso «Enable custom URI scheme» (CLOUD-REGISTRAZIONE.md). */
    fun service(clientId: String, redirect: String, scope: String) = OAuthService(
        clientId, "https://accounts.google.com/o/oauth2/v2/auth", "https://oauth2.googleapis.com/token", redirect, scope,
        // con «consent» si ha sempre un token duraturo; col permesso ristretto la stessa pagina fa anche scegliere i file
        mapOf("access_type" to "offline", "prompt" to "consent") +
            if (scope == PICKED) mapOf("trigger_onepick" to "true", "allow_multiple" to "true", "allow_folder_selection" to "true") else emptyMap(),
    )

    /** L'indirizzo dell'utente, per dare un nome al collegamento. */
    fun name(api: Api): String? {
        val user = api.json(Request("GET", "https://www.googleapis.com/drive/v3/about?fields=user(displayName,emailAddress)"))["user"] as? JsonObject
        return user?.get("emailAddress").text ?: user?.get("displayName").text
    }

    fun revocation(token: String): Request = Http.form("https://oauth2.googleapis.com/revoke", "token" to token)
}
