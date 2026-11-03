package cn.afei.jiji.feature.account

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.afei.jiji.app.*
import cn.afei.jiji.data.settings.*

@Composable fun PersonaSheet(vm: AccountViewModel, settings: AppSettings, close: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(settings.persona.name) }
    var identity by rememberSaveable { mutableStateOf(settings.persona.identity) }
    var style by rememberSaveable { mutableStateOf(settings.personality) }
    var boundaries by rememberSaveable { mutableStateOf(settings.persona.boundaries) }
    var firstUser by rememberSaveable { mutableStateOf(settings.persona.examples.getOrNull(0)?.user.orEmpty()) }
    var firstReply by rememberSaveable { mutableStateOf(settings.persona.examples.getOrNull(0)?.assistant.orEmpty()) }
    var secondUser by rememberSaveable { mutableStateOf(settings.persona.examples.getOrNull(1)?.user.orEmpty()) }
    var secondReply by rememberSaveable { mutableStateOf(settings.persona.examples.getOrNull(1)?.assistant.orEmpty()) }
    var mode by rememberSaveable { mutableStateOf(settings.contextMode) }
    val complete = (firstUser.isBlank() == firstReply.isBlank()) && (secondUser.isBlank() == secondReply.isBlank())
    AppSheet("管家的性格", close) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
            Text("先把事情记清楚，也能聊聊家常。你可以决定它的称呼和相处方式。", fontSize = 16.sp, color = Muted)
            Field("管家的名字", name, { name = it.take(20) })
            Field("它是什么样的管家", identity, { identity = it.take(160) }, singleLine = false)
            Field("希望它怎样和你说话", style, { style = it.take(2000) }, singleLine = false)
            Field("相处的分寸", boundaries, { boundaries = it.take(200) }, singleLine = false)
            Text("喜欢的回答示例（可留空）", fontSize = 16.sp)
            Text("这里只示范语气，不会当成发生过的事情。", fontSize = 12.sp, color = Muted)
            Field("示例一 · 你说", firstUser, { firstUser = it.take(100) }, singleLine = false)
            Field("示例一 · 希望它回应", firstReply, { firstReply = it.take(160) }, singleLine = false)
            Field("示例二 · 你说", secondUser, { secondUser = it.take(100) }, singleLine = false)
            Field("示例二 · 希望它回应", secondReply, { secondReply = it.take(160) }, singleLine = false)
            Text("管家模式", fontSize = 16.sp)
            ChoiceRow(listOf("economy" to "节省（默认）", "balanced" to "智能"), mode) { mode = it }
            Text(if (mode == "balanced") "带入更多近期对话和重要记忆，更完整地理解你的习惯与需求。需要建议时，先看已授权的记录、只问关键缺项，再按需联网查证，和你一起完善可执行的方案；确认后再保存计划。上下文和工具调用更多，Token消耗较高。" else "日常记事更简洁，带入较少的近期对话和个人印象；需要账目、计划或旧细节时再查，Token消耗较少。原始记录照常保留。", fontSize = 12.sp, lineHeight = 23.sp, color = Muted)
            Button(onClick = {
                val examples = listOf(PersonaExample(firstUser.trim(), firstReply.trim()), PersonaExample(secondUser.trim(), secondReply.trim())).filter { it.user.isNotBlank() && it.assistant.isNotBlank() }
                vm.updateSettings { it.copy(personality = style.trim(), persona = StewardPersona(name.trim(), identity.trim(), boundaries.trim(), examples), contextMode = mode) }
                close()
            }, enabled = name.isNotBlank() && identity.isNotBlank() && style.isNotBlank() && boundaries.isNotBlank() && complete) { Text("保存性格") }
        }
    }
}
