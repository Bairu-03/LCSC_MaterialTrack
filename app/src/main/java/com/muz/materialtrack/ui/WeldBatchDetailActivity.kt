package com.muz.materialtrack.ui

import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.muz.materialtrack.R
import com.muz.materialtrack.data.ScanDatabase
import com.muz.materialtrack.databinding.ActivityWeldBatchDetailBinding
import com.muz.materialtrack.databinding.DialogChangeDeltaBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * 焊接批次详情页面：展示某一备注名下的所有库存变动记录。
 * 支持编辑模式：删除指定条目，或修改指定条目的变动数量（同步调整元件余量）。
 */
class WeldBatchDetailActivity : AppCompatActivity() {

    private lateinit var binding: ActivityWeldBatchDetailBinding
    private lateinit var adapter: BatchDetailAdapter
    private var editing = false
    private var note: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityWeldBatchDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val safeArea = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(safeArea.left, safeArea.top, safeArea.right, safeArea.bottom)
            insets
        }

        note = intent.getStringExtra(EXTRA_NOTE).orEmpty()
        binding.title.text = note
        binding.backButton.setOnClickListener { finish() }

        adapter = BatchDetailAdapter(
            onModify = { change -> showModifyDialog(change) },
            onDelete = { change -> confirmDelete(change) }
        )
        binding.detailList.layoutManager = LinearLayoutManager(this)
        binding.detailList.adapter = adapter

        binding.editButton.setOnClickListener {
            editing = !editing
            if (editing) adapter.enterEditMode() else adapter.exitEditMode()
            binding.editButton.setText(if (editing) R.string.done else R.string.edit)
        }

        loadChanges()
    }

    private fun loadChanges() {
        ScanDatabase.ioExecutor.execute {
            val changes = try {
                ScanDatabase.current(this).getStockChangesByNote(note)
            } catch (e: Exception) {
                Log.e(TAG, "读取批次详情失败", e)
                emptyList()
            }
            runOnUiThread {
                adapter.submitList(changes)
                binding.emptyHint.visibility = if (changes.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    /** 修改变动数量：输入非 0 整数，正数表示增加、负数表示减少。 */
    private fun showModifyDialog(change: ScanDatabase.StockChangeWithPart) {
        val form = DialogChangeDeltaBinding.inflate(layoutInflater)
        form.pm.text = change.pm
        form.pc.text = when {
            change.pc.isNotBlank() -> change.pc
            change.pdi.isNotBlank() -> change.pdi
            else -> "-"
        }
        form.input.setText(change.delta.toString())
        form.input.setSelection(form.input.text?.length ?: 0)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.change_delta_title)
            .setView(form.root)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.confirm, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = form.input.text?.toString()?.trim()?.toIntOrNull()
                if (value == null || value == 0) {
                    Toast.makeText(this, R.string.change_delta_invalid, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                dialog.dismiss()
                ScanDatabase.ioExecutor.execute {
                    val ok = try {
                        ScanDatabase.current(this).updateStockChangeDelta(change.changeId, value)
                    } catch (e: Exception) {
                        Log.e(TAG, "修改变动数量失败", e)
                        false
                    }
                    runOnUiThread {
                        Toast.makeText(
                            this,
                            if (ok) R.string.change_delta_updated else R.string.entry_save_failed,
                            Toast.LENGTH_SHORT
                        ).show()
                        if (ok) loadChanges()
                    }
                }
            }
        }
        dialog.show()
    }

    private fun confirmDelete(change: ScanDatabase.StockChangeWithPart) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.delete)
            .setMessage(R.string.change_delete_confirm)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ -> deleteChange(change) }
            .show()
    }

    private fun deleteChange(change: ScanDatabase.StockChangeWithPart) {
        ScanDatabase.ioExecutor.execute {
            val ok = try {
                ScanDatabase.current(this).deleteStockChange(change.changeId)
            } catch (e: Exception) {
                Log.e(TAG, "删除变动记录失败", e)
                false
            }
            runOnUiThread {
                Toast.makeText(
                    this,
                    if (ok) R.string.change_deleted else R.string.entry_save_failed,
                    Toast.LENGTH_SHORT
                ).show()
                if (ok) loadChanges()
            }
        }
    }

    companion object {
        private const val TAG = "WeldBatchDetail"
        const val EXTRA_NOTE = "extra_note"
    }
}
