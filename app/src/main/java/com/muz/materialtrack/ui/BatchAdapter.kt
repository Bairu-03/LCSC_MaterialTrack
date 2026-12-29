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
import com.muz.materialtrack.data.ScanDatabase
import com.muz.materialtrack.databinding.ItemBatchBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 焊接批次列表适配器：每行展示一个备注分组的汇总。
 * 普通模式点击整行进入批次详情；编辑模式下支持多选批量删除。
 */
class BatchAdapter(
    private val onOpen: (ScanDatabase.NoteGroupSummary) -> Unit,
    private val onSelectionChanged: () -> Unit
) : ListAdapter<ScanDatabase.NoteGroupSummary, BatchAdapter.ViewHolder>(DIFF) {

    private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
    private val selectedNotes = linkedSetOf<String>()

    var editing: Boolean = false
        private set

    val selectedCount: Int get() = selectedNotes.size

    val selectedNotesSnapshot: List<String> get() = selectedNotes.toList()

    fun enterEditMode() {
        editing = true
        selectedNotes.clear()
        notifyDataSetChanged()
        onSelectionChanged()
    }

    fun exitEditMode() {
        editing = false
        selectedNotes.clear()
        notifyDataSetChanged()
        onSelectionChanged()
    }

    fun selectAll() {
        currentList.forEach { selectedNotes.add(it.note) }
        notifyDataSetChanged()
        onSelectionChanged()
    }

    fun clearSelection() {
        if (selectedNotes.isEmpty()) return
        selectedNotes.clear()
        notifyDataSetChanged()
        onSelectionChanged()
    }

    private fun toggleSelection(summary: ScanDatabase.NoteGroupSummary) {
        if (!selectedNotes.remove(summary.note)) selectedNotes.add(summary.note)
        notifyDataSetChanged()
        onSelectionChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder =
        ViewHolder(
            ItemBatchBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        )

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val summary = getItem(position)
        holder.bind(
            summary,
            timeFormat,
            editing,
            summary.note in selectedNotes,
            onOpen,
            onToggleSelection = { toggleSelection(summary) }
        )
    }

    class ViewHolder(private val binding: ItemBatchBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(
            summary: ScanDatabase.NoteGroupSummary,
            timeFormat: SimpleDateFormat,
            editing: Boolean,
            selected: Boolean,
            onOpen: (ScanDatabase.NoteGroupSummary) -> Unit,
            onToggleSelection: () -> Unit
        ) {
            val context = binding.root.context
            binding.note.text = summary.note
            binding.meta.text = context.getString(
                R.string.batch_meta,
                summary.partCount,
                summary.changeCount,
                summary.totalDelta
            )
            binding.time.text = timeFormat.format(Date(summary.lastTime))

            binding.checkBox.visibility = if (editing) View.VISIBLE else View.GONE
            binding.checkBox.isChecked = selected
            binding.root.setBackgroundColor(
                if (selected) {
                    ContextCompat.getColor(context, R.color.selection_highlight)
                } else {
                    Color.TRANSPARENT
                }
            )

            binding.root.setOnClickListener {
                if (editing) onToggleSelection() else onOpen(summary)
            }
        }
    }

    private companion object {
        val DIFF = object : DiffUtil.ItemCallback<ScanDatabase.NoteGroupSummary>() {
            override fun areItemsTheSame(
                oldItem: ScanDatabase.NoteGroupSummary,
                newItem: ScanDatabase.NoteGroupSummary
            ): Boolean = oldItem.note == newItem.note

            override fun areContentsTheSame(
                oldItem: ScanDatabase.NoteGroupSummary,
                newItem: ScanDatabase.NoteGroupSummary
            ): Boolean = oldItem == newItem
        }
    }
}
