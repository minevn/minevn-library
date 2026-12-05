package net.minevn.libs.vietqr

import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.zip.CRC32
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageInputStream
import javax.imageio.stream.MemoryCacheImageOutputStream

internal object VietQRPng {
    private const val MAX_ICON_BYTES = 2 * 1024 * 1024
    private const val MAX_ICON_DIMENSION = 2048
    private val PNG_SIGNATURE = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
    private const val IEND = 0x49454E44
    private const val CHUNK_OVERHEAD = 12 // Length, type và CRC.

    fun decodeIcon(bytes: ByteArray): BufferedImage {
        require(bytes.isNotEmpty()) {
            "Dữ liệu ảnh biểu tượng không được để trống."
        }
        require(bytes.size <= MAX_ICON_BYTES) {
            "Dung lượng ảnh biểu tượng không được vượt quá 2 MiB."
        }
        val png = bytes.copyOf()
        require(png.size >= PNG_SIGNATURE.size && PNG_SIGNATURE.indices.all { png[it] == PNG_SIGNATURE[it] }) {
            "Ảnh biểu tượng phải có định dạng PNG."
        }
        require(hasValidChunks(png)) {
            "Dữ liệu PNG của ảnh biểu tượng bị hỏng hoặc chưa đầy đủ."
        }
        return try {
            MemoryCacheImageInputStream(ByteArrayInputStream(png)).use(::readIcon)
        } catch (exception: IOException) {
            throw IllegalArgumentException(
                "Không thể đọc ảnh biểu tượng. Dữ liệu PNG không hợp lệ hoặc đã bị hỏng.",
                exception
            )
        }
    }

    private fun readIcon(input: MemoryCacheImageInputStream): BufferedImage {
        val readers = ImageIO.getImageReaders(input)
        check(readers.hasNext()) {
            "Không tìm thấy bộ đọc ảnh PNG cho biểu tượng."
        }
        val reader = readers.next()
        try {
            require(reader.formatName.equals("PNG", ignoreCase = true)) {
                "Ảnh biểu tượng phải có định dạng PNG."
            }
            reader.setInput(input, true, true)
            // Kiểm tra kích thước trước khi decoder cấp phát pixel buffer.
            val width = reader.getWidth(0)
            val height = reader.getHeight(0)
            require(width in 1..MAX_ICON_DIMENSION && height in 1..MAX_ICON_DIMENSION) {
                "Kích thước ảnh biểu tượng không hợp lệ hoặc vượt quá 2048 × 2048 pixel."
            }
            return reader.read(0)
        } finally {
            reader.dispose()
        }
    }

    // ImageIO có thể bỏ qua CRC của chunk hoặc chấp nhận ảnh thiếu IEND.
    private fun hasValidChunks(png: ByteArray): Boolean {
        val chunks = ByteBuffer.wrap(png)
        val checksum = CRC32()
        var offset = PNG_SIGNATURE.size
        while (png.size - offset >= CHUNK_OVERHEAD) {
            val length = chunks.getInt(offset)
            if (length < 0 || length > png.size - offset - CHUNK_OVERHEAD) {
                return false
            }
            val typeOffset = offset + 4
            checksum.reset()
            checksum.update(png, typeOffset, 4 + length)
            if (checksum.value.toInt() != chunks.getInt(typeOffset + 4 + length)) {
                return false
            }
            offset += CHUNK_OVERHEAD + length
            if (chunks.getInt(typeOffset) == IEND) {
                return length == 0 && offset == png.size
            }
        }
        return false
    }

    // Dùng memory cache để ImageIO không tạo file tạm.
    fun encode(image: BufferedImage): ByteArray {
        val bytes = ByteArrayOutputStream()
        try {
            MemoryCacheImageOutputStream(bytes).use { output ->
                if (!ImageIO.write(image, "PNG", output)) {
                    throw IOException("Không tìm thấy bộ mã hóa ảnh PNG.")
                }
            }
        } catch (exception: IOException) {
            throw IOException("Không thể mã hóa dữ liệu ảnh QR sang định dạng PNG.", exception)
        }
        return bytes.toByteArray()
    }
}

internal fun BufferedImage.copyImage(): BufferedImage =
    BufferedImage(colorModel, copyData(null), isAlphaPremultiplied, null)
