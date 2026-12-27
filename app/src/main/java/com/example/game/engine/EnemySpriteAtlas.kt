package com.example.game.engine

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.example.R
import com.example.game.model.EmpireType

/**
 * Holds decoded cheerful cartoon/anime 2D sprite assets for all four Empires'
 * aerial enemies (Attack Helicopter & Fighter Aircraft) and flagship Big Bosses.
 *
 * Uses a thread-safe density-keyed bitmap cache so repeated entries into Endless,
 * Player vs AI, and Global 1v1 Online avoid re-decoding 12 PNGs on the UI thread.
 */
class EnemySpriteAtlas(
    private val enemySprites: Map<Pair<EmpireType, EnemyCategory>, ImageBitmap>,
    private val bossSprites: Map<EmpireType, ImageBitmap>,
    private val backingBitmaps: List<Bitmap> = emptyList()
) {
    fun getEnemySprite(empire: EmpireType, category: EnemyCategory): ImageBitmap? =
        enemySprites[empire to category]

    fun getBossSprite(empire: EmpireType): ImageBitmap? =
        bossSprites[empire]

    fun getEndlessBossSprite(bossType: EndlessBossType, fallbackEmpire: EmpireType): ImageBitmap? =
        bossSprites[empireForEndlessBoss(bossType)] ?: bossSprites[fallbackEmpire]

    fun loadedEnemyCount(): Int = enemySprites.size

    fun loadedBossCount(): Int = bossSprites.size

    fun hasLiveBitmaps(): Boolean =
        backingBitmaps.all { !it.isRecycled }

    companion object {
        private data class CachedEntry(
            val densityDpi: Int,
            val atlas: EnemySpriteAtlas,
            val bitmaps: List<Bitmap>
        )

        private val cacheLock = Any()

        @Volatile
        private var cachedEntry: CachedEntry? = null

        @Volatile
        private var cacheHits: Int = 0

        @Volatile
        private var decodeCalls: Int = 0

        fun empireForEndlessBoss(bossType: EndlessBossType): EmpireType = when (bossType) {
            EndlessBossType.HEAVY_TANK_BOSS -> EmpireType.ORC
            EndlessBossType.WAR_HELICOPTER_BOSS -> EmpireType.DRAGON
            EndlessBossType.ELITE_MECH_SOLDIER_BOSS -> EmpireType.HUMAN
            EndlessBossType.HEAVY_AIRCRAFT_BOSS -> EmpireType.ALIEN
        }

        val ENEMY_DRAWABLE_IDS: Map<Pair<EmpireType, EnemyCategory>, Int> = mapOf(
            (EmpireType.DRAGON to EnemyCategory.ATTACK_HELICOPTER) to R.drawable.img_enemy_dragon_heli,
            (EmpireType.DRAGON to EnemyCategory.FIGHTER_AIRCRAFT) to R.drawable.img_enemy_dragon_jet,
            (EmpireType.ALIEN to EnemyCategory.ATTACK_HELICOPTER) to R.drawable.img_enemy_alien_heli,
            (EmpireType.ALIEN to EnemyCategory.FIGHTER_AIRCRAFT) to R.drawable.img_enemy_alien_jet,
            (EmpireType.ORC to EnemyCategory.ATTACK_HELICOPTER) to R.drawable.img_enemy_orc_heli,
            (EmpireType.ORC to EnemyCategory.FIGHTER_AIRCRAFT) to R.drawable.img_enemy_orc_jet,
            (EmpireType.HUMAN to EnemyCategory.ATTACK_HELICOPTER) to R.drawable.img_enemy_human_heli,
            (EmpireType.HUMAN to EnemyCategory.FIGHTER_AIRCRAFT) to R.drawable.img_enemy_human_jet
        )

        val BOSS_DRAWABLE_IDS: Map<EmpireType, Int> = mapOf(
            EmpireType.DRAGON to R.drawable.img_boss_dragon,
            EmpireType.ALIEN to R.drawable.img_boss_alien,
            EmpireType.ORC to R.drawable.img_boss_orc,
            EmpireType.HUMAN to R.drawable.img_boss_human
        )

        fun fromResources(resources: Resources): EnemySpriteAtlas {
            val densityDpi = runCatching { resources.displayMetrics?.densityDpi ?: 0 }.getOrDefault(0)
            cachedEntry?.let { existing ->
                if (existing.densityDpi == densityDpi && existing.bitmaps.all { !it.isRecycled }) {
                    cacheHits++
                    return existing.atlas
                }
            }
            return synchronized(cacheLock) {
                cachedEntry?.let { existing ->
                    if (existing.densityDpi == densityDpi && existing.bitmaps.all { !it.isRecycled }) {
                        cacheHits++
                        return@synchronized existing.atlas
                    }
                }
                val atlas = decodeAtlas(resources)
                cachedEntry = CachedEntry(
                    densityDpi = densityDpi,
                    atlas = atlas,
                    bitmaps = atlas.backingBitmaps
                )
                atlas
            }
        }

        /**
         * Clears the shared atlas cache. Defaults to [recycleBitmaps] = false so any
         * in-flight Canvas frame referencing the previous atlas stays crash-free and
         * unused bitmaps are reclaimed safely by GC.
         */
        fun clearCache(recycleBitmaps: Boolean = false) {
            val evicted = synchronized(cacheLock) {
                cachedEntry.also { cachedEntry = null }
            }
            if (recycleBitmaps && evicted != null) {
                for (bmp in evicted.bitmaps) {
                    if (!bmp.isRecycled) {
                        bmp.recycle()
                    }
                }
            }
        }

        internal fun isCached(): Boolean =
            cachedEntry?.let { it.bitmaps.all { bmp -> !bmp.isRecycled } } ?: false

        internal fun cacheHitCount(): Int = cacheHits

        internal fun decodeCount(): Int = decodeCalls

        internal fun resetStatsForTest() {
            synchronized(cacheLock) {
                cachedEntry = null
                cacheHits = 0
                decodeCalls = 0
            }
        }

        private fun decodeAtlas(resources: Resources): EnemySpriteAtlas {
            decodeCalls++
            val trackedBitmaps = ArrayList<Bitmap>(ENEMY_DRAWABLE_IDS.size + BOSS_DRAWABLE_IDS.size)
            val enemies = buildMap {
                for ((key, resId) in ENEMY_DRAWABLE_IDS) {
                    decodeBitmap(resources, resId)?.let { bmp ->
                        trackedBitmaps.add(bmp)
                        put(key, bmp.asImageBitmap())
                    }
                }
            }
            val bosses = buildMap {
                for ((empire, resId) in BOSS_DRAWABLE_IDS) {
                    decodeBitmap(resources, resId)?.let { bmp ->
                        trackedBitmaps.add(bmp)
                        put(empire, bmp.asImageBitmap())
                    }
                }
            }
            return EnemySpriteAtlas(enemies, bosses, trackedBitmaps)
        }

        private fun decodeBitmap(resources: Resources, @DrawableRes resId: Int): Bitmap? {
            return runCatching {
                val options = BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeResource(resources, resId, options)
            }.getOrNull()
        }
    }
}
