package com.muz.materialtrack.ui

import android.content.Context
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.InputMethodManager
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.doAfterTextChanged
import com.muz.materialtrack.R
import com.muz.materialtrack.data.ScanRecord
import com.muz.materialtrack.databinding.DialogStockAdjustBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * 库存变动弹窗：展示当前元件的 pm / pc / 余量，
 * 让用户选择"增加"、"减少"或"指定数量"并输入一个非负整数，
 * 同时可以附加一条备注（留空表示不打标签）。备注会随本次变动一起写入数据库，
 * 后续可在"焊接批次"页面按备注名聚合查看整组元件用量。
 *
 * @param onDismiss 弹窗关闭后回调（无论确认还是取消），上层可用来恢复扫码等。
 */
class StockAdjustDialog(
    private val context: Context,
    private val record: ScanRecord,
    private val prefillAdjustment: Int? = null,
    private val prefillNote: String? = null,
    private val onConfirm: (mode: AdjustMode, amount: Int, note: String) -> Unit,
    private val onDismiss: () -> Unit = {}
) {
    enum class AdjustMode { ADD, REDUCE, SET }

    fun show() {
        val inflater = LayoutInflater.from(context)
        val binding = DialogStockAdjustBinding.inflate(inflater)
        // pm 作为主标题（首行大字号），pc 作为副标题
        binding.pm.text = record.pm
        binding.pc.text = record.pc
        binding.currentHand.text = context.getString(R.string.adjust_current_hand, record.onHand)
        binding.input.hint = context.getString(R.string.adjust_input_hint)
        binding.input.inputType = InputType.TYPE_CLASS_NUMBER

        // 备注持久化：优先用显式 prefillNote，否则从 SharedPreferences 读取上次备注
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val initialNote = prefillNote ?: prefs.getString(KEY_LAST_NOTE, "").orEmpty()
        binding.noteInput.setText(initialNote)
        if (initialNote.isNotEmpty()) {
            binding.noteInput.setSelection(initialNote.length)
        }
        binding.noteClearButton.visibility =
            if (initialNote.isEmpty()) View.GONE else View.VISIBLE
        binding.noteInput.doAfterTextChanged { text ->
            binding.noteClearButton.visibility =
                if (text.isNullOrEmpty()) View.GONE else View.VISIBLE
        }
        binding.noteClearButton.setOnClickListener { binding.noteInput.setText("") }

        if (prefillAdjustment != null) {
            binding.modeAdd.isChecked = true
            binding.input.setText(prefillAdjustment.toString())
        } else {
            binding.modeReduce.isChecked = true
        }

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.adjust_title)
            .setView(binding.root)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.adjust_confirm, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val raw = binding.input.text?.toString()?.trim().orEmpty()
                val amount = raw.toIntOrNull()
                val mode = when {
                    binding.modeAdd.isChecked -> AdjustMode.ADD
                    binding.modeSet.isChecked -> AdjustMode.SET
                    else -> AdjustMode.REDUCE
                }
                if (amount == null || amount < 0 || (mode != AdjustMode.SET && amount == 0)) {
                    binding.input.error = context.getString(
                        if (mode == AdjustMode.SET) R.string.adjust_invalid_set
                        else R.string.adjust_invalid
                    )
                    return@setOnClickListener
                }
                if (mode == AdjustMode.REDUCE && amount > record.onHand) {
                    binding.input.error =
                        context.getString(R.string.adjust_negative, record.onHand)
                    return@setOnClickListener
                }
                val note = binding.noteInput.text?.toString()?.trim().orEmpty()
                // 确认时把备注持久化到 SharedPreferences，下次打开自动回填
                prefs.edit().putString(KEY_LAST_NOTE, note).apply()
                onConfirm(mode, amount, note)
                dialog.dismiss()
            }
            binding.input.post {
                binding.input.requestFocus()
                val imm =
                    context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showSoftInput(binding.input, InputMethodManager.SHOW_IMPLICIT)
            }
        }

        dialog.setOnDismissListener {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(binding.input.windowToken, 0)
            onDismiss()
        }

        dialog.show()
    }

    companion object {
        private const val PREFS_NAME = "stock_adjust_prefs"
        private const val KEY_LAST_NOTE = "last_note"
    }
}
