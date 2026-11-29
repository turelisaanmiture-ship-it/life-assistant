package cn.afei.jiji.data.local

import androidx.paging.PagingSource
import androidx.room.*
import kotlinx.coroutines.flow.Flow

private const val BALANCE_QUERY = """SELECT m.epoch,
    CASE WHEN a.id IS NULL THEN NULL ELSE a.calibratedCents-a.baselineNetCents+
    COALESCE((SELECT SUM(CASE type WHEN 'EXPENSE' THEN -cents WHEN 'INCOME' THEN cents WHEN 'REFUND' THEN cents ELSE 0 END) FROM transactions WHERE deletedAt IS NULL),0) END cents,
    COALESCE(a.version,0) version FROM app_meta m LEFT JOIN balance_accounts a ON a.id='balance' AND a.deletedAt IS NULL AND a.epoch=m.epoch WHERE m.id=1"""

@Dao
interface AppDao {
    @Upsert suspend fun put(value: BalanceAccount)
    @Query("SELECT * FROM balance_accounts WHERE id='balance'") suspend fun balanceAccount(): BalanceAccount?
    @Query(BALANCE_QUERY) fun observeBalance(): Flow<BalanceReadout?>
    @Query(BALANCE_QUERY) suspend fun currentBalance(): BalanceReadout?
    @Query("SELECT COALESCE(SUM(CASE type WHEN 'EXPENSE' THEN -cents WHEN 'INCOME' THEN cents WHEN 'REFUND' THEN cents ELSE 0 END),0) FROM transactions WHERE deletedAt IS NULL") suspend fun ledgerNet(): Long
    @Query("SELECT * FROM balance_accounts") suspend fun allBalanceAccounts(): List<BalanceAccount>
    @Query("DELETE FROM balance_accounts") suspend fun clearBalanceAccounts()
    @Query("""SELECT CASE :grouping WHEN 'day' THEN occurredDate WHEN 'week' THEN date(occurredDate,'-' || ((CAST(strftime('%w',occurredDate) AS INTEGER)+6)%7) || ' days') WHEN 'month' THEN substr(occurredDate,1,7) WHEN 'category' THEN category ELSE 'total' END bucket,
        SUM(CASE WHEN type='EXPENSE' THEN cents ELSE 0 END) expense,SUM(CASE WHEN type='INCOME' THEN cents ELSE 0 END) income,SUM(CASE WHEN type='REFUND' THEN cents ELSE 0 END) refunds,SUM(CASE WHEN type='TRANSFER' THEN cents ELSE 0 END) transfers,COUNT(*) count
        FROM transactions WHERE deletedAt IS NULL AND occurredDate BETWEEN :from AND :until GROUP BY bucket ORDER BY bucket""")
    suspend fun ledgerStatistics(from: String, until: String, grouping: String): List<LedgerBucket>
    @Query("""SELECT CASE :grouping WHEN 'day' THEN substr(measuredAt,1,10) WHEN 'week' THEN date(substr(measuredAt,1,10),'-' || ((CAST(strftime('%w',substr(measuredAt,1,10)) AS INTEGER)+6)%7) || ' days') WHEN 'month' THEN substr(measuredAt,1,7) ELSE 'total' END bucket,COUNT(*) count,
        SUM(CASE :metric WHEN 'weight' THEN weightGrams ELSE fatBasisPoints END) total,MIN(CASE :metric WHEN 'weight' THEN weightGrams ELSE fatBasisPoints END) minimum,MAX(CASE :metric WHEN 'weight' THEN weightGrams ELSE fatBasisPoints END) maximum
        FROM measurements WHERE deletedAt IS NULL AND measuredAt BETWEEN :from AND :until AND ((:metric='weight' AND weightGrams IS NOT NULL) OR (:metric='fat' AND fatBasisPoints IS NOT NULL)) GROUP BY bucket ORDER BY bucket""")
    suspend fun measurementStatistics(from: String, until: String, grouping: String, metric: String): List<MeasurementBucket>
    @Query("SELECT * FROM transactions WHERE deletedAt IS NULL AND occurredDate BETWEEN :from AND :until AND (:category='' OR category=:category) AND (:type='' OR type=:type) AND (note LIKE :text ESCAPE '!' OR category LIKE :text ESCAPE '!') ORDER BY occurredDate DESC,createdAt DESC,id DESC LIMIT :limit OFFSET :offset")
    suspend fun ledgerToolPage(from: String, until: String, category: String, type: String, text: String, limit: Int, offset: Int): List<LedgerEntry>
    @Query("SELECT COUNT(*) FROM transactions WHERE deletedAt IS NULL AND occurredDate BETWEEN :from AND :until AND (:category='' OR category=:category) AND (:type='' OR type=:type) AND (note LIKE :text ESCAPE '!' OR category LIKE :text ESCAPE '!')")
    suspend fun ledgerToolCount(from: String, until: String, category: String, type: String, text: String): Long
    @Query("SELECT * FROM notes WHERE deletedAt IS NULL AND updatedAt BETWEEN :from AND :until AND (title LIKE :text ESCAPE '!' OR body LIKE :text ESCAPE '!') ORDER BY updatedAt DESC,id DESC LIMIT :limit OFFSET :offset")
    suspend fun noteToolPage(from: Long, until: Long, text: String, limit: Int, offset: Int): List<Note>
    @Query("SELECT COUNT(*) FROM notes WHERE deletedAt IS NULL AND updatedAt BETWEEN :from AND :until AND (title LIKE :text ESCAPE '!' OR body LIKE :text ESCAPE '!')")
    suspend fun noteToolCount(from: Long, until: Long, text: String): Long
    @Query("SELECT * FROM measurements WHERE deletedAt IS NULL AND measuredAt BETWEEN :from AND :until AND (:metric='' OR (:metric='weight' AND weightGrams IS NOT NULL) OR (:metric='fat' AND fatBasisPoints IS NOT NULL)) ORDER BY measuredAt DESC,id DESC LIMIT :limit OFFSET :offset")
    suspend fun measurementToolPage(from: String, until: String, metric: String, limit: Int, offset: Int): List<Measurement>
    @Query("SELECT COUNT(*) FROM measurements WHERE deletedAt IS NULL AND measuredAt BETWEEN :from AND :until AND (:metric='' OR (:metric='weight' AND weightGrams IS NOT NULL) OR (:metric='fat' AND fatBasisPoints IS NOT NULL))")
    suspend fun measurementToolCount(from: String, until: String, metric: String): Long
    @Query("SELECT COUNT(*) FROM measurements WHERE deletedAt IS NULL AND timeKnown=0 AND measuredAt BETWEEN :from AND :until AND ((:metric='weight' AND weightGrams IS NOT NULL) OR (:metric='fat' AND fatBasisPoints IS NOT NULL))")
    suspend fun unknownMeasurementTimes(from: String, until: String, metric: String): Long
    @Query("SELECT * FROM memories WHERE valid=1 AND deletedAt IS NULL AND kind!='UNCONFIRMED' AND (windowEnd IS NULL OR windowEnd>=:day) AND content LIKE :text ESCAPE '!' ORDER BY updatedAt DESC,id DESC LIMIT :limit OFFSET :offset")
    suspend fun memoryToolPage(day: String, text: String, limit: Int, offset: Int): List<Memory>
    @Query("SELECT COUNT(*) FROM memories WHERE valid=1 AND deletedAt IS NULL AND kind!='UNCONFIRMED' AND (windowEnd IS NULL OR windowEnd>=:day) AND content LIKE :text ESCAPE '!'")
    suspend fun memoryToolCount(day: String, text: String): Long
    @Query("SELECT * FROM change_log WHERE targetType IN (:modules) AND (:target='' OR targetId=:target) AND (:batch='' OR batchId=:batch) AND (:event='' OR id=:event) AND (:actor='' OR actor=:actor) AND at BETWEEN :from AND :until ORDER BY at DESC,id DESC LIMIT :limit OFFSET :offset")
    suspend fun changeToolPage(modules: List<String>, target: String, batch: String, event: String, actor: String, from: Long, until: Long, limit: Int, offset: Int): List<ChangeEvent>
    @Query("SELECT COUNT(*) FROM change_log WHERE targetType IN (:modules) AND (:target='' OR targetId=:target) AND (:batch='' OR batchId=:batch) AND (:event='' OR id=:event) AND (:actor='' OR actor=:actor) AND at BETWEEN :from AND :until")
    suspend fun changeToolCount(modules: List<String>, target: String, batch: String, event: String, actor: String, from: Long, until: Long): Long
    @Query("SELECT * FROM reminder_outbox WHERE epoch=:epoch AND (:id='' OR objectId=:id) AND ((objectId='quota' AND :quotaAllowed) OR (objectId!='quota' AND :planAllowed AND EXISTS(SELECT 1 FROM plans p WHERE p.id=objectId AND p.deletedAt IS NULL))) AND day BETWEEN :from AND :until ORDER BY dueAt,id LIMIT :limit OFFSET :offset")
    suspend fun reminderToolPage(epoch: String, id: String, from: String, until: String, limit: Int, offset: Int, planAllowed: Boolean = true, quotaAllowed: Boolean = true): List<ReminderTask>
    @Query("SELECT COUNT(*) FROM reminder_outbox WHERE epoch=:epoch AND (:id='' OR objectId=:id) AND ((objectId='quota' AND :quotaAllowed) OR (objectId!='quota' AND :planAllowed AND EXISTS(SELECT 1 FROM plans p WHERE p.id=objectId AND p.deletedAt IS NULL))) AND day BETWEEN :from AND :until")
    suspend fun reminderToolCount(epoch: String, id: String, from: String, until: String, planAllowed: Boolean = true, quotaAllowed: Boolean = true): Long
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun initialize(value: AppMeta): Long
    @Upsert suspend fun put(value: AppMeta)
    @Query("SELECT * FROM app_meta WHERE id=1") suspend fun state(): AppMeta
    @Query("SELECT * FROM app_meta WHERE id=1") fun observeState(): Flow<AppMeta?>
    @Query("SELECT at FROM change_log WHERE at>=:since AND undone=0") fun observeChangeMoments(since: Long): Flow<List<ChangeMoment>>
    @Query("SELECT category, SUM(cents) total FROM transactions WHERE deletedAt IS NULL AND type='EXPENSE' AND occurredDate BETWEEN :from AND :until GROUP BY category ORDER BY total DESC, category LIMIT 4")
    fun observeExpenseByCategory(from: String, until: String): Flow<List<CategoryTotal>>

    @Upsert suspend fun put(value: LedgerEntry)
    @Upsert suspend fun put(value: Plan)
    @Upsert suspend fun put(value: PlanProgress)
    @Upsert suspend fun put(value: PlanEvent)
    @Upsert suspend fun put(value: Note)
    @Upsert suspend fun put(value: NoteDraft)
    @Upsert suspend fun put(value: Measurement)
    @Upsert suspend fun put(value: Quota)
    @Upsert suspend fun put(value: QuotaRevision)
    @Upsert suspend fun put(value: Profile)
    @Upsert suspend fun upsertMemory(value: Memory)
    @Transaction suspend fun put(value: Memory) {
        upsertMemory(value); deleteRecall("memory", value.meta.id)
        RecallIndex.document(value)?.let { insertRecall(it) }
    }
    @Upsert suspend fun put(value: MemoryEvidence)
    @Upsert suspend fun put(value: MemoryExclusion)
    @Upsert suspend fun upsertMessage(value: Message)
    @Transaction suspend fun put(value: Message) {
        upsertMessage(value); deleteRecall("message", value.meta.id)
        RecallIndex.document(value)?.let { insertRecall(it) }
    }
    @Insert suspend fun insertRecall(value: RecallDocument)
    @Query("DELETE FROM recall_documents WHERE sourceType=:type AND sourceId=:id") suspend fun deleteRecall(type: String, id: String)
    @Query("DELETE FROM recall_documents WHERE sourceType=:type") suspend fun clearRecall(type: String)
    @Query("DELETE FROM recall_documents WHERE sourceType='memory' AND sourceId IN (SELECT id FROM memories WHERE valid=0 OR deletedAt IS NOT NULL)") suspend fun clearInvalidRecall()
    @Query("SELECT * FROM memories WHERE valid=1 AND deletedAt IS NULL AND NOT EXISTS(SELECT 1 FROM recall_documents d WHERE d.sourceType='memory' AND d.sourceId=memories.id) LIMIT 400")
    suspend fun unindexedMemories(): List<Memory>
    @Query("SELECT * FROM messages WHERE role='user' AND archived=0 AND deletedAt IS NULL AND trim(text)<>'' AND NOT EXISTS(SELECT 1 FROM recall_documents d WHERE d.sourceType='message' AND d.sourceId=messages.id) LIMIT 400")
    suspend fun unindexedMessages(): List<Message>
    @Query("""SELECT d.* FROM recall_search JOIN recall_documents d ON d.rowid=recall_search.rowid
        WHERE recall_search MATCH :query AND d.sourceType=:type AND d.epoch=:epoch AND d.createdAt>:since AND d.createdAt<=:until
        AND (d.sourceType!='memory' OR EXISTS(SELECT 1 FROM memories m WHERE m.id=d.sourceId AND m.valid=1 AND m.deletedAt IS NULL AND (:day='' OR m.windowEnd IS NULL OR m.windowEnd>=:day)))
        ORDER BY (length(offsets(recall_search))-length(replace(offsets(recall_search),' ',''))) DESC,d.updatedAt DESC,d.rowid DESC LIMIT :limit""")
    suspend fun recall(query: String, type: String, epoch: String, since: Long, until: Long, limit: Int = 200, day: String = ""): List<RecallDocument>
    @Insert suspend fun putImage(value: ChatImage)
    @Query("SELECT * FROM chat_images WHERE messageId=:id ORDER BY position,id") suspend fun messageImages(id: String): List<ChatImage>
    @Query("SELECT * FROM chat_images WHERE messageId=:id ORDER BY position,id") fun observeMessageImages(id: String): Flow<List<ChatImage>>
    @Query("SELECT * FROM chat_images") suspend fun allImages(): List<ChatImage>
    @Query("DELETE FROM chat_images") suspend fun clearImages()
    @Query("UPDATE messages SET archived=1 WHERE archived=0") suspend fun archiveMessageRows()
    @Transaction suspend fun archiveConversation() { archiveMessageRows(); clearRecall("message") }
    @Query("SELECT * FROM messages WHERE role='user' AND imageCount>0 AND archived=0 AND deletedAt IS NULL AND epoch=:epoch AND createdAt>:since AND createdAt<=:until ORDER BY createdAt DESC,id DESC LIMIT 1")
    suspend fun latestImageMessage(epoch: String, since: Long, until: Long): Message?
    @Upsert suspend fun putConversationNote(value: ConversationNote)
    @Query("SELECT * FROM conversation_notes WHERE epoch=:epoch ORDER BY updatedAt DESC,id DESC LIMIT :limit")
    suspend fun conversationNotes(epoch: String, limit: Int = 8): List<ConversationNote>
    @Query("SELECT * FROM conversation_notes") suspend fun allConversationNotes(): List<ConversationNote>
    @Query("DELETE FROM conversation_notes") suspend fun clearConversationNotes()
    @Query("SELECT * FROM messages WHERE id IN (:ids)") suspend fun messagesByIds(ids: List<String>): List<Message>
    @Query("SELECT * FROM messages WHERE turnId IN (:ids) ORDER BY createdAt,id") suspend fun messagesForTurns(ids: List<String>): List<Message>
    @Query("SELECT * FROM messages WHERE epoch=:epoch AND archived=0 AND deletedAt IS NULL AND createdAt>:since AND createdAt<=:until AND text LIKE :query ESCAPE '!' ORDER BY createdAt DESC,id DESC LIMIT :limit")
    suspend fun searchConversationRows(epoch: String, since: Long, until: Long, query: String, limit: Int): List<Message>
    @Query("SELECT COUNT(*) FROM messages WHERE epoch=:epoch AND archived=0 AND deletedAt IS NULL AND createdAt>:since AND createdAt<=:until")
    suspend fun conversationCount(epoch: String, since: Long, until: Long): Long
    @Query("SELECT * FROM ai_turns WHERE epoch=:epoch AND createdAt>:since AND createdAt<:until AND taskJson<>'{}' ORDER BY createdAt DESC,id DESC LIMIT :limit")
    suspend fun contextTasks(epoch: String, since: Long, until: Long, limit: Int = 8): List<AiTurn>
    @Query("SELECT * FROM plans WHERE deletedAt IS NULL AND title LIKE :query ESCAPE '!' AND startDate<=:until AND (endDate IS NULL OR endDate>=:from OR adjustmentsJson<>'[]') AND (:groupId='' OR groupId=:groupId) ORDER BY createdAt DESC,id DESC LIMIT :limit OFFSET :offset")
    suspend fun queryPlanPage(from: String, until: String, query: String, limit: Int, offset: Int, groupId: String = ""): List<Plan>
    @Query("SELECT COUNT(*) FROM plans WHERE deletedAt IS NULL AND title LIKE :query ESCAPE '!' AND startDate<=:until AND (endDate IS NULL OR endDate>=:from OR adjustmentsJson<>'[]') AND (:groupId='' OR groupId=:groupId)")
    suspend fun countQueryPlans(from: String, until: String, query: String, groupId: String = ""): Long
    @Query("SELECT * FROM plans WHERE deletedAt IS NULL AND (:groupId='' OR groupId=:groupId) AND (title LIKE :query ESCAPE '!' OR groupLabel LIKE :query ESCAPE '!') ORDER BY createdAt,id")
    suspend fun planTargets(query: String = "%", groupId: String = ""): List<Plan>
    @Query("SELECT * FROM messages WHERE epoch=:epoch AND archived=0 AND deletedAt IS NULL AND createdAt>:since AND createdAt<:at ORDER BY createdAt DESC,id DESC LIMIT :limit")
    suspend fun conversationBefore(epoch: String, since: Long, at: Long, limit: Int): List<Message>
    @Query("SELECT * FROM messages WHERE epoch=:epoch AND archived=0 AND deletedAt IS NULL AND createdAt>:since AND createdAt>:at AND createdAt<=:until ORDER BY createdAt,id LIMIT :limit")
    suspend fun conversationAfter(epoch: String, since: Long, at: Long, until: Long, limit: Int): List<Message>
    @Upsert suspend fun put(value: AiTurn)
    @Upsert suspend fun put(value: GuidanceSession)
    @Query("SELECT * FROM guidance_sessions WHERE id=:id") suspend fun guidance(id: String): GuidanceSession?
    @Query("SELECT * FROM guidance_sessions WHERE id IN (:ids)") suspend fun guidances(ids: List<String>): List<GuidanceSession>
    @Query("SELECT * FROM guidance_sessions WHERE epoch=:epoch AND generation=:generation AND updatedAt>=:since AND stage!='closed' ORDER BY updatedAt DESC,rowid DESC LIMIT 1")
    suspend fun latestGuidance(epoch: String, generation: Long, since: Long): GuidanceSession?
    @Query("DELETE FROM guidance_sessions WHERE goalMessageId=:id OR id IN (SELECT guidanceId FROM ai_turns WHERE userMessageId=:id OR assistantMessageId=:id)")
    suspend fun invalidateGuidanceMessage(id: String)
    @Query("DELETE FROM guidance_sessions") suspend fun clearGuidance()
    @Query("UPDATE guidance_sessions SET generation=:next,revision=revision+1 WHERE epoch=:epoch AND generation=:previous")
    suspend fun rebindGuidance(epoch: String, previous: Long, next: Long)
    @Query("SELECT * FROM ai_turns WHERE epoch=:epoch AND guidanceId=:guidanceId ORDER BY createdAt DESC,rowid DESC LIMIT 12")
    suspend fun guidanceTurns(epoch: String, guidanceId: String): List<AiTurn>
    @Query("DELETE FROM guidance_sessions WHERE updatedAt<:before") suspend fun expireGuidance(before: Long)
    @Insert suspend fun put(value: ChangeBatch)
    @Upsert suspend fun put(value: ChangeEvent)
    @Upsert suspend fun put(value: ReminderTask)

    @Query("SELECT * FROM transactions WHERE id=:id") suspend fun ledger(id: String): LedgerEntry?
    @Query("SELECT * FROM plans WHERE id=:id") suspend fun plan(id: String): Plan?
    @Query("SELECT * FROM notes WHERE id=:id") suspend fun note(id: String): Note?
    @Query("SELECT * FROM notes WHERE id=:id") fun observeNote(id: String): Flow<Note?>
    @Query("SELECT * FROM measurements WHERE id=:id") suspend fun measurement(id: String): Measurement?
    @Query("SELECT * FROM quota WHERE id='quota'") suspend fun quota(): Quota?
    @Query("SELECT * FROM quota WHERE id='quota'") fun observeQuota(): Flow<Quota?>
    @Query("SELECT * FROM profile WHERE id='profile'") suspend fun profile(): Profile?
    @Query("SELECT * FROM profile WHERE id='profile'") fun observeProfile(): Flow<Profile?>
    @Query("SELECT * FROM memories WHERE id=:id") suspend fun memory(id: String): Memory?
    @Query("SELECT * FROM memories WHERE slot=:slot AND deletedAt IS NULL ORDER BY updatedAt DESC LIMIT 1") suspend fun memoryBySlot(slot: String): Memory?
    @Query("SELECT * FROM memories WHERE content=:content AND kind=:kind AND deletedAt IS NULL ORDER BY updatedAt DESC LIMIT 1") suspend fun memoryWithContent(content: String, kind: MemoryKind): Memory?
    @Query("SELECT * FROM memories WHERE valid=1 AND deletedAt IS NULL AND slot IS NOT NULL AND (windowEnd IS NULL OR windowEnd>=:day) ORDER BY updatedAt DESC LIMIT 4") suspend fun profileMemories(day: String): List<Memory>
    @Query("SELECT * FROM memories WHERE valid=1 AND deletedAt IS NULL AND (windowEnd IS NULL OR windowEnd>=:day) AND content LIKE :text ESCAPE '\\' ORDER BY updatedAt DESC LIMIT :limit") suspend fun searchMemories(day: String, text: String, limit: Int = 50): List<Memory>
    @Query("SELECT * FROM messages WHERE id=:id") suspend fun message(id: String): Message?
    @Query("SELECT * FROM messages WHERE id=:id") fun observeMessage(id: String): Flow<Message?>
    @Query("SELECT * FROM ai_turns WHERE id=:id") suspend fun turn(id: String): AiTurn?
    @Query("SELECT * FROM ai_turns WHERE id=:id") fun observeTurn(id: String): Flow<AiTurn?>
    @Query("SELECT * FROM ai_turns WHERE id IN (:ids)") suspend fun turns(ids: List<String>): List<AiTurn>
    @Query("SELECT * FROM change_log WHERE batchId IN (:ids) ORDER BY at,id") suspend fun eventsForBatches(ids: List<String>): List<ChangeEvent>
    @Query("SELECT * FROM transactions WHERE id IN (:ids)") suspend fun ledgerByIds(ids: List<String>): List<LedgerEntry>
    @Query("SELECT EXISTS(SELECT 1 FROM transactions WHERE deletedAt IS NULL AND type=:type AND cents=:cents AND occurredDate=:day AND trim(note)=trim(:note))")
    suspend fun hasSimilarLedger(type: LedgerType, cents: Long, day: String, note: String): Boolean
    @Query("SELECT * FROM plans WHERE id IN (:ids)") suspend fun plansByIds(ids: List<String>): List<Plan>
    @Query("SELECT * FROM notes WHERE id IN (:ids)") suspend fun notesByIds(ids: List<String>): List<Note>
    @Query("SELECT * FROM measurements WHERE id IN (:ids)") suspend fun measurementsByIds(ids: List<String>): List<Measurement>
    @Query("SELECT * FROM memories WHERE id IN (:ids)") suspend fun memoriesByIds(ids: List<String>): List<Memory>
    @Query("SELECT * FROM profile WHERE id IN (:ids)") suspend fun profilesByIds(ids: List<String>): List<Profile>
    @Query("SELECT * FROM quota WHERE id IN (:ids)") suspend fun quotaByIds(ids: List<String>): List<Quota>
    @Query("SELECT * FROM ai_turns WHERE userMessageId IN (SELECT id FROM messages WHERE archived=0 AND deletedAt IS NULL) ORDER BY createdAt DESC LIMIT 1") fun observeLatestTurn(): Flow<AiTurn?>
    @Query("SELECT * FROM change_batches WHERE id=:id") suspend fun batch(id: String): ChangeBatch?
    @Query("SELECT * FROM change_batches WHERE turnId IN (:turnIds) OR confirmationId IN (:turnIds) ORDER BY at,rowid") suspend fun taskBatches(turnIds: List<String>): List<ChangeBatch>
    @Query("SELECT * FROM change_batches WHERE actor='AI' AND turnId IN (SELECT id FROM ai_turns ORDER BY createdAt DESC LIMIT 15) ORDER BY at DESC LIMIT 5") suspend fun recentAiBatches(): List<ChangeBatch>
    @Query("SELECT * FROM change_batches b WHERE (:includeManual OR b.actor='AI') AND EXISTS (SELECT 1 FROM change_log e WHERE e.batchId=b.id AND (:module='' OR e.targetType=:module) AND (:targetId='' OR e.targetId=:targetId)) ORDER BY b.at DESC,b.rowid DESC LIMIT :limit")
    suspend fun queryBatches(module: String, targetId: String, includeManual: Boolean, limit: Int): List<ChangeBatch>
    @Query("SELECT * FROM change_batches WHERE epoch=:epoch AND at BETWEEN :from AND :until ORDER BY at DESC,rowid DESC LIMIT 3")
    suspend fun focusBatches(epoch: String, from: Long, until: Long): List<ChangeBatch>
    @Query("SELECT * FROM ai_turns WHERE state IN ('queued','querying','ready','awaiting_confirmation','confirming','replying','error','interrupted') AND userMessageId IN (SELECT id FROM messages WHERE archived=0 AND deletedAt IS NULL) ORDER BY createdAt DESC,id DESC")
    fun pendingTurns(): Flow<List<AiTurn>>
    @Query("SELECT COUNT(*) FROM ai_turns t WHERE t.state IN ('queued','querying','ready','awaiting_confirmation','confirming','replying','error','interrupted') AND t.userMessageId IN (SELECT id FROM messages WHERE archived=0 AND deletedAt IS NULL) AND NOT(t.state='confirming' AND EXISTS(SELECT 1 FROM ai_turns c WHERE c.confirmationOf=t.id AND c.state NOT IN ('done','cancelled'))) ")
    fun pendingCount(): Flow<Int>
    @Query("""SELECT * FROM (
        SELECT 'ledger' kind,id,CASE WHEN trim(note)='' THEN category ELSE note END title,CASE type WHEN 'EXPENSE' THEN '支出' WHEN 'INCOME' THEN '收入' WHEN 'REFUND' THEN '退款' ELSE '转账' END || ' · ' || category || ' · ' || printf('%.2f',cents / 100.0) || '元 · ' || occurredDate preview,updatedAt FROM transactions WHERE deletedAt IS NULL AND (note LIKE :query ESCAPE '!' OR category LIKE :query ESCAPE '!' OR printf('%.2f',cents / 100.0) LIKE :query ESCAPE '!' OR occurredDate LIKE :query ESCAPE '!')
        UNION ALL SELECT 'plan',id,title,startDate || ' · ' || COALESCE(clock,timeHint,''),updatedAt FROM plans WHERE deletedAt IS NULL AND (title LIKE :query ESCAPE '!' OR startDate LIKE :query ESCAPE '!')
        UNION ALL SELECT 'note',id,title,substr(body,1,160),updatedAt FROM notes WHERE deletedAt IS NULL AND (title LIKE :query ESCAPE '!' OR body LIKE :query ESCAPE '!')
        UNION ALL SELECT 'measurement',id,'健康测量',measuredAt || ' · ' || COALESCE(CAST(weightGrams / 1000.0 AS TEXT),'') || 'kg',updatedAt FROM measurements WHERE deletedAt IS NULL AND (measuredAt LIKE :query ESCAPE '!' OR CAST(weightGrams / 1000.0 AS TEXT) LIKE :query ESCAPE '!' OR '体重 体脂 健康测量' LIKE :query ESCAPE '!')
        UNION ALL SELECT 'profile',id,'健康资料',COALESCE(birthday,'') || ' · ' || COALESCE(CAST(heightMm / 10.0 AS TEXT),'') || 'cm',updatedAt FROM profile WHERE deletedAt IS NULL AND ('健康资料 身高 生日' LIKE :query ESCAPE '!' OR birthday LIKE :query ESCAPE '!')
        UNION ALL SELECT 'quota',id,'支出配额',period || ' · ' || printf('%.2f',limitCents / 100.0) || '元',updatedAt FROM quota WHERE deletedAt IS NULL AND ('支出配额 限额' LIKE :query ESCAPE '!' OR printf('%.2f',limitCents / 100.0) LIKE :query ESCAPE '!')
        UNION ALL SELECT 'memory',id,'个人印象',substr(content,1,160),updatedAt FROM memories WHERE deletedAt IS NULL AND valid=1 AND (windowEnd IS NULL OR windowEnd>=:today) AND content LIKE :query ESCAPE '!'
        ) ORDER BY updatedAt DESC,id DESC""")
    fun searchPages(query: String, today: String): PagingSource<Int, SearchHit>
    @Query("SELECT * FROM change_batches WHERE confirmationId=:id") suspend fun confirmedBatch(id: String): ChangeBatch?
    @Query("SELECT * FROM change_log WHERE id=:id") suspend fun event(id: String): ChangeEvent?
    @Query("SELECT * FROM change_log WHERE batchId=:id ORDER BY at,id") suspend fun batchEvents(id: String): List<ChangeEvent>
    @Query("SELECT * FROM change_log WHERE batchId=:id ORDER BY at,id") fun observeBatchEvents(id: String): Flow<List<ChangeEvent>>

    @Query("SELECT * FROM transactions WHERE deletedAt IS NULL AND occurredDate BETWEEN :start AND :end AND (:type='' OR type=:type) AND (note LIKE :query ESCAPE '!' OR category LIKE :query ESCAPE '!' OR (CAST(cents / 100 AS TEXT) || '.' || substr('00' || CAST(cents % 100 AS TEXT),-2,2)) LIKE :query ESCAPE '!') ORDER BY occurredDate DESC,COALESCE(occurredTime,'') DESC,createdAt DESC,id")
    fun ledgerPages(start: String, end: String, type: String, query: String): PagingSource<Int, LedgerEntry>
    @Query("SELECT COALESCE(SUM(CASE WHEN type='EXPENSE' THEN cents ELSE 0 END),0) expense, COALESCE(SUM(CASE WHEN type='INCOME' THEN cents ELSE 0 END),0) income,COALESCE(SUM(CASE WHEN type='REFUND' THEN cents ELSE 0 END),0) refunds,COALESCE(SUM(CASE WHEN type='TRANSFER' THEN cents ELSE 0 END),0) transfers,COUNT(*) count FROM transactions WHERE deletedAt IS NULL AND occurredDate BETWEEN :start AND :end")
    fun observeTotals(start: String, end: String): Flow<LedgerTotals>
    @Query("SELECT COALESCE(SUM(CASE WHEN type='EXPENSE' THEN cents ELSE 0 END),0) expense, COALESCE(SUM(CASE WHEN type='INCOME' THEN cents ELSE 0 END),0) income,COALESCE(SUM(CASE WHEN type='REFUND' THEN cents ELSE 0 END),0) refunds,COALESCE(SUM(CASE WHEN type='TRANSFER' THEN cents ELSE 0 END),0) transfers,COUNT(*) count FROM transactions WHERE deletedAt IS NULL AND occurredDate BETWEEN :start AND :end AND (:type='' OR type=:type) AND (note LIKE :query ESCAPE '!' OR category LIKE :query ESCAPE '!' OR (CAST(cents / 100 AS TEXT) || '.' || substr('00' || CAST(cents % 100 AS TEXT),-2,2)) LIKE :query ESCAPE '!')")
    fun observeFilteredTotals(start: String, end: String, type: String, query: String): Flow<LedgerTotals>
    @Query("SELECT COALESCE(SUM(cents),0) FROM transactions WHERE deletedAt IS NULL AND type='EXPENSE' AND occurredDate BETWEEN :start AND :end AND (:allCategories OR category IN (:categories))")
    suspend fun quotaSpent(start: String, end: String, allCategories: Boolean, categories: List<String>): Long
    @Query("SELECT * FROM transactions WHERE deletedAt IS NULL AND occurredDate BETWEEN :from AND :until AND (:category='' OR category=:category) AND (note LIKE :text OR category LIKE :text) ORDER BY occurredDate DESC,createdAt DESC LIMIT :limit")
    suspend fun queryLedger(from: String, until: String, category: String, text: String, limit: Int): List<LedgerEntry>
    @Query("SELECT COALESCE(SUM(CASE WHEN type='EXPENSE' THEN cents ELSE 0 END),0) expense, COALESCE(SUM(CASE WHEN type='INCOME' THEN cents ELSE 0 END),0) income,COALESCE(SUM(CASE WHEN type='REFUND' THEN cents ELSE 0 END),0) refunds,COALESCE(SUM(CASE WHEN type='TRANSFER' THEN cents ELSE 0 END),0) transfers,COUNT(*) count FROM transactions WHERE deletedAt IS NULL AND occurredDate BETWEEN :from AND :until AND (:category='' OR category=:category) AND (:type='' OR type=:type) AND (note LIKE :text ESCAPE '!' OR category LIKE :text ESCAPE '!')")
    suspend fun queryTotals(from: String, until: String, category: String, text: String, type: String = ""): LedgerTotals
    @Query("SELECT * FROM plans WHERE deletedAt IS NULL AND title LIKE :query AND startDate<=:until AND (endDate IS NULL OR endDate>=:from OR adjustmentsJson<>'[]') ORDER BY createdAt DESC LIMIT :limit")
    suspend fun queryPlans(from: String, until: String, query: String, limit: Int): List<Plan>
    @Query("SELECT * FROM notes WHERE deletedAt IS NULL AND (title LIKE :query OR body LIKE :query) ORDER BY updatedAt DESC LIMIT :limit")
    suspend fun queryNotes(query: String, limit: Int): List<Note>
    @Query("SELECT * FROM measurements WHERE deletedAt IS NULL AND measuredAt BETWEEN :from AND :until ORDER BY measuredAt DESC LIMIT :limit")
    suspend fun queryMeasurements(from: String, until: String, limit: Int): List<Measurement>
    @Query("SELECT * FROM measurements WHERE deletedAt IS NULL AND measuredAt<=:until AND ((:metric='weight' AND weightGrams IS NOT NULL) OR (:metric='fat' AND fatBasisPoints IS NOT NULL)) ORDER BY measuredAt DESC,id DESC LIMIT 1")
    suspend fun latestMeasurement(metric: String, until: String): Measurement?
    @Query("SELECT * FROM quota_revisions WHERE effectiveDate<=:day ORDER BY effectiveDate DESC,`order` DESC LIMIT 1")
    suspend fun quotaRevision(day: String): QuotaRevision?
    @Query("SELECT * FROM quota_revisions ORDER BY effectiveDate,`order`") fun observeQuotaRevisions(): Flow<List<QuotaRevision>>

    @Query("SELECT * FROM plans WHERE deletedAt IS NULL ORDER BY createdAt,id") fun observePlans(): Flow<List<Plan>>
    @Query("SELECT * FROM transactions WHERE deletedAt IS NULL ORDER BY occurredDate DESC,COALESCE(occurredTime,'') DESC,createdAt DESC,id DESC LIMIT 1") fun observeLatestLedger(): Flow<LedgerEntry?>
    @Query("SELECT * FROM notes WHERE deletedAt IS NULL ORDER BY updatedAt DESC,id DESC LIMIT 1") fun observeLatestNote(): Flow<Note?>
    @Query("SELECT COUNT(*) FROM plans WHERE deletedAt IS NULL") suspend fun storedPlanCount(): Long
    @Query("SELECT * FROM plan_progress WHERE day=:day") fun observeProgress(day: String): Flow<List<PlanProgress>>
    @Query("SELECT * FROM plan_progress WHERE planId=:id ORDER BY day") suspend fun progress(id: String): List<PlanProgress>
    @Query("SELECT * FROM plan_progress WHERE planId=:id AND day=:day") suspend fun progress(id: String, day: String): PlanProgress?
    @Query("SELECT * FROM plan_progress WHERE planId=:id AND day BETWEEN :from AND :until ORDER BY day DESC LIMIT :limit") suspend fun queryProgress(id: String, from: String, until: String, limit: Int): List<PlanProgress>
    @Query("SELECT * FROM plan_events WHERE day<=:day ORDER BY `order`,at") fun observePlanEvents(day: String): Flow<List<PlanEvent>>
    @Query("SELECT * FROM plan_events WHERE planId=:id ORDER BY `order`,at") suspend fun planEvents(id: String): List<PlanEvent>
    @Query("SELECT * FROM plan_events WHERE planId=:id AND day<=:day ORDER BY `order` DESC,at DESC LIMIT 1") suspend fun lastPlanEvent(id: String, day: String): PlanEvent?

    @Query("SELECT * FROM notes WHERE deletedAt IS NULL AND (title LIKE :query OR body LIKE :query) ORDER BY updatedAt DESC,id")
    fun notePages(query: String): PagingSource<Int, Note>
    @Query("SELECT * FROM drafts WHERE recordId=:recordId AND dismissed=0 ORDER BY updatedAt DESC LIMIT 1") suspend fun latestDraft(recordId: String): NoteDraft?
    @Query("SELECT * FROM drafts WHERE recordId IS NULL AND dismissed=0 ORDER BY updatedAt DESC LIMIT 1") suspend fun latestNewDraft(): NoteDraft?
    @Query("SELECT * FROM drafts WHERE id=:id") suspend fun draft(id: String): NoteDraft?
    @Query("UPDATE drafts SET dismissed=1 WHERE id=:id AND revision<=:revision") suspend fun dismissDraft(id: String, revision: Long)

    @Query("SELECT * FROM measurements WHERE deletedAt IS NULL AND measuredAt BETWEEN :from AND :until ORDER BY measuredAt,id")
    fun observeMeasurements(from: String, until: String): Flow<List<Measurement>>
    @Query("SELECT * FROM measurements WHERE deletedAt IS NULL ORDER BY measuredAt DESC,id LIMIT 1") fun observeLatestMeasurement(): Flow<Measurement?>
    @Query("SELECT * FROM measurements WHERE deletedAt IS NULL AND weightGrams IS NOT NULL ORDER BY measuredAt,id LIMIT 1") fun observeFirstWeight(): Flow<Measurement?>
    @Query("SELECT * FROM measurements WHERE deletedAt IS NULL AND weightGrams IS NOT NULL ORDER BY measuredAt DESC,id DESC LIMIT 1") fun observeLatestWeight(): Flow<Measurement?>
    @Query("SELECT * FROM measurements WHERE deletedAt IS NULL AND fatBasisPoints IS NOT NULL ORDER BY measuredAt,id LIMIT 1") fun observeFirstFat(): Flow<Measurement?>
    @Query("SELECT * FROM measurements WHERE deletedAt IS NULL AND fatBasisPoints IS NOT NULL ORDER BY measuredAt DESC,id DESC LIMIT 1") fun observeLatestFat(): Flow<Measurement?>
    @Query("SELECT * FROM measurements WHERE deletedAt IS NULL ORDER BY measuredAt DESC,id DESC LIMIT 6") fun observeRecentMeasurements(): Flow<List<Measurement>>
    @Query("SELECT * FROM measurements WHERE deletedAt IS NULL ORDER BY measuredAt DESC,id") fun measurementPages(): PagingSource<Int, Measurement>

    @Query("SELECT * FROM messages WHERE archived=0 AND deletedAt IS NULL ORDER BY createdAt DESC,id DESC") fun messagePages(): PagingSource<Int, Message>
    @Query("SELECT * FROM messages WHERE archived=0 AND deletedAt IS NULL ORDER BY createdAt DESC,id DESC LIMIT :limit") suspend fun recentMessages(limit: Int = 30): List<Message>
    @Query("SELECT * FROM ai_turns WHERE state NOT IN ('done','cancelled','interrupted','error')") suspend fun unfinishedTurns(): List<AiTurn>
    @Query("UPDATE ai_turns SET frozenActions=NULL WHERE frozenActions IS NOT NULL") suspend fun clearFrozenActions()
    @Query("SELECT * FROM memories WHERE valid=1 AND deletedAt IS NULL AND (windowEnd IS NULL OR windowEnd>=:day) ORDER BY updatedAt DESC LIMIT 50") suspend fun activeMemories(day: String): List<Memory>
    @Query("SELECT * FROM memories WHERE deletedAt IS NULL ORDER BY updatedAt DESC") fun observeMemories(): Flow<List<Memory>>
    @Query("SELECT * FROM memory_evidence WHERE memoryId=:id") suspend fun evidence(id: String): List<MemoryEvidence>
    @Query("SELECT * FROM memory_exclusions") suspend fun exclusions(): List<MemoryExclusion>
    @Query("UPDATE memories SET valid=0 WHERE id IN (SELECT memoryId FROM memory_evidence WHERE sourceType=:kind AND sourceId=:id)") suspend fun invalidateEvidenceRows(kind: String, id: String)
    @Transaction suspend fun invalidateEvidence(kind: String, id: String) { invalidateEvidenceRows(kind, id); clearInvalidRecall() }
    @Query("UPDATE memories SET valid=0 WHERE kind='OBSERVATION' AND id IN (SELECT memoryId FROM memory_evidence WHERE module=:module)") suspend fun invalidateObservationRows(module: String)
    @Transaction suspend fun invalidateObservations(module: String) { invalidateObservationRows(module); clearInvalidRecall() }
    @Query("DELETE FROM memory_evidence WHERE memoryId=:id") suspend fun clearEvidence(id: String)

    @Query("SELECT * FROM change_log WHERE (:module='' OR module=:module) AND (:actor='' OR actor=:actor) AND at BETWEEN :from AND :until AND summary LIKE :query ORDER BY at DESC,id DESC")
    fun historyPages(module: String, actor: String, from: Long, until: Long, query: String): PagingSource<Int, ChangeEvent>
    @Query("SELECT 'ledger' kind,id,note title,deletedAt,version,epoch FROM transactions WHERE deletedAt IS NOT NULL AND (note LIKE :query OR category LIKE :query OR (CAST(cents / 100 AS TEXT) || '.' || substr('00' || CAST(cents % 100 AS TEXT),-2,2)) LIKE :query) UNION ALL SELECT 'plan',id,title,deletedAt,version,epoch FROM plans WHERE deletedAt IS NOT NULL AND title LIKE :query UNION ALL SELECT 'note',id,title,deletedAt,version,epoch FROM notes WHERE deletedAt IS NOT NULL AND (title LIKE :query OR body LIKE :query) UNION ALL SELECT 'measurement',id,measuredAt,deletedAt,version,epoch FROM measurements WHERE deletedAt IS NOT NULL UNION ALL SELECT 'message',id,'聊天记录',deletedAt,version,epoch FROM messages WHERE deletedAt IS NOT NULL ORDER BY deletedAt DESC")
    fun trashPages(query: String): PagingSource<Int, TrashItem>
    @Query("SELECT * FROM (SELECT 'ledger' kind,id,note title,deletedAt,version,epoch FROM transactions WHERE deletedAt IS NOT NULL UNION ALL SELECT 'plan',id,title,deletedAt,version,epoch FROM plans WHERE deletedAt IS NOT NULL UNION ALL SELECT 'note',id,title,deletedAt,version,epoch FROM notes WHERE deletedAt IS NOT NULL UNION ALL SELECT 'measurement',id,measuredAt,deletedAt,version,epoch FROM measurements WHERE deletedAt IS NOT NULL UNION ALL SELECT 'profile',id,'健康资料',deletedAt,version,epoch FROM profile WHERE deletedAt IS NOT NULL UNION ALL SELECT 'quota',id,'支出配额',deletedAt,version,epoch FROM quota WHERE deletedAt IS NOT NULL) WHERE (:module='' OR kind=:module) AND title LIKE :text ORDER BY deletedAt DESC,id LIMIT :limit")
    suspend fun queryTrash(module: String, text: String, limit: Int): List<TrashItem>
    @Query("SELECT * FROM (SELECT 'ledger' kind,id,note title,deletedAt,version,epoch FROM transactions WHERE deletedAt IS NOT NULL UNION ALL SELECT 'plan',id,title,deletedAt,version,epoch FROM plans WHERE deletedAt IS NOT NULL UNION ALL SELECT 'note',id,title,deletedAt,version,epoch FROM notes WHERE deletedAt IS NOT NULL UNION ALL SELECT 'measurement',id,measuredAt,deletedAt,version,epoch FROM measurements WHERE deletedAt IS NOT NULL UNION ALL SELECT 'profile',id,'健康资料',deletedAt,version,epoch FROM profile WHERE deletedAt IS NOT NULL UNION ALL SELECT 'quota',id,'支出配额',deletedAt,version,epoch FROM quota WHERE deletedAt IS NOT NULL) WHERE (:module='' OR kind=:module) AND title LIKE :text ESCAPE '!' AND deletedAt BETWEEN :from AND :until ORDER BY deletedAt DESC,id LIMIT :limit OFFSET :offset")
    suspend fun trashToolPage(module: String, text: String, limit: Int, offset: Int, from: Long = 0, until: Long = Long.MAX_VALUE): List<TrashItem>
    @Query("SELECT COUNT(*) FROM (SELECT 'ledger' kind,id,note title,deletedAt,version,epoch FROM transactions WHERE deletedAt IS NOT NULL UNION ALL SELECT 'plan',id,title,deletedAt,version,epoch FROM plans WHERE deletedAt IS NOT NULL UNION ALL SELECT 'note',id,title,deletedAt,version,epoch FROM notes WHERE deletedAt IS NOT NULL UNION ALL SELECT 'measurement',id,measuredAt,deletedAt,version,epoch FROM measurements WHERE deletedAt IS NOT NULL UNION ALL SELECT 'profile',id,'健康资料',deletedAt,version,epoch FROM profile WHERE deletedAt IS NOT NULL UNION ALL SELECT 'quota',id,'支出配额',deletedAt,version,epoch FROM quota WHERE deletedAt IS NOT NULL) WHERE (:module='' OR kind=:module) AND title LIKE :text ESCAPE '!' AND deletedAt BETWEEN :from AND :until")
    suspend fun trashToolCount(module: String, text: String, from: Long = 0, until: Long = Long.MAX_VALUE): Long

    @Query("SELECT * FROM reminder_outbox WHERE pending=1") suspend fun pendingReminders(): List<ReminderTask>
    @Query("SELECT * FROM reminder_outbox WHERE delivered=0") suspend fun undeliveredReminders(): List<ReminderTask>
    @Query("SELECT * FROM plans WHERE deletedAt IS NULL AND (clock IS NOT NULL OR adjustmentsJson<>'[]')") suspend fun scheduledPlans(): List<Plan>
    @Query("SELECT * FROM plan_progress WHERE day IN (:days)") suspend fun progressForDays(days: List<String>): List<PlanProgress>
    @Query("SELECT * FROM reminder_outbox WHERE id=:id") suspend fun reminder(id: String): ReminderTask?
    @Query("UPDATE reminder_outbox SET pending=1,delivered=0 WHERE objectId=:id AND dueAt>:now") suspend fun invalidateReminder(id: String, now: Long)
    @Query("DELETE FROM reminder_outbox WHERE objectId=:id") suspend fun removeReminders(id: String)

    // Backup readers use a separate deferred read transaction, not a long write transaction.
    @Query("SELECT * FROM transactions") suspend fun allLedger(): List<LedgerEntry>
    @Query("SELECT * FROM plans") suspend fun allPlans(): List<Plan>
    @Query("SELECT * FROM plan_progress") suspend fun allProgress(): List<PlanProgress>
    @Query("SELECT * FROM plan_events") suspend fun allPlanEvents(): List<PlanEvent>
    @Query("SELECT * FROM notes") suspend fun allNotes(): List<Note>
    @Query("SELECT * FROM drafts") suspend fun allDrafts(): List<NoteDraft>
    @Query("SELECT * FROM measurements") suspend fun allMeasurements(): List<Measurement>
    @Query("SELECT * FROM quota") suspend fun allQuota(): List<Quota>
    @Query("SELECT * FROM quota_revisions") suspend fun allQuotaRevisions(): List<QuotaRevision>
    @Query("SELECT * FROM profile") suspend fun allProfiles(): List<Profile>
    @Query("SELECT * FROM memories") suspend fun allMemories(): List<Memory>
    @Query("SELECT * FROM memory_evidence") suspend fun allEvidence(): List<MemoryEvidence>
    @Query("SELECT * FROM messages") suspend fun allMessages(): List<Message>
    @Query("SELECT * FROM ai_turns") suspend fun allTurns(): List<AiTurn>
    @Query("SELECT * FROM change_batches") suspend fun allBatches(): List<ChangeBatch>
    @Query("SELECT * FROM change_log") suspend fun allHistory(): List<ChangeEvent>
    @Query("SELECT * FROM reminder_outbox") suspend fun allReminders(): List<ReminderTask>

    @Query("DELETE FROM transactions") suspend fun clearLedger()
    @Query("DELETE FROM plans") suspend fun clearPlans()
    @Query("DELETE FROM plan_progress") suspend fun clearProgress()
    @Query("DELETE FROM plan_events") suspend fun clearPlanEvents()
    @Query("DELETE FROM notes") suspend fun clearNotes()
    @Query("DELETE FROM drafts") suspend fun clearDrafts()
    @Query("DELETE FROM measurements") suspend fun clearMeasurements()
    @Query("DELETE FROM quota") suspend fun clearQuota()
    @Query("DELETE FROM quota_revisions") suspend fun clearQuotaRevisions()
    @Query("DELETE FROM profile") suspend fun clearProfiles()
    @Query("DELETE FROM memories") suspend fun clearMemoryRows()
    @Transaction suspend fun clearMemories() { clearRecall("memory"); clearMemoryRows() }
    @Query("DELETE FROM memory_evidence") suspend fun clearAllEvidence()
    @Query("DELETE FROM messages") suspend fun clearMessageRows()
    @Transaction suspend fun clearMessages() { clearRecall("message"); clearMessageRows() }
    @Query("DELETE FROM ai_turns") suspend fun clearTurns()
    @Query("DELETE FROM change_batches") suspend fun clearBatches()
    @Query("DELETE FROM change_log") suspend fun clearHistory()
    @Query("DELETE FROM reminder_outbox") suspend fun clearReminders()
}

suspend fun AppDao.getRecord(kind: String, id: String): BusinessRecord? = when (kind) {
    "balance" -> balanceAccount()?.takeIf { it.meta.id == id }
    "ledger" -> ledger(id); "plan" -> plan(id); "note" -> note(id); "measurement" -> measurement(id)
    "quota" -> quota(); "profile" -> profile(); "memory" -> memory(id); "message" -> message(id)
    else -> error("不支持的记录类型")
}

suspend fun AppDao.putRecord(record: BusinessRecord) { when (record) {
    is BalanceAccount -> put(record)
    is LedgerEntry -> put(record); is Plan -> put(record); is Note -> put(record); is Measurement -> put(record)
    is Quota -> put(record); is Profile -> put(record); is Memory -> put(record); is Message -> put(record)
} }
