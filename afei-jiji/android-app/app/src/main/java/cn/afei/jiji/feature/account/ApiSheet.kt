package cn.afei.jiji.feature.account

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.afei.jiji.app.*
import cn.afei.jiji.data.settings.AppSettings

@Composable fun ApiSheet(vm: AccountViewModel, settings: AppSettings, close: () -> Unit) {
    var provider by rememberSaveable { mutableStateOf(settings.provider) }
    var base by rememberSaveable { mutableStateOf(settings.apiBase) }
    var model by rememberSaveable { mutableStateOf(settings.model) }
    // Credentials intentionally stay out of saved instance state and text persistence.
    var key by remember { mutableStateOf("") }
    var modules by remember { mutableStateOf(settings.allowedModules) }
    var acknowledged by rememberSaveable { mutableStateOf(settings.externalAiAcknowledged) }
    val busy by vm.busy.collectAsStateWithLifecycle()
    val models by vm.modelNames.collectAsStateWithLifecycle()
    val status by vm.apiStatus.collectAsStateWithLifecycle()
    val hasKey by vm.hasKey.collectAsStateWithLifecycle()
    fun draft() = ApiDraft(provider, base, model, key, modules, acknowledged)
    AppSheet("AI 服务接入", close) { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(13.dp)) {
        ChoiceRow(listOf("deepseek" to "DeepSeek", "custom" to "自定义兼容接口"), provider) { provider = it; if (it == "deepseek") base = "https://api.deepseek.com"; acknowledged = false }
        Field("HTTPS 服务地址", base, { base = it; acknowledged = false }, placeholder = "https://api.example.com/v1")
        Text("填写根地址，可含 /v1。密钥只用于保存时绑定的这个完整地址；改地址后需要重新填写。", fontSize = 10.sp, color = Muted)
        OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth(), label = { Text("API 密钥", fontSize = 11.sp) }, placeholder = { Text(if (hasKey && base == settings.apiBase) "已加密保存，留空保留" else "填写自己的密钥", fontSize = 11.sp) }, singleLine = true, visualTransformation = PasswordVisualTransformation(), textStyle = MaterialTheme.typography.bodyMedium)
        Row(verticalAlignment = Alignment.CenterVertically) { Text("模型", fontSize = 12.sp, modifier = Modifier.weight(1f)); TextButton(onClick = { vm.fetchModels(draft()) }, enabled = "api-probe" !in busy) { Text("获取模型列表", fontSize = 10.sp) } }
        Field("准确的模型名称", model, { model = it }, placeholder = "按服务商实际提供的名称填写")
        if (models.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) { models.forEach { name -> FilterChip(model == name, { model = name }, label = { Text(name, fontSize = 10.sp) }) } }
        Text("允许管家读取和操作", fontSize = 12.sp)
        listOf("ledger" to "记账", "plan" to "计划", "note" to "小字条", "measurement" to "健康测量", "profile" to "健康资料", "quota" to "配额", "memory" to "印象").forEach { (code, label) ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { modules = if (code in modules) modules - code else modules + code }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(code in modules, { modules = if (it) modules + code else modules - code }); Text(label, fontSize = 12.sp)
            }
        }
        Surface(color = Soft) { Column(Modifier.padding(13.dp)) {
            Text("使用自己的服务与额度", fontSize = 12.sp)
            Text("发送时会把本次聊天、有限的近期上下文，以及任务需要且已授权的记录与有效印象发送给所选服务商。健康资料只有授权后才可外发。服务商可能计费，数据处理由服务商负责。", fontSize = 11.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 6.dp))
            Row(Modifier.fillMaxWidth().clickable { acknowledged = !acknowledged }, verticalAlignment = Alignment.CenterVertically) { Checkbox(acknowledged, { acknowledged = it }); Text("我了解并同意上述外发范围", fontSize = 11.sp) }
        } }
        status?.let { Text(it, fontSize = 11.sp, color = Forest) }
        Text("“测试连接与工具”会向所选模型发送一条很短的测试请求，可能消耗额度，不写入业务数据。", fontSize = 10.sp, color = Muted)
        OutlinedButton(onClick = { vm.probe(draft()) }, enabled = "api-probe" !in busy) { Text(if ("api-probe" in busy) "正在测试…" else "测试连接与工具", fontSize = 12.sp) }
        Button(onClick = { vm.saveApi(draft()) { key = ""; close() } }, enabled = "api-save" !in busy) { Text("保存配置") }
        Row { TextButton(onClick = vm::clearKey) { Text("移除本机密钥", fontSize = 11.sp) }; TextButton(onClick = { vm.updateSettings { it.copy(externalAiAcknowledged = false) }; key = ""; close() }) { Text("停用 AI 接入", fontSize = 11.sp) } }
        Spacer(Modifier.height(22.dp))
    } }
}
