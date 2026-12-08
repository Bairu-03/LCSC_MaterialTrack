package com.muz.materialtrack.ui

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.muz.materialtrack.R
import com.muz.materialtrack.data.Inventory
import com.muz.materialtrack.databinding.ItemInventoryBinding

/** 库存列表项：库存本身 + 该库的记录数。 */
data class InventoryItem(val inventory: Inventory, val count: Int)

class InventoryManageAdapter(
    private val onSwitch: (Inventory) -> Unit,
    private val onRename: (Inventory) -> Unit,
    private val onDelete: (Inventory) -> Unit
) : ListAdapter<InventoryItem, InventoryManageAdapter.ViewHolder>(DIFF) {

    /** 当前选中的库存 id，用于高亮显示。 */
    var currentId: Long = 0L

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder =
        ViewHolder(
            ItemInventoryBinding.inflate(LayoutInflater.from(parent.context), parent, false),
            onSwitch, onRename, onDelete
        )

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = getItem(position)
        holder.bind(item, item.inventory.id == currentId)
    }

    class ViewHolder(
        private val binding: ItemInventoryBinding,
        private val onSwitch: (Inventory) -> Unit,
        private val onRename: (Inventory) -> Unit,
        private val onDelete: (Inventory) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: InventoryItem, isCurrent: Boolean) {
            val context = binding.root.context
            binding.name.text = item.inventory.name
            binding.count.text = context.getString(R.string.inventory_count, item.count)
            binding.currentMark.visibility = if (isCurrent) View.VISIBLE else View.GONE
            binding.root.setBackgroundColor(
                if (isCurrent) {
                    ContextCompat.getColor(context, R.color.selection_highlight)
                } else {
                    Color.TRANSPARENT
                }
            )
            binding.root.setOnClickListener { onSwitch(item.inventory) }
            binding.renameButton.setOnClickListener { onRename(item.inventory) }
            binding.deleteButton.setOnClickListener { onDelete(item.inventory) }
        }
    }

    private companion object {
        val DIFF = object : DiffUtil.ItemCallback<InventoryItem>() {
            override fun areItemsTheSame(oldItem: InventoryItem, newItem: InventoryItem) =
                oldItem.inventory.id == newItem.inventory.id

            override fun areContentsTheSame(oldItem: InventoryItem, newItem: InventoryItem) =
                oldItem == newItem
        }
    }
}
