package com.example.core.security

import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Provides PIN-authenticated ECDH (secp256r1) key exchange, HKDF-SHA256 key derivation,
 * and AES-256-GCM authenticated encryption for LAN WebSocket sessions.
 * Compatible with Android 7.0+ (API 24) through Android 16 (API 37).
 */
object SessionCryptoManager {

  private const val EC_CURVE = "secp256r1"
  private const val AES_TRANSFORMATION = "AES/GCM/NoPadding"
  private const val GCM_IV_BYTES = 12
  private const val GCM_TAG_BITS = 128
  private const val HMAC_ALG = "HmacSHA256"

  private val secureRandom = SecureRandom()
  private val cipherThreadLocal = ThreadLocal.withInitial {
    Cipher.getInstance(AES_TRANSFORMATION)
  }

  data class SessionKeys(
    val aesKey: SecretKey,
    val authMacKey: ByteArray,
    val fingerprint: String,
  )

  data class EncryptedPayload(
    val ivBase64: String,
    val ciphertextBase64: String,
  )

  fun generatePairingPin(): String {
    val number = secureRandom.nextInt(1_000_000)
    return number.toString().padStart(6, '0')
  }

  fun generateSaltBase64(): String {
    val salt = ByteArray(16)
    secureRandom.nextBytes(salt)
    return encodeBase64(salt)
  }

  fun generateEcKeyPair(): KeyPair {
    val generator = KeyPairGenerator.getInstance("EC")
    generator.initialize(ECGenParameterSpec(EC_CURVE), secureRandom)
    return generator.generateKeyPair()
  }

  fun encodePublicKey(publicKey: PublicKey): String = encodeBase64(publicKey.encoded)

  fun decodePublicKey(base64: String): PublicKey {
    val bytes = decodeBase64(base64)
    val factory = KeyFactory.getInstance("EC")
    return factory.generatePublic(X509EncodedKeySpec(bytes))
  }

  fun deriveSessionKeys(
    localKeyPair: KeyPair,
    remotePublicKey: PublicKey,
    pin: String,
    saltBase64: String,
  ): SessionKeys {
    val agreement = KeyAgreement.getInstance("ECDH")
    agreement.init(localKeyPair.private)
    agreement.doPhase(remotePublicKey, true)
    val sharedSecret = agreement.generateSecret()

    val salt = decodeBase64(saltBase64)
    val pinBytes = pin.trim().toByteArray(StandardCharsets.UTF_8)
    val ikm = sharedSecret + "|".toByteArray(StandardCharsets.UTF_8) + pinBytes

    val prk = hmacSha256(salt, ikm)
    val aesBytes = hkdfExpand(prk, "GameStation-AES256-GCM".toByteArray(StandardCharsets.UTF_8), 32)
    val macBytes = hkdfExpand(prk, "GameStation-Auth-HMAC".toByteArray(StandardCharsets.UTF_8), 32)
    val fpBytes = hkdfExpand(prk, "GameStation-Fingerprint".toByteArray(StandardCharsets.UTF_8), 6)

    val fingerprint = fpBytes.joinToString("-") { byte ->
      ((byte.toInt() and 0xFF)).toString(16).uppercase().padStart(2, '0')
    }.let { hex ->
      "${hex.substring(0, 5)}-${hex.substring(6, 11)}-${hex.substring(12)}"
    }

    return SessionKeys(
      aesKey = SecretKeySpec(aesBytes, "AES"),
      authMacKey = macBytes,
      fingerprint = fingerprint,
    )
  }

  fun computeAuthProof(
    authMacKey: ByteArray,
    roleTag: String,
    serverPubBase64: String,
    clientPubBase64: String,
    saltBase64: String,
  ): String {
    val transcript = "$roleTag|$serverPubBase64|$clientPubBase64|$saltBase64"
    val mac = hmacSha256(authMacKey, transcript.toByteArray(StandardCharsets.UTF_8))
    return encodeBase64(mac)
  }

  fun verifyAuthProof(expectedBase64: String, actualBase64: String): Boolean {
    return runCatching {
      val a = decodeBase64(expectedBase64)
      val b = decodeBase64(actualBase64)
      MessageDigest.isEqual(a, b)
    }.getOrDefault(false)
  }

  fun encrypt(aesKey: SecretKey, plaintext: String): EncryptedPayload {
    val iv = ByteArray(GCM_IV_BYTES)
    secureRandom.nextBytes(iv)
    val cipher = cipherThreadLocal.get() ?: Cipher.getInstance(AES_TRANSFORMATION)
    cipher.init(Cipher.ENCRYPT_MODE, aesKey, GCMParameterSpec(GCM_TAG_BITS, iv))
    val encrypted = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
    return EncryptedPayload(
      ivBase64 = encodeBase64(iv),
      ciphertextBase64 = encodeBase64(encrypted),
    )
  }

  fun decrypt(aesKey: SecretKey, ivBase64: String, ciphertextBase64: String): String {
    val iv = decodeBase64(ivBase64)
    val ciphertext = decodeBase64(ciphertextBase64)
    val cipher = cipherThreadLocal.get() ?: Cipher.getInstance(AES_TRANSFORMATION)
    cipher.init(Cipher.DECRYPT_MODE, aesKey, GCMParameterSpec(GCM_TAG_BITS, iv))
    val plaintext = cipher.doFinal(ciphertext)
    return String(plaintext, StandardCharsets.UTF_8)
  }

  private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
    val mac = Mac.getInstance(HMAC_ALG)
    mac.init(SecretKeySpec(key, HMAC_ALG))
    return mac.doFinal(data)
  }

  private fun hkdfExpand(prk: ByteArray, info: ByteArray, length: Int): ByteArray {
    val result = ByteArray(length)
    var offset = 0
    var counter = 1
    var previous = ByteArray(0)
    while (offset < length) {
      val mac = Mac.getInstance(HMAC_ALG)
      mac.init(SecretKeySpec(prk, HMAC_ALG))
      mac.update(previous)
      mac.update(info)
      mac.update(counter.toByte())
      previous = mac.doFinal()
      val copyLen = minOf(previous.size, length - offset)
      System.arraycopy(previous, 0, result, offset, copyLen)
      offset += copyLen
      counter++
    }
    return result
  }

  private fun encodeBase64(bytes: ByteArray): String =
    Base64.encodeToString(bytes, Base64.NO_WRAP)

  private fun decodeBase64(value: String): ByteArray =
    Base64.decode(value, Base64.NO_WRAP)
}
