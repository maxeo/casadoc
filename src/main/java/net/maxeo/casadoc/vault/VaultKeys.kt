package net.maxeo.casadoc.vault

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import java.security.MessageDigest

/** Quanto è comoda e quanto protegge; [word] è com'è scritto nel file. */
enum class VaultLevel(internal val word: String) { EASY("easy"), RECOMMENDED("recommended"), MAXIMUM("maximum") }

/** La chiave della cassaforte chiusa da quella che sta nel Keystore, chiamata [alias]; in Massima prima la chiude la password. */
class PhoneEnvelope internal constructor(val alias: String, val nonce: ByteArray, internal val sealed: ByteArray, internal val password: PasswordNumbers?) {
    /** In Massima, solo da aperta e mai scritta: la chiave ancora chiusa dalla password. Con lei si controlla una password senza richiedere l'impronta. */
    internal var inner: ByteArray? = null
}

/** La stessa chiave, chiusa dal codice di recupero. */
internal class CodeEnvelope(val salt: ByteArray, val sealed: ByteArray)

/**
 * Il file `keys`: come si apre la cassaforte. Non è segreto e si legge anche da chiusa. [previous] c'è solo mentre si cambia la chiave: è
 * quella di prima, chiusa con la nuova, finché tutte le schede non sono riscritte.
 */
class VaultKeys internal constructor(
    val id: String, internal val revision: Long, val level: VaultLevel,
    /** Null in una copia di sicurezza che ha il codice: su un altro telefono non servirebbe. */
    val phone: PhoneEnvelope?,
    internal val code: CodeEnvelope?, internal val previous: ByteArray? = null,
) {
    val hasCode get() = code != null

    /** Se passando a [level] la chiave del telefono resta. Verso Massima no: una busta vecchia si aprirebbe ancora senza la password. */
    fun keeps(level: VaultLevel) = phone != null && level != VaultLevel.MAXIMUM

    internal fun with(revision: Long = this.revision, level: VaultLevel = this.level, phone: PhoneEnvelope? = this.phone, code: CodeEnvelope? = this.code, previous: ByteArray? = this.previous) =
        VaultKeys(id, revision, level, phone, code, previous)

    // l'impronta in fondo non protegge da chi vuole ingannare: riconosce una copia rovinata, e allora si usa l'altra
    internal fun bytes(): ByteArray {
        val body = Json.write(JsonObject("format" to JsonText(FORMAT), "version" to JsonNumber(VERSION), "id" to JsonText(id), "revision" to JsonNumber(revision), "level" to JsonText(level.word),
            "phone" to phone?.let { p ->
                JsonObject("alias" to JsonText(p.alias), "nonce" to JsonText(p.nonce.base64()), "sealed" to JsonText(p.sealed.base64()), "password" to p.password?.let {
                    JsonObject("memory" to JsonNumber(it.memory.toLong()), "passes" to JsonNumber(it.passes.toLong()), "lanes" to JsonNumber(it.lanes.toLong()), "salt" to JsonText(it.salt.base64()))
                })
            },
            "code" to code?.let { JsonObject("salt" to JsonText(it.salt.base64()), "sealed" to JsonText(it.sealed.base64())) },
            "previous" to previous?.let { JsonText(it.base64()) }))
        return (body + sum(body) + "\n").toByteArray()
    }

    internal companion object {
        const val VERSION = 1L
        private const val FORMAT = "casadoc-vault"
        private val ID = Regex("[A-Za-z0-9-]{8,64}")

        private fun sum(body: String) = MessageDigest.getInstance("SHA-256").digest(body.toByteArray()).joinToString("") { "%02x".format(it) }

        /** Un nome a caso scritto da qui: non può uscire dalla sua cartella. */
        fun validId(id: String) = ID.matches(id)

        /** Null se è rovinato; se è di una versione più nuova lancia [VaultProblem.NEWER], anche se il resto non si capisce. */
        fun parse(bytes: ByteArray): VaultKeys? {
            val text = String(bytes).trimEnd()
            val body = text.dropLast(64)
            if (sum(body) != text.takeLast(64)) return null
            return try {
                val o = Json.parse(body) as JsonObject
                if (o["format"].text != FORMAT) return null
                if (o.number("version") != VERSION) throw VaultException(VaultProblem.NEWER)
                fun JsonObject.bytes(name: String) = this[name].text!!.unbase64()
                VaultKeys(o["id"].text!!.also { require(validId(it)) }, o.number("revision"), VaultLevel.entries.first { it.word == o["level"].text },
                    (o["phone"] as? JsonObject)?.let { p ->
                        PhoneEnvelope(p["alias"].text!!, p.bytes("nonce"), p.bytes("sealed"), (p["password"] as? JsonObject)?.let {
                            PasswordNumbers(it.number("memory").toInt(), it.number("passes").toInt(), it.number("lanes").toInt(), it.bytes("salt")).also { n -> require(n.sane) }
                        })
                    },
                    (o["code"] as? JsonObject)?.let { CodeEnvelope(it.bytes("salt"), it.bytes("sealed")) }, o["previous"].text?.unbase64())
            } catch (e: VaultException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }
}

internal fun JsonObject.number(name: String): Long = (this[name] as JsonNumber).raw.toLong()
