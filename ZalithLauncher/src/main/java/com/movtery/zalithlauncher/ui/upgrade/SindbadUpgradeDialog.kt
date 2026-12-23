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

package com.movtery.zalithlauncher.ui.upgrade

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.movtery.zalithlauncher.R
import com.movtery.zalithlauncher.ui.components.AppDialog
import com.movtery.zalithlauncher.ui.components.MarkdownView
import com.movtery.zalithlauncher.ui.components.defaultRichTextStyle
import com.movtery.zalithlauncher.ui.components.rememberDialogMaxHeight
import com.movtery.zalithlauncher.ui.components.verticalScrollWithBar
import com.movtery.zalithlauncher.ui.theme.cardColor
import com.movtery.zalithlauncher.ui.theme.onCardColor
import com.movtery.zalithlauncher.upgrade.SindbadRelease
import com.movtery.zalithlauncher.utils.formatDate

/**
 * 新版本提示：只说明版本和官方发布页，不下载、不安装。
 *
 * 发布页链接已在 [SindbadRelease.parse] 里校验过（本仓库、同标签、https），
 * 这里不再接受别的地址。
 */
@Composable
fun SindbadUpgradeDialog(
    release: SindbadRelease.Release,
    onDismissRequest: () -> Unit,
    onIgnored: () -> Unit,
    onOpenReleasePage: (String) -> Unit
) {
    val dateText = remember(release.publishedAt) {
        runCatching {
            formatDate(input = release.publishedAt)
        }.getOrNull()
    }
    val versionLine = stringResource(R.string.upgrade_version_change, release.versionName)
    val dateLine = if (dateText.isNullOrBlank()) {
        null
    } else {
        stringResource(R.string.upgrade_version_create_at, dateText)
    }
    val notes = remember(release.notes) { SindbadRelease.plainNotes(release.notes) }
    val markdownBody = buildString {
        append(versionLine)
        if (dateLine != null) {
            append("  \n")
            append(dateLine)
        }
        if (notes.isNotBlank()) {
            append("  \n\n")
            append(notes)
        }
    }

    AppDialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            usePlatformDefaultWidth = false
        )
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth(0.65f)
                .heightIn(max = rememberDialogMaxHeight())
                .fillMaxHeight(),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(all = 6.dp)
                    .heightIn(max = (maxHeight - 12.dp).coerceAtMost(rememberDialogMaxHeight()))
                    .wrapContentHeight(),
                shape = MaterialTheme.shapes.extraLarge,
                color = cardColor(false),
                contentColor = onCardColor(),
                shadowElevation = 3.dp
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        modifier = Modifier
                            .padding(horizontal = 16.dp)
                            .padding(top = 16.dp),
                        text = stringResource(R.string.upgrade_new)
                    )

                    CompositionLocalProvider(
                        LocalUriHandler provides object : UriHandler {
                            override fun openUri(uri: String) {
                                //发布说明只作为文字显示：远端内容不能自己带来跳转目标，
                                //唯一能打开的地址是下面按钮给的那个已校验的发布页
                            }
                        }
                    ) {
                        MarkdownView(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .padding(horizontal = 20.dp)
                                .verticalScrollWithBar(rememberScrollState()),
                            content = markdownBody,
                            richTextStyle = defaultRichTextStyle(),
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .padding(bottom = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Spacer(Modifier.weight(1f))

                        FilledTonalButton(
                            onClick = {
                                onIgnored()
                                onDismissRequest()
                            }
                        ) {
                            Text(text = stringResource(R.string.generic_ignore))
                        }

                        Button(
                            onClick = {
                                onOpenReleasePage(release.pageUrl)
                                onDismissRequest()
                            }
                        ) {
                            Text(text = stringResource(R.string.upgrade_open_release))
                        }
                    }
                }
            }
        }
    }
}
