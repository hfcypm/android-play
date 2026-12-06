package com.playhm.android.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.playhm.android.core.model.UserSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 实验室列表拖拽顺序的**真实 DataStore 落盘 → 重读**测试。
 *
 * 直接对 `playhm_preferences` 这个 Preferences DataStore 读写真实文件，
 * 证明「拖完顺序记录本地、下次进入读回顺序」这条链路在生产实现里成立，
 * 而不是只在内存 Fake 里成立。
 */
class LabToolOrderPersistenceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var scope: CoroutineScope
    private lateinit var dataStore: DataStore<Preferences>
    private lateinit var dataSource: DefaultPlayHmPreferencesDataSource
    private lateinit var storeFile: File

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        storeFile = File(tempFolder.newFolder("datastore"), "playhm_preferences.preferences_pb")
        dataStore = PreferenceDataStoreFactory.create(scope = scope) { storeFile }
        dataSource = DefaultPlayHmPreferencesDataSource(dataStore)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun `dragged lab order survives a datastore reopen`() = runTest {
        // 模拟拖拽后的顺序：把「网络测试」「待做列表」拖到最前面
        val dragged = listOf("NET_TEST", "TODO", "CALCULATOR", "GOALS")
        dataSource.setLabToolOrder(dragged)

        assertEquals(dragged, dataSource.userSettings.first().labToolOrder)

        // 模拟杀进程后重新进入 App：用同一个文件新建 DataStore 实例
        val reopenScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val reopened = DefaultPlayHmPreferencesDataSource(
                PreferenceDataStoreFactory.create(scope = reopenScope) { storeFile },
            )
            assertEquals(dragged, reopened.userSettings.first().labToolOrder)
        } finally {
            reopenScope.cancel()
        }
    }

    @Test
    fun `default order is empty and clearing the order restores declaration order`() = runTest {
        assertEquals(emptyList<String>(), dataSource.userSettings.first().labToolOrder)

        dataSource.setLabToolOrder(listOf("TODO", "GOALS"))
        assertEquals(listOf("TODO", "GOALS"), dataSource.userSettings.first().labToolOrder)

        // 清空（例如“恢复默认顺序”）后回退到空列表，UI 即按枚举声明顺序渲染
        dataSource.setLabToolOrder(emptyList())
        val settings: UserSettings = dataSource.userSettings.first()
        assertTrue(settings.labToolOrder.isEmpty())
    }

    @Test
    fun `dirty order entries are normalized before persisting`() = runTest {
        dataSource.setLabToolOrder(listOf("TODO", " ", "TODO", "NET_TEST"))

        assertEquals(
            listOf("TODO", "NET_TEST"),
            dataSource.userSettings.first().labToolOrder,
        )
    }
}
