package app.webview.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Stores the last route encrypted with an app-scoped, non-exportable Android Keystore key. */
internal class RecoveryUrlStore(context: Context) {
    private val prefs = context.getSharedPreferences("webview_recovery", Context.MODE_PRIVATE)
    private val alias = "webview_recovery_key"

    private fun key(create: Boolean): SecretKey? {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        if (!create) return null
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
            generateKey()
        }
    }

    data class Record(val url: String, val scrollY: Int)

    fun save(url: String, scrollY: Int) {
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key(true))
            val encrypted = cipher.doFinal(org.json.JSONObject().put("url", url).put("scrollY", scrollY).toString().toByteArray(Charsets.UTF_8))
            prefs.edit().putString("url", Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)).apply()
        } catch (_: Exception) { clear() }
    }

    fun read(): Record? {
        return try {
            val encoded = prefs.getString("url", null) ?: return null
            val data = Base64.decode(encoded, Base64.NO_WRAP)
            require(data.size > 28)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(false) ?: error("Missing recovery key"), GCMParameterSpec(128, data.copyOfRange(0, 12)))
            val json = org.json.JSONObject(cipher.doFinal(data.copyOfRange(12, data.size)).toString(Charsets.UTF_8))
            Record(json.getString("url"), json.getInt("scrollY"))
        } catch (_: Exception) { clear(); null }
    }

    fun clear() { prefs.edit().remove("url").apply() }
}
