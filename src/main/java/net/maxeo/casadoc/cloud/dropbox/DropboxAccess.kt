package net.maxeo.casadoc.cloud.dropbox

import net.maxeo.casadoc.cloud.oauth.Api
import net.maxeo.casadoc.cloud.oauth.OAuthService
import net.maxeo.casadoc.cloud.oauth.Request
import net.maxeo.casadoc.format.text

/** Come si entra in Dropbox. */
object DropboxAccess {
    /** Con PKCE Dropbox ammette uno schema dell'app; «offline» è il token duraturo. */
    fun service(clientId: String, redirect: String) = OAuthService(
        clientId, "https://www.dropbox.com/oauth2/authorize", "https://api.dropboxapi.com/oauth2/token", redirect,
        "account_info.read files.metadata.read files.metadata.write files.content.read files.content.write", mapOf("token_access_type" to "offline"),
    )

    fun name(api: Api): String? =
        api.json(Request("POST", "https://api.dropboxapi.com/2/users/get_current_account", mapOf("Content-Type" to "application/json"), "null".toByteArray(), again = true))["email"].text

    /** Vuole un token di accesso, e spegne anche quello duraturo che lo ha dato. */
    fun revocation(access: String) = Request("POST", "https://api.dropboxapi.com/2/auth/token/revoke", mapOf("Authorization" to "Bearer $access", "Content-Type" to "application/json"), "null".toByteArray())
}
