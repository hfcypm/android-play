package com.playhm.android.feature.market.watchlist

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.playhm.android.core.model.WatchlistStockItem
import com.playhm.android.core.model.market.MarketFormat
import com.playhm.android.core.ui.view.market.QuotePalette
import com.playhm.android.feature.market.databinding.ItemMarketWatchlistRowBinding
import timber.log.Timber

/**
 * 自选股列表适配器。
 *
 * 与行情榜单的适配器一样，涨跌色由外部传入的 [palette] 决定
 * （用户在设置里可切换「红涨绿跌 / 绿涨红跌」）。
 */
class MarketWatchlistAdapter(
    private val onClick: (WatchlistStockItem) -> Unit,
    private val onRemove: (WatchlistStockItem) -> Unit,
) : ListAdapter<WatchlistStockItem, MarketWatchlistAdapter.Holder>(DIFF) {

    /** 配色由 Activity 在拿到用户设置后设置，保证与全局一致。 */
    var palette: QuotePalette? = null
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(
            ItemMarketWatchlistRowBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false,
            ),
        )

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class Holder(
        private val binding: ItemMarketWatchlistRowBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: WatchlistStockItem) {
            val context = binding.root.context
            // 单项渲染失败不应该拖垮整个列表（否则一条脏数据 = 整页闪退）。
            // 出错时把原始数据打到日志，方便定位是哪条记录。
            try {
                bindInternal(item, context)
            } catch (t: Throwable) {
                Timber.e(t, "watchlist row bind failed: symbol=%s", item.symbol)
            }
        }

        private fun bindInternal(item: WatchlistStockItem, context: android.content.Context) {
            binding.tvWlName.text = item.name.ifBlank { item.code }
            binding.tvWlCode.text = item.displayCode

            // 板块标签（沪A / 科创 / 创业 / 北证 …）；指数与 ETF 也用同一套枚举
            binding.tvWlBoard.text = item.board.labelZh

            binding.tvWlPrice.text = MarketFormat.price(item.price)
            // 用带箭头的格式：颜色之外还要有符号，色觉障碍用户才能分辨涨跌
            binding.tvWlChange.text = MarketFormat.pctWithArrow(item.changePercent)

            palette?.let { palette ->
                // changePercent 是跨模块 public 属性，不能智能转换 → 先取到局部变量
                val pct = item.changePercent
                val color = when {
                    pct == null || pct == 0.0 -> palette.flat
                    pct > 0.0 -> palette.up
                    else -> palette.down
                }
                binding.tvWlPrice.setTextColor(color)
                binding.tvWlChange.setTextColor(color)
            }

            binding.root.setOnClickListener { onClick(item) }
            binding.btnWlRemove.setOnClickListener { onRemove(item) }
            binding.btnWlRemove.contentDescription =
                context.getString(com.playhm.android.core.designsystem.R.string.stock_watchlist_remove_desc)
        }
    }

    private companion object {
        val DIFF = object : DiffUtil.ItemCallback<WatchlistStockItem>() {
            override fun areItemsTheSame(old: WatchlistStockItem, new: WatchlistStockItem) =
                old.symbol == new.symbol

            override fun areContentsTheSame(old: WatchlistStockItem, new: WatchlistStockItem) =
                old == new
        }
    }
}
