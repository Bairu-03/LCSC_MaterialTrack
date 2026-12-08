package com.muz.materialtrack.data

/**
 * 一个库存：对应一个独立的数据库文件（见 [ScanDatabase]），名称可由用户修改。
 */
data class Inventory(
    val id: Long,
    val name: String
)
