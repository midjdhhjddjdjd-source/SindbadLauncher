/*
 * Sindbad Launcher
 * Copyright (C) 2025-2026 MovTery <movtery228@qq.com> and contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/gpl-3.0.txt>.
 */

package com.movtery.zalithlauncher.game.imports.control

import com.movtery.layer_controller.data.ButtonPosition
import com.movtery.layer_controller.data.ButtonSize
import com.movtery.layer_controller.data.NormalData
import com.movtery.layer_controller.data.VisibilityType
import com.movtery.layer_controller.data.lang.createTranslatable
import com.movtery.layer_controller.event.ClickEvent
import com.movtery.layer_controller.layout.ControlLayer
import com.movtery.layer_controller.layout.ControlLayout
import com.movtery.layer_controller.utils.newRandomFileName
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.util.UUID
import kotlin.math.roundToInt

/** 启动器当前的控制布局编辑器版本 */
private const val LAYOUT_EDITOR_VERSION = 12

/** 坐标与百分比的取值范围，和 LayerController 的校验保持一致 */
private const val MAX_COORD = 10000
private const val MIN_PERCENTAGE = 100
private const val MAX_PERCENTAGE = 10000

private val FCL_JSON = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
}

/**
 * 把 FCL 的控制器 JSON 转成启动器的控制布局。
 *
 * FCL 的坐标按屏幕百分比（0~100）或者 dp 绝对值存，启动器统一按 0~10000 的百分比存，
 * 所以绝对值的坐标要用屏幕尺寸换算一次；键码要从数字换成 GLFW 键名。
 * 换不出来的键码会被跳过并计数，不猜一个近似的键。
 *
 * @param json FCL 控制器文件内容
 * @param fallbackName 文件里没有名字时用的布局名
 * @param screenWidthDp 设备屏幕宽度（dp），换算绝对坐标用
 * @param screenHeightDp 设备屏幕高度（dp）
 */
object FclControlConverter {
    /**
     * 转换结果
     * @param layout 转换出来的控制布局
     * @param skippedKeycodes 认不出来、被跳过的键码数量
     * @param buttonCount 转换出来的按钮数量
     */
    data class Result(
        val layout: ControlLayout,
        val skippedKeycodes: Int,
        val buttonCount: Int
    )

    fun convert(
        json: String,
        fallbackName: String,
        screenWidthDp: Int,
        screenHeightDp: Int
    ): Result {
        val controller = FCL_JSON.decodeFromString(FclController.serializer(), json)
        var skipped = 0
        var buttons = 0

        val layers = controller.viewGroups.mapIndexed { index, group ->
            val normalButtons = mutableListOf<NormalData>()

            group.viewData.buttonList.forEach { button ->
                val keycodes = button.event.pressEvent.outputKeycodes.keycodes()
                val events = mutableListOf<ClickEvent>()
                keycodes.forEach { code ->
                    val name = FCL_KEYCODE_TO_GLFW[code]
                    if (name == null) {
                        skipped++
                    } else {
                        events.add(ClickEvent(ClickEvent.Type.Key, name))
                    }
                }
                normalButtons.add(
                    button(
                        text = button.text.ifBlank { "•" },
                        baseInfo = button.baseInfo,
                        events = events,
                        screenWidthDp = screenWidthDp,
                        screenHeightDp = screenHeightDp
                    )
                )
                buttons++
            }

            group.viewData.directionList.forEach { direction ->
                val pad = directionPads(
                    baseInfo = direction.baseInfo,
                    event = direction.event,
                    screenWidthDp = screenWidthDp,
                    screenHeightDp = screenHeightDp,
                    onSkipped = { skipped++ }
                )
                normalButtons.addAll(pad)
                buttons += pad.size
            }

            ControlLayer(
                name = group.name.ifBlank { "layer${index + 1}" },
                uuid = randomId(),
                hide = group.visibility.equals("INVISIBLE", ignoreCase = true),
                hideWhenMouse = true,
                hideWhenGamepad = true,
                visibilityType = VisibilityType.ALWAYS,
                normalButtons = normalButtons
            )
        }

        val layout = ControlLayout(
            info = ControlLayout.Info(
                name = createTranslatable(controller.name.ifBlank { fallbackName }),
                author = createTranslatable(controller.author),
                description = createTranslatable(controller.description),
                versionCode = controller.versionCode,
                versionName = controller.version.ifBlank { "1.0" }
            ),
            layers = layers,
            styles = emptyList(),
            joystickStyles = emptyList(),
            editorVersion = LAYOUT_EDITOR_VERSION
        )
        return Result(layout = layout, skippedKeycodes = skipped, buttonCount = buttons)
    }

    /**
     * 给转换出来的布局取一个不撞名的文件名
     */
    fun newFileName(): String = "${newRandomFileName()}.json"

    private fun button(
        text: String,
        baseInfo: FclBaseInfo,
        events: List<ClickEvent>,
        screenWidthDp: Int,
        screenHeightDp: Int
    ) = NormalData(
        text = createTranslatable(text),
        uuid = randomId(18),
        position = position(baseInfo, screenWidthDp, screenHeightDp),
        buttonSize = size(baseInfo),
        buttonStyle = null,
        visibilityType = visibility(baseInfo.visibilityType),
        _clickEvents = events,
        isSwipple = false,
        isPenetrable = false,
        isToggleable = false
    )

    /**
     * FCL 的方向键转成四个独立按钮：上、下、左、右各一个，位置围绕原控件中心
     */
    private fun directionPads(
        baseInfo: FclBaseInfo,
        event: FclDirectionEvent,
        screenWidthDp: Int,
        screenHeightDp: Int,
        onSkipped: () -> Unit
    ): List<NormalData> {
        val center = position(baseInfo, screenWidthDp, screenHeightDp)
        val size = size(baseInfo)
        val offset = sizeOffset(baseInfo, screenWidthDp, screenHeightDp)

        fun toEvents(code: Int): List<ClickEvent> {
            val name = FCL_KEYCODE_TO_GLFW[code]
            if (name == null) {
                onSkipped()
                return emptyList()
            }
            return listOf(ClickEvent(ClickEvent.Type.Key, name))
        }

        data class Pad(
            val text: String,
            val dx: Int,
            val dy: Int,
            val keycodes: List<Int>
        )

        val pads = listOf(
            Pad("↑", 0, -offset, event.upKeycode.keycodes()),
            Pad("↓", 0, offset, event.downKeycode.keycodes()),
            Pad("←", -offset, 0, event.leftKeycode.keycodes()),
            Pad("→", offset, 0, event.rightKeycode.keycodes())
        )

        return pads.map { pad ->
            NormalData(
                text = createTranslatable(pad.text),
                uuid = randomId(18),
                position = ButtonPosition(
                    clamp(center.x + pad.dx),
                    clamp(center.y + pad.dy)
                ),
                buttonSize = size,
                buttonStyle = null,
                visibilityType = visibility(baseInfo.visibilityType),
                _clickEvents = pad.keycodes.flatMap { toEvents(it) },
                isSwipple = false,
                isPenetrable = false,
                isToggleable = false
            )
        }
    }

    private fun position(baseInfo: FclBaseInfo, screenWidthDp: Int, screenHeightDp: Int): ButtonPosition {
        val absolute = baseInfo.sizeType.equals("ABSOLUTE", ignoreCase = true)
        return if (!absolute) {
            ButtonPosition(
                clamp((baseInfo.xPosition * 100f).roundToInt()),
                clamp((baseInfo.yPosition * 100f).roundToInt())
            )
        } else {
            val width = screenWidthDp.coerceAtLeast(1).toFloat()
            val height = screenHeightDp.coerceAtLeast(1).toFloat()
            ButtonPosition(
                clamp((baseInfo.xPosition / width * MAX_COORD).roundToInt()),
                clamp((baseInfo.yPosition / height * MAX_COORD).roundToInt())
            )
        }
    }

    private fun size(baseInfo: FclBaseInfo): ButtonSize {
        val absolute = baseInfo.sizeType.equals("ABSOLUTE", ignoreCase = true)
        return if (absolute) {
            ButtonSize(
                type = ButtonSize.Type.Dp,
                widthDp = baseInfo.absoluteWidth.coerceAtLeast(5f),
                heightDp = baseInfo.absoluteHeight.coerceAtLeast(5f),
                widthPercentage = MIN_PERCENTAGE * 10,
                heightPercentage = MIN_PERCENTAGE * 10,
                widthReference = ButtonSize.Reference.ScreenWidth,
                heightReference = ButtonSize.Reference.ScreenHeight
            )
        } else {
            ButtonSize(
                type = ButtonSize.Type.Percentage,
                widthDp = 50f,
                heightDp = 50f,
                widthPercentage = percentage(baseInfo.percentageWidth),
                heightPercentage = percentage(baseInfo.percentageHeight),
                widthReference = reference(baseInfo.percentageWidth),
                heightReference = reference(baseInfo.percentageHeight)
            )
        }
    }

    /**
     * 方向键相对中心的偏移，取控件自身大小的一半，最小给 400（约百分之四）
     */
    private fun sizeOffset(baseInfo: FclBaseInfo, screenWidthDp: Int, screenHeightDp: Int): Int {
        val absolute = baseInfo.sizeType.equals("ABSOLUTE", ignoreCase = true)
        return if (!absolute) {
            val widthPercent = percentage(baseInfo.percentageWidth)
            (widthPercent / 2).coerceAtLeast(400)
        } else {
            val width = screenWidthDp.coerceAtLeast(1).toFloat()
            val half = (baseInfo.absoluteWidth / 2f / width * MAX_COORD).roundToInt()
            half.coerceAtLeast(400)
        }
    }

    private fun percentage(percent: FclPercentage?): Int {
        val raw = percent?.size ?: 10f
        return (raw * 100f).roundToInt().coerceIn(MIN_PERCENTAGE, MAX_PERCENTAGE)
    }

    private fun reference(percent: FclPercentage?): ButtonSize.Reference =
        if (percent?.reference.equals("SCREEN_HEIGHT", ignoreCase = true)) {
            ButtonSize.Reference.ScreenHeight
        } else {
            ButtonSize.Reference.ScreenWidth
        }

    private fun visibility(type: String): VisibilityType = when (type.uppercase()) {
        "IN_GAME" -> VisibilityType.IN_GAME
        "MENU" -> VisibilityType.IN_MENU
        else -> VisibilityType.ALWAYS
    }

    private fun clamp(value: Int): Int = value.coerceIn(0, MAX_COORD)

    private fun randomId(length: Int = 12): String =
        UUID.randomUUID().toString().replace("-", "").take(length)

    /**
     * FCL 的键码字段可能是单个数字，也可能是数字数组
     */
    private fun JsonElement?.keycodes(): List<Int> = when (this) {
        null, is JsonNull -> emptyList()
        is JsonPrimitive -> listOfNotNull(intOrNull)
        is JsonArray -> mapNotNull { (it as? JsonPrimitive)?.intOrNull }
        else -> emptyList()
    }

    @Serializable
    private data class FclController(
        val name: String = "",
        val author: String = "",
        val description: String = "",
        val version: String = "",
        val versionCode: Int = 0,
        val viewGroups: List<FclViewGroup> = emptyList()
    )

    @Serializable
    private data class FclViewGroup(
        val name: String = "",
        val visibility: String = "VISIBLE",
        val viewData: FclViewData = FclViewData()
    )

    @Serializable
    private data class FclViewData(
        val buttonList: List<FclButton> = emptyList(),
        val directionList: List<FclDirection> = emptyList()
    )

    @Serializable
    private data class FclButton(
        val text: String = "",
        val baseInfo: FclBaseInfo = FclBaseInfo(),
        val event: FclButtonEvent = FclButtonEvent()
    )

    @Serializable
    private data class FclDirection(
        val baseInfo: FclBaseInfo = FclBaseInfo(),
        val event: FclDirectionEvent = FclDirectionEvent()
    )

    @Serializable
    private data class FclBaseInfo(
        val visibilityType: String = "ALWAYS",
        val xPosition: Float = 0f,
        val yPosition: Float = 0f,
        val sizeType: String = "PERCENTAGE",
        val absoluteWidth: Float = 0f,
        val absoluteHeight: Float = 0f,
        val percentageWidth: FclPercentage? = null,
        val percentageHeight: FclPercentage? = null
    )

    @Serializable
    private data class FclPercentage(
        val reference: String = "SCREEN_WIDTH",
        val size: Float = 0f
    )

    @Serializable
    private data class FclButtonEvent(
        @SerialName("pressEvent") val pressEvent: FclEvent = FclEvent()
    )

    @Serializable
    private data class FclEvent(
        val outputKeycodes: JsonElement? = null
    )

    @Serializable
    private data class FclDirectionEvent(
        val upKeycode: JsonElement? = null,
        val downKeycode: JsonElement? = null,
        val leftKeycode: JsonElement? = null,
        val rightKeycode: JsonElement? = null
    )
}
