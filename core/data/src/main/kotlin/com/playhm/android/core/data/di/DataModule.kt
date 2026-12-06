package com.playhm.android.core.data.di

import com.playhm.android.core.data.repository.DefaultAuthRepository
import com.playhm.android.core.data.repository.DefaultHistoryRepository
import com.playhm.android.core.data.repository.DefaultHomeRepository
import com.playhm.android.core.data.repository.DefaultMarketRepository
import com.playhm.android.core.data.repository.DefaultMineRepository
import com.playhm.android.core.data.repository.DefaultNetTestRepository
import com.playhm.android.core.data.repository.DefaultOfficialRepository
import com.playhm.android.core.data.repository.DefaultProjectRepository
import com.playhm.android.core.data.repository.DefaultSettingsRepository
import com.playhm.android.core.data.repository.DefaultStockFlashRepository
import com.playhm.android.core.data.repository.DefaultStockMarketRepository
import com.playhm.android.core.data.repository.DefaultSystemRepository
import com.playhm.android.core.domain.repository.AuthRepository
import com.playhm.android.core.domain.repository.HistoryRepository
import com.playhm.android.core.domain.repository.HomeRepository
import com.playhm.android.core.domain.repository.MarketRepository
import com.playhm.android.core.domain.repository.MineRepository
import com.playhm.android.core.domain.repository.NetTestRepository
import com.playhm.android.core.domain.repository.OfficialRepository
import com.playhm.android.core.domain.repository.ProjectRepository
import com.playhm.android.core.domain.repository.SettingsRepository
import com.playhm.android.core.domain.repository.StockFlashRepository
import com.playhm.android.core.domain.repository.StockMarketRepository
import com.playhm.android.core.domain.repository.SystemRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class DataModule {

    @Binds
    @Singleton
    abstract fun bindHomeRepository(impl: DefaultHomeRepository): HomeRepository

    @Binds
    @Singleton
    abstract fun bindProjectRepository(impl: DefaultProjectRepository): ProjectRepository

    @Binds
    @Singleton
    abstract fun bindOfficialRepository(impl: DefaultOfficialRepository): OfficialRepository

    @Binds
    @Singleton
    abstract fun bindSystemRepository(impl: DefaultSystemRepository): SystemRepository

    @Binds
    @Singleton
    abstract fun bindAuthRepository(impl: DefaultAuthRepository): AuthRepository

    @Binds
    @Singleton
    abstract fun bindMineRepository(impl: DefaultMineRepository): MineRepository

    @Binds
    @Singleton
    abstract fun bindHistoryRepository(impl: DefaultHistoryRepository): HistoryRepository

    @Binds
    @Singleton
    abstract fun bindSettingsRepository(impl: DefaultSettingsRepository): SettingsRepository

    @Binds
    @Singleton
    abstract fun bindNetTestRepository(impl: DefaultNetTestRepository): NetTestRepository

    @Binds
    @Singleton
    abstract fun bindStockFlashRepository(impl: DefaultStockFlashRepository): StockFlashRepository

    @Binds
    @Singleton
    abstract fun bindStockMarketRepository(impl: DefaultStockMarketRepository): StockMarketRepository

    // 「A股行情」模块（沪深京 / 板块 / 个股详情），与上面的 lab 内简易行情是两套独立实现
    @Binds
    @Singleton
    abstract fun bindMarketRepository(impl: DefaultMarketRepository): MarketRepository
}
