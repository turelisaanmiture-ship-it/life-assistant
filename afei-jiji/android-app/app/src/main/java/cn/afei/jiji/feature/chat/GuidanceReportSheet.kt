package cn.afei.jiji.feature.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.afei.jiji.ai.*
import cn.afei.jiji.app.*
import cn.afei.jiji.data.local.GuidanceSession
import cn.afei.jiji.feature.account.AppSheet
import kotlinx.serialization.json.Json

@Composable fun GuidanceReportSheet(value: GuidanceSession, close: () -> Unit) {
    val sources = Json.decodeFromString<List<WebSource>>(value.sourcesJson)
    val findings = Json.decodeFromString<List<ResearchFinding>>(value.findingsJson)
    val uri = LocalUriHandler.current
    AppSheet("方案讨论与资料", close) {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text(when (value.stage) { "clarifying" -> "了解你的需求"; "research" -> "查阅相关资料"; "proposal" -> "方案待你确认"; "active" -> "方案已保存"; "closed" -> "讨论已结束"; else -> "建议与方案讨论" }, color = Forest)
                Text("这里保存这次讨论的概要和资料。建议可继续完善；网页后续更新以原网页为准。", color = Muted, fontSize = 12.sp)
            }
            if (value.summary.isNotBlank()) item { Surface(shape = MaterialTheme.shapes.medium) { Column(Modifier.fillMaxWidth().padding(14.dp)) {
                Text("讨论概要", color = Forest); Text(value.summary, modifier = Modifier.padding(top = 6.dp)); Text("包含待确认的方案假设", color = Muted, fontSize = 12.sp)
            } } }
            items(findings) { finding ->
                val assessed = runCatching { WebEvidence.assess(finding, sources) }.getOrNull()
                Surface(shape = MaterialTheme.shapes.medium) { Column(Modifier.fillMaxWidth().padding(14.dp)) {
                    Text(finding.claim)
                    Text(when (assessed?.status) { "compared" -> "不同机构资料已对照 · 模型判断一致"; "mixed" -> "资料存在分歧"; else -> "依据不足或需重新核对" }, color = Muted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 7.dp))
                    finding.evidence.forEach { quote -> Text("${quote.sourceId}：${quote.quote}", fontSize = 12.sp, color = Muted, modifier = Modifier.padding(top = 4.dp)) }
                } }
            }
            if (sources.isEmpty()) item { Text("尚未读取公开资料。", color = Muted) }
            items(sources, key = { it.id }) { source -> Surface(shape = MaterialTheme.shapes.medium) { Column(Modifier.fillMaxWidth().padding(14.dp)) {
                Text("${source.id} · ${source.title}", color = Forest)
                Text(WebEvidence.authorityLabel(source) + " · " + when { source.abstractOnly -> "论文摘要"; source.read -> "已读取内容"; source.retrievedAt == 0L -> "机构入口，尚未读取"; else -> "搜索摘要，尚未读正文" }, color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 5.dp))
                source.published?.takeIf { it.isNotBlank() }?.let { Text("资料日期：$it", color = Muted, fontSize = 12.sp) }
                if (source.retrievedAt > 0) Text("获取：${timeText(source.retrievedAt)}", color = Muted, fontSize = 12.sp)
                if (source.excerpt.isNotBlank()) Text(source.excerpt, fontSize = 12.sp, modifier = Modifier.padding(top = 7.dp))
                if (source.truncated) Text("只读取了部分内容", color = Muted, fontSize = 12.sp)
                TextButton(onClick = { uri.openUri(WebEvidence.url(source.url).toString()) }) { Text("查看原网页", fontSize = 12.sp) }
            } } }
        }
    }
}
