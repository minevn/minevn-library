package net.minevn.libs.vietqr

import net.minevn.libs.VietQRUtils.Bank
import java.text.Normalizer
import java.util.Locale

internal object VietQRPayload {
    private const val NAPAS_AID = "A000000727"
    private const val SERVICE_CODE = "QRIBFTTA" // Chuyển khoản đến số tài khoản.
    private const val CURRENCY = "704" // VND theo ISO 4217.
    private const val COUNTRY = "VN"

    private const val MAX_ACCOUNT_LENGTH = 19
    private const val MAX_AMOUNT = 9_999_999_999_999L
    private const val MAX_DESCRIPTION_LENGTH = 25
    private val ACCOUNT_NUMBER = Regex("[A-Za-z0-9]+")
    private val COMBINING_MARKS = Regex("\\p{M}+")
    private val DESCRIPTION_SEPARATORS = Regex("[^A-Za-z0-9]+")

    fun build(bank: Bank, accountNumber: String, amount: Long?, description: String): String {
        require(accountNumber.isNotBlank()) {
            "Số tài khoản ngân hàng không được để trống."
        }
        require(accountNumber.length <= MAX_ACCOUNT_LENGTH) {
            "Số tài khoản ngân hàng không được vượt quá $MAX_ACCOUNT_LENGTH ký tự."
        }
        require(ACCOUNT_NUMBER.matches(accountNumber)) {
            "Số tài khoản ngân hàng chứa ký tự không hợp lệ."
        }
        require(amount == null || amount > 0) {
            "Số tiền chuyển khoản phải lớn hơn 0 đồng."
        }
        require(amount == null || amount <= MAX_AMOUNT) {
            "Số tiền chuyển khoản vượt quá giới hạn được hỗ trợ: $MAX_AMOUNT đồng."
        }
        val content = normalizeDescription(description)
        require(content.length <= MAX_DESCRIPTION_LENGTH) {
            "Nội dung chuyển khoản không được vượt quá $MAX_DESCRIPTION_LENGTH ký tự sau khi chuẩn hóa."
        }

        val beneficiary = tlv("00", bank.bin) + tlv("01", accountNumber)
        val merchantInfo = tlv("00", NAPAS_AID) + tlv("01", beneficiary) + tlv("02", SERVICE_CODE)
        // Point of Initiation Method: 11 (static) hoặc 12 (dynamic).
        val initiationMethod = if (amount == null) {
            "11"
        } else {
            "12"
        }
        return buildString {
            append(tlv("00", "01"))
            append(tlv("01", initiationMethod))
            append(tlv("38", merchantInfo))
            append(tlv("53", CURRENCY))
            if (amount != null) {
                append(tlv("54", amount.toString()))
            }
            append(tlv("58", COUNTRY))
            if (content.isNotEmpty()) {
                append(tlv("62", tlv("08", content)))
            }
            append("6304")
            append(crc16(toString()))
        }
    }

    private fun normalizeDescription(description: String): String =
        Normalizer.normalize(description, Normalizer.Form.NFD)
            .replace(COMBINING_MARKS, "")
            .replace('đ', 'd')
            .replace('Đ', 'D')
            .replace(DESCRIPTION_SEPARATORS, " ")
            .trim()

    private fun tlv(tag: String, value: String): String {
        require(tag.length == 2 && tag.all { it in '0'..'9' }) {
            "Mã trường TLV không hợp lệ."
        }
        // Chỉ cho phép ASCII để độ dài ký tự bằng số byte.
        require(value.length in 1..99 && value.all { it in ' '..'~' }) {
            "Dữ liệu trường TLV $tag phải là ASCII và dài từ 1 đến 99 ký tự."
        }
        return tag + value.length.toString().padStart(2, '0') + value
    }

    // CRC-16/CCITT-FALSE, tính trên toàn bộ dữ liệu đến hết tag và length `6304`.
    private fun crc16(value: String): String {
        var crc = 0xFFFF
        for (byte in value.toByteArray(Charsets.UTF_8)) {
            crc = crc xor ((byte.toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = if ((crc and 0x8000) != 0) {
                    (crc shl 1) xor 0x1021
                } else {
                    crc shl 1
                }
                crc = crc and 0xFFFF
            }
        }
        return crc.toString(16).uppercase(Locale.ROOT).padStart(4, '0')
    }
}
