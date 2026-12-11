package com.muz.materialtrack.ui

import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.muz.materialtrack.R
import com.muz.materialtrack.data.ScanRecord
import com.muz.materialtrack.databinding.ItemRecordBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RecordAdapter(
    private val onModify: (ScanRecord) -> Unit,
    private val onDelete: (ScanRecord) -> Unit,
    private val onSelectionChanged: () -> Unit
) : ListAdapter<ScanRecord, RecordAdapter.ViewHolder>(DIFF) {

    private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
    private val selectedIds = linkedSetOf<Long>()

    var editing: Boolean = false
        private set

    val selectedCount: Int get() = selectedIds.size

    val selectedIdsSnapshot: List<Long> get() = selectedIds.toList()

    fun enterEditMode() {
        editing = true
        selectedIds.clear()
        notifyDataSetChanged()
        onSelectionChanged()
    }

    fun exitEditMode() {
        editing = false
        selectedIds.clear()
        notifyDataSetChanged()
        onSelectionChanged()
    }

    fun selectAll() {
        currentList.forEach { selectedIds.add(it.id) }
        notifyDataSetChanged()
        onSelectionChanged()
    }

    fun invertSelection() {
        val inverted = currentList.map { it.id }.filterNot { it in selectedIds }
        selectedIds.clear()
        selectedIds.addAll(inverted)
        notifyDataSetChanged()
        onSelectionChanged()
    }

    fun clearSelection() {
        if (selectedIds.isEmpty()) return
        selectedIds.clear()
        notifyDataSetChanged()
        onSelectionChanged()
    }

    private fun toggleSelection(record: ScanRecord) {
        if (!selectedIds.remove(record.id)) selectedIds.add(record.id)
        notifyDataSetChanged()
        onSelectionChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder =
        ViewHolder(
            ItemRecordBinding.inflate(LayoutInflater.from(parent.context), parent, false),
            onModify,
            onDelete
        )

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val record = getItem(position)
        holder.bind(record, timeFormat, editing, record.id in selectedIds) { clicked ->
            if (editing) toggleSelection(clicked)
        }
    }

    class ViewHolder(
        private val binding: ItemRecordBinding,
        private val onModify: (ScanRecord) -> Unit,
        private val onDelete: (ScanRecord) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(
            record: ScanRecord,
            timeFormat: SimpleDateFormat,
            editing: Boolean,
            selected: Boolean,
            onClick: (ScanRecord) -> Unit
        ) {
            val context = binding.root.context
            binding.pm.text = record.pm
            binding.pc.text = record.pc.ifBlank { "-" }
            binding.meta.text = context.getString(
                R.string.record_meta, record.qty, record.onHand,
                record.pdi.ifBlank { "-" }
            )
            binding.time.text = timeFormat.format(Date(record.scannedAt))
            binding.order.text = record.on
            binding.order.visibility = if (record.on.isBlank()) View.GONE else View.VISIBLE

            // C 编码作为链接，点击后跳转立创商城对应搜索页
            binding.pc.paintFlags = if (record.pc.isBlank()) {
                binding.pc.paintFlags and Paint.UNDERLINE_TEXT_FLAG.inv()
            } else {
                binding.pc.paintFlags or Paint.UNDERLINE_TEXT_FLAG
            }
            binding.pc.setOnClickListener {
                if (record.pc.isBlank()) return@setOnClickListener
                val url = "https://so.szlcsc.com/global.html?k=${Uri.encode(record.pc)}"
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            }

            binding.checkBox.visibility = if (editing) View.VISIBLE else View.GONE
            binding.checkBox.isChecked = selected
            binding.modifyButton.visibility = if (editing) View.GONE else View.VISIBLE
            binding.deleteButton.visibility = if (editing) View.GONE else View.VISIBLE
            binding.root.setBackgroundColor(
                if (selected) {
                    ContextCompat.getColor(context, R.color.selection_highlight)
                } else {
                    Color.TRANSPARENT
                }
            )
            binding.root.setOnClickListener { onClick(record) }
            binding.modifyButton.setOnClickListener { onModify(record) }
            binding.deleteButton.setOnClickListener { onDelete(record) }
        }
    }

    private companion object {
        val DIFF = object : DiffUtil.ItemCallback<ScanRecord>() {
            override fun areItemsTheSame(oldItem: ScanRecord, newItem: ScanRecord): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: ScanRecord, newItem: ScanRecord): Boolean =
                oldItem == newItem
        }
    }
}
