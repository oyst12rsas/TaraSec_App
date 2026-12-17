package org.tarasec.app

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/** A repair tried earlier. */
data class ServerAttempt(val title: String, val outcome: String, val at: Long)

data class ServerCase(
    val key: String, val title: String, val detail: String, val solved: Boolean, val needsPerson: Boolean,
    val suggestions: List<String>, val lastAttempt: ServerAttempt?
)

/** A repair that waits for the owner's answer. [argv] is the exact command. */
data class ServerAsk(val id: String, val caseKey: String, val title: String, val argv: List<String>, val effect: String)

data class ServerOperations(
    val mode: String, val stale: Boolean, val allowedKey: String?, val cases: List<ServerCase>, val asks: List<ServerAsk>
)

/** Pure logic, unit tested without Android. The server side is taransvar misc/managed_server. */
object ServerOperationsRules {
    private const val SCHEMA = "tarasec.server_operations.v1"

    /** Modes in which this phone can approve a repair ("auto" still asks before restarting the server). */
    val APPROVING = setOf("approve", "auto")

    private fun strings(array: JSONArray?): List<String> = (0 until (array?.length() ?: 0)).map { array!!.getString(it) }
    private fun objects(array: JSONArray?): List<JSONObject> = (0 until (array?.length() ?: 0)).map { array!!.getJSONObject(it) }

    fun parse(json: JSONObject): ServerOperations? {
        if (json.optString("schema") != SCHEMA) return null
        return try {
            ServerOperations(
                mode = json.getString("mode"),
                stale = json.optBoolean("stale", false),
                allowedKey = if (json.isNull("allowed_key")) null else json.getString("allowed_key"),
                cases = objects(json.optJSONArray("cases")).map { c ->
                    ServerCase(c.getString("key"), c.getString("title"), c.optString("detail"), c.getString("status") == "solved",
                        c.optBoolean("needs_person", false), strings(c.optJSONArray("suggestions")),
                        objects(c.optJSONArray("attempts")).lastOrNull()?.let {
                            ServerAttempt(it.getString("title"), it.getString("outcome"), it.getLong("at"))
                        })
                },
                asks = objects(json.optJSONArray("asks")).map { a ->
                    ServerAsk(a.getString("id"), a.getString("key"), a.getString("title"), strings(a.getJSONArray("argv")), a.getString("effect"))
                })
        } catch (_: org.json.JSONException) { null }
    }

    fun outcome(attempt: ServerAttempt): String = when (attempt.outcome) {
        "done" -> "${attempt.title}: was run"
        "failed" -> "${attempt.title}: did not work"
        "interrupted" -> "${attempt.title}: was interrupted"
        "declined", "never" -> "${attempt.title}: you said no"
        else -> "${attempt.title}: ${attempt.outcome}"
    }

    /** Shown so that the owner sees where one argument ends and the next begins. */
    fun commandText(argv: List<String>): String =
        argv.joinToString(" ") { if (Regex("[A-Za-z0-9@%+=:,./_-]+").matches(it)) it else "'" + it.replace("'", "'\\''") + "'" }

    fun argvHash(argv: List<String>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        argv.forEach { digest.update(it.toByteArray(Charsets.UTF_8)); digest.update(0) }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * What the phone signs. The hash comes from the command shown on the screen, so a changed
     * command, server, question or answer makes the signature worthless.
     */
    fun decisionText(pin: String, ask: ServerAsk, choice: String): String =
        listOf("tarasec-decision-v1", pin, ask.id, argvHash(ask.argv), choice).joinToString("\n")

    /** The code the owner types on the server for this phone's key: 80 bits. */
    fun keyCode(publicKey: ByteArray): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        val bits = java.math.BigInteger(1, MessageDigest.getInstance("SHA-256").digest(publicKey).copyOf(10))
        return (15 downTo 0).map { alphabet[bits.shiftRight(it * 5).toInt() and 31] }.joinToString("").chunked(4).joinToString("-")
    }
}

/** One approval key per server. The private key is made in the Android Keystore and cannot leave it. */
object ServerApprovalKey {
    private fun alias(url: String) = "managed-server-approval:$url"
    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    /** The public key (SPKI); made on first use. */
    @Synchronized
    fun public(url: String): ByteArray {
        store().getCertificate(alias(url))?.let { return it.publicKey.encoded }
        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
        generator.initialize(KeyGenParameterSpec.Builder(alias(url), KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1")).setDigests(KeyProperties.DIGEST_SHA256).build())
        return generator.generateKeyPair().public.encoded
    }

    fun sign(url: String, text: String): String {
        val key = store().getKey(alias(url), null) as? PrivateKey ?: error("This phone's approval key is missing. Allow the phone again.")
        val raw = Signature.getInstance("SHA256withECDSA").run { initSign(key); update(text.toByteArray(Charsets.UTF_8)); sign() }
        return Base64.getEncoder().encodeToString(raw)
    }

    fun remove(url: String) = try { store().deleteEntry(alias(url)) } catch (_: java.security.GeneralSecurityException) { }
}
