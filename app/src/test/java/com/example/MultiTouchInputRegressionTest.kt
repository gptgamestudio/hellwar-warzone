package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.example.game.duel.ai.DuelAiDifficulty
import com.example.game.duel.engine.DuelEngine
import com.example.game.duel.model.DuelConfig
import com.example.game.duel.model.DuelPilotLoadout
import com.example.game.duel.ui.DuelHudOverlay
import com.example.game.model.HelicopterClass
import com.example.game.model.HelicopterSkin
import com.example.game.model.HelicopterUpgrades
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MultiTouchInputRegressionTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun createActiveSnapshot() = DuelEngine(
        config = DuelConfig(countdownSec = 0f),
        player1Loadout = DuelPilotLoadout("P1", "ALPHA", HelicopterClass.SCOUT, HelicopterSkin.MILITARY_CAMO, HelicopterUpgrades()),
        player2Loadout = DuelPilotLoadout("AI_2", "BRAVO", HelicopterClass.SCOUT, HelicopterSkin.BLOOD_DRAGON, HelicopterUpgrades())
    ).state.value

    private fun boundsCenter(tag: String): Offset =
        composeTestRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.center

    private fun boundsWidth(tag: String): Float =
        composeTestRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.width

    private fun boundsHeight(tag: String): Float =
        composeTestRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.height

    @Test
    fun simultaneousJoystickDragAndFireHold_stayIndependentUntilReleased() {
        var joyX = 0f
        var joyY = 0f
        var mgHolding = false
        var mgTaps = 0
        val snapshot = createActiveSnapshot()

        composeTestRule.setContent {
            Box(modifier = Modifier.size(width = 840.dp, height = 400.dp).testTag("duel_hud_test_root")) {
                DuelHudOverlay(
                    snapshot = snapshot,
                    aiDifficulty = DuelAiDifficulty.VETERAN,
                    cameraZoom = 1f,
                    isPaused = false,
                    onJoystickInput = { x, y ->
                        joyX = x
                        joyY = y
                    },
                    onMgFireHoldingChange = { mgHolding = it },
                    onMgFireTap = { mgTaps++ },
                    onFireRockets = {},
                    onFireMissile = {},
                    onActivateFlare = {},
                    onZoomOut = {},
                    onZoomIn = {},
                    onPauseClick = {},
                    onResumeClick = {},
                    onRematchClick = {},
                    onChangeSetupClick = {},
                    onReturnToMenuClick = {},
                    hapticsEnabled = false
                )
            }
        }
        composeTestRule.waitForIdle()

        val joyCenter = boundsCenter("duel_virtual_joystick")
        val joyDragRight = Offset(joyCenter.x + boundsWidth("duel_virtual_joystick") * 0.35f, joyCenter.y)
        val fireCenter = boundsCenter("duel_fire_mg_button")

        val root = composeTestRule.onNodeWithTag("duel_hud_test_root")
        root.performTouchInput {
            // Pointer 1 starts dragging joystick right
            down(pointerId = 1, position = joyCenter)
            moveTo(pointerId = 1, position = joyDragRight)
        }
        composeTestRule.waitForIdle()
        assertTrue("Expected joystick X > 0.3 while dragged, got $joyX", joyX > 0.3f)

        root.performTouchInput {
            // Pointer 2 holds FIRE while pointer 1 remains active on joystick
            down(pointerId = 2, position = fireCenter)
        }
        composeTestRule.waitForIdle()
        assertTrue("MG hold must be active", mgHolding)
        assertEquals(1, mgTaps)
        assertTrue("Joystick must remain engaged while holding fire", joyX > 0.3f)

        root.performTouchInput {
            // Release fire pointer — joystick stays engaged
            up(pointerId = 2)
        }
        composeTestRule.waitForIdle()
        assertFalse("MG hold must stop on release", mgHolding)
        assertTrue("Joystick must remain engaged after fire release", joyX > 0.3f)

        root.performTouchInput {
            // Release joystick pointer — resets to (0, 0)
            up(pointerId = 1)
        }
        composeTestRule.waitForIdle()
        assertEquals(0f, joyX, 0.001f)
        assertEquals(0f, joyY, 0.001f)
    }

    @Test
    fun simultaneousJoystickDragAndWeaponTaps_triggerAllButtonsWithoutDroppingJoystick() {
        var joyX = 0f
        var rockets = 0
        var missiles = 0
        var flares = 0
        val snapshot = createActiveSnapshot()

        composeTestRule.setContent {
            Box(modifier = Modifier.size(width = 840.dp, height = 400.dp).testTag("duel_hud_test_root")) {
                DuelHudOverlay(
                    snapshot = snapshot,
                    aiDifficulty = DuelAiDifficulty.VETERAN,
                    cameraZoom = 1f,
                    isPaused = false,
                    onJoystickInput = { x, _ -> joyX = x },
                    onMgFireHoldingChange = {},
                    onFireRockets = { rockets++ },
                    onFireMissile = { missiles++ },
                    onActivateFlare = { flares++ },
                    onZoomOut = {},
                    onZoomIn = {},
                    onPauseClick = {},
                    onResumeClick = {},
                    onRematchClick = {},
                    onChangeSetupClick = {},
                    onReturnToMenuClick = {},
                    hapticsEnabled = false
                )
            }
        }
        composeTestRule.waitForIdle()

        val joyCenter = boundsCenter("duel_virtual_joystick")
        val joyDragRight = Offset(joyCenter.x + boundsWidth("duel_virtual_joystick") * 0.30f, joyCenter.y)
        val rocketCenter = boundsCenter("duel_rocket_button")
        val missileCenter = boundsCenter("duel_missile_button")
        val flareCenter = boundsCenter("duel_flare_button")

        val root = composeTestRule.onNodeWithTag("duel_hud_test_root")
        root.performTouchInput {
            down(pointerId = 1, position = joyCenter)
            moveTo(pointerId = 1, position = joyDragRight)
        }
        composeTestRule.waitForIdle()
        assertTrue("Expected joystick X > 0.25, got $joyX", joyX > 0.25f)

        root.performTouchInput {
            down(pointerId = 3, position = rocketCenter)
            up(pointerId = 3)
            down(pointerId = 4, position = missileCenter)
            up(pointerId = 4)
            down(pointerId = 5, position = flareCenter)
            up(pointerId = 5)
        }
        composeTestRule.waitForIdle()

        assertEquals(1, rockets)
        assertEquals(1, missiles)
        assertEquals(1, flares)
        assertTrue("Joystick vector must survive simultaneous weapon taps", joyX > 0.25f)

        root.performTouchInput { up(pointerId = 1) }
        composeTestRule.waitForIdle()
        assertEquals(0f, joyX, 0.001f)
    }

    @Test
    fun actionCancelAndDisableTransition_resetJoystickAndFireHoldCleanly() {
        var joyX = 0f
        var joyY = 0f
        var mgHolding = false
        var isPaused by mutableStateOf(false)
        var showHud by mutableStateOf(true)
        val snapshot = createActiveSnapshot()

        composeTestRule.setContent {
            Box(modifier = Modifier.size(width = 840.dp, height = 400.dp).testTag("duel_hud_test_root")) {
                if (showHud) {
                    DuelHudOverlay(
                        snapshot = snapshot,
                        aiDifficulty = DuelAiDifficulty.VETERAN,
                        cameraZoom = 1f,
                        isPaused = isPaused,
                        onJoystickInput = { x, y ->
                            joyX = x
                            joyY = y
                        },
                        onMgFireHoldingChange = { mgHolding = it },
                        onFireRockets = {},
                        onFireMissile = {},
                        onActivateFlare = {},
                        onZoomOut = {},
                        onZoomIn = {},
                        onPauseClick = {},
                        onResumeClick = {},
                        onRematchClick = {},
                        onChangeSetupClick = {},
                        onReturnToMenuClick = {},
                        hapticsEnabled = false
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        val joyCenter = boundsCenter("duel_virtual_joystick")
        val joyDragRight = Offset(joyCenter.x + boundsWidth("duel_virtual_joystick") * 0.30f, joyCenter.y)
        val joyDragUp = Offset(joyCenter.x, joyCenter.y - boundsHeight("duel_virtual_joystick") * 0.30f)
        val joyDragLeft = Offset(joyCenter.x - boundsWidth("duel_virtual_joystick") * 0.30f, joyCenter.y)
        val fireCenter = boundsCenter("duel_fire_mg_button")

        val root = composeTestRule.onNodeWithTag("duel_hud_test_root")

        // 1. OS-level ACTION_CANCEL cancels both active pointers and resets state cleanly
        root.performTouchInput {
            down(pointerId = 1, position = joyCenter)
            moveTo(pointerId = 1, position = joyDragRight)
            down(pointerId = 2, position = fireCenter)
        }
        composeTestRule.waitForIdle()
        assertTrue(mgHolding)
        assertTrue(joyX > 0.25f)

        root.performTouchInput { cancel() }
        composeTestRule.waitForIdle()
        assertFalse("Fire hold must clear on ACTION_CANCEL", mgHolding)
        assertEquals("Joystick X must clear on ACTION_CANCEL", 0f, joyX, 0.001f)
        assertEquals("Joystick Y must clear on ACTION_CANCEL", 0f, joyY, 0.001f)

        // 2. Pausing while both pointers are held resets joystick and fire hold
        root.performTouchInput {
            down(pointerId = 1, position = joyCenter)
            moveTo(pointerId = 1, position = joyDragUp)
            down(pointerId = 2, position = fireCenter)
        }
        composeTestRule.waitForIdle()
        assertTrue(abs(joyY) > 0.2f)
        assertTrue(mgHolding)

        composeTestRule.runOnIdle { isPaused = true }
        composeTestRule.waitForIdle()
        assertEquals(0f, joyX, 0.001f)
        assertEquals(0f, joyY, 0.001f)
        assertFalse(mgHolding)

        // Release stale pointers before resuming
        root.performTouchInput {
            up(pointerId = 2)
            up(pointerId = 1)
        }

        // 3. Disposing HUD (screen transition) while both pointers are held resets cleanly
        composeTestRule.runOnIdle { isPaused = false }
        composeTestRule.waitForIdle()
        root.performTouchInput {
            down(pointerId = 1, position = joyCenter)
            moveTo(pointerId = 1, position = joyDragLeft)
            down(pointerId = 2, position = fireCenter)
        }
        composeTestRule.waitForIdle()
        assertTrue(joyX < -0.2f)
        assertTrue(mgHolding)

        composeTestRule.runOnIdle { showHud = false }
        composeTestRule.waitForIdle()
        assertEquals(0f, joyX, 0.001f)
        assertEquals(0f, joyY, 0.001f)
        assertFalse(mgHolding)
    }
}
