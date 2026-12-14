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

package com.movtery.zalithlauncher.game.diagnostics

import android.content.Context
import com.movtery.zalithlauncher.utils.logging.Logger
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

private const val TAG = "DecisionStore"

/**
 * 决策层对某一个版本做过的事，或者被用户按掉的一条建议。
 *
 * 现在只会写入 [State.DISMISSED]：决策层还没有被允许自己动手，
 * 所以唯一的写入路径就是用户在版本界面里按掉一条建议。
 * 等自动修改真正上线，[State.APPLIED] 的条目才会出现，撤销就是把它改回 DISMISSED
 * 并且从此不再提同一条建议。
 */
@Serializable
data class Decision(
    /** 稳定的建议标识，同一个建议只会被按掉一次 */
    val key: String,
    val versionName: String,
    /** 建议的种类，见 [DecisionEvaluator.KIND_DISABLE_MOD] 等 */
    val kind: String,
    /** 被点名的对象：模组名字，或要改的设置的当前值 */
    val subject: String = "",
    /** 支持这条建议的数字，界面用它把同一句话重新拼出来 */
    val numbers: List<Int> = emptyList(),
    /**
     * 改之前的值，撤销时写回去。
     * 没改过东西（只是被按掉的建议）时是空的。
     */
    val fromValue: String = "",
    /** 改成的值，界面用它说清楚改成了什么 */
    val toValue: String = "",
    val atMs: Long = 0,
    val state: State = State.DISMISSED
) {
    @Serializable
    enum class State {
        /** 决策层真的改过，用户可以撤销 */
        APPLIED,

        /** 用户按掉了这条建议，之后不再提 */
        DISMISSED
    }
}

/**
 * 决策记录落盘的地方。和启动记录一样放在应用私有目录，不出手机。
 */
object DecisionStore {

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    private fun file(context: Context): File {
        val dir = File(context.filesDir, "decisions").apply { mkdirs() }
        return File(dir, "decisions.json")
    }

    /** 全部记录，新的在前 */
    fun all(context: Context): List<Decision> {
        val file = file(context)
        if (!file.isFile) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(Decision.serializer()), file.readText())
        }.onFailure {
            Logger.warning(TAG, "Could not read the decisions", it)
        }.getOrDefault(emptyList()).sortedByDescending { it.atMs }
    }

    /** 某一个版本的记录，新的在前 */
    fun forVersion(context: Context, versionName: String): List<Decision> =
        all(context).filter { it.versionName == versionName }

    /**
     * 这个版本已经处理过的建议标识。
     * 决策层用它在提建议之前先闭嘴：被按掉过一次的建议不会再出现。
     */
    fun handledKeys(context: Context, versionName: String): Set<String> =
        forVersion(context, versionName).map { it.key }.toSet()

    /** 按掉一条建议：记下来，之后不再提 */
    fun dismiss(context: Context, decision: Decision) {
        val kept = all(context).filterNot {
            it.key == decision.key && it.versionName == decision.versionName
        }
        write(
            context,
            kept + decision.copy(
                state = Decision.State.DISMISSED,
                atMs = System.currentTimeMillis()
            )
        )
    }

    /**
     * 记下一个真的改了的决定，连同改之前的值。
     * 撤销靠的就是 [Decision.fromValue]。
     */
    fun applied(context: Context, decision: Decision): Decision {
        val kept = all(context).filterNot {
            it.key == decision.key && it.versionName == decision.versionName
        }
        val record = decision.copy(
            state = Decision.State.APPLIED,
            atMs = System.currentTimeMillis()
        )
        write(context, kept + record)
        return record
    }

    /**
     * 撤销一个已经应用的决定。
     *
     * 只改记录，不改设置：真正把值写回去是调用方的事，
     * 因为每种改动写回去的方式不一样（数字、改名、备份）。
     * @return 撤销之后的记录，拿不到那条记录就返回 null
     */
    fun undo(context: Context, key: String, versionName: String): Decision? {
        val decision = forVersion(context, versionName).firstOrNull {
            it.key == key && it.state == Decision.State.APPLIED
        } ?: return null
        val undone = decision.undone()
        write(context, all(context).filterNot {
            it.key == key && it.versionName == versionName
        } + undone)
        return undone
    }

    private fun write(context: Context, decisions: List<Decision>) {
        runCatching {
            file(context).writeText(
                json.encodeToString(ListSerializer(Decision.serializer()), decisions)
            )
        }.onFailure {
            Logger.error(TAG, "Could not write the decisions", it)
        }
    }
}

/**
 * 撤销之后的记录：还是同一条决定，但状态变回“不再提”，
 * 并且留着 [Decision.fromValue]，调用方拿它把设置写回去。
 */
fun Decision.undone(at: Long = System.currentTimeMillis()): Decision =
    copy(state = Decision.State.DISMISSED, atMs = at)
