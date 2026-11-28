package com.fluxplayer.app.core.datastore.serializer

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.fluxplayer.app.core.common.Logger
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 本地 DataStore 中备份 WebDAV 密码的 Android Keystore 加密工具。
 *
 * 仅用于保护本机 `datastore/backup_webdav.json` 落盘，不影响无密码 ZIP 备份包。
 * 旧明文在读取时原样兼容，下次写入时自动升级为 `enc:v1:` 密文。
 */
internal object LocalPasswordCrypto {
    private const val TAG = "LocalPasswordCrypto"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "fluxplayer_backup_webdav_key"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val PREFIX = "enc:v1:"
    private const val GCM_TAG_BITS = 128
    private const val AAD_TEXT = "backup_webdav.password"

    fun encode(plain: String): String {
        if (plain.isBlank() || plain.startsWith(PREFIX)) return plain
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            cipher.updateAAD(AAD_TEXT.toByteArray(Charsets.UTF_8))
            val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            val iv = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
            val body = Base64.encodeToString(encrypted, Base64.NO_WRAP)
            "$PREFIX$iv:$body"
        }.getOrElse { error ->
            Logger.logError(TAG, "Failed to encrypt backup WebDAV password: $error")
            plain
        }
    }

    fun decode(stored: String): String {
        if (stored.isBlank() || !stored.startsWith(PREFIX)) return stored
        return runCatching {
            val payload = stored.removePrefix(PREFIX)
            val separator = payload.indexOf(':')
            require(separator > 0) { "Invalid encrypted password format" }
            val iv = Base64.decode(payload.substring(0, separator), Base64.NO_WRAP)
            val body = Base64.decode(payload.substring(separator + 1), Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(AAD_TEXT.toByteArray(Charsets.UTF_8))
            String(cipher.doFinal(body), Charsets.UTF_8)
        }.getOrElse { error ->
            Logger.logError(TAG, "Failed to decrypt backup WebDAV password: $error")
            ""
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }
}
