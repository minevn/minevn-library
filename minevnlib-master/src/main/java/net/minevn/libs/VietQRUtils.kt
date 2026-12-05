package net.minevn.libs

import net.minevn.libs.vietqr.VietQRBanks
import net.minevn.libs.vietqr.VietQRPayload
import net.minevn.libs.vietqr.VietQRPng
import net.minevn.libs.vietqr.VietQRRenderer
import net.minevn.libs.vietqr.copyImage
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64

/** Tạo VietQR chuyển khoản qua NAPAS 247 từ danh sách ngân hàng có sẵn trong JAR. */
object VietQRUtils {
    /** Kích thước ảnh mặc định: 512 × 512 pixel. */
    const val DEFAULT_SIZE = 512

    private val SUPPORTED_SIZES = setOf(128, 256, 512, 1024)

    data class Bank(
        val bin: String,
        val code: String,
        val name: String,
        val shortName: String,
        val transferSupported: Boolean
    )

    /** Kết quả có thể dùng chung giữa các thread. PNG chỉ được encode khi cần. */
    class VietQRResult internal constructor(
        val bank: Bank,
        val payload: String,
        val size: Int,
        image: BufferedImage
    ) {
        private val image = image.copyImage()
        private val pngBytes by lazy { VietQRPng.encode(this.image) }

        /** Trả về bản sao của ảnh QR. */
        fun toBufferedImage(): BufferedImage = image.copyImage()

        /** Trả về bản sao của PNG bytes. */
        @Throws(IOException::class)
        fun toByteArray(): ByteArray = pngBytes.copyOf()

        /** Base64 của ảnh PNG, chưa có prefix `data:image/png;base64,`. */
        @Throws(IOException::class)
        fun toBase64(): String = Base64.getEncoder().encodeToString(pngBytes)

        /** Mỗi lần gọi trả về một stream PNG mới. */
        @Throws(IOException::class)
        fun toInputStream(): InputStream = ByteArrayInputStream(toByteArray())

        /** Mảng mới gồm `size * size` pixel ARGB, xếp theo từng hàng. */
        fun toArgbPixels(): IntArray = image.getRGB(0, 0, size, size, null, 0, size)

        /** Ghi PNG; caller tự `flush` và đóng stream. */
        @Throws(IOException::class)
        fun writeTo(outputStream: OutputStream) {
            val bytes = toByteArray()
            try {
                outputStream.write(bytes)
            } catch (exception: IOException) {
                throw IOException("Không thể ghi dữ liệu mã QR vào luồng đầu ra.", exception)
            }
        }
    }

    /**
     * Tạo ảnh VietQR và decode lại để kiểm tra payload.
     *
     * @param bank BIN hoặc bank code trong [getBanks], không phân biệt hoa thường.
     * @param accountNumber Từ 1 đến 19 ký tự ASCII: `A–Z`, `a–z`, `0–9`. Giữ nguyên số 0 ở đầu.
     * @param amount Số tiền nguyên dương (VND); `null` để người chuyển tự nhập.
     * @param description Nội dung chuyển khoản, tối đa 25 ký tự sau khi chuẩn hóa.
     * @param size Cạnh ảnh tính bằng pixel: 128, 256, 512 hoặc 1024 (mặc định 512).
     * @param icon PNG đặt giữa QR, tối đa 2 MiB và 2048 × 2048 pixel.
     * @throws IllegalArgumentException Nếu input không hợp lệ.
     * @throws IllegalStateException Nếu không tải được danh sách ngân hàng hoặc không tạo được QR đọc được.
     */
    @JvmStatic
    @JvmOverloads
    fun generate(
        bank: String,
        accountNumber: String,
        amount: Long? = null,
        description: String = "",
        size: Int = DEFAULT_SIZE,
        icon: ByteArray? = null
    ): VietQRResult {
        require(size in SUPPORTED_SIZES) {
            "Kích thước mã QR không hợp lệ: $size pixel. Chỉ hỗ trợ 128, 256, 512 và 1024 pixel."
        }
        val resolvedBank = VietQRBanks.resolve(bank)
        val payload = VietQRPayload.build(resolvedBank, accountNumber, amount, description)
        val image = VietQRRenderer.render(payload, size, icon)
        return VietQRResult(resolvedBank, payload, size, image)
    }

    /**
     * Chỉ tạo payload VietQR (đã có CRC16), không render ảnh.
     * Input có cùng quy tắc với [generate].
     */
    @JvmStatic
    @JvmOverloads
    fun generatePayload(
        bank: String,
        accountNumber: String,
        amount: Long? = null,
        description: String = ""
    ): String = VietQRPayload.build(VietQRBanks.resolve(bank), accountNumber, amount, description)

    /** Danh sách chỉ đọc, gồm cả các mục có `transferSupported = false`. */
    @JvmStatic
    fun getBanks(): List<Bank> = VietQRBanks.all()

    /**
     * Tra BIN hoặc bank code, bỏ qua khoảng trắng hai đầu và không phân biệt hoa thường.
     * Trả về `null` nếu không tìm thấy; ném [IllegalArgumentException] nếu mã trỏ đến nhiều ngân hàng.
     */
    @JvmStatic
    fun findBank(bank: String): Bank? = VietQRBanks.find(bank)
}
