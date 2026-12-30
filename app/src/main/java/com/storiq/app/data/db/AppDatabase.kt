package com.storiq.app.data.db

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "cleanup_history")
data class CleanupHistoryEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val timestampMillis: Long,
  val itemsCount: Int,
  val bytesFreed: Long,
  val description: String
)

/**
 * Per-file analysis cache so re-scans only analyse new or modified media.
 * Keyed by content URI; invalidated when size or modification time changes.
 */
@Entity(tableName = "analysis_cache")
data class AnalysisCacheEntity(
  @PrimaryKey val uri: String,
  val sizeBytes: Long,
  val dateModified: Long,
  val contentHash: String? = null,
  val dHash: Long? = null,
  val sharpness: Double? = null,
  val brightness: Double? = null,
  /** WhatsApp junk features (on-device ML Kit). null = not analysed yet. */
  val faceCount: Int? = null,
  val textChars: Int? = null,
  /** Top image labels, "Label:confidence" comma-separated. */
  val labels: String? = null,
  /** Sharpness of the sharpest part of the photo (in-focus subject with a blurred background). */
  val focusSharpness: Double? = null,
  /** Share of bright pixels (lights in a night photo), 0..1. */
  val highlightShare: Double? = null,
  /** Clue tags from the photo's text / QR code (PhotoTopics.Clue), "" = none; null = not read yet. */
  val textClues: String? = null,
  /** First mobile number in the photo's text (catalogue seller), digits only. */
  val seller: String? = null,
  /** Fingerprint of the photo's words and numbers (0 = little text): tells look-alike receipts or posters apart. */
  val textHash: Long? = null,
  /** Brightness spread (3rd-97th percentile), for hazy / washed-out photos. */
  val contrast: Double? = null,
  /** Share covered by a finger over the lens (0 = none). */
  val finger: Double? = null,
  /** Eyes open, 0..1, of the person with the most closed eyes; -1 = no faces. Similar sets only. */
  val eyesOpen: Double? = null,
  /** Degrees the scene's straight lines lean (0 = level or no clear lines). Camera photos. */
  val tilt: Double? = null,
  /** Grain in a dark photo (noise sigma at full resolution, 0..255); -1 = not dark / not measured. */
  val noise: Double? = null
)

@Dao
interface CleanupHistoryDao {
  @Query("SELECT * FROM cleanup_history ORDER BY timestampMillis DESC")
  fun observeAll(): Flow<List<CleanupHistoryEntity>>

  @Query("SELECT * FROM cleanup_history WHERE timestampMillis >= :from AND timestampMillis < :to")
  suspend fun between(from: Long, to: Long): List<CleanupHistoryEntity>

  @Insert
  suspend fun insert(entry: CleanupHistoryEntity)

  @Query("DELETE FROM cleanup_history")
  suspend fun clear()
}

@Dao
interface AnalysisCacheDao {
  @Query("SELECT * FROM analysis_cache")
  suspend fun all(): List<AnalysisCacheEntity>

  @Upsert
  suspend fun upsertAll(entries: List<AnalysisCacheEntity>)

  /** Forget text clues (the rules changed), so they're read again; faces and labels stay. */
  @Query("UPDATE analysis_cache SET textClues = NULL, seller = NULL, textHash = NULL")
  suspend fun resetClues()

  @Query("DELETE FROM analysis_cache WHERE uri IN (:uris)")
  suspend fun deleteByUris(uris: List<String>)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(entry: AnalysisCacheEntity)
}

@Database(
  entities = [CleanupHistoryEntity::class, AnalysisCacheEntity::class, PhotoVectorEntity::class],
  version = 9,
  exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
  abstract fun historyDao(): CleanupHistoryDao
  abstract fun analysisCacheDao(): AnalysisCacheDao
  abstract fun photoVectorDao(): PhotoVectorDao

  companion object {
    /** v2 adds per-photo brightness for dark / pocket-shot detection. Keeps cleanup history intact. */
    /** v3 caches on-device ML features for WhatsApp junk buckets. */
    val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
      override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE analysis_cache ADD COLUMN faceCount INTEGER")
        db.execSQL("ALTER TABLE analysis_cache ADD COLUMN textChars INTEGER")
        db.execSQL("ALTER TABLE analysis_cache ADD COLUMN labels TEXT")
      }
    }

    /** v4: focus (sharpest region) and highlight share, so portraits and night shots aren't flagged. */
    val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
      override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE analysis_cache ADD COLUMN focusSharpness REAL")
        db.execSQL("ALTER TABLE analysis_cache ADD COLUMN highlightShare REAL")
      }
    }

    /** v6: text fingerprint, so look-alike pictures with different text are never taken for repeats. */
    /** v7: picture fingerprints from the optional smarter recognition model. */
    val MIGRATION_6_7 = object : androidx.room.migration.Migration(6, 7) {
      override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `photo_vectors` (`uri` TEXT NOT NULL, `sizeBytes` INTEGER NOT NULL, `dateModified` INTEGER NOT NULL, `vec` BLOB NOT NULL, PRIMARY KEY(`uri`))")
      }
    }

    /** v8: contrast and finger-over-lens checks, eyes open for the best of similar shots. */
    val MIGRATION_7_8 = object : androidx.room.migration.Migration(7, 8) {
      override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE analysis_cache ADD COLUMN contrast REAL")
        db.execSQL("ALTER TABLE analysis_cache ADD COLUMN finger REAL")
        db.execSQL("ALTER TABLE analysis_cache ADD COLUMN eyesOpen REAL")
      }
    }

    /** v9: tilted and grainy photo checks. */
    val MIGRATION_8_9 = object : androidx.room.migration.Migration(8, 9) {
      override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE analysis_cache ADD COLUMN tilt REAL")
        db.execSQL("ALTER TABLE analysis_cache ADD COLUMN noise REAL")
      }
    }

    val MIGRATION_5_6 = object : androidx.room.migration.Migration(5, 6) {
      override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE analysis_cache ADD COLUMN textHash INTEGER")
      }
    }

    /** v5: text clues and seller number, for forwards by topic. */
    val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
      override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE analysis_cache ADD COLUMN textClues TEXT")
        db.execSQL("ALTER TABLE analysis_cache ADD COLUMN seller TEXT")
      }
    }

    val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
      override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE analysis_cache ADD COLUMN brightness REAL")
      }
    }

    fun build(context: Context): AppDatabase =
      Room.databaseBuilder(context, AppDatabase::class.java, "storiq.db")
        .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9)
        .fallbackToDestructiveMigration(dropAllTables = true)
        .build()
  }
}

/**
 * A photo's fingerprint from the optional smarter recognition model (CLIP): 512 numbers, stored
 * compactly (see [com.storiq.app.data.smart.ClipVectors]). Used to spot people the face check missed,
 * to double-check forward topics and to search photos by words. Stays on the phone.
 */
@Entity(tableName = "photo_vectors")
data class PhotoVectorEntity(
  @PrimaryKey val uri: String,
  val sizeBytes: Long,
  val dateModified: Long,
  @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val vec: ByteArray
) {
  override fun equals(other: Any?) = other is PhotoVectorEntity && other.uri == uri && other.sizeBytes == sizeBytes && other.dateModified == dateModified
  override fun hashCode() = uri.hashCode()
}

@Dao
interface PhotoVectorDao {
  @Query("SELECT * FROM photo_vectors")
  suspend fun all(): List<PhotoVectorEntity>

  @Upsert
  suspend fun upsertAll(entries: List<PhotoVectorEntity>)

  @Query("DELETE FROM photo_vectors WHERE uri IN (:uris)")
  suspend fun deleteByUris(uris: List<String>)

  @Query("DELETE FROM photo_vectors")
  suspend fun clear()
}
