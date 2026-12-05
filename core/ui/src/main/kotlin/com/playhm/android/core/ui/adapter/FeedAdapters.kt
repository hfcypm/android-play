package com.playhm.android.core.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.playhm.android.core.designsystem.R as DesignR
import com.playhm.android.core.designsystem.theme.PlayHmThemeManager
import com.playhm.android.core.model.Article
import com.playhm.android.core.model.ProjectItem
import com.playhm.android.core.ui.databinding.ItemArticleCardBinding
import com.playhm.android.core.ui.databinding.ItemListFooterBinding
import com.playhm.android.core.ui.databinding.ItemPillTabBinding
import com.playhm.android.core.ui.databinding.ItemProjectCardBinding

class ArticleListAdapter(
    private val onArticleClick: (Article) -> Unit,
    private val onArticleLongClick: ((Article) -> Unit)? = null,
) : ListAdapter<Article, ArticleListAdapter.ViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemArticleCardBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false,
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(
        private val binding: ItemArticleCardBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: Article) {
            binding.tvArticleTitle.text = item.title
            binding.tvArticleChapter.text = item.chapter
            binding.tvArticleChapter.isVisible = item.chapter.isNotBlank()
            binding.tvArticleAuthor.text = item.author
            binding.tvArticleTime.text = item.time
            binding.cardArticleRoot.setOnClickListener {
                onArticleClick(item)
            }
            binding.cardArticleRoot.setOnLongClickListener {
                onArticleLongClick?.invoke(item)
                onArticleLongClick != null
            }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<Article>() {
            override fun areItemsTheSame(oldItem: Article, newItem: Article): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: Article, newItem: Article): Boolean =
                oldItem == newItem
        }
    }
}

class ProjectListAdapter(
    private val onProjectClick: (ProjectItem) -> Unit,
    private val onProjectLongClick: ((ProjectItem) -> Unit)? = null,
) : ListAdapter<ProjectItem, ProjectListAdapter.ViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemProjectCardBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false,
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(
        private val binding: ItemProjectCardBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: ProjectItem) {
            binding.tvProjectTitle.text = item.title
            binding.tvProjectDesc.text = item.desc
            binding.tvProjectDesc.isVisible = item.desc.isNotBlank()
            binding.tvProjectAuthor.text = item.author
            binding.tvProjectTime.text = item.time
            if (item.cover.isNotBlank()) {
                binding.ivProjectCover.isVisible = true
                binding.ivProjectCover.load(item.cover) {
                    crossfade(true)
                }
            } else {
                binding.ivProjectCover.isVisible = false
            }
            binding.cardProjectRoot.setOnClickListener {
                onProjectClick(item)
            }
            binding.cardProjectRoot.setOnLongClickListener {
                onProjectLongClick?.invoke(item)
                onProjectLongClick != null
            }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<ProjectItem>() {
            override fun areItemsTheSame(oldItem: ProjectItem, newItem: ProjectItem): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: ProjectItem, newItem: ProjectItem): Boolean =
                oldItem == newItem
        }
    }
}

enum class ListFooterState {
    HIDDEN,
    LOADING,
    NO_MORE,
}

class ListFooterAdapter : RecyclerView.Adapter<ListFooterAdapter.ViewHolder>() {

    var state: ListFooterState = ListFooterState.HIDDEN
        set(value) {
            if (field == value) return
            val wasVisible = field != ListFooterState.HIDDEN
            val nowVisible = value != ListFooterState.HIDDEN
            field = value
            when {
                !wasVisible && nowVisible -> notifyItemInserted(0)
                wasVisible && !nowVisible -> notifyItemRemoved(0)
                wasVisible && nowVisible -> notifyItemChanged(0)
            }
        }

    override fun getItemCount(): Int = if (state == ListFooterState.HIDDEN) 0 else 1

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemListFooterBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false,
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(state)
    }

    class ViewHolder(
        private val binding: ItemListFooterBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(state: ListFooterState) {
            val ctx = binding.root.context
            binding.tvFooterLoadingText.text = ctx.getString(DesignR.string.common_loading)
            binding.tvFooterNoMore.text = ctx.getString(DesignR.string.list_no_more)
            binding.layoutFooterLoading.isVisible = state == ListFooterState.LOADING
            binding.tvFooterNoMore.isVisible = state == ListFooterState.NO_MORE
        }
    }
}

data class PillTabOption(
    val id: Long,
    val label: String,
)

class PillTabsAdapter(
    private val onTabSelected: (PillTabOption) -> Unit,
) : ListAdapter<PillTabOption, PillTabsAdapter.ViewHolder>(DIFF) {

    var selectedId: Long = -1L
        set(value) {
            if (field == value) return
            val prev = field
            field = value
            currentList.forEachIndexed { index, item ->
                if (item.id == prev || item.id == value) {
                    notifyItemChanged(index)
                }
            }
        }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemPillTabBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false,
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position), getItem(position).id == selectedId)
    }

    inner class ViewHolder(
        private val binding: ItemPillTabBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(option: PillTabOption, isSelected: Boolean) {
            val ctx = binding.root.context
            binding.tvPillTab.text = option.label
            if (isSelected) {
                binding.tvPillTab.setBackgroundResource(DesignR.drawable.bg_pill_selected)
                binding.tvPillTab.setTextColor(
                    PlayHmThemeManager.resolveAttrColor(ctx, DesignR.attr.palAccent),
                )
                binding.tvPillTab.paint.isFakeBoldText = true
            } else {
                binding.tvPillTab.setBackgroundResource(DesignR.drawable.bg_pill_unselected)
                binding.tvPillTab.setTextColor(
                    PlayHmThemeManager.resolveAttrColor(ctx, DesignR.attr.palTextSecondary),
                )
                binding.tvPillTab.paint.isFakeBoldText = false
            }
            binding.tvPillTab.setOnClickListener {
                onTabSelected(option)
            }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<PillTabOption>() {
            override fun areItemsTheSame(oldItem: PillTabOption, newItem: PillTabOption): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: PillTabOption, newItem: PillTabOption): Boolean =
                oldItem == newItem
        }
    }
}
