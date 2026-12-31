package net.maxeo.casadoc.pdf

import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDButton
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDChoice
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDSignatureField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTerminalField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDVariableText
import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.BytesContent
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.head
import net.maxeo.casadoc.content.leavesTraces
import net.maxeo.casadoc.content.pdf
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.format.isWide
import net.maxeo.casadoc.l10n.UiText
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import net.maxeo.casadoc.content.Content as Source

enum class FieldKind { TEXT, CHECK, RADIO, CHOICE, SIGNATURE }

/** Un riquadro da compilare: il suo campo, la pagina (da 0), dove sta e, per caselle e scelte, il valore che dà. */
class FormBox(val field: FormField, val page: Int, val area: Area, val option: String)

/**
 * Un campo di un modulo. [name] è quello interno, che non si mostra mai; [hint] il nome che gli dà chi ha fatto il modulo, se è scritto per chi
 * compila. [options] sono i valori possibili di un elenco, con quello che si legge; [date] se il modulo ci vuole una data; [ink] la firma che c'è già,
 * se si può cambiare.
 */
class FormField(val name: String, val hint: String?, val kind: FieldKind, val value: String, val multiline: Boolean = false,
                val maxLength: Int? = null, val options: List<Pair<String, String>> = emptyList(), val date: Boolean = false, val ink: Content.Ink? = null)

/** I riquadri da compilare di un PDF, e una copia ([shown]) coi valori stampati sulla pagina: Android da solo non li disegna. Le firme messe a mano che
 *  si possono ancora cambiare sono [inks]; [bare] è la copia senza, da mettere sotto mentre si cambiano. */
class PdfForm(val boxes: List<FormBox>, val shown: Source?, val inks: List<Mark> = emptyList(), val bare: Source? = null) {
    companion object {
        const val OFF = "Off"

        /** null se il PDF non ha niente da compilare, o se non si può cambiare. */
        fun read(source: File, folder: File): PdfForm? = read(source.content(), folder)

        fun read(source: Source, folder: File): PdfForm? = source.pdf(folder).use { pdf ->
            val form = pdf.documentCatalog.acroForm ?: return null
            if (pdf.isEncrypted || pdf.signatureDictionaries.isNotEmpty() || CasadocFormat.isSignedPdf(source.head(FileTypes.HEAD))) return null
            val kept = KeptInk.read(pdf)
            val loose = kept.filter { it.field == null }.map { it.mark }
            val boxes = terminals(form).filter { !it.isReadOnly }.flatMap { boxesOf(pdf, it, kept) }
            if (boxes.isEmpty()) return null
            var shown: Source? = null
            var bare: Source? = null
            fun copy(name: String) = if (source.leavesTraces) File(folder, name).also(pdf::save).content() else BytesContent("", ByteArrayOutputStream().also(pdf::save).toByteArray())
            val flat = runCatching {
                val letters = Lettering(pdf)
                refresh(form, FieldLook(pdf, form, letters))
                letters.finish()
                form.flatten()
                shown = copy("shown.pdf")
                if (loose.isNotEmpty()) {
                    KeptInk.erase(pdf) { it == null }
                    bare = copy("bare.pdf")
                }
            }.isSuccess
            // senza la copia da mettere sotto, una firma spostata si vedrebbe due volte
            PdfForm(boxes, shown.takeIf { flat }, loose.takeIf { flat && bare != null }.orEmpty(), bare)
        }

        /** Scrive in [target] una copia di [source] compilata e protetta com'era: resta un modulo, ancora da cambiare, o con [flat] diventa parte della
         *  pagina, che si vede dappertutto; le firme si disegnano nel loro riquadro. */
        fun fill(source: File, target: File, values: Map<String, String>, signatures: Map<String, Content.Ink>, folder: File, password: String = "", flat: Boolean = false) {
            try {
                load(source, folder, password).use { pdf ->
                    val can = pdf.currentAccessPermission
                    if (!can.canModify() && !can.canFillInForm() && !can.canModifyAnnotations()) throw CasadocException(UiText(R.string.pdftools_owner_needed))
                    PdfProtection.keep(pdf)
                    val form = pdf.documentCatalog.acroForm ?: throw IOException("modulo sparito")
                    val fields = terminals(form).associateBy { it.fullyQualifiedName }
                    // la copia XFA dei valori resterebbe quella vecchia, e chi la legge mostrerebbe quella
                    if (form.hasXFA()) form.xfa = null
                    val letters = Lettering(pdf)
                    val look = FieldLook(pdf, form, letters)
                    refresh(form, look)
                    for ((name, value) in values) set(look, fields[name] ?: continue, value)
                    for ((name, ink) in signatures) sign(pdf, fields[name] ?: continue, ink, letters, !flat)
                    letters.finish()
                    if (flat) flatten(pdf, form)
                    pdf.save(target)
                }
            } catch (e: InvalidPasswordException) {
                throw CasadocException(UiText(R.string.pdf_password_fill))
            } catch (e: IOException) {
                throw CasadocException(UiText(R.string.pdf_form_unsupported))
            } catch (e: IllegalArgumentException) {
                throw CasadocException(UiText(R.string.pdf_form_value))
            }
        }

        /** I campi di [pdf], se ne ha, diventano parte della pagina coi valori che hanno. */
        internal fun flatten(pdf: PDDocument) {
            val form = pdf.documentCatalog.acroForm ?: return
            val letters = Lettering(pdf)
            refresh(form, FieldLook(pdf, form, letters))
            letters.finish()
            flatten(pdf, form)
        }

        private fun flatten(pdf: PDDocument, form: PDAcroForm) {
            if (form.hasXFA()) form.xfa = null
            form.flatten()
            KeptInk.settle(pdf)
            pdf.documentCatalog.acroForm = null
        }

        private fun load(source: File, folder: File, password: String = "") = PDDocument.load(source, password, MemoryUsageSetting.setupTempFileOnly().setTempDir(folder))

        private fun terminals(form: PDAcroForm) = form.fieldTree.filterIsInstance<PDTerminalField>()

        private fun boxesOf(pdf: PDDocument, field: PDTerminalField, kept: List<KeptInk>): List<FormBox> {
            val ink = kept.firstOrNull { it.field == field.fullyQualifiedName }?.mark?.content as? Content.Ink
            val widgets = field.widgets
            val kind = when {
                field is PDTextField -> FieldKind.TEXT
                field is PDChoice -> FieldKind.CHOICE
                field is PDSignatureField -> FieldKind.SIGNATURE
                field is PDButton && field.isPushButton -> return emptyList()
                field is PDButton && field.isRadioButton -> FieldKind.RADIO
                else -> FieldKind.CHECK
            }
            val options = widgets.mapIndexed { i, w -> if (field is PDButton) optionOf(field, w, i) else "" }
            val value = when (field) {
                is PDButton -> options.filterIndexed { i, _ -> widgets[i].appearanceState?.name?.let { it != OFF } ?: false }.firstOrNull() ?: OFF
                is PDChoice -> field.value.firstOrNull().orEmpty()
                is PDTextField -> field.value.orEmpty()
                else -> ""
            }
            val choices = if (field is PDChoice) field.optionsExportValues.zip(field.optionsDisplayValues) else emptyList()
            val shared = FormField(field.fullyQualifiedName, FieldNames.hint(field.alternateFieldName, listOf(field.fullyQualifiedName, field.partialName.orEmpty())), kind, value,
                field is PDTextField && field.isMultiline, (field as? PDTextField)?.maxLen?.takeIf { it > 0 }, choices, isDate(field), ink)
            return widgets.mapIndexedNotNull { i, w ->
                // lo spazio di una firma che c'è già lo si è nascosto noi
                if (w.isHidden && ink == null || w.isNoView || (field is PDButton && options[i].isEmpty())) return@mapIndexedNotNull null
                val page = pageOf(pdf, w)
                val r = w.rectangle
                if (page < 0 || r == null) return@mapIndexedNotNull null
                val frame = frameOf(pdf, page)
                val a = frame.unmap(r.lowerLeftX, r.lowerLeftY)
                val b = frame.unmap(r.upperRightX, r.upperRightY)
                FormBox(shared, page, Area(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y)), options[i])
            }
        }

        // i moduli di Acrobat controllano le date con «AFDate_FormatEx»; se no lo dice, a volte, il nome interno
        private fun isDate(field: PDTerminalField): Boolean {
            if (field !is PDTextField) return false
            val actions = field.cosObject.getDictionaryObject(COSName.AA) as? COSDictionary
            val scripts = actions?.keySet().orEmpty().map { (actions?.getDictionaryObject(it) as? COSDictionary)?.getString(COSName.JS).orEmpty() }
            return !FieldNames.isBirth(field.partialName.orEmpty()) && (scripts.any { "AFDate" in it } || FieldNames.isDate(field.partialName.orEmpty()))
        }

        // il valore che una casella dà al campo quando è accesa
        private fun optionOf(field: PDButton, widget: PDAnnotationWidget, index: Int): String {
            field.exportValues.getOrNull(index)?.let { return it }
            val states = widget.cosObject.getDictionaryObject(COSName.AP) as? COSDictionary
            return (states?.getDictionaryObject(COSName.N) as? COSDictionary)?.keySet()?.map { it.name }?.firstOrNull { it != OFF }.orEmpty()
        }

        private fun pageOf(pdf: PDDocument, widget: PDAnnotationWidget): Int {
            val page = widget.page
            if (page != null) pdf.pages.indexOf(page).let { if (it >= 0) return it }
            return pdf.pages.indexOfFirst { p -> p.annotations.any { it.cosObject === widget.cosObject } }
        }

        private fun frameOf(pdf: PDDocument, page: Int) = pdf.getPage(page).let { p -> p.cropBox.let { PageFrame(it.lowerLeftX, it.lowerLeftY, it.width, it.height, p.rotation) } }

        // il modulo chiede a chi lo apre di disegnare i valori, o qualcuno non ce l'ha proprio: lo si fa una volta per tutte
        private fun refresh(form: PDAcroForm, look: FieldLook) {
            var whole = true
            for (field in terminals(form)) {
                val value = when (field) {
                    is PDChoice -> field.value.firstOrNull().orEmpty()
                    is PDTextField -> field.value.orEmpty()
                    else -> ""
                }
                if (!form.needAppearances && field is PDButton) runCatching { look.tick(field) }
                if (!form.needAppearances && (value.isEmpty() || field.widgets.all { it.normalAppearanceStream != null })) continue
                whole = runCatching {
                    if (field is PDVariableText && value.isNotEmpty()) set(look, field, value) else true.also { form.refreshAppearances(listOf(field)) }
                }.getOrDefault(false) && whole
                if (field is PDButton) runCatching { look.tick(field) }
            }
            // un segno che manca anche nel telefono resta da disegnare a chi ce l'ha: senza la richiesta non lo farebbe
            if (whole) form.setNeedAppearances(false)
        }

        /** Falso se nel riquadro manca qualche segno: il valore del campo c'è comunque tutto. */
        private fun set(look: FieldLook, field: PDField, value: String): Boolean {
            if (field !is PDVariableText) return true.also {
                field.setValue(value)
                if (field is PDButton) look.tick(field)
            }
            // sulla pagina va quello che si legge («Francia»), nel campo il suo valore («FR»)
            val shown = if (field is PDChoice) field.optionsExportValues.indexOf(value).let { field.optionsDisplayValues.getOrNull(it) } ?: value else value
            // il carattere del modulo manca o non ha quelle lettere. Cinese, giapponese e coreano spesso li nomina soltanto, e non tutti i lettori li hanno
            val whole = if (shown.none(Char::isWide) && runCatching { field.setValue(shown) }.isSuccess) true else look.draw(field, shown)
            field.cosObject.setString(COSName.V, value)
            return whole
        }

        /** Se [keep], la firma si può cambiare: il suo spazio resta, nascosto. */
        private fun sign(pdf: PDDocument, field: PDTerminalField, ink: Content.Ink, letters: Lettering, keep: Boolean) {
            val signature = ink.signature ?: return
            val name = field.fullyQualifiedName
            val boxes = boxesOf(pdf, field, KeptInk.read(pdf))
            KeptInk.erase(pdf) { it == name }
            for (box in boxes) {
                val frame = frameOf(pdf, box.page)
                val a = box.area.fit(signature.aspect, frame.shownWidth / frame.shownHeight)
                val mark = Mark(0, box.page, a.left, a.top, a.right - a.left, a.bottom - a.top, ink)
                // firmato: il riquadro vuoto non serve più, e qualche programma lo mostrerebbe sopra la firma
                if (keep) {
                    KeptInk.draw(pdf, mark, name)
                    continue
                }
                PdfEditing.draw(pdf, mark, letters)
                val page = pdf.getPage(box.page)
                val mine = field.widgets.map { it.cosObject }
                page.annotations = page.annotations.filter { note -> mine.none { it === note.cosObject } }
            }
            if (keep) {
                for (w in field.widgets) w.isHidden = true
                return
            }
            val parent = field.parent
            if (parent == null) field.acroForm.fields = field.acroForm.fields.filter { it.cosObject !== field.cosObject }
            else parent.children = parent.children.filter { it.cosObject !== field.cosObject }
        }
    }
}
