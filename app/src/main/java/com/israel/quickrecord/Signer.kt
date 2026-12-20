package com.israel.quickrecord

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Signature
import java.security.cert.Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/**
 * Signs evidence records with a key that is made inside the phone's secure
 * hardware and can't be copied out of it. Someone who edits a video and its
 * record can't make a new signature that fits this phone's certificate.
 *
 * Signing is an extra: if the phone can't do it, records are saved without.
 * Call from background threads only: making the key can take a few seconds.
 */
object Signer {
    private const val ALIAS = "evidence-signing-1"
    const val ALGORITHM = "SHA256withECDSA"

    private var entry: KeyStore.PrivateKeyEntry? = null
    private var failed = false

    @Synchronized
    private fun entry(): KeyStore.PrivateKeyEntry? {
        entry?.let { return it }
        if (failed) return null
        return try {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (!ks.containsAlias(ALIAS)) {
                try {
                    // With attestation the certificates also prove that the key is
                    // in secure hardware, and which app and system made it.
                    generate(attest = true)
                } catch (_: Exception) {
                    generate(attest = false)
                }
            }
            (ks.getEntry(ALIAS, null) as KeyStore.PrivateKeyEntry).also { entry = it }
        } catch (e: Exception) {
            failed = true // until the app's next start
            ErrorLog.notice(english(R.string.log_cant_sign, e.message))
            null
        }
    }

    private fun generate(attest: Boolean) {
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .apply { if (attest) setAttestationChallenge("QuickRecord evidence".toByteArray()) }
            .build()
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
            .apply { initialize(spec) }.generateKeyPair()
    }

    /** The signature of exactly these bytes, or null if this phone can't sign. */
    fun sign(bytes: ByteArray): ByteArray? {
        val key = entry()?.privateKey ?: return null
        return try {
            Signature.getInstance(ALGORITHM).run { initSign(key); update(bytes); sign() }
        } catch (e: Exception) {
            ErrorLog.notice(english(R.string.log_sign_failed, e.message))
            null
        }
    }

    /** SHA-256 of the signing certificate, to recognise the same phone in other records. */
    fun certificateSha256(): String? =
        entry()?.certificate?.let { Evidence.hex(MessageDigest.getInstance("SHA-256").digest(it.encoded)) }

    /** The signing certificate first, then the ones that vouch for it. */
    fun certificatesPem(): String? = entry()?.certificateChain?.let { pem(it.toList()) }

    fun pem(chain: List<Certificate>): String = buildString {
        for (c in chain) {
            append("-----BEGIN CERTIFICATE-----\n")
            append(Base64.getMimeEncoder(64, byteArrayOf(10)).encodeToString(c.encoded))
            append("\n-----END CERTIFICATE-----\n")
        }
    }
}
