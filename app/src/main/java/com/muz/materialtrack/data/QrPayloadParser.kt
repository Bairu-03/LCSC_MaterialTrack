package com.muz.materialtrack.data

/**
 * 解析物料小包上的二维码，内容形如：
 * {on:SOxxxxxxxxxxx,pc:Cxxxxxxx,pm:XXXXXXXX,qty:xx,mc:xx,cc:xx,pdi:xxxxxxx,hp:xx}
 *
 * 旧的 mc/cc/hp 字段直接被丢弃；pdi 是元件的唯一标识，作为入库去重键。
 * 有效判定：以 { 开头、} 结尾，按逗号分隔 key:value，且必须包含
 * pc、pm、qty（qty 为正整数）、pdi（非空）。首次扫描时 on_hand 自动等于 qty。
 */
object QrPayloadParser {

    fun parse(raw: String, scannedAt: Long = System.currentTimeMillis()): ScanRecord? {
        val text = raw.trim()
        if (text.length < 2 || !text.startsWith('{') || !text.endsWith('}')) return null

        val fields = HashMap<String, String>()
        for (part in text.substring(1, text.length - 1).split(',')) {
            if (part.isBlank()) continue
            val separator = part.indexOf(':')
            if (separator <= 0) return null
            val key = part.substring(0, separator).trim().lowercase()
            if (key.isEmpty()) return null
            fields[key] = part.substring(separator + 1).trim()
        }

        val pc = fields["pc"].orEmpty()
        val pm = fields["pm"].orEmpty()
        val pdi = fields["pdi"].orEmpty()
        val qty = fields["qty"]?.toIntOrNull()
        if (pc.isEmpty() || pm.isEmpty() || pdi.isEmpty() || qty == null || qty <= 0) return null

        return ScanRecord(
            on = fields["on"].orEmpty(),
            pc = pc,
            pm = pm,
            qty = qty,
            pdi = pdi,
            raw = text,
            scannedAt = scannedAt,
            onHand = qty
        )
    }
}
