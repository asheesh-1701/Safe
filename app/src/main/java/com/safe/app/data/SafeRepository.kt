package com.safe.app.data

import android.content.Context
import at.favre.lib.crypto.bcrypt.BCrypt
import com.google.gson.Gson
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class SafeRepository(context: Context) {
    private val database = SafeDatabase.get(context)
    private val dao = database.captureDao()
    private val encryption = Encryption()
    private val gson = Gson()
    private val prefs = context.getSharedPreferences("safe_prefs", Context.MODE_PRIVATE)

    fun captures(): Flow<List<Capture>> =
        dao.observeAll().map { entities ->
            entities.mapNotNull { entity ->
                runCatching {
                    val capture = gson.fromJson(encryption.decrypt(entity.encryptedPayload), Capture::class.java)
                    capture.copy(updatedAt = entity.updatedAt)
                }.getOrNull()
            }
        }

    suspend fun getCaptures(): List<Capture> =
        dao.getAll().mapNotNull { entity ->
            runCatching {
                val capture = gson.fromJson(encryption.decrypt(entity.encryptedPayload), Capture::class.java)
                capture.copy(updatedAt = entity.updatedAt)
            }.getOrNull()
        }

    suspend fun save(capture: Capture) {
        val now = System.currentTimeMillis()
        val id = capture.id.ifBlank { Encryption.newId() }
        val payload = capture.copy(id = id, updatedAt = now)
        dao.upsert(
            CaptureEntity(
                id = id,
                encryptedPayload = encryption.encrypt(gson.toJson(payload)),
                updatedAt = now
            )
        )
    }

    suspend fun delete(capture: Capture) {
        dao.getAll().firstOrNull { it.id == capture.id }?.let { dao.delete(it) }
    }

    suspend fun renameCategory(oldName: String, newName: String) {
        val captures = dao.getAll().map { entity ->
            gson.fromJson(encryption.decrypt(entity.encryptedPayload), Capture::class.java)
        }
        captures
            .filter { it.category.ifBlank { "Uncategorized" } == oldName }
            .forEach { save(it.copy(category = newName.trim())) }
    }

    suspend fun deleteCategory(categoryName: String) {
        val captures = dao.getAll().map { entity ->
            gson.fromJson(encryption.decrypt(entity.encryptedPayload), Capture::class.java)
        }
        captures
            .filter { it.category.ifBlank { "Uncategorized" } == categoryName }
            .forEach { save(it.copy(category = "")) }
    }

    suspend fun replaceAll(captures: List<Capture>) {
        dao.deleteAll()
        captures.forEach { save(it) }
    }

    suspend fun exportEncrypted(password: String): ByteArray {
        val captures = dao.getAll().map { entity ->
            gson.fromJson(encryption.decrypt(entity.encryptedPayload), Capture::class.java)
        }
        val plaintext = gson.toJson(ExportPayload(captures = captures)).toByteArray(Charsets.UTF_8)
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val secret = deriveKey(password, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secret, GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(plaintext)
        val header = "SAFE1".toByteArray(Charsets.US_ASCII)
        return ByteArrayOutputStream().apply {
            write(header)
            write(salt)
            write(iv)
            write(encrypted)
        }.toByteArray()
    }

    suspend fun importEncrypted(bytes: ByteArray, password: String) {
        require(bytes.size > 32)
        require(bytes.copyOfRange(0, 5).toString(Charsets.US_ASCII) == "SAFE1")
        val salt = bytes.copyOfRange(5, 21)
        val iv = bytes.copyOfRange(21, 33)
        val encrypted = bytes.copyOfRange(33, bytes.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, salt), GCMParameterSpec(128, iv))
        val plaintext = cipher.doFinal(encrypted).toString(Charsets.UTF_8)
        val payload = gson.fromJson(plaintext, ExportPayload::class.java)
        require(payload.version == 1)
        replaceAll(payload.captures)
    }

    private fun deriveKey(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, 240_000, 256)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(key, "AES")
    }

    fun setPin(pin: String) {
        val hash = BCrypt.withDefaults().hashToString(12, pin.toCharArray())
        prefs.edit().putString("pin_hash", hash).apply()
    }

    fun verifyPin(pin: String): Boolean {
        val hash = prefs.getString("pin_hash", null) ?: return false
        return BCrypt.verifyer().verify(pin.toCharArray(), hash).verified
    }

    fun hasPin(): Boolean = prefs.contains("pin_hash")

    fun setBiometricEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("biometric", enabled).apply()
    }

    fun biometricEnabled(): Boolean = prefs.getBoolean("biometric", false)
}
