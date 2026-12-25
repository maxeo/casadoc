package net.maxeo.casadoc.format

import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.VisitFields.day
import net.maxeo.casadoc.format.VisitFields.fail
import net.maxeo.casadoc.format.VisitFields.line
import net.maxeo.casadoc.format.VisitFields.number
import net.maxeo.casadoc.format.VisitFields.objects
import net.maxeo.casadoc.format.VisitFields.required
import net.maxeo.casadoc.format.VisitFields.text
import net.maxeo.casadoc.format.VisitSection.Detail
import net.maxeo.casadoc.format.VisitSection.Item
import net.maxeo.casadoc.format.VisitSection.Value

/**
 * La versione 1 di visit.json aveva tre elenchi fissi al posto delle sezioni: si leggono con le loro regole e diventano sezioni
 * solo per mostrarle, il file non si riscrive. I titoli stanno qui, in italiano, perché i documenti v1 sono tutti in italiano.
 */
internal object VisitV1 {
    private val WORK_KINDS = listOf("tagliando", "revisione", "riparazione", "gomme", "visita", "vaccino", "trattamento", "altro")

    fun sections(v: JsonObject): List<VisitSection> {
        for (field in listOf("vaccinations", "works")) if (VisitFields.list(v, field).size > 50) fail(R.string.format_at_most_entries, field, 50)
        return listOf(
            VisitSection("Medicine", "💊", null, objects(v, "medicines") { x, w ->
                Item(required(x["name"], "$w.name", 200), text(x["decision"], "$w.decision", Visit.MAX_LONG))
            }),
            VisitSection("Vaccini", "💉", null, objects(v, "vaccinations") { x, w ->
                val date = day(x["date"], "$w.date")
                Item(line(x["vaccine"], "$w.vaccine", 80), null, date, listOfNotNull(
                    x["dose"]?.let { Detail(null, Value.Text(line(it, "$w.dose", 40))) },
                    x["booster"]?.let { Detail("Richiamo", Value.Day(day(it, "$w.booster", date))) },
                    x["batch"]?.let { Detail("Lotto", Value.Text(line(it, "$w.batch", 40))) },
                ))
            }),
            VisitSection("Lavori", "🔧", null, objects(v, "works") { x, w ->
                val date = day(x["date"], "$w.date")
                val kind = x["kind"].text
                if (kind == null || kind !in WORK_KINDS) fail(R.string.format_one_of, "$w.kind", WORK_KINDS.joinToString())
                val km = number(x["km"], "$w.km")
                if (km != null && (km % 1.0 != 0.0 || km > 10_000_000)) fail(R.string.format_whole_number, "$w.km")
                Item(line(x["description"], "$w.description", 120), null, date, listOfNotNull(
                    Detail(null, Value.Text(kind.replaceFirstChar { it.uppercase() })),
                    x["where"]?.let { Detail(null, Value.Text(line(it, "$w.where", 60))) },
                    km?.let { Detail("Km", Value.Number(it)) },
                    number(x["cost"], "$w.cost")?.let { Detail(null, Value.Money(it)) },
                    x["next"]?.let { Detail("Prossimo", Value.Day(day(it, "$w.next", date))) },
                ))
            }),
        ).filterNot { it.isEmpty }
    }
}
