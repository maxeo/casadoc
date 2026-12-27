package net.maxeo.casadoc.cloud

import android.content.Context
import net.maxeo.casadoc.developer.UnreliableStore
import net.maxeo.casadoc.cloud.oauth.BrowserSignIn
import net.maxeo.casadoc.cloud.s3.S3Store
import net.maxeo.casadoc.cloud.sftp.SftpStore
import net.maxeo.casadoc.cloud.smb.SmbStore
import net.maxeo.casadoc.cloud.webdav.WebDavStore

/** Quello che dà un accesso riuscito nel browser: come chiamare il collegamento, e i campi da conservare. */
class SignedIn(val name: String, val fields: Map<RemoteField, String>)

/** L'accesso dalla pagina di un servizio. */
interface SignIn {
    /** Falso se in questa build manca l'identificativo dell'app: il servizio non si mostra. */
    val ready: Boolean

    /** Apre il browser e aspetta che torni; lancia [RemoteException] se non riesce, e si annulla con la coroutine. */
    suspend fun run(context: Context): SignedIn

    /** Toglie il permesso dal servizio, quando si toglie il collegamento. Usa la rete e blocca il thread; se non riesce non lo dice. */
    fun revoke(account: RemoteAccount) {}
}

/** I servizi che l'app sa usare: l'unico posto da toccare per aggiungerne uno. */
object RemoteStores {
    /** Una riga per servizio. Chi rinnova il suo [RemoteField.TOKEN] dà quello nuovo alla funzione che riceve, che lo conserva. */
    private val services: Map<RemoteKind, (RemoteAccount, (String) -> Unit) -> RemoteStore> = mapOf<RemoteKind, (RemoteAccount, (String) -> Unit) -> RemoteStore>(
        RemoteKind.WEBDAV to { account, _ -> WebDavStore(account) },
        RemoteKind.S3 to { account, _ -> S3Store(account) },
        RemoteKind.SFTP to { account, _ -> SftpStore(account) },
        RemoteKind.SMB to { account, _ -> SmbStore(account) },
    ) + BrowserSignIn.all.mapValues { (_, it) -> it::open }

    /** Una riga per ogni servizio con [RemoteKind.signIn]. */
    private val signIns: Map<RemoteKind, SignIn> = BrowserSignIn.all

    /** Quelli da proporre in «Aggiungi collegamento». */
    val available: List<RemoteKind> get() = RemoteKind.entries.filter { it in TrialStores.kinds || it in services && (!it.signIn || signIns[it]?.ready == true) }

    fun signIn(kind: RemoteKind): SignIn? = signIns[kind]

    /** Il posto di [account], ancora da collegare; [onToken] conserva un token rinnovato. */
    fun open(account: RemoteAccount, onToken: (String) -> Unit = {}): RemoteStore =
        (TrialStores.open(account) ?: services[account.kind]?.invoke(account, onToken))?.let(::UnreliableStore) ?: throw RemoteException(RemoteProblem.UNSUPPORTED, "${account.kind} non agganciato")
}
