package com.muz.materialtrack.data

/**
 * 一条库存变动记录：每次对某条元件的余量进行"增加 / 减少 / 指定数量"都会写入一行。
 *
 * - [delta]：实际发生的数量变化（带符号）。增加为正、减少为负、指定数量为新值与旧值的差值。
 * - [onHandAfter]：变动完成后的余量快照，方便展示与后续按组汇总。
 * - [note]：备注字段，预留用于后续按备注把多个元件分组、查看整组变更记录。
 */
data class StockChange(
    val id: Long = 0L,
    val recordId: Long = 0L,
    val delta: Int = 0,
    val onHandAfter: Int = 0,
    val createdAt: Long = 0L,
    val note: String = ""
)
