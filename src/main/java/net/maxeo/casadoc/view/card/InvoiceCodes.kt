package net.maxeo.casadoc.view.card

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr

/** I codici della fattura elettronica detti a parole (specifiche tecniche FatturaPA, versione 1.2 e seguenti). */
internal object InvoiceCodes {
    val DOCUMENTS = mapOf(
        "TD01" to R.string.invoice_type_01, "TD02" to R.string.invoice_type_02, "TD03" to R.string.invoice_type_03, "TD04" to R.string.invoice_type_04, "TD05" to R.string.invoice_type_05, "TD06" to R.string.invoice_type_06,
        "TD07" to R.string.invoice_type_07, "TD08" to R.string.invoice_type_08, "TD09" to R.string.invoice_type_09, "TD16" to R.string.invoice_type_16, "TD17" to R.string.invoice_type_17,
        "TD18" to R.string.invoice_type_18, "TD19" to R.string.invoice_type_19, "TD20" to R.string.invoice_type_20, "TD21" to R.string.invoice_type_21,
        "TD22" to R.string.invoice_type_22, "TD23" to R.string.invoice_type_23, "TD24" to R.string.invoice_type_24, "TD25" to R.string.invoice_type_25,
        "TD26" to R.string.invoice_type_26, "TD27" to R.string.invoice_type_27, "TD28" to R.string.invoice_type_28, "TD29" to R.string.invoice_type_29,
    )

    private val PAYMENTS = mapOf(
        "MP01" to R.string.invoice_pay_01, "MP02" to R.string.invoice_pay_02, "MP03" to R.string.invoice_pay_03, "MP04" to R.string.invoice_pay_04, "MP05" to R.string.invoice_pay_05, "MP06" to R.string.invoice_pay_06, "MP07" to R.string.invoice_pay_07, "MP08" to R.string.invoice_pay_08,
        "MP10" to R.string.invoice_pay_10, "MP11" to R.string.invoice_pay_11, "MP14" to R.string.invoice_pay_14, "MP15" to R.string.invoice_pay_15, "MP16" to R.string.invoice_pay_16,
        "MP17" to R.string.invoice_pay_17, "MP18" to R.string.invoice_pay_18, "MP19" to R.string.invoice_pay_19, "MP20" to R.string.invoice_pay_20, "MP21" to R.string.invoice_pay_21, "MP22" to R.string.invoice_pay_22,
    )

    // questi hanno un nome proprio, uguale in ogni lingua
    private val PAYMENT_NAMES = mapOf("MP09" to "RID", "MP12" to "RIBA", "MP13" to "MAV", "MP23" to "PagoPA")

    fun payment(code: String) = PAYMENTS[code]?.let { tr(it) } ?: PAYMENT_NAMES[code] ?: code

    val TERMS = mapOf("TP01" to R.string.invoice_terms_01, "TP02" to R.string.invoice_terms_02, "TP03" to R.string.invoice_terms_03)

    // la natura dell'IVA a zero; le sottovoci (N2.1, N3.5…) si dicono come la voce principale
    private val NATURES = mapOf("N1" to R.string.invoice_nature_1, "N2" to R.string.invoice_nature_2, "N3" to R.string.invoice_nature_3, "N4" to R.string.invoice_nature_4, "N5" to R.string.invoice_nature_5, "N6" to R.string.invoice_nature_6, "N7" to R.string.invoice_nature_7)

    fun nature(code: String) = NATURES[code.substringBefore('.')]?.let { "${tr(it)}, $code" } ?: code

    val DUE = mapOf("I" to R.string.invoice_due_immediate, "D" to R.string.invoice_due_deferred, "S" to R.string.invoice_due_split)

    val REGIMES = mapOf("RF02" to R.string.invoice_regime_02, "RF04" to R.string.invoice_regime_04, "RF05" to R.string.invoice_regime_05, "RF10" to R.string.invoice_regime_10, "RF11" to R.string.invoice_regime_11, "RF12" to R.string.invoice_regime_12,
        "RF14" to R.string.invoice_regime_14, "RF16" to R.string.invoice_regime_16, "RF17" to R.string.invoice_regime_17, "RF18" to R.string.invoice_regime_18, "RF19" to R.string.invoice_regime_19, "RF20" to R.string.invoice_regime_20)
}
