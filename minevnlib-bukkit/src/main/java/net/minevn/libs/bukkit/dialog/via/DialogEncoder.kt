package net.minevn.libs.bukkit.dialog.via

import com.viaversion.nbt.tag.CompoundTag
import com.viaversion.nbt.tag.IntArrayTag
import com.viaversion.nbt.tag.ListTag
import net.kyori.adventure.text.Component
import net.minevn.libs.bukkit.dialog.AfterAction
import net.minevn.libs.bukkit.dialog.ConfirmationDialog
import net.minevn.libs.bukkit.dialog.Dialog
import net.minevn.libs.bukkit.dialog.DialogAction
import net.minevn.libs.bukkit.dialog.DialogBody
import net.minevn.libs.bukkit.dialog.DialogButton
import net.minevn.libs.bukkit.dialog.DialogInput
import net.minevn.libs.bukkit.dialog.DialogPlayerHead
import net.minevn.libs.bukkit.dialog.DialogResponse
import net.minevn.libs.bukkit.dialog.DialogTextRun
import net.minevn.libs.bukkit.dialog.MultiActionDialog
import net.minevn.libs.bukkit.dialog.NoticeDialog

/**
 * Encode [Dialog] thành NBT inline của packet show_dialog (1.21.6).
 * Mỗi [DialogAction.Callback] được gán 1 index trong [handlers], client gửi về bằng:
 * - [useCustomAction] = true: action custom / dynamic/custom, id `minevnlib:cb/<token>/<index>`,
 *   payload là compound giá trị input (bắt qua [ViaClickHook])
 * - [useCustomAction] = false: lệnh `/<CALLBACK_COMMAND> <token>.<index> <sep>v1<sep>v2...` theo thứ tự [keys]
 *
 * Click trong chữ không gửi được giá trị input, index của chúng nằm trong [textHandlers].
 *
 * @param dialog dialog cần encode
 * @param token chuỗi phân biệt lần mở dialog, nằm trong id của callback
 * @param separator chuỗi ngăn cách giá trị trong lệnh callback
 * @param useCustomAction callback qua custom_click_action thay vì lệnh ẩn
 * @param playerHeads client vẽ được đầu người chơi trong chữ (1.21.9+), không thì [DialogTextRun.head] hiện chữ thay thế
 * @throws IllegalArgumentException nếu dialog có input trùng key
 */
internal class DialogEncoder(
    private val dialog: Dialog,
    private val token: String,
    private val separator: String,
    private val useCustomAction: Boolean,
    private val playerHeads: Boolean = false,
) {
    val keys: List<String> = dialog.inputs.map { it.key }
    val handlers = mutableListOf<(DialogResponse) -> Unit>()
    val textHandlers = mutableSetOf<Int>()

    init {
        require(keys.toSet().size == keys.size) { "Input key bị trùng: $keys" }
    }

    /**
     * @return NBT của dialog, đồng thời điền [handlers] và [textHandlers]
     * @throws IllegalArgumentException nếu đường lệnh ẩn không chứa được dialog: có input multiline hoặc lệnh quá dài
     */
    fun encode(): CompoundTag {
        val tag = CompoundTag()
        tag.putString("type", typeId())
        tag.put("title", ComponentNbt.toNbt(dialog.title))
        dialog.externalTitle?.let { tag.put("external_title", ComponentNbt.toNbt(it)) }
        tag.put("body", compoundList(dialog.body.map(::encodeBody)))
        tag.put("inputs", compoundList(dialog.inputs.map(::encodeInput)))
        tag.putBoolean("can_close_with_escape", dialog.canCloseWithEscape)
        // client không cho pause khi after_action là none
        tag.putBoolean("pause", dialog.pause && dialog.afterAction != AfterAction.NONE)
        tag.putString("after_action", dialog.afterAction.id)

        when (dialog) {
            is NoticeDialog -> dialog.action?.let { tag.put("action", encodeButton(it)) }
            is ConfirmationDialog -> {
                tag.put("yes", encodeButton(dialog.yes))
                tag.put("no", encodeButton(dialog.no))
            }
            is MultiActionDialog -> {
                tag.put("actions", compoundList(dialog.actions.map(::encodeButton)))
                tag.putInt("columns", dialog.columns)
                dialog.exitAction?.let { tag.put("exit_action", encodeButton(it)) }
            }
        }

        // chỉ nút mới gửi giá trị input trong lệnh callback
        val hasButtonCallback = handlers.size > textHandlers.size
        if (hasButtonCallback && !useCustomAction) {
            // client nhét nguyên giá trị vào chat command, server kick khi gặp ký tự xuống dòng
            require(dialog.inputs.none { it is DialogInput.Text && it.multiline != null }) {
                "Input multiline cần hook custom_click_action, đường lệnh callback không hỗ trợ"
            }
            checkCommandLength()
        }
        return tag
    }

    /** @return id loại dialog của [dialog] */
    private fun typeId() = when (dialog) {
        is NoticeDialog -> "minecraft:notice"
        is ConfirmationDialog -> "minecraft:confirmation"
        is MultiActionDialog -> "minecraft:multi_action"
    }

    /**
     * @param body khối nội dung
     * @return NBT của khối nội dung
     */
    private fun encodeBody(body: DialogBody) = CompoundTag().apply {
        when (body) {
            is DialogBody.PlainMessage -> {
                putString("type", "minecraft:plain_message")
                put("contents", ComponentNbt.toNbt(body.contents))
                body.width?.let { putInt("width", it) }
            }
            is DialogBody.RichText -> {
                putString("type", "minecraft:plain_message")
                put("contents", CompoundTag().apply {
                    putString("text", "")
                    // codec của client từ chối extra rỗng, player sẽ bị ngắt kết nối
                    if (body.runs.isNotEmpty()) {
                        put("extra", compoundList(body.runs.map(::encodeRun)))
                    }
                })
                body.width?.let { putInt("width", it) }
            }
        }
    }

    /**
     * @param run đoạn chữ
     * @return NBT component của đoạn chữ
     */
    private fun encodeRun(run: DialogTextRun) = CompoundTag().apply {
        val head = run.head?.takeIf { playerHeads }
        if (head != null) {
            putString("type", "object")
            putString("object", "player")
            put("player", encodeProfile(head))
            putBoolean("hat", head.hat)
        } else {
            putString("text", run.text)
            run.font?.let { putString("font", it) }
            run.color?.let { putString("color", "#%06x".format(it)) }
            if (run.bold) {
                putBoolean("bold", true)
            }
        }
        if (!run.shadow) {
            putInt("shadow_color", 0)
        }
        run.click?.let { put("click_event", encodeClick(it)) }
        run.tooltip?.let { tooltip ->
            put("hover_event", CompoundTag().apply {
                putString("action", "show_text")
                put("value", ComponentNbt.toNbt(tooltip))
            })
        }
    }

    /**
     * Click trong chữ có format riêng, khác action của nút.
     *
     * @param action action của click
     * @return NBT click_event
     */
    private fun encodeClick(action: DialogAction) = CompoundTag().apply {
        when (action) {
            is DialogAction.OpenUrl -> {
                putString("action", "open_url")
                putString("url", action.url)
            }
            is DialogAction.RunCommand -> {
                putString("action", "run_command")
                putString("command", action.command)
            }
            is DialogAction.SuggestCommand -> {
                putString("action", "suggest_command")
                putString("command", action.command)
            }
            is DialogAction.CopyToClipboard -> {
                putString("action", "copy_to_clipboard")
                putString("value", action.value)
            }
            is DialogAction.Callback -> {
                // 1 vùng click có thể trải nhiều đoạn chữ cùng callback
                var index = handlers.indexOf(action.handler)
                if (index < 0) {
                    index = handlers.size
                    handlers += action.handler
                    textHandlers += index
                }
                if (useCustomAction) {
                    putString("action", "custom")
                    putString("id", "${ViaClickHook.ID_PREFIX}$token/$index")
                } else {
                    putString("action", "run_command")
                    putString("command", "/$CALLBACK_COMMAND $token.$index")
                }
            }
        }
    }

    /**
     * @param input ô nhập
     * @return NBT của ô nhập
     */
    private fun encodeInput(input: DialogInput) = CompoundTag().apply {
        putString("key", input.key)
        when (input) {
            is DialogInput.Text -> {
                putString("type", "minecraft:text")
                putLabel(input.label)
                putBoolean("label_visible", input.labelVisible)
                putString("initial", input.initial)
                putInt("max_length", input.maxLength)
                input.width?.let { putInt("width", it) }
                input.multiline?.let { multiline ->
                    put("multiline", CompoundTag().apply {
                        multiline.maxLines?.let { putInt("max_lines", it) }
                        multiline.height?.let { putInt("height", it) }
                    })
                }
            }
            is DialogInput.Bool -> {
                putString("type", "minecraft:boolean")
                putLabel(input.label)
                putBoolean("initial", input.initial)
                putString("on_true", input.onTrue)
                putString("on_false", input.onFalse)
            }
            is DialogInput.SingleOption -> {
                putString("type", "minecraft:single_option")
                putLabel(input.label)
                putBoolean("label_visible", input.labelVisible)
                input.width?.let { putInt("width", it) }
                put("options", compoundList(input.options.map { option ->
                    CompoundTag().apply {
                        putString("id", option.id)
                        option.display?.let { put("display", ComponentNbt.toNbt(it)) }
                        if (option.initial) {
                            putBoolean("initial", true)
                        }
                    }
                }))
            }
            is DialogInput.NumberRange -> {
                putString("type", "minecraft:number_range")
                putLabel(input.label)
                putFloat("start", input.start)
                putFloat("end", input.end)
                input.step?.let { putFloat("step", it) }
                input.initial?.let { putFloat("initial", it) }
                input.width?.let { putInt("width", it) }
                input.labelFormat?.let { putString("label_format", it) }
            }
        }
    }

    /**
     * @param button nút
     * @return NBT của nút
     */
    private fun encodeButton(button: DialogButton) = CompoundTag().apply {
        putLabel(button.label)
        button.tooltip?.let { put("tooltip", ComponentNbt.toNbt(it)) }
        button.width?.let { putInt("width", it) }
        button.action?.let { put("action", encodeAction(it)) }
    }

    /**
     * Callback được đăng ký vào [handlers] tại đây.
     *
     * @param action action của nút
     * @return NBT action của nút
     */
    private fun encodeAction(action: DialogAction) = CompoundTag().apply {
        when (action) {
            is DialogAction.OpenUrl -> {
                putString("type", "open_url")
                putString("url", action.url)
            }
            is DialogAction.RunCommand -> {
                putString("type", "run_command")
                putString("command", action.command)
            }
            is DialogAction.SuggestCommand -> {
                putString("type", "suggest_command")
                putString("command", action.command)
            }
            is DialogAction.CopyToClipboard -> {
                putString("type", "copy_to_clipboard")
                putString("value", action.value)
            }
            is DialogAction.Callback -> if (useCustomAction) {
                val id = "${ViaClickHook.ID_PREFIX}$token/${handlers.size}"
                handlers += action.handler
                // dynamic/custom tự gom giá trị toàn bộ input vào payload
                putString("type", if (keys.isEmpty()) "custom" else "dynamic/custom")
                putString("id", id)
            } else {
                val prefix = "/$CALLBACK_COMMAND $token.${handlers.size}"
                handlers += action.handler
                if (keys.isEmpty()) {
                    putString("type", "run_command")
                    putString("command", prefix)
                } else {
                    putString("type", "dynamic/run_command")
                    putString("template", prefix + " " + keys.joinToString("") { "$separator$(${it})" })
                }
            }
        }
    }

    /**
     * Server cũ hơn 1.21.6 đọc chat command tối đa 256 ký tự, quá là lỗi decode và player bị kick.
     * Ước lượng độ dài tối đa sau khi client thay macro, chặn từ lúc gửi.
     */
    private fun checkCommandLength() {
        val prefix = "/$CALLBACK_COMMAND $token.${handlers.size - 1} ".length
        val values = dialog.inputs.sumOf { input ->
            separator.length + when (input) {
                is DialogInput.Text -> input.maxLength
                is DialogInput.Bool -> maxOf(input.onTrue.length, input.onFalse.length)
                is DialogInput.SingleOption -> input.options.maxOf { it.id.length }
                is DialogInput.NumberRange -> NUMBER_MAX_LENGTH
            }
        }
        val max = prefix + values
        require(max <= MAX_COMMAND_LENGTH) {
            "Lệnh callback có thể dài tới $max ký tự (> $MAX_COMMAND_LENGTH), hãy giảm max_length hoặc số input"
        }
    }

    /**
     * Ghi trường label.
     *
     * @param label nhãn cần ghi
     */
    private fun CompoundTag.putLabel(label: Component) = put("label", ComponentNbt.toNbt(label))

    /**
     * @param tags các compound
     * @return ListTag chứa các compound, giữ thứ tự
     */
    /**
     * @param head đầu người chơi
     * @return NBT profile của đầu người chơi
     */
    private fun encodeProfile(head: DialogPlayerHead) = CompoundTag().apply {
        head.name?.let { putString("name", it) }
        head.uuid?.let {
            val most = it.mostSignificantBits
            val least = it.leastSignificantBits
            put("id", IntArrayTag(intArrayOf((most shr 32).toInt(), most.toInt(), (least shr 32).toInt(), least.toInt())))
        }
        head.textures?.let { textures ->
            put("properties", compoundList(listOf(CompoundTag().apply {
                putString("name", "textures")
                putString("value", textures)
                head.signature?.let { putString("signature", it) }
            })))
        }
    }

    private fun compoundList(tags: List<CompoundTag>) = ListTag(CompoundTag::class.java).apply { tags.forEach(::add) }

    companion object {
        /** Lệnh ẩn nhận callback khi không hook được custom_click_action, khai báo trong plugin.yml */
        const val CALLBACK_COMMAND = "mvndialogcb"
        private const val MAX_COMMAND_LENGTH = 256
        private const val NUMBER_MAX_LENGTH = 16
    }
}
