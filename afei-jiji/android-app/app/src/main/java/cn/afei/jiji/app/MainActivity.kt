package cn.afei.jiji.app

import android.os.Bundle
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import cn.afei.jiji.feature.ledger.LedgerScreen
import cn.afei.jiji.feature.plans.PlansScreen
import cn.afei.jiji.feature.health.HealthScreen
import cn.afei.jiji.feature.notes.NoteEditorHost
import cn.afei.jiji.feature.chat.ChatScreen
import cn.afei.jiji.feature.chat.VoiceControllerFactory
import cn.afei.jiji.feature.chat.DefaultVoiceControllerFactory
import cn.afei.jiji.feature.chat.VoiceOverlayState
import cn.afei.jiji.feature.chat.VoiceRecordingOverlay
import cn.afei.jiji.feature.search.SearchSheet
import cn.afei.jiji.feature.account.AccountScreen
import cn.afei.jiji.feature.account.AccountOverlays
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import cn.afei.jiji.domain.WriteGate
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.serialization.Serializable
import javax.inject.Inject

@Serializable enum class MainTab(val label: String) : NavKey { LEDGER("记账"), PLAN("计划"), AI("AI 管家"), HEALTH("健康"), ME("我的") }

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val openRecord = MutableStateFlow<Pair<String, String>?>(null)
    @Inject lateinit var gate: WriteGate
    @Inject lateinit var ticker: DateTicker
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        readOpenIntent(intent)
        enableEdgeToEdge()
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { while (true) { ticker.refresh(); delay(30_000) } } }
        setContent { AfeiTheme { val ready by gate.ready.collectAsStateWithLifecycle(); val error by gate.error.collectAsStateWithLifecycle()
            if (!ready) Box(Modifier.fillMaxSize().background(Paper).safeDrawingPadding()) { Text(error ?: "正在打开啊飞记记…", Modifier.padding(24.dp)) }
            else { val opening by openRecord.collectAsStateWithLifecycle(); MainNavigation(opening = opening, consumed = { openRecord.value = null; intent.removeExtra("openKind"); intent.removeExtra("openId") }) }
        } }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); readOpenIntent(intent) }
    private fun readOpenIntent(intent: Intent) { val kind = intent.getStringExtra("openKind"); val id = intent.getStringExtra("openId"); if (kind in setOf("plan", "quota") && id != null) openRecord.value = kind!! to id }
}

val Forest = Color(0xFF365F49)
val Paper = Color(0xFFF8F9F5)
val Ink = Color(0xFF26372E)
val Muted = Color(0xFF63725F)
val Soft = Color(0xFFEAF0E3)

@Composable fun AfeiTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = lightColorScheme(primary = Forest, onPrimary = Color.White, primaryContainer = Soft, onPrimaryContainer = Forest,
        background = Paper, surface = Color.White, onSurface = Ink, onSurfaceVariant = Muted,
        onBackground = Ink, secondary = Forest, secondaryContainer = Soft, onSecondaryContainer = Forest,
        outline = Color(0xFFDCE4D3), outlineVariant = Color(0xFFEDF0E9), surfaceContainerHighest = Color(0xFFE8EDDF)),
        typography = Typography(bodyMedium = androidx.compose.ui.text.TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
            titleLarge = androidx.compose.ui.text.TextStyle(fontSize = 24.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
            labelSmall = androidx.compose.ui.text.TextStyle(fontSize = 12.sp)), content = content)
}

@Composable fun MainNavigation(shell: ShellViewModel = hiltViewModel(), opening: Pair<String, String>? = null, consumed: () -> Unit = {},
    ledger: LedgerViewModel = hiltViewModel(), plans: PlansViewModel = hiltViewModel(), notes: NotesViewModel = hiltViewModel(),
    health: HealthViewModel = hiltViewModel(), chat: ChatViewModel = hiltViewModel(), account: AccountViewModel = hiltViewModel(),
    voiceControllerFactory: VoiceControllerFactory = DefaultVoiceControllerFactory) {
    val backStack = rememberNavBackStack(MainTab.AI)
    var accountPage by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var searchOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var voiceOverlay by remember { mutableStateOf<VoiceOverlayState?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val editorOpen by remember(ledger, plans, notes, health, chat) {
        combine(ledger.editor.map { it != null }.distinctUntilChanged(), plans.editor.map { it != null }.distinctUntilChanged(),
            notes.editing.map { it != null }.distinctUntilChanged(), health.editor.map { it != null }.distinctUntilChanged(),
            chat.editor.map { it != null }.distinctUntilChanged()) { a, b, c, d, e -> a || b || c || d || e }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)
    var handledOpening by remember { mutableStateOf<Pair<String, String>?>(null) }
    LaunchedEffect(Unit) {
        val initial = shell.settingsStore.read().defaultPage
        val tab = MainTab.entries.firstOrNull { it.name.lowercase() == initial } ?: MainTab.AI
        if (opening == null) { backStack.clear(); backStack.add(tab) }
    }
    LaunchedEffect(opening, editorOpen, accountPage) {
        if (opening == null) { handledOpening = null; return@LaunchedEffect }
        if (handledOpening == opening) return@LaunchedEffect
        if (editorOpen || accountPage != null) { shell.notices.show("先收起当前编辑，输入仍保留；随后打开提醒记录"); return@LaunchedEffect }
        opening.let { (kind, id) ->
        val record = shell.record(kind, id)
        handledOpening = opening
        if (record?.meta?.deletedAt == null && record != null) {
            backStack.clear(); backStack.add(if (kind == "plan") MainTab.PLAN else MainTab.LEDGER)
            if (kind == "plan") plans.edit(record) else ledger.edit(record)
        } else shell.notices.show("这条提醒对应的记录已经移除")
        consumed()
    } }
    LaunchedEffect(Unit) { shell.notices.events.collectLatest { notice ->
        val result = snackbar.showSnackbar(notice.text, actionLabel = notice.undo?.let { "撤销" }, withDismissAction = true)
        if (result == SnackbarResult.ActionPerformed) notice.undo?.let(shell::undo)
    } }
    Box(Modifier.fillMaxSize()) {
    Scaffold(containerColor = Paper, snackbarHost = { SnackbarHost(snackbar) }, bottomBar = {
        Row(Modifier.fillMaxWidth().graphicsLayer { alpha = if (voiceOverlay == null) 1f else 0f }
            .then(if (voiceOverlay != null) Modifier.clearAndSetSemantics { } else Modifier).background(Color.White).navigationBarsPadding()) {
            MainTab.entries.forEach { tab ->
                val selected = backStack.last() == tab
                Column(Modifier.weight(1f).heightIn(min = 72.dp).semantics { contentDescription = "打开${tab.label}" }.clickable(enabled = voiceOverlay == null, role = androidx.compose.ui.semantics.Role.Tab) { backStack.clear(); backStack.add(tab) }.padding(top = 7.dp), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                    val icon = when (tab) { MainTab.LEDGER -> "ledger"; MainTab.PLAN -> "plan"; MainTab.AI -> "ai"; MainTab.HEALTH -> "health"; MainTab.ME -> "me" }
                    if (tab == MainTab.AI) Box(Modifier.size(34.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
                        val shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp)
                        Box(Modifier.requiredSize(49.dp).offset(y = (-7).dp).background(if (selected) Forest else Soft, shape).border(4.dp, Paper, shape), contentAlignment = androidx.compose.ui.Alignment.Center) { SketchIcon(icon, Modifier.size(25.dp), if (selected) Color.White else Forest) }
                    }
                    else Box(Modifier.height(34.dp), contentAlignment = androidx.compose.ui.Alignment.Center) { SketchIcon(icon, Modifier.size(21.dp), if (selected) Forest else Muted) }
                    Text(tab.label, color = if (selected) Forest else Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
    }) { padding ->
        NavDisplay(backStack = backStack, modifier = Modifier.padding(padding), onBack = { if (backStack.last() != MainTab.AI) { backStack.clear(); backStack.add(MainTab.AI) } },
            entryProvider = { key -> NavEntry(key) { holder.SaveableStateProvider((key as MainTab).name) { when (key) {
                MainTab.LEDGER -> LedgerScreen(ledger, { searchOpen = true })
                MainTab.PLAN -> PlansScreen(plans, notes, { searchOpen = true })
                MainTab.HEALTH -> HealthScreen(health, { searchOpen = true })
                MainTab.AI -> ChatScreen(chat, { accountPage = "memory" }, { notes.open(it) }, { searchOpen = true },
                    onVoiceOverlay = { voiceOverlay = it }, voiceControllerFactory = voiceControllerFactory,
                    inputActive = accountPage == null && !searchOpen && !editorOpen && backStack.last() == MainTab.AI)
                MainTab.ME -> AccountScreen(account, { searchOpen = true }) { accountPage = it }
            } } } })
    }
    AccountOverlays(account, accountPage) { accountPage = null }
    if (searchOpen) SearchSheet(account, { searchOpen = false; notes.open(it) }, { searchOpen = false; accountPage = "memory" }) { searchOpen = false; account.closeEditor() }
    NoteEditorHost(notes)
    VoiceRecordingOverlay(voiceOverlay)
    }
}
