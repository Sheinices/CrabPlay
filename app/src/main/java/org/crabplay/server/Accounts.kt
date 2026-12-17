package org.crabplay.server

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.crabplay.api.ServerLogin
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** One local account and one remote account, bound to the exact normalized server address. */
class Accounts(context: Context) {
    private val prefs = context.getSharedPreferences("accounts", Context.MODE_PRIVATE)

    fun saved(local: Boolean) = prefs.contains(slot(local))

    fun load(address: String): ServerLogin? {
        val encoded = prefs.getString(slot(address == LOCAL), null) ?: return null
        val data = Base64.decode(encoded, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, IV_BYTES))
        cipher.updateAAD(address.toByteArray())
        val plain = cipher.doFinal(data, IV_BYTES, data.size - IV_BYTES).decodeToString()
        return ServerLogin(plain.substringBefore(':'), plain.substringAfter(':'))
    }

    fun save(address: String, login: ServerLogin?) {
        val slot = slot(address == LOCAL)
        val edit = prefs.edit()
        if (login == null) {
            edit.remove(slot)
        } else {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            check(cipher.iv.size == IV_BYTES)
            cipher.updateAAD(address.toByteArray())
            val bytes = "${login.username}:${login.password}".toByteArray()
            val encrypted = cipher.iv + cipher.doFinal(bytes)
            edit.putString(slot, Base64.encodeToString(encrypted, Base64.NO_WRAP))
        }
        if (!edit.commit()) throw IOException("Could not save credentials")
    }

    private fun slot(local: Boolean) = if (local) "local" else "remote"

    companion object {
        const val LOCAL = "embedded"
        private const val ALIAS = "org.crabplay.accounts"
        private const val IV_BYTES = 12
        private const val TRANSFORMATION = "AES/GCM/NoPadding"

        @Synchronized
        private fun key(): SecretKey {
            val store = KeyStore.getInstance("AndroidKeyStore")
            store.load(null)
            val existing = store.getKey(ALIAS, null) as? SecretKey
            if (existing != null) return existing

            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            val purposes = KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            generator.init(
                KeyGenParameterSpec.Builder(ALIAS, purposes)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            return generator.generateKey()
        }
    }
}
