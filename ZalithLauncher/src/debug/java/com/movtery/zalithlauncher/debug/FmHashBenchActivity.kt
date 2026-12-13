package com.movtery.zalithlauncher.debug

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/**
 * 调试版的指纹基准测试入口：装好调试包后从桌面图标打开，点一下就能看到
 * Kotlin 路径和本地路径在同一个文件集上的耗时对比。
 */
class FmHashBenchActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    FmHashBenchScreen()
                }
            }
        }
    }
}

@Composable
private fun FmHashBenchScreen() {
    var running by remember { mutableStateOf(false) }
    var output by remember { mutableStateOf("اضغط تشغيل لبدء القياس") }
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Button(
            enabled = !running,
            onClick = {
                running = true
                output = "جارٍ القياس…"
                scope.launch {
                    val lines = runCatching {
                        FmHashBench.run { text -> output = text }
                    }.getOrElse { throwable ->
                        listOf("failed: ${throwable.stackTraceToString()}")
                    }
                    output = lines.joinToString("\n")
                    running = false
                }
            }
        ) {
            Text("Run benchmark")
        }

        Text(
            text = output,
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp
        )
    }
}
