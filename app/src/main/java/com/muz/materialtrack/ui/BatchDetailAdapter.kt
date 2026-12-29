package com.muz.materialtrack.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.muz.materialtrack.R
import com.muz.materialtrack.data.ScanDatabase
import com.muz.materialtrack.databinding.ItemBatchDetailBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 焊接批次详情列表适配器：每行显示一个变动条目。
 * 行布局：第一行"元件名 + 变化数量"，第二行"C编码(可点击复制) + 日期时间"。
 * 编辑模式下每行右侧显示"修改数量"和"删除"按钮。
 */
class BatchDetailAdapter(
    private val onModify: (ScanDatabase.StockChangeWithPart) -> Unit = {},
    private val onDelete: (ScanDatabase.StockChangeWithPart) -> Unit = {}
) : ListAdapter<ScanDatabase.StockChangeWithPart, BatchDetailAdapter.ViewHolder>(DIFF) {

    private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())

    var editing: Boolean = false
        private set

    fun enterEditMode() {
        editing = true
        notifyDataSetChanged()
    }

    fun exitEditMode() {
        editing = false
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder =
        ViewHolder(
            ItemBatchDetailBinding.inflate(LayoutInflater.from(parent.context), parent, false),
            onModify,
            onDelete
        )

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position), timeFormat, editing)
    }

    class ViewHolder(
        private val binding: ItemBatchDetailBinding,
        private val onModify: (ScanDatabase.StockChangeWithPart) -> Unit,
        private val onDelete: (ScanDatabase.StockChangeWithPart) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(
            change: ScanDatabase.StockChangeWithPart,
            timeFormat: SimpleDateFormat,
            editing: Boolean
        ) {
            val context = binding.root.context
            binding.pm.text = change.pm
            binding.delta.text = if (change.delta > 0) "+${change.delta}" else change.delta.toString()
            val deltaColor = ContextCompat.getColor(
                context,
                if (change.delta >= 0) R.color.scan_success else R.color.scan_warning
            )
            binding.delta.setTextColor(deltaColor)
            // 左侧竖线与变化数量同色
            binding.indicator.setBackgroundColor(deltaColor)

            // C编码区域：显示 PC，若为空显示 PDI 作为回退，点击复制到剪贴板
            val pcText = when {
                change.pc.isNotBlank() -> change.pc
                change.pdi.isNotBlank() -> change.pdi
                else -> "-"
            }
            binding.pc.text = pcText
            binding.pc.setOnClickListener {
                if (pcText != "-") {
                    val clipboard =
                        context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(
                        ClipData.newPlainText("C编码", pcText)
                    )
                    Toast.makeText(context, "已复制: $pcText", Toast.LENGTH_SHORT).show()
                }
            }

            binding.time.text = timeFormat.format(Date(change.createdAt))

            binding.modifyButton.visibility = if (editing) View.VISIBLE else View.GONE
            binding.deleteButton.visibility = if (editing) View.VISIBLE else View.GONE
            binding.modifyButton.setOnClickListener { onModify(change) }
            binding.deleteButton.setOnClickListener { onDelete(change) }
        }
    }

    private companion object {
        val DIFF = object : DiffUtil.ItemCallback<ScanDatabase.StockChangeWithPart>() {
            override fun areItemsTheSame(
                oldItem: ScanDatabase.StockChangeWithPart,
                newItem: ScanDatabase.StockChangeWithPart
            ): Boolean = oldItem.changeId == newItem.changeId

            override fun areContentsTheSame(
                oldItem: ScanDatabase.StockChangeWithPart,
                newItem: ScanDatabase.StockChangeWithPart
            ): Boolean = oldItem == newItem
        }
    }
}
