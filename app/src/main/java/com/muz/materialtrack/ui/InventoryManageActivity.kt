package com.muz.materialtrack.ui

import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.muz.materialtrack.R
import com.muz.materialtrack.data.Inventory
import com.muz.materialtrack.data.InventoryManager
import com.muz.materialtrack.data.ScanDatabase
import com.muz.materialtrack.databinding.ActivityInventoryManageBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * 库存管理页：列出所有库存（含记录数），支持切换当前库存、新增、重命名、删除。
 * 每个库存对应一个独立数据库文件，删除库存会清除其全部记录。
 */
class InventoryManageActivity : AppCompatActivity() {

    private lateinit var binding: ActivityInventoryManageBinding
    private lateinit var adapter: InventoryManageAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityInventoryManageBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val safeArea = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(safeArea.left, safeArea.top, safeArea.right, safeArea.bottom)
            insets
        }

        adapter = InventoryManageAdapter(
            onSwitch = { inv -> switchTo(inv) },
            onRename = { inv -> promptRename(inv) },
            onDelete = { inv -> confirmDelete(inv) }
        )
        binding.inventoryList.layoutManager = LinearLayoutManager(this)
        binding.inventoryList.adapter = adapter

        binding.backButton.setOnClickListener { finish() }
        binding.addButton.setOnClickListener { promptAdd() }
    }

    override fun onResume() {
        super.onResume()
        loadInventories()
    }

    /** 加载库存列表及各自记录数（记录数查询放后台线程）。 */
    private fun loadInventories() {
        val list = InventoryManager.list()
        ScanDatabase.ioExecutor.execute {
            val items = list.map { inv ->
                InventoryItem(inv, ScanDatabase.get(this, inv.id).count())
            }
            runOnUiThread {
                adapter.currentId = InventoryManager.currentId()
                adapter.submitList(items)
            }
        }
    }

    private fun switchTo(inv: Inventory) {
        if (InventoryManager.switchTo(this, inv.id)) {
            adapter.currentId = inv.id
            adapter.notifyDataSetChanged()
        }
    }

    private fun promptAdd() {
        promptName(R.string.add_inventory, null) { name ->
            if (InventoryManager.add(this, name)) {
                loadInventories()
            } else {
                Toast.makeText(this, R.string.inventory_name_duplicate, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun promptRename(inv: Inventory) {
        promptName(R.string.rename_inventory, inv.name) { name ->
            if (name == inv.name) return@promptName
            if (InventoryManager.rename(this, inv.id, name)) {
                loadInventories()
            } else {
                Toast.makeText(this, R.string.inventory_name_duplicate, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun confirmDelete(inv: Inventory) {
        if (InventoryManager.list().size <= 1) {
            Toast.makeText(this, R.string.inventory_delete_last, Toast.LENGTH_SHORT).show()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.delete)
            .setMessage(getString(R.string.inventory_delete_confirm, inv.name))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ ->
                if (InventoryManager.delete(this, inv.id)) loadInventories()
            }
            .show()
    }

    /** 弹出名称输入框，校验非空后回调。 */
    private fun promptName(title: Int, prefill: String?, onConfirm: (String) -> Unit) {
        val input = EditText(this).apply {
            hint = getString(R.string.inventory_name_hint)
            setText(prefill)
            setSelection(text?.length ?: 0)
            inputType = InputType.TYPE_CLASS_TEXT
            maxLines = 1
        }
        val pad = (16 * resources.displayMetrics.density).toInt()
        val container = FrameLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
        }
        container.addView(input)
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setView(container)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.confirm) { _, _ ->
                val name = input.text?.toString().orEmpty().trim()
                if (name.isEmpty()) {
                    Toast.makeText(this, R.string.inventory_name_empty, Toast.LENGTH_SHORT).show()
                } else {
                    onConfirm(name)
                }
            }
            .show()
    }
}
