package com.muz.materialtrack.data

import java.io.OutputStream

/**
 * 导出接口预留：后续用 CSV / XLSX 实现，当前不接入界面流程。
 * 实现方可通过 [ScanDatabase.getAll] 拿到全部记录。
 */
interface ScanExporter {
    fun export(records: List<ScanRecord>, output: OutputStream)
}
