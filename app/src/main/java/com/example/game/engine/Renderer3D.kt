package com.example.game.engine

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.example.game.duel.model.DuelConfig
import com.example.game.duel.model.DuelPilotState
import com.example.game.duel.model.DuelProjectile
import com.example.game.duel.model.DuelProjectileKind
import com.example.game.duel.model.DuelStateSnapshot
import com.example.game.duel.model.PilotSlot
import com.example.game.model.EmpireType
import com.example.game.model.HelicopterClass
import com.example.ui.theme.MilitaryGold
import com.example.ui.theme.AmberWarning
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

class Renderer3D(
    private val spriteAtlas: EnemySpriteAtlas? = null
) {

    private val tmpPath = Path()
    private val hitFlashColorFilter = ColorFilter.tint(Color(0x88FFFFFF), BlendMode.SrcAtop)
    private var cachedSkyHeight: Float = -1f
    private var cachedSkyEmpire: EmpireType? = null
    private var cachedSkyAltBucket: Int = -1
    private var cachedHorizonYInt: Int = -1
    private var cachedSkyVariation: Int = -1
    private var cachedSkyBrush: Brush? = null
    private var cachedHazeBrush: Brush? = null
    private var cachedGroundDepthBrush: Brush? = null

    private val samWheelFactors = floatArrayOf(-0.35f, 0f, 0.35f)

    companion object {
        const val PLAYER_SCALE_MULTIPLIER = 3.0f
        const val ENEMY_SCALE_MULTIPLIER = 2.5f
        const val AIR_ENEMY_SCALE_MULTIPLIER = 1.75f // Baseline air scale preserved for compatibility
        const val AIR_ENEMY_SIZE_ENHANCEMENT = 1.75f // +75% enhancement for enemy helicopters & jets
        const val BOSS_SCALE_MULTIPLIER = 5.25f // Baseline boss scale preserved for compatibility
        const val BOSS_SIZE_ENHANCEMENT = 1.50f // +50% enhancement for Big Bosses
    }

    internal fun playerBaseScale(heloClass: HelicopterClass): Float = when (heloClass) {
        HelicopterClass.SCOUT -> 1.78f
        HelicopterClass.HEAVY_GUNSHIP -> 1.64f
        HelicopterClass.STEALTH -> 1.72f
        HelicopterClass.ULTIMATE_WAR -> 1.68f
    }

    internal fun playerModelScale(heloClass: HelicopterClass): Float =
        playerBaseScale(heloClass) * PLAYER_SCALE_MULTIPLIER

    internal fun enemyBaseScale(category: EnemyCategory): Float = when (category) {
        EnemyCategory.INFANTRY_SOLDIER -> 2.45f
        EnemyCategory.ROCKET_SOLDIER -> 2.35f
        EnemyCategory.WATCHTOWER_SNIPER -> 2.05f
        EnemyCategory.AA_TURRET -> 1.95f
        EnemyCategory.MISSILE_LAUNCHER -> 1.85f
        EnemyCategory.GROUND_TANK -> 1.85f
        EnemyCategory.ATTACK_HELICOPTER -> 1.85f
        EnemyCategory.FIGHTER_AIRCRAFT -> 1.85f
    }

    internal fun enemyVisualScale(category: EnemyCategory): Float {
        val multiplier = if (category == EnemyCategory.ATTACK_HELICOPTER || category == EnemyCategory.FIGHTER_AIRCRAFT) {
            AIR_ENEMY_SCALE_MULTIPLIER
        } else {
            ENEMY_SCALE_MULTIPLIER
        }
        return enemyBaseScale(category) * multiplier
    }

    internal fun airEnemyDrawScale(enemy: EnemyTarget): Float {
        val roleVisualBoost = when {
            enemy.isMiniBoss -> 1.28f
            enemy.isHeavyUnit -> 1.14f
            else -> 1.0f
        }
        val enhancement = if (!enemy.isGroundUnit) AIR_ENEMY_SIZE_ENHANCEMENT else 1.0f
        return enemyVisualScale(enemy.category) * 1.16f * roleVisualBoost * enhancement
    }

    internal fun bossVisualScale(@Suppress("UNUSED_PARAMETER") boss: BossCombatEntity): Float =
        BOSS_SCALE_MULTIPLIER

    internal fun bossDrawScale(boss: BossCombatEntity): Float =
        bossVisualScale(boss) * BOSS_SIZE_ENHANCEMENT

    internal fun bossHealthBarOffset(boss: BossCombatEntity): Float {
        val bScale = bossVisualScale(boss)
        val baseOffset = when (boss.endlessBossType) {
            EndlessBossType.HEAVY_TANK_BOSS -> 64f
            EndlessBossType.WAR_HELICOPTER_BOSS -> 62f
            EndlessBossType.ELITE_MECH_SOLDIER_BOSS -> 60f
            EndlessBossType.HEAVY_AIRCRAFT_BOSS -> 56f
            null -> when (boss.empire) {
                EmpireType.DRAGON -> 58f
                EmpireType.ALIEN -> 54f
                EmpireType.ORC -> 58f
                EmpireType.HUMAN -> 60f
            }
        }
        return baseOffset * bScale
    }

    internal fun enemyHealthBarOffset(category: EnemyCategory): Float = when (category) {
        EnemyCategory.INFANTRY_SOLDIER -> 58f * ENEMY_SCALE_MULTIPLIER
        EnemyCategory.ROCKET_SOLDIER -> 64f * ENEMY_SCALE_MULTIPLIER
        EnemyCategory.WATCHTOWER_SNIPER -> 64f * ENEMY_SCALE_MULTIPLIER
        EnemyCategory.AA_TURRET -> 68f * ENEMY_SCALE_MULTIPLIER
        EnemyCategory.MISSILE_LAUNCHER -> 74f * ENEMY_SCALE_MULTIPLIER
        EnemyCategory.GROUND_TANK -> 76f * ENEMY_SCALE_MULTIPLIER
        EnemyCategory.ATTACK_HELICOPTER -> 78f * AIR_ENEMY_SCALE_MULTIPLIER
        EnemyCategory.FIGHTER_AIRCRAFT -> 74f * AIR_ENEMY_SCALE_MULTIPLIER
    }

    fun render(
        scope: DrawScope,
        engine: GameEngine,
        width: Float,
        height: Float
    ) {
        if (!width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) return
        val camera = engine.camera
        if (!camera.x.isFinite() || !camera.y.isFinite() || !camera.z.isFinite()) return
        val safeZoom = if (camera.zoom.isFinite()) camera.zoom.coerceIn(Camera3D.MIN_ZOOM, Camera3D.MAX_ZOOM) else Camera3D.DEFAULT_ZOOM
        val invZoom = (1f / safeZoom).coerceAtLeast(1f)
        val minVisY = camera.y - (22f * invZoom).coerceAtMost(28f)
        val maxVisY = camera.y + 165f * invZoom
        val minVisX = camera.x - 220f * invZoom
        val maxVisX = camera.x + 220f * invZoom

        val rawHorizonY = camera.project(Vector3D(camera.x, camera.y + 240f, 0f), width, height)?.screenPos?.y
            ?: (height * 0.46f)
        val horizonY = if (rawHorizonY.isFinite()) rawHorizonY.coerceIn(height * 0.22f, height * 0.64f) else height * 0.46f

        // Strictly contain all battlefield rendering within exact viewport bounds (zero edge protrusion)
        scope.clipRect(left = 0f, top = 0f, right = width, bottom = height) {
            // 1. Cheerful Cartoon-Anime Sky / Atmosphere & Parallax Horizon
            val skyVariation = ((engine.currentWave - 1).coerceAtLeast(0) + engine.endlessBossesDefeated) % 4
            drawAtmosphere(scope, camera, engine.player.pos.z, horizonY, width, height, engine.selectedEmpire, skyVariation)

            // 2. 3D Scrolling Battlefield Ground & Clean Terrain Landscape (roads/paths removed)
            drawGroundTerrain(scope, camera, horizonY, width, height, engine.selectedEmpire)

            // 3. 3D Terrain Structures & Installations
            drawStructures(scope, camera, engine.structures, width, height)

            // 4. Environmental Hazards (Artillery Craters, Plasma Lightning, Smog Pits, EMP Grid)
            drawHazards(scope, camera, engine.hazards, width, height)

            // 5. Ground Shadows
            drawShadows(scope, camera, engine, width, height)

            // 4. Ground-level Enemies (excluding ground AA turrets) - zero-allocation pass
            for (enemy in engine.enemies) {
                if (enemy.isGroundUnit &&
                    enemy.category != EnemyCategory.AA_TURRET &&
                    enemy.pos.y in minVisY..maxVisY &&
                    enemy.pos.x in minVisX..maxVisX
                ) {
                    drawEnemy3D(scope, camera, enemy, width, height)
                }
            }

            // 5. Aerial Enemies (Attack Helicopters, Fighters) - zero-allocation pass
            for (enemy in engine.enemies) {
                if (!enemy.isGroundUnit &&
                    enemy.pos.y in minVisY..maxVisY &&
                    enemy.pos.x in minVisX..maxVisX
                ) {
                    drawEnemy3D(scope, camera, enemy, width, height)
                }
            }

            // 6. Boss Entity in 3D
            engine.activeBoss?.let { boss ->
                drawBoss3D(scope, camera, boss, width, height)
            }

            // 7. Player Helicopter
            drawPlayerHelicopter3D(scope, camera, engine.player, width, height)

            // 8. Homing Rockets (Player MRL & Enemy Homing Rockets)
            for (rocket in engine.rockets) {
                if (rocket.pos.y in (minVisY - 30f * invZoom)..(maxVisY + 30f * invZoom)) {
                    drawRocket3D(scope, camera, rocket, width, height)
                }
            }

            // 9. Guided Missiles
            for (missile in engine.missiles) {
                if (missile.pos.y in (minVisY - 30f * invZoom)..(maxVisY + 30f * invZoom)) {
                    drawMissile3D(scope, camera, missile, width, height)
                }
            }

            // 9b. Big Boss Falling Bomb Salvos & Target Blast Zones
            for (bomb in engine.bossBombs) {
                if (bomb.pos.y in (minVisY - 35f * invZoom)..(maxVisY + 35f * invZoom)) {
                    drawBossBomb3D(scope, camera, bomb, width, height)
                }
            }

            // 10. Bullets & Tracers
            for (bullet in engine.bullets) {
                if (bullet.pos.y in minVisY..maxVisY && bullet.pos.x in minVisX..maxVisX) {
                    drawBullet3D(scope, camera, bullet, width, height)
                }
            }

            // 11. Particles & Explosions
            for (particle in engine.particles) {
                if (particle.pos.y in minVisY..maxVisY && particle.pos.x in minVisX..maxVisX) {
                    drawParticle(scope, camera, particle, width, height)
                }
            }

            // 12. 3D Target-Lock Reticle
            drawTargetLockReticle(scope, camera, engine, width, height)
        }
    }

    private fun drawAtmosphere(
        scope: DrawScope,
        camera: Camera3D,
        playerAltitude: Float,
        horizonY: Float,
        width: Float,
        height: Float,
        empire: EmpireType,
        skyVariation: Int = 0
    ) {
        val baseSkyTop: Color
        val baseSkyMid: Color
        val baseSkyHorizon: Color
        val ridgeFarColor: Color
        val ridgeNearColor: Color
        val ridgeCapColor: Color
        val hazeColor: Color
        val sunDiscColor: Color
        val accentGlowColor: Color
        val cloudBodyColor: Color
        val cloudShadeColor: Color

        // Cheerful bright cyan-blue anime daytime sky by default (skyVariation 0 & 2),
        // with optional golden sunrise (1) and warm sunset / deep-blue twilight (3) cycle variations.
        when (skyVariation) {
            1 -> {
                // Golden Sunrise
                baseSkyTop = Color(0xFF0099D6)
                baseSkyMid = Color(0xFF56C8FF)
                baseSkyHorizon = Color(0xFFFFD88A)
                hazeColor = Color(0xFFFFE5B4)
                sunDiscColor = Color(0xFFFFF59D)
                accentGlowColor = Color(0x55FFD54F)
                cloudBodyColor = Color(0xFFFFFBF2)
                cloudShadeColor = Color(0xFFFFE0B2)
            }
            3 -> {
                // Warm Sunset / Deep-Blue Twilight blend keeping bright high-contrast enemy readability
                when (empire) {
                    EmpireType.ALIEN, EmpireType.HUMAN -> {
                        // Deep-blue twilight
                        baseSkyTop = Color(0xFF0A3D82)
                        baseSkyMid = Color(0xFF1976D2)
                        baseSkyHorizon = Color(0xFF64B5F6)
                        hazeColor = Color(0xFF90CAF9)
                        sunDiscColor = Color(0xFFE1F5FE)
                        accentGlowColor = Color(0x4440C4FF)
                        cloudBodyColor = Color(0xFFF0F9FF)
                        cloudShadeColor = Color(0xFFBBDEFB)
                    }
                    else -> {
                        // Warm cartoon sunset
                        baseSkyTop = Color(0xFF1576C4)
                        baseSkyMid = Color(0xFF4FB6E8)
                        baseSkyHorizon = Color(0xFFFFA775)
                        hazeColor = Color(0xFFFFC9A6)
                        sunDiscColor = Color(0xFFFFE082)
                        accentGlowColor = Color(0x55FF8A65)
                        cloudBodyColor = Color(0xFFFFF8F3)
                        cloudShadeColor = Color(0xFFFFCCBC)
                    }
                }
            }
            else -> {
                // Crisp Cheerful Cartoon-Anime Bright Cyan-Blue Daytime Sky
                baseSkyTop = Color(0xFF00B4F0)
                baseSkyMid = Color(0xFF5EE2FF)
                baseSkyHorizon = Color(0xFFC2F5FF)
                hazeColor = Color(0xFFDFF9FF)
                sunDiscColor = Color(0xFFFFF9C4)
                accentGlowColor = Color(0x4DFFF59D)
                cloudBodyColor = Color(0xFFFFFFFF)
                cloudShadeColor = Color(0xFFD6F2FF)
            }
        }

        // Stylized colorful distant mountains tuned per empire while remaining vibrant & distinct
        when (empire) {
            EmpireType.DRAGON -> {
                ridgeFarColor = Color(0xFF7B5EA7)
                ridgeNearColor = Color(0xFF5C4785)
                ridgeCapColor = Color(0xFFFFCCBC)
            }
            EmpireType.ALIEN -> {
                ridgeFarColor = Color(0xFF3E8FB8)
                ridgeNearColor = Color(0xFF286992)
                ridgeCapColor = Color(0xFFB2EBF2)
            }
            EmpireType.ORC -> {
                ridgeFarColor = Color(0xFF5E9F69)
                ridgeNearColor = Color(0xFF427D4E)
                ridgeCapColor = Color(0xFFDCE775)
            }
            EmpireType.HUMAN -> {
                ridgeFarColor = Color(0xFF4C99C9)
                ridgeNearColor = Color(0xFF3478A6)
                ridgeCapColor = Color(0xFFFFFFFF)
            }
        }

        val altFactor = ((playerAltitude - 7.5f) / 5.5f).coerceIn(0f, 1f)
        val altBucket = (altFactor * 20f).toInt()
        val horizonBucket = horizonY.toInt()
        val skyTop = lerp(baseSkyTop, Color(0xFF0087C7), altFactor * 0.16f)
        val skyMid = lerp(baseSkyMid, baseSkyTop, altFactor * 0.10f)
        val skyHorizon = lerp(baseSkyHorizon, hazeColor, (1f - altFactor) * 0.14f)

        val hazeTop = (horizonY - height * 0.14f).coerceAtLeast(0f)
        val hazeBottom = (horizonY + height * 0.10f).coerceAtMost(height).coerceAtLeast(hazeTop + 1f)

        if (cachedSkyBrush == null || cachedHazeBrush == null || cachedGroundDepthBrush == null ||
            cachedSkyHeight != height || cachedSkyEmpire != empire ||
            cachedSkyAltBucket != altBucket || cachedHorizonYInt != horizonBucket ||
            cachedSkyVariation != skyVariation
        ) {
            val horizonEndY = (horizonY + height * 0.04f).coerceAtLeast(1f)
            cachedSkyBrush = Brush.verticalGradient(
                colors = listOf(skyTop, skyMid, skyHorizon),
                startY = 0f,
                endY = horizonEndY
            )
            val hazeAlpha = 0.42f - altFactor * 0.12f
            cachedHazeBrush = Brush.verticalGradient(
                colors = listOf(Color.Transparent, hazeColor.copy(alpha = hazeAlpha), Color.Transparent),
                startY = hazeTop,
                endY = hazeBottom
            )
            val groundDepthTop = (horizonY - height * 0.06f).coerceAtLeast(0f)
            cachedGroundDepthBrush = Brush.verticalGradient(
                colors = listOf(
                    hazeColor.copy(alpha = hazeAlpha * 0.78f),
                    Color.Transparent,
                    Color(0x36070B12)
                ),
                startY = groundDepthTop,
                endY = height.coerceAtLeast(1f)
            )
            cachedSkyHeight = height
            cachedSkyEmpire = empire
            cachedSkyAltBucket = altBucket
            cachedHorizonYInt = horizonBucket
            cachedSkyVariation = skyVariation
        }

        scope.drawRect(
            brush = cachedSkyBrush!!,
            size = Size(width, height)
        )

        // Cheerful Cartoon Sun Glow & Disc
        val glowParallaxX = (-camera.x * 0.22f).coerceIn(-width * 0.12f, width * 0.12f)
        val sunCenterX = width * 0.78f + glowParallaxX
        val sunCenterY = (horizonY * 0.34f + altFactor * height * 0.015f).coerceAtLeast(height * 0.08f)
        val sunR = (height * 0.085f).coerceIn(18f, 44f)
        scope.drawCircle(
            color = accentGlowColor,
            radius = sunR * 2.1f,
            center = Offset(sunCenterX, sunCenterY)
        )
        scope.drawCircle(
            color = sunDiscColor.copy(alpha = 0.92f),
            radius = sunR,
            center = Offset(sunCenterX, sunCenterY)
        )

        // Fluffy Multi-Lobe Cartoon White Clouds with soft sky shading
        val cloudSpan = width.coerceAtLeast(1f)
        val cloudParallax1 = ((-camera.x * 0.55f) % cloudSpan + cloudSpan) % cloudSpan
        val cloudParallax2 = ((-camera.x * 0.90f) % cloudSpan + cloudSpan) % cloudSpan
        val cloudY1 = (horizonY * (0.24f + altFactor * 0.04f)).coerceAtLeast(14f)
        val cloudY2 = (horizonY * (0.44f + altFactor * 0.05f)).coerceAtLeast(28f)
        val cloudR1 = (height * 0.055f).coerceIn(14f, 34f)
        val cloudR2 = (height * 0.048f).coerceIn(12f, 28f)

        fun drawFluffyCartoonCloud(cx: Float, cy: Float, r: Float, alpha: Float) {
            val shade = cloudShadeColor.copy(alpha = alpha * 0.92f)
            val fill = cloudBodyColor.copy(alpha = alpha)
            // Soft shaded lower base
            scope.drawOval(
                color = shade,
                topLeft = Offset(cx - r * 1.45f, cy - r * 0.15f),
                size = Size(r * 2.9f, r * 0.95f)
            )
            // Crisp bright upper puffs
            scope.drawCircle(fill, r * 0.78f, Offset(cx - r * 0.75f, cy + r * 0.05f))
            scope.drawCircle(fill, r * 1.02f, Offset(cx, cy - r * 0.22f))
            scope.drawCircle(fill, r * 0.74f, Offset(cx + r * 0.80f, cy + r * 0.06f))
            scope.drawOval(
                color = fill,
                topLeft = Offset(cx - r * 1.25f, cy - r * 0.12f),
                size = Size(r * 2.5f, r * 0.76f)
            )
        }

        for (tile in -1..0) {
            val base1 = cloudParallax1 + tile * cloudSpan
            val base2 = cloudParallax2 + tile * cloudSpan
            drawFluffyCartoonCloud(base1 + width * 0.22f, cloudY1, cloudR1, 0.92f)
            drawFluffyCartoonCloud(base1 + width * 0.68f, cloudY1 * 1.15f, cloudR1 * 0.85f, 0.88f)
            drawFluffyCartoonCloud(base2 + width * 0.45f, cloudY2, cloudR2, 0.84f)
        }

        // Stylized Colorful Distant Mountains (Far & Near Ridge Layers with bright caps)
        val ridgeBaseY = horizonY + height * 0.03f
        val farTileX = ((-camera.x * 0.65f) % cloudSpan + cloudSpan) % cloudSpan
        for (tile in -1..0) {
            val ox = farTileX + tile * cloudSpan
            val ridgeFar = tmpPath.apply {
                reset()
                moveTo(ox, horizonY - height * 0.045f)
                lineTo(ox + width * 0.14f, horizonY - height * 0.125f)
                lineTo(ox + width * 0.31f, horizonY - height * 0.072f)
                lineTo(ox + width * 0.51f, horizonY - height * 0.148f)
                lineTo(ox + width * 0.69f, horizonY - height * 0.085f)
                lineTo(ox + width * 0.87f, horizonY - height * 0.130f)
                lineTo(ox + width, horizonY - height * 0.045f)
                lineTo(ox + width, ridgeBaseY)
                lineTo(ox, ridgeBaseY)
                close()
            }
            scope.drawPath(ridgeFar, ridgeFarColor.copy(alpha = 0.90f), style = Fill)

            // Stylized bright mountain peak highlights
            val cap1 = tmpPath.apply {
                reset()
                moveTo(ox + width * 0.51f, horizonY - height * 0.148f)
                lineTo(ox + width * 0.46f, horizonY - height * 0.118f)
                lineTo(ox + width * 0.56f, horizonY - height * 0.118f)
                close()
            }
            scope.drawPath(cap1, ridgeCapColor.copy(alpha = 0.72f), style = Fill)
        }

        val nearTileX = ((-camera.x * 1.25f) % cloudSpan + cloudSpan) % cloudSpan
        for (tile in -1..0) {
            val ox = nearTileX + tile * cloudSpan
            val ridgeNear = tmpPath.apply {
                reset()
                moveTo(ox, horizonY - height * 0.022f)
                lineTo(ox + width * 0.21f, horizonY - height * 0.078f)
                lineTo(ox + width * 0.44f, horizonY - height * 0.036f)
                lineTo(ox + width * 0.64f, horizonY - height * 0.092f)
                lineTo(ox + width * 0.83f, horizonY - height * 0.052f)
                lineTo(ox + width, horizonY - height * 0.022f)
                lineTo(ox + width, ridgeBaseY)
                lineTo(ox, ridgeBaseY)
                close()
            }
            scope.drawPath(ridgeNear, ridgeNearColor.copy(alpha = 0.96f), style = Fill)
        }

        // Soft atmospheric horizon mist blending stylized mountains cleanly into ground
        scope.drawRect(
            brush = cachedHazeBrush!!,
            topLeft = Offset(0f, hazeTop),
            size = Size(width, (hazeBottom - hazeTop).coerceAtLeast(1f))
        )

        // Subtle high-altitude sky wind streaks to reinforce airborne flight speed without visual noise
        val streakSpanY = (horizonY * 0.88f).coerceAtLeast(24f)
        val scrollOffset = ((camera.y * 5.2f) % streakSpanY + streakSpanY) % streakSpanY
        for (i in 0..3) {
            val sx = width * (0.16f + i * 0.22f) + ((-camera.x * (0.35f + i * 0.08f)) % 60f)
            val sy = ((i * streakSpanY * 0.27f) + scrollOffset) % streakSpanY
            val len = 18f + (i % 2) * 10f
            scope.drawLine(
                color = Color.White.copy(alpha = 0.16f),
                start = Offset(sx, sy),
                end = Offset(sx, (sy + len).coerceAtMost(horizonY)),
                strokeWidth = 1.6f,
                cap = StrokeCap.Round
            )
        }
    }

    private fun drawGroundTerrain(
        scope: DrawScope,
        camera: Camera3D,
        horizonY: Float,
        width: Float,
        height: Float,
        empire: EmpireType
    ) {
        if (!camera.x.isFinite() || !camera.y.isFinite() || !horizonY.isFinite() || !width.isFinite() || !height.isFinite()) return
        val safeZoom = if (camera.zoom.isFinite()) camera.zoom.coerceIn(Camera3D.MIN_ZOOM, Camera3D.MAX_ZOOM) else Camera3D.DEFAULT_ZOOM
        val invZoom = (1f / safeZoom).coerceAtLeast(1f)
        val endY = camera.y + 145f * invZoom
        if (!endY.isFinite()) return

        val baseTerrainColor: Color
        val soilPatchOuter: Color
        val soilPatchInner: Color

        when (empire) {
            EmpireType.DRAGON -> {
                baseTerrainColor = Color(0xFF2B201C)      // Deep volcanic basalt & ash
                soilPatchOuter = Color(0xFF47291E)        // Baked cinder crust
                soilPatchInner = Color(0xFF6E2712)        // Smoldering ember soil
            }
            EmpireType.ALIEN -> {
                baseTerrainColor = Color(0xFF1A313A)      // Dark xenomorphic alloy terrain
                soilPatchOuter = Color(0xFF282046)        // Crystal moss crust
                soilPatchInner = Color(0xFF392B63)        // Bio-luminous spore bed
            }
            EmpireType.ORC -> {
                baseTerrainColor = Color(0xFF4F462F)      // Scorched sulfur mudland
                soilPatchOuter = Color(0xFF3E3221)        // Diesel-soaked scrap dirt
                soilPatchInner = Color(0xFF2D2317)        // Churning mud trench
            }
            EmpireType.HUMAN -> {
                baseTerrainColor = Color(0xFF3E5B3A)      // Tactical coastal olive woodland
                soilPatchOuter = Color(0xFF5D4B37)        // Natural earth & mud patches
                soilPatchInner = Color(0xFF4C3C2B)        // Rich forest loam
            }
        }

        // 1. Clean viewport-bound ground plane anchored dynamically to the projected horizon (no off-screen polygons)
        val groundFillTop = (horizonY - 2f).coerceAtLeast(0f)
        scope.drawRect(
            color = baseTerrainColor,
            topLeft = Offset(0f, groundFillTop),
            size = Size(width, (height - groundFillTop).coerceAtLeast(1f))
        )

        // 2. Soft organic natural terrain contours (zero hard rectangular blocks, zero roads/paths)
        val cellSize = 20
        val patchSpanX = 92f * invZoom
        val rawStartCellX = ((camera.x - patchSpanX) / cellSize).toLong()
        val rawEndCellX = ((camera.x + patchSpanX) / cellSize).toLong()
        val rawStartCellY = ((camera.y + 6f) / cellSize).toLong()
        val rawEndCellY = (endY / cellSize).toLong()
        // Clamp cell spans strictly so corrupted or extreme camera positions cannot freeze Canvas.draw()
        val maxCellSpanX = 16
        val maxCellSpanY = 16
        val startCellX = rawStartCellX.coerceIn(-100_000_000L, 100_000_000L).toInt()
        val endCellX = minOf(rawEndCellX.coerceIn(-100_000_000L, 100_000_000L).toInt(), startCellX + maxCellSpanX * 2)
        val startCellY = rawStartCellY.coerceIn(-100_000_000L, 100_000_000L).toInt()
        val endCellY = minOf(rawEndCellY.coerceIn(-100_000_000L, 100_000_000L).toInt(), startCellY + maxCellSpanY)

        for (gx in startCellX..endCellX) {
            for (gy in startCellY..endCellY) {
                val hash = (gx * 73856093) xor (gy * 19349663)
                if ((hash and 3) == 1 || (hash and 3) == 2) {
                    val patchX = gx * cellSize + ((hash ushr 3) % 9 - 4).toFloat()
                    val patchY = gy * cellSize + ((hash ushr 7) % 9 - 4).toFloat()
                    val patchW = 5.5f + ((hash ushr 11) and 3) * 1.4f
                    val center = camera.project(Vector3D(patchX, patchY, 0.002f), width, height) ?: continue
                    val rx = (patchW * (center.scale / 18f)).coerceIn(2f, width * 0.14f)
                    if (center.screenPos.x + rx < 0f || center.screenPos.x - rx > width) continue
                    if (center.screenPos.y < groundFillTop || center.screenPos.y > height) continue

                    scope.drawOval(
                        color = soilPatchOuter.copy(alpha = 0.24f),
                        topLeft = Offset(center.screenPos.x - rx, center.screenPos.y - rx * 0.42f),
                        size = Size(rx * 2f, rx * 0.84f)
                    )
                    if ((hash and 7) < 3) {
                        scope.drawOval(
                            color = soilPatchInner.copy(alpha = 0.22f),
                            topLeft = Offset(center.screenPos.x - rx * 0.62f, center.screenPos.y - rx * 0.25f),
                            size = Size(rx * 1.24f, rx * 0.50f)
                        )
                    }
                }
            }
        }

        // 3. Subtle horizontal motion depth lines clipped to viewport width
        val contourStep = 26f
        val maxContourY = camera.y + 135f * invZoom
        var cyLine = (camera.y / contourStep).toInt() * contourStep + contourStep
        var linesDrawn = 0
        val maxContourLines = 24
        while (cyLine.isFinite() && maxContourY.isFinite() && cyLine <= maxContourY && linesDrawn < maxContourLines) {
            val cProj = camera.project(Vector3D(camera.x, cyLine, 0.008f), width, height)
            if (cProj != null && cProj.screenPos.y >= groundFillTop && cProj.screenPos.y <= height) {
                scope.drawLine(
                    color = Color.Black.copy(alpha = 0.055f),
                    start = Offset(0f, cProj.screenPos.y),
                    end = Offset(width, cProj.screenPos.y),
                    strokeWidth = 1.1f
                )
            }
            val nextCy = cyLine + contourStep
            if (!nextCy.isFinite() || nextCy <= cyLine) break
            cyLine = nextCy
            linesDrawn++
        }

        // 4. Perspective horizon haze / near-ground depth overlay
        cachedGroundDepthBrush?.let { depthBrush ->
            val depthTop = (horizonY - height * 0.06f).coerceAtLeast(0f)
            scope.drawRect(
                brush = depthBrush,
                topLeft = Offset(0f, depthTop),
                size = Size(width, (height - depthTop).coerceAtLeast(1f))
            )
        }
    }

    private fun drawStructures(scope: DrawScope, camera: Camera3D, structures: List<TerrainStructure>, width: Float, height: Float) {
        // Keep decorative ground props ahead of the immediate lower HUD / rotor foreground
        val invZoom = (1f / camera.zoom.coerceIn(Camera3D.MIN_ZOOM, Camera3D.MAX_ZOOM)).coerceAtLeast(1f)
        val minVisY = camera.y + 8f
        val maxVisY = camera.y + 180f * invZoom
        val minVisX = camera.x - 240f * invZoom
        val maxVisX = camera.x + 240f * invZoom

        for (struct in structures) {
            if (struct.pos.y < minVisY || struct.pos.y > maxVisY || struct.pos.x < minVisX || struct.pos.x > maxVisX) continue

            val baseProj = camera.project(struct.pos, width, height) ?: continue
            val topPos = Vector3D(struct.pos.x, struct.pos.y, struct.pos.z + struct.height)
            val topProj = camera.project(topPos, width, height) ?: continue

            val s = baseProj.scale
            val cx = baseProj.screenPos.x
            val cy = baseProj.screenPos.y
            val tcx = topProj.screenPos.x
            val tcy = topProj.screenPos.y

            val sw = struct.width * (s / 20f) * 1.5f
            val sh = (cy - tcy).coerceAtLeast(10f)

            when (struct.type) {
                StructureType.VOLCANIC_SPIRE -> {
                    val peakPath = tmpPath.apply {
                        reset()
                        moveTo(cx - sw, cy)
                        lineTo(tcx, tcy)
                        lineTo(cx + sw, cy)
                        close()
                    }
                    scope.drawPath(peakPath, Color(0xFF7D6B5D), style = Fill)
                    scope.drawPath(peakPath, Color(0xFFA69282), style = Stroke(2f))
                    scope.drawCircle(Color(0xFFD98A4E), sw * 0.25f, Offset(tcx, tcy))
                }
                StructureType.DRAGON_CASTLE -> {
                    scope.drawRect(Color(0xFF8C7A6B), Offset(cx - sw, tcy), Size(sw * 2, sh))
                    scope.drawRect(Color(0xFFB59F8E), Offset(cx - sw, tcy), Size(sw * 2, sh), style = Stroke(2f))
                    scope.drawRect(Color(0xFF6B5B4E), Offset(cx - sw - 4f, tcy - 8f), Size(10f, 16f))
                    scope.drawRect(Color(0xFF6B5B4E), Offset(cx + sw - 6f, tcy - 8f), Size(10f, 16f))
                    scope.drawCircle(Color(0xFFE59A4C), 4f, Offset(cx - sw, tcy - 8f))
                    scope.drawCircle(Color(0xFFE59A4C), 4f, Offset(cx + sw, tcy - 8f))
                }
                StructureType.ALIEN_PYLON -> {
                    val pylonPath = tmpPath.apply {
                        reset()
                        moveTo(tcx, tcy - 8f)
                        lineTo(cx + sw * 0.6f, cy - sh * 0.5f)
                        lineTo(cx, cy)
                        lineTo(cx - sw * 0.6f, cy - sh * 0.5f)
                        close()
                    }
                    scope.drawPath(pylonPath, Color(0xFF283A44), style = Fill)
                    scope.drawPath(pylonPath, Color(0xFF00E5FF), style = Stroke(2.2f))
                    scope.drawCircle(Color(0xFF4DD0E1), sw * 0.34f, Offset(cx, cy - sh * 0.5f))
                    scope.drawCircle(Color(0xFFE0F7FA), sw * 0.14f, Offset(cx, cy - sh * 0.5f))
                }
                StructureType.MOTHERSHIP_PORTAL -> {
                    scope.drawOval(Color(0xFF1F2E38), Offset(cx - sw, cy - sw * 0.5f), Size(sw * 2, sw))
                    scope.drawOval(Color(0xFF00B8D4), Offset(cx - sw, cy - sw * 0.5f), Size(sw * 2, sw), style = Stroke(3f))
                    scope.drawOval(Color(0xFF4DD0E1).copy(alpha = 0.55f), Offset(cx - sw * 0.6f, cy - sw * 0.3f), Size(sw * 1.2f, sw * 0.6f))
                }
                StructureType.ORC_WATCHTOWER -> {
                    scope.drawLine(Color(0xFF6B482B), Offset(cx - sw * 0.7f, cy), Offset(cx - sw * 0.4f, tcy), 3.5f)
                    scope.drawLine(Color(0xFF6B482B), Offset(cx + sw * 0.7f, cy), Offset(cx + sw * 0.4f, tcy), 3.5f)
                    scope.drawLine(Color(0xFF6B482B), Offset(cx - sw * 0.6f, cy - sh * 0.5f), Offset(cx + sw * 0.6f, cy - sh * 0.5f), 2.5f)
                    scope.drawRect(Color(0xFF7D5836), Offset(cx - sw * 0.6f, tcy - 4f), Size(sw * 1.2f, 10f))
                    scope.drawRect(Color(0xFF4A331E), Offset(cx - sw * 0.6f, tcy - 4f), Size(sw * 1.2f, 10f), style = Stroke(1.5f))
                }
                StructureType.SIEGE_FORTRESS -> {
                    scope.drawRect(Color(0xFF6B6054), Offset(cx - sw, tcy), Size(sw * 2, sh))
                    scope.drawRect(Color(0xFF4E6B38), Offset(cx - sw, tcy), Size(sw * 2, sh), style = Stroke(2f))
                    scope.drawRect(Color(0xFF5D4028), Offset(cx - sw * 0.5f, cy - sh * 0.5f), Size(sw, 4f))
                }
                StructureType.MILITARY_HANGAR -> {
                    val hangarPath = tmpPath.apply {
                        reset()
                        moveTo(cx - sw, cy)
                        lineTo(cx - sw, cy - sh * 0.6f)
                        quadraticTo(cx, tcy, cx + sw, cy - sh * 0.6f)
                        lineTo(cx + sw, cy)
                        close()
                    }
                    scope.drawPath(hangarPath, Color(0xFF687069), style = Fill)
                    scope.drawPath(hangarPath, Color(0xFF425243), style = Stroke(2f))
                    scope.drawRect(Color(0xFF2E3532), Offset(cx - sw * 0.5f, cy - sh * 0.5f), Size(sw, sh * 0.5f))
                }
                StructureType.RADAR_DOME -> {
                    scope.drawRect(Color(0xFF606861), Offset(cx - sw * 0.5f, cy - sh * 0.4f), Size(sw, sh * 0.4f))
                    scope.drawOval(Color(0xFFA7B0AB), Offset(cx - sw * 0.7f, tcy), Size(sw * 1.4f, sw * 1.1f))
                    scope.drawOval(Color(0xFF3E635B), Offset(cx - sw * 0.7f, tcy), Size(sw * 1.4f, sw * 1.1f), style = Stroke(2f))
                }
                StructureType.MISSILE_SILO -> {
                    scope.drawOval(Color(0xFF5D635B), Offset(cx - sw, cy - sw * 0.5f), Size(sw * 2, sw))
                    scope.drawOval(Color(0xFF3B403A), Offset(cx - sw, cy - sw * 0.5f), Size(sw * 2, sw), style = Stroke(2.5f))
                    scope.drawCircle(Color(0xFF282E2C), sw * 0.35f, Offset(cx, cy))
                    scope.drawCircle(Color(0xFFD96A2B), sw * 0.16f, Offset(cx, cy))
                }
                StructureType.AIRCRAFT_CARRIER_DECK -> {
                    scope.drawRect(Color(0xFF8C877B), Offset(cx - sw, cy - sh), Size(sw * 2, sh))
                }
                StructureType.DENSE_FOREST -> {
                    // Natural brown tree trunks & lush multi-shade green woodland canopy
                    scope.drawLine(Color(0xFF6E4E34), Offset(cx, cy), Offset(cx, cy - sh * 0.35f), (3.5f * (s / 20f)).coerceAtLeast(2f), StrokeCap.Round)
                    scope.drawCircle(Color(0xFF3E6F36), sw * 0.85f, Offset(cx - sw * 0.3f, cy - sh * 0.3f))
                    scope.drawCircle(Color(0xFF4F8745), sw * 0.95f, Offset(cx + sw * 0.2f, cy - sh * 0.4f))
                    scope.drawCircle(Color(0xFF68A158), sw * 0.7f, Offset(cx, tcy))
                }
                StructureType.MOUNTAIN_HILL -> {
                    // Natural earthy brown-stone mountain ridge with crisp white snow peak
                    val mtnPath = tmpPath.apply {
                        reset()
                        moveTo(cx - sw * 1.4f, cy)
                        lineTo(tcx, tcy)
                        lineTo(cx + sw * 1.4f, cy)
                        close()
                    }
                    scope.drawPath(mtnPath, Color(0xFF8A7561), style = Fill)
                    scope.drawPath(mtnPath, Color(0xFFA38E79), style = Stroke(2f))
                    scope.drawCircle(Color(0xFFFAFAFA), sw * 0.26f, Offset(tcx, tcy))
                }
            }
        }
    }

    private fun drawHazards(scope: DrawScope, camera: Camera3D, hazards: List<EnvironmentHazard>, width: Float, height: Float) {
        val invZoom = (1f / camera.zoom.coerceIn(Camera3D.MIN_ZOOM, Camera3D.MAX_ZOOM)).coerceAtLeast(1f)
        val minVisY = camera.y + 4f
        val maxVisY = camera.y + 165f * invZoom
        val minVisX = camera.x - 135f * invZoom
        val maxVisX = camera.x + 135f * invZoom

        for (hazard in hazards) {
            if (hazard.pos.y < minVisY || hazard.pos.y > maxVisY || hazard.pos.x < minVisX || hazard.pos.x > maxVisX) continue
            val baseProj = camera.project(hazard.pos, width, height) ?: continue
            val s = baseProj.scale
            val cx = baseProj.screenPos.x
            val cy = baseProj.screenPos.y
            val rPx = hazard.radius * (s / 20f) * 1.6f

            when (hazard.state) {
                HazardState.WARNING -> {
                    // Pre-impact artillery warning: Scorched dirt crater & rising dust puff (Natural battlefield hazard)
                    val pulse = (sin(hazard.cycleTimer * 10.0f) * 0.5f + 0.5f)
                    scope.drawOval(
                        Color(0xFF261D15).copy(alpha = 0.5f + pulse * 0.3f),
                        Offset(cx - rPx, cy - rPx * 0.45f),
                        Size(rPx * 2, rPx * 0.9f),
                        style = Fill
                    )
                    // Natural earth crater rim
                    scope.drawOval(
                        Color(0xFF4A3828),
                        Offset(cx - rPx, cy - rPx * 0.45f),
                        Size(rPx * 2, rPx * 0.9f),
                        style = Stroke(1.5f)
                    )
                }
                HazardState.ACTIVE -> {
                    // Active explosion / burning wreckage: Real dark charcoal smoke plume & ground crater
                    scope.drawOval(Color(0xFF1E1712), Offset(cx - rPx, cy - rPx * 0.45f), Size(rPx * 2, rPx * 0.9f))
                    // Rising charcoal smoke particles
                    for (step in 1..4) {
                        val smokeY = cy - step * 16f * (s / 20f)
                        val smokeX = cx + sin(step.toFloat() * 1.2f + hazard.cycleTimer * 3f) * 10f * (s / 20f)
                        val smokeR = (rPx * 0.4f) + step * 5f * (s / 20f)
                        scope.drawCircle(
                            Color(0xFF2A2A2A).copy(alpha = (0.55f - step * 0.1f).coerceAtLeast(0.1f)),
                            smokeR,
                            Offset(smokeX, smokeY)
                        )
                    }
                }
                HazardState.DORMANT -> {
                    scope.drawOval(Color(0xFF2A221A).copy(alpha = 0.35f), Offset(cx - rPx * 0.6f, cy - rPx * 0.25f), Size(rPx * 1.2f, rPx * 0.5f))
                }
            }
        }
    }

    private fun drawShadows(scope: DrawScope, camera: Camera3D, engine: GameEngine, width: Float, height: Float) {
        val playerAlt = engine.player.pos.z.coerceAtLeast(1f)
        val playerShadowSpread = (1f + (playerAlt - 9.5f) * 0.03f).coerceIn(0.85f, 1.18f)
        val playerShadowAlpha = (0.46f - (playerAlt - 9.5f) * 0.025f).coerceIn(0.28f, 0.52f)
        val shadowPos = Vector3D(
            engine.player.pos.x + 0.16f * playerAlt,
            engine.player.pos.y - 0.11f * playerAlt,
            0.05f
        )
        val proj = camera.project(shadowPos, width, height)
        if (proj != null) {
            val mScale = playerModelScale(engine.player.heloClass)
            val (baseRx, baseRy) = when (engine.player.heloClass) {
                HelicopterClass.SCOUT -> 1.85f to 1.10f
                HelicopterClass.HEAVY_GUNSHIP -> 2.15f to 1.26f
                HelicopterClass.STEALTH -> 1.95f to 1.16f
                HelicopterClass.ULTIMATE_WAR -> 2.08f to 1.22f
            }
            val rx = proj.scale * baseRx * mScale * playerShadowSpread
            val ry = proj.scale * baseRy * mScale * playerShadowSpread
            // Soft outer penumbra + dense inner umbra
            scope.drawOval(
                Color.Black.copy(alpha = playerShadowAlpha * 0.45f),
                Offset(proj.screenPos.x - rx * 1.18f, proj.screenPos.y - ry * 1.18f),
                Size(rx * 2.36f, ry * 2.36f)
            )
            scope.drawOval(
                Color.Black.copy(alpha = playerShadowAlpha),
                Offset(proj.screenPos.x - rx, proj.screenPos.y - ry),
                Size(rx * 2f, ry * 2f)
            )
        }

        val invZoom = (1f / camera.zoom.coerceIn(Camera3D.MIN_ZOOM, Camera3D.MAX_ZOOM)).coerceAtLeast(1f)
        val minVisY = camera.y - (18f * invZoom).coerceAtMost(24f)
        val maxVisY = camera.y + 165f * invZoom
        for (enemy in engine.enemies) {
            if (enemy.category == EnemyCategory.AA_TURRET) continue
            if (enemy.pos.y !in minVisY..maxVisY) continue
            val isAir = !enemy.isGroundUnit
            val eScale = enemyVisualScale(enemy.category)
            val eShadowMult = if (isAir) AIR_ENEMY_SIZE_ENHANCEMENT else 1.0f
            val eAlt = if (isAir) enemy.pos.z.coerceAtLeast(1f) else 0f
            val sPos = Vector3D(
                enemy.pos.x + (if (isAir) 0.13f * eAlt else 0.38f),
                enemy.pos.y - (if (isAir) 0.10f * eAlt else 0.28f),
                0.03f
            )
            val eProj = camera.project(sPos, width, height) ?: continue
            val airSpread = if (isAir) (1f + (eAlt - 9.5f) * 0.025f).coerceIn(0.88f, 1.15f) else 1f
            val rx = eProj.scale * (if (isAir) 1.45f else 1.15f) * eScale * eShadowMult * airSpread
            val ry = eProj.scale * (if (isAir) 0.85f else 0.7f) * eScale * eShadowMult * airSpread
            val sAlpha = if (isAir) (0.38f - (eAlt - 9.5f) * 0.02f).coerceIn(0.24f, 0.44f) else 0.32f
            scope.drawOval(
                Color.Black.copy(alpha = sAlpha),
                Offset(eProj.screenPos.x - rx, eProj.screenPos.y - ry),
                Size(rx * 2f, ry * 2f)
            )
        }

        engine.activeBoss?.let { boss ->
            val currentPos = boss.pos + boss.chargeOffset
            val bossAlt = currentPos.z.coerceAtLeast(8.0f)
            val bSpread = (1f + (bossAlt - 10.5f) * 0.025f).coerceIn(0.9f, 1.2f)
            val bAlpha = (0.48f - (bossAlt - 10.5f) * 0.02f).coerceIn(0.28f, 0.52f)
            val bProj = camera.project(
                Vector3D(
                    currentPos.x + 0.19f * bossAlt,
                    currentPos.y - 0.14f * bossAlt,
                    0.05f
                ),
                width,
                height
            )
            if (bProj != null) {
                val bScale = bossDrawScale(boss)
                val rx = bProj.scale * 4.5f * bScale * bSpread
                val ry = bProj.scale * 2.8f * bScale * bSpread
                scope.drawOval(
                    Color.Black.copy(alpha = bAlpha * 0.45f),
                    Offset(bProj.screenPos.x - rx * 1.15f, bProj.screenPos.y - ry * 1.15f),
                    Size(rx * 2.3f, ry * 2.3f)
                )
                scope.drawOval(
                    Color.Black.copy(alpha = bAlpha),
                    Offset(bProj.screenPos.x - rx, bProj.screenPos.y - ry),
                    Size(rx * 2f, ry * 2f)
                )
            }
        }
    }

    private fun drawPlayerHelicopter3D(scope: DrawScope, camera: Camera3D, player: PlayerHelo, width: Float, height: Float) {
        val proj = camera.project(player.pos, width, height) ?: return
        val s = proj.scale
        val mScale = playerModelScale(player.heloClass)
        val ps = (s / 20f) * mScale
        val strokeUnit = mScale * (s / 13f).coerceIn(0.45f, 1.25f)
        val cx = proj.screenPos.x
        val cy = proj.screenPos.y

        val roll = player.rollAngle
        val pitch = player.pitchAngle
        val cosR = cos(roll)
        val sinR = sin(roll)
        val cosP = cos(pitch)
        val sinP = sin(pitch)

        fun trans(lx: Float, ly: Float, lz: Float): Offset {
            // Project unit-sized rotated local vertex cleanly in front of camera, then scale around player center
            // by mScale so 3x player models stay centered and never clip behind the camera near plane.
            val py = ly * cosP - lz * sinP
            val pz = ly * sinP + lz * cosP
            val rx = lx * cosR - pz * sinR
            val rz = lx * sinR + pz * cosR
            val unitWorldPt = Vector3D(player.pos.x + rx, player.pos.y + py, player.pos.z + rz)
            val unitProj = camera.project(unitWorldPt, width, height) ?: return Offset(cx, cy)
            return Offset(
                x = cx + (unitProj.screenPos.x - cx) * mScale,
                y = cy + (unitProj.screenPos.y - cy) * mScale
            )
        }

        // Paint fuselage from active HelicopterSkin + class shading
        val armorBody = player.skin.primaryColor
        val accentTrim = player.skin.accentColor
        val armorTopLit = lerp(armorBody, Color.White, 0.24f)
        val armorShadow = lerp(armorBody, Color.Black, 0.36f)
        val panelSeam = lerp(armorBody, Color.Black, 0.65f)

        val heloClass = player.heloClass
        val bodyScaleX = when (heloClass) {
            HelicopterClass.SCOUT -> 0.78f
            HelicopterClass.HEAVY_GUNSHIP -> 1.24f
            HelicopterClass.STEALTH -> 1.04f
            HelicopterClass.ULTIMATE_WAR -> 1.15f
        }
        val bodyScaleY = when (heloClass) {
            HelicopterClass.SCOUT -> 0.90f
            HelicopterClass.HEAVY_GUNSHIP -> 1.10f
            HelicopterClass.STEALTH -> 1.02f
            HelicopterClass.ULTIMATE_WAR -> 1.12f
        }
        val wingSpan = when (heloClass) {
            HelicopterClass.SCOUT -> 2.8f
            HelicopterClass.HEAVY_GUNSHIP -> 4.9f
            HelicopterClass.STEALTH -> 3.6f
            HelicopterClass.ULTIMATE_WAR -> 4.5f
        }

        // 1. Tail Boom & Empennage (Class-differentiated)
        val tailEnd = trans(0f, -5.8f * bodyScaleY, 0.5f)
        val tailFinTop = trans(0f, -6.3f * bodyScaleY, 2.5f)
        val tailFinBase = trans(0f, -5.0f * bodyScaleY, 0.4f)
        val tailBody = trans(0f, -1.7f * bodyScaleY, 0.3f)

        val tailBoomWidth = if (heloClass == HelicopterClass.HEAVY_GUNSHIP) 7f else 5f
        val tailBoomPath = tmpPath.apply {
            reset()
            moveTo(tailBody.x - tailBoomWidth * ps, tailBody.y)
            lineTo(tailEnd.x, tailEnd.y)
            lineTo(tailBody.x + tailBoomWidth * ps, tailBody.y)
            close()
        }
        scope.drawPath(tailBoomPath, armorShadow, style = Fill)
        scope.drawPath(tailBoomPath, panelSeam, style = Stroke(width = 1.5f * strokeUnit))

        // Vertical Fin / Twin Stealth V-Tail
        if (heloClass == HelicopterClass.STEALTH) {
            val vL = trans(-1.0f, -5.8f, 2.3f)
            val vR = trans(1.0f, -5.8f, 2.3f)
            scope.drawLine(armorBody, tailEnd, vL, 4.5f * ps, StrokeCap.Round)
            scope.drawLine(armorBody, tailEnd, vR, 4.5f * ps, StrokeCap.Round)
            scope.drawLine(accentTrim, tailFinBase, vL, 1.8f * strokeUnit, StrokeCap.Round)
            scope.drawLine(accentTrim, tailFinBase, vR, 1.8f * strokeUnit, StrokeCap.Round)
        } else {
            val finPath = tmpPath.apply {
                reset()
                moveTo(tailFinBase.x, tailFinBase.y)
                lineTo(tailFinTop.x, tailFinTop.y)
                lineTo(tailEnd.x, tailEnd.y)
                close()
            }
            scope.drawPath(finPath, armorBody, style = Fill)
            scope.drawPath(finPath, panelSeam, style = Stroke(width = 1.5f * strokeUnit))
        }

        // Horizontal Stabilizer Wings
        val stabSpan = if (heloClass == HelicopterClass.SCOUT) 1.3f else 2.0f
        val stabL = trans(-stabSpan, -4.8f * bodyScaleY, 0.4f)
        val stabR = trans(stabSpan, -4.8f * bodyScaleY, 0.4f)
        scope.drawLine(armorTopLit, stabL, stabR, 5f * ps, StrokeCap.Round)
        scope.drawLine(accentTrim.copy(alpha = 0.75f), stabL, stabR, 1.8f * ps, StrokeCap.Round)

        // Tail Rotor / Ducted Fenestron (Stealth)
        val tailRotorHub = trans(0.35f, -5.9f * bodyScaleY, 1.7f)
        val trAngle = player.tailRotorAngle
        val trRadius = 21f * ps
        if (heloClass == HelicopterClass.STEALTH) {
            scope.drawCircle(armorShadow, trRadius * 0.9f, tailRotorHub, style = Stroke(4.5f * strokeUnit))
            scope.drawCircle(accentTrim.copy(alpha = 0.45f), trRadius * 0.65f, tailRotorHub)
        } else {
            scope.drawCircle(Color(0x33B0BEC5), trRadius, tailRotorHub)
            val tr1 = Offset(tailRotorHub.x + cos(trAngle) * trRadius, tailRotorHub.y + sin(trAngle) * trRadius)
            val tr2 = Offset(tailRotorHub.x - cos(trAngle) * trRadius, tailRotorHub.y - sin(trAngle) * trRadius)
            scope.drawLine(Color(0xFFE2E8F0), tr1, tr2, 2.5f * strokeUnit, StrokeCap.Round)
            scope.drawCircle(panelSeam, 3f * ps, tailRotorHub)
        }

        // 2. Wings & Ordnance Pylons
        val wingRoot = trans(0f, 0.2f, 0.1f)
        val leftWingTip = trans(-wingSpan, if (heloClass == HelicopterClass.ULTIMATE_WAR) 0.9f else 0.1f, -0.1f)
        val rightWingTip = trans(wingSpan, if (heloClass == HelicopterClass.ULTIMATE_WAR) 0.9f else 0.1f, -0.1f)

        val wingThickness = when (heloClass) {
            HelicopterClass.SCOUT -> 5.5f
            HelicopterClass.HEAVY_GUNSHIP -> 10.5f
            else -> 8f
        }
        scope.drawLine(armorBody, wingRoot, leftWingTip, wingThickness * ps, StrokeCap.Round)
        scope.drawLine(armorBody, wingRoot, rightWingTip, wingThickness * ps, StrokeCap.Round)
        scope.drawLine(accentTrim, wingRoot, leftWingTip, 2.4f * ps, StrokeCap.Round)
        scope.drawLine(accentTrim, wingRoot, rightWingTip, 2.4f * ps, StrokeCap.Round)

        // Rocket Pods (not protruding on Stealth internal-bay frame)
        if (heloClass != HelicopterClass.STEALTH) {
            val podScale = if (heloClass == HelicopterClass.HEAVY_GUNSHIP) 1.35f else 0.95f
            val podW = 10f * podScale * ps
            val podH = 22f * podScale * ps
            val podPosL = trans(-wingSpan * 0.65f, 0.3f, -0.2f)
            val podPosR = trans(wingSpan * 0.65f, 0.3f, -0.2f)
            val podBodyColor = lerp(armorShadow, Color(0xFF1F262B), 0.5f)
            scope.drawRoundRect(podBodyColor, Offset(podPosL.x - podW / 2, podPosL.y - podH / 2), Size(podW, podH), androidx.compose.ui.geometry.CornerRadius(3f * strokeUnit))
            scope.drawRoundRect(podBodyColor, Offset(podPosR.x - podW / 2, podPosR.y - podH / 2), Size(podW, podH), androidx.compose.ui.geometry.CornerRadius(3f * strokeUnit))
            scope.drawRoundRect(accentTrim.copy(alpha = 0.7f), Offset(podPosL.x - podW / 2, podPosL.y - podH / 2), Size(podW, podH), androidx.compose.ui.geometry.CornerRadius(3f * strokeUnit), style = Stroke(1.2f * strokeUnit))
            scope.drawRoundRect(accentTrim.copy(alpha = 0.7f), Offset(podPosR.x - podW / 2, podPosR.y - podH / 2), Size(podW, podH), androidx.compose.ui.geometry.CornerRadius(3f * strokeUnit), style = Stroke(1.2f * strokeUnit))
            scope.drawCircle(Color(0xFF111711), 3.5f * ps, Offset(podPosL.x, podPosL.y + podH / 2))
            scope.drawCircle(Color(0xFF111711), 3.5f * ps, Offset(podPosR.x, podPosR.y + podH / 2))
        }

        // Wingtip Missiles / Plasma Conduits
        val misPosL = trans(-wingSpan, if (heloClass == HelicopterClass.ULTIMATE_WAR) 0.9f else 0.4f, -0.3f)
        val misPosR = trans(wingSpan, if (heloClass == HelicopterClass.ULTIMATE_WAR) 0.9f else 0.4f, -0.3f)
        val wingTipColor = if (heloClass == HelicopterClass.ULTIMATE_WAR) accentTrim else Color(0xFF424D42)
        scope.drawLine(wingTipColor, Offset(misPosL.x, misPosL.y - 12f * ps), Offset(misPosL.x, misPosL.y + 12f * ps), 3.8f * strokeUnit, StrokeCap.Round)
        scope.drawLine(wingTipColor, Offset(misPosR.x, misPosR.y - 12f * ps), Offset(misPosR.x, misPosR.y + 12f * ps), 3.8f * strokeUnit, StrokeCap.Round)

        // 3. Main Fuselage (Distinct Silhouette per Class)
        val nosePt = trans(0f, 4.8f * bodyScaleY, -0.2f)
        val noseSideL = trans(-1.45f * bodyScaleX, 3.0f * bodyScaleY, 0f)
        val noseSideR = trans(1.45f * bodyScaleX, 3.0f * bodyScaleY, 0f)
        val sponsonL = trans(-2.35f * bodyScaleX, 0.4f * bodyScaleY, 0.2f)
        val sponsonR = trans(2.35f * bodyScaleX, 0.4f * bodyScaleY, 0.2f)
        val bodyRearL = trans(-1.75f * bodyScaleX, -1.8f * bodyScaleY, 0.3f)
        val bodyRearR = trans(1.75f * bodyScaleX, -1.8f * bodyScaleY, 0.3f)
        val bodyTail = trans(0f, -2.6f * bodyScaleY, 0.3f)

        val fusePath = tmpPath.apply {
            reset()
            moveTo(nosePt.x, nosePt.y)
            lineTo(noseSideR.x, noseSideR.y)
            lineTo(sponsonR.x, sponsonR.y)
            lineTo(bodyRearR.x, bodyRearR.y)
            lineTo(bodyTail.x, bodyTail.y)
            lineTo(bodyRearL.x, bodyRearL.y)
            lineTo(sponsonL.x, sponsonL.y)
            lineTo(noseSideL.x, noseSideL.y)
            close()
        }
        scope.drawPath(fusePath, armorBody, style = Fill)
        scope.drawPath(fusePath, if (heloClass == HelicopterClass.STEALTH || heloClass == HelicopterClass.ULTIMATE_WAR) accentTrim else panelSeam, style = Stroke(width = 2.2f * strokeUnit))

        // Dorsal highlight, upper-left directional rim specular & trim racing stripe
        scope.drawLine(armorTopLit, nosePt, bodyTail, 4.2f * ps, StrokeCap.Round)
        scope.drawLine(lerp(armorTopLit, Color.White, 0.38f).copy(alpha = 0.78f), nosePt, noseSideL, 2.2f * ps, StrokeCap.Round)
        scope.drawLine(accentTrim.copy(alpha = 0.85f), noseSideL, sponsonL, 2.0f * ps, StrokeCap.Round)
        scope.drawLine(accentTrim.copy(alpha = 0.85f), noseSideR, sponsonR, 2.0f * ps, StrokeCap.Round)

        // Engine Exhaust Fairings / Plasma Nacelles
        val engL = trans(-1.35f * bodyScaleX, -0.8f * bodyScaleY, 0.8f)
        val engR = trans(1.35f * bodyScaleX, -0.8f * bodyScaleY, 0.8f)
        scope.drawOval(armorShadow, Offset(engL.x - 5f * ps, engL.y - 7f * ps), Size(10f * ps, 14f * ps))
        scope.drawOval(armorShadow, Offset(engR.x - 5f * ps, engR.y - 7f * ps), Size(10f * ps, 14f * ps))
        if (heloClass == HelicopterClass.ULTIMATE_WAR) {
            scope.drawCircle(accentTrim.copy(alpha = 0.8f), 3.2f * ps, engL)
            scope.drawCircle(accentTrim.copy(alpha = 0.8f), 3.2f * ps, engR)
        }

        // 4. Cockpit Canopy
        val canopyNose = trans(0f, 3.8f * bodyScaleY, 0.5f)
        val canopyGunnerL = trans(-0.85f * bodyScaleX, 2.5f * bodyScaleY, 0.7f)
        val canopyGunnerR = trans(0.85f * bodyScaleX, 2.5f * bodyScaleY, 0.7f)
        val canopyPilotL = trans(-0.95f * bodyScaleX, 0.9f * bodyScaleY, 0.9f)
        val canopyPilotR = trans(0.95f * bodyScaleX, 0.9f * bodyScaleY, 0.9f)
        val canopyAft = trans(0f, 0.2f, 0.8f)

        val canopyPath = tmpPath.apply {
            reset()
            moveTo(canopyNose.x, canopyNose.y)
            lineTo(canopyGunnerR.x, canopyGunnerR.y)
            lineTo(canopyPilotR.x, canopyPilotR.y)
            lineTo(canopyAft.x, canopyAft.y)
            lineTo(canopyPilotL.x, canopyPilotL.y)
            lineTo(canopyGunnerL.x, canopyGunnerL.y)
            close()
        }
        val canopyGlass = if (heloClass == HelicopterClass.ULTIMATE_WAR) Color(0xFF0A2E3D) else Color(0xFF141D26)
        scope.drawPath(canopyPath, canopyGlass, style = Fill)
        scope.drawPath(canopyPath, accentTrim.copy(alpha = 0.65f), style = Stroke(width = 2.0f * strokeUnit))
        scope.drawLine(Color.White.copy(alpha = 0.45f), canopyNose, canopyPilotR, 1.5f * strokeUnit)
        if (heloClass == HelicopterClass.HEAVY_GUNSHIP || heloClass == HelicopterClass.ULTIMATE_WAR) {
            scope.drawLine(panelSeam, canopyGunnerL, canopyGunnerR, 2f * strokeUnit)
        }

        // 5. Chin-Mounted Chain / Plasma Turret
        val turretGimbal = trans(0f, 4.4f * bodyScaleY, -0.6f)
        val barrelEnd = trans(0f, 5.8f * bodyScaleY, -0.7f)
        scope.drawCircle(panelSeam, 6f * ps, turretGimbal)
        scope.drawLine(Color(0xFF111411), turretGimbal, barrelEnd, 4.5f * ps, StrokeCap.Square)
        scope.drawCircle(if (heloClass == HelicopterClass.ULTIMATE_WAR) accentTrim else Color(0xFF2A342A), 3f * ps, barrelEnd)

        if (player.activeMuzzleFlash) {
            scope.drawCircle(if (heloClass == HelicopterClass.ULTIMATE_WAR) accentTrim else Color(0xFFFFB300), 16f * ps, barrelEnd)
            scope.drawCircle(Color.White, 7f * ps, barrelEnd)
        }

        // 6. Main Rotor Assembly (Class-differentiated blade count & coaxial rotor on APEX)
        val mastHub = trans(0f, 0.4f, 1.6f)
        val rotorR = when (heloClass) {
            HelicopterClass.SCOUT -> 72f * ps
            HelicopterClass.HEAVY_GUNSHIP -> 96f * ps
            HelicopterClass.STEALTH -> 84f * ps
            HelicopterClass.ULTIMATE_WAR -> 92f * ps
        }

        scope.drawCircle(panelSeam, 7f * ps, mastHub)
        scope.drawCircle(accentTrim.copy(alpha = 0.8f), 4f * ps, mastHub)

        scope.drawCircle(
            brush = Brush.radialGradient(
                listOf(Color(0x44B0BEC5), Color(0x18B0BEC5), Color.Transparent),
                center = mastHub,
                radius = rotorR
            ),
            radius = rotorR,
            center = mastHub
        )

        val bladeCount = when (heloClass) {
            HelicopterClass.SCOUT -> 3
            HelicopterClass.STEALTH -> 5
            else -> 4
        }
        val angle = player.mainRotorAngle
        for (i in 0 until bladeCount) {
            val bladeAngle = angle + (i * (kotlin.math.PI.toFloat() * 2f) / bladeCount)
            val bladeEnd = Offset(
                mastHub.x + cos(bladeAngle) * rotorR * cosR,
                mastHub.y + sin(bladeAngle) * rotorR * 0.72f
            )
            scope.drawLine(Color(0xFF212529), mastHub, bladeEnd, 4.0f * strokeUnit, StrokeCap.Round)
            val tipPos = Offset(
                mastHub.x + cos(bladeAngle) * (rotorR * 0.88f) * cosR,
                mastHub.y + sin(bladeAngle) * (rotorR * 0.88f) * 0.72f
            )
            scope.drawLine(accentTrim, tipPos, bladeEnd, 4.2f * strokeUnit, StrokeCap.Round)
        }
        if (heloClass == HelicopterClass.ULTIMATE_WAR) {
            val upperHub = trans(0f, 0.4f, 2.0f)
            for (i in 0 until 4) {
                val contraAngle = -angle * 1.15f + (i * kotlin.math.PI.toFloat() / 2f)
                val contraEnd = Offset(
                    upperHub.x + cos(contraAngle) * rotorR * 0.78f * cosR,
                    upperHub.y + sin(contraAngle) * rotorR * 0.56f
                )
                scope.drawLine(Color(0xFF37474F), upperHub, contraEnd, 3.0f * strokeUnit, StrokeCap.Round)
            }
        }

        // 7. Combat Status Auras: Countermeasure Flare Pulse, Overdrive Ready Glow, and Hit Flash
        if (player.flareActiveTimer > 0f) {
            val flareR = 76f * ps
            scope.drawCircle(
                Color(0x5500E5FF),
                flareR,
                Offset(cx, cy),
                style = Stroke(4f * strokeUnit)
            )
            scope.drawCircle(
                Color(0x22FFD600),
                flareR * 0.8f,
                Offset(cx, cy)
            )
        }
        if (player.overdriveBeamTimer > 0f || player.overdriveCharge >= 100f) {
            scope.drawCircle(
                Color(0x6600E5FF),
                48f * ps,
                Offset(cx, cy),
                style = Stroke(2.5f * strokeUnit)
            )
        }
        if (player.hitFlashTimer > 0f) {
            scope.drawCircle(
                Color(0x66FF1744),
                56f * ps,
                Offset(cx, cy),
                style = Stroke(3.5f * strokeUnit)
            )
        }
    }

    /**
     * Renders 3D models for all 8 Enemy Types with enlarged proportional scale and high combat visibility
     */
    private fun drawEnemy3D(scope: DrawScope, camera: Camera3D, enemy: EnemyTarget, width: Float, height: Float) {
        if (enemy.category == EnemyCategory.AA_TURRET) return
        val proj = camera.project(enemy.pos, width, height) ?: return
        val s = proj.scale
        val unitScale = s / 20f
        val eScale = enemyVisualScale(enemy.category)
        val es = unitScale * eScale
        val cx = proj.screenPos.x
        val cy = proj.screenPos.y

        val airEnhancement = if (!enemy.isGroundUnit) AIR_ENEMY_SIZE_ENHANCEMENT else 1.0f
        val airEs = unitScale * airEnemyDrawScale(enemy)
        val characterEmpire = enemy.visualEmpire

        when (enemy.category) {
            EnemyCategory.ATTACK_HELICOPTER -> {
                val sprite = spriteAtlas?.getEnemySprite(characterEmpire, EnemyCategory.ATTACK_HELICOPTER)
                if (sprite != null) {
                    drawCartoonEnemyHelicopterSprite(scope, enemy, sprite, cx, cy, airEs)
                } else {
                    // Fallback vector silhouette when instantiated without Android Resources in unit tests
                    val w = 46f * airEs
                    val h = 64f * airEs
                    val fusePath = tmpPath.apply {
                        reset()
                        moveTo(cx, cy + h * 0.45f)
                        lineTo(cx + w * 0.45f, cy + h * 0.15f)
                        lineTo(cx + w * 0.35f, cy - h * 0.35f)
                        lineTo(cx, cy - h * 0.5f)
                        lineTo(cx - w * 0.35f, cy - h * 0.35f)
                        lineTo(cx - w * 0.45f, cy + h * 0.15f)
                        close()
                    }
                    scope.drawPath(fusePath, characterEmpire.primaryColor, style = Fill)
                    scope.drawPath(fusePath, Color(0xFF1E293B), style = Stroke((2.5f * eScale).coerceAtLeast(1.4f)))
                    scope.drawOval(Color(0xFFFFD54F), Offset(cx - w * 0.2f, cy + h * 0.1f), Size(w * 0.4f, h * 0.25f))
                    val rR = 50f * airEs
                    val rAngle = enemy.rotorAngle
                    scope.drawLine(
                        Color(0xFFF1F5F9),
                        Offset(cx + cos(rAngle) * rR, cy + sin(rAngle) * rR * 0.65f),
                        Offset(cx - cos(rAngle) * rR, cy - sin(rAngle) * rR * 0.65f),
                        (4f * eScale).coerceAtLeast(1.8f),
                        StrokeCap.Round
                    )
                }
            }

            EnemyCategory.FIGHTER_AIRCRAFT -> {
                val sprite = spriteAtlas?.getEnemySprite(characterEmpire, EnemyCategory.FIGHTER_AIRCRAFT)
                if (sprite != null) {
                    drawCartoonEnemyJetSprite(scope, enemy, sprite, cx, cy, airEs)
                } else {
                    // Fallback vector silhouette when instantiated without Android Resources in unit tests
                    val span = 56f * airEs
                    val len = 68f * airEs
                    val nose = Offset(cx, cy + len * 0.55f)
                    val wingL = Offset(cx - span, cy - len * 0.15f)
                    val wingR = Offset(cx + span, cy - len * 0.15f)
                    val tail = Offset(cx, cy - len * 0.45f)
                    val jetPath = tmpPath.apply {
                        reset()
                        moveTo(nose.x, nose.y)
                        lineTo(wingR.x, wingR.y)
                        lineTo(cx + span * 0.35f, cy - len * 0.3f)
                        lineTo(tail.x, tail.y)
                        lineTo(cx - span * 0.35f, cy - len * 0.3f)
                        lineTo(wingL.x, wingL.y)
                        close()
                    }
                    scope.drawPath(jetPath, characterEmpire.primaryColor, style = Fill)
                    scope.drawPath(jetPath, Color(0xFF1E293B), style = Stroke((2.5f * eScale).coerceAtLeast(1.4f)))
                    scope.drawOval(Color(0xFF93C5FD), Offset(cx - span * 0.10f, cy + len * 0.12f), Size(span * 0.20f, len * 0.22f))
                }
            }

            EnemyCategory.GROUND_TANK -> {
                // Heavy Ground Battle Tank: Natural olive-earth armored chassis, treads, rotating cannon
                val tw = 48f * es
                val th = 56f * es

                val treadW = 10f * es
                val cornerR = androidx.compose.ui.geometry.CornerRadius(3f * eScale)
                scope.drawRoundRect(Color(0xFF2B2825), Offset(cx - tw / 2 - treadW * 0.6f, cy - th / 2), Size(treadW, th), cornerR)
                scope.drawRoundRect(Color(0xFF2B2825), Offset(cx + tw / 2 - treadW * 0.4f, cy - th / 2), Size(treadW, th), cornerR)
                scope.drawRoundRect(Color(0xFF5A524A), Offset(cx - tw / 2 - treadW * 0.6f, cy - th / 2), Size(treadW, th), cornerR, style = Stroke(1.5f * eScale))
                scope.drawRoundRect(Color(0xFF5A524A), Offset(cx + tw / 2 - treadW * 0.4f, cy - th / 2), Size(treadW, th), cornerR, style = Stroke(1.5f * eScale))

                val hullR = androidx.compose.ui.geometry.CornerRadius(6f * eScale)
                scope.drawRoundRect(Color(0xFF5B664E), Offset(cx - tw / 2, cy - th * 0.45f), Size(tw, th * 0.9f), hullR)
                scope.drawRoundRect(Color(0xFF3E4734), Offset(cx - tw / 2, cy - th * 0.45f), Size(tw, th * 0.9f), hullR, style = Stroke(2f * eScale))
                scope.drawLine(Color(0x66DCE7D0), Offset(cx - tw * 0.42f, cy - th * 0.36f), Offset(cx + tw * 0.36f, cy - th * 0.36f), (2.2f * eScale).coerceAtLeast(1.4f), StrokeCap.Round)

                // Rotating Heavy Turret & Extended Cannon Barrel pointing accurately toward player
                val tAngle = enemy.turretAngle
                val bLen = 34f * es
                val barrelEnd = Offset(cx + sin(tAngle) * bLen, cy - cos(tAngle) * bLen)
                scope.drawLine(Color(0xFF2B3028), Offset(cx, cy), barrelEnd, (6f * es).coerceAtLeast(3f), StrokeCap.Round)
                scope.drawLine(Color(0xFFDDE3D8), Offset(cx, cy), barrelEnd, (2f * es).coerceAtLeast(1.2f), StrokeCap.Round)
                scope.drawCircle(Color(0xFF47523C), 15f * es, Offset(cx, cy))
                scope.drawCircle(Color(0xFFF2EFE9), 5f * es, Offset(cx, cy))
            }

            EnemyCategory.AA_TURRET -> Unit

            EnemyCategory.MISSILE_LAUNCHER -> {
                // Mobile SAM Launcher Truck
                val w = 42f * es
                val h = 64f * es
                val wheelW = 5f * es
                val wheelH = 10f * es
                for (factor in samWheelFactors) {
                    val wy = h * factor
                    scope.drawRect(Color(0xFF2B2825), Offset(cx - w / 2 - wheelW * 0.8f, cy + wy - wheelH / 2f), Size(wheelW, wheelH))
                    scope.drawRect(Color(0xFF2B2825), Offset(cx + w / 2 - wheelW * 0.2f, cy + wy - wheelH / 2f), Size(wheelW, wheelH))
                }
                val truckCorner = androidx.compose.ui.geometry.CornerRadius(4f * eScale)
                scope.drawRoundRect(Color(0xFF5C6658), Offset(cx - w / 2, cy - h / 2), Size(w, h), truckCorner)
                scope.drawRoundRect(Color(0xFF3D453B), Offset(cx - w / 2, cy - h / 2), Size(w, h), truckCorner, style = Stroke(2f * eScale))

                scope.drawRoundRect(Color(0xFF3D423F), Offset(cx - w * 0.35f, cy - h * 0.25f), Size(w * 0.7f, h * 0.45f), androidx.compose.ui.geometry.CornerRadius(3f * eScale))
                for (i in -1..1) {
                    scope.drawCircle(Color(0xFFD95338), 4f * es, Offset(cx + i * 8f * es, cy - h * 0.3f))
                    scope.drawCircle(Color.White, 1.5f * es, Offset(cx + i * 8f * es, cy - h * 0.3f))
                }
            }

            EnemyCategory.INFANTRY_SOLDIER -> {
                // Ground Machine Gun Infantry Soldier with animated patrol stride and rotating rifle
                val r = 15f * es
                val stride = sin(enemy.strafePhase * 8f) * (r * 0.35f)
                // Ground shadow anchored under boots for clear contrast against terrain
                scope.drawOval(Color(0x55221A12), Offset(cx - r * 0.85f, cy + r * 0.35f), Size(r * 1.7f, r * 0.75f))
                // Walking boots / legs
                scope.drawLine(Color(0xFF3D342B), Offset(cx - r * 0.28f, cy), Offset(cx - r * 0.28f, cy + r * 0.65f + stride), (3f * es).coerceAtLeast(2.2f), StrokeCap.Round)
                scope.drawLine(Color(0xFF3D342B), Offset(cx + r * 0.28f, cy), Offset(cx + r * 0.28f, cy + r * 0.65f - stride), (3f * es).coerceAtLeast(2.2f), StrokeCap.Round)
                // Tactical vest torso & sunlit olive helmet
                scope.drawCircle(Color(0xFF4A5D3F), r * 0.78f, Offset(cx, cy))
                scope.drawCircle(Color(0xFF283322), r * 0.78f, Offset(cx, cy), style = Stroke(1.5f * eScale))
                scope.drawCircle(Color(0xFF7B945E), r * 0.48f, Offset(cx, cy - r * 0.38f))
                // Aimed rifle barrel tracking player
                val tAngle = enemy.turretAngle
                val bLen = 19f * es
                scope.drawLine(Color(0xFF262A2C), Offset(cx, cy), Offset(cx + sin(tAngle) * bLen, cy - cos(tAngle) * bLen), (3.5f * es).coerceAtLeast(2.4f), StrokeCap.Round)
            }

            EnemyCategory.ROCKET_SOLDIER -> {
                // Anti-Air RPG Trooper with animated stride and shoulder rocket tube
                val r = 16.5f * es
                val stride = cos(enemy.strafePhase * 7f) * (r * 0.32f)
                scope.drawOval(Color(0x55221A12), Offset(cx - r * 0.85f, cy + r * 0.35f), Size(r * 1.7f, r * 0.75f))
                scope.drawLine(Color(0xFF3D342B), Offset(cx - r * 0.3f, cy), Offset(cx - r * 0.3f, cy + r * 0.65f + stride), (3.2f * es).coerceAtLeast(2.4f), StrokeCap.Round)
                scope.drawLine(Color(0xFF3D342B), Offset(cx + r * 0.3f, cy), Offset(cx + r * 0.3f, cy + r * 0.65f - stride), (3.2f * es).coerceAtLeast(2.4f), StrokeCap.Round)
                // Brown earth armor vest & terracotta helmet
                scope.drawCircle(Color(0xFF6B4C38), r * 0.82f, Offset(cx, cy))
                scope.drawCircle(Color(0xFF3D291C), r * 0.82f, Offset(cx, cy), style = Stroke(1.5f * eScale))
                scope.drawCircle(Color(0xFFD96B38), r * 0.48f, Offset(cx, cy - r * 0.38f))
                // Shoulder rocket launcher aiming toward player
                val tAngle = enemy.turretAngle
                val bLen = 23f * es
                val tipX = cx + sin(tAngle) * bLen
                val tipY = cy - cos(tAngle) * bLen
                scope.drawLine(Color(0xFF2B3033), Offset(cx, cy), Offset(tipX, tipY), (5f * es).coerceAtLeast(3f), StrokeCap.Square)
                scope.drawCircle(Color(0xFFE06D38), 3.2f * es, Offset(tipX, tipY))
            }

            EnemyCategory.WATCHTOWER_SNIPER -> {
                // Elevated timber & stone sniper watchtower with rotating sniper rifle
                val r = 20f * es
                scope.drawRect(Color(0xFF8E6D4B), Offset(cx - r, cy - r), Size(r * 2, r * 2))
                scope.drawRect(Color(0xFF5C432B), Offset(cx - r, cy - r), Size(r * 2, r * 2), style = Stroke(2f * eScale))
                scope.drawCircle(Color(0xFF4B6342), r * 0.44f, Offset(cx, cy))
                val tAngle = enemy.turretAngle
                val bLen = 26f * es
                scope.drawLine(Color(0xFF212529), Offset(cx, cy), Offset(cx + sin(tAngle) * bLen, cy - cos(tAngle) * bLen), (3f * es).coerceAtLeast(2.2f), StrokeCap.Round)
            }
        }

        // Heavy / Mini-Boss Command Halo, Evasive Maneuver & Hit Flash Feedback
        if (enemy.isMiniBoss) {
            val pulse = 1f + sin(enemy.strafePhase * 5f) * 0.08f
            scope.drawOval(
                Color(0x99FF1744),
                Offset(cx - 42f * airEs * pulse, cy - 26f * airEs * pulse),
                Size(84f * airEs * pulse, 52f * airEs * pulse),
                style = Stroke((2.8f * eScale).coerceAtLeast(1.6f))
            )
            scope.drawOval(
                Color(0xAAFFD600),
                Offset(cx - 36f * airEs, cy - 22f * airEs),
                Size(72f * airEs, 44f * airEs),
                style = Stroke((1.6f * eScale).coerceAtLeast(1.2f))
            )
        } else if (enemy.isHeavyUnit) {
            scope.drawOval(
                Color(0x77FF9100),
                Offset(cx - 34f * airEs, cy - 20f * airEs),
                Size(68f * airEs, 40f * airEs),
                style = Stroke((2.0f * eScale).coerceAtLeast(1.3f))
            )
        }
        if (enemy.dodgeTimer > 0f && !enemy.isGroundUnit) {
            scope.drawOval(
                Color(0x6600E5FF),
                Offset(cx - 26f * es * airEnhancement, cy - 14f * es * airEnhancement),
                Size(52f * es * airEnhancement, 28f * es * airEnhancement),
                style = Stroke((2.2f * eScale).coerceAtLeast(1.2f))
            )
        }
        if (enemy.hitFlashTimer > 0f) {
            scope.drawCircle(Color(0x88FFFFFF), 24f * es * airEnhancement, Offset(cx, cy), style = Stroke(3f * eScale))
        }

        // High-Contrast Threat Health Bar & Identity Indicator scaled proportionally with camera zoom
        val zoomFactor = camera.zoom.coerceIn(Camera3D.MIN_ZOOM, Camera3D.MAX_ZOOM)
        val barW = (54f * unitScale * (1f + (eScale * airEnhancement - 1f) * 0.14f)).coerceIn(24f, 260f)
        val barH = (6f * zoomFactor).coerceIn(3f, 10f)
        val barY = (cy - enemyHealthBarOffset(enemy.category) * unitScale * airEnhancement).coerceAtLeast(8f)
        val hpPct = (enemy.health / enemy.maxHealth).coerceIn(0f, 1f)

        if (hpPct < 0.5f) {
            scope.drawCircle(Color(0x66222222), 10f * es * airEnhancement, Offset(cx - 4f * eScale, cy - 12f * eScale))
        }

        if (enemy.isAlerted) {
            // Hostile alert diamond marker beside enemy health bar
            scope.drawCircle(Color(0xFFFF1744), (3.5f * zoomFactor).coerceIn(2f, 6f), Offset(cx - barW / 2 - 7f * zoomFactor, barY + barH / 2))
        }

        // Health Bar Background & Border
        scope.drawRect(Color(0xDD000000), Offset(cx - barW / 2 - 1f, barY - 1f), Size(barW + 2f, barH + 2f))
        scope.drawRect(Color(0x55FFFFFF), Offset(cx - barW / 2 - 1f, barY - 1f), Size(barW + 2f, barH + 2f), style = Stroke(1f))
        val barColor = if (hpPct > 0.45f) characterEmpire.primaryColor else Color(0xFFFF1744)
        scope.drawRect(barColor, Offset(cx - barW / 2, barY), Size(barW * hpPct, barH))
    }

    /**
     * Renders massive 3D Boss Entities at +50% enhanced scale with Subsystems, Weak Points, and Signature Attack Visuals
     */
    private fun drawBoss3D(scope: DrawScope, camera: Camera3D, boss: BossCombatEntity, width: Float, height: Float) {
        val currentPos = boss.pos + boss.chargeOffset
        val proj = camera.project(currentPos, width, height) ?: return
        val s = proj.scale
        val unitScale = s / 20f
        val bScale = bossDrawScale(boss)
        val unit = unitScale * bScale
        val cx = proj.screenPos.x
        val cy = proj.screenPos.y
        val characterEmpire = boss.visualEmpire

        fun projectBossPart(localOffset: Vector3D): Offset? {
            val unitProj = camera.project(currentPos + localOffset, width, height) ?: return null
            return Offset(
                x = cx + (unitProj.screenPos.x - cx) * bScale * 0.52f,
                y = cy + (unitProj.screenPos.y - cy) * bScale * 0.52f
            )
        }

        val endlessType = boss.endlessBossType
        if (endlessType != null) {
            drawEndlessBigBoss3D(scope, camera, boss, endlessType, currentPos, s, bScale, cx, cy, width, height)
        } else {
            val bossSprite = spriteAtlas?.getBossSprite(characterEmpire)
            if (bossSprite != null) {
                drawCartoonBossSprite(scope, boss, characterEmpire, bossSprite, bScale, unit, cx, cy, ::projectBossPart)
            } else {
                // Fallback vector silhouette if Renderer3D is constructed without Android Resources
                val fallbackR = 72f * unit
                scope.drawCircle(characterEmpire.primaryColor.copy(alpha = 0.88f), fallbackR, Offset(cx, cy))
                scope.drawCircle(Color(0xFF1E293B), fallbackR, Offset(cx, cy), style = Stroke((3.5f * bScale * 0.45f).coerceAtLeast(1.8f)))
            }

            // Live Empire-Specific Combat Telegraphs, Weak Points, Subsystems & Shields
            when (characterEmpire) {
                EmpireType.DRAGON -> {
                    boss.weakPoint?.let { wp ->
                        val wpPos = projectBossPart(wp.offset)
                        if (wpPos != null) {
                            val wpRadius = wp.radius * unit * 2.1f
                            val pulse = (sin(boss.animationPhase * 6f) * 0.5f + 0.5f)
                            scope.drawCircle(Color(0x88FFD600), wpRadius * (0.85f + pulse * 0.4f), wpPos)
                            scope.drawCircle(Color(0xFFFF1744), wpRadius * 1.25f, wpPos, style = Stroke((2.5f * bScale * 0.45f).coerceAtLeast(1.6f)))
                        }
                    }
                    if (boss.currentAttackMode == BossAttackMode.FIRE_BREATH) {
                        val mouth = Offset(cx, cy + 28f * unit)
                        val breathPath = tmpPath.apply {
                            reset()
                            moveTo(mouth.x, mouth.y)
                            lineTo(cx - 50f * unit, cy + 180f * unit)
                            lineTo(cx + 50f * unit, cy + 180f * unit)
                            close()
                        }
                        scope.drawPath(breathPath, Color(0xFFFF3D00).copy(alpha = 0.55f), style = Fill)
                        scope.drawPath(breathPath, Color(0xFFFFEA00).copy(alpha = 0.85f), style = Stroke((3f * bScale * 0.45f).coerceAtLeast(1.8f)))
                        scope.drawCircle(Color(0xFFFFD600), 15f * unit, mouth)
                    }
                }

                EmpireType.ALIEN -> {
                    val r = 60f * unit
                    for (i in 0 until 8) {
                        val angle = (boss.animationPhase * 2.2f) + (i * kotlin.math.PI.toFloat() * 2f / 8f)
                        val lx = cx + cos(angle) * (r * 0.92f)
                        val ly = cy + sin(angle) * (r * 0.62f)
                        scope.drawCircle(Color(0xAA00E5FF), 3.8f * unit, Offset(lx, ly))
                    }
                    for (sub in boss.subsystems) {
                        val subPos = projectBossPart(sub.offset)
                        if (subPos != null) {
                            val subR = 9.5f * unit
                            if (sub.isDestroyed) {
                                scope.drawCircle(Color(0xCC212121), subR, subPos)
                                scope.drawCircle(Color(0xFFFF1744), subR * 1.2f, subPos, style = Stroke((2f * bScale * 0.45f).coerceAtLeast(1.5f)))
                            } else {
                                scope.drawCircle(Color(0xBB00E5FF), subR, subPos)
                                scope.drawCircle(Color(0xFFE040FB), subR * 1.35f, subPos, style = Stroke((2.5f * bScale * 0.45f).coerceAtLeast(1.6f)))
                            }
                        }
                    }
                    if (boss.shield > 0f) {
                        val shieldAlpha = (boss.shield / boss.maxShield).coerceIn(0.2f, 0.65f)
                        scope.drawOval(
                            Color(0xFF00E5FF).copy(alpha = shieldAlpha),
                            Offset(cx - r * 1.18f, cy - r * 0.82f),
                            Size(r * 2.36f, r * 1.64f),
                            style = Stroke((3.5f * bScale * 0.45f).coerceAtLeast(1.8f))
                        )
                    }
                }

                EmpireType.ORC -> {
                    boss.weakPoint?.let { wp ->
                        val wpPos = projectBossPart(wp.offset)
                        if (wpPos != null) {
                            val wpR = wp.radius * unit * 2.0f
                            val pulse = sin(boss.animationPhase * 6f) * 0.5f + 0.5f
                            scope.drawCircle(Color(0x99FF3D00), wpR * (0.85f + pulse * 0.3f), wpPos)
                            scope.drawCircle(Color(0xFFFFD600), wpR * 0.48f, wpPos)
                            scope.drawCircle(Color.White, wpR * 1.25f, wpPos, style = Stroke((2.5f * bScale * 0.45f).coerceAtLeast(1.6f)))
                        }
                    }
                }

                EmpireType.HUMAN -> {
                    for (sub in boss.subsystems) {
                        val subPos = projectBossPart(sub.offset)
                        if (subPos != null) {
                            val subR = 8f * unit
                            if (sub.isDestroyed) {
                                scope.drawCircle(Color(0xCC263238), subR, subPos)
                                scope.drawCircle(Color(0xFFFF1744), subR * 1.2f, subPos, style = Stroke((2f * bScale * 0.45f).coerceAtLeast(1.5f)))
                            } else {
                                scope.drawCircle(Color(0xCCF59E0B), subR, subPos)
                                scope.drawCircle(Color(0xFF38BDF8), subR * 1.3f, subPos, style = Stroke((2.5f * bScale * 0.45f).coerceAtLeast(1.6f)))
                            }
                        }
                    }
                    if (boss.shield > 0f) {
                        val w = 88f * unit
                        val h = 92f * unit
                        scope.drawRoundRect(
                            Color(0xFF38BDF8).copy(alpha = 0.45f),
                            Offset(cx - w * 0.62f, cy - h * 0.58f),
                            Size(w * 1.24f, h * 1.16f),
                            androidx.compose.ui.geometry.CornerRadius(14f * bScale * 0.45f),
                            style = Stroke((3f * bScale * 0.45f).coerceAtLeast(1.8f))
                        )
                    }
                }
            }
        }

        // Boss Laser & Bomb Preparation / Release Attack Visuals
        drawBossAttackEffects3D(scope, camera, boss, currentPos, unit, cx, cy, width, height)

        // Boss Evasive Boost & Hit Flash Visual Feedback
        if (boss.isEvading) {
            scope.drawOval(
                Color(0x6600E5FF),
                Offset(cx - 72f * unit, cy - 32f * unit),
                Size(144f * unit, 64f * unit),
                style = Stroke((3.5f * bScale * 0.45f).coerceAtLeast(1.8f))
            )
        }
        if (boss.hitFlashTimer > 0f) {
            scope.drawCircle(
                Color(0x77FFFFFF),
                58f * unit,
                Offset(cx, cy),
                style = Stroke((4f * bScale * 0.45f).coerceAtLeast(2.0f))
            )
        }

        // World-Space Big Boss Health & Shield Bar scaled proportionally with camera zoom
        val bossZoom = camera.zoom.coerceIn(Camera3D.MIN_ZOOM, Camera3D.MAX_ZOOM)
        val barW = (84f * unitScale * (1f + (bScale - 1f) * 0.14f)).coerceIn(52f, 400f)
        val barH = (7f * bossZoom).coerceIn(4f, 12f)
        val barY = (cy - bossHealthBarOffset(boss) * unitScale * BOSS_SIZE_ENHANCEMENT).coerceAtLeast(10f)
        val hpPct = (boss.health / boss.maxHealth.coerceAtLeast(1f)).coerceIn(0f, 1f)
        val barColor = if (hpPct > 0.35f) characterEmpire.primaryColor else Color(0xFFFF1744)

        scope.drawRect(Color(0xDD000000), Offset(cx - barW / 2 - 1.5f, barY - 1.5f), Size(barW + 3f, barH + 3f))
        scope.drawRect(Color(0x88FFFFFF), Offset(cx - barW / 2 - 1.5f, barY - 1.5f), Size(barW + 3f, barH + 3f), style = Stroke(1.2f))
        scope.drawRect(barColor, Offset(cx - barW / 2, barY), Size(barW * hpPct, barH))

        if (boss.maxShield > 0f && boss.shield > 0f) {
            val shieldPct = (boss.shield / boss.maxShield).coerceIn(0f, 1f)
            val shieldY = barY + barH + 3f * bossZoom
            val shieldH = (4f * bossZoom).coerceIn(2.5f, 7f)
            scope.drawRect(Color(0xCC000000), Offset(cx - barW / 2 - 1f, shieldY - 1f), Size(barW + 2f, shieldH + 2f))
            scope.drawRect(Color(0xFF00E5FF), Offset(cx - barW / 2, shieldY), Size(barW * shieldPct, shieldH))
        }
    }

    private fun drawCartoonEnemyHelicopterSprite(
        scope: DrawScope,
        enemy: EnemyTarget,
        sprite: ImageBitmap,
        cx: Float,
        cy: Float,
        es: Float
    ) {
        val aspect = sprite.width.toFloat() / sprite.height.toFloat().coerceAtLeast(1f)
        val dstH = 66f * es
        val dstW = dstH * aspect
        val hoverBobY = sin(enemy.strafePhase * 2.4f) * 2.4f * es
        val tiltDeg = (enemy.velocity.x * 0.55f + sin(enemy.strafePhase * 1.4f) * 4.5f).coerceIn(-12f, 12f)
        val squash = sin(enemy.strafePhase * 3.2f) * 0.022f
        val filter = if (enemy.hitFlashTimer > 0f) hitFlashColorFilter else null

        scope.withTransform({
            translate(left = 0f, top = hoverBobY)
            rotate(degrees = tiltDeg, pivot = Offset(cx, cy))
            scale(scaleX = 1f + squash, scaleY = 1f - squash, pivot = Offset(cx, cy))
        }) {
            scope.drawImage(
                image = sprite,
                dstOffset = IntOffset(
                    x = (cx - dstW / 2f).roundToInt(),
                    y = (cy - dstH / 2f).roundToInt()
                ),
                dstSize = IntSize(
                    width = dstW.roundToInt().coerceAtLeast(1),
                    height = dstH.roundToInt().coerceAtLeast(1)
                ),
                colorFilter = filter,
                filterQuality = FilterQuality.Medium
            )

            // Smooth animated spinning rotor motion blur & blade highlight sweep
            val hubY = cy - dstH * 0.14f
            val rR = dstW * 0.48f
            val rAngle = enemy.rotorAngle
            val rotorColor = if (enemy.visualEmpire == EmpireType.ALIEN) Color(0x5500E5FF) else Color(0x44FFFFFF)
            val bladeHighlight = if (enemy.visualEmpire == EmpireType.ALIEN) Color(0x99E040FB) else Color(0x77F8FAFC)
            scope.drawOval(
                color = rotorColor,
                topLeft = Offset(cx - rR, hubY - rR * 0.55f),
                size = Size(rR * 2f, rR * 1.1f),
                style = Stroke((2.2f * es).coerceAtLeast(1.2f))
            )
            scope.drawLine(
                color = bladeHighlight,
                start = Offset(cx + cos(rAngle) * rR, hubY + sin(rAngle) * rR * 0.55f),
                end = Offset(cx - cos(rAngle) * rR, hubY - sin(rAngle) * rR * 0.55f),
                strokeWidth = (3.0f * es).coerceAtLeast(1.4f),
                cap = StrokeCap.Round
            )
            scope.drawLine(
                color = bladeHighlight.copy(alpha = 0.55f),
                start = Offset(cx - sin(rAngle) * rR * 0.85f, hubY + cos(rAngle) * rR * 0.48f),
                end = Offset(cx + sin(rAngle) * rR * 0.85f, hubY - cos(rAngle) * rR * 0.48f),
                strokeWidth = (2.2f * es).coerceAtLeast(1.2f),
                cap = StrokeCap.Round
            )
        }
    }

    private fun drawCartoonEnemyJetSprite(
        scope: DrawScope,
        enemy: EnemyTarget,
        sprite: ImageBitmap,
        cx: Float,
        cy: Float,
        es: Float
    ) {
        val aspect = sprite.width.toFloat() / sprite.height.toFloat().coerceAtLeast(1f)
        val dstH = 66f * es
        val dstW = dstH * aspect
        val hoverBobY = sin(enemy.strafePhase * 3.0f) * 2.0f * es
        val tiltDeg = (enemy.velocity.x * 0.85f + sin(enemy.strafePhase * 1.8f) * 5.5f).coerceIn(-16f, 16f)
        val pulse = 1f + sin(enemy.strafePhase * 4.5f) * 0.02f
        val filter = if (enemy.hitFlashTimer > 0f) hitFlashColorFilter else null
        val flameScale = 0.82f + 0.25f * sin(enemy.strafePhase * 14f)
        val flameColor = when (enemy.visualEmpire) {
            EmpireType.DRAGON, EmpireType.ORC -> Color(0xCCFF9100)
            EmpireType.ALIEN, EmpireType.HUMAN -> Color(0xCC00E5FF)
        }

        scope.withTransform({
            translate(left = 0f, top = hoverBobY)
            rotate(degrees = tiltDeg, pivot = Offset(cx, cy))
            scale(scaleX = pulse, scaleY = pulse, pivot = Offset(cx, cy))
        }) {
            // Animated twin cartoon thruster glow behind tail
            val aftY = cy - dstH * 0.44f
            val aftSpread = dstW * 0.14f
            scope.drawCircle(flameColor, 5.5f * es * flameScale, Offset(cx - aftSpread, aftY))
            scope.drawCircle(flameColor, 5.5f * es * flameScale, Offset(cx + aftSpread, aftY))
            scope.drawCircle(Color.White.copy(alpha = 0.85f), 2.5f * es * flameScale, Offset(cx - aftSpread, aftY))
            scope.drawCircle(Color.White.copy(alpha = 0.85f), 2.5f * es * flameScale, Offset(cx + aftSpread, aftY))

            scope.drawImage(
                image = sprite,
                dstOffset = IntOffset(
                    x = (cx - dstW / 2f).roundToInt(),
                    y = (cy - dstH / 2f).roundToInt()
                ),
                dstSize = IntSize(
                    width = dstW.roundToInt().coerceAtLeast(1),
                    height = dstH.roundToInt().coerceAtLeast(1)
                ),
                colorFilter = filter,
                filterQuality = FilterQuality.Medium
            )
        }
    }

    private fun drawCartoonBossSprite(
        scope: DrawScope,
        boss: BossCombatEntity,
        empire: EmpireType,
        sprite: ImageBitmap,
        bScale: Float,
        unit: Float,
        cx: Float,
        cy: Float,
        @Suppress("UNUSED_PARAMETER") projectBossPart: (Vector3D) -> Offset?
    ) {
        val aspect = sprite.width.toFloat() / sprite.height.toFloat().coerceAtLeast(1f)
        val finalScaleMult = 1.0f
        val dstH: Float
        val dstW: Float
        if (aspect > 1.2f) {
            dstW = 146f * unit * finalScaleMult
            dstH = dstW / aspect
        } else {
            dstH = 110f * unit * finalScaleMult
            dstW = dstH * aspect
        }

        val hoverBobY = sin(boss.animationPhase * 2.2f) * 3.8f * unit
        val bankDeg = (sin(boss.animationPhase * 1.4f) * 3.5f + boss.chargeOffset.x * 0.55f).coerceIn(-12f, 12f)
        val flapPulse = if (empire == EmpireType.DRAGON) {
            sin(boss.animationPhase * 4.5f) * 0.045f
        } else {
            sin(boss.animationPhase * 2.6f) * 0.022f
        }
        val filter = if (boss.hitFlashTimer > 0f) hitFlashColorFilter else null

        scope.withTransform({
            translate(left = 0f, top = hoverBobY)
            rotate(degrees = bankDeg, pivot = Offset(cx, cy))
            scale(scaleX = 1f + flapPulse, scaleY = 1f - flapPulse * 0.6f, pivot = Offset(cx, cy))
        }) {
            scope.drawImage(
                image = sprite,
                dstOffset = IntOffset(
                    x = (cx - dstW / 2f).roundToInt(),
                    y = (cy - dstH / 2f).roundToInt()
                ),
                dstSize = IntSize(
                    width = dstW.roundToInt().coerceAtLeast(1),
                    height = dstH.roundToInt().coerceAtLeast(1)
                ),
                colorFilter = filter,
                filterQuality = FilterQuality.Medium
            )

            // Smooth spinning twin ducted rotors on Project Titan (Human Boss)
            if (empire == EmpireType.HUMAN) {
                val rotorR = dstW * 0.16f
                val rotorY = cy - dstH * 0.18f
                val rotorOffX = dstW * 0.30f
                val frontAngle = boss.animationPhase * 10f
                val rearAngle = -boss.animationPhase * 10f
                for (b in 0..2) {
                    val aL = frontAngle + b * (kotlin.math.PI.toFloat() * 2f / 3f)
                    val aR = rearAngle + b * (kotlin.math.PI.toFloat() * 2f / 3f)
                    scope.drawLine(
                        Color(0xBBF8FAFC),
                        Offset(cx - rotorOffX, rotorY),
                        Offset(cx - rotorOffX + cos(aL) * rotorR, rotorY + sin(aL) * rotorR * 0.8f),
                        (2.8f * bScale * 0.45f).coerceAtLeast(1.5f),
                        StrokeCap.Round
                    )
                    scope.drawLine(
                        Color(0xBBF8FAFC),
                        Offset(cx + rotorOffX, rotorY),
                        Offset(cx + rotorOffX + cos(aR) * rotorR, rotorY + sin(aR) * rotorR * 0.8f),
                        (2.8f * bScale * 0.45f).coerceAtLeast(1.5f),
                        StrokeCap.Round
                    )
                }
            }
        }
    }

    private fun drawEndlessBigBoss3D(
        scope: DrawScope,
        camera: Camera3D,
        boss: BossCombatEntity,
        bossType: EndlessBossType,
        currentPos: Vector3D,
        s: Float,
        bScale: Float,
        cx: Float,
        cy: Float,
        width: Float,
        height: Float
    ) {
        val unit = (s / 20f) * bScale
        val tierAccent = if (boss.bossTier > 1) Color(0xFFFFD600) else bossType.accentColor
        fun projectEndlessPart(localOffset: Vector3D): Offset? {
            val unitProj = camera.project(currentPos + localOffset, width, height) ?: return null
            return Offset(
                x = cx + (unitProj.screenPos.x - cx) * bScale * 0.52f,
                y = cy + (unitProj.screenPos.y - cy) * bScale * 0.52f
            )
        }

        val strokeUnit = (bScale * 0.45f).coerceAtLeast(1.5f)
        val sprite = spriteAtlas?.getEndlessBossSprite(bossType, boss.visualEmpire)
        if (sprite != null) {
            drawCartoonBossSprite(
                scope = scope,
                boss = boss,
                empire = EnemySpriteAtlas.empireForEndlessBoss(bossType),
                sprite = sprite,
                bScale = bScale,
                unit = unit,
                cx = cx,
                cy = cy,
                projectBossPart = ::projectEndlessPart
            )
        } else {
            val fallbackR = 70f * unit
            scope.drawCircle(tierAccent.copy(alpha = 0.85f), fallbackR, Offset(cx, cy))
            scope.drawCircle(Color(0xFF1E293B), fallbackR, Offset(cx, cy), style = Stroke(strokeUnit * 1.3f))
        }

        // Subsystems
        for (sub in boss.subsystems) {
            val subPos = projectEndlessPart(sub.offset)
            if (subPos != null) {
                val sx = subPos.x
                val sy = subPos.y
                val subR = 9f * unit
                if (sub.isDestroyed) {
                    scope.drawCircle(Color(0xFF212121), subR, Offset(sx, sy))
                    scope.drawCircle(Color(0xFFFF1744), subR * 1.2f, Offset(sx, sy), style = Stroke(strokeUnit))
                } else {
                    scope.drawCircle(tierAccent, subR, Offset(sx, sy))
                    scope.drawCircle(Color.White, subR * 1.3f, Offset(sx, sy), style = Stroke(strokeUnit))
                }
            }
        }

        // Weak Point Pulse
        boss.weakPoint?.let { wp ->
            if (wp.isExposed) {
                val wpPos = projectEndlessPart(wp.offset)
                if (wpPos != null) {
                    val wpx = wpPos.x
                    val wpy = wpPos.y
                    val wpR = wp.radius * unit * 2.2f
                    val pulse = sin(boss.animationPhase * 6f) * 0.5f + 0.5f
                    scope.drawCircle(Color(0xFFFFD600), wpR * (0.85f + pulse * 0.35f), Offset(wpx, wpy))
                    scope.drawCircle(Color.White, wpR * 0.4f, Offset(wpx, wpy))
                }
            }
        }

        // Active Energy Shield Ring
        if (boss.shield > 0f) {
            val shieldAlpha = (boss.shield / boss.maxShield).coerceIn(0.2f, 0.65f)
            scope.drawOval(
                tierAccent.copy(alpha = shieldAlpha),
                Offset(cx - 72f * unit, cy - 48f * unit),
                Size(144f * unit, 96f * unit),
                style = Stroke(strokeUnit * 1.2f)
            )
        }
    }

    private fun drawRocket3D(scope: DrawScope, camera: Camera3D, rocket: RocketCluster, width: Float, height: Float) {
        val proj = camera.project(rocket.pos, width, height) ?: return
        val s = proj.scale
        val unitScale = s / 20f
        val cx = proj.screenPos.x
        val cy = proj.screenPos.y

        val bodyColor: Color
        val glowColor: Color
        val coreColor: Color
        val thrusterColor: Color
        when {
            rocket.isBossAttack -> {
                bodyColor = Color(0xFFD500F9)
                glowColor = Color(0x66AA00FF)
                coreColor = Color(0xFFF3E5F5)
                thrusterColor = Color(0xFFE040FB)
            }
            rocket.isEnemy -> {
                bodyColor = Color(0xFFFF1744)
                glowColor = Color(0x55FF1744)
                coreColor = Color(0xFFFFCDD2)
                thrusterColor = Color(0xFFFF5252)
            }
            else -> {
                bodyColor = Color(0xFFFFD600)
                glowColor = Color(0x55FFD600)
                coreColor = Color(0xFFFFF59D)
                thrusterColor = Color(0xFFFFAB00)
            }
        }

        // Exhaust trail scaled with projected scale
        for (i in 0 until rocket.smokeTrail.size - 1) {
            val p1 = camera.project(rocket.smokeTrail[i], width, height)
            val p2 = camera.project(rocket.smokeTrail[i + 1], width, height)
            if (p1 != null && p2 != null) {
                val alpha = (i.toFloat() / rocket.smokeTrail.size.coerceAtLeast(1)) * 0.65f + 0.15f
                val trailStroke = (3.6f * (p1.scale / 20f)).coerceIn(1.5f, 8.0f)
                scope.drawLine(bodyColor.copy(alpha = alpha), p1.screenPos, p2.screenPos, trailStroke, StrokeCap.Round)
            }
        }

        // Align rocket orientation dynamically along homing flight velocity
        val velDir = rocket.velocity.normalized()
        val aheadProj = camera.project(
            Vector3D(rocket.pos.x + velDir.x * 2f, rocket.pos.y + velDir.y * 2f, rocket.pos.z + velDir.z * 2f),
            width,
            height
        )
        val angleDeg = if (aheadProj != null) {
            val dx = aheadProj.screenPos.x - cx
            val dy = aheadProj.screenPos.y - cy
            (Math.toDegrees(kotlin.math.atan2(dy.toDouble(), dx.toDouble())).toFloat() + 90f)
        } else {
            if (rocket.isEnemy) 180f else 0f
        }

        val rw = 4.2f * unitScale
        val rh = 11.5f * unitScale
        scope.withTransform({
            rotate(degrees = angleDeg, pivot = Offset(cx, cy))
        }) {
            scope.drawCircle(glowColor, rw * 2.1f, Offset(cx, cy))
            scope.drawRoundRect(bodyColor, Offset(cx - rw / 2, cy - rh / 2), Size(rw, rh), androidx.compose.ui.geometry.CornerRadius(2f * unitScale))
            scope.drawRoundRect(coreColor, Offset(cx - rw * 0.25f, cy - rh * 0.42f), Size(rw * 0.5f, rh * 0.72f), androidx.compose.ui.geometry.CornerRadius(1f * unitScale))
            scope.drawCircle(thrusterColor, rw * 1.15f, Offset(cx, cy + rh * 0.45f))
        }
    }

    private fun drawBossAttackEffects3D(
        scope: DrawScope,
        camera: Camera3D,
        boss: BossCombatEntity,
        currentPos: Vector3D,
        unit: Float,
        cx: Float,
        cy: Float,
        width: Float,
        height: Float
    ) {
        when (boss.currentAttackMode) {
            BossAttackMode.LASER_BEAM -> {
                val originProj = camera.project(Vector3D(boss.laserTargetX, currentPos.y - 2.0f, currentPos.z), width, height)
                val endProj = camera.project(Vector3D(boss.laserTargetX, currentPos.y - 95.0f, 9.5f), width, height)
                if (originProj != null && endProj != null) {
                    val startOff = originProj.screenPos
                    val endOff = endProj.screenPos
                    if (boss.attackPhase == BossAttackPhase.PREPARING) {
                        val chargePulse = (sin(boss.animationPhase * 9f) * 0.5f + 0.5f)
                        scope.drawLine(
                            color = Color(0x66FF1744),
                            start = startOff,
                            end = endOff,
                            strokeWidth = (11f * unit * (0.6f + chargePulse * 0.4f)).coerceIn(3f, 18f),
                            cap = StrokeCap.Round
                        )
                        scope.drawLine(
                            color = Color(0xBBFFD600),
                            start = startOff,
                            end = endOff,
                            strokeWidth = (2.8f * unit).coerceIn(1.5f, 5.5f),
                            cap = StrokeCap.Round
                        )
                        // Player-lane laser target reticle telegraph so player can dodge laterally
                        val lockR = (14f * unit * (0.75f + chargePulse * 0.35f)).coerceIn(10f, 28f)
                        scope.drawCircle(Color(0x99FF1744), lockR, endOff, style = Stroke(2.6f))
                        scope.drawCircle(boss.visualEmpire.primaryColor.copy(alpha = 0.78f), (16f * unit * (0.7f + chargePulse * 0.4f)).coerceIn(8f, 34f), startOff)
                        scope.drawCircle(Color.White.copy(alpha = 0.9f), (6f * unit).coerceIn(3f, 14f), startOff)
                    } else if (boss.attackPhase == BossAttackPhase.RELEASING) {
                        scope.drawLine(
                            color = boss.visualEmpire.primaryColor.copy(alpha = 0.48f),
                            start = startOff,
                            end = endOff,
                            strokeWidth = (30f * unit).coerceIn(14f, 46f),
                            cap = StrokeCap.Round
                        )
                        scope.drawLine(
                            color = Color(0xFFFF1744).copy(alpha = 0.90f),
                            start = startOff,
                            end = endOff,
                            strokeWidth = (15f * unit).coerceIn(6f, 26f),
                            cap = StrokeCap.Round
                        )
                        scope.drawLine(
                            color = Color.White,
                            start = startOff,
                            end = endOff,
                            strokeWidth = (6.0f * unit).coerceIn(2.5f, 11f),
                            cap = StrokeCap.Round
                        )
                        scope.drawCircle(Color.White, (13f * unit).coerceIn(5f, 24f), startOff)
                    }
                }
            }
            BossAttackMode.FIRE_BREATH, BossAttackMode.FIREBALL_SALVO -> {
                val fireAccent = when (boss.visualEmpire) {
                    EmpireType.ALIEN -> Color(0xFF00E5FF)
                    EmpireType.HUMAN -> Color(0xFFFFAB00)
                    EmpireType.ORC -> Color(0xFFFF5722)
                    EmpireType.DRAGON -> Color(0xFFFF3D00)
                }
                val mouth = Offset(cx, cy + 28f * unit)
                val pulse = (sin(boss.animationPhase * 11f) * 0.5f + 0.5f)
                if (boss.currentAttackMode == BossAttackMode.FIRE_BREATH && boss.visualEmpire != EmpireType.DRAGON) {
                    val reachProj = camera.project(Vector3D(currentPos.x, currentPos.y - 72.0f, 9.5f), width, height)
                    val endY = reachProj?.screenPos?.y ?: (cy + 185f * unit)
                    val breathPath = tmpPath.apply {
                        reset()
                        moveTo(mouth.x, mouth.y)
                        lineTo(cx - 52f * unit, endY)
                        lineTo(cx + 52f * unit, endY)
                        close()
                    }
                    scope.drawPath(breathPath, fireAccent.copy(alpha = 0.36f + pulse * 0.16f), style = Fill)
                    scope.drawPath(breathPath, Color(0xFFFFEA00).copy(alpha = 0.72f), style = Stroke(2.4f))
                }
                scope.drawCircle(fireAccent.copy(alpha = 0.65f + pulse * 0.25f), (15f * unit).coerceIn(6f, 30f), mouth)
                scope.drawCircle(Color(0xFFFFF59D), (7f * unit).coerceIn(3f, 15f), mouth)
            }
            BossAttackMode.BOMB_SALVO -> {
                if (boss.attackPhase == BossAttackPhase.PREPARING) {
                    val pulse = (sin(boss.animationPhase * 10f) * 0.5f + 0.5f)
                    val bayRadius = (9f * unit * (0.7f + pulse * 0.4f)).coerceIn(4f, 18f)
                    val leftBay = Offset(cx - 26f * unit, cy + 12f * unit)
                    val rightBay = Offset(cx + 26f * unit, cy + 12f * unit)
                    scope.drawCircle(Color(0xAAFF9100), bayRadius, leftBay)
                    scope.drawCircle(Color(0xAAFF9100), bayRadius, rightBay)
                    scope.drawCircle(Color(0xFFFFEA00), bayRadius * 0.45f, leftBay)
                    scope.drawCircle(Color(0xFFFFEA00), bayRadius * 0.45f, rightBay)
                }
            }
            else -> Unit
        }
    }

    private fun drawBossBomb3D(
        scope: DrawScope,
        camera: Camera3D,
        bomb: BossBomb,
        width: Float,
        height: Float
    ) {
        val targetProj = camera.project(bomb.targetPos, width, height)
        if (targetProj != null) {
            val tUnit = (targetProj.scale / 20f)
            val progress = (1f - (bomb.fuseTimer / bomb.maxFuseTimer.coerceAtLeast(0.1f))).coerceIn(0f, 1f)
            val rx = if (bomb.isBossBomb) {
                (bomb.blastRadius * tUnit * 6.5f).coerceIn(12f, 76f)
            } else {
                (bomb.blastRadius * tUnit * 4.8f).coerceIn(7f, 44f)
            }
            val ry = rx * 0.55f
            val zoneFill = if (bomb.isBossBomb) Color(0x36D500F9) else Color(0x28FF1744)
            val zoneStroke = if (bomb.isBossBomb) Color(0xDDE040FB) else Color(0xCCFF6D00)
            val zoneInner = if (bomb.isBossBomb) Color(0x66FF1744) else Color(0x55FF9100)
            scope.drawOval(
                color = zoneFill,
                topLeft = Offset(targetProj.screenPos.x - rx, targetProj.screenPos.y - ry),
                size = Size(rx * 2f, ry * 2f)
            )
            scope.drawOval(
                color = zoneStroke,
                topLeft = Offset(targetProj.screenPos.x - rx, targetProj.screenPos.y - ry),
                size = Size(rx * 2f, ry * 2f),
                style = Stroke(((if (bomb.isBossBomb) 2.5f else 1.7f) * tUnit).coerceIn(1.2f, 4.2f))
            )
            val innerRx = rx * progress.coerceAtLeast(0.15f)
            val innerRy = ry * progress.coerceAtLeast(0.15f)
            scope.drawOval(
                color = zoneInner,
                topLeft = Offset(targetProj.screenPos.x - innerRx, targetProj.screenPos.y - innerRy),
                size = Size(innerRx * 2f, innerRy * 2f)
            )
        }

        val trailColor = if (bomb.isBossBomb) Color(0xFFD500F9) else Color(0xFFFF3D00)
        for (i in 0 until bomb.smokeTrail.size - 1) {
            val p1 = camera.project(bomb.smokeTrail[i], width, height)
            val p2 = camera.project(bomb.smokeTrail[i + 1], width, height)
            if (p1 != null && p2 != null) {
                val alpha = (i.toFloat() / bomb.smokeTrail.size.coerceAtLeast(1)) * 0.65f + 0.14f
                val baseStroke = if (bomb.isBossBomb) 4.4f else 2.8f
                val trailStroke = (baseStroke * (p1.scale / 20f)).coerceIn(1.4f, 9.0f)
                scope.drawLine(trailColor.copy(alpha = alpha), p1.screenPos, p2.screenPos, trailStroke, StrokeCap.Round)
            }
        }

        val bombProj = camera.project(bomb.pos, width, height) ?: return
        val unitScale = bombProj.scale / 20f
        val bx = bombProj.screenPos.x
        val by = bombProj.screenPos.y
        if (bomb.isBossBomb) {
            // Heavy armored Big Boss Homing Bomb: larger violet/empire shock aura + pulsing core
            val r = (9.6f * unitScale).coerceIn(6f, 22f)
            scope.drawCircle(Color(0x66D500F9), r * 1.9f, Offset(bx, by))
            scope.drawCircle(bomb.empire.primaryColor.copy(alpha = 0.72f), r * 1.42f, Offset(bx, by))
            scope.drawCircle(Color(0xFF181826), r, Offset(bx, by))
            scope.drawCircle(Color(0xFFE040FB), r * 1.08f, Offset(bx, by), style = Stroke((2.2f * unitScale).coerceIn(1.4f, 4f)))
            scope.drawCircle(Color(0xFFFF6D00), r * 0.58f, Offset(bx, by))
            scope.drawCircle(Color(0xFFFFF59D), r * 0.28f, Offset(bx, by))
        } else {
            // Compact Regular Enemy Homing Bomb: smaller crimson/amber seeker shell
            val r = (5.4f * unitScale).coerceIn(3.5f, 13f)
            scope.drawCircle(Color(0x55FF1744), r * 1.65f, Offset(bx, by))
            scope.drawCircle(Color(0xFF2B1D1D), r, Offset(bx, by))
            scope.drawCircle(Color(0xFFFF5252), r * 1.04f, Offset(bx, by), style = Stroke((1.5f * unitScale).coerceIn(1.0f, 3f)))
            scope.drawCircle(Color(0xFFFF9100), r * 0.55f, Offset(bx, by))
            scope.drawCircle(Color(0xFFFFEA00), r * 0.24f, Offset(bx, by))
        }
    }

    private fun drawMissile3D(scope: DrawScope, camera: Camera3D, missile: GuidedMissile, width: Float, height: Float) {
        val proj = camera.project(missile.pos, width, height) ?: return
        val s = proj.scale
        val unitScale = s / 20f
        val cx = proj.screenPos.x
        val cy = proj.screenPos.y

        val isBossProjectile = missile.isBossAttack
        val bodyColor: Color
        val glowColor: Color
        val coreColor: Color
        when {
            isBossProjectile -> {
                // Big Boss energy attacks: Violet / purple
                bodyColor = Color(0xFFD500F9)
                glowColor = Color(0x66AA00FF)
                coreColor = Color(0xFFF3E5F5)
            }
            missile.isEnemy -> {
                // Regular enemy missile: Bright red
                bodyColor = Color(0xFFFF1744)
                glowColor = Color(0x55FF1744)
                coreColor = Color(0xFFFFCDD2)
            }
            else -> {
                // Heavy weapon projectile (Player Missile): Golden yellow
                bodyColor = Color(0xFFFFD600)
                glowColor = Color(0x55FFD600)
                coreColor = Color(0xFFFFFDE7)
            }
        }

        for (i in 0 until missile.smokeTrail.size - 1) {
            val p1 = camera.project(missile.smokeTrail[i], width, height)
            val p2 = camera.project(missile.smokeTrail[i + 1], width, height)
            if (p1 != null && p2 != null) {
                val alpha = (i.toFloat() / missile.smokeTrail.size.coerceAtLeast(1)) * 0.72f
                scope.drawLine(bodyColor.copy(alpha = alpha), p1.screenPos, p2.screenPos, (p1.scale * 0.22f).coerceIn(1.8f, 8.5f), StrokeCap.Round)
            }
        }

        val mw = 5.0f * unitScale
        val mh = 15f * unitScale
        scope.drawCircle(glowColor, mw * 2.2f, Offset(cx, cy))
        scope.drawRoundRect(bodyColor, Offset(cx - mw / 2, cy - mh / 2), Size(mw, mh), androidx.compose.ui.geometry.CornerRadius(2.5f * unitScale))
        scope.drawCircle(coreColor, mw * 0.75f, Offset(cx, cy))
    }

    private fun drawBullet3D(scope: DrawScope, camera: Camera3D, bullet: TracerBullet, width: Float, height: Float) {
        val proj = camera.project(bullet.pos, width, height) ?: return
        val s = proj.scale
        val unitScale = s / 20f
        val cx = proj.screenPos.x
        val cy = proj.screenPos.y

        val tracerLen = if (bullet.isPlayerPlasma) 24f * unitScale else 17f * unitScale
        val mainColor: Color
        val glowColor: Color
        val coreColor: Color
        val baseThickness: Float
        when {
            bullet.isPlayer -> {
                // Player bullets: Electric cyan with subtle outer glow
                mainColor = Color(0xFF00E5FF)
                glowColor = Color(0x5500E5FF)
                coreColor = Color(0xFFE0F7FA)
                baseThickness = if (bullet.isPlayerPlasma) 6.5f else 4.2f
            }
            bullet.isBossAttack -> {
                // Big Boss energy attacks: Violet / purple with outer glow
                mainColor = Color(0xFFD500F9)
                glowColor = Color(0x55AA00FF)
                coreColor = Color(0xFFF3E5F5)
                baseThickness = if (bullet.isTankShell || bullet.isFlakBurst) 6.4f else 5.0f
            }
            bullet.isTankShell -> {
                // Heavy weapon projectile: Golden yellow
                mainColor = Color(0xFFFFD600)
                glowColor = Color(0x55FFD600)
                coreColor = Color(0xFFFFFDE7)
                baseThickness = 6.0f
            }
            else -> {
                // Enemy bullets: Bright red with subtle outer glow
                mainColor = Color(0xFFFF1744)
                glowColor = Color(0x55FF1744)
                coreColor = Color(0xFFFFCDD2)
                baseThickness = if (bullet.isFlakBurst) 5.2f else 4.2f
            }
        }
        val thickness = (baseThickness * unitScale.coerceIn(0.45f, 2.2f)).coerceAtLeast(1.8f)

        val start = Offset(cx, cy - tracerLen * 0.5f)
        val end = Offset(cx, cy + tracerLen * 0.5f)
        scope.drawLine(glowColor, start, end, thickness * 2.2f, StrokeCap.Round)
        scope.drawLine(mainColor, start, end, thickness, StrokeCap.Round)
        scope.drawLine(coreColor, Offset(cx, cy - tracerLen * 0.28f), Offset(cx, cy + tracerLen * 0.28f), (thickness * 0.48f).coerceAtLeast(1.4f), StrokeCap.Round)
    }

    internal data class SafeParticleDrawParams(
        val alpha: Float,
        val radius: Float
    )

    internal object ParticleRenderMath {
        fun computeDrawParams(
            life: Float,
            maxLife: Float,
            baseRadius: Float,
            projectedScale: Float
        ): SafeParticleDrawParams? {
            if (!life.isFinite() || !maxLife.isFinite() || !baseRadius.isFinite() || !projectedScale.isFinite()) {
                return null
            }
            if (maxLife <= 0f || life <= 0f || baseRadius <= 0f || projectedScale <= 0f) {
                return null
            }
            val lifePct = (life / maxLife).coerceIn(0f, 1f)
            if (lifePct <= 0f) return null
            val rawRadius = baseRadius * (projectedScale / 20f) * (0.4f + lifePct * 0.6f)
            if (!rawRadius.isFinite()) return null
            return SafeParticleDrawParams(
                alpha = lifePct,
                radius = rawRadius.coerceAtLeast(1f)
            )
        }
    }

    private fun drawParticle(scope: DrawScope, camera: Camera3D, particle: VisualParticle, width: Float, height: Float) {
        val proj = camera.project(particle.pos, width, height) ?: return
        val params = ParticleRenderMath.computeDrawParams(
            life = particle.life,
            maxLife = particle.maxLife,
            baseRadius = particle.radius,
            projectedScale = proj.scale
        ) ?: return
        scope.drawCircle(particle.color.copy(alpha = params.alpha), params.radius, proj.screenPos)
    }

    private fun drawTargetLockReticle(scope: DrawScope, camera: Camera3D, engine: GameEngine, width: Float, height: Float) {
        val targetId = engine.player.lockedTargetId ?: return
        val boss = engine.activeBoss
        val targetEnemy = if (boss == null) engine.enemies.find { it.id == targetId } else null
        val targetPos = boss?.pos ?: targetEnemy?.pos ?: return
        val proj = camera.project(targetPos, width, height) ?: return

        val s = proj.scale
        val cx = proj.screenPos.x
        val cy = proj.screenPos.y
        val reticleFactor = when {
            boss != null -> bossDrawScale(boss) * 0.72f
            targetEnemy != null -> enemyVisualScale(targetEnemy.category) * 0.36f *
                if (!targetEnemy.isGroundUnit) AIR_ENEMY_SIZE_ENHANCEMENT else 1.0f
            else -> 1.0f
        }
        val rSize = 38f * (s / 20f) * reticleFactor
        val bLen = 8f * (s / 20f) * reticleFactor

        val lockColor = if (engine.player.lockProgress >= 0.9f) Color(0xFFFF1744) else Color(0xFFFF9100)
        // 4 corner brackets
        scope.drawLine(lockColor, Offset(cx - rSize, cy - rSize), Offset(cx - rSize + bLen, cy - rSize), 3f)
        scope.drawLine(lockColor, Offset(cx - rSize, cy - rSize), Offset(cx - rSize, cy - rSize + bLen), 3f)

        scope.drawLine(lockColor, Offset(cx + rSize, cy - rSize), Offset(cx + rSize - bLen, cy - rSize), 3f)
        scope.drawLine(lockColor, Offset(cx + rSize, cy - rSize), Offset(cx + rSize, cy - rSize + bLen), 3f)

        scope.drawLine(lockColor, Offset(cx - rSize, cy + rSize), Offset(cx - rSize + bLen, cy + rSize), 3f)
        scope.drawLine(lockColor, Offset(cx - rSize, cy + rSize), Offset(cx - rSize, cy + rSize - bLen), 3f)

        scope.drawLine(lockColor, Offset(cx + rSize, cy + rSize), Offset(cx + rSize - bLen, cy + rSize), 3f)
        scope.drawLine(lockColor, Offset(cx + rSize, cy + rSize), Offset(cx + rSize, cy + rSize - bLen), 3f)
    }

    /**
     * Isolated 1v1 Duel Arena Renderer (reuses existing battlefield sky, terrain, and 4 helicopter silhouettes).
     * Never alters Endless Battle rendering. Overdrive visual glows are intentionally hidden in Phase 2 Duel.
     */
    data class StageClearBaseVisual(
        val basePos: Vector3D,
        val explosionProgress: Float
    )

    fun renderDuel(
        scope: DrawScope,
        snapshot: DuelStateSnapshot,
        camera: Camera3D,
        empire: EmpireType,
        config: DuelConfig = DuelConfig(),
        localSlot: PilotSlot = PilotSlot.PLAYER_1,
        width: Float,
        height: Float,
        stageClearBase: StageClearBaseVisual? = null
    ) {
        if (!width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) return
        if (!camera.x.isFinite() || !camera.y.isFinite() || !camera.z.isFinite()) return
        val localPilot = if (localSlot == PilotSlot.PLAYER_1) snapshot.player1 else snapshot.player2
        val opponentPilot = if (localSlot == PilotSlot.PLAYER_1) snapshot.player2 else snapshot.player1

        val rawHorizonY = camera.project(Vector3D(camera.x, camera.y + 240f, 0f), width, height)?.screenPos?.y
            ?: (height * 0.46f)
        val horizonY = if (rawHorizonY.isFinite()) rawHorizonY.coerceIn(height * 0.22f, height * 0.64f) else height * 0.46f

        scope.clipRect(left = 0f, top = 0f, right = width, bottom = height) {
            drawAtmosphere(scope, camera, localPilot.pos.z, horizonY, width, height, empire, skyVariation = 0)
            drawGroundTerrain(scope, camera, horizonY, width, height, empire)
            if (!config.endlessArena) {
                drawDuelArenaBounds(scope, camera, config, empire, width, height)
            }

            // Stage-Clear exploding enemy base (shown after defeating all 4 AI fighters)
            if (stageClearBase != null) {
                drawDuelEnemyBaseExplosion(scope, camera, stageClearBase, width, height)
            }

            // Ground shadows under both helicopters
            if (opponentPilot.isAlive) {
                drawDuelShadow(scope, camera, opponentPilot, width, height)
            }
            if (localPilot.isAlive) {
                drawDuelShadow(scope, camera, localPilot, width, height)
            }

            // Depth-sort both helicopters so farther aircraft renders behind nearer aircraft
            val localDepth = camera.project(localPilot.pos, width, height)?.depth ?: 0f
            val oppDepth = camera.project(opponentPilot.pos, width, height)?.depth ?: Float.MAX_VALUE
            if (oppDepth >= localDepth) {
                if (opponentPilot.isAlive) {
                    drawDuelHelicopter3D(scope, camera, opponentPilot, isLocalPilot = false, width = width, height = height)
                }
                if (localPilot.isAlive) {
                    drawDuelHelicopter3D(scope, camera, localPilot, isLocalPilot = true, width = width, height = height)
                }
            } else {
                if (localPilot.isAlive) {
                    drawDuelHelicopter3D(scope, camera, localPilot, isLocalPilot = true, width = width, height = height)
                }
                if (opponentPilot.isAlive) {
                    drawDuelHelicopter3D(scope, camera, opponentPilot, isLocalPilot = false, width = width, height = height)
                }
            }

            // Projectiles (Autocannon, Rockets, Guided Missiles)
            for (proj in snapshot.projectiles) {
                drawDuelProjectile3D(scope, camera, proj, localPilot.pilotId, width, height)
            }

            // Particles & explosions
            for (particle in snapshot.particles) {
                drawDuelParticle(scope, camera, particle, width, height)
            }

            // Target-lock reticle on opponent + off-screen directional indicator
            if (opponentPilot.isAlive) {
                drawDuelTargetLockReticle(scope, camera, localPilot, opponentPilot, width, height)
                drawDuelOffscreenIndicator(scope, camera, opponentPilot, width, height)
            }
        }
    }

    private fun drawDuelArenaBounds(
        scope: DrawScope,
        camera: Camera3D,
        config: DuelConfig,
        empire: EmpireType,
        width: Float,
        height: Float
    ) {
        val corners = listOf(
            Vector3D(config.minX, config.minY, 0.1f),
            Vector3D(config.maxX, config.minY, 0.1f),
            Vector3D(config.maxX, config.maxY, 0.1f),
            Vector3D(config.minX, config.maxY, 0.1f)
        )
        val borderColor = empire.accentColor.copy(alpha = 0.34f)
        val stepsPerEdge = 28
        for (i in corners.indices) {
            val a = corners[i]
            val b = corners[(i + 1) % corners.size]
            for (step in 0 until stepsPerEdge) {
                val t0 = step.toFloat() / stepsPerEdge
                val t1 = (step + 1).toFloat() / stepsPerEdge
                val p0 = Vector3D(
                    a.x + (b.x - a.x) * t0,
                    a.y + (b.y - a.y) * t0,
                    0.1f
                )
                val p1 = Vector3D(
                    a.x + (b.x - a.x) * t1,
                    a.y + (b.y - a.y) * t1,
                    0.1f
                )
                val pa = camera.project(p0, width, height)
                val pb = camera.project(p1, width, height)
                if (pa != null && pb != null) {
                    scope.drawLine(
                        color = borderColor,
                        start = pa.screenPos,
                        end = pb.screenPos,
                        strokeWidth = 2.4f,
                        cap = StrokeCap.Round
                    )
                }
            }
        }
    }

    private fun drawDuelShadow(
        scope: DrawScope,
        camera: Camera3D,
        pilot: DuelPilotState,
        width: Float,
        height: Float
    ) {
        val alt = pilot.pos.z.coerceAtLeast(1f)
        val shadowSpread = (1f + (alt - 9.5f) * 0.03f).coerceIn(0.85f, 1.18f)
        val shadowAlpha = (0.46f - (alt - 9.5f) * 0.025f).coerceIn(0.28f, 0.52f)
        val shadowPos = Vector3D(
            pilot.pos.x + 0.16f * alt,
            pilot.pos.y - 0.11f * alt,
            0.05f
        )
        val proj = camera.project(shadowPos, width, height) ?: return
        val mScale = playerModelScale(pilot.heloClass)
        val (baseRx, baseRy) = when (pilot.heloClass) {
            HelicopterClass.SCOUT -> 1.10f to 1.85f
            HelicopterClass.HEAVY_GUNSHIP -> 1.26f to 2.15f
            HelicopterClass.STEALTH -> 1.16f to 1.95f
            HelicopterClass.ULTIMATE_WAR -> 1.22f to 2.08f
        }
        val rx = proj.scale * baseRx * mScale * shadowSpread
        val ry = proj.scale * baseRy * mScale * shadowSpread
        val headingDeg = Math.toDegrees(pilot.headingAngle.toDouble()).toFloat()
        scope.withTransform({ rotate(degrees = headingDeg, pivot = proj.screenPos) }) {
            scope.drawOval(
                Color.Black.copy(alpha = shadowAlpha * 0.45f),
                Offset(proj.screenPos.x - rx * 1.18f, proj.screenPos.y - ry * 1.18f),
                Size(rx * 2.36f, ry * 2.36f)
            )
            scope.drawOval(
                Color.Black.copy(alpha = shadowAlpha),
                Offset(proj.screenPos.x - rx, proj.screenPos.y - ry),
                Size(rx * 2f, ry * 2f)
            )
        }
    }

    private fun drawDuelHelicopter3D(
        scope: DrawScope,
        camera: Camera3D,
        pilot: DuelPilotState,
        isLocalPilot: Boolean,
        width: Float,
        height: Float
    ) {
        val proj = camera.project(pilot.pos, width, height) ?: return
        val s = proj.scale
        val mScale = playerModelScale(pilot.heloClass)
        val ps = (s / 20f) * mScale
        val strokeUnit = mScale * (s / 13f).coerceIn(0.45f, 1.25f)
        val cx = proj.screenPos.x
        val cy = proj.screenPos.y

        val roll = pilot.rollAngle
        val pitch = pilot.pitchAngle
        val cosR = cos(roll)
        val sinR = sin(roll)
        val cosP = cos(pitch)
        val sinP = sin(pitch)
        val sinH = sin(pilot.headingAngle)
        val cosH = cos(pilot.headingAngle)
        val screenHeadingDeg = Math.toDegrees(pilot.headingAngle.toDouble()).toFloat()

        fun trans(lx: Float, ly: Float, lz: Float): Offset {
            val py = ly * cosP - lz * sinP
            val pz = ly * sinP + lz * cosP
            val rx = lx * cosR - pz * sinR
            val rz = lx * sinR + pz * cosR
            val wx = rx * cosH + py * sinH
            val wy = -rx * sinH + py * cosH
            val unitWorldPt = Vector3D(pilot.pos.x + wx, pilot.pos.y + wy, pilot.pos.z + rz)
            val unitProj = camera.project(unitWorldPt, width, height) ?: return Offset(cx, cy)
            return Offset(
                x = cx + (unitProj.screenPos.x - cx) * mScale,
                y = cy + (unitProj.screenPos.y - cy) * mScale
            )
        }

        val armorBody = pilot.skin.primaryColor
        val accentTrim = if (isLocalPilot) pilot.skin.accentColor else lerp(pilot.skin.accentColor, Color(0xFFFF3D00), 0.35f)
        val armorTopLit = lerp(armorBody, Color.White, 0.24f)
        val armorShadow = lerp(armorBody, Color.Black, 0.36f)
        val panelSeam = lerp(armorBody, Color.Black, 0.65f)

        val heloClass = pilot.heloClass
        val bodyScaleX = when (heloClass) {
            HelicopterClass.SCOUT -> 0.78f
            HelicopterClass.HEAVY_GUNSHIP -> 1.24f
            HelicopterClass.STEALTH -> 1.04f
            HelicopterClass.ULTIMATE_WAR -> 1.15f
        }
        val bodyScaleY = when (heloClass) {
            HelicopterClass.SCOUT -> 0.90f
            HelicopterClass.HEAVY_GUNSHIP -> 1.10f
            HelicopterClass.STEALTH -> 1.02f
            HelicopterClass.ULTIMATE_WAR -> 1.12f
        }
        val wingSpan = when (heloClass) {
            HelicopterClass.SCOUT -> 2.8f
            HelicopterClass.HEAVY_GUNSHIP -> 4.9f
            HelicopterClass.STEALTH -> 3.6f
            HelicopterClass.ULTIMATE_WAR -> 4.5f
        }

        // 1. Tail Boom & Empennage
        val tailEnd = trans(0f, -5.8f * bodyScaleY, 0.5f)
        val tailFinTop = trans(0f, -6.3f * bodyScaleY, 2.5f)
        val tailFinBase = trans(0f, -5.0f * bodyScaleY, 0.4f)
        val tailHalfW = if (heloClass == HelicopterClass.HEAVY_GUNSHIP) 0.36f else 0.26f
        val tailBodyL = trans(-tailHalfW, -1.7f * bodyScaleY, 0.3f)
        val tailBodyR = trans(tailHalfW, -1.7f * bodyScaleY, 0.3f)

        val tailBoomPath = tmpPath.apply {
            reset()
            moveTo(tailBodyL.x, tailBodyL.y)
            lineTo(tailEnd.x, tailEnd.y)
            lineTo(tailBodyR.x, tailBodyR.y)
            close()
        }
        scope.drawPath(tailBoomPath, armorShadow, style = Fill)
        scope.drawPath(tailBoomPath, panelSeam, style = Stroke(width = 1.5f * strokeUnit))

        if (heloClass == HelicopterClass.STEALTH) {
            val vL = trans(-1.0f, -5.8f, 2.3f)
            val vR = trans(1.0f, -5.8f, 2.3f)
            scope.drawLine(armorBody, tailEnd, vL, 4.5f * ps, StrokeCap.Round)
            scope.drawLine(armorBody, tailEnd, vR, 4.5f * ps, StrokeCap.Round)
            scope.drawLine(accentTrim, tailFinBase, vL, 1.8f * strokeUnit, StrokeCap.Round)
            scope.drawLine(accentTrim, tailFinBase, vR, 1.8f * strokeUnit, StrokeCap.Round)
        } else {
            val finPath = tmpPath.apply {
                reset()
                moveTo(tailFinBase.x, tailFinBase.y)
                lineTo(tailFinTop.x, tailFinTop.y)
                lineTo(tailEnd.x, tailEnd.y)
                close()
            }
            scope.drawPath(finPath, armorBody, style = Fill)
            scope.drawPath(finPath, panelSeam, style = Stroke(width = 1.5f * strokeUnit))
        }

        val stabSpan = if (heloClass == HelicopterClass.SCOUT) 1.3f else 2.0f
        val stabL = trans(-stabSpan, -4.8f * bodyScaleY, 0.4f)
        val stabR = trans(stabSpan, -4.8f * bodyScaleY, 0.4f)
        scope.drawLine(armorTopLit, stabL, stabR, 5f * ps, StrokeCap.Round)
        scope.drawLine(accentTrim.copy(alpha = 0.75f), stabL, stabR, 1.8f * ps, StrokeCap.Round)

        val tailRotorHub = trans(0.35f, -5.9f * bodyScaleY, 1.7f)
        val trAngle = pilot.tailRotorAngle
        val trRadius = 21f * ps
        if (heloClass == HelicopterClass.STEALTH) {
            scope.drawCircle(armorShadow, trRadius * 0.9f, tailRotorHub, style = Stroke(4.5f * strokeUnit))
            scope.drawCircle(accentTrim.copy(alpha = 0.45f), trRadius * 0.65f, tailRotorHub)
        } else {
            scope.drawCircle(Color(0x33B0BEC5), trRadius, tailRotorHub)
            val tr1 = Offset(tailRotorHub.x + cos(trAngle) * trRadius, tailRotorHub.y + sin(trAngle) * trRadius)
            val tr2 = Offset(tailRotorHub.x - cos(trAngle) * trRadius, tailRotorHub.y - sin(trAngle) * trRadius)
            scope.drawLine(Color(0xFFE2E8F0), tr1, tr2, 2.5f * strokeUnit, StrokeCap.Round)
            scope.drawCircle(panelSeam, 3f * ps, tailRotorHub)
        }

        // 2. Wings & Ordnance Pylons
        val wingRoot = trans(0f, 0.2f, 0.1f)
        val leftWingTip = trans(-wingSpan, if (heloClass == HelicopterClass.ULTIMATE_WAR) 0.9f else 0.1f, -0.1f)
        val rightWingTip = trans(wingSpan, if (heloClass == HelicopterClass.ULTIMATE_WAR) 0.9f else 0.1f, -0.1f)

        val wingThickness = when (heloClass) {
            HelicopterClass.SCOUT -> 5.5f
            HelicopterClass.HEAVY_GUNSHIP -> 10.5f
            else -> 8f
        }
        scope.drawLine(armorBody, wingRoot, leftWingTip, wingThickness * ps, StrokeCap.Round)
        scope.drawLine(armorBody, wingRoot, rightWingTip, wingThickness * ps, StrokeCap.Round)
        scope.drawLine(accentTrim, wingRoot, leftWingTip, 2.4f * ps, StrokeCap.Round)
        scope.drawLine(accentTrim, wingRoot, rightWingTip, 2.4f * ps, StrokeCap.Round)

        if (heloClass != HelicopterClass.STEALTH) {
            val podScale = if (heloClass == HelicopterClass.HEAVY_GUNSHIP) 1.35f else 0.95f
            val podW = 10f * podScale * ps
            val podH = 22f * podScale * ps
            val podPosL = trans(-wingSpan * 0.65f, 0.3f, -0.2f)
            val podPosR = trans(wingSpan * 0.65f, 0.3f, -0.2f)
            val podBodyColor = lerp(armorShadow, Color(0xFF1F262B), 0.5f)
            scope.withTransform({ rotate(degrees = screenHeadingDeg, pivot = podPosL) }) {
                scope.drawRoundRect(podBodyColor, Offset(podPosL.x - podW / 2, podPosL.y - podH / 2), Size(podW, podH), androidx.compose.ui.geometry.CornerRadius(3f * strokeUnit))
                scope.drawRoundRect(accentTrim.copy(alpha = 0.7f), Offset(podPosL.x - podW / 2, podPosL.y - podH / 2), Size(podW, podH), androidx.compose.ui.geometry.CornerRadius(3f * strokeUnit), style = Stroke(1.2f * strokeUnit))
            }
            scope.withTransform({ rotate(degrees = screenHeadingDeg, pivot = podPosR) }) {
                scope.drawRoundRect(podBodyColor, Offset(podPosR.x - podW / 2, podPosR.y - podH / 2), Size(podW, podH), androidx.compose.ui.geometry.CornerRadius(3f * strokeUnit))
                scope.drawRoundRect(accentTrim.copy(alpha = 0.7f), Offset(podPosR.x - podW / 2, podPosR.y - podH / 2), Size(podW, podH), androidx.compose.ui.geometry.CornerRadius(3f * strokeUnit), style = Stroke(1.2f * strokeUnit))
            }
        }

        val railMidY = if (heloClass == HelicopterClass.ULTIMATE_WAR) 0.9f else 0.4f
        val misLFront = trans(-wingSpan, railMidY + 0.65f, -0.3f)
        val misLRear = trans(-wingSpan, railMidY - 0.65f, -0.3f)
        val misRFront = trans(wingSpan, railMidY + 0.65f, -0.3f)
        val misRRear = trans(wingSpan, railMidY - 0.65f, -0.3f)
        val wingTipColor = if (heloClass == HelicopterClass.ULTIMATE_WAR) accentTrim else Color(0xFF424D42)
        scope.drawLine(wingTipColor, misLFront, misLRear, 3.8f * strokeUnit, StrokeCap.Round)
        scope.drawLine(wingTipColor, misRFront, misRRear, 3.8f * strokeUnit, StrokeCap.Round)

        // 3. Main Fuselage
        val nosePt = trans(0f, 4.8f * bodyScaleY, -0.2f)
        val noseSideL = trans(-1.45f * bodyScaleX, 3.0f * bodyScaleY, 0f)
        val noseSideR = trans(1.45f * bodyScaleX, 3.0f * bodyScaleY, 0f)
        val sponsonL = trans(-2.35f * bodyScaleX, 0.4f * bodyScaleY, 0.2f)
        val sponsonR = trans(2.35f * bodyScaleX, 0.4f * bodyScaleY, 0.2f)
        val bodyRearL = trans(-1.75f * bodyScaleX, -1.8f * bodyScaleY, 0.3f)
        val bodyRearR = trans(1.75f * bodyScaleX, -1.8f * bodyScaleY, 0.3f)
        val bodyTail = trans(0f, -2.6f * bodyScaleY, 0.3f)

        val fusePath = tmpPath.apply {
            reset()
            moveTo(nosePt.x, nosePt.y)
            lineTo(noseSideR.x, noseSideR.y)
            lineTo(sponsonR.x, sponsonR.y)
            lineTo(bodyRearR.x, bodyRearR.y)
            lineTo(bodyTail.x, bodyTail.y)
            lineTo(bodyRearL.x, bodyRearL.y)
            lineTo(sponsonL.x, sponsonL.y)
            lineTo(noseSideL.x, noseSideL.y)
            close()
        }
        scope.drawPath(fusePath, armorBody, style = Fill)
        scope.drawPath(
            fusePath,
            if (heloClass == HelicopterClass.STEALTH || heloClass == HelicopterClass.ULTIMATE_WAR) accentTrim else panelSeam,
            style = Stroke(width = 2.2f * strokeUnit)
        )
        scope.drawLine(armorTopLit, nosePt, bodyTail, 4.2f * ps, StrokeCap.Round)
        scope.drawLine(lerp(armorTopLit, Color.White, 0.38f).copy(alpha = 0.78f), nosePt, noseSideL, 2.2f * ps, StrokeCap.Round)
        scope.drawLine(accentTrim.copy(alpha = 0.85f), noseSideL, sponsonL, 2.0f * ps, StrokeCap.Round)
        scope.drawLine(accentTrim.copy(alpha = 0.85f), noseSideR, sponsonR, 2.0f * ps, StrokeCap.Round)

        // Engine Exhaust Fairings
        val engL = trans(-1.35f * bodyScaleX, -0.8f * bodyScaleY, 0.8f)
        val engR = trans(1.35f * bodyScaleX, -0.8f * bodyScaleY, 0.8f)
        scope.withTransform({ rotate(degrees = screenHeadingDeg, pivot = engL) }) {
            scope.drawOval(armorShadow, Offset(engL.x - 5f * ps, engL.y - 7f * ps), Size(10f * ps, 14f * ps))
        }
        scope.withTransform({ rotate(degrees = screenHeadingDeg, pivot = engR) }) {
            scope.drawOval(armorShadow, Offset(engR.x - 5f * ps, engR.y - 7f * ps), Size(10f * ps, 14f * ps))
        }

        // 4. Cockpit Canopy
        val canopyNose = trans(0f, 3.8f * bodyScaleY, 0.5f)
        val canopyGunnerL = trans(-0.85f * bodyScaleX, 2.5f * bodyScaleY, 0.7f)
        val canopyGunnerR = trans(0.85f * bodyScaleX, 2.5f * bodyScaleY, 0.7f)
        val canopyPilotL = trans(-0.95f * bodyScaleX, 0.9f * bodyScaleY, 0.9f)
        val canopyPilotR = trans(0.95f * bodyScaleX, 0.9f * bodyScaleY, 0.9f)
        val canopyAft = trans(0f, 0.2f, 0.8f)

        val canopyPath = tmpPath.apply {
            reset()
            moveTo(canopyNose.x, canopyNose.y)
            lineTo(canopyGunnerR.x, canopyGunnerR.y)
            lineTo(canopyPilotR.x, canopyPilotR.y)
            lineTo(canopyAft.x, canopyAft.y)
            lineTo(canopyPilotL.x, canopyPilotL.y)
            lineTo(canopyGunnerL.x, canopyGunnerL.y)
            close()
        }
        val canopyGlass = if (heloClass == HelicopterClass.ULTIMATE_WAR) Color(0xFF0A2E3D) else Color(0xFF141D26)
        scope.drawPath(canopyPath, canopyGlass, style = Fill)
        scope.drawPath(canopyPath, accentTrim.copy(alpha = 0.65f), style = Stroke(width = 2.0f * strokeUnit))
        scope.drawLine(Color.White.copy(alpha = 0.45f), canopyNose, canopyPilotR, 1.5f * strokeUnit)

        // 5. Chin-Mounted Autocannon Turret
        val turretGimbal = trans(0f, 4.4f * bodyScaleY, -0.6f)
        val barrelEnd = trans(0f, 5.8f * bodyScaleY, -0.7f)
        scope.drawCircle(panelSeam, 6f * ps, turretGimbal)
        scope.drawLine(Color(0xFF111411), turretGimbal, barrelEnd, 4.5f * ps, StrokeCap.Square)
        scope.drawCircle(if (heloClass == HelicopterClass.ULTIMATE_WAR) accentTrim else Color(0xFF2A342A), 3f * ps, barrelEnd)

        if (pilot.muzzleFlashTimer > 0f) {
            scope.drawCircle(if (isLocalPilot) Color(0xFFFFB300) else Color(0xFFFF5252), 16f * ps, barrelEnd)
            scope.drawCircle(Color.White, 7f * ps, barrelEnd)
        }

        // 6. Main Rotor Assembly
        val mastHub = trans(0f, 0.4f, 1.6f)
        val rotorR = when (heloClass) {
            HelicopterClass.SCOUT -> 72f * ps
            HelicopterClass.HEAVY_GUNSHIP -> 96f * ps
            HelicopterClass.STEALTH -> 84f * ps
            HelicopterClass.ULTIMATE_WAR -> 92f * ps
        }
        scope.drawCircle(panelSeam, 7f * ps, mastHub)
        scope.drawCircle(accentTrim.copy(alpha = 0.8f), 4f * ps, mastHub)
        scope.drawCircle(
            brush = Brush.radialGradient(
                listOf(Color(0x44B0BEC5), Color(0x18B0BEC5), Color.Transparent),
                center = mastHub,
                radius = rotorR
            ),
            radius = rotorR,
            center = mastHub
        )

        val bladeCount = when (heloClass) {
            HelicopterClass.SCOUT -> 3
            HelicopterClass.STEALTH -> 5
            else -> 4
        }
        val angle = pilot.mainRotorAngle
        for (i in 0 until bladeCount) {
            val bladeAngle = angle + (i * (kotlin.math.PI.toFloat() * 2f) / bladeCount)
            val bladeEnd = Offset(
                mastHub.x + cos(bladeAngle) * rotorR * cosR,
                mastHub.y + sin(bladeAngle) * rotorR * 0.72f
            )
            scope.drawLine(Color(0xFF212529), mastHub, bladeEnd, 4.0f * strokeUnit, StrokeCap.Round)
            val tipPos = Offset(
                mastHub.x + cos(bladeAngle) * (rotorR * 0.88f) * cosR,
                mastHub.y + sin(bladeAngle) * (rotorR * 0.88f) * 0.72f
            )
            scope.drawLine(accentTrim, tipPos, bladeEnd, 4.2f * strokeUnit, StrokeCap.Round)
        }
        if (heloClass == HelicopterClass.ULTIMATE_WAR) {
            val upperHub = trans(0f, 0.4f, 2.0f)
            for (i in 0 until 4) {
                val contraAngle = -angle * 1.15f + (i * kotlin.math.PI.toFloat() / 2f)
                val contraEnd = Offset(
                    upperHub.x + cos(contraAngle) * rotorR * 0.78f * cosR,
                    upperHub.y + sin(contraAngle) * rotorR * 0.56f
                )
                scope.drawLine(Color(0xFF37474F), upperHub, contraEnd, 3.0f * strokeUnit, StrokeCap.Round)
            }
        }

        // 7. Countermeasure Flare Pulse & Hit Flash (Overdrive glow omitted in Phase 2 Duel)
        if (pilot.flareActiveTimer > 0f) {
            val flareR = 76f * ps
            scope.drawCircle(
                Color(0x6600E5FF),
                flareR,
                Offset(cx, cy),
                style = Stroke(4f * strokeUnit)
            )
            scope.drawCircle(
                Color(0x28FFD600),
                flareR * 0.8f,
                Offset(cx, cy)
            )
        }
        if (pilot.hitFlashTimer > 0f) {
            scope.drawCircle(
                Color(0x66FF1744),
                56f * ps,
                Offset(cx, cy),
                style = Stroke(3.5f * strokeUnit)
            )
        }

        // 8. World-Space Opponent Shield/Health Indicator
        if (!isLocalPilot) {
            val zoomFactor = camera.zoom.coerceIn(Camera3D.MIN_ZOOM, Camera3D.MAX_ZOOM)
            val barW = (62f * (s / 20f) * mScale * 0.42f).coerceIn(36f, 110f)
            val barH = (5.5f * zoomFactor).coerceIn(3.5f, 8f)
            val barY = (cy - 44f * ps).coerceAtLeast(8f)
            val hpPct = (pilot.health / pilot.maxHealth.coerceAtLeast(1f)).coerceIn(0f, 1f)
            val armorPct = if (pilot.maxArmor > 0f) (pilot.armor / pilot.maxArmor).coerceIn(0f, 1f) else 0f
            val shieldPct = if (pilot.maxShield > 0f) (pilot.shield / pilot.maxShield).coerceIn(0f, 1f) else 0f

            scope.drawRect(Color(0xDD000000), Offset(cx - barW / 2 - 1.5f, barY - 1.5f), Size(barW + 3f, barH + 3f))
            scope.drawRect(Color(0xFF1E293B), Offset(cx - barW / 2, barY), Size(barW, barH))
            scope.drawRect(Color(0xFFFF1744), Offset(cx - barW / 2, barY), Size(barW * hpPct, barH))
            if (armorPct > 0f) {
                scope.drawRect(Color(0xFFFFB300), Offset(cx - barW / 2, barY - 3f), Size(barW * armorPct, 2.2f))
            }
            if (shieldPct > 0f) {
                scope.drawRect(Color(0xFF00E5FF), Offset(cx - barW / 2, barY - 6f), Size(barW * shieldPct, 2.2f))
            }
        }
    }

    private fun drawDuelProjectile3D(
        scope: DrawScope,
        camera: Camera3D,
        projItem: DuelProjectile,
        localPilotId: String,
        width: Float,
        height: Float
    ) {
        val proj = camera.project(projItem.pos, width, height) ?: return
        val s = proj.scale
        val unitScale = s / 20f
        val cx = proj.screenPos.x
        val cy = proj.screenPos.y
        val isLocal = projItem.ownerId == localPilotId
        val velDir = projItem.velocity.normalized()
        val aheadProj = camera.project(
            Vector3D(projItem.pos.x + velDir.x * 2f, projItem.pos.y + velDir.y * 2f, projItem.pos.z + velDir.z * 2f),
            width,
            height
        )
        val screenDirX: Float
        val screenDirY: Float
        val angleDeg: Float
        if (aheadProj != null) {
            val sdx = aheadProj.screenPos.x - cx
            val sdy = aheadProj.screenPos.y - cy
            val sLen = kotlin.math.sqrt(sdx * sdx + sdy * sdy).coerceAtLeast(0.001f)
            screenDirX = sdx / sLen
            screenDirY = sdy / sLen
            angleDeg = Math.toDegrees(kotlin.math.atan2(sdy.toDouble(), sdx.toDouble())).toFloat() + 90f
        } else {
            screenDirX = 0f
            screenDirY = if (isLocal) -1f else 1f
            angleDeg = if (isLocal) 0f else 180f
        }

        when (projItem.kind) {
            DuelProjectileKind.AUTOCANNON,
            DuelProjectileKind.PLASMA_OVERDRIVE -> {
                val tracerLen = 28f * unitScale
                val mainColor = if (isLocal) Color(0xFF00E5FF) else Color(0xFFFF1744)
                val glowColor = if (isLocal) Color(0x9900E5FF) else Color(0x99FF1744)
                val coreColor = if (isLocal) Color(0xFFFFFFFF) else Color(0xFFFFEBEE)
                val thickness = (4.8f * unitScale.coerceIn(0.55f, 2.5f)).coerceAtLeast(2.2f)
                val halfDx = screenDirX * (tracerLen * 0.5f)
                val halfDy = screenDirY * (tracerLen * 0.5f)
                val start = Offset(cx - halfDx, cy - halfDy)
                val end = Offset(cx + halfDx, cy + halfDy)
                scope.drawLine(glowColor, start, end, thickness * 2.8f, StrokeCap.Round)
                scope.drawLine(mainColor, start, end, thickness * 1.15f, StrokeCap.Round)
                scope.drawLine(
                    coreColor,
                    Offset(cx - halfDx * 0.62f, cy - halfDy * 0.62f),
                    Offset(cx + halfDx * 0.62f, cy + halfDy * 0.62f),
                    (thickness * 0.54f).coerceAtLeast(1.6f),
                    StrokeCap.Round
                )
            }
            DuelProjectileKind.MRL_ROCKET -> {
                val bodyColor = if (isLocal) Color(0xFFFFD600) else Color(0xFFFF1744)
                val glowColor = if (isLocal) Color(0x88FFD600) else Color(0x88FF1744)
                val coreColor = if (isLocal) Color(0xFFFFFDE7) else Color(0xFFFFCDD2)
                val rw = 4.6f * unitScale
                val rh = 13.0f * unitScale
                scope.withTransform({ rotate(degrees = angleDeg, pivot = Offset(cx, cy)) }) {
                    scope.drawCircle(glowColor, rw * 2.6f, Offset(cx, cy))
                    scope.drawOval(Color(0xCCFF6D00), Offset(cx - rw * 0.45f, cy + rh * 0.35f), Size(rw * 0.9f, rh * 0.7f))
                    scope.drawRoundRect(bodyColor, Offset(cx - rw / 2, cy - rh / 2), Size(rw, rh), androidx.compose.ui.geometry.CornerRadius(2f * unitScale))
                    scope.drawRoundRect(coreColor, Offset(cx - rw * 0.25f, cy - rh * 0.42f), Size(rw * 0.5f, rh * 0.72f), androidx.compose.ui.geometry.CornerRadius(1f * unitScale))
                }
            }
            DuelProjectileKind.GUIDED_MISSILE -> {
                val bodyColor = if (isLocal) Color(0xFFFFD600) else Color(0xFFFF1744)
                val glowColor = if (isLocal) Color(0x99FF9100) else Color(0x99FF1744)
                val coreColor = if (isLocal) Color(0xFFFFFFFF) else Color(0xFFFFEBEE)
                val mw = 5.6f * unitScale
                val mh = 17f * unitScale
                scope.withTransform({ rotate(degrees = angleDeg, pivot = Offset(cx, cy)) }) {
                    scope.drawCircle(glowColor, mw * 2.8f, Offset(cx, cy))
                    scope.drawOval(Color(0xEEFF6D00), Offset(cx - mw * 0.5f, cy + mh * 0.35f), Size(mw, mh * 0.85f))
                    scope.drawRoundRect(bodyColor, Offset(cx - mw / 2, cy - mh / 2), Size(mw, mh), androidx.compose.ui.geometry.CornerRadius(2.5f * unitScale))
                    scope.drawCircle(coreColor, mw * 0.78f, Offset(cx, cy))
                }
            }
        }
    }

    private fun drawDuelParticle(
        scope: DrawScope,
        camera: Camera3D,
        particle: com.example.game.duel.model.DuelParticle,
        width: Float,
        height: Float
    ) {
        val proj = camera.project(particle.pos, width, height) ?: return
        val params = ParticleRenderMath.computeDrawParams(
            life = particle.life,
            maxLife = particle.maxLife,
            baseRadius = particle.radius,
            projectedScale = proj.scale
        ) ?: return
        scope.drawCircle(particle.color.copy(alpha = params.alpha), params.radius, proj.screenPos)
    }

    private fun drawDuelTargetLockReticle(
        scope: DrawScope,
        camera: Camera3D,
        localPilot: DuelPilotState,
        opponentPilot: DuelPilotState,
        width: Float,
        height: Float
    ) {
        if (localPilot.lockedTargetId != opponentPilot.pilotId || localPilot.lockProgress <= 0.05f) return
        val proj = camera.project(opponentPilot.pos, width, height) ?: return
        val s = proj.scale
        val cx = proj.screenPos.x
        val cy = proj.screenPos.y
        val mScale = playerModelScale(opponentPilot.heloClass)
        val rSize = 24f * (s / 20f) * mScale
        val bLen = 7f * (s / 20f) * mScale

        val lockColor = if (localPilot.lockProgress >= 0.85f) Color(0xFFFF1744) else Color(0xFFFF9100)
        scope.drawLine(lockColor, Offset(cx - rSize, cy - rSize), Offset(cx - rSize + bLen, cy - rSize), 3f)
        scope.drawLine(lockColor, Offset(cx - rSize, cy - rSize), Offset(cx - rSize, cy - rSize + bLen), 3f)
        scope.drawLine(lockColor, Offset(cx + rSize, cy - rSize), Offset(cx + rSize - bLen, cy - rSize), 3f)
        scope.drawLine(lockColor, Offset(cx + rSize, cy - rSize), Offset(cx + rSize, cy - rSize + bLen), 3f)
        scope.drawLine(lockColor, Offset(cx - rSize, cy + rSize), Offset(cx - rSize + bLen, cy + rSize), 3f)
        scope.drawLine(lockColor, Offset(cx - rSize, cy + rSize), Offset(cx - rSize, cy + rSize - bLen), 3f)
        scope.drawLine(lockColor, Offset(cx + rSize, cy + rSize), Offset(cx + rSize - bLen, cy + rSize), 3f)
        scope.drawLine(lockColor, Offset(cx + rSize, cy + rSize), Offset(cx + rSize, cy + rSize - bLen), 3f)
    }

    private fun drawDuelOffscreenIndicator(
        scope: DrawScope,
        camera: Camera3D,
        opponentPilot: DuelPilotState,
        width: Float,
        height: Float
    ) {
        val proj = camera.project(opponentPilot.pos, width, height)
        val margin = 36f
        val isOnScreen = proj != null &&
            proj.screenPos.x in margin..(width - margin) &&
            proj.screenPos.y in margin..(height - margin)
        if (isOnScreen) return

        val relX = opponentPilot.pos.x - camera.x
        val relY = opponentPilot.pos.y - camera.y
        val dirX = relX
        val dirY = -relY
        val len = kotlin.math.sqrt(dirX * dirX + dirY * dirY).coerceAtLeast(0.001f)
        val nx = dirX / len
        val ny = dirY / len
        val cx = (width * 0.5f + nx * (width * 0.42f)).coerceIn(margin, width - margin)
        val cy = (height * 0.5f + ny * (height * 0.36f)).coerceIn(margin + 36f, height - margin)
        val bearingDeg = Math.toDegrees(kotlin.math.atan2(ny.toDouble(), nx.toDouble())).toFloat()
        scope.withTransform({ rotate(degrees = bearingDeg, pivot = Offset(cx, cy)) }) {
            val pointer = tmpPath.apply {
                reset()
                moveTo(cx + 14f, cy)
                lineTo(cx - 8f, cy - 9f)
                lineTo(cx - 4f, cy)
                lineTo(cx - 8f, cy + 9f)
                close()
            }
            scope.drawPath(pointer, Color(0xEEFF1744), style = Fill)
            scope.drawPath(pointer, Color.White, style = Stroke(width = 1.8f))
        }
    }

    private fun drawDuelEnemyBaseExplosion(
        scope: DrawScope,
        camera: Camera3D,
        base: StageClearBaseVisual,
        width: Float,
        height: Float
    ) {
        val proj = camera.project(base.basePos, width, height) ?: return
        val t = base.explosionProgress.coerceIn(0f, 1f)
        val unit = (proj.scale / 20f).coerceIn(0.45f, 3.2f)
        val cx = proj.screenPos.x
        val cy = proj.screenPos.y

        // Fortified enemy bunker silhouette collapsing as explosion peaks
        val collapse = (1f - t * 0.45f).coerceIn(0.45f, 1f)
        val baseW = 78f * unit
        val baseH = 38f * unit * collapse
        scope.drawRoundRect(
            color = Color(0xFF263238).copy(alpha = (1f - t * 0.55f).coerceIn(0.2f, 1f)),
            topLeft = Offset(cx - baseW * 0.5f, cy - baseH * 0.5f),
            size = Size(baseW, baseH),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f * unit)
        )
        scope.drawRect(
            color = Color(0xFFFF5252).copy(alpha = (1f - t * 0.7f).coerceIn(0.15f, 0.9f)),
            topLeft = Offset(cx - baseW * 0.42f, cy - baseH * 0.35f),
            size = Size(baseW * 0.84f, 4f * unit)
        )

        // Expanding fiery shockwave rings + white-hot core blasts
        val shockR1 = (24f + t * 145f) * unit
        val shockR2 = (12f + (t * 1.15f).coerceAtMost(1f) * 105f) * unit
        val blastAlpha = (1f - t * 0.72f).coerceIn(0f, 1f)
        scope.drawCircle(
            color = Color(0xFFFF6D00).copy(alpha = blastAlpha * 0.75f),
            radius = shockR1,
            center = Offset(cx, cy),
            style = Stroke(width = (8f * unit * (1f - t * 0.5f)).coerceAtLeast(2f))
        )
        scope.drawCircle(
            color = Color(0xFFFFD600).copy(alpha = blastAlpha * 0.8f),
            radius = shockR2,
            center = Offset(cx, cy)
        )
        val offsets = arrayOf(
            Offset(-24f * unit * (0.4f + t), -10f * unit * (0.5f + t)),
            Offset(22f * unit * (0.4f + t), -16f * unit * (0.4f + t)),
            Offset(-12f * unit * (0.5f + t), 14f * unit * (0.4f + t)),
            Offset(18f * unit * (0.5f + t), 12f * unit * (0.4f + t))
        )
        offsets.forEachIndexed { idx, off ->
            val r = (18f + ((idx * 7 + 15) * (1f - t * 0.35f))) * unit * (0.65f + t * 0.6f)
            scope.drawCircle(
                color = (if (idx % 2 == 0) Color(0xFFFF3D00) else Color(0xFFFFC400)).copy(alpha = blastAlpha),
                radius = r.coerceAtLeast(4f),
                center = Offset(cx + off.x, cy + off.y)
            )
            scope.drawCircle(
                color = Color(0xFFFFFFFF).copy(alpha = (blastAlpha * 0.85f).coerceIn(0f, 1f)),
                radius = (r * 0.42f).coerceAtLeast(2f),
                center = Offset(cx + off.x, cy + off.y)
            )
        }
        // Rising smoke plume
        scope.drawCircle(
            color = Color(0xFF1C2331).copy(alpha = (0.65f * t).coerceIn(0f, 0.65f)),
            radius = (42f + t * 65f) * unit,
            center = Offset(cx, cy - t * 44f * unit)
        )
    }
}
