package cn.afei.jiji.feature.account

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.afei.jiji.app.*
import cn.afei.jiji.data.settings.AppSettings

@OptIn(ExperimentalLayoutApi::class)
@Composable fun ApiSheet(vm: AccountViewModel, settings: AppSettings, close: () -> Unit) {
    var provider by rememberSaveable { mutableStateOf(settings.provider) }
    var base by rememberSaveable { mutableStateOf(settings.apiBase) }
    var model by rememberSaveable { mutableStateOf(settings.model) }
    var smartModel by rememberSaveable { mutableStateOf(settings.smartModel) }
    // Credentials stay out of saved instance state, ordinary settings and logs.
    var key by remember { mutableStateOf("") }
    var modules by remember { mutableStateOf(settings.allowedModules) }
    var permissionsOpen by rememberSaveable { mutableStateOf(false) }
    var modelsOpen by remember { mutableStateOf(false) }
    var smartModelsOpen by remember { mutableStateOf(false) }
    val busy by vm.busy.collectAsStateWithLifecycle()
    val state by vm.apiSetup.collectAsStateWithLifecycle()
    val hasKey by vm.hasKey.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val saving = "api-save" in busy
    val moduleLabels = listOf("ledger" to "记账", "plan" to "计划", "note" to "小字条", "measurement" to "健康测量", "profile" to "健康资料", "quota" to "配额", "memory" to "记忆")
    fun draft() = ApiDraft(provider, base, model, key, modules, smartModel)
    fun finishInput() { focus.clearFocus(); keyboard?.hide() }
    DisposableEffect(vm) { vm.resetApiSetup(); onDispose { vm.resetApiSetup() } }
    AppSheet("AI 服务接入", close, footer = {
        Button(onClick = { finishInput(); vm.saveApi(draft()) { key = ""; close() } }, enabled = state.connected && !state.running && !saving, modifier = Modifier.fillMaxWidth()) {
            Text(if (saving) "正在保存…" else "保存配置")
        }
    }) { Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ChoiceRow(listOf("deepseek" to "DeepSeek", "custom" to "自定义兼容接口"), provider) {
            if (!saving) { provider = it; if (it == "deepseek") base = "https://api.deepseek.com"; vm.resetApiSetup() }
        }
        OutlinedTextField(base, { base = it; vm.resetApiSetup() }, Modifier.fillMaxWidth().semantics { contentDescription = "服务地址 URL" }, enabled = !saving,
            label = { Text("服务地址 URL", fontSize = 14.sp) }, singleLine = true, shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false), textStyle = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(key, { key = it; vm.resetApiSetup() }, Modifier.fillMaxWidth().semantics { contentDescription = "API 密钥 Key" }, enabled = !saving,
            label = { Text("API 密钥 Key", fontSize = 14.sp) }, placeholder = { Text(if (hasKey && base.trimEnd('/') == settings.apiBase) "已加密保存，留空使用现有密钥" else "粘贴自己的密钥", fontSize = 12.sp) },
            singleLine = true, shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp), visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false), textStyle = MaterialTheme.typography.bodyMedium)
        Text("地址填服务根地址，可含 /v1。点击下方按钮后自动测试流式回复和工具调用，可能消耗少量额度；测试不读取本地记录。", fontSize = 12.sp, color = Muted, lineHeight = 17.sp)
        OutlinedButton(onClick = { finishInput(); vm.fetchModels(draft()) { model = it } }, enabled = !state.running && !saving, modifier = Modifier.fillMaxWidth()) {
            if (state.running) { CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)) }
            Text(if (state.running) "正在连接并测试…" else "获取模型列表并测试连接", fontSize = 16.sp)
        }
        state.message?.let { message -> Surface(color = if (state.failed) MaterialTheme.colorScheme.errorContainer else Soft, shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite; contentDescription = "连接状态" }) {
            Text(message, fontSize = 14.sp, lineHeight = 24.sp, color = if (state.failed) MaterialTheme.colorScheme.onErrorContainer else Forest, modifier = Modifier.padding(12.dp))
        } }
        Text("日常模型", fontSize = 14.sp, color = Muted)
        Box {
            OutlinedButton(onClick = { finishInput(); modelsOpen = true }, enabled = state.models.isNotEmpty() && !saving, modifier = Modifier.fillMaxWidth().semantics { contentDescription = "选择模型" }) {
                Text(model.ifBlank { "获取列表后选择模型" }, fontSize = 16.sp, modifier = Modifier.weight(1f)); ReiconIcon("down", Modifier.size(16.dp))
            }
            DropdownMenu(modelsOpen, { modelsOpen = false }) { state.models.forEach { name ->
                DropdownMenuItem(text = { Text(name, fontSize = 16.sp) }, modifier = Modifier.semantics { contentDescription = "选择模型 $name" }, onClick = {
                    modelsOpen = false
                    if (name != model || !state.connected) { model = name; vm.selectApiModel(draft()) }
                })
            } }
        }
        Text("智能模型", fontSize = 14.sp, color = Muted)
        Box {
            OutlinedButton(onClick = { finishInput(); smartModelsOpen = true }, enabled = state.models.isNotEmpty() && !saving, modifier = Modifier.fillMaxWidth().semantics { contentDescription = "选择智能模型" }) {
                Text(smartModel.ifBlank { "沿用日常模型" }, fontSize = 16.sp, modifier = Modifier.weight(1f)); ReiconIcon("down", Modifier.size(16.dp))
            }
            DropdownMenu(smartModelsOpen, { smartModelsOpen = false }) {
                DropdownMenuItem(text = { Text("沿用日常模型", fontSize = 16.sp) }, onClick = {
                    smartModelsOpen = false; smartModel = ""; vm.selectApiModel(draft())
                })
                state.models.forEach { name -> DropdownMenuItem(text = { Text(name, fontSize = 16.sp) }, modifier = Modifier.semantics { contentDescription = "智能模型 $name" }, onClick = {
                    smartModelsOpen = false
                    if (name != smartModel || !state.connected) { smartModel = name; vm.selectApiModel(draft()) }
                }) }
            }
        }
        Text("开启输入栏的智能后使用智能模型，并在兼容接口上开启思考。可选择推理能力更强的模型；默认沿用日常模型，实际能力取决于所选服务。", fontSize = 12.sp, color = Muted, lineHeight = 17.sp)
        TextButton(onClick = { permissionsOpen = !permissionsOpen }, enabled = !saving, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text("允许管家读取和操作", fontSize = 16.sp)
                Text(if (settings.fullAccess) "完整权限已开启，可操作全部业务记录" else moduleLabels.filter { it.first in modules }.joinToString("、") { it.second }.ifBlank { "仅聊天，不读取本地记录" }, fontSize = 12.sp, color = Muted)
            }
            Text(if (permissionsOpen) "收起" else "设置", fontSize = 12.sp)
        }
        if (permissionsOpen) {
            moduleLabels.forEach { (code, label) -> Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = !saving) { modules = if (code in modules) modules - code else modules + code }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(code in modules, { modules = if (it) modules + code else modules - code }, enabled = !saving); Text(label, fontSize = 16.sp)
            } }
            if (hasKey) FlowRow {
                TextButton(onClick = { key = ""; vm.clearKey() }, enabled = !saving && "api-clear" !in busy) { Text("移除本机密钥", fontSize = 12.sp) }
                if (settings.externalAiAcknowledged) TextButton(onClick = { vm.resetApiSetup(); vm.updateSettings { it.copy(externalAiAcknowledged = false) }; key = ""; close() }, enabled = !saving) { Text("停用 AI 接入", fontSize = 12.sp) }
            }
        }
        Text("输入栏可切换完整权限：开启后，明确的修改和回收直接执行，支持恢复或撤销；记忆仍由记忆开关控制。在此更改单独模块授权并保存，会关闭完整权限并采用你的选择。保存即确认：聊天及获准的必要记录会发送至上述服务商，可能计费；密钥仅在本机加密保存。", fontSize = 12.sp, color = Muted, lineHeight = 17.sp)
        Spacer(Modifier.height(14.dp))
    } }
}
