package com.muz.materialtrack.data

import android.content.Context
import android.content.SharedPreferences
import com.muz.materialtrack.R
import org.json.JSONArray
import org.json.JSONObject

/**
 * 库存元数据管理。每个库存对应一个独立数据库文件，这里只维护库存列表与当前选中项，
 * 持久化在 SharedPreferences。所有读写都加锁，保证主线程 UI 与后台线程并发安全。
 */
object InventoryManager {

    private const val PREFS_NAME = "inventory_prefs"
    private const val KEY_INVENTORIES = "inventories"
    private const val KEY_CURRENT_ID = "current_id"
    private const val KEY_INITIALIZED = "initialized"

    private const val DEFAULT_INVENTORY_ID = 1L
    private const val OLD_DB_NAME = "material_track.db"

    private val lock = Any()
    private var loaded = false
    private val inventories = ArrayList<Inventory>()
    private var currentId: Long = 0L

    /**
     * 首次调用时完成初始化：删掉旧版单库文件，创建默认库存并选中。
     * 之后调用是幂等的空操作，可放心在各处前置调用。
     */
    fun ensureInitialized(context: Context) {
        synchronized(lock) {
            if (loaded) return
            val prefs = prefs(context)
            if (prefs.getBoolean(KEY_INITIALIZED, false)) {
                loadFromPrefs(prefs)
            } else {
                // 用户确认全新开始：删除旧版 material_track.db（含 wal/shm/journal）
                context.deleteDatabase(OLD_DB_NAME)
                inventories.clear()
                inventories.add(
                    Inventory(DEFAULT_INVENTORY_ID, context.getString(R.string.default_inventory_name))
                )
                currentId = DEFAULT_INVENTORY_ID
                persist(prefs)
                prefs.edit().putBoolean(KEY_INITIALIZED, true).apply()
            }
            loaded = true
        }
    }

    fun list(): List<Inventory> = synchronized(lock) { inventories.toList() }

    fun currentId(): Long = synchronized(lock) { currentId }

    fun current(): Inventory = synchronized(lock) {
        inventories.firstOrNull { it.id == currentId } ?: inventories.first()
    }

    fun switchTo(context: Context, id: Long): Boolean = synchronized(lock) {
        if (inventories.none { it.id == id }) return false
        currentId = id
        persist(prefs(context))
        true
    }

    /** 新增库存，名称需非空且唯一。返回 true 表示成功。 */
    fun add(context: Context, name: String): Boolean = synchronized(lock) {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || inventories.any { it.name == trimmed }) return false
        val newId = (inventories.maxOfOrNull { it.id } ?: 0L) + 1L
        inventories.add(Inventory(newId, trimmed))
        persist(prefs(context))
        true
    }

    /** 重命名库存，名称需非空且唯一。返回 true 表示成功。 */
    fun rename(context: Context, id: Long, name: String): Boolean = synchronized(lock) {
        val trimmed = name.trim()
        val idx = inventories.indexOfFirst { it.id == id }
        if (idx < 0) return false
        if (trimmed.isEmpty() || inventories.any { it.id != id && it.name == trimmed }) return false
        // 用 copy 生成新实例替换，避免原地修改导致 ListAdapter 的 DiffUtil 检测不到变化
        inventories[idx] = inventories[idx].copy(name = trimmed)
        persist(prefs(context))
        true
    }

    /**
     * 删除库存。仅剩一个时拒绝；若删除的是当前库存，自动切到第一个剩余库存。
     * 同时删除对应的数据库文件。
     */
    fun delete(context: Context, id: Long): Boolean = synchronized(lock) {
        if (inventories.size <= 1) return false
        val idx = inventories.indexOfFirst { it.id == id }
        if (idx < 0) return false
        inventories.removeAt(idx)
        ScanDatabase.deleteDatabase(context, id)
        if (currentId == id) {
            currentId = inventories.first().id
        }
        persist(prefs(context))
        true
    }

    private fun loadFromPrefs(prefs: SharedPreferences) {
        inventories.clear()
        val json = prefs.getString(KEY_INVENTORIES, null)
        if (!json.isNullOrEmpty()) {
            try {
                val arr = JSONArray(json)
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    inventories.add(Inventory(obj.getLong("id"), obj.getString("name")))
                }
            } catch (_: Exception) {
                inventories.clear()
            }
        }
        // 兜底：数据异常时至少保证有一个库存
        if (inventories.isEmpty()) {
            inventories.add(Inventory(DEFAULT_INVENTORY_ID, "库存1"))
            currentId = DEFAULT_INVENTORY_ID
            persist(prefs)
            return
        }
        currentId = prefs.getLong(KEY_CURRENT_ID, 0L)
        if (inventories.none { it.id == currentId }) {
            currentId = inventories.first().id
            persist(prefs)
        }
    }

    private fun persist(prefs: SharedPreferences) {
        val arr = JSONArray()
        for (inv in inventories) {
            arr.put(JSONObject().put("id", inv.id).put("name", inv.name))
        }
        prefs.edit()
            .putString(KEY_INVENTORIES, arr.toString())
            .putLong(KEY_CURRENT_ID, currentId)
            .apply()
    }

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
