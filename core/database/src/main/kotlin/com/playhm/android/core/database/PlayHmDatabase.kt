package com.playhm.android.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.playhm.android.core.database.dao.ApiCacheDao
import com.playhm.android.core.database.dao.HistoryDao
import com.playhm.android.core.database.entity.ApiCacheEntity
import com.playhm.android.core.database.entity.HistoryEntity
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
    ],
    version = 1,
    exportSchema = false,
)
abstract class PlayHmDatabase : RoomDatabase() {
    abstract fun historyDao(): HistoryDao
    abstract fun apiCacheDao(): ApiCacheDao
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
        .fallbackToDestructiveMigration()
        .build()

    @Provides
    fun provideHistoryDao(db: PlayHmDatabase): HistoryDao = db.historyDao()

    @Provides
    fun provideApiCacheDao(db: PlayHmDatabase): ApiCacheDao = db.apiCacheDao()
}
