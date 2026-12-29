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
import com.muz.materialtrack.data.ComponentSorter
import com.muz.materialtrack.data.ScanDatabase
import com.muz.materialtrack.data.ScanHttpServer
import com.muz.materialtrack.data.ScanRecord
import com.muz.materialtrack.databinding.ActivityRecordsBinding
import com.muz.materialtrack.databinding.DialogManualAddBinding
import com.muz.materialtrack.databinding.DialogStockHistoryBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RecordListActivity : AppCompatActivity() {

    private lateinit var binding: ActivityRecordsBinding
    private lateinit var adapter: RecordAdapter
    private var editing = false

    // 导入文件选择器（JSON 或 CSV），必须在 onStart 之前注册
    private val importJsonLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let { importFile(it) }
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
        binding.batchButton.setOnClickListener {
            startActivity(android.content.Intent(this, WeldBatchActivity::class.java))
        }
        adapter = RecordAdapter(
            onModify = { record -> showModifyMenu(record) },
            onDelete = { record -> confirmDelete(record) },
            onSelectionChanged = { updateEditUi() },
            onOnHandClick = { record -> showStockHistoryDialog(record) }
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
        binding.importJsonButton.setOnClickListener { importJsonLauncher.launch("*/*") }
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
            syncKeepScreenOn()
            updateShareUi()
        }
        updateEditUi()
        syncKeepScreenOn()
    }

    override fun onResume() {
        super.onResume()
        // 根据当前共享状态同步 keepScreenOn flag（Activity 重建或切换后台返回后重新挂 flag）
        syncKeepScreenOn()
        updateShareUi()
        loadRecords()
    }

    private fun syncKeepScreenOn() {
        binding.root.keepScreenOn = ScanHttpServer.url != null
    }

    override fun onDestroy() {
        super.onDestroy()
        binding.root.keepScreenOn = false
        searchHandler.removeCallbacks(searchRunnable)
    }

    private fun updateShareUi() {
        val url = ScanHttpServer.url
        binding.shareUrl.text = if (url == null) {
            getString(R.string.share_off)
        } else {
            getString(R.string.share_url_line, url, ScanHttpServer.token.orEmpty())
        }
    }

    private fun loadRecords() {
        val query = binding.searchInput.text?.toString()?.trim().orEmpty()
        ScanDatabase.ioExecutor.execute {
            val records = try {
                val db = ScanDatabase.current(this)
                val loaded = if (query.isEmpty()) db.getAll() else db.search(query)
                // 库存页统一按元件类别排序：电阻 → 电容 → 电感 → 其他
                ComponentSorter.sort(loaded)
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
            onConfirm = { mode: StockAdjustDialog.AdjustMode, amount: Int, note: String ->
                ScanDatabase.ioExecutor.execute {
                    val db = ScanDatabase.current(this)
                    val updated = when (mode) {
                        StockAdjustDialog.AdjustMode.SET -> db.setOnHand(record.id, amount, note)
                        StockAdjustDialog.AdjustMode.ADD -> db.adjustOnHand(record.id, amount, note)
                        StockAdjustDialog.AdjustMode.REDUCE -> db.adjustOnHand(record.id, -amount, note)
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

    /**
     * 点击余量区域后打开库存变动记录弹窗（纯展示）。
     * 头部：大字元件名、小字C编码、当前余量；列表：每次变动数量和时间。
     * 备注已在库存变动弹窗（dialog_stock_adjust）中输入，每次变动各自记录。
     */
    private fun showStockHistoryDialog(record: ScanRecord) {
        val form = DialogStockHistoryBinding.inflate(layoutInflater)
        form.pm.text = record.pm
        form.pc.text = record.pc.ifBlank { "-" }
        form.currentHand.text = getString(R.string.adjust_current_hand, record.onHand)
        form.historyList.layoutManager = LinearLayoutManager(this)
        val changeAdapter = StockChangeAdapter()
        form.historyList.adapter = changeAdapter

        ScanDatabase.ioExecutor.execute {
            val changes = try {
                ScanDatabase.current(this).getStockChanges(record.id)
            } catch (e: Exception) {
                Log.e(TAG, "读取库存变动记录失败", e)
                emptyList()
            }
            runOnUiThread {
                changeAdapter.submitList(changes)
                form.emptyHint.visibility = if (changes.isEmpty()) View.VISIBLE else View.GONE
                form.historyList.visibility = if (changes.isEmpty()) View.GONE else View.VISIBLE
            }
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.stock_history_title)
            .setView(form.root)
            .setPositiveButton(R.string.cancel, null)
            .show()
    }

    private data class ImportResult(val inserted: Int, val skipped: Int)

    private val csvDateTimeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())

    /**
     * 导入 JSON 或 CSV 文件。根据文件内容自动判断格式：
     * - 首字符为 '[' 或 '{' → JSON
     * - 否则按 CSV 解析（表头对齐 ScanHttpServer 的导出格式）
     */
    private fun importFile(uri: Uri) {
        ScanDatabase.ioExecutor.execute {
            val rawText = try {
                contentResolver.openInputStream(uri)?.use {
                    it.bufferedReader(StandardCharsets.UTF_8).readText()
                }.orEmpty()
            } catch (e: Exception) {
                Log.e(TAG, "读取导入文件失败", e)
                runOnUiThread {
                    Toast.makeText(this, R.string.import_failed, Toast.LENGTH_SHORT).show()
                }
                return@execute
            }
            val text = rawText.trimStart('\uFEFF').trim()
            val result = when {
                text.isEmpty() -> null
                text.startsWith('[') || text.startsWith('{') -> importJsonContent(text)
                else -> importCsvContent(text)
            }
            runOnUiThread {
                when {
                    result == null -> Toast.makeText(
                        this, R.string.import_failed, Toast.LENGTH_SHORT
                    ).show()
                    result.inserted == 0 && result.skipped == 0 -> Toast.makeText(
                        this, R.string.import_empty, Toast.LENGTH_SHORT
                    ).show()
                    else -> {
                        Toast.makeText(
                            this,
                            getString(R.string.import_result, result.inserted, result.skipped),
                            Toast.LENGTH_SHORT
                        ).show()
                        if (result.inserted > 0) loadRecords()
                    }
                }
            }
        }
    }

    /** 从 JSON 字符串导入记录。按 pdi 去重。 */
    private fun importJsonContent(text: String): ImportResult? {
        return try {
            val array = JSONArray(text)
            var inserted = 0
            var skipped = 0
            val db = ScanDatabase.current(this)
            val now = System.currentTimeMillis()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val pdi = obj.optString("pdi").trim()
                val qty = obj.optInt("qty", 0)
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
            Log.e(TAG, "解析 JSON 失败", e)
            null
        }
    }

    /**
     * 从 CSV 字符串导入记录。表头对齐 ScanHttpServer 的导出：
     * on,pc,pm,qty,pdi,on_hand,scanned_at
     * 按 pdi 去重。
     */
    private fun importCsvContent(text: String): ImportResult? {
        return try {
            val lines = text.split("\r\n", "\n").let {
                // 去掉末尾的空行
                if (it.isNotEmpty() && it.last().isBlank()) it.dropLast(1) else it
            }
            if (lines.isEmpty()) return null
            val header = parseCsvLine(lines[0])
            val expectedHeaders = listOf("on", "pc", "pm", "qty", "pdi", "on_hand", "scanned_at")
            // 用表头映射字段位置，避免列顺序不一致的问题
            val index = header.mapIndexed { i, name -> name.trim() to i }.toMap()
            if (expectedHeaders.none { index.containsKey(it) }) return null
            val db = ScanDatabase.current(this)
            val now = System.currentTimeMillis()
            var inserted = 0
            var skipped = 0
            for (line in lines.drop(1)) {
                if (line.isBlank()) continue
                val fields = parseCsvLine(line)
                val pdi = fields.getOrNull(index["pdi"] ?: -1)?.trim().orEmpty()
                val qtyStr = fields.getOrNull(index["qty"] ?: -1)?.trim()
                val qty = qtyStr?.toIntOrNull() ?: 0
                if (pdi.isEmpty() || qty <= 0) continue
                val onHandStr = fields.getOrNull(index["on_hand"] ?: -1)?.trim()
                val onHand = onHandStr?.toIntOrNull() ?: qty
                val scannedAtStr = fields.getOrNull(index["scanned_at"] ?: -1)?.trim()
                val scannedAt = if (!scannedAtStr.isNullOrEmpty()) {
                    runCatching { csvDateTimeFormat.parse(scannedAtStr)?.time ?: now }.getOrDefault(now)
                } else now
                val record = ScanRecord(
                    on = fields.getOrNull(index["on"] ?: -1).orEmpty(),
                    pc = fields.getOrNull(index["pc"] ?: -1).orEmpty(),
                    pm = fields.getOrNull(index["pm"] ?: -1).orEmpty(),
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
            Log.e(TAG, "解析 CSV 失败", e)
            null
        }
    }

    /**
     * 解析一行 CSV，支持 RFC4180 的双引号转义。
     * 字段内逗号用双引号包裹，双引号本身用两个双引号表示。
     */
    private fun parseCsvLine(line: String): List<String> {
        val fields = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        current.append('"')
                        i += 2
                    } else {
                        inQuotes = !inQuotes
                        i++
                    }
                }
                c == ',' && !inQuotes -> {
                    fields.add(current.toString())
                    current.clear()
                    i++
                }
                else -> {
                    current.append(c)
                    i++
                }
            }
        }
        fields.add(current.toString())
        return fields
    }

    private companion object {
        const val TAG = "RecordListActivity"
    }
}
