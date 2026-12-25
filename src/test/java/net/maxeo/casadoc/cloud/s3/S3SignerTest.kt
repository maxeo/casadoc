package net.maxeo.casadoc.cloud.s3

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

/** Gli esempi della documentazione di Amazon («Examples: Signature Calculations»), con le sue chiavi finte. */
class S3SignerTest {
    private val signer = S3Signer("AKIAIOSFODNN7EXAMPLE", "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY")

    private fun signature(method: String, path: String, query: List<Pair<String, String>> = emptyList(), headers: Map<String, String> = emptyMap(), body: String = "") =
        signer.sign(method, "examplebucket.s3.amazonaws.com", path, query, headers, body.toByteArray(), "us-east-1", Instant.parse("2013-05-24T00:00:00Z"))
            .getValue("Authorization").substringAfter("Signature=")

    @Test fun theExamplesOfAmazon() {
        assertEquals("f0e8bdb87c964420e857bd35b5d6ed310bd44f0170aba48dd91039c6036bdb41", signature("GET", "/test.txt", headers = mapOf("Range" to "bytes=0-9")))
        assertEquals("fea454ca298b7da1c68078a5d1bdbfbbe0d65c699e0f91ac7a200a0136783543", signature("GET", "/", listOf("lifecycle" to "")))
        assertEquals("34b48302e7b5fa45bde8084f4b7868a86f0a534bc59db6670ed5711ef69dc6f7", signature("GET", "/", listOf("prefix" to "J", "max-keys" to "2")))
        assertEquals(
            "98ad721746da40c64f1a55b78f14c238d841ea1380cd77a1b5971af0ece108bd",
            signature("PUT", "/test%24file.text", headers = mapOf("Date" to "Fri, 24 May 2013 00:00:00 GMT", "x-amz-storage-class" to "REDUCED_REDUNDANCY"), body = "Welcome to Amazon S3."),
        )
    }

    @Test fun theRegionInTheAddress() {
        for ((address, region) in listOf(
            "https://s3.eu-central-1.amazonaws.com" to "eu-central-1", "casadoc.s3.eu-south-1.amazonaws.com" to "eu-south-1", "s3-eu-west-1.amazonaws.com" to "eu-west-1",
            "https://s3.us-west-004.backblazeb2.com/" to "us-west-004", "s3.eu-central-2.wasabisys.com" to "eu-central-2", "https://s3.fr-par.scw.cloud" to "fr-par",
            "https://abc.r2.cloudflarestorage.com" to "auto",
        )) assertEquals(address, region, S3Client.regionOf(address))
        for (address in listOf("https://s3.amazonaws.com", "http://192.168.1.5:9000", "minio.casa.lan")) assertNull(address, S3Client.regionOf(address))
    }
}
