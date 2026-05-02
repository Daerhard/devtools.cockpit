package io.daerhard.devtools.cockpit.github

import io.daerhard.devtools.cockpit.config.CockpitProperties
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Service
import org.springframework.web.client.RestClient
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Instant
import java.util.Base64

private val logger = KotlinLogging.logger {}

@Service
class GitHubAppTokenService(private val properties: CockpitProperties) {

    private val restClient = RestClient.create("https://api.github.com")
    private var cachedToken: String? = null
    private var tokenExpiresAt: Instant = Instant.EPOCH

    @EventListener(ApplicationReadyEvent::class)
    fun verifyOnStartup() {
        if (!isConfigured()) {
            logger.warn { "GitHub App not configured — set COCKPIT_GITHUB_APP_ID, COCKPIT_GITHUB_APP_PRIVATE_KEY_PATH, COCKPIT_GITHUB_APP_INSTALLATION_ID" }
            return
        }
        val token = getInstallationToken()
        if (token != null) {
            logger.info { "GitHub App authenticated successfully (App ID: ${properties.github.app.id}, installation: ${properties.github.app.installationId})" }
        } else {
            logger.error { "GitHub App authentication FAILED — check your App ID, private key, and installation ID" }
        }
    }

    fun isConfigured(): Boolean {
        val app = properties.github.app
        return app.id.isNotBlank() && app.privateKeyPath.isNotBlank() && app.installationId.isNotBlank()
    }

    @Synchronized
    fun getInstallationToken(): String? {
        if (!isConfigured()) return null
        if (cachedToken != null && Instant.now().isBefore(tokenExpiresAt.minusSeconds(120))) {
            return cachedToken
        }
        return refreshToken()
    }

    private fun refreshToken(): String? {
        return try {
            val jwt = generateJwt()
            val response = restClient.post()
                .uri("/app/installations/${properties.github.app.installationId}/access_tokens")
                .header("Authorization", "Bearer $jwt")
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .retrieve()
                .body(String::class.java) ?: return null

            val parsed = Json.parseToJsonElement(response).jsonObject
            val token = parsed["token"]?.jsonPrimitive?.content ?: return null
            val expiresAt = parsed["expires_at"]?.jsonPrimitive?.content
            cachedToken = token
            tokenExpiresAt = if (expiresAt != null) Instant.parse(expiresAt) else Instant.now().plusSeconds(3600)
            logger.info { "GitHub App installation token refreshed, expires at $tokenExpiresAt" }
            token
        } catch (e: Exception) {
            logger.error(e) { "Failed to refresh GitHub App installation token" }
            null
        }
    }

    private fun generateJwt(): String {
        val now = Instant.now()
        val header = encodeBase64("""{"alg":"RS256","typ":"JWT"}""")
        val payload = encodeBase64("""{"iss":"${properties.github.app.id}","iat":${now.minusSeconds(60).epochSecond},"exp":${now.plusSeconds(600).epochSecond}}""")
        val signingInput = "$header.$payload"
        val sig = Signature.getInstance("SHA256withRSA")
        sig.initSign(loadPrivateKey(properties.github.app.privateKeyPath))
        sig.update(signingInput.toByteArray())
        return "$signingInput.${encodeBase64(sig.sign())}"
    }

    private fun loadPrivateKey(path: String): PrivateKey {
        val content = Files.readString(Path.of(path)).trim()
        val isPkcs1 = content.contains("BEGIN RSA PRIVATE KEY")
        val base64 = content.lines().filter { !it.startsWith("-----") }.joinToString("")
        val keyBytes = Base64.getDecoder().decode(base64)
        val pkcs8Bytes = if (isPkcs1) pkcs1ToPkcs8(keyBytes) else keyBytes
        return KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(pkcs8Bytes))
    }

    // Wraps a PKCS#1 RSA key in a PKCS#8 envelope so Java's KeyFactory can load it.
    private fun pkcs1ToPkcs8(pkcs1: ByteArray): ByteArray {
        val algId = byteArrayOf(
            0x30, 0x0D, 0x06, 0x09,
            0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x01,
            0x05, 0x00
        )
        val version = byteArrayOf(0x02, 0x01, 0x00)
        val octetString = byteArrayOf(0x04) + derLen(pkcs1.size) + pkcs1
        val inner = version + algId + octetString
        return byteArrayOf(0x30) + derLen(inner.size) + inner
    }

    private fun derLen(len: Int): ByteArray = when {
        len < 0x80 -> byteArrayOf(len.toByte())
        len < 0x100 -> byteArrayOf(0x81.toByte(), len.toByte())
        else -> byteArrayOf(0x82.toByte(), (len shr 8).toByte(), (len and 0xFF).toByte())
    }

    private fun encodeBase64(s: String): String = Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
    private fun encodeBase64(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}