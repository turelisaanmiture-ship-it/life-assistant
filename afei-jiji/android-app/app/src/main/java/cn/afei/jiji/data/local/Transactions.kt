package cn.afei.jiji.data.local

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection

/** The driver-backed API keeps DAO writes and receipts in the same SQLite transaction. */
suspend fun <T> AppDatabase.writeTransaction(block: suspend () -> T): T =
    useWriterConnection { connection -> connection.immediateTransaction { block() } }
