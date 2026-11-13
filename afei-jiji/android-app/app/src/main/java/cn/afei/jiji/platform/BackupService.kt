package cn.afei.jiji.platform

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import androidx.room.deferredTransaction
import androidx.room.useReaderConnection
import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.*
import cn.afei.jiji.domain.*
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.*
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.time.Clock
import java.time.LocalDate
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

data class BackupPreview(val id: String, val createdAt: Long, val counts: Map<String, Int>)
fun interface RestoreCheckpoints { fun reached(stage: String) }
@Serializable private data class RestoreMarker(val id: String, val before: String, val after: String, val epoch: String, val settings: AppSettings)
@Serializable private data class RestorePoint(val path: String, val epoch: String, val serial: Long, val settingsRevision: Long)

@OptIn(ExperimentalSerializationApi::class)
@Singleton
class BackupService @Inject constructor(@ApplicationContext private val context: Context, private val db: AppDatabase,
    private val settings: SettingsStore, private val gate: WriteGate, private val json: Json, private val clock: Clock,
    privacy: MemoryPrivacy, private val checkpoints: RestoreCheckpoints) {
    private val dao get() = db.dao()
    private val directory = File(context.noBackupFilesDir, "restore").apply { mkdirs() }
    private val markerFile = File(directory, "restore-marker.json")
    private val pointFile = File(directory, "restore-point.json")
    private val _stage = MutableStateFlow<String?>(null)
    val stage = _stage.asStateFlow()
    private var candidate: Pair<String, BackupSnapshot>? = null
    init { privacy.register { exclusions ->
        candidate = null
        directory.listFiles().orEmpty().filter { (it.name.startsWith("before-") || it.name.startsWith("after-")) && it.extension == "json" }.forEach { file ->
            try { atomicWrite(file, read(file).applyExclusions(exclusions, json, clock.millis())) }
            catch (error: Exception) { check(file.delete()) { "印象已遗忘，但旧副本清理未完成，请重开应用重试" } }
        }
    } }

    private fun write(file: File, snapshot: BackupSnapshot) { FileOutputStream(file).use { output -> json.encodeToStream(snapshot, output); output.fd.sync() } }
    private fun read(file: File): BackupSnapshot = file.inputStream().buffered().use { json.decodeFromStream(it) }
    private inline fun <reified T> atomicWrite(file: File, value: T) {
        val atomic = AtomicFile(file)
        val output = atomic.startWrite()
        try { json.encodeToStream(value, output); atomic.finishWrite(output) } catch (e: Throwable) { atomic.failWrite(output); throw e }
    }

    private suspend fun snapshot(state: AppMeta, preference: AppSettings): BackupSnapshot = BackupSnapshot(createdAt = clock.millis(), sequence = state.writeSerial, settings = preference,
        ledger = dao.allLedger(), plans = dao.allPlans(), progress = dao.allProgress(), planEvents = dao.allPlanEvents(), notes = dao.allNotes(), drafts = dao.allDrafts(), measurements = dao.allMeasurements(),
        quotas = dao.allQuota(), quotaRevisions = dao.allQuotaRevisions(), profiles = dao.allProfiles(), memories = dao.allMemories(), evidence = dao.allEvidence(), exclusions = dao.exclusions(), messages = dao.allMessages(),
        turns = dao.allTurns(), batches = dao.allBatches(), history = dao.allHistory(), reminders = dao.allReminders(), images = dao.allImages(), contextNotes = dao.allConversationNotes(), balances = dao.allBalanceAccounts())

    suspend fun capture(): BackupSnapshot = withContext(Dispatchers.IO) {
        gate.mutex.lock()
        var held = true
        try {
            gate.checkWritable()
            db.useReaderConnection { connection -> connection.deferredTransaction {
                val state = dao.state() // Establish the WAL read snapshot while writes/settings are coordinated.
                val preference = settings.read()
                gate.mutex.unlock(); held = false
                checkpoints.reached("read_snapshot_established")
                snapshot(state, preference)
            } }
        } finally { if (held) gate.mutex.unlock() }
    }

    suspend fun export(uri: Uri) = withContext(Dispatchers.IO) {
        _stage.value = "正在准备一致性快照，可取消"
        try {
            val snapshot = capture().let { it.applyExclusions(it.exclusions, json, clock.millis()) }
            val archive = archive(snapshot)
            try {
                _stage.value = "正在写入备份文件，可取消"
                context.contentResolver.openOutputStream(uri, "wt")?.use { output -> archive.inputStream().use { copyCancellable(it, output) } } ?: error("无法写入所选位置")
                context.contentResolver.openInputStream(uri)?.use { input -> validateArchive(input, decode = false); Unit } ?: error("文件写入后无法核对，请保留当前数据并重试")
            } finally { archive.delete() }
        } finally { _stage.value = null }
    }

    private fun archive(snapshot: BackupSnapshot): File {
        val payload = File.createTempFile("payload-", ".json", context.cacheDir)
        val output = File.createTempFile("afei-backup-", ".zip", context.cacheDir)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            DigestOutputStream(payload.outputStream().buffered(), digest).use { json.encodeToStream(snapshot, it) }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            ZipOutputStream(output.outputStream().buffered()).use { zip ->
                zip.putNextEntry(ZipEntry("payload.json")); payload.inputStream().use { it.copyTo(zip) }; zip.closeEntry()
                zip.putNextEntry(ZipEntry("manifest.json")); zip.write(json.encodeToString(BackupManifest.serializer(), BackupManifest(createdAt = snapshot.createdAt, counts = snapshot.counts(), payloadSha256 = hash)).toByteArray()); zip.closeEntry()
            }
            return output
        } catch (e: Throwable) { output.delete(); throw e } finally { payload.delete() }
    }

    private suspend fun copyCancellable(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(64 * 1024)
        while (true) { currentCoroutineContext().ensureActive(); val count = input.read(buffer); if (count < 0) break; output.write(buffer, 0, count) }
    }

    private suspend fun validateArchive(input: InputStream, decode: Boolean): BackupSnapshot? {
        val payload = File.createTempFile("validate-", ".json", context.cacheDir)
        try {
            var manifest: BackupManifest? = null
            var digest: String? = null
            val seen = mutableSetOf<String>()
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    require(entry.name in setOf("payload.json", "manifest.json") && seen.add(entry.name)) { "备份结构不正确" }
                    when (entry.name) {
                        "payload.json" -> {
                            val hash = MessageDigest.getInstance("SHA-256")
                            var total = 0L
                            DigestOutputStream(payload.outputStream().buffered(), hash).use { output ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) { currentCoroutineContext().ensureActive(); val read = zip.read(buffer); if (read < 0) break; total += read; require(total <= 1024L * 1024 * 1024) { "备份超过当前设备处理范围，尚未修改本地数据" }; output.write(buffer, 0, read) }
                            }
                            digest = hash.digest().joinToString("") { "%02x".format(it) }
                        }
                        "manifest.json" -> {
                            val bytes = ByteArrayOutputStream()
                            val buffer = ByteArray(4096)
                            while (true) { val size = zip.read(buffer); if (size < 0) break; require(bytes.size() + size <= 128 * 1024) { "备份清单异常" }; bytes.write(buffer, 0, size) }
                            manifest = json.decodeFromString<BackupManifest>(bytes.toString("UTF-8"))
                        }
                    }
                    zip.closeEntry()
                }
            }
            val m = manifest ?: error("备份不完整，缺少结束清单")
            require(seen.size == 2 && m.format == "afei-jiji-backup" && m.version == 1 && m.complete == "AFEI_JIJI_COMPLETE" && m.payloadSha256 == digest) { "备份校验失败或文件不完整，尚未修改本地数据" }
            if (!decode) return null
            val snapshot = read(payload)
            require(snapshot.counts() == m.counts && snapshot.createdAt == m.createdAt) { "备份清单与内容不对应" }
            snapshot.validate(json, LocalDate.now(clock))
            return snapshot
        } finally { payload.delete() }
    }

    suspend fun preview(uri: Uri): BackupPreview = withContext(Dispatchers.IO) {
        candidate = null
        _stage.value = "正在校验备份，可取消"
        try {
            val snapshot = context.contentResolver.openInputStream(uri)?.use { validateArchive(it, true) } ?: error("无法读取备份")
            currentCoroutineContext().ensureActive()
            val id = UUID.randomUUID().toString()
            candidate = id to snapshot
            BackupPreview(id, snapshot.createdAt, snapshot.counts())
        } finally { _stage.value = null }
    }

    fun cancelPreview() { candidate = null }

    suspend fun restore(previewId: String, includeMemories: Boolean): Unit = withContext(Dispatchers.IO) {
        val pending = candidate?.takeIf { it.first == previewId } ?: error("请重新选择并校验备份")
        gate.mutex.withLock {
            gate.checkWritable()
            gate.restoring(true)
            try { withContext(NonCancellable) { restoreLocked(pending.second, includeMemories) } }
            catch (error: Throwable) { if (markerFile.exists()) gate.fail("恢复尚未完成，请重开应用继续恢复；当前禁止新写入"); throw error }
            finally { gate.restoring(false); _stage.value = null }
        }
        candidate = null
    }

    private suspend fun restoreLocked(incoming: BackupSnapshot, includeMemories: Boolean) {
        _stage.value = "正在保留恢复前副本"
        val state = dao.state()
        val before = db.useReaderConnection { it.deferredTransaction { snapshot(state, settings.read()) } }
        val exclusions = before.exclusions + incoming.exclusions
        val cleanBefore = before.applyExclusions(exclusions, json, clock.millis())
        val memoryChoice = if (includeMemories) incoming else incoming.copy(memories = before.memories, evidence = before.evidence)
        val cleanIncoming = memoryChoice.applyExclusions(exclusions, json, clock.millis())
        val history = mergeHistory(cleanBefore.history, cleanIncoming.history)
        val batches = (cleanBefore.batches + cleanIncoming.batches).groupBy { it.id }.map { (_, versions) ->
            require(versions.map { it.copy(epoch = "") }.distinct().size == 1) { "同一批次对应不同执行内容，未恢复数据" }; versions.first()
        }
        val merged = cleanIncoming.copy(history = history, batches = batches, sequence = maxOf(before.sequence, incoming.sequence))
        merged.validate(json, LocalDate.now(clock))
        val id = UUID.randomUUID().toString()
        val beforeFile = File(directory, "before-$id.json")
        val afterFile = File(directory, "after-$id.json")
        write(beforeFile, cleanBefore); write(afterFile, merged)
        checkpoints.reached("snapshots_written")
        val restoredSettings = merged.settings.copy(revision = before.settings.revision + 1, externalAiAcknowledged = false)
        val marker = RestoreMarker(id, beforeFile.name, afterFile.name, UUID.randomUUID().toString(), restoredSettings)
        atomicWrite(markerFile, marker)
        checkpoints.reached("marker_written")
        _stage.value = "正在替换数据，请等待完成"
        replaceDatabase(merged, marker, state)
        checkpoints.reached("database_replaced")
        finishRestore(marker)
    }

    private suspend fun replaceDatabase(value: BackupSnapshot, marker: RestoreMarker, before: AppMeta) = db.writeTransaction {
        dao.clearBalanceAccounts(); dao.clearLedger(); dao.clearPlans(); dao.clearProgress(); dao.clearPlanEvents(); dao.clearNotes(); dao.clearDrafts()
        dao.clearMeasurements(); dao.clearQuota(); dao.clearQuotaRevisions(); dao.clearProfiles(); dao.clearMemories(); dao.clearAllEvidence()
        dao.clearImages(); dao.clearMessages(); dao.clearTurns(); dao.clearBatches(); dao.clearHistory(); dao.clearReminders(); dao.clearGuidance(); dao.clearConversationNotes()
        fun BusinessRecord.rebased() = withMeta(meta.copy(epoch = marker.epoch))
        (value.balances + value.ledger + value.plans + value.notes + value.measurements + value.quotas + value.profiles + value.memories + value.messages).forEach { dao.putRecord(it.rebased()) }
        value.images.forEach { dao.putImage(it) }; value.contextNotes.forEach { dao.putConversationNote(it.copy(epoch = marker.epoch)) }
        value.progress.forEach { dao.put(it) }; value.planEvents.forEach { dao.put(it) }; value.drafts.forEach { dao.put(it) }
        value.quotaRevisions.forEach { dao.put(it) }; value.evidence.forEach { dao.put(it) }; value.exclusions.forEach { dao.put(it) }
        value.turns.forEach { dao.put(it.copy(epoch = marker.epoch, state = if (it.state == "done") "done" else "interrupted", frozenActions = null, guidanceId = null, taskJson = "{}")) }
        value.batches.forEach { dao.put(it) }; value.history.forEach { dao.put(it) }
        // Old reminder tasks are not replayed. The coordinator rebuilds future valid plans.
        val batchId = "restore:${marker.id}"
        val eventId = UUID.randomUUID().toString()
        dao.put(ChangeEvent(eventId, batchId, "用户", "backup", "backup", marker.id, "恢复", "从本地备份恢复数据", null, null, null, 1, clock.millis(), zoneId = clock.zone.id))
        dao.put(ChangeBatch(batchId, sha256(marker.id), null, null, "用户", marker.epoch, clock.millis(), json.encodeToString(listOf(eventId))))
        dao.put(before.copy(epoch = marker.epoch, generation = before.generation + 1, writeSerial = maxOf(before.writeSerial, value.sequence) + 1, lastRestoreId = marker.id, contextCutoffAt = value.exclusions.maxOfOrNull { it.at } ?: 0, contextBoundaryReason = if (value.exclusions.isEmpty()) "restore" else "forget"))
    }

    private suspend fun finishRestore(marker: RestoreMarker) {
        settings.replaceUnderBarrier(marker.settings)
        checkpoints.reached("settings_replaced")
        val current = dao.state()
        atomicWrite(pointFile, RestorePoint(marker.before, current.epoch, current.writeSerial, marker.settings.revision))
        checkpoints.reached("point_written")
        markerFile.delete(); File(directory, marker.after).delete()
        directory.listFiles().orEmpty().filter { it.name.startsWith("before-") && it.extension == "json" && it.name != marker.before }.forEach { it.delete() }
    }

    suspend fun recoverBeforeOpening() = withContext(Dispatchers.IO) {
        if (!markerFile.exists()) return@withContext
        gate.mutex.withLock {
            gate.restoring(true)
            try {
                val marker = AtomicFile(markerFile).openRead().use { json.decodeFromStream<RestoreMarker>(it) }
                val state = dao.state()
                if (state.lastRestoreId != marker.id) {
                    val next = read(File(directory, marker.after))
                    next.validate(json, LocalDate.now(clock))
                    replaceDatabase(next, marker, state)
                }
                finishRestore(marker)
            } finally { gate.restoring(false) }
        }
    }

    suspend fun undoRestore() = withContext(Dispatchers.IO) {
        gate.mutex.withLock {
            gate.checkWritable()
            val point = if (pointFile.exists()) pointFile.inputStream().use { json.decodeFromStream<RestorePoint>(it) } else error("没有可撤回的恢复")
            val state = dao.state()
            require(state.epoch == point.epoch && state.writeSerial == point.serial && settings.read().revision == point.settingsRevision) { "恢复后已有新内容，请先导出当前备份，再选择恢复前副本" }
            val previous = read(File(directory, point.path))
            gate.restoring(true)
            try { withContext(NonCancellable) { restoreLocked(previous, true) } }
            catch (error: Throwable) { if (markerFile.exists()) gate.fail("恢复尚未完成，请重开应用继续恢复；当前禁止新写入"); throw error }
            finally { gate.restoring(false); _stage.value = null }
        }
    }

    suspend fun exportRestorePoint(uri: Uri) = withContext(Dispatchers.IO) {
        val point = if (pointFile.exists()) pointFile.inputStream().use { json.decodeFromStream<RestorePoint>(it) } else error("没有恢复前副本")
        val archive = archive(read(File(directory, point.path)).applyExclusions(dao.exclusions(), json, clock.millis()))
        try {
            context.contentResolver.openOutputStream(uri, "wt")?.use { output -> archive.inputStream().use { it.copyTo(output) } } ?: error("无法写入所选位置")
            context.contentResolver.openInputStream(uri)?.use { validateArchive(it, false); Unit } ?: error("写入后无法核对副本")
        } finally { archive.delete() }
    }
}
