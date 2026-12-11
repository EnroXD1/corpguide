package ru.tulsu.corpguide.storage

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import ru.tulsu.corpguide.domain.ConnectionConfig
import ru.tulsu.corpguide.domain.Session
import ru.tulsu.corpguide.domain.ThemeMode
import ru.tulsu.corpguide.integration.toJson
import ru.tulsu.corpguide.integration.toSession
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SessionStore(context: Context) {
    private val preferences = context.getSharedPreferences("secure_session", Context.MODE_PRIVATE)
    private val alias = "corpguide-session-v1"

    fun read(url: String): Session? {
        val encrypted = preferences.getString("ciphertext", null) ?: return null
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val iv = Base64.decode(preferences.getString("iv", null), Base64.NO_WRAP)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            val stored = JSONObject(cipher.doFinal(Base64.decode(encrypted, Base64.NO_WRAP)).decodeToString())
            if (stored.getString("url") == url) stored.getJSONObject("session").toSession() else {
                clear()
                null
            }
        } catch (_: Exception) {
            clear()
            null
        }
    }

    fun save(session: Session, url: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val saved = JSONObject().put("url", url).put("session", session.toJson())
        val encrypted = cipher.doFinal(saved.toString().encodeToByteArray())
        check(preferences.edit().putString("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString("ciphertext", Base64.encodeToString(encrypted, Base64.NO_WRAP)).commit())
    }

    fun clear() { check(preferences.edit().clear().commit()) }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return store.getKey(alias, null) as? SecretKey ?: KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore"
        ).apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
}

class SettingsRepo(context: Context) {
    private val preferences = context.getSharedPreferences("preferences", Context.MODE_PRIVATE)
    private val themeMode = MutableStateFlow(
        preferences.getString("theme", null)?.let { saved ->
            ThemeMode.entries.firstOrNull { it.name == saved }
        } ?: ThemeMode.SYSTEM
    )
    val theme = themeMode.asStateFlow()

    fun setTheme(theme: ThemeMode) {
        preferences.edit().putString("theme", theme.name).apply()
        themeMode.value = theme
    }

    fun connection() = ConnectionConfig(
        preferences.getString("url", "https://127.0.0.1:8443").orEmpty(),
        preferences.getString("serverId", "").orEmpty(),
    )

    fun activate(config: ConnectionConfig) {
        check(preferences.edit().putString("url", config.url).putString("serverId", config.serverId).commit())
    }

    fun notices(scope: String): Boolean = preferences.getBoolean("notice:$scope", true)

    fun setNotices(scope: String, enabled: Boolean) {
        preferences.edit().putBoolean("notice:$scope", enabled).apply()
    }
}
