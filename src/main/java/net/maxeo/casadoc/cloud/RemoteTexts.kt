package net.maxeo.casadoc.cloud

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText

/** Le parole per servizi, campi e guai dei collegamenti. */
object RemoteTexts {
    fun of(e: RemoteException) = UiText(when (e.problem) {
        RemoteProblem.AUTH -> R.string.cloud_problem_auth
        RemoteProblem.FORBIDDEN -> R.string.cloud_problem_forbidden
        RemoteProblem.NOT_FOUND -> R.string.cloud_problem_not_found
        RemoteProblem.EXISTS -> R.string.cloud_problem_exists
        RemoteProblem.CONFLICT -> R.string.cloud_problem_conflict
        RemoteProblem.OFFLINE -> R.string.cloud_problem_offline
        RemoteProblem.CERTIFICATE -> R.string.cloud_problem_certificate
        RemoteProblem.FULL -> R.string.cloud_problem_full
        RemoteProblem.BUSY -> R.string.cloud_problem_busy
        RemoteProblem.UNSUPPORTED -> R.string.cloud_problem_unsupported
        RemoteProblem.BROKEN -> R.string.cloud_problem_broken
    })

    /** Il nome del servizio; quelli propri non si traducono. */
    fun name(kind: RemoteKind) = when (kind) {
        RemoteKind.WEBDAV -> "WebDAV"
        RemoteKind.S3 -> "S3"
        RemoteKind.SFTP -> "SFTP"
        RemoteKind.SMB -> "SMB"
        RemoteKind.GOOGLE_DRIVE -> "Google Drive"
        RemoteKind.DROPBOX -> "Dropbox"
        RemoteKind.ONEDRIVE -> "OneDrive"
        else -> kind.name
    }

    /** Che cosa ci si collega, detto semplice. */
    fun about(kind: RemoteKind) = UiText(when (kind) {
        RemoteKind.WEBDAV -> R.string.cloud_about_webdav
        RemoteKind.S3 -> R.string.cloud_about_s3
        RemoteKind.SFTP -> R.string.cloud_about_sftp
        RemoteKind.SMB -> R.string.cloud_about_smb
        else -> R.string.cloud_about_sign_in
    })

    fun label(field: RemoteField) = when (field) {
        RemoteField.ADDRESS -> R.string.cloud_field_address
        RemoteField.PORT -> R.string.cloud_field_port
        RemoteField.USER -> R.string.cloud_field_user
        RemoteField.PASSWORD -> R.string.cloud_field_password
        RemoteField.PRIVATE_KEY -> R.string.cloud_field_private_key
        RemoteField.PASSPHRASE -> R.string.cloud_field_passphrase
        RemoteField.SHARE -> R.string.cloud_field_share
        RemoteField.DOMAIN -> R.string.cloud_field_domain
        RemoteField.BUCKET -> R.string.cloud_field_bucket
        RemoteField.REGION -> R.string.cloud_field_region
        RemoteField.ACCESS_KEY -> R.string.cloud_field_access_key
        RemoteField.SECRET_KEY -> R.string.cloud_field_secret_key
        RemoteField.FOLDER -> R.string.cloud_field_folder
        RemoteField.TOKEN -> R.string.cloud_field_token
    }
}
