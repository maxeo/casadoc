package net.maxeo.casadoc.cloud.oauth

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import net.maxeo.casadoc.BuildConfig
import net.maxeo.casadoc.cloud.RemoteAccount
import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteField
import net.maxeo.casadoc.cloud.RemoteKind
import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.cloud.RemoteStore
import net.maxeo.casadoc.cloud.SignIn
import net.maxeo.casadoc.cloud.SignedIn
import net.maxeo.casadoc.cloud.dropbox.DropboxAccess
import net.maxeo.casadoc.cloud.dropbox.DropboxStore
import net.maxeo.casadoc.cloud.google.DriveAccess
import net.maxeo.casadoc.cloud.google.DriveStore
import net.maxeo.casadoc.cloud.onedrive.OneDriveAccess
import net.maxeo.casadoc.cloud.onedrive.OneDriveStore

/** L'accesso a un servizio dal browser e i suoi collegamenti. Nel campo TOKEN c'è solo il token duraturo. */
class BrowserSignIn private constructor(
    private val service: OAuthService,
    private val store: (OAuthSession) -> RemoteStore,
    private val name: (Api) -> String?,
    /** Come si toglie il permesso; null se il servizio non ha modo. */
    private val revocation: ((OAuthSession, String) -> Request)?,
) : SignIn {
    override val ready: Boolean get() = service.clientId.isNotEmpty()

    override suspend fun run(context: Context): SignedIn {
        if (!ready) throw RemoteException(RemoteProblem.UNSUPPORTED, "manca l'identificativo dell'app")
        val authorization = Authorization(service)
        val returned = SignInActivity.open(context, authorization.url)
        return runInterruptible(Dispatchers.IO) {
            var token = authorization.finish(returned).refresh!!
            val who = try {
                name(Api(OAuthSession(service, token) { token = it }, { "" }, { false }, { RemoteProblem.BROKEN }))
            } catch (_: RemoteException) {
                // l'accesso è riuscito: per un nome che manca non si rifà
                null
            }
            SignedIn(who.orEmpty(), mapOf(RemoteField.TOKEN to token))
        }
    }

    override fun revoke(account: RemoteAccount) {
        val token = account.fields[RemoteField.TOKEN] ?: return
        val session = OAuthSession(service, token) {}
        try {
            Http.send(revocation?.invoke(session, token) ?: return).close()
        } catch (_: RemoteException) {
            // senza rete o già tolto: il token sparisce comunque dal telefono
        }
    }

    fun open(account: RemoteAccount, onToken: (String) -> Unit): RemoteStore = store(OAuthSession(service, account.fields[RemoteField.TOKEN].orEmpty(), onToken))

    companion object {
        // un accesso solo per tutti: il servizio si riconosce dallo stato, il percorso serve a registrarlo
        private const val SCHEME = BuildConfig.APPLICATION_ID

        val all: Map<RemoteKind, BrowserSignIn> = mapOf(
            RemoteKind.GOOGLE_DRIVE to BrowserSignIn(
                DriveAccess.service(BuildConfig.CLOUD_GOOGLE_CLIENT_ID, "$SCHEME:/oauth2redirect", if (BuildConfig.CLOUD_GOOGLE_SCOPE == "drive.file") DriveAccess.PICKED else DriveAccess.ALL),
                { DriveStore(it) }, DriveAccess::name, { _, token -> DriveAccess.revocation(token) },
            ),
            RemoteKind.DROPBOX to BrowserSignIn(
                DropboxAccess.service(BuildConfig.CLOUD_DROPBOX_APP_KEY, "$SCHEME://oauth/dropbox"), { DropboxStore(it) }, DropboxAccess::name,
                { session, _ -> DropboxAccess.revocation(session.token()) },
            ),
            RemoteKind.ONEDRIVE to BrowserSignIn(OneDriveAccess.service(BuildConfig.CLOUD_ONEDRIVE_CLIENT_ID, "$SCHEME://oauth/onedrive"), { OneDriveStore(it) }, OneDriveAccess::name, null),
        )
    }
}
