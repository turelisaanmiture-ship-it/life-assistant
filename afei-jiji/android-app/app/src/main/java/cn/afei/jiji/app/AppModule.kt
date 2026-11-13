package cn.afei.jiji.app

import android.content.Context
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import cn.afei.jiji.data.local.AppDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.time.Clock
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module @InstallIn(SingletonComponent::class)
object AppModule {
    @Provides fun reminderInspection(value: cn.afei.jiji.platform.AndroidReminderInspection): cn.afei.jiji.platform.ReminderInspection = value
    @Provides @Singleton fun research(http: OkHttpClient, clock: Clock): cn.afei.jiji.ai.ResearchGateway = cn.afei.jiji.ai.WebResearchClient(http, clock)
    @Provides fun apiKeys(store: cn.afei.jiji.platform.SecretStore): cn.afei.jiji.platform.ApiKeyStore = store
    @Provides fun apiSecrets(store: cn.afei.jiji.platform.SecretStore): cn.afei.jiji.platform.ApiSecretStore = store
    @Provides fun restoreCheckpoints(): cn.afei.jiji.platform.RestoreCheckpoints = cn.afei.jiji.platform.RestoreCheckpoints { }
    @Provides @Singleton fun json(): Json = Json { encodeDefaults = true; classDiscriminator = "recordType" }
    @Provides @Singleton fun clock(): Clock = object : Clock() {
        override fun getZone(): java.time.ZoneId = java.time.ZoneId.systemDefault()
        override fun withZone(zone: java.time.ZoneId): Clock = Clock.system(zone)
        override fun instant(): java.time.Instant = java.time.Instant.now()
    }
    @Provides @Singleton fun database(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, "afei-jiji.db")
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6, AppDatabase.MIGRATION_6_7, AppDatabase.MIGRATION_7_8, AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10, AppDatabase.MIGRATION_10_11, AppDatabase.MIGRATION_11_12, AppDatabase.MIGRATION_12_13)
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .setJournalMode(androidx.room.RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .build()
    @Provides @Singleton fun http(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(75, TimeUnit.SECONDS)
        .callTimeout(180, TimeUnit.SECONDS).build()
}

