package com.playhm.android.feature.market.search

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.playhm.android.core.designsystem.R as DesignR
import com.playhm.android.core.model.StockSearchCandidate
import com.playhm.android.core.model.market.MarketFormat
import com.playhm.android.core.ui.view.market.QuotePalette
import com.playhm.android.feature.market.databinding.ItemMarketSearchRowBinding

/**
 * 搜索结果列表适配器。
 *
 * 右侧按钮是「收藏 / 已收藏」开关：
 * 已收藏显示 `✓`，未收藏显示 `+`，点击后由 ViewModel 处理并弹 Toast。
 * 布局**不能**因为没有价格就藏掉整行——搜索页要能点进去看详情。
 */
class MarketSearchAdapter(
    private val onClick: (StockSearchCandidate) -> Unit,
    private val onToggleWatchlist: (StockSearchCandidate) -> Unit,
) : ListAdapter<StockSearchCandidate, MarketSearchAdapter.Holder>(DIFF) {

    var palette: QuotePalette? = null
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    /** 已收藏的 symbol 集合（小写）。 */
    private var watchedSymbols: Set<String> = emptySet()

    fun updateWatchedSymbols(symbols: Set<String>) {
        if (symbols == watchedSymbols) return
        watchedSymbols = symbols
        notifyItemRangeChanged(0, itemCount, PAYLOAD_WATCHED)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemMarketSearchRowBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false,
        )
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(getItem(position))
    }

    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty() && payloads.first() == PAYLOAD_WATCHED) {
            holder.renderWatched(getItem(position))
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    inner class Holder(
        private val binding: ItemMarketSearchRowBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: StockSearchCandidate) {
            val context = binding.root.context
            binding.tvSearchName.text = item.name.ifBlank { item.code }
            binding.tvSearchBoard.text = item.board.labelZh
            binding.tvSearchCode.text = item.displayCode

            binding.tvSearchPrice.text = MarketFormat.price(item.price)
            binding.tvSearchPct.text = MarketFormat.pctWithArrow(item.changePercent)

            palette?.let { palette ->
                // 同上：跨模块属性不能智能转换
                val pct = item.changePercent
                val color = when {
                    pct == null || pct == 0.0 -> palette.flat
                    pct > 0.0 -> palette.up
                    else -> palette.down
                }
                binding.tvSearchPct.setTextColor(color)
                binding.tvSearchPrice.setTextColor(palette.textPrimary)
            }

            renderWatched(item)

            binding.root.setOnClickListener { onClick(item) }
            binding.btnSearchToggle.setOnClickListener {
                // 阻止事件冒泡到整行（点收藏不应该同时进详情页）
                onToggleWatchlist(item)
            }
        }

        /** 只更新收藏按钮，避免整行重绑。 */
        fun renderWatched(item: StockSearchCandidate) {
            val context = binding.root.context
            val watched = watchedSymbols.contains(item.symbol.lowercase())
            binding.btnSearchToggle.text = if (watched) "✓" else "+"
            binding.btnSearchToggle.setTextColor(
                palette?.let { if (watched) it.accentLine else it.textSecondary }
                    ?: ContextCompat.getColor(context, android.R.color.darker_gray),
            )
            binding.btnSearchToggle.contentDescription = context.getString(
                if (watched) DesignR.string.stock_watchlist_added else DesignR.string.stock_watchlist_add,
            )
        }
    }

    private companion object {
        const val PAYLOAD_WATCHED = "payload_watched"

        val DIFF = object : DiffUtil.ItemCallback<StockSearchCandidate>() {
            override fun areItemsTheSame(old: StockSearchCandidate, new: StockSearchCandidate) =
                old.symbol == new.symbol

            override fun areContentsTheSame(old: StockSearchCandidate, new: StockSearchCandidate) =
                old == new
        }
    }
}
