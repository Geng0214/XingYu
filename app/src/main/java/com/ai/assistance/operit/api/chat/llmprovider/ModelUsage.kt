package com.ai.assistance.operit.api.chat.llmprovider

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.ai.assistance.operit.data.model.ChatFailure
import java.io.File
import java.security.KeyStore
import java.time.LocalDateTime
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class UsageRound(val options: OpenAiOptions, val record: (TokenUsage) -> Unit)

/** One writer for the foreground, tool rounds and scheduled jobs in the application process. */
object ModelUsage {
    private lateinit var file: UsageFile
    private val current = MutableStateFlow<UsageLedger?>(null)
    private val writeError = MutableStateFlow(false)
    internal val ledger = current.asStateFlow()
    internal val recordingFailed = writeError.asStateFlow()

    @Synchronized
    fun initialize(context: Context) {
        check(!::file.isInitialized)
        file = UsageFile(context.applicationContext)
    }

    // Call from an IO dispatcher. Do not reset unreadable data or send requests with unknown compatibility settings.
    @Synchronized
    internal fun load(): UsageLedger {
        current.value?.let { return it }
        return try {
            file.read().also { current.value = it }
        } catch (_: Exception) {
            throw ChatFailure("STORAGE")
        }
    }

    @Synchronized
    private fun update(change: (UsageLedger) -> UsageLedger) {
        val next = change(load())
        try {
            file.write(next)
        } catch (_: Exception) {
            throw ChatFailure("STORAGE")
        }
        current.value = next
    }

    internal fun save(model: UsageModel, profile: ModelProfile) = update { it.withProfile(model, profile) }

    @Synchronized
    internal fun clearUsage() {
        update { it.clearUsage() }
        writeError.value = false
    }

    internal fun begin(model: UsageModel): UsageRound {
        val profile = load().profile(model)
        // Freeze the rate with the outbound options. A later edit cannot change the price of an in-flight call.
        return UsageRound(profile.options) { usage ->
            val record = UsageRecord(model, LocalDateTime.now().withNano(0), usage, profile.rate?.cost(usage))
            try {
                update { it.record(record) }
            } catch (_: ChatFailure) {
                // The service has already processed this request. Report a missed entry separately from chat delivery.
                writeError.value = true
            }
        }
    }
}

private class UsageFile(context: Context) {
    private val target by lazy { AtomicFile(File(context.noBackupFilesDir, "model-usage.enc")) }
    private val keyStore by lazy { KeyStore.getInstance("AndroidKeyStore").apply { load(null) } }
    private val alias = "companion.model-usage.v1"
    private val binding = alias.toByteArray()

    private fun key(): SecretKey {
        if (keyStore.containsAlias(alias)) return keyStore.getKey(alias, null) as SecretKey
        check(!exists())
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    // AtomicFile on API 26–29 can have a pending transaction under the .bak name.
    private fun exists() = target.baseFile.exists() || File(target.baseFile.path + ".bak").exists()

    fun read(): UsageLedger {
        if (!exists()) return UsageLedger()
        val sealed = target.readFully()
        check(sealed.size >= 28)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, 12))
        cipher.updateAAD(binding)
        val plain = cipher.doFinal(sealed, 12, sealed.size - 12)
        return try { UsageCodec.decode(plain) } finally { plain.fill(0) }
    }

    fun write(ledger: UsageLedger) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(binding)
        val iv = cipher.iv
        check(iv.size == 12)
        val plain = UsageCodec.encode(ledger)
        val sealed = try { cipher.doFinal(plain) } finally { plain.fill(0) }
        val stream = target.startWrite()
        try {
            stream.write(iv)
            stream.write(sealed)
            target.finishWrite(stream)
        } catch (failure: Exception) {
            target.failWrite(stream)
            throw failure
        }
    }
}
