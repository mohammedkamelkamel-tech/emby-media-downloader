package com.example.data.local

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface SettingsDao {
    @Query("SELECT * FROM app_settings WHERE id = 1 LIMIT 1")
    fun observeSettings(): Flow<AppSettingsEntity?>

    @Query("SELECT * FROM app_settings WHERE id = 1 LIMIT 1")
    suspend fun getSettingsOnce(): AppSettingsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSettings(settings: AppSettingsEntity)

    @Query("UPDATE app_settings SET encryptedPassword = '', updatedAt = :updatedAt WHERE id = 1")
    suspend fun clearEncryptedPassword(updatedAt: Long = System.currentTimeMillis())
}

@Dao
interface DownloadRecordDao {
    @Query("SELECT * FROM download_records ORDER BY createdAt DESC")
    fun observeAllRecords(): Flow<List<DownloadRecordEntity>>

    @Query("SELECT * FROM download_records ORDER BY createdAt DESC")
    suspend fun getAllRecordsOnce(): List<DownloadRecordEntity>

    @Query("SELECT * FROM download_records WHERE embyItemId = :itemId LIMIT 1")
    suspend fun getRecordById(itemId: String): DownloadRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRecord(record: DownloadRecordEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRecords(records: List<DownloadRecordEntity>)

    @Query(
        """
        UPDATE download_records
        SET downloadedBytes = :downloadedBytes,
            totalBytes = :totalBytes,
            status = :status,
            relativePath = :relativePath,
            errorMessage = NULL
        WHERE embyItemId = :itemId
        """
    )
    suspend fun updateProgress(
        itemId: String,
        downloadedBytes: Long,
        totalBytes: Long,
        status: String,
        relativePath: String
    )

    @Query(
        """
        UPDATE download_records
        SET status = :status,
            downloadedBytes = :downloadedBytes,
            totalBytes = :totalBytes,
            relativePath = :relativePath,
            destinationUri = :destinationUri,
            errorMessage = :errorMessage,
            verifiedIntegrity = :verifiedIntegrity,
            completedAt = :completedAt
        WHERE embyItemId = :itemId
        """
    )
    suspend fun updateState(
        itemId: String,
        status: String,
        downloadedBytes: Long,
        totalBytes: Long,
        relativePath: String,
        destinationUri: String,
        errorMessage: String?,
        verifiedIntegrity: Boolean,
        completedAt: Long?
    )

    @Query("DELETE FROM download_records WHERE embyItemId = :itemId")
    suspend fun deleteByItemId(itemId: String)

    @Query("DELETE FROM download_records")
    suspend fun clearAll()
}

@Dao
interface PortalDownloadDao {
    @Query("SELECT * FROM portal_downloads ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<PortalDownloadEntity>>

    @Query("SELECT * FROM portal_downloads ORDER BY createdAt DESC")
    suspend fun getAllOnce(): List<PortalDownloadEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: PortalDownloadEntity)

    @Query(
        """
        UPDATE portal_downloads
        SET status = :status,
            downloadedBytes = :downloadedBytes,
            totalBytes = :totalBytes,
            localUri = :localUri,
            errorMessage = :errorMessage
        WHERE systemDownloadId = :downloadId
        """
    )
    suspend fun updateStatus(
        downloadId: Long,
        status: String,
        downloadedBytes: Long,
        totalBytes: Long,
        localUri: String,
        errorMessage: String?
    )

    @Query("DELETE FROM portal_downloads WHERE systemDownloadId = :downloadId")
    suspend fun deleteById(downloadId: Long)

    @Query("DELETE FROM portal_downloads")
    suspend fun clearAll()
}

@Database(
    entities = [AppSettingsEntity::class, DownloadRecordEntity::class, PortalDownloadEntity::class],
    version = 3,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun settingsDao(): SettingsDao
    abstract fun downloadRecordDao(): DownloadRecordDao
    abstract fun portalDownloadDao(): PortalDownloadDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN maxConcurrentDownloads INTEGER NOT NULL DEFAULT 2")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN downloadTreeUri TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN downloadDisplayPath TEXT NOT NULL DEFAULT ''")

                db.execSQL("ALTER TABLE download_records ADD COLUMN downloadedBytes INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE download_records ADD COLUMN totalBytes INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE download_records ADD COLUMN relativePath TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE download_records ADD COLUMN destinationUri TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE download_records ADD COLUMN errorMessage TEXT")
                db.execSQL("ALTER TABLE download_records ADD COLUMN verifiedIntegrity INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE download_records ADD COLUMN completedAt INTEGER")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN portalUrl TEXT NOT NULL DEFAULT 'http://30.10.10.10/'")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `portal_downloads` (
                        `systemDownloadId` INTEGER NOT NULL,
                        `title` TEXT NOT NULL,
                        `fileName` TEXT NOT NULL,
                        `sourceUrl` TEXT NOT NULL,
                        `refererUrl` TEXT,
                        `mimeType` TEXT,
                        `status` TEXT NOT NULL,
                        `downloadedBytes` INTEGER NOT NULL,
                        `totalBytes` INTEGER NOT NULL,
                        `localUri` TEXT NOT NULL,
                        `errorMessage` TEXT,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`systemDownloadId`)
                    )
                    """.trimIndent()
                )
            }
        }
    }
}
