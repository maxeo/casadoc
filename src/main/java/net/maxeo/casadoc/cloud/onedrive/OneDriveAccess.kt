package net.maxeo.casadoc.cloud.onedrive

import net.maxeo.casadoc.cloud.oauth.Api
import net.maxeo.casadoc.cloud.oauth.OAuthService
import net.maxeo.casadoc.cloud.oauth.Request
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.text

/** Come si entra in OneDrive: account personali e di lavoro con lo stesso identificativo («common»). */
object OneDriveAccess {
    /** Files.ReadWrite e non Files.ReadWrite.All: il secondo, nelle aziende, di solito vuole l'amministratore. */
    fun service(clientId: String, redirect: String) = OAuthService(
        clientId, "https://login.microsoftonline.com/common/oauth2/v2.0/authorize", "https://login.microsoftonline.com/common/oauth2/v2.0/token", redirect,
        "https://graph.microsoft.com/Files.ReadWrite offline_access", mapOf("prompt" to "select_account"),
    )

    /** Il nome del proprietario sta già nel disco: non serve chiedere anche il profilo. */
    fun name(api: Api): String? {
        val owner = (api.json(Request("GET", "https://graph.microsoft.com/v1.0/me/drive?\$select=owner"))["owner"] as? JsonObject)?.get("user") as? JsonObject
        return owner?.get("email").text ?: owner?.get("displayName").text
    }
}
