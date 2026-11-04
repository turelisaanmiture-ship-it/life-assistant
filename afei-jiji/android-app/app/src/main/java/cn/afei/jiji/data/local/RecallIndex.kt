package cn.afei.jiji.data.local

import androidx.room.*

/** Rebuildable search data. Original records, versions and evidence remain authoritative. */
@Entity(tableName = "recall_documents", indices = [Index(value = ["sourceType", "sourceId"], unique = true), Index("updatedAt")])
data class RecallDocument(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "rowid") val rowId: Long = 0,
    val sourceType: String, val sourceId: String, val sourceVersion: Long,
    val epoch: String, val createdAt: Long, val updatedAt: Long, val tokens: String,
)

@Fts4(contentEntity = RecallDocument::class, tokenizer = FtsOptions.TOKENIZER_UNICODE61)
@Entity(tableName = "recall_search")
data class RecallSearch(val tokens: String)

object RecallIndex {
    private val weak = setOf("今天", "现在", "这个", "那个", "一下", "帮我", "记住", "记得", "什么", "怎么", "已经", "就是", "还是", "可以", "时候", "最近", "以前", "之前", "我的", "我想", "了吗", "一下", "一下子")
    fun terms(text: String): Set<String> = Regex("[\\p{IsHan}]+|[a-zA-Z0-9]{2,}").findAll(text.lowercase()).flatMap { match ->
        val word = match.value
        if (word.first().code in 0x4e00..0x9fff) word.windowed(2).asSequence() else sequenceOf(word)
    }.filter { it !in weak }.toSet()

    // Only tokens constructed here enter MATCH syntax; user punctuation cannot become operators.
    fun query(text: String): String = terms(text).take(64).joinToString(" OR ") { "\"$it\"" }

    fun document(record: BusinessRecord): RecallDocument? {
        val text = when (record) {
            is Memory -> record.content.takeIf { record.valid && record.meta.deletedAt == null }
            is Message -> record.text.takeIf { record.role == "user" && !record.archived && record.meta.deletedAt == null && it.isNotBlank() }
            else -> null
        } ?: return null
        return RecallDocument(sourceType = record.kind, sourceId = record.meta.id, sourceVersion = record.meta.version,
            epoch = record.meta.epoch, createdAt = record.meta.createdAt, updatedAt = record.meta.updatedAt,
            tokens = terms(text).joinToString(" "))
    }

    /** Small committed batches make upgrading an existing history resumable after interruption. */
    suspend fun backfill(db: AppDatabase) {
        while (true) {
            val count = db.writeTransaction {
                val dao = db.dao()
                val rows: List<BusinessRecord> = dao.unindexedMemories() + dao.unindexedMessages()
                rows.forEach { row -> document(row)?.let { dao.insertRecall(it) } }
                rows.size
            }
            if (count == 0) return
            kotlinx.coroutines.yield()
        }
    }
}
