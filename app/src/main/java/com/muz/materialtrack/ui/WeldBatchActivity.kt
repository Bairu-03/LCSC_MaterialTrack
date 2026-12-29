package com.muz.materialtrack.ui

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.muz.materialtrack.R
import com.muz.materialtrack.data.ScanDatabase
import com.muz.materialtrack.databinding.ActivityWeldBatchBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * 焊接批次页面：把所有带备注的库存变动按备注名聚合展示。
 * 点击某一行跳转到该批次的详细变动页面（WeldBatchDetailActivity）；
 * 支持编辑模式下的多选、全选、批量删除，以及普通模式下单条删除批次。
 */
class WeldBatchActivity : AppCompatActivity() {

    private lateinit var binding: ActivityWeldBatchBinding
    private lateinit var adapter: BatchAdapter
    private var editing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityWeldBatchBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val safeArea = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(safeArea.left, safeArea.top, safeArea.right, safeArea.bottom)
            insets
        }

        binding.backButton.setOnClickListener { finish() }

        adapter = BatchAdapter(
            onOpen = { summary ->
                startActivity(
                    Intent(this, WeldBatchDetailActivity::class.java)
                        .putExtra(WeldBatchDetailActivity.EXTRA_NOTE, summary.note)
                )
            },
            onSelectionChanged = { updateEditUi() }
        )
        binding.batchList.layoutManager = LinearLayoutManager(this)
        binding.batchList.adapter = adapter

        binding.editButton.setOnClickListener {
            if (editing) exitEditMode() else enterEditMode()
        }
        binding.selectAllButton.setOnClickListener {
            if (adapter.selectedCount == adapter.itemCount && adapter.itemCount > 0) {
                adapter.clearSelection()
            } else {
                adapter.selectAll()
            }
        }
        binding.batchDeleteButton.setOnClickListener { confirmBatchDelete() }

        updateEditUi()
        loadBatches()
    }

    override fun onResume() {
        super.onResume()
        loadBatches()
    }

    private fun loadBatches() {
        ScanDatabase.ioExecutor.execute {
            val summaries = try {
                ScanDatabase.current(this).getNoteGroupSummaries()
            } catch (e: Exception) {
                Log.e(TAG, "读取焊接批次汇总失败", e)
                emptyList()
            }
            runOnUiThread {
                if (editing) exitEditMode()
                adapter.submitList(summaries)
                binding.emptyHint.visibility =
                    if (summaries.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    private fun enterEditMode() {
        editing = true
        adapter.enterEditMode()
    }

    private fun exitEditMode() {
        editing = false
        adapter.exitEditMode()
    }

    private fun updateEditUi() {
        binding.editButton.setText(if (editing) R.string.done else R.string.edit)
        binding.editToolbar.visibility = if (editing) View.VISIBLE else View.GONE

        val allSelected = adapter.itemCount > 0 && adapter.selectedCount == adapter.itemCount
        binding.selectAllButton.setText(
            if (allSelected) R.string.deselect_all else R.string.select_all
        )
        val hasSelection = adapter.selectedCount > 0
        binding.batchDeleteButton.isEnabled = hasSelection
        binding.batchDeleteButton.alpha = if (hasSelection) 1f else 0.4f
    }

    private fun confirmBatchDelete() {
        if (adapter.selectedCount == 0) {
            Toast.makeText(this, R.string.batch_delete_empty, Toast.LENGTH_SHORT).show()
            return
        }
        confirmDelete(adapter.selectedNotesSnapshot)
    }

    /** 删除若干批次（含其全部变动记录），并回滚对应元件的余量。 */
    private fun confirmDelete(notes: List<String>) {
        if (notes.isEmpty()) return
        val message = if (notes.size == 1) {
            getString(R.string.batch_delete_one, notes.first())
        } else {
            getString(R.string.batch_delete_many, notes.size)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.delete_confirm_title)
            .setMessage(message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ -> deleteBatches(notes) }
            .show()
    }

    private fun deleteBatches(notes: List<String>) {
        ScanDatabase.ioExecutor.execute {
            try {
                ScanDatabase.current(this).deleteStockChangesByNotes(notes)
            } catch (e: Exception) {
                Log.e(TAG, "删除焊接批次失败", e)
            }
            runOnUiThread {
                Toast.makeText(
                    this,
                    getString(R.string.batch_deleted, notes.size),
                    Toast.LENGTH_SHORT
                ).show()
                exitEditMode()
                loadBatches()
            }
        }
    }

    companion object {
        private const val TAG = "WeldBatchActivity"
    }
}
