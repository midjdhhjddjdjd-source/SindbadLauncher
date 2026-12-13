/*
 * Zalith Launcher 2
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

package com.movtery.zalithlauncher.transfer

import androidx.compose.ui.geometry.Offset
import com.movtery.zalithlauncher.setting.ALL_SETTINGS_REGISTRIES
import com.movtery.zalithlauncher.setting.launcherMMKV
import com.movtery.zalithlauncher.setting.unit.AbstractSettingUnit
import com.movtery.zalithlauncher.setting.unit.BooleanSettingUnit
import com.movtery.zalithlauncher.setting.unit.EnumSettingUnit
import com.movtery.zalithlauncher.setting.unit.FloatSettingUnit
import com.movtery.zalithlauncher.setting.unit.IntSettingUnit
import com.movtery.zalithlauncher.setting.unit.LongSettingUnit
import com.movtery.zalithlauncher.setting.unit.NullableIntSettingUnit
import com.movtery.zalithlauncher.setting.unit.OffsetSettingUnit
import com.movtery.zalithlauncher.setting.unit.ParcelableSettingUnit
import com.movtery.zalithlauncher.setting.unit.StringListSettingUnit
import com.movtery.zalithlauncher.setting.unit.StringSettingUnit
import com.movtery.zalithlauncher.ui.control.mouse.CursorHotspot
import com.movtery.zalithlauncher.utils.logging.Logger
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

private const val TAG = "SettingsTransfer"

/**
 * 把设置项原样导出、再原样写回。
 *
 * 值按设置单元自己的类型写出，不做 `toString()`：浮点、字符串列表、可空整数、枚举名、
 * 鼠标热点坐标都能完整往返，导入时也按类型校验，类型对不上就跳过而不是写进垃圾值。
 * 数值型设置写回时会经过设置单元自己的范围限制，超出范围的值会被夹到合法区间。
 */
object SettingsTransfer {

    /**
     * @return 当前所有设置项的快照
     */
    fun snapshot(): SettingsSnapshot {
        val values = LinkedHashMap<String, JsonElement>()
        allUnits().forEach { unit ->
            val encoded = runCatching { encode(unit) }
                .onFailure { Logger.error(TAG, "Could not read setting ${unit.key}", it) }
                .getOrNull() ?: return@forEach
            values[unit.key] = encoded
        }
        return SettingsSnapshot(values)
    }

    /**
     * 把快照写回设置。
     *
     * 只认本应用已知的设置键；备份里多出来的键（例如来自更新的版本）会被计入 [SettingsApplyResult.unknown]
     * 并跳过，不会写进配置。
     */
    fun apply(snapshot: SettingsSnapshot): SettingsApplyResult {
        val units = allUnits().associateBy { it.key }
        var applied = 0
        var skipped = 0
        val unknown = mutableListOf<String>()

        snapshot.values.forEach { (key, element) ->
            val unit = units[key]
            if (unit == null) {
                unknown.add(key)
                return@forEach
            }
            val ok = runCatching { decode(unit, element) }
                .onFailure { Logger.error(TAG, "Could not apply setting $key", it) }
                .getOrDefault(false)
            if (ok) applied++ else skipped++
        }

        //让界面立刻用上新值
        ALL_SETTINGS_REGISTRIES.forEach { it.reloadAll() }

        return SettingsApplyResult(applied = applied, skipped = skipped, unknown = unknown)
    }

    private fun allUnits(): List<AbstractSettingUnit<*>> =
        ALL_SETTINGS_REGISTRIES.flatMap { it.units }

    private fun encode(unit: AbstractSettingUnit<*>): JsonElement? = when (unit) {
        is BooleanSettingUnit -> JsonPrimitive(unit.getValue())
        is IntSettingUnit -> JsonPrimitive(unit.getValue())
        is NullableIntSettingUnit -> unit.getValue()?.let { JsonPrimitive(it) } ?: JsonNull
        is LongSettingUnit -> JsonPrimitive(unit.getValue())
        is FloatSettingUnit -> JsonPrimitive(unit.getValue())
        is StringSettingUnit -> JsonPrimitive(unit.getValue())
        is StringListSettingUnit -> JsonArray(unit.getValue().map { JsonPrimitive(it) })
        is EnumSettingUnit<*> -> JsonPrimitive(unit.getValue().name)
        is OffsetSettingUnit -> JsonPrimitive(unit.getValue().packedValue)
        is ParcelableSettingUnit<*> -> when (val value = unit.getValue()) {
            is CursorHotspot -> JsonObject(
                mapOf(
                    "xPercent" to JsonPrimitive(value.xPercent),
                    "yPercent" to JsonPrimitive(value.yPercent)
                )
            )
            //其它 Parcelable 设置项没有稳定的文本表示，导出时略过，导入时自然保持原值
            else -> null
        }
        else -> null
    }

    /**
     * @return 是否真的写入了
     */
    private fun decode(unit: AbstractSettingUnit<*>, element: JsonElement): Boolean = when (unit) {
        is BooleanSettingUnit -> primitive(element)?.booleanOrNull?.let { unit.save(it); true } ?: false
        is IntSettingUnit -> primitive(element)?.intOrNull?.let { unit.save(it); true } ?: false
        is NullableIntSettingUnit -> {
            val p = element as? JsonPrimitive
            when {
                p == null -> false
                p is JsonNull -> { unit.save(null); true }
                else -> p.intOrNull?.let { unit.save(it); true } ?: false
            }
        }
        is LongSettingUnit -> primitive(element)?.longOrNull?.let { unit.save(it); true } ?: false
        is FloatSettingUnit -> primitive(element)?.floatOrNull?.let { unit.save(it); true } ?: false
        is StringSettingUnit -> primitive(element)?.takeIf { it.isString }?.let { unit.save(it.content); true } ?: false
        is StringListSettingUnit -> {
            val array = element as? JsonArray ?: return false
            val list = array.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            unit.save(list)
            true
        }
        is EnumSettingUnit<*> -> {
            val name = primitive(element)?.takeIf { it.isString }?.content ?: return false
            //先确认这个名字在本版本里还能解析成枚举，再写回去
            unit.resolve(name) ?: return false
            launcherMMKV().putString(unit.key, name).apply()
            unit.init()
            true
        }
        is OffsetSettingUnit -> primitive(element)?.longOrNull?.let { unit.save(Offset(it)); true } ?: false
        is ParcelableSettingUnit<*> -> {
            val obj = element as? JsonObject ?: return false
            val x = obj["xPercent"]?.let { (it as? JsonPrimitive)?.intOrNull } ?: return false
            val y = obj["yPercent"]?.let { (it as? JsonPrimitive)?.intOrNull } ?: return false
            @Suppress("UNCHECKED_CAST")
            val hotspotUnit = unit as? ParcelableSettingUnit<CursorHotspot> ?: return false
            hotspotUnit.save(CursorHotspot(xPercent = x, yPercent = y))
            true
        }
        else -> false
    }

    private fun primitive(element: JsonElement): JsonPrimitive? =
        (element as? JsonPrimitive)?.takeIf { it !is JsonNull }
}

data class SettingsApplyResult(
    val applied: Int,
    val skipped: Int,
    val unknown: List<String>
)
