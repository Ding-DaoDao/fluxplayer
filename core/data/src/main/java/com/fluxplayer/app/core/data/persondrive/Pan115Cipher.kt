package com.fluxplayer.app.core.data.persondrive

import java.math.BigInteger
import java.security.SecureRandom
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import org.json.JSONObject

/** 115 m115 协议，参考 wenxi 与 SheltonZhu/115driver（MIT，见 docs/licenses/115driver.txt）。 */
internal class Pan115Cipher(
    private val key: ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) },
    private val padding: () -> Int = { SecureRandomHolder.random.nextInt(255) + 1 },
) {
    init { require(key.size == 16) }
    private object SecureRandomHolder { val random = SecureRandom() }
    companion object {
        private val modulus = BigInteger("8686980c0f5a24c4b9d43020cd2c22703ff3f450756529058b1cf88f09b8602136477198a6e2683149659bd122c33592fdb5ad47944ad1ea4d36c6b172aad6338c3bb6ac6227502d010993ac967d1aef00f0c8e038de2e4d3bc2ec368af2e9f10a6f1eda4f7262f136420c07c331b871bf139f74f3010e3c4fe57df3afb71683", 16)
        private val table = intArrayOf(0xf0,0xe5,0x69,0xae,0xbf,0xdc,0xbf,0x8a,0x1a,0x45,0xe8,0xbe,0x7d,0xa6,0x73,0xb8,0xde,0x8f,0xe7,0xc4,0x45,0xda,0x86,0xc4,0x9b,0x64,0x8b,0x14,0x6a,0xb4,0xf1,0xaa,0x38,0x01,0x35,0x9e,0x26,0x69,0x2c,0x86,0x00,0x6b,0x4f,0xa5,0x36,0x34,0x62,0xa6,0x2a,0x96,0x68,0x18,0xf2,0x4a,0xfd,0xbd,0x6b,0x97,0x8f,0x4d,0x8f,0x89,0x13,0xb7,0x6c,0x8e,0x93,0xed,0x0e,0x0d,0x48,0x3e,0xd7,0x2f,0x88,0xd8,0xfe,0xfe,0x7e,0x86,0x50,0x95,0x4f,0xd1,0xeb,0x83,0x26,0x34,0xdb,0x66,0x7b,0x9c,0x7e,0x9d,0x7a,0x81,0x32,0xea,0xb6,0x33,0xde,0x3a,0xa9,0x59,0x34,0x66,0x3b,0xaa,0xba,0x81,0x60,0x48,0xb9,0xd5,0x81,0x9c,0xf8,0x6c,0x84,0x77,0xff,0x54,0x78,0x26,0x5f,0xbe,0xe8,0x1e,0x36,0x9f,0x34,0x80,0x5c,0x45,0x2c,0x9b,0x76,0xd5,0x1b,0x8f,0xcc,0xc3,0xb8,0xf5)
        private val clientKey = intArrayOf(0x78,0x06,0xad,0x4c,0x33,0x86,0x5d,0x18,0x4c,0x01,0x3f,0x46)
        private fun derive(seed: ByteArray, size: Int) = IntArray(size) { i ->
            (((seed[i].toInt() and 255) + table[size * i]) and 255) xor table[size * (size - i - 1)]
        }
        private fun xor(data: ByteArray, key: IntArray): ByteArray {
            val mod = data.size % 4
            return ByteArray(data.size) { i -> ((data[i].toInt() and 255) xor key[(if (i < mod) i else i - mod) % key.size]).toByte() }
        }
        private fun rsa(bytes: ByteArray): ByteArray {
            val value = BigInteger(1, bytes)
            require(value < modulus) { "115 加密响应无效" }
            val result = value.modPow(BigInteger.valueOf(65537), modulus).toByteArray()
            val unsigned = if (result.size > 128) result.copyOfRange(result.size - 128, result.size) else result
            return ByteArray(128 - unsigned.size) + unsigned
        }
    }
    fun encode(payload: JSONObject): String {
        val bytes = key + xor(xor(payload.toString().toByteArray(Charsets.UTF_8), derive(key, 4)).reversedArray(), clientKey)
        val output = java.io.ByteArrayOutputStream()
        for (offset in bytes.indices step 117) {
            val part = bytes.copyOfRange(offset, minOf(offset + 117, bytes.size))
            val block = byteArrayOf(0, 2) + ByteArray(125 - part.size) { padding().also { require(it in 1..255) }.toByte() } + byteArrayOf(0) + part
            output.write(rsa(block))
        }
        return output.toByteArray().toByteString().base64()
    }
    fun decode(encoded: String): JSONObject {
        require(encoded.length <= 1024 * 1024) { "115 下载响应过大" }
        val bytes = requireNotNull(encoded.decodeBase64()) { "115 下载响应无法解密" }.toByteArray()
        require(bytes.isNotEmpty() && bytes.size % 128 == 0) { "115 加密响应长度无效" }
        val output = java.io.ByteArrayOutputStream()
        for (offset in bytes.indices step 128) {
            val block = rsa(bytes.copyOfRange(offset, offset + 128))
            val separator = (2 until block.size).firstOrNull { block[it] == 0.toByte() } ?: -1
            require(block[0] == 0.toByte() && block[1].toInt() in 1..2 && separator >= 10) { "115 加密响应填充无效" }
            output.write(block, separator + 1, block.size - separator - 1)
        }
        val result = output.toByteArray()
        require(result.size > 16) { "115 下载响应为空" }
        val decoded = xor(xor(result.copyOfRange(16, result.size), derive(result.copyOfRange(0, 16), 12)).reversedArray(), derive(key, 4))
        return JSONObject(decoded.toString(Charsets.UTF_8))
    }
}
