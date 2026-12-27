package com.example

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.cancel
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import com.example.game.duel.ai.DuelAiDifficulty
import com.example.game.duel.engine.DuelEngine
import com.example.game.duel.model.DuelConfig
import com.example.game.duel.ui.DuelHudOverlay
import com.example.game.engine.GameEngine
import com.example.game.engine.GameMode
import com.example.game.model.EmpireType
import com.example.game.ui.HudOverlay
import com.example.game.ui.MobileJoystickMath
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w844dp-h390dp-land")
class Phase2CJoystickTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun rectsOverlap(a: DpRect, b: DpRect): Boolean {
        return a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top
    }

    @Test
    fun joystickSizing_adaptsCleanlyAcrossPhoneTabletAndPortraitSizes() {
        assertEquals(84f, MobileJoystickMath.computeSizeDp(640f, 286f), 0.01f)
        assertEquals(114f, MobileJoystickMath.computeSizeDp(844f, 316f), 0.01f)
        assertEquals(132f, MobileJoystickMath.computeSizeDp(915f, 344f), 0.01f)
        assertEquals(144f, MobileJoystickMath.computeSizeDp(800f, 400f), 0.01f)
        assertEquals(144f, MobileJoystickMath.computeSizeDp(1024f, 768f), 0.01f)
        assertEquals(390f * MobileJoystickMath.MAX_WIDTH_FRACTION, MobileJoystickMath.computeSizeDp(390f, 844f), 0.05f)
        assertEquals(MobileJoystickMath.MIN_JOYSTICK_DP, MobileJoystickMath.computeSizeDp(250f, 500f), 0.01f)

        // Non-finite / zero sizes fall back cleanly to positive valid dp
        assertTrue(MobileJoystickMath.computeSizeDp(Float.NaN, Float.NaN) >= 84f)
        assertTrue(MobileJoystickMath.computeSizeDp(0f, -10f) >= 84f)
    }

    @Test
    fun joystickMath_supportsTrue360DirectionsAndNormalizesDiagonals() {
        val sizePx = 144f
        val center = sizePx * 0.5f
        val radius = sizePx * MobileJoystickMath.TRAVEL_RADIUS_FRACTION

        // Sweep 16 evenly spaced angles around the full 360-degree circle
        for (step in 0 until 16) {
            val angleRad = step * (2.0 * PI / 16.0)
            val screenDirX = cos(angleRad).toFloat()
            val screenDirY = sin(angleRad).toFloat()
            val pos = Offset(center + screenDirX * radius, center + screenDirY * radius)
            val out = MobileJoystickMath.computeOutput(pos, sizePx, sizePx)

            assertEquals("angle=$step X", screenDirX, out.inputX, 0.01f)
            assertEquals("angle=$step Y", -screenDirY, out.inputY, 0.01f)
            val mag = sqrt(out.inputX * out.inputX + out.inputY * out.inputY)
            assertEquals("angle=$step magnitude must equal 1.0", 1.0f, mag, 0.01f)
        }

        // Extreme diagonal drags far outside the joystick circle must never exceed magnitude 1.0
        val corners = listOf(
            Offset(center + 500f, center - 500f),
            Offset(center - 500f, center - 500f),
            Offset(center + 500f, center + 500f),
            Offset(center - 500f, center + 500f)
        )
        for (corner in corners) {
            val out = MobileJoystickMath.computeOutput(corner, sizePx, sizePx)
            val mag = sqrt(out.inputX * out.inputX + out.inputY * out.inputY)
            assertEquals("Diagonal corner $corner must stay normalized to 1.0", 1.0f, mag, 0.005f)
            assertEquals("Diagonal X must equal cos(45)", 0.7071f, kotlin.math.abs(out.inputX), 0.01f)
            assertEquals("Diagonal Y must equal sin(45)", 0.7071f, kotlin.math.abs(out.inputY), 0.01f)
        }
    }

    @Test
    fun joystickMath_preventsOffCenterJumpAppliesDeadzoneAndHandlesReEntryAndBadValues() {
        val sizePx = 144f
        val center = sizePx * 0.5f
        val maxRadius = sizePx * MobileJoystickMath.TRAVEL_RADIUS_FRACTION

        // Off-center touch-down anchors cleanly inside clamp and starts at (0, 0)
        val offCenterTouch = Offset(center + maxRadius * 0.6f, center - maxRadius * 0.3f)
        val anchor = MobileJoystickMath.computeAnchorOffset(offCenterTouch, sizePx, sizePx)
        val maxAnchor = maxRadius * MobileJoystickMath.MAX_ANCHOR_DRIFT_FRACTION
        assertTrue(sqrt(anchor.x * anchor.x + anchor.y * anchor.y) <= maxAnchor + 0.01f)
        val atAnchor = MobileJoystickMath.computeOutput(
            Offset(center + anchor.x, center + anchor.y),
            sizePx,
            sizePx,
            anchor
        )
        assertEquals(0f, atAnchor.inputX, 0.001f)
        assertEquals(0f, atAnchor.inputY, 0.001f)

        // Sub-deadzone micro movement emits (0, 0)
        val insideDeadzone = MobileJoystickMath.computeOutput(
            Offset(center + maxRadius * 0.05f, center),
            sizePx,
            sizePx
        )
        assertEquals(0f, insideDeadzone.inputX, 0.001f)
        assertEquals(0f, insideDeadzone.inputY, 0.001f)

        // Drag far outside rim and smoothly re-enter without jumping
        val outside = MobileJoystickMath.computeOutput(Offset(center + maxRadius * 3f, center), sizePx, sizePx)
        val justInsideRim = MobileJoystickMath.computeOutput(Offset(center + maxRadius * 0.95f, center), sizePx, sizePx)
        assertEquals(1.0f, outside.inputX, 0.001f)
        assertTrue("Re-entering rim must decrease smoothly (got ${justInsideRim.inputX})", justInsideRim.inputX in 0.90f..0.99f)

        // Non-finite and invalid dimensions return safe zero vector
        val bad = MobileJoystickMath.computeOutput(Offset(Float.NaN, Float.POSITIVE_INFINITY), sizePx, sizePx)
        assertEquals(0f, bad.inputX, 0f)
        assertEquals(0f, bad.inputY, 0f)
        val zeroDims = MobileJoystickMath.computeOutput(Offset(10f, 10f), 0f, -10f)
        assertEquals(0f, zeroDims.inputX, 0f)
        assertEquals(0f, zeroDims.inputY, 0f)
    }

    @Test
    fun endlessHud_rendersLargeJoystickWithNoOverlapAndHandlesDragCancelAndRelease() {
        val engine = GameEngine(selectedEmpire = EmpireType.DRAGON, gameMode = GameMode.ENDLESS_SURVIVAL)
        engine.update(0.05f)

        composeRule.setContent {
            MyApplicationTheme {
                HudOverlay(
                    hudState = engine.hudState.value,
                    engine = engine,
                    onPauseClick = {},
                    onReturnToMenu = {},
                    onRestartSortie = {}
                )
            }
        }
        composeRule.waitForIdle()

        val root = composeRule.onRoot().getBoundsInRoot()
        val joyNode = composeRule.onNodeWithTag("virtual_joystick").assertIsDisplayed()
        joyNode.assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Flight navigation joystick")))
        val joy = joyNode.getBoundsInRoot()
        val joyWidth = joy.right - joy.left
        val joyHeight = joy.bottom - joy.top
        assertEquals("Large joystick must be circular", joyWidth.value, joyHeight.value, 1.0f)
        assertTrue("Endless joystick must be restored to large size >= 140dp on 390dp height (got $joyWidth)", joyWidth >= 140.dp)
        assertTrue("Joystick remains in lower-left quadrant", joy.left >= root.left && joy.right < root.right * 0.40f && joy.bottom <= root.bottom)

        val peers = listOf(
            "zoom_out_button",
            "zoom_in_button",
            "hud_health_hearts",
            "hud_score_counter",
            "endless_challenge_hud",
            "bullet_fire_button",
            "rocket_fire_button",
            "pause_button"
        )
        for (tag in peers) {
            val b = composeRule.onNodeWithTag(tag).assertIsDisplayed().getBoundsInRoot()
            assertFalse("Joystick overlaps $tag ($b vs $joy)", rectsOverlap(joy, b))
        }

        // Off-center touch down starts at zero without jumping
        joyNode.performTouchInput { down(Offset(center.x + 25f, center.y - 15f)) }
        composeRule.waitForIdle()
        assertEquals(0f, engine.joystickInputX, 0.001f)
        assertEquals(0f, engine.joystickInputY, 0.001f)

        // Drag diagonally up-right -> normalized analog input
        joyNode.performTouchInput { moveBy(Offset(55f, -55f)) }
        composeRule.waitForIdle()
        assertTrue(engine.joystickInputX > 0.5f && engine.joystickInputY > 0.5f)
        val diagMag = sqrt(engine.joystickInputX * engine.joystickInputX + engine.joystickInputY * engine.joystickInputY)
        assertTrue("Diagonal magnitude must stay <= 1.0 (was $diagMag)", diagMag <= 1.01f)

        // Secondary pointer must not disrupt active joystick drag
        joyNode.performTouchInput {
            down(pointerId = 1, position = center)
            moveTo(pointerId = 1, position = Offset(10f, 10f))
            up(pointerId = 1)
        }
        composeRule.waitForIdle()
        assertTrue("Active pointer drag stays intact despite second touch", engine.joystickInputX > 0.5f)

        // Gesture cancellation resets cleanly to (0, 0)
        joyNode.performTouchInput { cancel() }
        composeRule.waitForIdle()
        assertEquals(0f, engine.joystickInputX, 0.001f)
        assertEquals(0f, engine.joystickInputY, 0.001f)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w640dp-h360dp-land")
    fun compactPhone_rendersLargeJoystickClearOfAllHudControls() {
        val engine = GameEngine(selectedEmpire = EmpireType.HUMAN, gameMode = GameMode.ENDLESS_SURVIVAL)
        engine.update(0.05f)

        composeRule.setContent {
            MyApplicationTheme {
                HudOverlay(
                    hudState = engine.hudState.value,
                    engine = engine,
                    onPauseClick = {},
                    onReturnToMenu = {},
                    onRestartSortie = {}
                )
            }
        }
        composeRule.waitForIdle()

        val root = composeRule.onRoot().getBoundsInRoot()
        val joy = composeRule.onNodeWithTag("virtual_joystick").assertIsDisplayed().getBoundsInRoot()
        val joyWidth = joy.right - joy.left
        assertTrue("Compact 360dp joystick must be large >= 132dp (got $joyWidth)", joyWidth >= 132.dp)
        assertTrue(joy.left >= root.left && joy.bottom <= root.bottom)

        val peers = listOf("zoom_out_button", "zoom_in_button", "hud_health_hearts", "hud_score_counter", "endless_challenge_hud", "bullet_fire_button", "rocket_fire_button")
        for (tag in peers) {
            val b = composeRule.onNodeWithTag(tag).assertIsDisplayed().getBoundsInRoot()
            assertFalse("Compact joystick overlaps $tag", rectsOverlap(joy, b))
        }
    }

    @Test
    fun duelHud_rendersLargeJoystickWithNoOverlapAndSharedResponsiveness() {
        val duelEngine = DuelEngine(config = DuelConfig(countdownSec = 0f, empire = EmpireType.ALIEN))
        var lastX = -99f
        var lastY = -99f

        composeRule.setContent {
            MyApplicationTheme {
                DuelHudOverlay(
                    snapshot = duelEngine.state.value,
                    aiDifficulty = DuelAiDifficulty.ROOKIE,
                    cameraZoom = 1.0f,
                    isPaused = false,
                    onJoystickInput = { x, y ->
                        lastX = x
                        lastY = y
                    },
                    onMgFireHoldingChange = {},
                    onMgFireTap = {},
                    onFireRockets = {},
                    onFireMissile = {},
                    onActivateFlare = {},
                    onZoomOut = {},
                    onZoomIn = {},
                    onPauseClick = {},
                    onResumeClick = {},
                    onRematchClick = {},
                    onChangeSetupClick = {},
                    onReturnToMenuClick = {}
                )
            }
        }
        composeRule.waitForIdle()

        val root = composeRule.onRoot().getBoundsInRoot()
        val joyNode = composeRule.onNodeWithTag("duel_virtual_joystick").assertIsDisplayed()
        joyNode.assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Duel flight navigation joystick")))
        val joy = joyNode.getBoundsInRoot()
        val joyWidth = joy.right - joy.left
        assertTrue("Duel joystick must be restored to large size >= 140dp on 390dp height (got $joyWidth)", joyWidth >= 140.dp)
        assertTrue(joy.left >= root.left && joy.bottom <= root.bottom)

        val duelPeers = listOf(
            "duel_p1_hud",
            "duel_p2_hud",
            "duel_zoom_out_button",
            "duel_zoom_in_button",
            "duel_weapon_controls",
            "duel_pause_button"
        )
        for (tag in duelPeers) {
            val b = composeRule.onNodeWithTag(tag).assertIsDisplayed().getBoundsInRoot()
            assertFalse("Duel joystick overlaps $tag ($b vs $joy)", rectsOverlap(joy, b))
        }
        val zoomIn = composeRule.onNodeWithTag("duel_zoom_in_button").getBoundsInRoot()
        val p2Hud = composeRule.onNodeWithTag("duel_p2_hud").getBoundsInRoot()
        val weapons = composeRule.onNodeWithTag("duel_weapon_controls").getBoundsInRoot()
        assertFalse("duel_zoom_in_button must stay clear of duel_p2_hud", rectsOverlap(zoomIn, p2Hud))
        assertFalse("duel_zoom_in_button must stay clear of duel_weapon_controls", rectsOverlap(zoomIn, weapons))

        // Drag and release check
        joyNode.performTouchInput {
            down(center)
            moveBy(Offset(-60f, -60f))
        }
        composeRule.waitForIdle()
        assertTrue("Duel drag left-up produces negative X and positive Y", lastX < -0.5f && lastY > 0.5f)
        assertTrue(sqrt(lastX * lastX + lastY * lastY) <= 1.01f)

        joyNode.performTouchInput { up() }
        composeRule.waitForIdle()
        assertEquals(0f, lastX, 0.001f)
        assertEquals(0f, lastY, 0.001f)
    }
}
