package net.maxeo.casadoc.view.card

import net.maxeo.casadoc.view.Readers
import net.maxeo.casadoc.view.card.CardFiles.all
import net.maxeo.casadoc.view.card.CardFiles.file
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InvoiceTest {
    @Test fun ordinary() {
        // si apre come .xml qualunque: la riconosce Readers
        Readers.open(file("IT00000000000_00001.xml", ORDINARY), "IT00000000000_00001.xml").use { page ->
            val html = page.all()
            for (x in listOf("Fattura n. 12/A", "del 3 marzo 2026", "1.283,00 €", "Officine Inventate srl", "00000000000", "Via dei Prati 7\n47921 Rimini (RN)", "Ada Bianchi", "BNCDAA80A41H294X", "Riparazione &lt;caldaia&gt;", "2 ore × 45,125 €", "sconto 10%", "IVA 22%",
                "esente, N4", "Imponibile", "bonifico, in un'unica soluzione", "2 aprile 2026", "IT00 X000 0000 0000 0000 0000 000", "Lavori di marzo", "Ordine", "ABC123 del 1° febbraio 2026", "Apri «rapporto.txt»")) assertTrue(x, x in html)
            val target = file("rapporto.txt", "")
            page.extract(0, target)
            assertEquals("ciao", target.readText())
        }
        CardFiles.survives("fattura.xml", ORDINARY.toByteArray(), InvoiceReader::open)
    }

    @Test fun simplified() {
        val html = InvoiceReader.open(file("Semplificata.xml", SIMPLIFIED), "Semplificata.xml").use { it.all() }
        for (x in listOf("Fattura semplificata n. 7", "Totale calcolato dalle righe", "61,00 €", "Bottega finta", "Bruno Neri", "Pranzo", "di cui IVA 5,55 €")) assertTrue(x, x in html)
    }

    @Test fun recognized() {
        assertTrue(InvoiceReader.matches("<?xml version=\"1.0\"?>\n<!-- x -->\n<ns2:FatturaElettronica versione=\"FPR12\">"))
        assertTrue(InvoiceReader.matches("<FatturaElettronicaSemplificata>"))
        assertFalse(InvoiceReader.matches("<elenco><FatturaElettronicaHeader>"))
        CardFiles.unreadable { InvoiceReader.open(file("altro.xml", "<a/>"), "altro.xml") }
        CardFiles.unreadable { InvoiceReader.open(file("vuota.xml", "<FatturaElettronica/>"), "vuota.xml") }
    }

    companion object {
        const val ORDINARY = """<?xml version="1.0" encoding="UTF-8"?>
<p:FatturaElettronica versione="FPR12" xmlns:p="http://ivaservizi.agenziaentrate.gov.it/docs/xsd/fatture/v1.2">
<FatturaElettronicaHeader><DatiTrasmissione><CodiceDestinatario>0000000</CodiceDestinatario><PECDestinatario>ada@example.com</PECDestinatario></DatiTrasmissione>
<CedentePrestatore><DatiAnagrafici><IdFiscaleIVA><IdPaese>IT</IdPaese><IdCodice>00000000000</IdCodice></IdFiscaleIVA><Anagrafica><Denominazione>Officine Inventate srl</Denominazione></Anagrafica><RegimeFiscale>RF01</RegimeFiscale></DatiAnagrafici>
<Sede><Indirizzo>Via dei Prati</Indirizzo><NumeroCivico>7</NumeroCivico><CAP>47921</CAP><Comune>Rimini</Comune><Provincia>RN</Provincia><Nazione>IT</Nazione></Sede><Contatti><Telefono>0541000001</Telefono></Contatti></CedentePrestatore>
<CessionarioCommittente><DatiAnagrafici><CodiceFiscale>BNCDAA80A41H294X</CodiceFiscale><Anagrafica><Nome>Ada</Nome><Cognome>Bianchi</Cognome></Anagrafica></DatiAnagrafici><Sede><Indirizzo>Vicolo Finto 3</Indirizzo><CAP>47921</CAP><Comune>Rimini</Comune><Provincia>RN</Provincia><Nazione>IT</Nazione></Sede></CessionarioCommittente></FatturaElettronicaHeader>
<FatturaElettronicaBody><DatiGenerali><DatiGeneraliDocumento><TipoDocumento>TD01</TipoDocumento><Divisa>EUR</Divisa><Data>2026-03-03</Data><Numero>12/A</Numero><ImportoTotaleDocumento>1283.00</ImportoTotaleDocumento><Causale>Lavori di marzo</Causale></DatiGeneraliDocumento>
<DatiOrdineAcquisto><IdDocumento>ABC123</IdDocumento><Data>2026-02-01</Data></DatiOrdineAcquisto></DatiGenerali>
<DatiBeniServizi><DettaglioLinee><NumeroLinea>1</NumeroLinea><Descrizione>Riparazione &lt;caldaia&gt; e controllo dei fumi</Descrizione><Quantita>2.00</Quantita><UnitaMisura>ore</UnitaMisura><PrezzoUnitario>45.12500000</PrezzoUnitario><ScontoMaggiorazione><Tipo>SC</Tipo><Percentuale>10.00</Percentuale></ScontoMaggiorazione><PrezzoTotale>81.23</PrezzoTotale><AliquotaIVA>22.00</AliquotaIVA></DettaglioLinee>
<DettaglioLinee><NumeroLinea>2</NumeroLinea><Descrizione>Caldaia nuova di prova, modello inventato</Descrizione><Quantita>1.00</Quantita><PrezzoUnitario>952.38</PrezzoUnitario><PrezzoTotale>952.38</PrezzoTotale><AliquotaIVA>22.00</AliquotaIVA></DettaglioLinee>
<DettaglioLinee><NumeroLinea>3</NumeroLinea><Descrizione>Diritti di segreteria</Descrizione><PrezzoUnitario>22.00</PrezzoUnitario><PrezzoTotale>22.00</PrezzoTotale><AliquotaIVA>0.00</AliquotaIVA><Natura>N4</Natura></DettaglioLinee>
<DatiRiepilogo><AliquotaIVA>22.00</AliquotaIVA><ImponibileImporto>1033.61</ImponibileImporto><Imposta>227.39</Imposta><EsigibilitaIVA>I</EsigibilitaIVA></DatiRiepilogo><DatiRiepilogo><AliquotaIVA>0.00</AliquotaIVA><Natura>N4</Natura><ImponibileImporto>22.00</ImponibileImporto><Imposta>0.00</Imposta><RiferimentoNormativo>Esente art. 10</RiferimentoNormativo></DatiRiepilogo></DatiBeniServizi>
<DatiPagamento><CondizioniPagamento>TP02</CondizioniPagamento><DettaglioPagamento><ModalitaPagamento>MP05</ModalitaPagamento><DataScadenzaPagamento>2026-04-02</DataScadenzaPagamento><ImportoPagamento>1283.00</ImportoPagamento><IstitutoFinanziario>Banca Finta</IstitutoFinanziario><IBAN>IT00X0000000000000000000000</IBAN></DettaglioPagamento></DatiPagamento>
<Allegati><NomeAttachment>rapporto</NomeAttachment><FormatoAttachment>TXT</FormatoAttachment><DescrizioneAttachment>Rapporto di lavoro</DescrizioneAttachment><Attachment>Y2lhbw==</Attachment></Allegati></FatturaElettronicaBody></p:FatturaElettronica>"""

        const val SIMPLIFIED = """<?xml version="1.0"?><ns:FatturaElettronicaSemplificata versione="FSM10" xmlns:ns="http://ivaservizi.agenziaentrate.gov.it/docs/xsd/fatture/v1.0"><FatturaElettronicaHeader>
<CedentePrestatore><IdFiscaleIVA><IdPaese>IT</IdPaese><IdCodice>00000000000</IdCodice></IdFiscaleIVA><Denominazione>Bottega finta</Denominazione><Sede><Indirizzo>Vicolo Finto 1</Indirizzo><CAP>47921</CAP><Comune>Rimini</Comune><Nazione>IT</Nazione></Sede></CedentePrestatore>
<CessionarioCommittente><IdentificativiFiscali><CodiceFiscale>NREBRN80A01H294X</CodiceFiscale></IdentificativiFiscali><AltriDatiIdentificativi><Nome>Bruno</Nome><Cognome>Neri</Cognome></AltriDatiIdentificativi></CessionarioCommittente></FatturaElettronicaHeader>
<FatturaElettronicaBody><DatiGenerali><DatiGeneraliDocumento><TipoDocumento>TD07</TipoDocumento><Divisa>EUR</Divisa><Data>2026-03-03</Data><Numero>7</Numero></DatiGeneraliDocumento></DatiGenerali>
<DatiBeniServizi><Descrizione>Pranzo</Descrizione><Importo>61.00</Importo><DatiIVA><Imposta>5.55</Imposta><Aliquota>10.00</Aliquota></DatiIVA></DatiBeniServizi></FatturaElettronicaBody></ns:FatturaElettronicaSemplificata>"""
    }
}
