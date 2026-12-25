package net.maxeo.casadoc.view.text

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import net.maxeo.casadoc.view.Readers
import java.util.Base64

class CertificateReaderTest {
    // fatto per questa prova con openssl, valido fino al 2126: la sua chiave non esiste più
    private val pem = """
-----BEGIN CERTIFICATE-----
MIIB0DCCAXagAwIBAgIUVHqkataIC2M+V1gTvCWFVhqMtnEwCgYIKoZIzj0EAwIw
KDEWMBQGA1UEAwwNcHJvdmEuZXhhbXBsZTEOMAwGA1UECgwFUHJvdmEwIBcNMjYx
MjI0MDAwNDE2WhgPMjEyNjExMzAwMDA0MTZaMCgxFjAUBgNVBAMMDXByb3ZhLmV4
YW1wbGUxDjAMBgNVBAoMBVByb3ZhMFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE
PJWt41XdobOi5Ni0PVZpYFuX1nMq/gfIY5PkxZVrHA3IwviKsn9XAxCbFeMpBAY5
nSCSfFDl11D0GvB4x3abSqN8MHowHQYDVR0OBBYEFNlBklNm8mKP0qs3YE1/DSyG
ul7fMB8GA1UdIwQYMBaAFNlBklNm8mKP0qs3YE1/DSyGul7fMA8GA1UdEwEB/wQF
MAMBAf8wJwYDVR0RBCAwHoINcHJvdmEuZXhhbXBsZYINYWx0cm8uZXhhbXBsZTAK
BggqhkjOPQQDAgNIADBFAiEAoKCuSmzgYBcnpKoqaY8gJrN0hiCviwEwpnEsXiBq
frYCICJXN6bkLoxHMnvnszND+OJxbVnMsKgLUbxQ5Ux2GFx/
-----END CERTIFICATE-----
""".trim()

    @Test fun certificate() = withText("a.pem", "$pem\n-----BEGIN EC PRIVATE KEY-----\nU0VHUkVUTw==\n-----END EC PRIVATE KEY-----\n") {
        val html = it.all()
        assertTrue(html, html.contains("<h2>prova.example</h2>") && html.contains("autofirmato") && html.contains("EC a 256 bit") && html.contains("altro.example") && html.contains("Impronta SHA-256") && html.contains("Nel periodo di validità"))
        // la chiave c'è, ma chiusa
        assertTrue(html.contains("Chiave privata") && html.indexOf("<details><summary>Mostra la chiave") in 0 until html.indexOf("U0VHUkVUTw"))
    }

    @Test fun binaryCertificate() {
        val der = Base64.getMimeDecoder().decode(pem.lines().filter { !it.startsWith("-") }.joinToString(""))
        withFile("a.cer", der) { f -> Readers.open(f, f.name).use { assertTrue(it.all().contains("prova.example")) } }
        withFile("a.cer", der.copyOf(100)) { f -> Readers.open(f, f.name).use { assertFalse(it.all().contains("prova.example</h2>")) } }
    }

    @Test fun otherBlocks() {
        withText("a.pem", "-----BEGIN CERTIFICATE-----\nAAAA\n-----END CERTIFICATE-----") { assertTrue(it.all().contains("Certificato illeggibile")) }
        withText("a.asc", "-----BEGIN PGP PRIVATE KEY BLOCK-----\nabc") { assertTrue(it.all().contains("Chiave privata")) }
        withText("a.pub", "ssh-ed25519 AAAA io@casa") { assertTrue(it.all().contains("io@casa")) }
    }
}
