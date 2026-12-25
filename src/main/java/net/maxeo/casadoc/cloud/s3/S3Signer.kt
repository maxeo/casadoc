package net.maxeo.casadoc.cloud.s3

import net.maxeo.casadoc.cloud.hex
import net.maxeo.casadoc.cloud.http.percent
import net.maxeo.casadoc.cloud.sha256
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** La firma «AWS Signature Version 4» nelle intestazioni, come la descrive Amazon. */
internal class S3Signer(private val key: String, private val secret: String) {
    /**
     * Le intestazioni da aggiungere a una richiesta. [path] è già codificato, [query] no; [headers] sono quelle da firmare oltre a Host, e la
     * richiesta deve mandarle uguali.
     */
    fun sign(method: String, host: String, path: String, query: List<Pair<String, String>>, headers: Map<String, String>, body: ByteArray, region: String, now: Instant): Map<String, String> {
        val time = TIME.format(now)
        val day = time.substring(0, 8)
        val digest = sha256(body).hex()
        val own = mapOf("x-amz-content-sha256" to digest, "x-amz-date" to time)
        val all = (headers + own + ("host" to host)).entries.map { it.key.lowercase() to it.value.trim().replace(Regex(" +"), " ") }.sortedBy { it.first }
        val names = all.joinToString(";") { it.first }
        val canonical = listOf(method, path, query(query), all.joinToString("") { "${it.first}:${it.second}\n" }, names, digest).joinToString("\n")
        val scope = "$day/$region/s3/aws4_request"
        val text = "AWS4-HMAC-SHA256\n$time\n$scope\n${sha256(canonical.toByteArray()).hex()}"
        val signing = listOf(day, region, "s3", "aws4_request").fold("AWS4$secret".toByteArray()) { k, part -> hmac(k, part) }
        return own + ("Authorization" to "AWS4-HMAC-SHA256 Credential=$key/$scope, SignedHeaders=$names, Signature=${hmac(signing, text).hex()}")
    }

    private fun hmac(key: ByteArray, text: String): ByteArray = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, algorithm))
        doFinal(text.toByteArray())
    }

    companion object {
        private val TIME = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)

        /** Va nell'indirizzo proprio così, se no la firma non torna. */
        fun query(query: List<Pair<String, String>>) = query.map { percent(it.first) to percent(it.second) }.sortedWith(compareBy({ it.first }, { it.second })).joinToString("&") { "${it.first}=${it.second}" }
    }
}
