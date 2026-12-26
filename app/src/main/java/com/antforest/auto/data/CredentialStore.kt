package com.antforest.auto.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** 支付宝登录密码：Android Keystore (AES-256-GCM) 硬件级加密，仅本机可解密。 */
object CredentialStore {
    private const val ALIAS = "antforest_cred_key"
    private const val PREF_NAME = "cred"
    private const val KEY_PWD = "pwd"
    private const val KEY_AI_API_KEY = "ai_api_key"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun saveSecret(ctx: Context, prefKey: String, plain: String) {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val ct = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        val blob = c.iv + ct
        sp(ctx).edit { putString(prefKey, Base64.encodeToString(blob, Base64.NO_WRAP)) }
    }

    private fun loadSecret(ctx: Context, prefKey: String): String? {
        val b64 = sp(ctx).getString(prefKey, null) ?: return null
        return runCatching {
            val blob = Base64.decode(b64, Base64.NO_WRAP)
            val iv = blob.copyOfRange(0, 12)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
                .apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv)) }
            String(c.doFinal(blob, 12, blob.size - 12), Charsets.UTF_8)
        }.getOrNull()
    }

    fun hasPassword(ctx: Context): Boolean = sp(ctx).contains(KEY_PWD)
    fun savePassword(ctx: Context, plain: String) = saveSecret(ctx, KEY_PWD, plain)
    fun loadPassword(ctx: Context): String? = loadSecret(ctx, KEY_PWD)
    fun clear(ctx: Context) = sp(ctx).edit { remove(KEY_PWD) }

    fun hasAiApiKey(ctx: Context): Boolean = sp(ctx).contains(KEY_AI_API_KEY)
    fun saveAiApiKey(ctx: Context, plain: String) = saveSecret(ctx, KEY_AI_API_KEY, plain)
    fun loadAiApiKey(ctx: Context): String? = loadSecret(ctx, KEY_AI_API_KEY)
    fun clearAiApiKey(ctx: Context) = sp(ctx).edit { remove(KEY_AI_API_KEY) }
}
