package com.muz.materialtrack.data

/**
 * 库存元件排序规则：
 * 1. 电阻（mΩ → Ω → kΩ → MΩ → GΩ）
 * 2. 电容（pF → nF → uF → mF → F）
 * 3. 电感（nH → uH → mH → H）
 * 4. 其他元件：按元件名首字符 A-Z 排序，数字/中文/符号开头的排在字母之后
 *
 * 前三类内部：先按单位顺序，再按数值升序（同单位同数值时保持原有顺序）。
 * 单位从元件名开头识别，例如 "3.3kΩ 0603 ±1%"、"50mΩ 2512 3W"、"1uF 0603 ±10% 50V"。
 * 识别不到单位的元件（如 "AMS1117 3.3"）归入"其他"。
 */
object ComponentSorter {

    private const val CATEGORY_RESISTOR = 0
    private const val CATEGORY_CAPACITOR = 1
    private const val CATEGORY_INDUCTOR = 2
    private const val CATEGORY_OTHER = 3

    /** 单位 -> (类别, 单位顺序) */
    private val UNIT_ORDERS: Map<String, Pair<Int, Int>> =
        mutableMapOf<String, Pair<Int, Int>>().apply {
            listOf("mΩ", "Ω", "kΩ", "MΩ", "GΩ").forEachIndexed { index, unit ->
                put(unit, CATEGORY_RESISTOR to index)
            }
            listOf("pF", "nF", "uF", "mF", "F").forEachIndexed { index, unit ->
                put(unit, CATEGORY_CAPACITOR to index)
            }
            listOf("nH", "uH", "mH", "H").forEachIndexed { index, unit ->
                put(unit, CATEGORY_INDUCTOR to index)
            }
        }

    /** 元件名开头的"数值 + 单位"（单位区分大小写，多字符单位排在单字符之前） */
    private val VALUE_UNIT = Regex(
        "^\\s*([0-9]+(?:\\.[0-9]+)?)\\s*(mΩ|kΩ|MΩ|GΩ|Ω|pF|nF|uF|mF|F|nH|uH|mH|H)"
    )

    /** 返回按规则排序后的新列表（不修改入参）。 */
    fun sort(records: List<ScanRecord>): List<ScanRecord> =
        records
            .map { parseKey(it.pm) to it }
            .sortedWith(Comparator { a, b -> compareKeys(a.first, b.first) })
            .map { it.second }

    private class SortKey(
        val category: Int,
        val unitOrder: Int,
        val value: Double,
        val letterRank: Int,
        val leadingLetter: Char,
        val nameLower: String,
        val name: String
    )

    private fun parseKey(pm: String): SortKey {
        // µ(U+00B5) / μ(U+03BC) 统一成 u，便于识别 uF / uH
        val normalized = pm.trim().replace('\u00B5', 'u').replace('\u03BC', 'u')
        val match = VALUE_UNIT.find(normalized)
        val unitInfo = match?.groupValues?.get(2)?.let { UNIT_ORDERS[it] }
        if (match != null && unitInfo != null) {
            val value = match.groupValues[1].toDoubleOrNull() ?: 0.0
            return SortKey(
                category = unitInfo.first,
                unitOrder = unitInfo.second,
                value = value,
                letterRank = 0,
                leadingLetter = ' ',
                nameLower = normalized,
                name = pm.trim()
            )
        }
        val name = pm.trim()
        val first = name.firstOrNull() ?: ' '
        val isAsciiLetter = first in 'A'..'Z' || first in 'a'..'z'
        return SortKey(
            category = CATEGORY_OTHER,
            unitOrder = 0,
            value = 0.0,
            letterRank = if (isAsciiLetter) 0 else 1,
            leadingLetter = first.uppercaseChar(),
            nameLower = name.lowercase(),
            name = name
        )
    }

    private fun compareKeys(a: SortKey, b: SortKey): Int {
        if (a.category != b.category) return a.category.compareTo(b.category)
        if (a.category != CATEGORY_OTHER) {
            if (a.unitOrder != b.unitOrder) return a.unitOrder.compareTo(b.unitOrder)
            return a.value.compareTo(b.value)
        }
        // 其他元件：字母开头优先，再按首字母、名称排序
        if (a.letterRank != b.letterRank) return a.letterRank.compareTo(b.letterRank)
        if (a.letterRank == 0 && a.leadingLetter != b.leadingLetter) {
            return a.leadingLetter.compareTo(b.leadingLetter)
        }
        val byLower = a.nameLower.compareTo(b.nameLower)
        if (byLower != 0) return byLower
        return a.name.compareTo(b.name)
    }
}
