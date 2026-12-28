package com.samantha.assistant

import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** Only pinned public assets are accepted. No caller path or bytes enter this loader. */
internal object AsrProcessBoundaryAssets {
    const val FIXTURE_SHA = "d6e768803b3bc3afcb08326677f3bb872c9beeed29af40d3579bcc14e74484f8"
    const val PCM_SHA = "05aeefa874a275ec6a3fe1130752c499201802050c66a3aad52496521ed5e418"
    const val MANIFEST_SHA = "900ea773fafac4aba25fdd3d06ac197180525701d67a10799988b7a938dd3541"
    const val CONFIG_SHA = "1e2228006d01d805ad1c267fee9f79709ca87ac51bd82b0e3f5c69ba543f0fc4"
    const val PCM_BYTES = 226560

    fun prepare(context: Context, cancelled: () -> Boolean): ByteArray {
        ModelAssets.checkCancellation(cancelled)
        val manifest = context.assets.open("model-manifest.json").use { it.readNBytes(65537) }
        check(manifest.size <= 65536 && sha256(manifest) == MANIFEST_SHA)
        check(ModelAssets.MODEL_SHA == "961d5ff98a17f4aa6de69864d0aa71fa5bac682301d2b5d17a3f24c5c99a46d4")
        val config = context.assets.open("model-ru/conf/mfcc.conf").use { it.readNBytes(132) }
        check(config.size == 131 && sha256(config) == CONFIG_SHA)
        // Existing file-only preparation validates every stock model member before native work.
        ModelAssets(context.applicationContext).prepare(cancelled)
        ModelAssets.checkCancellation(cancelled)
        val fixture = context.createPackageContext("com.samantha.assistant.test", 0)
        val wav = fixture.assets.open("asr-fixture.wav").use { it.readNBytes(226605) }
        try {
            check(wav.size == 226604 && sha256(wav) == FIXTURE_SHA)
            val header = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
            fun marker(offset: Int, value: String) = value.indices.all { wav[offset + it] == value[it].code.toByte() }
            check(marker(0, "RIFF") && header.getInt(4) == wav.size - 8 && marker(8, "WAVE"))
            check(marker(12, "fmt ") && header.getInt(16) == 16 && header.getShort(20).toInt() == 1 &&
                header.getShort(22).toInt() == 1 && header.getInt(24) == 16000 && header.getInt(28) == 32000 &&
                header.getShort(32).toInt() == 2 && header.getShort(34).toInt() == 16 &&
                marker(36, "data") && header.getInt(40) == PCM_BYTES)
            val pcm = wav.copyOfRange(44, wav.size)
            try {
                check(pcm.size == PCM_BYTES && sha256(pcm) == PCM_SHA)
                ModelAssets.checkCancellation(cancelled)
                return pcm
            } catch (failure: Throwable) {
                pcm.fill(0)
                throw failure
            }
        } finally {
            wav.fill(0)
        }
    }

    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it) }
}
