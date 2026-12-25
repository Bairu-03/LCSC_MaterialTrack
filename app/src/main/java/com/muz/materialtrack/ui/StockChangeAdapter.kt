package com.muz.materialtrack.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.muz.materialtrack.R
import com.muz.materialtrack.data.StockChange
import com.muz.materialtrack.databinding.ItemStockChangeBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 库存变动记录列表适配器。
 * 每行显示变动数量（带符号）和发生时间，通过颜色区分增减。
 */
class StockChangeAdapter : ListAdapter<StockChange, StockChangeAdapter.ViewHolder>(DIFF) {

    private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder =
        ViewHolder(
            ItemStockChangeBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        )

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position), timeFormat)
    }

    class ViewHolder(private val binding: ItemStockChangeBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(change: StockChange, timeFormat: SimpleDateFormat) {
            val context = binding.root.context
            binding.delta.text = formatDelta(change.delta)
            binding.delta.setTextColor(
                ContextCompat.getColor(
                    context,
                    if (change.delta >= 0) R.color.scan_success else R.color.scan_warning
                )
            )
            binding.indicator.setBackgroundColor(
                ContextCompat.getColor(
                    context,
                    if (change.delta >= 0) R.color.scan_success else R.color.scan_warning
                )
            )
            binding.time.text = timeFormat.format(Date(change.createdAt))
        }

        private fun formatDelta(delta: Int): String {
            return if (delta > 0) "+$delta" else delta.toString()
        }
    }

    private companion object {
        val DIFF = object : DiffUtil.ItemCallback<StockChange>() {
            override fun areItemsTheSame(oldItem: StockChange, newItem: StockChange): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: StockChange, newItem: StockChange): Boolean =
                oldItem == newItem
        }
    }
}