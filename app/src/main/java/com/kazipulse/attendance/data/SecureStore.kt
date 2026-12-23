package com.kazipulse.attendance.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Everything sensitive kept on the device: cached profiles, PIN verifiers, per-profile session tokens. */
data class PersistedAuth(
    val workspaceUrl: String = "",
    val accounts: List<com.kazipulse.attendance.core.CachedAccount> = emptyList(),
    val tokens: Map<String, String> = emptyMap(),
    val currentUserId: String = "",
    val deviceId: String = ""
)

/**
 * Small encrypted key-value store. Payload is encrypted with an AES-256-GCM key that never leaves
 * the Android Keystore. If the key is lost (factory reset, restored backup) the payload is dropped
 * and the user signs in again.
 */
class SecureStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("kazipulse_secure", Context.MODE_PRIVATE)

    private fun secretKey(): SecretKey? {
        return try {
            val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return existing
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            generator.init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            generator.generateKey()
        } catch (e: Exception) {
            null
        }
    }

    fun loadAuth(): PersistedAuth {
        val stored = prefs.getString(KEY_PAYLOAD, null) ?: return PersistedAuth()
        return try {
            val parts = stored.split(":")
            if (parts.size != 2) return PersistedAuth()
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val ciphertext = Base64.decode(parts[1], Base64.NO_WRAP)
            val key = secretKey() ?: return PersistedAuth()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            val plain = cipher.doFinal(ciphertext).toString(Charsets.UTF_8)
            decodeAuth(JSONObject(plain))
        } catch (e: Exception) {
            prefs.edit().remove(KEY_PAYLOAD).apply()
            PersistedAuth()
        }
    }

    fun saveAuth(auth: PersistedAuth) {
        try {
            val key = secretKey() ?: return
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val ciphertext = cipher.doFinal(encodeAuth(auth).toString().toByteArray(Charsets.UTF_8))
            val payload = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ciphertext, Base64.NO_WRAP)
            prefs.edit().putString(KEY_PAYLOAD, payload).apply()
        } catch (e: Exception) {
            // If encryption fails we refuse to persist secrets in plaintext.
        }
    }

    private fun encodeAuth(auth: PersistedAuth): JSONObject {
        val root = JSONObject()
        root.put("workspaceUrl", auth.workspaceUrl)
        root.put("currentUserId", auth.currentUserId)
        root.put("deviceId", auth.deviceId)
        val accounts = JSONArray()
        for (a in auth.accounts) {
            accounts.put(JSONObject().apply {
                put("userId", a.userId)
                put("name", a.name)
                put("username", a.username)
                put("role", a.role.api)
                put("pinSalt", a.pinSalt)
                put("pinHash", a.pinHash)
                put("iterations", a.iterations)
                put("orgName", a.orgName)
                put("workspaceUrl", a.workspaceUrl)
            })
        }
        root.put("accounts", accounts)
        val tokens = JSONObject()
        for ((k, v) in auth.tokens) tokens.put(k, v)
        root.put("tokens", tokens)
        return root
    }

    private fun decodeAuth(json: JSONObject): PersistedAuth {
        val accounts = mutableListOf<com.kazipulse.attendance.core.CachedAccount>()
        val arr = json.optJSONArray("accounts") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            accounts.add(
                com.kazipulse.attendance.core.CachedAccount(
                    userId = o.optString("userId"),
                    name = o.optString("name"),
                    username = o.optString("username"),
                    role = com.kazipulse.attendance.core.Role.fromApi(o.optString("role")),
                    pinSalt = o.optString("pinSalt"),
                    pinHash = o.optString("pinHash"),
                    iterations = o.optInt("iterations", 4000),
                    orgName = o.optString("orgName"),
                    workspaceUrl = o.optString("workspaceUrl")
                )
            )
        }
        val tokens = mutableMapOf<String, String>()
        val t = json.optJSONObject("tokens") ?: JSONObject()
        for (key in t.keys()) tokens[key] = t.optString(key)
        return PersistedAuth(
            workspaceUrl = json.optString("workspaceUrl"),
            accounts = accounts,
            tokens = tokens,
            currentUserId = json.optString("currentUserId"),
            deviceId = json.optString("deviceId")
        )
    }

    companion object {
        private const val KEY_ALIAS = "kazipulse_secure_v1"
        private const val KEY_PAYLOAD = "auth_payload"
    }
}
