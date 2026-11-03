package cn.afei.jiji.feature.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import cn.afei.jiji.app.*
import cn.afei.jiji.data.local.*
import cn.afei.jiji.feature.account.AppSheet

@Composable fun SearchSheet(vm: AccountViewModel, onNote: (Note) -> Unit, onMemory: () -> Unit, close: () -> Unit) {
    val query by vm.searchQuery.collectAsStateWithLifecycle()
    val rows = vm.search.collectAsLazyPagingItems()
    val editor by vm.editor.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    if (editor != null) { RecordEditor(editor, busy, vm::save, vm::delete, vm::closeEditor); return }
    AppSheet("全局搜索", close) {
        Field("搜索记录", query, { vm.searchQuery.value = it.take(200) }, placeholder = "标题、正文、分类、日期或金额")
        Text("只在本机查找，不调用 AI。", color = Muted, modifier = Modifier.padding(vertical = 10.dp))
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (query.isBlank()) item { EmptyState("输入关键词，查找账目、计划、字条、健康、配额和有效印象。") }
            else if (rows.itemCount == 0 && rows.loadState.refresh is LoadState.NotLoading) item { EmptyState("没有找到相关记录。已删除的内容可到回收站查找。") }
            items(rows.itemCount, key = rows.itemKey { it.kind + ":" + it.id }) { index -> rows[index]?.let { hit ->
                Surface(Modifier.fillMaxWidth().padding(vertical = 5.dp).clickable { vm.openSearchHit(hit) { record -> when (record) { is Note -> onNote(record); is Memory -> onMemory(); else -> vm.edit(record) } } }, shape = MaterialTheme.shapes.medium) {
                    Column(Modifier.padding(14.dp)) {
                        Text(recordModuleLabel(hit.kind), color = Muted, style = MaterialTheme.typography.labelMedium)
                        Text(hit.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 5.dp))
                        Text(hit.preview, modifier = Modifier.padding(top = 5.dp))
                    }
                }
            } }
            if (rows.loadState.refresh is LoadState.Loading || rows.loadState.append is LoadState.Loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (rows.loadState.refresh is LoadState.Error || rows.loadState.append is LoadState.Error) item { TextButton(onClick = { rows.retry() }) { Text("重新读取搜索结果") } }
        }
    }
}
