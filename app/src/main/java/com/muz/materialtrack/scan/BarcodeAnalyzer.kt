package com.muz.materialtrack.scan

import android.graphics.RectF
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage

/**
 * 持续识别画面中的二维码。
 * 一帧里可能同时出现多个二维码（上一张还没移出画面），全部上报，交给上层做去重。
 * 若设置了 [scanRegion]，只接受中心点落在该区域内的二维码。
 *
 * 通过 [onQrContent] 上报“重新出现”的二维码、通过 [onQrGone] 上报“离开画面”的二维码：
 * 某个码连续 [ABSENCE_FRAME_COUNT] 帧没有出现在画面里即视为离开，再次出现时视为重新扫描，
 * 这样移开再扫同一张码可以立即得到反馈，又不会因单帧漏检误报。
 */
class BarcodeAnalyzer(
    private val onQrContent: (String) -> Unit,
    private val onQrGone: (String) -> Unit
) : ImageAnalysis.Analyzer {

    /** 取景框在画面中的归一化范围（基于旋转后的正向图像坐标），null 表示不过滤。 */
    @Volatile
    var scanRegion: RectF? = null

    /** 暂停识别（弹窗期间置为 false 可防止重复触发）。 */
    @Volatile
    var enabled: Boolean = true

    /** 最近几帧识别到的二维码内容，仅在主线程的成功回调中读写。 */
    private val recentFrameContents = ArrayDeque<Set<String>>()

    private val scanner = BarcodeScanning.getClient(
        BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .build()
    )

    @Volatile
    private var closed = false

    @OptIn(ExperimentalGetImage::class)
    override fun analyze(imageProxy: ImageProxy) {
        val mediaImage = imageProxy.image
        if (closed || mediaImage == null || !enabled) {
            imageProxy.close()
            return
        }

        val rotationDegrees = imageProxy.imageInfo.rotationDegrees
        // ML Kit 返回的 boundingBox 位于旋转后的正向图像坐标系
        val uprightWidth =
            if (rotationDegrees % 180 == 0) imageProxy.width else imageProxy.height
        val uprightHeight =
            if (rotationDegrees % 180 == 0) imageProxy.height else imageProxy.width

        val inputImage = InputImage.fromMediaImage(mediaImage, rotationDegrees)
        scanner.process(inputImage)
            .addOnSuccessListener { barcodes ->
                if (closed) return@addOnSuccessListener
                val region = scanRegion
                val currentContents = LinkedHashSet<String>()
                for (barcode in barcodes) {
                    val value = barcode.rawValue
                    if (value.isNullOrBlank()) continue
                    val box = barcode.boundingBox
                    if (region != null && box != null) {
                        val centerX = box.exactCenterX() / uprightWidth
                        val centerY = box.exactCenterY() / uprightHeight
                        if (!region.contains(centerX, centerY)) continue
                    }
                    currentContents.add(value)
                }

                val previousContents = recentFrameContents.flatten().toHashSet()
                val appeared = currentContents.filterNot { it in previousContents }

                recentFrameContents.addLast(currentContents)
                while (recentFrameContents.size > ABSENCE_FRAME_COUNT) {
                    recentFrameContents.removeFirst()
                }
                val currentWindow = recentFrameContents.flatten().toHashSet()
                val gone = previousContents.filterNot { it in currentWindow }

                appeared.forEach(onQrContent)
                gone.forEach(onQrGone)
            }
            .addOnCompleteListener { imageProxy.close() }
    }

    fun close() {
        closed = true
        scanner.close()
    }

    private companion object {
        /** 连续多少帧未出现才认为二维码已经离开画面。 */
        const val ABSENCE_FRAME_COUNT = 2
    }
}
