package com.playhm.android.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.playhm.android.core.model.UserSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
 *
 * 注意：DataStore 禁止同一文件同时存在两个活动实例，
 * 所以“模拟杀进程重进”时必须先取消旧实例的 scope 并等它真正结束，再创建新实例。
 */
class LabToolOrderPersistenceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var storeFile: File
    private lateinit var scope: CoroutineScope
    private lateinit var dataStore: DataStore<Preferences>
    private lateinit var dataSource: DefaultPlayHmPreferencesDataSource

    @Before
    fun setUp() {
        storeFile = File(tempFolder.newFolder("datastore"), "playhm_preferences.preferences_pb")
        openStore()
    }

    @After
    fun tearDown() {
        closeStore()
    }

    private fun openStore() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        dataStore = PreferenceDataStoreFactory.create(scope = scope) { storeFile }
        dataSource = DefaultPlayHmPreferencesDataSource(dataStore)
    }

    private fun closeStore() {
        runBlocking { (scope.coroutineContext[Job] as? Job)?.cancelAndJoin() }
    }

    /** 模拟进程重启：关闭当前 DataStore（释放文件锁）后，用同一个文件新建实例。 */
    private fun reopen() {
        closeStore()
        openStore()
    }

    @Test
    fun `dragged lab order survives a datastore reopen`() = runTest {
        // 模拟拖拽后的顺序：把「网络测试」「待做列表」拖到最前面
        val dragged = listOf("NET_TEST", "TODO", "CALCULATOR", "GOALS")
        dataSource.setLabToolOrder(dragged)

        assertEquals(dragged, dataSource.userSettings.first().labToolOrder)

        // 重新进入 App：同一文件上的新 DataStore 实例读回同样的顺序
        reopen()
        assertEquals(dragged, dataSource.userSettings.first().labToolOrder)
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
