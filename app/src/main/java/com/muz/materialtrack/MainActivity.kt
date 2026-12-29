package com.muz.materialtrack

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.util.Size
import android.view.View
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.TorchState
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.muz.materialtrack.data.InventoryManager
import com.muz.materialtrack.data.QrPayloadParser
import com.muz.materialtrack.data.ScanDatabase
import com.muz.materialtrack.data.ScanRecord
import com.muz.materialtrack.databinding.ActivityMainBinding
import com.muz.materialtrack.databinding.DialogManualAddBinding
import com.muz.materialtrack.scan.BarcodeAnalyzer
import com.muz.materialtrack.ui.AboutActivity
import com.muz.materialtrack.ui.HistoryAdapter
import com.muz.materialtrack.ui.HistoryEntry
import com.muz.materialtrack.ui.HistoryEntryType
import com.muz.materialtrack.ui.InventoryManageActivity
import com.muz.materialtrack.ui.RecordListActivity
import com.muz.materialtrack.ui.StockAdjustDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private enum class SaveResult { INSERTED, DUPLICATE, FAILED }
    private enum class ScanMode { ADD, ADJUST }

    private lateinit var binding: ActivityMainBinding
    private val historyAdapter = HistoryAdapter()
    private val historyEntries = ArrayList<HistoryEntry>()
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    /** 记录每个内容最近一次提示的时间，避免同一二维码在镜头前反复刷屏。 */
    private val messageGate = object : LinkedHashMap<String, Long>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean =
            size > MAX_GATE_ENTRIES
    }

    private var cameraExecutor: ExecutorService? = null
    private var analyzer: BarcodeAnalyzer? = null
    private var camera: Camera? = null
    private var torchOn = false
    private var cameraStarted = false
    private var permissionRequested = false

    /** 用户是否关闭了相机：启动默认为 true，由用户手动点击开关后才开启相机。 */
    private var userClosedCamera = true

    /** 当前重复提示对应的二维码内容，null 表示没有显示提示。 */
    private var duplicateHintRaw: String? = null

    /** 当前扫码模式。 */
    private var scanMode: ScanMode = ScanMode.ADD

    /** 记录上次显示的库存 id，onResume 时发现变化则清空本页历史。 */
    private var lastInventoryId = 0L

    private val hideDuplicateHint = Runnable {
        duplicateHintRaw = null
        binding.duplicateHint.visibility = View.GONE
    }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            permissionRequested = true
            if (granted) {
                // 授权后不自动开启相机，保持黑屏，由用户手动点击开关开启
                presentCameraClosed()
            } else {
                showPermissionUi()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        // 状态栏背后由相机容器黑色填充，使用浅色状态栏图标以保证可见
        WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = false
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val safeArea = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            // 根布局只处理左右与底部（导航栏/刘海）；顶部交给相机容器，使黑屏延伸到状态栏背后
            v.setPadding(safeArea.left, 0, safeArea.right, safeArea.bottom)
            // 相机容器顶部内边距 = 状态栏高度：黑色背景画到状态栏背后，预览/取景框等子控件下移到状态栏以下
            binding.cameraContainer.setPadding(
                binding.cameraContainer.paddingLeft,
                safeArea.top,
                binding.cameraContainer.paddingRight,
                binding.cameraContainer.paddingBottom
            )
            // 状态栏背后为黑色，使用浅色图标以保证可见
            WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = false
            insets
        }

        InventoryManager.ensureInitialized(this)
        lastInventoryId = InventoryManager.currentId()
        refreshInventorySwitcher()
        binding.inventorySwitcher.setOnClickListener { showInventorySwitcher() }
        binding.manualAddButton.setOnClickListener { showManualAddDialog() }

        binding.historyList.layoutManager = LinearLayoutManager(this)
        binding.historyList.adapter = historyAdapter
        binding.openRecordsButton.setOnClickListener {
            startActivity(Intent(this, RecordListActivity::class.java))
        }
        binding.aboutButton.setOnClickListener {
            startActivity(Intent(this, AboutActivity::class.java))
        }
        binding.torchButton.setOnClickListener {
            camera?.cameraControl?.enableTorch(!torchOn)
        }
        binding.cameraToggleButton.setOnClickListener { toggleCamera() }
        binding.permissionButton.setOnClickListener { requestCameraPermission() }
        binding.previewView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateScanRegion()
        }
        binding.modeGroup.setOnCheckedChangeListener { _, checkedId ->
            scanMode = if (checkedId == R.id.modeAdjust) ScanMode.ADJUST else ScanMode.ADD
        }
        binding.modeAdd.isChecked = true
    }

    override fun onResume() {
        super.onResume()
        val currentId = InventoryManager.currentId()
        if (currentId != lastInventoryId) {
            lastInventoryId = currentId
            clearHistory()
        }
        refreshInventorySwitcher()
        if (hasCameraPermission()) {
            if (userClosedCamera) {
                // 启动默认或用户手动关闭：保持黑屏，不自动开启相机
                presentCameraClosed()
            } else {
                hidePermissionUi()
                startCamera()
            }
        } else {
            showPermissionUi()
        }
    }

    override fun onDestroy() {
        analyzer?.close()
        analyzer = null
        camera = null
        cameraExecutor?.shutdown()
        cameraExecutor = null
        super.onDestroy()
    }

    private fun clearHistory() {
        historyEntries.clear()
        historyAdapter.submitList(emptyList())
        binding.historyEmptyHint.visibility = View.VISIBLE
        synchronized(messageGate) { messageGate.clear() }
        dismissDuplicateHint()
    }

    private fun refreshInventorySwitcher() {
        InventoryManager.ensureInitialized(this)
        binding.inventorySwitcherText.text = "${InventoryManager.current().name} ▾"
    }

    private fun showInventorySwitcher() {
        val inventories = InventoryManager.list()
        val names = inventories.map { it.name }.toTypedArray()
        val currentId = InventoryManager.currentId()
        val checkedIndex = inventories.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.inventory_switch_title)
            .setSingleChoiceItems(names, checkedIndex) { dialog, which ->
                val target = inventories[which]
                if (target.id != currentId) {
                    InventoryManager.switchTo(this, target.id)
                    lastInventoryId = target.id
                    clearHistory()
                    refreshInventorySwitcher()
                }
                dialog.dismiss()
            }
            .setNeutralButton(R.string.manage_inventory) { _, _ ->
                startActivity(Intent(this, InventoryManageActivity::class.java))
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** 打开手动录入表单：先在后台生成未占用的 PDI，再展示输入框。 */
    private fun showManualAddDialog() {
        // 弹窗期间暂停识别，避免新扫码干扰
        analyzer?.enabled = false
        ScanDatabase.ioExecutor.execute {
            val pdi = try {
                ScanDatabase.current(this).generateManualPdi()
            } catch (e: Exception) {
                Log.e(TAG, "生成手动录入 PDI 失败", e)
                runOnUiThread {
                    analyzer?.enabled = true
                    Toast.makeText(this, R.string.manual_add_failed, Toast.LENGTH_SHORT).show()
                }
                return@execute
            }
            runOnUiThread { showManualAddForm(pdi) }
        }
    }

    private fun showManualAddForm(pdi: String) {
        val form = DialogManualAddBinding.inflate(layoutInflater)
        form.inputPdi.setText(pdi)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.manual_add)
            .setView(form.root)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.confirm, null)
            .create()
        dialog.setOnDismissListener { analyzer?.enabled = true }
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
            submitManualRecord(
                ScanRecord(
                    on = on,
                    pc = pc,
                    pm = pm,
                    qty = qty,
                    pdi = pdi,
                    raw = "",
                    scannedAt = System.currentTimeMillis(),
                    onHand = qty
                )
            )
        }
    }

    /** 保存手动录入的记录（PDI 已自动生成），插入当前库存并复用扫码结果提示。 */
    private fun submitManualRecord(record: ScanRecord) {
        ScanDatabase.ioExecutor.execute {
            var result = SaveResult.FAILED
            var finalRecord = record
            try {
                val db = ScanDatabase.current(this)
                if (db.insertIfAbsent(record)) {
                    result = SaveResult.INSERTED
                } else {
                    // 极端情况下 PDI 被并发扫码占用，重新生成后重试一次
                    val retry = record.copy(pdi = db.generateManualPdi())
                    if (db.insertIfAbsent(retry)) {
                        finalRecord = retry
                        result = SaveResult.INSERTED
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "手动录入保存失败", e)
            }
            runOnUiThread { showSaveResult(finalRecord, result) }
        }
    }

    private fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    private fun requestCameraPermission() {
        if (hasCameraPermission()) {
            // 已有权限时不自动开启，保持黑屏等待用户手动开启
            presentCameraClosed()
            return
        }
        if (permissionRequested && !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
            // 已被永久拒绝，只能引导到系统设置手动开启
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null)
                )
            )
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun showPermissionUi() {
        binding.cameraHint.setText(R.string.camera_permission_denied)
        binding.cameraHint.visibility = View.VISIBLE
        binding.permissionButton.visibility = View.VISIBLE
        binding.scanHint.visibility = View.GONE
        binding.scanFrame.visibility = View.GONE
    }

    private fun hidePermissionUi() {
        binding.cameraHint.visibility = View.GONE
        binding.permissionButton.visibility = View.GONE
    }

    /** 相机未开启时的界面：黑屏，仅保留相机开关按钮，隐藏预览、取景框、扫码提示与手电筒。 */
    private fun presentCameraClosed() {
        binding.cameraHint.visibility = View.GONE
        binding.permissionButton.visibility = View.GONE
        binding.scanFrame.visibility = View.GONE
        binding.scanHint.visibility = View.GONE
        binding.torchButton.visibility = View.GONE
        // 隐藏预览：解绑后 PreviewView 会残留最后一帧，隐藏后露出黑色容器背景，实现黑屏
        binding.previewView.visibility = View.GONE
        updateCameraToggleButton()
    }

    /**
     * 取景框只是屏幕上的视觉区域：这里按 PreviewView 的 FILL_CENTER 显示规则，
     * 把框的位置换算成画面中的归一化坐标（预览与识别流都固定为 16:9），用于过滤识别结果。
     */
    private fun updateScanRegion() {
        val currentAnalyzer = analyzer ?: return
        val preview = binding.previewView
        val frame = binding.scanFrame
        val viewWidth = preview.width
        val viewHeight = preview.height
        if (viewWidth == 0 || viewHeight == 0 || frame.width == 0 || frame.height == 0) return

        val imageAspect = if (viewHeight >= viewWidth) 9f / 16f else 16f / 9f
        val viewAspect = viewWidth.toFloat() / viewHeight
        val displayWidth: Float
        val displayHeight: Float
        if (viewAspect > imageAspect) {
            displayHeight = viewHeight.toFloat()
            displayWidth = displayHeight * imageAspect
        } else {
            displayWidth = viewWidth.toFloat()
            displayHeight = displayWidth / imageAspect
        }
        val offsetX = (viewWidth - displayWidth) / 2f
        val offsetY = (viewHeight - displayHeight) / 2f

        val left = ((frame.left - preview.left - offsetX) / displayWidth).coerceIn(0f, 1f)
        val top = ((frame.top - preview.top - offsetY) / displayHeight).coerceIn(0f, 1f)
        val right = ((frame.right - preview.left - offsetX) / displayWidth).coerceIn(0f, 1f)
        val bottom = ((frame.bottom - preview.top - offsetY) / displayHeight).coerceIn(0f, 1f)

        currentAnalyzer.scanRegion = RectF(left, top, right, bottom)
    }

    private fun startCamera() {
        if (cameraStarted || !hasCameraPermission()) return
        cameraStarted = true
        // 相机开启前先恢复预览可见，绑定成功后画面会渲染到 PreviewView 上
        binding.previewView.visibility = View.VISIBLE

        val executor = Executors.newSingleThreadExecutor()
        cameraExecutor = executor
        val barcodeAnalyzer = BarcodeAnalyzer(::onQrContent, ::onQrGone)
        analyzer = barcodeAnalyzer
        updateScanRegion()

        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                val preview = Preview.Builder()
                    .setResolutionSelector(
                        ResolutionSelector.Builder()
                            .setAspectRatioStrategy(
                                AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
                            )
                            .build()
                    )
                    .build()
                    .also {
                        it.setSurfaceProvider(binding.previewView.surfaceProvider)
                    }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setResolutionSelector(
                        ResolutionSelector.Builder()
                            .setResolutionStrategy(
                                ResolutionStrategy(
                                    Size(1280, 720),
                                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                                )
                            )
                            .build()
                    )
                    .build()
                analysis.setAnalyzer(executor, barcodeAnalyzer)
                provider.unbindAll()
                val camera = provider.bindToLifecycle(
                    this@MainActivity, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis
                )
                this@MainActivity.camera = camera
                // 没有闪光灯的设备隐藏按钮；有则根据 torchState 实时同步外观
                binding.torchButton.visibility =
                    if (camera.cameraInfo.hasFlashUnit()) View.VISIBLE else View.GONE
                camera.cameraInfo.torchState.observe(this@MainActivity) { state ->
                    val on = state == TorchState.ON
                    torchOn = on
                    binding.torchButton.imageTintList = ColorStateList.valueOf(
                        ContextCompat.getColor(
                            this@MainActivity,
                            if (on) R.color.torch_on else R.color.torch_off
                        )
                    )
                    binding.torchButton.contentDescription =
                        getString(if (on) R.string.flashlight_off else R.string.flashlight_on)
                }
                // 相机已开启，显示取景框与扫码提示
                binding.scanFrame.visibility = View.VISIBLE
                binding.scanHint.visibility = View.VISIBLE
                binding.scanFrame.post { updateScanRegion() }
                // 绑定成功，确认按钮显示为“关闭相机”
                updateCameraToggleButton()
            } catch (e: Exception) {
                Log.e(TAG, "启动相机失败", e)
                cameraStarted = false
                binding.cameraHint.setText(R.string.camera_error)
                binding.cameraHint.visibility = View.VISIBLE
                binding.permissionButton.visibility = View.GONE
                binding.scanHint.visibility = View.GONE
                binding.scanFrame.visibility = View.GONE
                // 启动失败，按钮回退为“开启相机”
                updateCameraToggleButton()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    /** 手动关闭相机：解绑用例并释放分析器与执行器，不影响后续重新开启。 */
    private fun stopCamera() {
        if (!cameraStarted) return
        cameraStarted = false
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            try {
                providerFuture.get().unbindAll()
            } catch (e: Exception) {
                Log.e(TAG, "关闭相机失败", e)
            }
        }, ContextCompat.getMainExecutor(this))
        camera = null
        analyzer?.close()
        analyzer = null
        cameraExecutor?.shutdown()
        cameraExecutor = null
        torchOn = false
        presentCameraClosed()
    }

    /** 同步相机开关按钮的图标与描述：运行态显示“关闭相机”，停止态显示“开启相机”。 */
    private fun updateCameraToggleButton() {
        val running = cameraStarted
        binding.cameraToggleButton.setImageResource(
            if (running) R.drawable.ic_camera else R.drawable.ic_camera_off
        )
        binding.cameraToggleButton.contentDescription =
            getString(if (running) R.string.camera_close else R.string.camera_open)
    }

    /** 切换相机开关：关闭时记录用户意图，开启时清除标记并重启相机。 */
    private fun toggleCamera() {
        if (cameraStarted) {
            userClosedCamera = true
            stopCamera()
        } else {
            if (!hasCameraPermission()) {
                requestCameraPermission()
                return
            }
            userClosedCamera = false
            hidePermissionUi()
            startCamera()
        }
    }

    private fun onQrContent(raw: String) {
        val record = QrPayloadParser.parse(raw)
        if (record == null) {
            if (shouldNotify("invalid:$raw", INVALID_NOTIFY_INTERVAL_MS)) {
                addHistoryEntry(
                    HistoryEntry(
                        title = getString(R.string.entry_invalid),
                        detail = raw.take(MAX_DETAIL_LENGTH),
                        meta = timeFormat.format(Date()),
                        type = HistoryEntryType.INVALID
                    )
                )
            }
            return
        }

        // 库存变动模式：只对已存在的记录弹窗调整；库中没有的码只提示，不自动新增
        if (scanMode == ScanMode.ADJUST) {
            ScanDatabase.ioExecutor.execute {
                val existing = ScanDatabase.current(this).findByPdi(record.pdi)
                if (existing != null) {
                    runOnUiThread { openAdjustDialog(existing) }
                } else {
                    runOnUiThread { showNoStockHint(record) }
                }
            }
            return
        }

        // 新增元件模式：和之前一样，重复码只提示
        ScanDatabase.ioExecutor.execute {
            val db = ScanDatabase.current(this)
            val result = try {
                if (db.insertIfAbsent(record)) {
                    SaveResult.INSERTED
                } else {
                    SaveResult.DUPLICATE
                }
            } catch (e: Exception) {
                Log.e(TAG, "保存扫码记录失败", e)
                SaveResult.FAILED
            }
            // 重复提示使用数据库中已有记录的元件名；保留当前 raw 以维持移出画面后的消失逻辑
            val displayRecord = if (result == SaveResult.DUPLICATE) {
                val existing = db.findByPdi(record.pdi)
                if (existing != null) record.copy(pm = existing.pm) else record
            } else {
                record
            }
            runOnUiThread { showSaveResult(displayRecord, result) }
        }
    }

    private fun showSaveResult(record: ScanRecord, result: SaveResult) {
        when (result) {
            SaveResult.INSERTED -> {
                dismissDuplicateHint()
                addHistoryEntry(record.toHistoryEntry())
            }

            SaveResult.DUPLICATE -> showDuplicateHint(record)

            SaveResult.FAILED -> if (shouldNotify("failed:${record.raw}", INVALID_NOTIFY_INTERVAL_MS)) {
                addHistoryEntry(
                    HistoryEntry(
                        title = getString(R.string.entry_save_failed),
                        detail = record.pm,
                        meta = timeFormat.format(Date()),
                        type = HistoryEntryType.INVALID
                    )
                )
            }
        }
    }

    /** 重复码在画面里时持续显示提示，离开画面 1.5 秒后消失。 */
    private fun showDuplicateHint(record: ScanRecord) {
        duplicateHintRaw = record.raw
        binding.duplicateHint.text = getString(R.string.duplicate_hint, record.pm)
        binding.duplicateHint.removeCallbacks(hideDuplicateHint)
        binding.duplicateHint.visibility = View.VISIBLE
    }

    /** 库存变动模式下扫到库里没有的码，只提示不自动新增。 */
    private fun showNoStockHint(record: ScanRecord) {
        duplicateHintRaw = record.raw
        binding.duplicateHint.text = getString(R.string.no_stock_hint, record.pm)
        binding.duplicateHint.removeCallbacks(hideDuplicateHint)
        binding.duplicateHint.visibility = View.VISIBLE
    }

    private fun onQrGone(raw: String) {
        if (raw != duplicateHintRaw) return
        binding.duplicateHint.removeCallbacks(hideDuplicateHint)
        binding.duplicateHint.postDelayed(hideDuplicateHint, DUPLICATE_HINT_DURATION_MS)
    }

    private fun dismissDuplicateHint() {
        binding.duplicateHint.removeCallbacks(hideDuplicateHint)
        hideDuplicateHint.run()
    }

    /** 打开库存变动弹窗（库存变动模式下扫到已有记录 / 记录页点击条目都会走到这里）。 */
    fun openAdjustDialog(record: ScanRecord) {
        // 弹窗期间暂停识别，防止画面变化或新码重复触发
        analyzer?.enabled = false
        StockAdjustDialog(
            context = this,
            record = record,
            onConfirm = { mode, amount, note ->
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
                            addHistoryEntry(updated.toAdjustHistoryEntry(mode, amount))
                        } else {
                            Toast.makeText(
                                this, getString(R.string.entry_save_failed), Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            },
            onDismiss = { analyzer?.enabled = true }
        ).show()
    }

    private fun ScanRecord.toHistoryEntry(): HistoryEntry = HistoryEntry(
        title = pm,
        detail = pc,
        meta = getString(
            R.string.history_meta,
            qty, onHand,
            timeFormat.format(Date(scannedAt))
        ),
        type = HistoryEntryType.SUCCESS
    )

    private fun ScanRecord.toAdjustHistoryEntry(
        mode: StockAdjustDialog.AdjustMode,
        amount: Int
    ): HistoryEntry {
        val changeText = when (mode) {
            StockAdjustDialog.AdjustMode.ADD ->
                "${getString(R.string.adjust_add)} +$amount"
            StockAdjustDialog.AdjustMode.REDUCE ->
                "${getString(R.string.adjust_reduce)} -$amount"
            StockAdjustDialog.AdjustMode.SET ->
                "${getString(R.string.adjust_set)} $amount"
        }
        return HistoryEntry(
            title = pm,
            detail = "$pc · $changeText",
            meta = getString(R.string.history_meta, qty, onHand, timeFormat.format(Date())),
            type = HistoryEntryType.SUCCESS
        )
    }

    private fun addHistoryEntry(entry: HistoryEntry) {
        if (historyEntries.size >= MAX_HISTORY_ENTRIES) {
            historyEntries.removeAt(historyEntries.size - 1)
        }
        historyEntries.add(0, entry)
        // 用 commit 回调确保 diff 提交完成后再滚动，否则此时列表还没有新行
        historyAdapter.submitList(historyEntries.toList()) {
            binding.historyList.scrollToPosition(0)
        }
        binding.historyEmptyHint.visibility = View.GONE
    }

    private fun shouldNotify(key: String, intervalMs: Long): Boolean = synchronized(messageGate) {
        val now = SystemClock.elapsedRealtime()
        val last = messageGate[key]
        if (last != null && now - last < intervalMs) return false
        messageGate[key] = now
        true
    }

    private companion object {
        const val TAG = "MainActivity"
        const val MAX_HISTORY_ENTRIES = 30
        const val MAX_GATE_ENTRIES = 200
        const val MAX_DETAIL_LENGTH = 80
        const val INVALID_NOTIFY_INTERVAL_MS = 3_000L
        const val DUPLICATE_HINT_DURATION_MS = 1_500L
    }
}
