package com.muz.materialtrack.data

import android.content.Context
import android.database.Cursor
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 扫码记录本地库。按 pdi 区分不同元件：同一 pdi 只允许入库一条（永久去重）。
 * 所有耗时操作都应放到 [ioExecutor] 上执行。
 *
 * 表结构变更（历史版本）：
 *   v1 ：mc/cc/hp 列 + on_hand 缺失
 *   v2 ：删除 mc/cc/hp 列，新增 on_hand 列，新记录的 on_hand == qty
 *   v3 ：去重键由 raw 改为 pdi（pdi 唯一，raw 仅保存原文不再唯一）
 *   v4 ：新增 stock_changes 表，记录每次库存变动的数量、时间与备注（备注字段预留）
 */
class ScanDatabase private constructor(context: Context, dbName: String) :
    SQLiteOpenHelper(context.applicationContext, dbName, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(CREATE_TABLE_V3)
        db.execSQL("CREATE INDEX idx_${TABLE_NAME}_scanned_at ON $TABLE_NAME (scanned_at DESC)")
        db.execSQL(CREATE_TABLE_STOCK_CHANGES)
        db.execSQL("CREATE INDEX idx_${STOCK_CHANGES_TABLE}_record_id ON $STOCK_CHANGES_TABLE (record_id, created_at DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.beginTransaction()
        try {
            if (oldVersion < 2) {
                // v1 -> v2：删 mc/cc/hp，加 on_hand，按 qty 回填
                db.execSQL("ALTER TABLE $TABLE_NAME RENAME TO ${TABLE_NAME}_old")
                db.execSQL(CREATE_TABLE_V2)
                db.rawQuery(
                    "SELECT _id, \"on\", pc, pm, qty, pdi, raw, scanned_at FROM ${TABLE_NAME}_old",
                    null
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        db.execSQL(
                            "INSERT INTO $TABLE_NAME " +
                                "(_id, \"on\", pc, pm, qty, pdi, raw, scanned_at, on_hand) " +
                                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                            arrayOf<Any?>(
                                cursor.getLong(0),
                                cursor.getString(1).orEmpty(),
                                cursor.getString(2).orEmpty(),
                                cursor.getString(3).orEmpty(),
                                cursor.getInt(4),
                                cursor.getString(5).orEmpty(),
                                cursor.getString(6).orEmpty(),
                                cursor.getLong(7),
                                cursor.getInt(4) // on_hand 初始 = qty
                            )
                        )
                    }
                }
                db.execSQL("DROP TABLE IF EXISTS ${TABLE_NAME}_old")
            }
            if (oldVersion < 3) {
                // v2 -> v3：去重键由 raw 改为 pdi。旧数据里同名 pdi 只保留最新一条。
                val tmp = "${TABLE_NAME}_tmp_v3"
                db.execSQL("ALTER TABLE $TABLE_NAME RENAME TO $tmp")
                db.execSQL(CREATE_TABLE_V3)
                db.execSQL(
                    "INSERT OR IGNORE INTO $TABLE_NAME " +
                        "(_id, \"on\", pc, pm, qty, pdi, raw, scanned_at, on_hand) " +
                        "SELECT _id, \"on\", pc, pm, qty, pdi, raw, scanned_at, on_hand " +
                        "FROM $tmp ORDER BY scanned_at DESC, _id DESC"
                )
                db.execSQL("DROP TABLE IF EXISTS $tmp")
            }
            if (oldVersion < 4) {
                // v3 -> v4：新增 stock_changes 表，记录每次库存变动
                db.execSQL(CREATE_TABLE_STOCK_CHANGES)
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_${STOCK_CHANGES_TABLE}_record_id " +
                        "ON $STOCK_CHANGES_TABLE (record_id, created_at DESC)"
                )
            }
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS idx_${TABLE_NAME}_scanned_at " +
                    "ON $TABLE_NAME (scanned_at DESC)"
            )
            db.setTransactionSuccessful()
        } catch (_: Exception) {
            // 迁移失败时不要留下半成品
            db.execSQL("DROP TABLE IF EXISTS $TABLE_NAME")
        } finally {
            db.endTransaction()
        }
    }

    /**
     * @return true 表示新记录已入库（on_hand == qty），false 表示该 pdi 已存在过。
     */
    fun insertIfAbsent(record: ScanRecord): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val exists = DatabaseUtils.queryNumEntries(
                db, TABLE_NAME, "pdi = ?", arrayOf(record.pdi)
            ) > 0
            if (exists) return false
            db.execSQL(
                "INSERT INTO $TABLE_NAME " +
                    "(\"on\", pc, pm, qty, pdi, raw, scanned_at, on_hand) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                arrayOf<Any?>(
                    record.on, record.pc, record.pm, record.qty.toLong(),
                    record.pdi, record.raw, record.scannedAt, record.onHand.toLong()
                )
            )
            db.setTransactionSuccessful()
            return true
        } finally {
            db.endTransaction()
        }
    }

    /** 按 pdi 查找已有记录（库存变动模式用）。 */
    fun findByPdi(pdi: String): ScanRecord? {
        readableDatabase.rawQuery(
            "SELECT * FROM $TABLE_NAME WHERE pdi = ? LIMIT 1",
            arrayOf(pdi)
        ).use { cursor ->
            if (cursor.moveToNext()) return cursorToRecord(cursor)
        }
        return null
    }

    /** 调整一条记录的余量。delta 可正可负，结果会被截断到 0。 */
    fun adjustOnHand(id: Long, delta: Int): ScanRecord? {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val current = db.rawQuery(
                "SELECT on_hand FROM $TABLE_NAME WHERE _id = ?",
                arrayOf(id.toString())
            ).use { cursor ->
                if (cursor.moveToNext()) cursor.getInt(0) else return null
            }
            val newHand = (current + delta).coerceAtLeast(0)
            val actualDelta = newHand - current
            db.execSQL(
                "UPDATE $TABLE_NAME SET on_hand = ? WHERE _id = ?",
                arrayOf<Any?>(newHand.toLong(), id)
            )
            if (actualDelta != 0) {
                insertStockChange(db, id, actualDelta, newHand, "")
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return get(id)
    }

    /** 直接把一条记录的余量设置为指定值，负数截断到 0。 */
    fun setOnHand(id: Long, value: Int): ScanRecord? {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val current = db.rawQuery(
                "SELECT on_hand FROM $TABLE_NAME WHERE _id = ?",
                arrayOf(id.toString())
            ).use { cursor ->
                if (cursor.moveToNext()) cursor.getInt(0) else return null
            }
            val newValue = value.coerceAtLeast(0)
            val actualDelta = newValue - current
            db.execSQL(
                "UPDATE $TABLE_NAME SET on_hand = ? WHERE _id = ?",
                arrayOf<Any?>(newValue.toLong(), id)
            )
            if (actualDelta != 0) {
                insertStockChange(db, id, actualDelta, newValue, "")
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return get(id)
    }

    /** 插入一条库存变动记录（内部使用，调用方需保证在事务内）。 */
    private fun insertStockChange(
        db: SQLiteDatabase,
        recordId: Long,
        delta: Int,
        onHandAfter: Int,
        note: String
    ) {
        db.execSQL(
            "INSERT INTO $STOCK_CHANGES_TABLE (record_id, delta, on_hand_after, created_at, note) " +
                "VALUES (?, ?, ?, ?, ?)",
            arrayOf<Any?>(recordId, delta.toLong(), onHandAfter.toLong(), System.currentTimeMillis(), note)
        )
    }

    /** 查询某条元件的库存变动记录（按时间倒序，最新在前）。 */
    fun getStockChanges(recordId: Long): List<StockChange> {
        val list = ArrayList<StockChange>()
        readableDatabase.rawQuery(
            "SELECT * FROM $STOCK_CHANGES_TABLE WHERE record_id = ? ORDER BY created_at DESC, _id DESC",
            arrayOf(recordId.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(
                    StockChange(
                        id = cursor.getLong(cursor.getColumnIndexOrThrow("_id")),
                        recordId = cursor.getLong(cursor.getColumnIndexOrThrow("record_id")),
                        delta = cursor.getInt(cursor.getColumnIndexOrThrow("delta")),
                        onHandAfter = cursor.getInt(cursor.getColumnIndexOrThrow("on_hand_after")),
                        createdAt = cursor.getLong(cursor.getColumnIndexOrThrow("created_at")),
                        note = cursor.getString(cursor.getColumnIndexOrThrow("note")).orEmpty()
                    )
                )
            }
        }
        return list
    }

    /** 更新一条记录的元件信息（on / pc / pm / qty），pdi 与余量保持不变。 */
    fun updateFields(id: Long, on: String, pc: String, pm: String, qty: Int): ScanRecord? {
        writableDatabase.execSQL(
            "UPDATE $TABLE_NAME SET \"on\" = ?, pc = ?, pm = ?, qty = ? WHERE _id = ?",
            arrayOf<Any?>(on, pc, pm, qty.toLong(), id)
        )
        return get(id)
    }

    fun get(id: Long): ScanRecord? {
        readableDatabase.rawQuery(
            "SELECT * FROM $TABLE_NAME WHERE _id = ?",
            arrayOf(id.toString())
        ).use { cursor ->
            if (cursor.moveToNext()) return cursorToRecord(cursor)
        }
        return null
    }

    fun getAll(): List<ScanRecord> {
        val records = ArrayList<ScanRecord>()
        readableDatabase.rawQuery(
            "SELECT * FROM $TABLE_NAME ORDER BY scanned_at DESC, _id DESC",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) records.add(cursorToRecord(cursor))
        }
        return records
    }

    /**
     * 按关键字搜索：pm 模糊匹配，pc / pdi 精确匹配（忽略大小写）。
     */
    fun search(query: String): List<ScanRecord> {
        val escaped = query
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_")
        val records = ArrayList<ScanRecord>()
        readableDatabase.rawQuery(
            "SELECT * FROM $TABLE_NAME " +
                "WHERE pm LIKE ? ESCAPE '\\' " +
                "OR pc = ? COLLATE NOCASE " +
                "OR pdi = ? COLLATE NOCASE " +
                "ORDER BY scanned_at DESC, _id DESC",
            arrayOf("%$escaped%", query, query)
        ).use { cursor ->
            while (cursor.moveToNext()) records.add(cursorToRecord(cursor))
        }
        return records
    }

    fun delete(id: Long): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val deleted = db.delete(TABLE_NAME, "_id = ?", arrayOf(id.toString())) > 0
            if (deleted) {
                db.delete(STOCK_CHANGES_TABLE, "record_id = ?", arrayOf(id.toString()))
            }
            db.setTransactionSuccessful()
            return deleted
        } finally {
            db.endTransaction()
        }
    }

    /** 批量删除，返回实际删除的条数。 */
    fun delete(ids: Collection<Long>): Int {
        if (ids.isEmpty()) return 0
        val db = writableDatabase
        val placeholders = ids.joinToString(",") { "?" }
        val args = ids.map { it.toString() }.toTypedArray()
        db.beginTransaction()
        try {
            val deleted = db.delete(TABLE_NAME, "_id IN ($placeholders)", args)
            if (deleted > 0) {
                db.delete(STOCK_CHANGES_TABLE, "record_id IN ($placeholders)", args)
            }
            db.setTransactionSuccessful()
            return deleted
        } finally {
            db.endTransaction()
        }
    }

    /** 删除所有余量为 0 的记录，返回实际删除的条数。 */
    fun deleteEmptyOnHand(): Int {
        val db = writableDatabase
        db.beginTransaction()
        try {
            // 先取被删记录的 id，用于级联清理 stock_changes
            val ids = ArrayList<Long>()
            db.rawQuery(
                "SELECT _id FROM $TABLE_NAME WHERE on_hand <= 0", null
            ).use { cursor ->
                while (cursor.moveToNext()) ids.add(cursor.getLong(0))
            }
            val deleted = db.delete(TABLE_NAME, "on_hand <= 0", null)
            if (deleted > 0) {
                val placeholders = ids.joinToString(",") { "?" }
                db.delete(STOCK_CHANGES_TABLE, "record_id IN ($placeholders)", ids.map { it.toString() }.toTypedArray())
            }
            db.setTransactionSuccessful()
            return deleted
        } finally {
            db.endTransaction()
        }
    }

    /** 当前库存的记录总数。 */
    fun count(): Int =
        DatabaseUtils.queryNumEntries(readableDatabase, TABLE_NAME).toInt()

    /**
     * 为手动录入生成一个以 M 开头、当前库中未被占用的 PDI。
     * 取所有 M 开头 PDI 的数字后缀最大值 +1，从 M1 开始累加；
     * 若极端情况下候选已被占用，则继续向后寻找第一个空闲值。
     */
    fun generateManualPdi(): String {
        val used = HashSet<String>()
        readableDatabase.rawQuery(
            "SELECT pdi FROM $TABLE_NAME WHERE pdi LIKE 'M%'",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                cursor.getString(0)?.let { used.add(it) }
            }
        }
        var max = 0
        for (pdi in used) {
            val suffix = pdi.removePrefix("M")
            suffix.toIntOrNull()?.let { if (it > max) max = it }
        }
        var candidate = max + 1
        while (used.contains("M$candidate")) candidate++
        return "M$candidate"
    }

    private fun cursorToRecord(cursor: Cursor): ScanRecord = ScanRecord(
        id = cursor.getLong(cursor.getColumnIndexOrThrow("_id")),
        on = cursor.getString(cursor.getColumnIndexOrThrow("on")).orEmpty(),
        pc = cursor.getString(cursor.getColumnIndexOrThrow("pc")).orEmpty(),
        pm = cursor.getString(cursor.getColumnIndexOrThrow("pm")).orEmpty(),
        qty = cursor.getInt(cursor.getColumnIndexOrThrow("qty")),
        pdi = cursor.getString(cursor.getColumnIndexOrThrow("pdi")).orEmpty(),
        raw = cursor.getString(cursor.getColumnIndexOrThrow("raw")).orEmpty(),
        scannedAt = cursor.getLong(cursor.getColumnIndexOrThrow("scanned_at")),
        onHand = cursor.getInt(cursor.getColumnIndexOrThrow("on_hand"))
    )

    companion object {
        private const val DB_VERSION = 4
        private const val DB_NAME_PREFIX = "inventory_"
        private const val TABLE_NAME = "scan_records"
        private const val STOCK_CHANGES_TABLE = "stock_changes"

        private val CREATE_TABLE_V2 = """
            CREATE TABLE $TABLE_NAME (
                _id INTEGER PRIMARY KEY AUTOINCREMENT,
                "on" TEXT NOT NULL DEFAULT '',
                pc TEXT NOT NULL,
                pm TEXT NOT NULL,
                qty INTEGER NOT NULL,
                pdi TEXT NOT NULL DEFAULT '',
                raw TEXT NOT NULL UNIQUE,
                scanned_at INTEGER NOT NULL,
                on_hand INTEGER NOT NULL
            )
        """.trimIndent()

        // v3 起按 pdi 去重：pdi 唯一，raw 仅保存原始二维码文本不再唯一。
        private val CREATE_TABLE_V3 = """
            CREATE TABLE $TABLE_NAME (
                _id INTEGER PRIMARY KEY AUTOINCREMENT,
                "on" TEXT NOT NULL DEFAULT '',
                pc TEXT NOT NULL,
                pm TEXT NOT NULL,
                qty INTEGER NOT NULL,
                pdi TEXT NOT NULL UNIQUE,
                raw TEXT NOT NULL,
                scanned_at INTEGER NOT NULL,
                on_hand INTEGER NOT NULL
            )
        """.trimIndent()

        // v4 起新增 stock_changes 表，记录每次库存变动的数量、时间与备注。
        // note 字段预留：后续用于按备注分组查看整组元件变更记录。
        private val CREATE_TABLE_STOCK_CHANGES = """
            CREATE TABLE $STOCK_CHANGES_TABLE (
                _id INTEGER PRIMARY KEY AUTOINCREMENT,
                record_id INTEGER NOT NULL,
                delta INTEGER NOT NULL,
                on_hand_after INTEGER NOT NULL,
                created_at INTEGER NOT NULL,
                note TEXT NOT NULL DEFAULT ''
            )
        """.trimIndent()

        private val instances = HashMap<Long, ScanDatabase>()

        val ioExecutor: ExecutorService = Executors.newSingleThreadExecutor()

        /** 获取指定库存对应的数据库（懒加载并缓存）。 */
        fun get(context: Context, inventoryId: Long): ScanDatabase =
            synchronized(instances) {
                instances.getOrPut(inventoryId) {
                    ScanDatabase(context, dbNameFor(inventoryId))
                }
            }

        /** 当前选中库存对应的数据库。 */
        fun current(context: Context): ScanDatabase {
            InventoryManager.ensureInitialized(context)
            return get(context, InventoryManager.currentId())
        }

        /** 关闭并删除指定库存的数据库文件（含 wal/shm/journal）。 */
        fun deleteDatabase(context: Context, inventoryId: Long) {
            synchronized(instances) {
                instances.remove(inventoryId)?.close()
            }
            context.deleteDatabase(dbNameFor(inventoryId))
        }

        private fun dbNameFor(inventoryId: Long): String = "$DB_NAME_PREFIX$inventoryId.db"
    }
}
