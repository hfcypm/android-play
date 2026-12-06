package com.playhm.android.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.playhm.android.core.database.dao.ApiCacheDao
import com.playhm.android.core.database.dao.HistoryDao
import com.playhm.android.core.database.dao.WatchlistStockDao
import com.playhm.android.core.database.entity.ApiCacheEntity
import com.playhm.android.core.database.entity.HistoryEntity
import com.playhm.android.core.database.entity.WatchlistStockEntity
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Database(
    entities = [
        HistoryEntity::class,
        ApiCacheEntity::class,
        WatchlistStockEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class PlayHmDatabase : RoomDatabase() {
    abstract fun historyDao(): HistoryDao
    abstract fun apiCacheDao(): ApiCacheDao
    abstract fun watchlistStockDao(): WatchlistStockDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `watchlist_stocks` (
                        `symbol` TEXT NOT NULL,
                        `code` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `board` TEXT NOT NULL,
                        `last_price` REAL,
                        `last_change` REAL,
                        `last_change_percent` REAL,
                        `added_at` INTEGER NOT NULL,
                        PRIMARY KEY(`symbol`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_watchlist_stocks_added_at` ON `watchlist_stocks` (`added_at`)",
                )
            }
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun providePlayHmDatabase(
        @ApplicationContext context: Context,
    ): PlayHmDatabase = Room.databaseBuilder(
        context,
        PlayHmDatabase::class.java,
        "playhm.db",
    )
        .addMigrations(PlayHmDatabase.MIGRATION_1_2)
        .fallbackToDestructiveMigration()
        .build()

    @Provides
    fun provideHistoryDao(db: PlayHmDatabase): HistoryDao = db.historyDao()

    @Provides
    fun provideApiCacheDao(db: PlayHmDatabase): ApiCacheDao = db.apiCacheDao()

    @Provides
    fun provideWatchlistStockDao(db: PlayHmDatabase): WatchlistStockDao = db.watchlistStockDao()
}
