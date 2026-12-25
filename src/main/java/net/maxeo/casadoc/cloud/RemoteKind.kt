package net.maxeo.casadoc.cloud

/** Che cosa si chiede per collegarsi; [secret] non si mostra e si conserva cifrato. */
enum class RemoteField(val secret: Boolean = false) { ADDRESS, PORT, USER, PASSWORD(true), PRIVATE_KEY(true), PASSPHRASE(true), SHARE, DOMAIN, BUCKET, REGION, ACCESS_KEY, SECRET_KEY(true), FOLDER, TOKEN(true) }

/** I servizi: quelli con [signIn] si collegano dalla pagina del servizio nel browser, gli altri coi campi. */
enum class RemoteKind(val required: List<RemoteField>, val optional: List<RemoteField> = emptyList(), val signIn: Boolean = false) {
    WEBDAV(listOf(RemoteField.ADDRESS, RemoteField.USER, RemoteField.PASSWORD), listOf(RemoteField.FOLDER)),
    S3(listOf(RemoteField.ADDRESS, RemoteField.BUCKET, RemoteField.ACCESS_KEY, RemoteField.SECRET_KEY), listOf(RemoteField.REGION, RemoteField.FOLDER)),
    SFTP(listOf(RemoteField.ADDRESS, RemoteField.USER), listOf(RemoteField.PORT, RemoteField.PASSWORD, RemoteField.PRIVATE_KEY, RemoteField.PASSPHRASE, RemoteField.FOLDER)),
    SMB(listOf(RemoteField.ADDRESS, RemoteField.SHARE), listOf(RemoteField.PORT, RemoteField.USER, RemoteField.PASSWORD, RemoteField.DOMAIN, RemoteField.FOLDER)),
    GOOGLE_DRIVE(emptyList(), signIn = true),
    DROPBOX(emptyList(), signIn = true),
    ONEDRIVE(emptyList(), signIn = true),
}

/** Un collegamento salvato. [trusted] è l'impronta del server accettata dall'utente (chiave SSH o certificato fatto in casa). */
data class RemoteAccount(val id: String, val kind: RemoteKind, val name: String, val fields: Map<RemoteField, String>, val trusted: String? = null) {
    // coi campi ci sarebbero anche i segreti, e un registro si fa presto a scriverlo
    override fun toString() = "$kind $id"
}

/** Il server di un collegamento, senza schema, porta e percorso; vuoto per i servizi con l'accesso nel browser. */
val RemoteAccount.host: String get() = fields[RemoteField.ADDRESS].orEmpty().substringAfter("://").substringBefore('/').substringAfterLast('@').let { h ->
    // la porta, non i due punti di un indirizzo IPv6
    if (h.startsWith("[")) h.substringBefore(']') + "]" else if (h.count { it == ':' } == 1) h.substringBefore(':') else h
}
