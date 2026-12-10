package net.minevn.libs.vietqr

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonPrimitive
import com.google.gson.Strictness
import net.minevn.libs.VietQRUtils
import net.minevn.libs.VietQRUtils.Bank
import java.io.IOException
import java.util.Collections
import java.util.Locale

internal object VietQRBanks {
    private const val BANKS_RESOURCE = "/vietqr/banks.json"
    private val BIN_REGEX = Regex("[0-9]{6}")

    private class Registry(
        val banks: List<Bank>,
        val byBin: Map<String, Bank?>,
        val byCode: Map<String, Bank?>
    )

    private val registry by lazy {
        try {
            Result.success(loadRegistry())
        } catch (exception: IllegalStateException) {
            Result.failure(exception)
        }
    }

    fun all(): List<Bank> = registry.getOrThrow().banks

    fun find(bank: String): Bank? {
        val key = bank.trim().uppercase(Locale.ROOT)
        val indexes = registry.getOrThrow()
        val byBin = indexes.byBin[key]
        val byCode = indexes.byCode[key]
        // Một key có giá trị null nếu trỏ đến nhiều ngân hàng.
        val ambiguousBin = byBin == null && key in indexes.byBin
        val ambiguousCode = byCode == null && key in indexes.byCode
        val conflictingMatches = byBin != null && byCode != null && byBin != byCode
        require(!ambiguousBin && !ambiguousCode && !conflictingMatches) {
            "Mã ngân hàng hoặc mã BIN không xác định được duy nhất trong danh sách VietQR."
        }
        return byBin ?: byCode
    }

    fun resolve(bank: String): Bank {
        require(bank.isNotBlank()) {
            "Mã ngân hàng hoặc mã BIN không được để trống."
        }
        val resolved = find(bank)
            ?: throw IllegalArgumentException("Mã ngân hàng hoặc mã BIN không tồn tại trong danh sách VietQR.")
        require(resolved.transferSupported) {
            "Ngân hàng ${resolved.shortName} không hỗ trợ dịch vụ chuyển khoản VietQR."
        }
        return resolved
    }

    private fun loadRegistry(): Registry {
        val response = readResponse()
        val entries = response?.get("data") as? JsonArray
        check(response?.text("code") == "00" && entries != null && !entries.isEmpty) {
            "Danh sách ngân hàng VietQR không chứa phản hồi thành công với dữ liệu hợp lệ."
        }
        val banks = entries.mapIndexed { index, entry ->
            check(entry is JsonObject) {
                "Mục ngân hàng thứ ${index + 1} trong banks.json không hợp lệ."
            }
            val bin = entry.text("bin")
            val code = entry.text("code")
            val name = entry.text("name")
            val shortName = entry.text("shortName")
            val transfer = (entry.get("transferSupported") as? JsonPrimitive)
                ?.takeIf { it.isNumber }?.asString
            check(
                bin != null && BIN_REGEX.matches(bin) && code != null &&
                    name != null && shortName != null && (transfer == "0" || transfer == "1")
            ) {
                "Mục ngân hàng thứ ${index + 1} trong banks.json thiếu dữ liệu hoặc có trường không hợp lệ."
            }
            Bank(bin, code, name, shortName, transfer == "1")
        }
        return Registry(
            Collections.unmodifiableList(banks),
            indexBy(banks) { it.bin },
            indexBy(banks) { it.code.trim().uppercase(Locale.ROOT) }
        )
    }

    private fun readResponse(): JsonObject? {
        val stream = VietQRUtils::class.java.getResourceAsStream(BANKS_RESOURCE)
            ?: throw IllegalStateException("Không tìm thấy danh sách ngân hàng VietQR trong tài nguyên của thư viện.")
        return try {
            stream.bufferedReader(Charsets.UTF_8).use { reader ->
                GsonBuilder().setStrictness(Strictness.STRICT).create().fromJson(reader, JsonObject::class.java)
            }
        } catch (exception: JsonParseException) {
            throw IllegalStateException("Không thể đọc danh sách ngân hàng VietQR từ banks.json.", exception)
        } catch (exception: IOException) {
            throw IllegalStateException("Không thể đọc danh sách ngân hàng VietQR từ banks.json.", exception)
        }
    }

    private fun JsonObject.text(field: String): String? =
        (get(field) as? JsonPrimitive)?.takeIf { it.isString }?.asString?.takeIf { it.isNotBlank() }

    // Gộp bản ghi giống hệt nhau; đánh dấu null nếu cùng key nhưng khác bản ghi.
    private fun indexBy(banks: List<Bank>, key: (Bank) -> String): Map<String, Bank?> =
        Collections.unmodifiableMap(banks.groupBy(key).mapValues { (_, matches) -> matches.distinct().singleOrNull() })
}
