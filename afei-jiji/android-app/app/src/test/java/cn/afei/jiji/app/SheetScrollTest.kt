package cn.afei.jiji.app

import android.app.Application
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import cn.afei.jiji.data.local.*
import cn.afei.jiji.domain.PlanStep
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import java.io.File
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w393dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class SheetScrollTest {
    @get:Rule val compose = createComposeRule()

    private fun bounds(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
    private fun settle() { compose.mainClock.advanceTimeBy(600); compose.waitForIdle() }
    private fun assertStationary(before: Rect, after: Rect, label: String) {
        assertTrue("$label moved while scrolling: $before -> $after", abs(before.top - after.top) <= 1f && abs(before.bottom - after.bottom) <= 1f)
    }
    private fun capture(name: String) {
        compose.waitForIdle()
        val dir = File(System.getProperty("afei.ui.captureDirectory")); dir.mkdirs()
        File(dir, "$name.png").outputStream().use { compose.onNodeWithTag("sheet-frame").captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun holdBoundaryDrag(downward: Boolean, tag: String = "sheet-test-content") {
        val node = compose.onNodeWithTag(tag)
        node.performTouchInput {
            down(Offset(width * .5f, height * .5f))
            moveBy(Offset(0f, if (downward) 24f else -24f))
            moveBy(Offset(0f, if (downward) 120f else -120f))
        }
        compose.waitForIdle()
    }
    private fun release() { compose.onNodeWithTag("sheet-frame").performTouchInput { up() }; settle() }
    private fun assertBoundaryFlingStationary(frame: Rect, footer: Rect, upward: Boolean) {
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag("sheet-test-content").performTouchInput {
                if (upward) swipeUp(durationMillis = 100) else swipeDown(durationMillis = 100)
            }
            repeat(30) {
                compose.mainClock.advanceTimeByFrame(); compose.waitForIdle()
                assertStationary(frame, bounds("sheet-frame"), "Sheet during boundary fling frame $it")
                assertStationary(footer, bounds("sheet-footer"), "Footer during boundary fling frame $it")
            }
        } finally { compose.mainClock.autoAdvance = true }
        settle()
    }

    @Test fun shortFormAtItsBottomDoesNotMoveTheSheetOrFooterDuringDrag() {
        var dismissed = false
        compose.setContent { AfeiTheme { SheetFrame("共用表单", { dismissed = true }, footer = {
            Button({}, Modifier.fillMaxWidth()) { Text("保存") }
        }) {
            Column(Modifier.fillMaxSize().testTag("sheet-test-content").verticalScroll(rememberScrollState())) {
                repeat(3) { Text("表单字段 $it", Modifier.fillMaxWidth().height(56.dp)) }
            }
        } } }
        settle()
        val frame = bounds("sheet-frame"); val footer = bounds("sheet-footer")
        capture("rc22-short-before-drag")
        holdBoundaryDrag(downward = true)
        val draggedFrame = bounds("sheet-frame"); val draggedFooter = bounds("sheet-footer")
        capture("rc22-short-during-drag")
        release()
        assertStationary(frame, draggedFrame, "Short form sheet")
        assertStationary(footer, draggedFooter, "Save footer")
        assertFalse("Boundary drag dismissed the form", dismissed)
        compose.onNodeWithText("保存").assertIsDisplayed()
        compose.onNodeWithContentDescription("关闭共用表单").performClick()
        assertTrue(dismissed)
    }

    @Test fun scrollableListAtEitherEdgeKeepsTheSheetAndFooterFixed() {
        var dismissed = false
        lateinit var listState: androidx.compose.foundation.lazy.LazyListState
        compose.setContent { AfeiTheme { SheetFrame("长列表", { dismissed = true }, footer = {
            Button({}, Modifier.fillMaxWidth()) { Text("确认") }
        }) {
            val state = rememberLazyListState()
            SideEffect { listState = state }
            LazyColumn(Modifier.fillMaxSize().testTag("sheet-test-content"), state = state) {
                items(60) { index -> Text("列表项目 $index", Modifier.fillMaxWidth().height(56.dp)) }
            }
        } } }
        settle()
        val frame = bounds("sheet-frame"); val footer = bounds("sheet-footer")
        compose.onNodeWithTag("sheet-test-content").performScrollToIndex(59); settle()
        assertTrue(listState.firstVisibleItemIndex > 0)
        assertBoundaryFlingStationary(frame, footer, upward = true)
        holdBoundaryDrag(downward = false)
        val bottomFrame = bounds("sheet-frame"); val bottomFooter = bounds("sheet-footer")
        release()
        assertStationary(frame, bottomFrame, "List bottom sheet")
        assertStationary(footer, bottomFooter, "List bottom footer")
        compose.onNodeWithTag("sheet-test-content").performTouchInput { swipeDown(durationMillis = 180) }; settle()
        assertTrue("Content must still scroll back", listState.firstVisibleItemIndex < 59)
        compose.onNodeWithTag("sheet-test-content").performScrollToIndex(0); settle()
        assertBoundaryFlingStationary(frame, footer, upward = false)
        holdBoundaryDrag(downward = true)
        val topFrame = bounds("sheet-frame"); val topFooter = bounds("sheet-footer")
        capture("rc22-list-top-during-drag")
        release()
        assertFalse(dismissed)
        assertStationary(frame, topFrame, "List top sheet")
        assertStationary(footer, topFooter, "List top footer")
    }

    @Test @Config(qualifiers = "w393dp-h900dp-xhdpi")
    fun actualLedgerEditorKeepsInputAndSaveWorkingAfterBoundaryDrags() {
        val entry = LedgerEntry(newMeta("sheet-test", id = "entry"), LedgerType.EXPENSE, 0, "伙食", "", "2026-11-13", zoneId = "Asia/Shanghai")
        var saved: BusinessRecord? = null
        var dismissed = false
        compose.setContent { AfeiTheme { RecordEditor(entry, emptySet(), { saved = it }, {}, { dismissed = true }) } }
        settle()
        compose.onNodeWithText("金额（元）").performTextInput("12.50")
        compose.onNodeWithText("备注").performTextInput("午饭")
        compose.onNodeWithText("发生时分").performScrollTo(); settle()
        val frame = bounds("sheet-frame"); val footer = bounds("sheet-footer")
        for (downward in listOf(false, true, false)) {
            holdBoundaryDrag(downward, "sheet-content")
            val moved = bounds("sheet-frame"); val movedFooter = bounds("sheet-footer")
            release()
            assertStationary(frame, moved, "Ledger editor")
            assertStationary(footer, movedFooter, "Ledger save")
        }
        assertFalse(dismissed)
        capture("rc22-ledger-fixed-footer")
        compose.onNodeWithText("保存").assertIsDisplayed().performClick()
        val result = saved as LedgerEntry
        assertEquals(1250L, result.cents); assertEquals("午饭", result.note)
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun longPlanWithRealDoubleFontScrollsItsStepsWithoutMovingSave() {
        org.robolectric.RuntimeEnvironment.setFontScale(2f)
        try {
            val steps = (1..12).map { PlanStep("step-$it", "步骤$it", "步骤说明$it") }
            val plan = Plan(newMeta("sheet-test", id = "plan"), "整理房间", PlanKind.DAY, "2026-11-13", "2026-11-13", stepsJson = Json.encodeToString(steps))
            var saved: BusinessRecord? = null
            var dismissed = false
            compose.setContent { AfeiTheme { RecordEditor(plan, emptySet(), { saved = it }, {}, { dismissed = true }) } }
            settle()
            compose.onNodeWithText("计划内容").performTextReplacement("整理房间和书桌")
            compose.onNodeWithText("动作12说明（可选）").performScrollTo(); settle()
            compose.onNodeWithText("保存").assertIsDisplayed()
            val frame = bounds("sheet-frame"); val footer = bounds("sheet-footer")
            holdBoundaryDrag(downward = false, tag = "sheet-content")
            val bottom = bounds("sheet-frame"); val bottomFooter = bounds("sheet-footer")
            capture("rc22-plan-bottom-font2")
            release()
            assertStationary(frame, bottom, "Long plan sheet")
            assertStationary(footer, bottomFooter, "Long plan save")
            compose.onNodeWithText("计划内容").performScrollTo(); settle()
            holdBoundaryDrag(downward = true, tag = "sheet-content")
            val top = bounds("sheet-frame"); val topFooter = bounds("sheet-footer")
            release()
            assertStationary(frame, top, "Plan top")
            assertStationary(footer, topFooter, "Plan top save")
            assertFalse(dismissed)
            compose.onNodeWithText("保存").performClick()
            assertEquals("整理房间和书桌", (saved as Plan).title)
        } finally { org.robolectric.RuntimeEnvironment.setFontScale(1f) }
    }
}
