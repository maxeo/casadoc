package net.maxeo.casadoc.backup.auto

import androidx.annotation.StringRes
import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.files.SavePlace
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID

/** Ogni quanto si fa una copia. */
enum class AutoEvery(@StringRes val label: Int, private val step: (ZonedDateTime) -> ZonedDateTime) {
    DAY(R.string.backup_auto_day, { it.plusDays(1) }), WEEK(R.string.backup_auto_week, { it.plusWeeks(1) }), MONTH(R.string.backup_auto_month, { it.plusMonths(1) });

    /**
     * Quando tocca di nuovo, dopo un controllo a [last]. Con qualche ora d'anticipo: chi mette in carica il telefono la sera, un po' prima o un
     * po' dopo, se no salterebbe un giorno sì e uno no.
     */
    fun after(last: Long, zone: ZoneId = ZoneId.systemDefault()): Long = step(Instant.ofEpochMilli(last).atZone(zone)).minusHours(EARLY).toInstant().toEpochMilli()

    private companion object {
        const val EARLY = 6L
    }
}

/** Perché una copia automatica non è riuscita, e che cosa si può fare. */
enum class AutoProblem(@StringRes val reason: Int, @StringRes val advice: Int) {
    KEY(R.string.backup_auto_key, R.string.backup_auto_key_advice), PLACE(R.string.backup_auto_place, R.string.backup_auto_place_advice),
    ACCOUNT(R.string.backup_auto_account, R.string.backup_auto_account_advice), OFFLINE(R.string.backup_auto_offline, R.string.backup_auto_offline_advice),
    FULL(R.string.backup_auto_full, R.string.backup_auto_full_advice), TIME(R.string.backup_auto_time, R.string.backup_auto_time_advice),
    VAULT(R.string.backup_auto_vault, R.string.backup_auto_vault_advice), OTHER(R.string.backup_auto_other, R.string.backup_auto_other_advice)
}

class AutoException(val problem: AutoProblem, cause: Throwable? = null) : IOException(problem.name, cause), ShownProblem {
    override val text get() = UiText(R.string.backup_status_failed, UiText(problem.reason))
}

/**
 * Una copia fatta da qui: [id] la ritrova nel posto [place], e [head], l'inizio del file, dice che è proprio lei. Dentro ha numeri a caso,
 * diversi in ogni copia: un altro file con lo stesso nome non passa per suo. [print] è l'impronta di quello che contiene.
 */
data class AutoCopyMade(val place: String, val id: String, val name: String, val size: Long, val head: String, val print: String)

/** Le scelte sulle copie automatiche e com'è andata finora. */
data class AutoState(
    val on: Boolean = false,
    val place: SavePlace? = null,
    val every: AutoEvery = AutoEvery.WEEK,
    val keep: Int = 3,
    val trash: Boolean = false,
    /** Anche con la rete a consumo. */
    val metered: Boolean = false,
    /** La chiave ricavata dalla password, chiusa da quella del Keystore; con [open] si è scelto di farne a meno. */
    val key: String? = null,
    val open: Boolean = false,
    /** Dà il nome al file provvisorio: solo questo telefono ne ha uno così. */
    val self: String = UUID.randomUUID().toString(),
    /** L'ultima copia riuscita, e l'ultima volta che si è visto che andava ancora bene; 0 se mai. */
    val made: Long = 0,
    val checked: Long = 0,
    val problem: AutoProblem? = null,
    /** L'ultimo tentativo non riuscito, e quanti di fila. */
    val tried: Long = 0,
    val failures: Int = 0,
    /** Quante volte di fila Android l'ha fermata perché non finiva. */
    val cuts: Int = 0,
    /** Dalla più vecchia. */
    val copies: List<AutoCopyMade> = emptyList(),
) {
    /** Senza la chiave non si va avanti: si aspetta che la password venga riscritta. */
    val stopped get() = problem == AutoProblem.KEY

    /** Quando si fa la prossima; null se non se ne fanno. Un orologio rimesso indietro non la manda a chissà quando. */
    fun next(now: Long): Long? = when {
        !on || stopped -> null
        problem != null -> if (tried > now) now else tried + RETRY
        checked == 0L || checked > now -> now
        else -> every.after(checked)
    }

    fun failed(why: AutoProblem, now: Long) = copy(problem = why, tried = now, failures = failures + 1, cuts = 0)

    /** Fermata da Android a metà. [late] se aveva avuto tutto il suo tempo: una volta capita, due di fila vuol dire che non le basta. */
    fun cut(late: Boolean, now: Long) = if (!late) this else if (cuts + 1 < CUTS) copy(cuts = cuts + 1) else failed(AutoProblem.TIME, now)

    companion object {
        val KEEPS = listOf(1, 2, 3, 5, 10)
        private const val CUTS = 2
        private const val RETRY = 6 * 60 * 60 * 1000L
    }
}

/** Dove sta scritto [AutoState]. */
class AutoStore(private val file: File) {
    @Synchronized fun read(): AutoState = try {
        if (file.isFile) decode(Json.parse(file.readText()) as JsonObject) else AutoState()
    } catch (e: Exception) {
        AutoState()
    }

    @Synchronized fun update(change: (AutoState) -> AutoState): AutoState = change(read()).also { new ->
        file.parentFile!!.mkdirs()
        val temp = File(file.path + ".new")
        FileOutputStream(temp).use {
            it.write(Json.write(encode(new)).toByteArray())
            it.fd.sync()
        }
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private fun encode(s: AutoState) = JsonObject(listOfNotNull<Pair<String, JsonValue>>(
        "on" to JsonBool(s.on), s.place?.let { "place" to JsonText(it.encode()) }, "every" to JsonText(s.every.name), "keep" to JsonNumber(s.keep.toLong()),
        "trash" to JsonBool(s.trash), "metered" to JsonBool(s.metered), s.key?.let { "key" to JsonText(it) }, "open" to JsonBool(s.open), "self" to JsonText(s.self),
        "made" to JsonNumber(s.made), "checked" to JsonNumber(s.checked), s.problem?.let { "problem" to JsonText(it.name) }, "tried" to JsonNumber(s.tried),
        "failures" to JsonNumber(s.failures.toLong()), "cuts" to JsonNumber(s.cuts.toLong()),
        "copies" to JsonArray(s.copies.map { c -> JsonObject("place" to JsonText(c.place), "id" to JsonText(c.id), "name" to JsonText(c.name), "size" to JsonNumber(c.size), "head" to JsonText(c.head), "print" to JsonText(c.print)) }),
    ).toMap())

    private fun decode(o: JsonObject): AutoState {
        fun flag(name: String) = (o[name] as? JsonBool)?.value ?: false
        fun JsonObject.number(name: String) = (get(name) as? JsonNumber)?.raw?.toLongOrNull() ?: 0
        val plain = AutoState()
        return AutoState(flag("on"), SavePlace.decode(o["place"].text), AutoEvery.entries.firstOrNull { it.name == o["every"].text } ?: plain.every,
            o.number("keep").toInt().takeIf { it > 0 } ?: plain.keep, flag("trash"), flag("metered"), o["key"].text, flag("open"), o["self"].text ?: plain.self,
            o.number("made"), o.number("checked"), o["problem"].text?.let { p -> AutoProblem.entries.firstOrNull { it.name == p } ?: AutoProblem.OTHER }, o.number("tried"),
            o.number("failures").toInt(), o.number("cuts").toInt(),
            (o["copies"] as? JsonArray)?.items.orEmpty().filterIsInstance<JsonObject>().mapNotNull { c ->
                AutoCopyMade(c["place"].text ?: return@mapNotNull null, c["id"].text ?: return@mapNotNull null, c["name"].text.orEmpty(), c.number("size"), c["head"].text ?: return@mapNotNull null, c["print"].text.orEmpty())
            })
    }
}
