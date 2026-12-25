package net.maxeo.casadoc.cloud

import java.io.File

/**
 * Per provare l'app senza un server: un indirizzo che finisce per `.trial.test` apre una cartella del telefono dell'app, dentro [home]. I
 * guai si comandano col file `<nome>.txt` accanto alla cartella ([FolderStore.Trouble.read]).
 */
internal object TrialStores {
    val kinds = setOf(RemoteKind.WEBDAV, RemoteKind.S3, RemoteKind.SFTP, RemoteKind.SMB)

    /** La dà l'app di debug appena parte; le prove sul PC la loro. */
    @Volatile var home: File? = null

    fun open(account: RemoteAccount): RemoteStore? {
        val host = account.host
        val home = home ?: File("/data/data/net.maxeo.casadoc/files/trial")
        if (!host.endsWith(".trial.test")) return null
        val name = host.removeSuffix(".trial.test")
        return FolderStore(File(home, name), if (name == "plain") setOf(RemoteFeature.RANGE) else RemoteFeature.entries.toSet(), account) { FolderStore.Trouble.read(File(home, "$name.txt")) }
    }
}
