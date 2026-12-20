package com.phoneuse.hardened

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal object Vault {
    private const val STORE = "AndroidKeyStore"
    private const val ALIAS = "phoneuse.routine.v1"

    @Synchronized private fun secret(): SecretKey {
        val store = KeyStore.getInstance(STORE)
        store.load(null)
        if (store.containsAlias(ALIAS)) return store.getKey(ALIAS, null) as SecretKey
        val generator = KeyGenerator.getInstance("AES", STORE)
        generator.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        return generator.generateKey()
    }

    fun seal(id: String, text: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secret())
        cipher.updateAAD(id.toByteArray())
        return Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + "." +
            Base64.encodeToString(cipher.doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    fun open(id: String, value: String): String {
        val parts = value.split('.')
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, Base64.decode(parts[0], 0)))
        cipher.updateAAD(id.toByteArray())
        return String(cipher.doFinal(Base64.decode(parts[1], 0)), Charsets.UTF_8)
    }
}
