package com.muz.materialtrack.data

/**
 * 一条包装二维码的识别记录。字段名保留二维码中的原标题，
 * 仅 on / pc / pm / qty / pdi 这五个原始字段；
 * on_hand（余量）是本地维护的库存值，首次扫描时等于 qty。
 */
data class ScanRecord(
    val id: Long = 0L,
    val on: String = "",
    val pc: String = "",
    val pm: String = "",
    val qty: Int = 0,
    val pdi: String = "",
    val raw: String = "",
    val scannedAt: Long = 0L,
    val onHand: Int = 0
) {
    /** 返回一个新实例，余量调整 [delta]（可正可负）。 */
    fun withOnHandDelta(delta: Int): ScanRecord = copy(onHand = (onHand + delta).coerceAtLeast(0))
}
