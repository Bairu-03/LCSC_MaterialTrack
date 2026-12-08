package com.muz.materialtrack.ui

import android.content.Context
import android.text.InputType
import android.view.LayoutInflater
import android.view.inputmethod.InputMethodManager
import androidx.appcompat.app.AlertDialog
import com.muz.materialtrack.R
import com.muz.materialtrack.data.ScanRecord
import com.muz.materialtrack.databinding.DialogStockAdjustBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * 库存变动弹窗：展示当前元件的 pm / pc / 余量，
 * 让用户选择"增加"或"减少"并输入一个正整数。
 *
 * @param onDismiss 弹窗关闭后回调（无论确认还是取消），上层可用来恢复扫码等。
 */
class StockAdjustDialog(
    private val context: Context,
    private val record: ScanRecord,
    private val prefillAdjustment: Int? = null,
    private val onConfirm: (delta: Int) -> Unit,
    private val onDismiss: () -> Unit = {}
) {
    fun show() {
        val inflater = LayoutInflater.from(context)
        val binding = DialogStockAdjustBinding.inflate(inflater)
        // pm 作为主标题（首行大字号），pc 作为副标题
        binding.pm.text = record.pm
        binding.pc.text = record.pc
        binding.currentHand.text = context.getString(R.string.adjust_current_hand, record.onHand)
        binding.input.hint = context.getString(R.string.adjust_input_hint)
        binding.input.inputType = InputType.TYPE_CLASS_NUMBER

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
                if (amount == null || amount <= 0) {
                    binding.input.error = context.getString(R.string.adjust_invalid)
                    return@setOnClickListener
                }
                if (binding.modeReduce.isChecked && amount > record.onHand) {
                    binding.input.error =
                        context.getString(R.string.adjust_negative, record.onHand)
                    return@setOnClickListener
                }
                val delta = if (binding.modeAdd.isChecked) amount else -amount
                onConfirm(delta)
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
}
