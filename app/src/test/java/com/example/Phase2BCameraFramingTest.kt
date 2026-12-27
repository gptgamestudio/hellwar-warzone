package com.example

import com.example.game.duel.engine.DuelEngine
import com.example.game.duel.model.DuelConfig
import com.example.game.duel.ui.DuelCameraFraming
import com.example.game.engine.Camera3D
import com.example.game.engine.GameEngine
import com.example.game.engine.Vector3D
import com.example.game.model.EmpireType
import com.example.game.engine.GameMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class Phase2BCameraFramingTest {

    private val aspectViewports = listOf(
        "HD_16_9" to (1280f to 720f),
        "FHD_16_9" to (1920f to 1080f),
        "PHONE_19_5_9" to (2340f to 1080f),
        "PHONE_20_9" to (2400f to 1080f),
        "TABLET_16_10" to (2560f to 1600f),
        "COMPACT_2_1" to (800f to 400f),
        "SQUARE_1_1" to (1080f to 1080f),
        "PORTRAIT_1080_1920" to (1080f to 1920f),
        "PORTRAIT_720_1280" to (720f to 1280f)
    )

    @Test
    fun allFourEmpiresAndAllModes_framePlayerComfortablyAcrossAspectRatiosAndZooms() {
        val zoomLevels = listOf(Camera3D.MIN_ZOOM, Camera3D.DEFAULT_ZOOM, Camera3D.MAX_ZOOM)

        for (empire in EmpireType.entries) {
            // Endless Survival mode(s) via GameEngine
            for (mode in GameMode.entries) {
                val engine = GameEngine(selectedEmpire = empire, gameMode = mode)
                for (zoom in zoomLevels) {
                    engine.camera.setZoomImmediate(zoom)
                    for ((label, dims) in aspectViewports) {
                        val (w, h) = dims
                        val proj = engine.camera.project(engine.player.pos, w, h)
                        assertNotNull("$empire/$mode/$label zoom=$zoom player must project", proj)
                        val xRatio = proj!!.screenPos.x / w
                        val yRatio = proj.screenPos.y / h
                        assertTrue("$empire/$mode/$label xRatio=$xRatio out of center safe band", xRatio in 0.42f..0.58f)
                        assertTrue("$empire/$mode/$label yRatio=$yRatio out of comfortable lower-third band", yRatio in 0.72f..0.85f)
                        assertTrue("$empire/$mode/$label scale must be finite & positive", proj.scale.isFinite() && proj.scale > 0f)
                    }
                }
            }

            // Player vs AI Duel & Online Duel camera path via DuelCameraFraming
            val duelConfig = DuelConfig(empire = empire)
            val duelEngine = DuelEngine(config = duelConfig)
            val initTarget = DuelCameraFraming.computeCameraTarget(
                p1Pos = duelEngine.player1.pos,
                p2Pos = duelEngine.player2.pos,
                config = duelConfig,
                p1Vel = duelEngine.player1.velocity,
                p1HeadingAngle = duelEngine.player1.headingAngle
            )
            val duelCam = Camera3D(x = initTarget.x, y = initTarget.y, z = initTarget.z)
            duelCam.resetFollowState()

            for (zoom in zoomLevels) {
                duelCam.setZoomImmediate(zoom)
                for ((label, dims) in aspectViewports) {
                    val (w, h) = dims
                    val p1Proj = duelCam.project(duelEngine.player1.pos, w, h)
                    val p2Proj = duelCam.project(duelEngine.player2.pos, w, h)
                    assertNotNull("Duel $empire/$label zoom=$zoom P1 must project", p1Proj)
                    assertNotNull("Duel $empire/$label zoom=$zoom P2 must project", p2Proj)
                    val p1XRatio = p1Proj!!.screenPos.x / w
                    val p1YRatio = p1Proj.screenPos.y / h
                    assertTrue("Duel $empire/$label P1 xRatio=$p1XRatio must stay centered", p1XRatio in 0.40f..0.60f)
                    assertTrue("Duel $empire/$label P1 yRatio=$p1YRatio must stay clear of top/bottom edges", p1YRatio in 0.72f..0.86f)
                    assertTrue("Duel $empire/$label P2 must appear above P1", p2Proj!!.screenPos.y < p1Proj.screenPos.y)
                }
            }
        }
    }

    @Test
    fun portraitAndLandscape_preserveZoomLinearityAndSafeHorizontalVisibility() {
        val cam = Camera3D(x = 0f, y = Camera3D.DEFAULT_FOLLOW_Y, z = Camera3D.DEFAULT_FOLLOW_Z)
        val playerWorld = Vector3D(0f, 0f, 9.5f)
        val flankWorld = Vector3D(45f, 0f, 9.5f)

        for ((label, dims) in aspectViewports) {
            val (w, h) = dims
            cam.setZoomImmediate(Camera3D.MIN_ZOOM)
            val pMin = cam.project(playerWorld, w, h)!!
            cam.setZoomImmediate(Camera3D.MAX_ZOOM)
            val pMax = cam.project(playerWorld, w, h)!!
            assertEquals(
                "Zoom scaling ratio must remain linear on $label",
                Camera3D.MAX_ZOOM / Camera3D.MIN_ZOOM,
                pMax.scale / pMin.scale,
                0.01f
            )

            // Verify flanking combat space stays visible on portrait and landscape alike
            cam.setZoomImmediate(Camera3D.DEFAULT_ZOOM)
            val flank = cam.project(flankWorld, w, h)!!
            assertTrue(
                "Flank unit at +45u must stay comfortably inside viewport width on $label (x=${flank.screenPos.x}, w=$w)",
                flank.screenPos.x in (w * 0.5f)..(w * 0.92f)
            )
        }
    }

    @Test
    fun cameraFollow_smoothsLookAheadWithoutJitterOnRapidReversalsAndStops() {
        val cam = Camera3D(x = 0f, y = Camera3D.DEFAULT_FOLLOW_Y, z = Camera3D.DEFAULT_FOLLOW_Z)
        var maxSingleStepX = 0f
        var prevX = cam.x

        // Rapid alternating horizontal velocity reversals at 60 FPS
        repeat(60) { frame ->
            val vx = if (frame % 2 == 0) 45f else -45f
            cam.updateFollow(
                targetX = 0f,
                targetY = 0f,
                delta = 0.016f,
                velX = vx,
                velY = 0f,
                targetZ = 9.5f,
                velZ = 0f
            )
            val step = abs(cam.x - prevX)
            if (step > maxSingleStepX) maxSingleStepX = step
            prevX = cam.x
            assertTrue("Camera X must remain finite", cam.x.isFinite())
        }
        assertTrue(
            "Smoothed look-ahead must suppress jitter on rapid velocity reversals (maxStepX=$maxSingleStepX)",
            maxSingleStepX < 0.25f
        )

        // Sub-deadzone hover jitter should settle cleanly back near exact origin
        repeat(90) { frame ->
            val microVx = if (frame % 2 == 0) 0.5f else -0.5f
            val microVy = if (frame % 2 == 0) 0.4f else -0.4f
            cam.updateFollow(
                targetX = 0f,
                targetY = 0f,
                delta = 0.016f,
                velX = microVx,
                velY = microVy,
                targetZ = 9.5f,
                velZ = 0f
            )
        }
        assertEquals(0f, cam.x, 0.05f)
        assertEquals(Camera3D.DEFAULT_FOLLOW_Y, cam.y, 0.05f)
        assertEquals(Camera3D.DEFAULT_FOLLOW_Z, cam.z, 0.05f)
    }

    @Test
    fun duelCameraFraming_smoothsRapidHeadingFlipsWithoutSnapping() {
        val cfg = DuelConfig()
        val cam = Camera3D(x = 0f, y = Camera3D.DEFAULT_FOLLOW_Y, z = Camera3D.DEFAULT_FOLLOW_Z)
        val p1 = Vector3D(0f, 0f, 9.5f)
        val p2 = Vector3D(0f, 120f, 9.5f)

        // Establish steady North heading first
        repeat(60) {
            DuelCameraFraming.updateCamera(cam, p1, p2, 0.016f, cfg, Vector3D(0f, 20f, 0f), 0f)
        }
        val northY = cam.y

        // Flip immediately to South heading — first single frame must glide, not teleport 18u
        DuelCameraFraming.updateCamera(cam, p1, p2, 0.016f, cfg, Vector3D(0f, -20f, 0f), kotlin.math.PI.toFloat())
        val firstFrameJumpY = abs(cam.y - northY)
        assertTrue(
            "Single-frame South flip must smoothly blend instead of jumping (jump=$firstFrameJumpY)",
            firstFrameJumpY < 1.5f
        )

        // Over time it settles smoothly to South-facing framing
        repeat(90) {
            DuelCameraFraming.updateCamera(cam, p1, p2, 0.016f, cfg, Vector3D(0f, -20f, 0f), kotlin.math.PI.toFloat())
        }
        assertTrue("Camera must settle noticeably lower for South visibility (north=$northY, south=${cam.y})", cam.y < northY - 14f)
    }

    @Test
    fun cameraShake_isCappedBoundedAndDecaysCleanlyWithinSafeFraming() {
        val cam = Camera3D(x = 0f, y = Camera3D.DEFAULT_FOLLOW_Y, z = Camera3D.DEFAULT_FOLLOW_Z)
        val playerWorld = Vector3D(0f, 0f, 9.5f)

        // Inject extreme shake value
        cam.screenShake = 100f
        cam.updateFollow(0f, 0f, 0.016f)
        assertTrue(
            "screenShake must be capped at MAX_SCREEN_SHAKE (was ${cam.screenShake})",
            cam.screenShake <= Camera3D.MAX_SCREEN_SHAKE
        )

        // Player stays comfortably framed during peak shake across phone and portrait viewports
        for ((label, dims) in listOf("PHONE" to (2400f to 1080f), "PORTRAIT" to (1080f to 1920f))) {
            val (w, h) = dims
            val p = cam.project(playerWorld, w, h)!!
            val xr = p.screenPos.x / w
            val yr = p.screenPos.y / h
            assertTrue("Shake $label xRatio=$xr must remain centered", xr in 0.45f..0.55f)
            assertTrue("Shake $label yRatio=$yr must stay safely inside screen", yr in 0.72f..0.85f)
        }

        // Decays completely to zero within ~0.6s
        repeat(40) { cam.updateFollow(0f, 0f, 0.016f) }
        assertEquals(0f, cam.screenShake, 0.0001f)

        // Infinity shake resets safely to 0
        cam.screenShake = Float.POSITIVE_INFINITY
        cam.updateFollow(0f, 0f, 0.016f)
        assertEquals(0f, cam.screenShake, 0.0001f)
    }

    @Test
    fun cameraAndDuelFraming_handleNaNInfinityZeroViewportAndExtremeCoordinates() {
        val cam = Camera3D(x = 0f, y = Camera3D.DEFAULT_FOLLOW_Y, z = Camera3D.DEFAULT_FOLLOW_Z)

        // Non-finite inputs must never poison camera state
        val badValues = listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)
        for (bad in badValues) {
            cam.updateFollow(bad, bad, bad, bad, bad, bad, bad)
            assertTrue("Camera X finite after $bad", cam.x.isFinite())
            assertTrue("Camera Y finite after $bad", cam.y.isFinite())
            assertTrue("Camera Z finite after $bad", cam.z.isFinite())
            assertTrue("Camera zoom finite after $bad", cam.zoom.isFinite())
            assertTrue("Camera shake finite after $bad", cam.screenShake.isFinite())
        }

        // Extreme coordinates clamp cleanly and remain projectable without overflow
        cam.updateFollow(1e9f, -1e9f, 0.016f, 1e9f, -1e9f, 1e9f, 1e9f)
        assertTrue(abs(cam.x) <= Camera3D.MAX_WORLD_COORD)
        assertTrue(abs(cam.y) <= Camera3D.MAX_WORLD_COORD)
        assertTrue(cam.z in 32f..52f)

        // Corrupt camera internal fields recover cleanly on next updateFollow
        cam.x = Float.NaN
        cam.y = Float.NEGATIVE_INFINITY
        cam.z = Float.POSITIVE_INFINITY
        cam.zoom = Float.NaN
        cam.targetZoom = Float.NaN
        cam.screenShake = Float.NaN
        cam.smoothedLeadX = Float.NaN
        cam.smoothedLeadY = Float.POSITIVE_INFINITY
        cam.smoothedLeadZ = Float.NEGATIVE_INFINITY
        cam.smoothedSouthBlend = Float.NaN
        cam.updateFollow(10f, 20f, 0.016f, 5f, 5f, 9.5f, 0f)
        assertTrue(cam.x.isFinite() && cam.y.isFinite() && cam.z.isFinite())
        assertTrue(cam.zoom.isFinite() && cam.screenShake.isFinite())

        // project() rejects non-positive/non-finite viewports and non-finite world coords
        assertNull(cam.project(Vector3D(0f, 0f, 9.5f), 0f, 720f))
        assertNull(cam.project(Vector3D(0f, 0f, 9.5f), 1280f, 0f))
        assertNull(cam.project(Vector3D(0f, 0f, 9.5f), -1280f, 720f))
        assertNull(cam.project(Vector3D(0f, 0f, 9.5f), Float.NaN, 720f))
        assertNull(cam.project(Vector3D(0f, 0f, 9.5f), 1280f, Float.POSITIVE_INFINITY))
        assertNull(cam.project(Vector3D(Float.NaN, 0f, 9.5f), 1280f, 720f))
        assertNull(cam.project(Vector3D(0f, Float.POSITIVE_INFINITY, 9.5f), 1280f, 720f))

        // DuelCameraFraming rejects NaN/Infinity/extreme inputs cleanly
        val duelTarget = DuelCameraFraming.computeCameraTarget(
            p1Pos = Vector3D(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY),
            p2Pos = Vector3D(Float.NaN, Float.NaN, Float.NaN),
            p1Vel = Vector3D(Float.POSITIVE_INFINITY, Float.NaN, Float.NEGATIVE_INFINITY),
            p1HeadingAngle = Float.NaN
        )
        assertTrue(duelTarget.x.isFinite() && duelTarget.y.isFinite() && duelTarget.z.isFinite())

        val duelCam = Camera3D(x = Float.NaN, y = Float.NEGATIVE_INFINITY, z = Float.NaN)
        DuelCameraFraming.updateCamera(
            camera = duelCam,
            p1Pos = Vector3D(1e9f, -1e9f, 9.5f),
            p2Pos = Vector3D(0f, 0f, 9.5f),
            deltaSec = Float.NaN,
            p1Vel = Vector3D(Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NaN),
            p1HeadingAngle = Float.POSITIVE_INFINITY
        )
        assertTrue(duelCam.x.isFinite() && duelCam.y.isFinite() && duelCam.z.isFinite())
        assertTrue(abs(duelCam.x) <= Camera3D.MAX_WORLD_COORD)
        assertTrue(abs(duelCam.y) <= Camera3D.MAX_WORLD_COORD)
        assertTrue(duelCam.z in 34f..54f)

        duelCam.resetFollowState()
        assertEquals(0f, duelCam.smoothedLeadX, 0f)
        assertEquals(0f, duelCam.smoothedLeadY, 0f)
        assertEquals(0f, duelCam.smoothedLeadZ, 0f)
        assertEquals(0f, duelCam.smoothedSouthBlend, 0f)
        assertEquals(0f, duelCam.screenShake, 0f)
    }
}
