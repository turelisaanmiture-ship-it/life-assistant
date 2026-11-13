package cn.afei.jiji.app

import android.app.Application
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.afei.jiji.data.local.*
import cn.afei.jiji.feature.account.SettingRow
import cn.afei.jiji.feature.ledger.LedgerRow
import cn.afei.jiji.feature.ledger.LedgerSummaryCard
import cn.afei.jiji.domain.QuotaStatus
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import java.io.File
import java.time.LocalDate
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w480dp-h900dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class UiRedesignTest {
    @get:Rule val compose = createComposeRule()

    @Test fun dateAndRangeNeverOverlapAcrossWidthsAndFontScales() {
        val width = mutableStateOf(393)
        val scale = mutableStateOf(1f)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(3f, scale.value)) {
                AfeiTheme { Box(Modifier.width(width.value.dp).testTag("date-host").padding(horizontal = 20.dp)) {
                    DateHeader("2026年11月12日", null, "上一天", "下一天", {}, {}) {
                        TextButton(onClick = {}, modifier = Modifier.testTag("range-button")) { Text("今日", fontSize = 12.sp); Spacer(Modifier.width(3.dp)); ReiconIcon("down", Modifier.size(12.dp)) }
                    }
                } }
            }
        }
        for (w in listOf(320, 360, 393, 432)) for (s in listOf(1f, 1.3f, 1.5f, 2f)) {
            compose.runOnIdle { width.value = w; scale.value = s }
            val date = bounds("date-title")
            val range = bounds("date-range")
            val host = bounds("date-host")
            assertFalse("Date/range overlap at $w dp, font $s", date.overlaps(range))
            assertEquals("Range left the date row at $w dp, font $s", date.center.y, range.center.y, 1f)
            assertEquals("Date and range group is off center", host.center.x, (date.left + range.right) / 2, 1f)
            assertContained(host, date); assertContained(host, range)
            assertTextFits("2026年11月12日", "$w dp / font $s")
            compose.onNodeWithContentDescription("上一天").assertIsDisplayed()
            compose.onNodeWithContentDescription("下一天").assertIsDisplayed()
        }
        capture("rc19-date-432-font2")
        compose.runOnIdle { width.value = 393; scale.value = 1f }
        capture("rc20-date-inline-393")
    }

    @Test fun summaryCardKeepsTheDividerAtTwoThirdsAndOnlyShowsTheQuotaOverview() {
        val width = mutableStateOf(393)
        val scale = mutableStateOf(1f)
        val configured = mutableStateOf(false)
        val status = QuotaStatus(Quota(newMeta("ui-test", id = "summary-quota"), "day", 2500, "[]", false), null, LocalDate.of(2026, 11, 13), 1400)
        compose.setContent { CompositionLocalProvider(LocalDensity provides Density(3f, scale.value)) {
            AfeiTheme { Box(Modifier.width(width.value.dp).padding(20.dp)) {
                LedgerSummaryCard(LedgerTotals(12345, 6789, 0, 0, 2), if (configured.value) status.copy(used = if (scale.value >= 1.5f) 3000 else 1400) else null,
                    balance = BalanceReadout("ui-test", if (configured.value) 8425000L else -999999999999L, 1))
            } }
        } }
        for (w in listOf(320, 393, 432)) for (s in listOf(1f, 1.3f, 1.5f, 2f)) for (hasQuota in listOf(false, true)) {
            compose.runOnIdle { width.value = w; scale.value = s; configured.value = hasQuota }
            val card = bounds("ledger-summary")
            val divider = bounds("ledger-summary-divider")
            assertEquals("Divider ratio at $w dp, font $s", card.top + card.height * 2 / 3, divider.top, 1f)
            assertContained(card, bounds("ledger-expense")); assertContained(card, bounds("ledger-income")); assertContained(card, bounds("ledger-quota-summary"))
            assertContained(card, bounds("ledger-balance"))
            compose.onNodeWithTag("ledger-expense-label").assertTextEquals("支出")
            assertTextFits("¥ 123.45", "$w dp / font $s / quota $hasQuota"); assertTextFits("¥ 67.89", "$w dp / font $s / quota $hasQuota")
            if (hasQuota) {
                assertTextFits(if (s >= 1.5f) "已花 ¥30.00" else "已花 ¥14.00", "$w dp / font $s")
                assertTextFits(if (s >= 1.5f) "超额 ¥5.00 · 120%" else "56%", "$w dp / font $s")
            }
            compose.onNodeWithText("配额截至", substring = true).assertDoesNotExist()
            compose.onNodeWithText("统计范围：", substring = true).assertDoesNotExist()
        }
        compose.runOnIdle { width.value = 320; scale.value = 2f; configured.value = true }
        capture("rc21-quota-narrow-font2")
        compose.runOnIdle { width.value = 393; scale.value = 1f }
        capture("rc20-summary-with-quota-393")
        compose.runOnIdle { configured.value = false }
        capture("rc20-summary-empty-393")
    }

    @Test fun sharedChoicesKeepEqualColumnsWithoutRoundingWraps() {
        val width = mutableStateOf(320)
        val scale = mutableStateOf(1f)
        val choices = listOf("日计划", "重复计划", "周计划", "月计划")
        val selected = mutableStateOf(choices.first())
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(3f, scale.value)) {
                AfeiTheme { Column(Modifier.width(width.value.dp).padding(20.dp).testTag("choice-host")) {
                    ChoiceRow(choices.map { it to it }, selected.value) { selected.value = it }
                } }
            }
        }
        for (w in listOf(320, 360, 393, 432)) for (s in listOf(1f, 1.3f, 1.5f, 2f)) {
            compose.runOnIdle { width.value = w; scale.value = s }
            val cells = choices.map { compose.onNodeWithText(it).fetchSemanticsNode().boundsInRoot }
            val host = bounds("choice-host")
            cells.forEach { assertContained(host, it) }
            assertEquals(cells[0].top, cells[1].top, 1f)
            assertEquals(cells[2].top, cells[3].top, 1f)
            assertEquals(cells[0].width, cells[1].width, 1f)
            assertEquals(cells[0].height, cells[1].height, 1f)
            assertTrue(cells[2].top >= cells[0].bottom)
            choices.forEach { assertTextFits(it) }
        }
        compose.onNodeWithText("月计划").performClick()
        compose.onNodeWithText("月计划").assertIsSelected()
        capture("rc19-choice-432-font2")
    }

    @Test @Config(qualifiers = "w360dp-h480dp-xxhdpi")
    fun editorFrameAndSaveStayStableWhenPlanFieldsChangeOnAShortScreen() {
        val source = Plan(newMeta("ui-test", id = "stable-editor"), "出门走一走", PlanKind.DAY, "2026-11-12", "2026-11-12")
        var saved: BusinessRecord? = null
        compose.setContent { CompositionLocalProvider(LocalDensity provides Density(3f, 1.5f)) {
            AfeiTheme { RecordEditor(source, emptySet(), { saved = it }, {}, {}) }
        } }
        compose.mainClock.advanceTimeBy(500)
        val frame = bounds("sheet-frame")
        val footer = bounds("sheet-footer")
        for (kind in listOf("重复计划", "周计划", "月计划", "日计划")) {
            compose.onNodeWithText(kind).performScrollTo().performClick()
            compose.onNodeWithText("保存").assertIsDisplayed()
            compose.onNodeWithContentDescription("关闭添加计划").assertIsDisplayed()
            assertEquals(frame, bounds("sheet-frame"))
            assertEquals(footer, bounds("sheet-footer"))
        }
        compose.onNodeWithText("保存").performClick()
        assertEquals(PlanKind.DAY, (saved as Plan).kind)
        assertEquals("出门走一走", (saved as Plan).title)
        capture("rc19-editor-short-font1_5", true)
    }

    @Test fun navigationRespondsToRapidRetargetingAndKeepsAllLabelsAndTouchAreas() {
        val scale = mutableStateOf(1f)
        val width = mutableStateOf(393)
        val selected = mutableStateOf(MainTab.AI)
        compose.setContent { CompositionLocalProvider(LocalDensity provides Density(3f, scale.value)) {
            AfeiTheme { Box(Modifier.width(width.value.dp).padding(top = 30.dp)) {
                FloatingNavigation(selected.value) { selected.value = it }
            } }
        } }
        compose.mainClock.autoAdvance = false
        for (tab in listOf(MainTab.HEALTH, MainTab.LEDGER, MainTab.ME, MainTab.PLAN)) {
            compose.onNodeWithTag("nav-${tab.name.lowercase()}").performClick()
            compose.mainClock.advanceTimeBy(64)
            assertEquals(tab, selected.value)
        }
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithTag("nav-plan").assertIsSelected()
        compose.mainClock.autoAdvance = true
        for (w in listOf(320, 360, 393, 432)) for (s in listOf(1f, 1.3f, 1.5f, 2f)) {
            compose.runOnIdle { width.value = w; scale.value = s }
            val surface = bounds("floating-navigation")
            MainTab.entries.forEach { tab ->
                val node = compose.onNodeWithTag("nav-${tab.name.lowercase()}")
                node.assertIsDisplayed()
                val cell = node.fetchSemanticsNode().boundsInRoot
                assertContained(surface, cell)
                assertTrue("Touch target under 48 dp", cell.width >= 144f - 1 && cell.height >= 144f - 1)
                assertTextFits(tab.label, "$w dp / font $s")
            }
        }
        capture("rc19-navigation-432-font2")
        compose.runOnIdle { width.value = 393; scale.value = 1f; selected.value = MainTab.AI }
        capture("rc19-navigation-393")
    }

    @Test fun largeAmountsAndLongModelNamesRetainSeparateReadableSpace() {
        val source = LedgerEntry(newMeta("ui-test", id = "long-money"), LedgerType.EXPENSE, 99999999999L, "伙食", "很长的消费说明也需要完整展示", "2026-11-12", zoneId = "Asia/Shanghai")
        compose.setContent { CompositionLocalProvider(LocalDensity provides Density(3f, 2f)) {
            AfeiTheme { Column(Modifier.width(320.dp).padding(20.dp).testTag("long-host")) {
                SettingRow("ai", "当前模型", "provider/reasoning-long-model-version-2026-11", {})
                LedgerRow(source) {}
            } }
        } }
        assertTextFits("−999999999.99")
        val host = bounds("long-host")
        for (text in listOf("当前模型", "provider/reasoning-long-model-version-2026-11", "−999999999.99"))
            assertContained(host, compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot)
        capture("rc19-long-content-320-font2")
    }

    private fun bounds(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
    private fun assertContained(outer: Rect, inner: Rect) {
        assertTrue("$inner exceeds $outer", inner.left >= outer.left - 1 && inner.right <= outer.right + 1 && inner.top >= outer.top - 1 && inner.bottom <= outer.bottom + 1)
    }
    private fun assertTextFits(text: String, context: String = "") {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertTrue("No text layout for $text", layouts.isNotEmpty())
        if (layouts.any { it.hasVisualOverflow }) capture("rc19-overflow-" + text.replace(Regex("[^a-zA-Z0-9]"), "_") + "-" + context.replace(Regex("[^a-zA-Z0-9]"), "_"))
        assertFalse("Clipped text: $text at $context: ${layouts.map { "size=${it.size}, width=${it.didOverflowWidth}, height=${it.didOverflowHeight}, lines=${it.lineCount}, paragraph=${it.multiParagraph.width}, intrinsic=${it.multiParagraph.maxIntrinsicWidth}" }}", layouts.any { it.hasVisualOverflow })
    }
    private fun capture(name: String, dialog: Boolean = false) {
        compose.mainClock.advanceTimeBy(600); compose.waitForIdle()
        val directory = File(System.getProperty("afei.ui.captureDirectory")).apply { mkdirs() }
        File(directory, "$name.png").outputStream().use {
            (if (dialog) compose.onNode(isDialog()) else compose.onRoot()).captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
