package com.muz.materialtrack.data

import android.content.Context
import android.util.Log
import java.io.IOException
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale

/**
 * 局域网共享：在手机上启动一个只读 HTTP 服务，PC 浏览器打开手机 IP 即可查看/下载扫码记录。
 * 服务只在应用进程存活期间运行，端口从 8080 开始依次尝试。
 */
object ScanHttpServer {

    /** 服务地址，null 表示未启动（例如没有连接 Wi-Fi）。 */
    @Volatile
    var url: String? = null
        private set

    /** 访问令牌，null 表示服务未启动。HTTP Basic Auth 的密码字段。 */
    @Volatile
    var token: String? = null
        private set

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var appContext: Context? = null

    private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())

    // 下载文件名用的时间戳：yyMMddHHmmss（例如 records_261208143022.csv）
    private val fileStampFormat = SimpleDateFormat("yyMMddHHmmss", Locale.getDefault())

    fun start(context: Context) {
        if (serverSocket != null) return
        val ip = localIpv4Address()
        if (ip == null) {
            Log.w(TAG, "没有可用的局域网地址，跳过 HTTP 服务")
            return
        }
        val socket = openServerSocket()
        if (socket == null) {
            Log.e(TAG, "没有可用端口，HTTP 服务启动失败")
            return
        }
        appContext = context.applicationContext
        serverSocket = socket
        url = "http://$ip:${socket.localPort}"
        token = generateToken()
        Thread({ acceptLoop(socket) }, "ScanHttpServer").apply {
            isDaemon = true
            start()
        }
        Log.i(TAG, "HTTP 服务已启动：$url  token=${token}")
    }

    fun stop() {
        serverSocket?.let { runCatching { it.close() } }
        serverSocket = null
        appContext = null
        url = null
        token = null
    }

    /** 生成 6 字符十六进制令牌（24 bit），作为浏览器弹窗的密码。 */
    private fun generateToken(): String {
        val bytes = ByteArray(3)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (!socket.isClosed) {
            val client = try {
                socket.accept()
            } catch (e: IOException) {
                break
            }
            try {
                client.use { handleClient(it) }
            } catch (e: Exception) {
                Log.w(TAG, "处理请求失败", e)
            }
        }
    }

    private fun handleClient(client: java.net.Socket) {
        client.soTimeout = 5_000
        val reader = client.getInputStream().bufferedReader(StandardCharsets.UTF_8)
        val requestLine = reader.readLine() ?: return
        val path = requestLine.split(' ').getOrNull(1)?.substringBefore('?') ?: "/"
        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
            val idx = line.indexOf(':')
            if (idx > 0) {
                headers[line.substring(0, idx).trim().lowercase()] =
                    line.substring(idx + 1).trim()
            }
        }
        val output = client.getOutputStream()

        // HTTP Basic Auth 校验：浏览器原生弹窗，令牌作为密码
        if (!isAuthorized(headers["authorization"])) {
            writeResponse(
                output, "401 Unauthorized", "text/plain; charset=utf-8",
                "未授权".toByteArray(StandardCharsets.UTF_8),
                "WWW-Authenticate: Basic realm=\"MaterialTrack\"\r\n"
            )
            return
        }

        val context = appContext ?: return

        when (path) {
            "/" -> {
                val records = loadSortedRecords(context)
                writeResponse(
                    output, "200 OK", "text/html; charset=utf-8",
                    buildHtml(records).toByteArray(StandardCharsets.UTF_8)
                )
            }

            "/records.csv" -> {
                val records = loadSortedRecords(context)
                writeResponse(
                    output, "200 OK", "text/csv; charset=utf-8",
                    buildCsv(records).toByteArray(StandardCharsets.UTF_8),
                    attachmentHeader("csv")
                )
            }

            "/records.json" -> {
                val records = loadSortedRecords(context)
                writeResponse(
                    output, "200 OK", "application/json; charset=utf-8",
                    buildJson(records).toByteArray(StandardCharsets.UTF_8),
                    attachmentHeader("json")
                )
            }

            "/favicon.ico" -> writeResponse(output, "204 No Content", "text/plain", ByteArray(0))

            else -> writeResponse(
                output, "404 Not Found", "text/plain; charset=utf-8",
                "页面不存在".toByteArray(StandardCharsets.UTF_8)
            )
        }
    }

    /**
     * 校验 HTTP Basic Auth。只检查密码部分是否匹配当前 token；
     * 用户名随便填（浏览器弹窗里留空或填任意值都可以）。
     */
    private fun isAuthorized(authHeader: String?): Boolean {
        val expected = token ?: return false
        if (authHeader == null) return false
        val parts = authHeader.split(' ', limit = 2)
        if (parts.size != 2 || !parts[0].equals("Basic", ignoreCase = true)) return false
        val decoded = try {
            String(Base64.getDecoder().decode(parts[1]), StandardCharsets.UTF_8)
        } catch (e: Exception) {
            return false
        }
        val password = decoded.substringAfter(':', missingDelimiterValue = "")
        return password == expected
    }

    private fun writeResponse(
        output: OutputStream,
        status: String,
        contentType: String,
        body: ByteArray,
        extraHeaders: String = ""
    ) {
        val header = buildString {
            append("HTTP/1.1 ").append(status).append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Content-Length: ").append(body.size).append("\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n")
            append(extraHeaders)
            append("\r\n")
        }
        output.write(header.toByteArray(StandardCharsets.US_ASCII))
        output.write(body)
        output.flush()
    }

    /** 生成带时间戳的下载响应头，例如：records_261208143022.csv */
    private fun attachmentHeader(ext: String): String {
        val stamp = fileStampFormat.format(Date())
        return "Content-Disposition: attachment; filename=\"records_$stamp.$ext\"\r\n"
    }

    /**
     * 读取全部记录并按库存页相同的元件规则排序（电阻 → 电容 → 电感 → 其他）。
     * 页面、CSV、JSON 三个出口共用同一顺序。
     */
    private fun loadSortedRecords(context: Context): List<ScanRecord> =
        ComponentSorter.sort(ScanDatabase.current(context).getAll())

    private fun buildHtml(records: List<ScanRecord>): String {
        val sb = StringBuilder(4096)
        sb.append("<!DOCTYPE html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">")
        sb.append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
        sb.append("<title>元件库存记录</title>")
        sb.append("<style>")
        sb.append("body{font-family:-apple-system,'Segoe UI',sans-serif;margin:24px;color:#202124}")
        sb.append("h1{font-size:20px;margin:0 0 8px}")
        sb.append(".meta{color:#5f6368;font-size:13px;margin:0 0 16px}")
        sb.append("table{border-collapse:collapse;width:100%;font-size:13px}")
        sb.append("th,td{border-bottom:1px solid #e0e0e0;padding:6px 10px;text-align:left;white-space:nowrap}")
        sb.append("th{background:#f5f5f5}")
        sb.append("tr:hover td{background:#fafafa}")
        sb.append("a{color:#1a73e8;text-decoration:none;margin-right:12px}")
        sb.append("a.refresh-toggle{cursor:pointer}")
        sb.append("</style>")
        sb.append("<script>")
        sb.append("(function(){")
        sb.append("var k='autoRefresh',on=localStorage.getItem(k)==='1';")
        sb.append("var timer=null;")
        sb.append("function apply(){")
        sb.append("var el=document.getElementById('refreshState');")
        sb.append("var a=document.getElementById('refreshToggle');")
        sb.append("if(on){if(timer)clearInterval(timer);timer=setInterval(function(){location.reload()},5000);el.textContent='每5秒自动刷新';a.textContent='关闭';}")
        sb.append("else{if(timer){clearInterval(timer);timer=null;}el.textContent='已停止自动刷新';a.textContent='开启';}")
        sb.append("}")
        sb.append("document.addEventListener('DOMContentLoaded',function(){")
        sb.append("document.getElementById('refreshToggle').addEventListener('click',function(){on=!on;localStorage.setItem(k,on?'1':'0');apply();});")
        sb.append("apply();});})();")
        sb.append("</script>")
        sb.append("</head><body>")
        sb.append("<h1>元件库存记录</h1>")
        sb.append("<p class=\"meta\">共 ").append(records.size).append(" 条 · 更新于 ")
            .append(dateFormat.format(Date())).append(" · <span id=\"refreshState\">加载中…</span>")
        sb.append(" · <a class=\"refresh-toggle\" id=\"refreshToggle\" href=\"javascript:;\">切换</a></p>")
        sb.append("<p><a href=\"/records.csv\">下载 CSV</a><a href=\"/records.json\">下载 JSON</a></p>")
        if (records.isEmpty()) {
            sb.append("<p class=\"meta\">还没有已保存的记录</p>")
        } else {
            sb.append("<table><thead><tr>")
            for (header in HTML_COLUMNS) sb.append("<th>").append(header).append("</th>")
            sb.append("</tr></thead><tbody>")
            for (record in records) {
                sb.append("<tr>")
                val values = recordValues(record)
                for ((i, value) in values.withIndex()) {
                    sb.append("<td>")
                    if (i == 1 && value.isNotBlank()) {
                        val encoded = URLEncoder.encode(value, StandardCharsets.UTF_8.name())
                        sb.append("<a href=\"https://so.szlcsc.com/global.html?k=")
                            .append(encoded).append("\" target=\"_blank\">")
                            .append(escapeHtml(value)).append("</a>")
                    } else {
                        sb.append(escapeHtml(value))
                    }
                    sb.append("</td>")
                }
                sb.append("</tr>")
            }
            sb.append("</tbody></table>")
        }
        sb.append("</body></html>")
        return sb.toString()
    }

    private fun buildCsv(records: List<ScanRecord>): String {
        val sb = StringBuilder("\uFEFF")
        sb.append("on,pc,pm,qty,pdi,on_hand,scanned_at\r\n")
        for (record in records) {
            sb.append(recordValues(record).joinToString(",") { csvField(it) }).append("\r\n")
        }
        return sb.toString()
    }

    private fun buildJson(records: List<ScanRecord>): String = buildString {
        append('[')
        records.forEachIndexed { index, r ->
            if (index > 0) append(',')
            append('{')
            append("\"on\":").append(jsonField(r.on)).append(',')
            append("\"pc\":").append(jsonField(r.pc)).append(',')
            append("\"pm\":").append(jsonField(r.pm)).append(',')
            append("\"qty\":").append(r.qty).append(',')
            append("\"pdi\":").append(jsonField(r.pdi)).append(',')
            append("\"on_hand\":").append(r.onHand).append(',')
            append("\"scanned_at\":").append(r.scannedAt).append(',')
            append("\"scanned_at_text\":").append(jsonField(dateFormat.format(Date(r.scannedAt))))
            append('}')
        }
        append(']')
    }

    private fun recordValues(r: ScanRecord): List<String> = listOf(
        r.on, r.pc, r.pm, r.qty.toString(), r.pdi, r.onHand.toString(),
        dateFormat.format(Date(r.scannedAt))
    )

    private fun csvField(value: String): String =
        if (value.any { it == ',' || it == '"' || it == '\r' || it == '\n' }) {
            "\"" + value.replace("\"", "\"\"") + "\""
        } else value

    private fun jsonField(value: String): String = buildString {
        append('"')
        for (c in value) {
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
            }
        }
        append('"')
    }

    private fun escapeHtml(value: String): String = buildString {
        for (c in value) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(c)
            }
        }
    }

    private fun localIpv4Address(): String? = try {
        NetworkInterface.getNetworkInterfaces()
            ?.toList()
            ?.filter { it.isUp && !it.isLoopback }
            ?.flatMap { it.inetAddresses.toList() }
            ?.filterIsInstance<Inet4Address>()
            ?.firstOrNull { it.isSiteLocalAddress }
            ?.hostAddress
    } catch (e: Exception) {
        Log.w(TAG, "读取局域网地址失败", e)
        null
    }

    private fun openServerSocket(): ServerSocket? {
        for (port in PORT_RANGE) {
            try {
                val socket = ServerSocket()
                socket.reuseAddress = true
                socket.bind(InetSocketAddress(port))
                return socket
            } catch (_: IOException) { /* 尝试下一个端口 */ }
        }
        return null
    }

    private const val TAG = "ScanHttpServer"
    private val PORT_RANGE = 8080..8090
    private val HTML_COLUMNS = listOf("订单号", "C编码", "元件名", "数量", "PDI", "余量", "入库时间")
}
