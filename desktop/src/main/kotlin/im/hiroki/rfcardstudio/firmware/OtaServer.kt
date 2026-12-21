package im.hiroki.rfcardstudio.firmware

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.X509EncodedKeySpec
import java.time.Duration
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The update server refused the query, offered nothing, or could not be reached. */
class OtaError(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * OPLUS's update servers (component OTA v3), asked for the latest full package of a phone's firmware, the way
 * fishing-agents/oplus-ota asks them (Apache-2.0, Copyright 2026 Reza Jelveh; its protocol follows OTA Pulse by
 * RemuruSama, Apache-2.0): a JSON body encrypted with AES-256-CTR under a fresh key, the key sent encrypted with the
 * server's RSA key (OAEP, SHA-1), and the answer encrypted with the same AES key.
 */
object OtaServer {
    class Server(val url: String, val pubkey: String, val negotiation: String, val carrier: String)

    /** oplus-ota's servers.json. */
    val SERVERS: Map<String, Server> = mapOf(
        "CN" to Server(
            "https://component-otapc-cn.allawntech.com/update/v3",
            "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEApXYGXQpNL7gmMzzvajHaoZIHQQvBc2cOEhJc7/tsaO4sT0unoQnwQKfNQCuv7qC1Nu32eCLuewe9LSYhDXr9KSBWjOcCFXVXteLO9WCaAh5hwnUoP/5/Wz0jJwBA+yqs3AaGLA9wJ0+B2lB1vLE4FZNE7exUfwUc03fJxHG9nCLKjIZlrnAAHjRCd8mpnADwfkCEIPIGhnwq7pdkbamZcoZfZud1+fPsELviB9u447C6bKnTU4AaMcR9Y2/uI6TJUTcgyCp+ilgU0JxemrSIPFk3jbCbzamQ6Shkw/jDRzYoXpBRg/2QDkbq+j3ljInu0RHDfOeXf3VBfHSnQ66HCwIDAQAB",
            "1615879139745", "10010111",
        ),
        "EU" to Server(
            "https://component-otapc-eu.allawnos.com/update/v3",
            "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAh8/EThsK3f0WyyPgrtXb/D0Xni6UZNppaQHUqHWo976cybl92VxmehE0ISObnxERaOtrlYmTPIxkVC9MMueDvTwZ1l0KxevZVKU0sJRxNR9AFcw6D7k9fPzzpNJmhSlhpNbt3BEepdgibdRZbacF3NWy3ejOYWHgxC+I/Vj1v7QU5gD+1OhgWeRDcwuV4nGY1ln2lvkRj8EiJYXfkSq/wUI5AvPdNXdEqwou4FBcf6mD84G8pKDyNTQwwuk9lvFlcq4mRqgYaFg9DAgpDgqVK4NTJWM7tQS1GZuRA6PhupfDqnQExyBFhzCefHkEhcFywNyxlPe953NWLFWwbGvFKwIDAQAB",
            "1615897067573", "01000100",
        ),
        "IN" to Server(
            "https://component-otapc-in.allawnos.com/update/v3",
            "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAwYtghkzeStC9YvAwOQmWylbp74Tj8hhi3f9IlK7A/CWrGbLgzz/BeKxNb45zBN8pgaaEOwAJ1qZQV5G4nProWCPOP1ro1PkemFJvw/vzOOT5uN0ADnHDzZkZXCU/knxqUSfLcwQlHXsYhNsAm7uOKjY9YXF4zWzYN0eFPkML3Pj/zg7hl/ov9clB2VeyI1/blMHFfcNA/fvqDTENXcNBIhgJvXiCpLcZqp+aLZPC5AwY/sCb3j5jTWer0Rk0ZjQBZE1AncwYvUx4mA65U59cWpTyl4c47J29MsQ66hqWv6eBHlDNZSEsQpHePUqgsf7lmO5Wd7teB8ugQki2oz1Y5QIDAQAB",
            "1615896309308", "00011011",
        ),
        "GL" to Server(
            "https://component-otapc-sg.allawnos.com/update/v3",
            "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAkA980wxi+eTGcFDiw2I6RrUeO4jL/Aj3Yw4dNuW7tYt+O1sRTHgrzxPD9SrOqzz7G0KgoSfdFHe3JVLPN+U1waK+T0HfLusVJshDaMrMiQFDUiKajb+QKr+bXQhVofH74fjat+oRJ8vjXARSpFk4/41x5j1Bt/2bHoqtdGPcUizZ4whMwzap+hzVlZgs7BNfepo24PWPRujsN3uopl+8u4HFpQDlQl7GdqDYDj2zNOHdFQI2UpSf0aIeKCKOpSKF72KDEESpJVQsqO4nxMwEi2jMujQeCHyTCjBZ+W35RzwT9+0pyZv8FB3c7FYY9FdF/+lvfax5mvFEBd9jO+dpMQIDAQAB",
            "1615895993238", "00011011",
        ),
    )

    /** oplus-ota's regions: NV id (selects the carrier build) → server. */
    val NV_SERVER: Map<String, String> = mapOf(
        "NVA7" to "GL", "NV97" to "CN", "NV3C" to "EU", "NV1B" to "IN", "NV44" to "EU", "NV51" to "GL", "NV37" to "EU",
        "NVA6" to "EU", "NV38" to "EU", "NV33" to "EU", "NV5A" to "EU", "NVA5" to "EU", "NV3D" to "EU", "NV60" to "EU",
    )

    /** Headers the CDN wants on the downloadCheck links it gives. */
    val DOWNLOAD_HEADERS: Map<String, String> = mapOf("userId" to "oplus-ota|16002018", "User-Agent" to "okhttp/3.12.12")

    class Package(val version: String, val otaVersion: String, val url: String, val size: Long, val md5: String)

    private val random = SecureRandom()

    private fun ctr(mode: Int, key: ByteArray, iv: ByteArray): Cipher =
        Cipher.getInstance("AES/CTR/NoPadding").apply { init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(iv)) }

    private fun protectedKey(keyB64: String, pubkey: String): String {
        val pub = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(pubkey)))
        val rsa = Cipher.getInstance("RSA/ECB/OAEPWithSHA-1AndMGF1Padding").apply { init(Cipher.ENCRYPT_MODE, pub) }
        return Base64.getEncoder().encodeToString(rsa.doFinal(keyB64.toByteArray()))
    }

    /**
     * The latest full package for [model] on [server] (oplus-ota protocol.query), asked as the build [otaVersion]:
     * its group's lowest, so the server answers with the latest full package of the group.
     */
    fun query(model: String, otaVersion: String, server: String, nv: String, android: Int, reqMode: String): Package {
        val srv = SERVERS[server] ?: throw OtaError("no server $server")
        val now = System.currentTimeMillis()
        val prefix = otaVersion.split('_').take(2).joinToString("_")
        val fields = linkedMapOf(
            "language" to if (server == "CN") "zh-CN" else "en-EN",
            "romVersion" to prefix,
            "otaVersion" to otaVersion,
            "androidVersion" to if (android >= 17) "Android $android" else "Android$android.0",
            "colorOSVersion" to if (android >= 17) "ColorOS $android.0" else "ColorOS$android",
            "model" to model,
            "uRegion" to server,
            "trackRegion" to server,
            "imei" to "0".repeat(15),
            "imei1" to "0".repeat(15),
            "deviceId" to MessageDigest.getInstance("SHA-256").digest("0".toByteArray()).joinToString("") { "%02x".format(it) },
        )
        val body = LinkedHashMap<String, Any?>(fields).apply {
            putAll(
                linkedMapOf(
                    "productName" to model, "operator" to "unknown", "mode" to "0", "registrationId" to "unknown", "version" to "3",
                    "type" to "1", "otaPrefix" to prefix, "isRealme" to "0", "time" to now.toString(), "canCheckSelf" to "0",
                    "gray" to "0", "reqMode" to reqMode,
                ),
            )
        }
        val key = ByteArray(32).also(random::nextBytes)
        val iv = ByteArray(16).also(random::nextBytes)
        val cipher = ctr(Cipher.ENCRYPT_MODE, key, iv).doFinal(Json.write(body).toByteArray())
        val protected = protectedKey(Base64.getEncoder().encodeToString(key), srv.pubkey)
        val headers = LinkedHashMap<String, String>(fields).apply {
            putAll(
                linkedMapOf(
                    "infVersion" to "1", "operator" to "unknown", "nvCarrier" to nv.ifEmpty { srv.carrier }, "mode" to reqMode,
                    "channel" to "pc", "version" to "2", "Accept" to "application/json", "Content-Type" to "application/json",
                    "User-Agent" to "NULL",
                    "protectedKey" to Json.write(
                        mapOf("SCENE_1" to mapOf("protectedKey" to protected, "version" to (now + 86_400_000).toString(), "negotiationVersion" to srv.negotiation)),
                    ),
                ),
            )
        }
        val params = Json.write(mapOf("cipher" to Base64.getEncoder().encodeToString(cipher), "iv" to Base64.getEncoder().encodeToString(iv)))
        val request = HttpRequest.newBuilder(URI(srv.url)).timeout(Duration.ofSeconds(30))
            .POST(HttpRequest.BodyPublishers.ofString(Json.write(mapOf("params" to params))))
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .build()
        val response = try {
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build().send(request, HttpResponse.BodyHandlers.ofString())
        } catch (failure: java.io.IOException) {
            throw OtaError("the $server update server could not be reached: ${failure.message}", failure)
        }
        if (response.statusCode() != 200) throw OtaError("the $server update server answered HTTP ${response.statusCode()}")
        val resp = Json.read(response.body()) as? Map<*, *> ?: throw OtaError("the $server update server's answer is not an object")
        val code = (resp["responseCode"] as? Number)?.toInt() ?: 200
        if (code != 200) throw OtaError("the $server update server says ${resp["responseCode"]}: ${resp["errMsg"]}")
        val content = try {
            val wrapped = Json.read(resp["body"] as String) as Map<*, *>
            val plain = ctr(Cipher.DECRYPT_MODE, key, Base64.getDecoder().decode(wrapped["iv"] as String))
                .doFinal(Base64.getDecoder().decode(wrapped["cipher"] as String))
            Json.read(plain.decodeToString()) as Map<*, *>
        } catch (failure: RuntimeException) {
            throw OtaError("the $server update server's answer does not read (${failure.message}); its key may have changed", failure)
        }
        return parse(content)
    }

    /** The first component's package of a decrypted answer (oplus-ota protocol.parse). */
    internal fun parse(content: Map<*, *>): Package {
        val root = (content["body"] as? Map<*, *>) ?: content
        (root["checkFailReason"] as? String)?.takeIf { it.isNotEmpty() }?.let { throw OtaError("update check failed: $it") }
        val comps = root["components"] as? List<*>
        if (comps.isNullOrEmpty()) throw OtaError("no update offered")
        val pkt = (comps[0] as Map<*, *>)["componentPackets"] as Map<*, *>
        fun s(map: Map<*, *>, k: String) = (map[k] as? String).orEmpty()
        val url = (s(pkt, "manualUrl").ifEmpty { s(pkt, "url") }).filterNot { it.isWhitespace() }
        return Package(
            version = s(root, "realVersionName").ifEmpty { s(root, "versionName") },
            otaVersion = s(root, "realOtaVersion").ifEmpty { s(root, "otaVersion") },
            url = url,
            size = (pkt["size"] as? Number)?.toLong() ?: s(pkt, "size").toLongOrNull() ?: 0,
            md5 = s(pkt, "md5"),
        )
    }
}
