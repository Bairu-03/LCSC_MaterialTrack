package com.muz.materialtrack.ui

import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import com.muz.materialtrack.R
import com.muz.materialtrack.data.ScanDatabase
import com.muz.materialtrack.data.ScanHttpServer
import com.muz.materialtrack.data.ScanRecord
import com.muz.materialtrack.databinding.ActivityRecordsBinding
import com.muz.materialtrack.databinding.DialogManualAddBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import java.nio.charset.StandardCharsets

class RecordListActivity : AppCompatActivity() {

    private lateinit var binding: ActivityRecordsBinding
    private lateinit var adapter: RecordAdapter
    private var editing = false

    // 导入 JSON 文件选择器，必须在 onStart 之前注册
    private val importJsonLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let { importJson(it) }
    }

    private val searchHandler = Handler(Looper.getMainLooper())
    private val searchRunnable = Runnable { loadRecords() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityRecordsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val safeArea = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(safeArea.left, safeArea.top, safeArea.right, safeArea.bottom)
            insets
        }

        binding.backButton.setOnClickListener { finish() }
        adapter = RecordAdapter(
            onModify = { record -> showModifyMenu(record) },
            onDelete = { record -> confirmDelete(record) },
            onSelectionChanged = { updateEditUi() }
        )
        binding.recordsList.layoutManager = LinearLayoutManager(this)
        binding.recordsList.adapter = adapter

        binding.searchInput.doAfterTextChanged { text ->
            binding.searchClearButton.visibility =
                if (text.isNullOrEmpty()) View.GONE else View.VISIBLE
            searchHandler.removeCallbacks(searchRunnable)
            searchHandler.postDelayed(searchRunnable, 250)
        }
        binding.searchClearButton.setOnClickListener { binding.searchInput.setText("") }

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
        binding.invertButton.setOnClickListener { adapter.invertSelection() }
        binding.clearSelectionButton.setOnClickListener { adapter.clearSelection() }
        binding.batchDeleteButton.setOnClickListener { confirmBatchDelete() }
        binding.importJsonButton.setOnClickListener { importJsonLauncher.launch("application/json") }
        binding.deleteEmptyButton.setOnClickListener { confirmDeleteEmpty() }
        binding.shareUrl.setOnClickListener {
            if (ScanHttpServer.url == null) {
                ScanHttpServer.start(this)
                if (ScanHttpServer.url == null) {
                    Toast.makeText(this, R.string.share_unavailable, Toast.LENGTH_SHORT).show()
                }
            } else {
                ScanHttpServer.stop()
            }
            updateShareUi()
        }
        updateEditUi()
    }

    override fun onResume() {
        super.onResume()
        updateShareUi()
        loadRecords()
    }

    override fun onDestroy() {
        super.onDestroy()
        searchHandler.removeCallbacks(searchRunnable)
    }

    private fun updateShareUi() {
        val url = ScanHttpServer.url
        binding.shareUrl.text = if (url == null) {
            getString(R.string.share_off)
        } else {
            getString(R.string.share_url_line, url)
        }
    }

    private fun loadRecords() {
        val query = binding.searchInput.text?.toString()?.trim().orEmpty()
        ScanDatabase.ioExecutor.execute {
            val records = try {
                val db = ScanDatabase.current(this)
                if (query.isEmpty()) db.getAll() else db.search(query)
            } catch (e: Exception) {
                Log.e(TAG, "读取扫码记录失败", e)
                emptyList()
            }
            runOnUiThread {
                // 列表内容变化后原选中项可能已不可见，直接退出编辑模式
                if (editing) exitEditMode()
                adapter.submitList(records)
                binding.emptyHint.setText(
                    if (query.isEmpty()) R.string.records_empty else R.string.records_search_empty
                )
                binding.emptyHint.visibility =
                    if (records.isEmpty()) View.VISIBLE else View.GONE
                binding.title.text = if (query.isEmpty()) {
                    getString(R.string.records_title_count, records.size)
                } else {
                    getString(R.string.records_title_search, records.size)
                }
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
        binding.shareContainer.visibility = if (editing) View.GONE else View.VISIBLE
        if (!editing) {
            updateShareUi()
        }

        val allSelected = adapter.itemCount > 0 && adapter.selectedCount == adapter.itemCount
        binding.selectAllButton.setText(
            if (allSelected) R.string.deselect_all else R.string.select_all
        )
        val hasSelection = adapter.selectedCount > 0
        binding.batchDeleteButton.isEnabled = hasSelection
        binding.batchDeleteButton.alpha = if (hasSelection) 1f else 0.4f
        binding.clearSelectionButton.isEnabled = hasSelection
        binding.clearSelectionButton.alpha = if (hasSelection) 1f else 0.4f
    }

    private fun confirmDeleteEmpty() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.delete_empty)
            .setMessage(R.string.delete_empty_confirm)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ -> deleteEmptyRecords() }
            .show()
    }

    private fun deleteEmptyRecords() {
        ScanDatabase.ioExecutor.execute {
            val deleted = try {
                ScanDatabase.current(this).deleteEmptyOnHand()
            } catch (e: Exception) {
                Log.e(TAG, "删除无余量记录失败", e)
                0
            }
            runOnUiThread {
                Toast.makeText(
                    this,
                    if (deleted > 0) {
                        getString(R.string.delete_empty_result, deleted)
                    } else {
                        getString(R.string.delete_empty_none)
                    },
                    Toast.LENGTH_SHORT
                ).show()
                if (deleted > 0) loadRecords()
            }
        }
    }

    private fun confirmBatchDelete() {
        if (adapter.selectedCount == 0) {
            Toast.makeText(this, R.string.batch_delete_empty, Toast.LENGTH_SHORT).show()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.delete_confirm_title)
            .setMessage(getString(R.string.batch_delete_confirm_message, adapter.selectedCount))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ -> deleteSelected() }
            .show()
    }

    private fun deleteSelected() {
        val ids = adapter.selectedIdsSnapshot
        ScanDatabase.ioExecutor.execute {
            try {
                ScanDatabase.current(this).delete(ids)
            } catch (e: Exception) {
                Log.e(TAG, "批量删除扫码记录失败", e)
            }
            runOnUiThread {
                exitEditMode()
                loadRecords()
            }
        }
    }

    private fun confirmDelete(record: ScanRecord) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.delete_confirm_title)
            .setMessage(getString(R.string.delete_confirm_message, record.pc))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ -> deleteRecord(record) }
            .show()
    }

    private fun deleteRecord(record: ScanRecord) {
        ScanDatabase.ioExecutor.execute {
            try {
                ScanDatabase.current(this).delete(record.id)
            } catch (e: Exception) {
                Log.e(TAG, "删除扫码记录失败", e)
            }
            runOnUiThread { loadRecords() }
        }
    }

    /** 点击修改图标后先让用户选择要执行的功能。 */
    private fun showModifyMenu(record: ScanRecord) {
        MaterialAlertDialogBuilder(this)
            .setItems(
                arrayOf(getString(R.string.edit_record), getString(R.string.adjust_title))
            ) { _, which ->
                when (which) {
                    0 -> showEditRecordDialog(record)
                    else -> openAdjustDialog(record)
                }
            }
            .show()
    }

    /** 编辑元件信息：复用手动添加的表单，PDI 只读，余量保持不变。 */
    private fun showEditRecordDialog(record: ScanRecord) {
        val form = DialogManualAddBinding.inflate(layoutInflater)
        form.labelPdi.setText(R.string.field_pdi_readonly)
        form.inputPc.setText(record.pc)
        form.inputPm.setText(record.pm)
        form.inputQty.setText(record.qty.toString())
        form.inputOn.setText(record.on)
        form.inputPdi.setText(record.pdi.ifBlank { "-" })

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.edit_record)
            .setView(form.root)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.confirm, null)
            .create()
        dialog.show()
        // 覆盖确定按钮：校验不通过时不关闭弹窗
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val on = form.inputOn.text?.toString().orEmpty().trim()
            val pc = form.inputPc.text?.toString().orEmpty().trim()
            val pm = form.inputPm.text?.toString().orEmpty().trim()
            val qty = form.inputQty.text?.toString().orEmpty().trim().toIntOrNull()
            if (pm.isEmpty()) {
                Toast.makeText(this, R.string.manual_add_required, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (qty == null || qty <= 0) {
                Toast.makeText(this, R.string.manual_add_qty_invalid, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            dialog.dismiss()
            ScanDatabase.ioExecutor.execute {
                val updated = try {
                    ScanDatabase.current(this).updateFields(record.id, on, pc, pm, qty)
                } catch (e: Exception) {
                    Log.e(TAG, "编辑元件信息失败", e)
                    null
                }
                runOnUiThread {
                    if (updated != null) {
                        Toast.makeText(this, R.string.edit_record_saved, Toast.LENGTH_SHORT).show()
                        loadRecords()
                    } else {
                        Toast.makeText(this, R.string.entry_save_failed, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun openAdjustDialog(record: ScanRecord) {
        StockAdjustDialog(
            context = this,
            record = record,
            onConfirm = { mode: StockAdjustDialog.AdjustMode, amount: Int ->
                ScanDatabase.ioExecutor.execute {
                    val db = ScanDatabase.current(this)
                    val updated = when (mode) {
                        StockAdjustDialog.AdjustMode.SET -> db.setOnHand(record.id, amount)
                        StockAdjustDialog.AdjustMode.ADD -> db.adjustOnHand(record.id, amount)
                        StockAdjustDialog.AdjustMode.REDUCE -> db.adjustOnHand(record.id, -amount)
                    }
                    runOnUiThread {
                        if (updated != null) {
                            Toast.makeText(
                                this,
                                getString(R.string.adjust_toast, updated.pm, updated.onHand),
                                Toast.LENGTH_SHORT
                            ).show()
                            loadRecords()
                        }
                    }
                }
            }
        ).show()
    }

    private data class ImportResult(val inserted: Int, val skipped: Int)

    /**
     * 从用户选择的 JSON 文件导入记录。与扫码录入一致按 pdi 去重：
     * pdi 已存在则跳过，不存在则新增（保留导入文件里的 on_hand / scanned_at）。
     */
    private fun importJson(uri: Uri) {
        ScanDatabase.ioExecutor.execute {
            val result: ImportResult? = try {
                val text = contentResolver.openInputStream(uri)?.use {
                    it.bufferedReader(StandardCharsets.UTF_8).readText()
                }.orEmpty()
                val array = JSONArray(text)
                var inserted = 0
                var skipped = 0
                val db = ScanDatabase.current(this)
                val now = System.currentTimeMillis()
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val pdi = obj.optString("pdi").trim()
                    val qty = obj.optInt("qty", 0)
                    // pdi 为空或数量非法的条目视为无效，直接忽略
                    if (pdi.isEmpty() || qty <= 0) continue
                    val onHand = obj.optInt("on_hand", qty)
                    val scannedAt = obj.optLong("scanned_at", now).let {
                        if (it > 0) it else now
                    }
                    val record = ScanRecord(
                        on = obj.optString("on"),
                        pc = obj.optString("pc"),
                        pm = obj.optString("pm"),
                        qty = qty,
                        pdi = pdi,
                        raw = "",
                        scannedAt = scannedAt,
                        onHand = onHand
                    )
                    if (db.insertIfAbsent(record)) inserted++ else skipped++
                }
                ImportResult(inserted, skipped)
            } catch (e: Exception) {
                Log.e(TAG, "导入 JSON 失败", e)
                null
            }
            runOnUiThread {
                when {
                    result == null -> Toast.makeText(
                        this, R.string.import_json_failed, Toast.LENGTH_SHORT
                    ).show()
                    result.inserted == 0 && result.skipped == 0 -> Toast.makeText(
                        this, R.string.import_json_empty, Toast.LENGTH_SHORT
                    ).show()
                    else -> {
                        Toast.makeText(
                            this,
                            getString(R.string.import_json_result, result.inserted, result.skipped),
                            Toast.LENGTH_SHORT
                        ).show()
                        if (result.inserted > 0) loadRecords()
                    }
                }
            }
        }
    }

    private companion object {
        const val TAG = "RecordListActivity"
    }
}
