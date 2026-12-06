package com.playhm.android.core.data.market

import com.playhm.android.core.model.market.LimitUpItem
import com.playhm.android.core.model.market.StreakLadder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 连板梯队聚合。
 *
 * 背景：东财**没有**「最高几板」这个字段，`getTopicZDFenBu` 只给涨跌幅分桶，
 * 连板数藏在涨停池每只股票的 `lbc` 里。所以这一层必须自己数，
 * 数错了 UI 上「5 板：中船科技」就是假的。
 */
class StreakLadderTest {

    private fun item(name: String, streak: Int) = LimitUpItem(
        code = "600000",
        name = name,
        price = 10.0,
        changePct = 10.0,
        streak = streak,
    )

    @Test
    fun `first boards are not counted as streaks`() {
        // 首板（lbc=1）不算「连板」，否则「最高板」会永远是 1
        val ladder = StreakLadder.of(listOf(item("首板A", 1), item("首板B", 1)))
        assertTrue(ladder.isEmpty)
        assertEquals(0, ladder.maxBoards)
        assertNull(ladder.maxBoardsName)
        assertEquals(0, ladder.streakingCount)
        assertTrue(ladder.tiers.isEmpty())
    }

    @Test
    fun `empty pool yields empty ladder`() {
        assertTrue(StreakLadder.of(emptyList()).isEmpty)
    }

    @Test
    fun `max boards and name come from the highest streak`() {
        val ladder = StreakLadder.of(
            listOf(item("首板", 1), item("二板", 2), item("中船科技", 5), item("四板", 4)),
        )
        assertEquals(5, ladder.maxBoards)
        assertEquals("中船科技", ladder.maxBoardsName)
        // 连板总数 = 2/5/4 这三只
        assertEquals(3, ladder.streakingCount)
    }

    @Test
    fun `tiers are grouped by boards and sorted descending`() {
        val ladder = StreakLadder.of(
            listOf(
                item("a", 2), item("b", 2), item("c", 2),
                item("d", 3),
                item("e", 5),
            ),
        )
        assertEquals(listOf(5, 3, 2), ladder.tiers.map { it.boards })
        assertEquals(listOf(1, 1, 3), ladder.tiers.map { it.count })
        // 2 板有 3 只 → 合计 5 只连板股
        assertEquals(5, ladder.streakingCount)
    }

    @Test
    fun `streak count is independent of the tiers sum`() {
        val ladder = StreakLadder.of(listOf(item("x", 7), item("y", 7)))
        assertEquals(2, ladder.tiers.first().count)
        assertEquals(2, ladder.streakingCount)
        assertEquals(7, ladder.maxBoards)
    }
}
