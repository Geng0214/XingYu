package com.ai.assistance.operit.data.backup

import android.content.Context
import android.util.AtomicFile
import com.ai.assistance.operit.data.db.AppDatabase
import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.security.CredentialVault
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class DailyBackupInfo(val enabled: Boolean, val created: List<Long>)

internal fun backupDue(latest: Long?, today: LocalDate, zone: ZoneId): Boolean =
    latest == null || Instant.ofEpochMilli(latest).atZone(zone).toLocalDate() < today

internal class DailyBackups(context: Context, private val db: AppDatabase, private val vault: CredentialVault) {
    private val directory = File(context.noBackupFilesDir, "daily")
    private val lock = Mutex()
    private val status = MutableStateFlow<DailyBackupInfo?>(null)
    val info = status.asStateFlow()

    private fun records(): List<Long> {
        if (!directory.exists()) return emptyList()
        val files = directory.listFiles() ?: throw ChatFailure("FILE")
        return files.filter { it.isFile && it.name.matches(Regex("[0-9]{13}\\.cbackup")) }
            .map { it.nameWithoutExtension.toLong() }.sortedDescending()
    }

    private fun refresh() { status.value = DailyBackupInfo(vault.dailyEnabled(), records()) }
    private fun archive(stamp: Long) = AtomicFile(File(directory, "$stamp.cbackup"))

    suspend fun disable() = lock.withLock {
        vault.disableDaily()
        refresh()
    }

    suspend fun enable(password: CharArray, checkAccess: () -> Unit) = lock.withLock {
        checkAccess()
        check(!vault.dailyEnabled())
        BackupFormat.checkPassword(password)
        capture(password, checkAccess)
        checkAccess()
        vault.enableDaily(password)
        refresh()
    }

    suspend fun refreshAndCapture(checkAccess: () -> Unit) = lock.withLock {
        checkAccess()
        refresh()
        val current = requireNotNull(status.value)
        val zone = ZoneId.systemDefault()
        if (current.enabled && backupDue(current.created.firstOrNull(), LocalDate.now(zone), zone)) {
            val password = vault.dailyPassword()
            try { capture(password, checkAccess) } finally { password.fill('\u0000') }
            refresh()
        }
    }

    suspend fun read(stamp: Long, checkAccess: () -> Unit): ByteArray = lock.withLock {
        checkAccess()
        require(stamp in records())
        archive(stamp).openRead().use { BackupFormat.read(it, checkAccess) }
    }

    private suspend fun capture(password: CharArray, checkAccess: () -> Unit) {
        val snapshot = BackupRepository(db, vault).snapshot(false, checkAccess)
        require(snapshot.createdAt in 1000000000000L..9999999999999L)
        check(snapshot.createdAt !in records())
        val bytes = BackupFormat.encrypt(snapshot, password)
        try {
            checkAccess()
            check(directory.isDirectory || directory.mkdirs())
            val target = archive(snapshot.createdAt)
            val output = target.startWrite()
            try {
                output.write(bytes)
                checkAccess()
                target.finishWrite(output)
            } catch (error: Throwable) {
                target.failWrite(output)
                throw error
            }
            val verified = target.openRead().use { BackupFormat.read(it) }
            try {
                if (!MessageDigest.isEqual(verified, bytes)) {
                    target.delete()
                    throw ChatFailure("FILE")
                }
            } finally { verified.fill(0) }
            // 仅在新文件已完成回读后轮换应用私有副本，不触及用户导出的文件。
            checkAccess()
            records().drop(3).forEach { old ->
                val file = archive(old)
                file.delete()
                check(!file.baseFile.exists())
            }
        } finally { bytes.fill(0) }
    }
}
