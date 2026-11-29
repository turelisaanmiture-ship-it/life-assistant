package cn.afei.jiji.app

import android.os.Bundle
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.unit.IntOffset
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

@Composable fun MainNavigation(shell: ShellViewModel = hiltViewModel(), opening: Pair<String, String>? = null, consumed: () -> Unit = {},
    ledger: LedgerViewModel = hiltViewModel(), plans: PlansViewModel = hiltViewModel(), notes: NotesViewModel = hiltViewModel(),
    health: HealthViewModel = hiltViewModel(), chat: ChatViewModel = hiltViewModel(), account: AccountViewModel = hiltViewModel(),
    voiceControllerFactory: VoiceControllerFactory = DefaultVoiceControllerFactory) {
    val backStack = rememberNavBackStack(MainTab.AI)
    val selectedTab = backStack.last() as MainTab
    val motionEnabled = rememberMotionEnabled()
    val tabMotionMillis = if (motionEnabled) MainTabTransitionMillis else 0
    // Remember which way the reader moved so pages slide like turning a magazine leaf.
    val turn = remember { TabTurn(selectedTab) }
    val direction = turn.update(selectedTab)
    val fabSpin = turn.spin
    val notesMode by plans.notesMode.collectAsStateWithLifecycle()
    val imeVisible = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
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
    val fab: Pair<String, () -> Unit>? = when (selectedTab) {
        MainTab.LEDGER -> "记一笔" to { ledger.newEntry() }
        MainTab.PLAN -> if (notesMode) "写一张小字条" to { notes.open(null) } else "添加计划" to { plans.newPlan() }
        MainTab.HEALTH -> "记录身体数据" to { health.newMeasurement() }
        else -> null
    }
    Box(Modifier.fillMaxSize().background(Paper).paperGrain()) {
    Scaffold(containerColor = androidx.compose.ui.graphics.Color.Transparent, contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbar) { data -> Snackbar(data, containerColor = Ink, contentColor = CardPaper, actionColor = Peach, dismissActionContentColor = CardPaper, shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)) } },
        floatingActionButton = { fab?.let { (label, action) -> AddFab(visible = !imeVisible && voiceOverlay == null && !editorOpen, description = label, spin = fabSpin, onClick = action) } }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            val overlay = voiceOverlay != null
            Column(if (overlay) Modifier.graphicsLayer { alpha = 0f }.clearAndSetSemantics { } else Modifier) {
                val headerDay by health.today.collectAsStateWithLifecycle()
                MagazineHeader(selectedTab, notesMode, collapsed = imeVisible, direction = direction, today = headerDay)
                MagazineTabs(selectedTab, enabled = !overlay, notesMode = notesMode) { tab -> if (backStack.last() != tab) { backStack.clear(); backStack.add(tab) } }
            }
            NavDisplay(backStack = backStack, modifier = Modifier.weight(1f).fillMaxWidth(), onBack = { if (backStack.last() != MainTab.AI) { backStack.clear(); backStack.add(MainTab.AI) } },
                transitionSpec = { pageTurn(direction, tabMotionMillis) },
                popTransitionSpec = { pageTurn(-1, tabMotionMillis) },
                entryProvider = { key -> NavEntry(key) { holder.SaveableStateProvider((key as MainTab).name) { when (key) {
                    MainTab.LEDGER -> LedgerScreen(ledger, { searchOpen = true })
                    MainTab.PLAN -> PlansScreen(plans, notes, { searchOpen = true })
                    MainTab.HEALTH -> HealthScreen(health, { searchOpen = true })
                    MainTab.AI -> ChatScreen(chat, { accountPage = "memory" }, { notes.open(it) }, { searchOpen = true },
                        onVoiceOverlay = { voiceOverlay = it }, voiceControllerFactory = voiceControllerFactory,
                        inputActive = accountPage == null && !searchOpen && !editorOpen && backStack.last() == MainTab.AI,
                        onOpenTab = { tab -> if (backStack.last() != tab) { backStack.clear(); backStack.add(tab) } })
                    MainTab.ME -> AccountScreen(account, { searchOpen = true }) { accountPage = it }
                } } } })
        }
    }
    AccountOverlays(account, accountPage) { accountPage = null }
    if (searchOpen) SearchSheet(account, { searchOpen = false; notes.open(it) }, { searchOpen = false; accountPage = "memory" }) { searchOpen = false; account.closeEditor() }
    NoteEditorHost(notes)
    VoiceRecordingOverlay(voiceOverlay)
    }
}

/** New page slides in a short way from the side we are heading to, the old one drifts back and fades, like a turned leaf. */
internal fun pageTurn(direction: Int, millis: Int): ContentTransform =
    if (millis == 0) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
    else (slideInHorizontally(spring(dampingRatio = .86f, stiffness = 420f, visibilityThreshold = IntOffset(1, 1))) { it / 5 * direction } + fadeIn(tween(millis, 40))) togetherWith
        (slideOutHorizontally(tween(millis)) { -it / 9 * direction } + fadeOut(tween(millis * 2 / 3)))

/** Plain holder, read during composition: which way the last tab change went and how far the add button has turned. */
private class TabTurn(var tab: MainTab) {
    var direction = 1; var spin = 0
    fun update(next: MainTab): Int {
        if (next != tab) { direction = if (next.ordinal > tab.ordinal) 1 else -1; spin += direction; tab = next }
        return direction
    }
}
