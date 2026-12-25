package com.muz.materialtrack.ui

import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.text.SpannableString
import android.text.Spanned
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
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
    private val onSelectionChanged: () -> Unit,
    private val onOnHandClick: (ScanRecord) -> Unit = {}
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
            onDelete,
            onOnHandClick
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
        private val onDelete: (ScanRecord) -> Unit,
        private val onOnHandClick: (ScanRecord) -> Unit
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

            // meta 保持原有单行布局：入库数量 X · 余量 Y · PDI Z。
            // 仅"余量 Y"这段文本通过 ClickableSpan 响应点击，打开库存变动记录弹窗。
            val metaTemplate = context.getString(
                R.string.record_meta, record.qty, record.onHand,
                record.pdi.ifBlank { "-" }
            )
            val onHandSnippet = context.getString(R.string.stock_on_hand_snippet, record.onHand)
            val spannable = SpannableString(metaTemplate)
            val start = metaTemplate.indexOf(onHandSnippet)
            if (start >= 0) {
                val end = start + onHandSnippet.length
                val primaryColor = ContextCompat.getColor(context, R.color.record_on_hand_color)
                spannable.setSpan(
                    ForegroundColorSpan(primaryColor),
                    start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                spannable.setSpan(
                    StyleSpan(Typeface.BOLD),
                    start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                spannable.setSpan(
                    object : ClickableSpan() {
                        override fun onClick(widget: View) {
                            onOnHandClick(record)
                        }

                        override fun updateDrawState(ds: TextPaint) {
                            // 不画下划线，仅通过颜色和加粗提示可点击
                            ds.color = primaryColor
                            ds.isUnderlineText = false
                        }
                    },
                    start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
            binding.meta.text = spannable
            // LinkMovementMethod 是 ClickableSpan 生效的前提；点击 span 之外的区域仍会冒泡给整行
            binding.meta.movementMethod = LinkMovementMethod.getInstance()
            // 去掉默认的高亮背景，避免点击后留下 selection 色
            binding.meta.highlightColor = Color.TRANSPARENT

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
