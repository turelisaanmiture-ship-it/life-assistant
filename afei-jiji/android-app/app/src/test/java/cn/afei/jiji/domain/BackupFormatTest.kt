package cn.afei.jiji.domain

import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.AppSettings
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class BackupFormatTest {
    private val json = Json { encodeDefaults = true; classDiscriminator = "recordType" }
    private fun empty() = BackupSnapshot(createdAt = 1, sequence = 0, settings = AppSettings(), ledger = emptyList(), plans = emptyList(), progress = emptyList(), planEvents = emptyList(), notes = emptyList(), drafts = emptyList(), measurements = emptyList(), quotas = emptyList(), quotaRevisions = emptyList(), profiles = emptyList(), memories = emptyList(), evidence = emptyList(), exclusions = emptyList(), messages = emptyList(), turns = emptyList(), batches = emptyList(), history = emptyList(), reminders = emptyList())
    @Test fun emptyBackupIsAValidFirstInstallation() { empty().validate(json, LocalDate.parse("2026-11-01")) }
    @Test fun erasedMemoryStillNeedsAValidIdentity() {
        val memory = Memory(newMeta("epoch", id = "", now = 1).copy(version = 1, deletedAt = 2), "", MemoryKind.FACT, valid = false)
        assertTrue(runCatching { empty().copy(memories = listOf(memory)).validate(json, LocalDate.now()) }.isFailure)
    }
    @Test fun malformedForgetConstraintIsRejectedBeforeRestorePreview() {
        val exclusion = MemoryExclusion("forget", memoryHash("一条印象"), "not-json", 1)
        assertTrue(runCatching { empty().copy(exclusions = listOf(exclusion)).validate(json, LocalDate.now()) }.isFailure)
    }
    @Test fun orphanMemoryEvidenceCannotPassValidation() {
        val evidence = MemoryEvidence("missing", "manual", "attestation", 1, "memory")
        assertTrue(runCatching { empty().copy(evidence = listOf(evidence)).validate(json, LocalDate.now()) }.isFailure)
    }
    @Test fun futureVersionAndOrphanProgressAreRejected() {
        assertTrue(runCatching { empty().copy(formatVersion = 2).validate(json, LocalDate.now()) }.isFailure)
        assertTrue(runCatching { empty().copy(progress = listOf(PlanProgress("missing", "2026-11-01", true, 1, 1, 1))).validate(json, LocalDate.now()) }.isFailure)
    }
    @Test fun receiptCannotPointToAnUnrelatedHistoryEvent() {
        val batch = ChangeBatch("batch", "hash", null, null, "用户", "epoch", 1, "[\"missing\"]")
        assertTrue(runCatching { empty().copy(batches = listOf(batch)).validate(json, LocalDate.now()) }.isFailure)
    }
    @Test fun forgottenFactDoesNotReturnFromAnOldBackup() {
        val meta = newMeta("old", id = "memory", now = 1).copy(version = 1)
        val memory = Memory(meta, "习惯早起", MemoryKind.FACT)
        val evidence = MemoryEvidence("memory", "message", "source", 1, "message")
        val exclusion = MemoryExclusion("forget", memoryHash(memory.content), json.encodeToString(listOf(evidence)), 2)
        val source = Message(newMeta("old", id = "source", now = 1).copy(version = 1), "user", "我习惯早起", null)
        val incoming = empty().copy(memories = listOf(memory), evidence = listOf(evidence), messages = listOf(source))
        val restored = incoming.applyExclusions(listOf(exclusion), json, 3)
        assertEquals("", restored.memories.single().content)
        assertFalse(restored.memories.single().valid)
        assertEquals(source.text, restored.messages.single().text)
        assertTrue(restored.evidence.isEmpty())
    }
    @Test fun exclusionIdentityCannotBeOverwrittenByAnImportedValue() {
        val exclusion = MemoryExclusion("same", "old-hash", "[]", 1)
        assertTrue(runCatching { empty().copy(exclusions = listOf(exclusion.copy(contentHash = "other-hash"))).applyExclusions(listOf(exclusion), json, 3) }.isFailure)
    }
    @Test fun historyMergePreservesCompletedUndoButRejectsDifferentActions() {
        val event = ChangeEvent("id", "batch", "用户", "backup", "backup", "restore", "恢复", "恢复", null, null, null, 1, 1)
        val merged = mergeHistory(listOf(event.copy(undone = true, undoEventId = "undo")), listOf(event))
        assertTrue(merged.single().undone)
        assertTrue(runCatching { mergeHistory(listOf(event), listOf(event.copy(action = "其他操作"))) }.isFailure)
    }
}
