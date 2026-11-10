package cn.afei.jiji.domain

import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.AppSettings
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class BackupFormatTest {
    private val json = Json { encodeDefaults = true; classDiscriminator = "recordType" }
    private fun empty() = BackupSnapshot(createdAt = 1, sequence = 0, settings = AppSettings(), ledger = emptyList(), plans = emptyList(), progress = emptyList(), planEvents = emptyList(), notes = emptyList(), drafts = emptyList(), measurements = emptyList(), quotas = emptyList(), quotaRevisions = emptyList(), profiles = emptyList(), memories = emptyList(), evidence = emptyList(), exclusions = emptyList(), messages = emptyList(), turns = emptyList(), batches = emptyList(), history = emptyList(), reminders = emptyList())
    @Test fun sourceBoundConversationNotesRoundTripAndInvalidSourcesAreDroppedOnRestore() {
        val source = Message(newMeta("old", id = "raw", now = 100).copy(version = 1), "user", "每周练三次", null)
        val brief = ConversationNote("brief", "old", "训练", "每周三次", json.encodeToString(listOf(ConversationSource("raw", 1))), 100, 100)
        val original = empty().copy(messages = listOf(source), contextNotes = listOf(brief))
        val decoded = json.decodeFromString<BackupSnapshot>(json.encodeToString(original))
        decoded.validate(json, LocalDate.parse("2026-11-10"))
        assertEquals(brief, decoded.applyExclusions(emptyList(), json, 200).contextNotes.single())
        assertTrue(decoded.copy(messages = listOf(source.copy(meta = source.meta.copy(version = 2)))).applyExclusions(emptyList(), json, 200).contextNotes.isEmpty())
        assertTrue(decoded.copy(messages = listOf(source.copy(archived = true))).applyExclusions(emptyList(), json, 200).contextNotes.isEmpty())
        val exclusion = MemoryExclusion("forget", memoryHash("每周练三次"), "[]", 150)
        assertTrue(decoded.applyExclusions(listOf(exclusion), json, 200).contextNotes.isEmpty())
        val legacy = JsonObject(json.encodeToJsonElement(original).jsonObject - "contextNotes")
        assertTrue(json.decodeFromJsonElement<BackupSnapshot>(legacy).contextNotes.isEmpty())
    }
    @Test fun oldSettingsKeepTheirStyleWhileNewPersonaAndProfileFieldsRoundTrip() {
        val legacy = json.encodeToJsonElement(AppSettings(personality = "少说两句，直接一点")).jsonObject
        val restored = json.decodeFromJsonElement<AppSettings>(JsonObject(legacy - setOf("persona", "contextMode")))
        assertEquals("少说两句，直接一点", restored.personality)
        assertEquals("管家", restored.persona.name); assertEquals("economy", restored.contextMode)
        val memory = Memory(newMeta("epoch", id = "name", now = 1).copy(version = 1), "叫我小晟", MemoryKind.FACT, slot = "name")
        val value = empty().copy(settings = restored.copy(persona = restored.persona.copy(name = "阿飞")), memories = listOf(memory))
        val roundTrip = json.decodeFromString<BackupSnapshot>(json.encodeToString(value))
        roundTrip.validate(json, LocalDate.parse("2026-11-01"))
        assertEquals("阿飞", roundTrip.settings.persona.name); assertEquals("name", roundTrip.memories.single().slot)
    }
    @Test fun conflictingProfileSlotsAreRejectedBeforeRestore() {
        val a = Memory(newMeta("epoch", id = "a", now = 1).copy(version = 1), "住杭州", MemoryKind.FACT, slot = "home_city")
        val b = a.copy(meta = a.meta.copy(id = "b"), content = "住苏州")
        assertTrue(runCatching { empty().copy(memories = listOf(a, b)).validate(json, LocalDate.now()) }.isFailure)
    }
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
