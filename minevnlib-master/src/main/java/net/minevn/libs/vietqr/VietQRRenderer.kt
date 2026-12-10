package net.minevn.libs.vietqr

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.WriterException
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.decoder.Version
import com.google.zxing.qrcode.encoder.Encoder
import com.google.zxing.qrcode.encoder.QRCode
import java.awt.Color
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import kotlin.math.roundToInt

internal object VietQRRenderer {
    private const val QUIET_ZONE = 4
    private const val THIN_QUIET_ZONE = 2
    private val ICON_RATIOS = listOf(0.14, 0.12, 0.10, 0.08)
    private const val ICON_PADDING_RATIO = 0.02
    private const val EXTRA_QR_VERSIONS = 7
    private const val MAX_QR_VERSION = 40

    private class QrLayout(val moduleCount: Int, val scale: Int, val offset: Int) {
        val matrixSize = moduleCount * scale

        fun pixelAt(module: Int): Int = offset + module * scale
    }

    private class IconLayout(val bounds: Rectangle, val background: Rectangle)

    fun render(payload: String, size: Int, icon: ByteArray?): BufferedImage {
        if (icon != null) {
            val image = VietQRPng.decodeIcon(icon)
            val qr = encode(payload, ErrorCorrectionLevel.H)
            return renderWithIcon(payload, size, qr, image)
        }
        val qr = encode(payload, ErrorCorrectionLevel.M)
        val layout = layoutFor(qr.version, size)
        val image = renderModules(qr, size, layout)
        return checkNotNull(verifyWithThinBorder(image, layout, payload)) {
            "Không thể xác minh mã QR đã tạo: mã không thể giải mã hoặc dữ liệu giải mã không khớp."
        }
    }

    private fun renderWithIcon(payload: String, size: Int, firstQr: QRCode, icon: BufferedImage): BufferedImage {
        val firstVersion = firstQr.version.versionNumber
        val lastVersion = minOf(firstVersion + EXTRA_QR_VERSIONS, MAX_QR_VERSION)
        for (number in firstVersion..lastVersion) {
            val version = Version.getVersionForNumber(number)
            if (version.dimensionForVersion + 2 * QUIET_ZONE > size) {
                break
            }
            val layout = layoutFor(version, size)
            val protectedPatterns = protectedModules(version)
            // Chỉ encode phiên bản mới khi tìm được chỗ đặt icon.
            val original by lazy(LazyThreadSafetyMode.NONE) {
                val qr = if (number == firstVersion) {
                    firstQr
                } else {
                    encode(payload, ErrorCorrectionLevel.H, number)
                }
                renderModules(qr, size, layout)
            }
            for (ratio in ICON_RATIOS) {
                val placement = findIconPlacement(icon, layout, protectedPatterns, size, ratio) ?: continue
                val candidate = drawIcon(original, icon, placement)
                val verified = verifyWithThinBorder(candidate, layout, payload)
                if (verified != null) {
                    return verified
                }
            }
        }
        throw IllegalStateException(
            "Không thể chèn biểu tượng vào giữa mã QR ở kích thước $size pixel mà vẫn bảo đảm khả năng quét. " +
                "Hãy thử kích thước lớn hơn hoặc bỏ biểu tượng."
        )
    }

    private fun encode(payload: String, correction: ErrorCorrectionLevel, version: Int? = null): QRCode {
        val hints = mutableMapOf<EncodeHintType, Any>(EncodeHintType.CHARACTER_SET to "UTF-8")
        if (version != null) {
            hints[EncodeHintType.QR_VERSION] = version
        }
        return try {
            Encoder.encode(payload, correction, hints)
        } catch (exception: WriterException) {
            throw IllegalStateException("Không thể tạo mã QR VietQR.", exception)
        }
    }

    private fun layoutFor(version: Version, size: Int): QrLayout {
        val count = version.dimensionForVersion
        val scale = size / (count + 2 * QUIET_ZONE)
        check(scale >= 1) {
            "Không thể biểu diễn mã QR ở kích thước $size × $size pixel mà vẫn bảo đảm khoảng trắng an toàn."
        }
        return QrLayout(count, scale, (size - count * scale) / 2)
    }

    private fun renderModules(qr: QRCode, size: Int, layout: QrLayout): BufferedImage {
        val matrix = qr.matrix
        val image = BufferedImage(size, size, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        try {
            graphics.color = Color.WHITE
            graphics.fillRect(0, 0, size, size)
            graphics.color = Color.BLACK
            for (y in 0 until layout.moduleCount) {
                for (x in 0 until layout.moduleCount) {
                    if (matrix.get(x, y).toInt() == 1) {
                        graphics.fillRect(layout.pixelAt(x), layout.pixelAt(y), layout.scale, layout.scale)
                    }
                }
            }
        } finally {
            graphics.dispose()
        }
        return image
    }

    private fun findIconPlacement(
        icon: BufferedImage,
        layout: QrLayout,
        reservedModules: BitMatrix,
        size: Int,
        ratio: Double
    ): IconLayout? {
        val factor = size * ratio / maxOf(icon.width, icon.height)
        val width = (icon.width * factor).roundToInt().coerceAtLeast(1)
        val height = (icon.height * factor).roundToInt().coerceAtLeast(1)
        val bounds = Rectangle((size - width) / 2, (size - height) / 2, width, height)
        val padding = (size * ICON_PADDING_RATIO * ratio / ICON_RATIOS.first()).roundToInt().coerceAtLeast(1)

        val left = bounds.x - padding - layout.offset
        val top = bounds.y - padding - layout.offset
        val right = left + width + 2 * padding
        val bottom = top + height + 2 * padding
        if (left < 0 || top < 0 || right > layout.matrixSize || bottom > layout.matrixSize) {
            return null
        }

        // Nới nền trắng đến mép ô QR để tránh che nửa ô.
        val firstX = left / layout.scale
        val firstY = top / layout.scale
        val lastX = (right - 1) / layout.scale
        val lastY = (bottom - 1) / layout.scale
        for (y in firstY..lastY) {
            for (x in firstX..lastX) {
                if (reservedModules.get(x, y)) {
                    return null
                }
            }
        }
        return IconLayout(
            bounds,
            Rectangle(
                layout.pixelAt(firstX),
                layout.pixelAt(firstY),
                (lastX - firstX + 1) * layout.scale,
                (lastY - firstY + 1) * layout.scale
            )
        )
    }

    // Các function pattern của QR Model 2 phải nằm ngoài vùng icon.
    private fun protectedModules(version: Version): BitMatrix {
        val count = version.dimensionForVersion
        val patterns = BitMatrix(count)
        // Finder patterns, separators, format information và dark module.
        patterns.setRegion(0, 0, 9, 9)
        patterns.setRegion(count - 8, 0, 8, 9)
        patterns.setRegion(0, count - 8, 9, 8)
        // Timing patterns.
        patterns.setRegion(6, 9, 1, count - 17)
        patterns.setRegion(9, 6, count - 17, 1)

        val centers = version.alignmentPatternCenters
        for (y in centers.indices) {
            for (x in centers.indices) {
                val overlapsFinder = (y == 0 && (x == 0 || x == centers.lastIndex)) ||
                    (x == 0 && y == centers.lastIndex)
                if (!overlapsFinder) {
                    patterns.setRegion(centers[x] - 2, centers[y] - 2, 5, 5)
                }
            }
        }
        if (version.versionNumber >= 7) {
            patterns.setRegion(count - 11, 0, 3, 6)
            patterns.setRegion(0, count - 11, 6, 3)
        }
        return patterns
    }

    private fun drawIcon(original: BufferedImage, icon: BufferedImage, layout: IconLayout): BufferedImage {
        val image = original.copyImage()
        val graphics = image.createGraphics()
        try {
            val background = layout.background
            graphics.color = Color.WHITE
            graphics.fillRect(background.x, background.y, background.width, background.height)
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            val bounds = layout.bounds
            graphics.drawImage(icon, bounds.x, bounds.y, bounds.width, bounds.height, null)
        } finally {
            graphics.dispose()
        }
        return image
    }

    private fun verifyWithThinBorder(image: BufferedImage, layout: QrLayout, payload: String): BufferedImage? {
        val thinBorder = cropBorder(image, layout)
        if (decodesTo(thinBorder, payload)) {
            return thinBorder
        }
        return image.takeIf { decodesTo(it, payload) }
    }

    private fun cropBorder(image: BufferedImage, layout: QrLayout): BufferedImage {
        val size = image.width
        val border = THIN_QUIET_ZONE * layout.scale
        val start = layout.offset - border
        val end = layout.offset + layout.matrixSize + border
        val cropped = BufferedImage(size, size, BufferedImage.TYPE_INT_RGB)
        val graphics = cropped.createGraphics()
        try {
            graphics.setRenderingHint(
                RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR
            )
            graphics.drawImage(image, 0, 0, size, size, start, start, end, end, null)
        } finally {
            graphics.dispose()
        }
        return cropped
    }

    private fun decodesTo(image: BufferedImage, payload: String): Boolean {
        val pixels = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
        val source = RGBLuminanceSource(image.width, image.height, pixels)
        val bitmap = BinaryBitmap(HybridBinarizer(source))
        return try {
            val result = QRCodeReader().decode(
                bitmap,
                mapOf(DecodeHintType.TRY_HARDER to true, DecodeHintType.CHARACTER_SET to "UTF-8")
            )
            result.text == payload
        } catch (_: ReaderException) {
            false
        }
    }
}
