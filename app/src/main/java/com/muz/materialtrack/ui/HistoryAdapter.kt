package com.muz.materialtrack.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.muz.materialtrack.R
import com.muz.materialtrack.databinding.ItemHistoryBinding

enum class HistoryEntryType { SUCCESS, INVALID }

data class HistoryEntry(
    val title: String,
    val detail: String,
    val meta: String,
    val type: HistoryEntryType
)

/**
 * 底部消息框的滚动列表，条目数量由调用方限制，避免文本无限堆积。
 */
class HistoryAdapter : ListAdapter<HistoryEntry, HistoryAdapter.ViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder =
        ViewHolder(
            ItemHistoryBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        )

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    class ViewHolder(private val binding: ItemHistoryBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(entry: HistoryEntry) {
            binding.title.text = entry.title
            binding.detail.text = entry.detail
            binding.meta.text = entry.meta
            val colorRes = when (entry.type) {
                HistoryEntryType.SUCCESS -> R.color.scan_success
                HistoryEntryType.INVALID -> R.color.scan_invalid
            }
            binding.indicator.setBackgroundColor(
                ContextCompat.getColor(binding.root.context, colorRes)
            )
        }
    }

    private companion object {
        val DIFF = object : DiffUtil.ItemCallback<HistoryEntry>() {
            override fun areItemsTheSame(oldItem: HistoryEntry, newItem: HistoryEntry): Boolean =
                oldItem === newItem

            override fun areContentsTheSame(oldItem: HistoryEntry, newItem: HistoryEntry): Boolean =
                oldItem == newItem
        }
    }
}
