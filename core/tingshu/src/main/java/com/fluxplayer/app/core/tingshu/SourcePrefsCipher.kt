package com.fluxplayer.app.core.tingshu

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * JAR 书源配置（`tingshu_source_config`）的落盘加密。
 *
 * 网盘书源会把 Cookie / Token / 账号密码 / 会话快照写进 ExternalSourcePrefs，
 * 这些值以前是明文 SharedPreferences，root、备份文件或阅读器都能直接读走。
 * 这里用 AndroidKeystore 托管的 AES-GCM 加密，AAD 绑定配置键名，
 * 防止密文在键之间搬移；旧明文值由 [SourceHost] 首次读取时后台原地迁移。
 */
internal object SourcePrefsCipher {
    private const val KEY_ALIAS = "fluxplayer.tingshu.source_prefs.v1"
    private const val PREFIX = "enc1:"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val LOG_TAG = "SourcePrefs"

    fun isEncrypted(value: String): Boolean = value.startsWith(PREFIX)

    fun encrypt(key: String, plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        cipher.updateAAD(key.toByteArray(Charsets.UTF_8))
        val ciphertext = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return PREFIX + encode(cipher.iv) + ":" + encode(ciphertext)
    }

    /** 解不开时返回 null（保留密文、不覆盖用户数据），由调用方回退默认值。 */
    fun decrypt(key: String, stored: String): String? = try {
        val body = stored.substring(PREFIX.length)
        val separator = body.indexOf(':')
        require(separator > 0) { "无法识别的书源配置密文格式" }
        val iv = decode(body.substring(0, separator))
        val ciphertext = decode(body.substring(separator + 1))
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(key.toByteArray(Charsets.UTF_8))
        cipher.doFinal(ciphertext).toString(Charsets.UTF_8)
    } catch (e: Exception) {
        // 只报异常类型：日志里不出现键名以外的任何配置内容
        Log.w(LOG_TAG, "书源配置解密失败: ${e.javaClass.simpleName}")
        null
    }

    private fun encode(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)

    private fun decode(value: String): ByteArray = Base64.decode(value, Base64.NO_WRAP)

    @Volatile
    private var cachedKey: SecretKey? = null

    private fun secretKey(): SecretKey = cachedKey ?: synchronized(this) {
        cachedKey ?: run {
            val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
            (store.getKey(KEY_ALIAS, null) as? SecretKey)
                ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
                    init(
                        KeyGenParameterSpec.Builder(
                            KEY_ALIAS,
                            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                        )
                            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                            .build(),
                    )
                }.generateKey()
        }.also { cachedKey = it }
    }

    private const val KEYSTORE = "AndroidKeyStore"
}
