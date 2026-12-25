package net.maxeo.casadoc.pdf

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.DecryptionMaterial
import com.tom_roush.pdfbox.pdmodel.encryption.PDEncryption
import com.tom_roush.pdfbox.pdmodel.encryption.SecurityHandler

/**
 * Salva un PDF protetto con la protezione che ha: le stesse password, quella per aprirlo e quella dei permessi, e gli stessi permessi.
 * pdfbox sa solo metterne una nuova, e per quella servirebbero tutte e due le password: qui si riusa la chiave con cui lo si è aperto.
 */
object PdfProtection {
    fun keep(pdf: PDDocument) {
        if (pdf.isEncrypted) pdf.encryption.setSecurityHandler(SameKey(pdf.encryption))
    }

    private class SameKey(encryption: PDEncryption) : SecurityHandler() {
        private val opened = encryption.securityHandler
        private val plainMetadata = !encryption.isEncryptMetaData

        override fun hasProtectionPolicy() = true
        override fun prepareDocumentForEncryption(pdf: PDDocument) {}
        override fun prepareForDecryption(encryption: PDEncryption, id: COSArray?, material: DecryptionMaterial) {}
        override fun encryptString(string: COSString, number: Long, generation: Int) = opened.encryptString(string, number, generation)

        override fun encryptStream(stream: COSStream, number: Long, generation: Int) {
            // chi li ha lasciati in chiaro li cerca in chiaro
            if (plainMetadata && stream.getCOSName(COSName.TYPE) == COSName.METADATA) return
            opened.encryptStream(stream, number, generation)
        }
    }
}
