package cn.afei.jiji.feature.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.afei.jiji.ai.ReadSource
import cn.afei.jiji.app.*
import cn.afei.jiji.data.local.*
import cn.afei.jiji.feature.account.AppSheet

@Composable fun SourceChoices(sources: List<ReadSource>, records: Map<Pair<String, String>, BusinessRecord>, select: (ReadSource) -> Unit, close: () -> Unit) {
    AppSheet("本轮参考来源", close) {
        Text("最多列出20项本轮查询或提供过的背景，不代表每条都被用于回答。", color = Muted)
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 12.dp)) {
            items(sources) { source -> TextButton(onClick = { select(source) }, modifier = Modifier.fillMaxWidth()) { Column(Modifier.fillMaxWidth()) {
                Text(recordModuleLabel(source.module), color = Forest)
                Text(if (source.id == null) "${source.from} 至 ${source.until} · 统计明细" else records[source.module to source.id]?.label?.take(100) ?: "查看原记录")
            } } }
        }
    }
}

@Composable fun SourceInspectionSheet(value: SourceInspection, open: (BusinessRecord) -> Unit, close: () -> Unit) {
    AppSheet(value.title, close) {
        Text(value.explanation, color = Muted)
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(value.records, key = { it.kind + it.meta.id }) { record -> Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) { Column(Modifier.padding(14.dp)) {
                Text(recordModuleLabel(record.kind), color = Muted)
                Text(recordText(record), modifier = Modifier.padding(vertical = 8.dp))
                Text("${timeText(record.meta.createdAt, record.meta.createdZone)} · 当前版本 ${record.meta.version}", color = Muted)
                if (record !is Message) TextButton(onClick = { open(record) }) { Text(if (record is Memory) "查看／纠正印象" else "打开当前记录") }
            } } }
            if (value.records.isEmpty()) item { EmptyState("原记录已不在当前数据中。") }
        }
    }
}
