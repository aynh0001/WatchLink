package com.wearlink.assistant.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.flyfishxu.kadb.cert.KadbPrivateKeyStore
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * ADB 主机私钥存储。
 *
 * 私钥必须跨进程重启保留，否则每次启动都要重新配对（手表会不断弹出授权）。
 * 这里把 PEM 用 Android Keystore 中的 AES-256 密钥做 AES/GCM 加密后落盘：
 * 密钥本身不可导出，即使 APK 数据目录被拷走也无法还原出 ADB 私钥。
 */
class EncryptedKeyStore(context: Context) : KadbPrivateKeyStore {

    private val file = File(context.filesDir, "adb_identity.bin")

    override fun readPrivateKeyPem(): ByteArray? {
        if (!file.exists()) return null
        return runCatching {
            val payload = file.readBytes()
            if (payload.size <= IV_SIZE) return@runCatching null
            val iv = payload.copyOfRange(0, IV_SIZE)
            val cipherText = payload.copyOfRange(IV_SIZE, payload.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, iv))
            cipher.doFinal(cipherText)
        }.getOrNull()
    }

    override fun writePrivateKeyPemAtomic(privateKeyPem: ByteArray) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val payload = cipher.iv + cipher.doFinal(privateKeyPem)
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeBytes(payload)
        if (file.exists()) file.delete()
        if (!temp.renameTo(file)) {
            file.writeBytes(payload)
            temp.delete()
        }
    }

    override fun clear() {
        runCatching { file.delete() }
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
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
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "watchlink_adb_identity_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
        const val TAG_BITS = 128
    }
}
