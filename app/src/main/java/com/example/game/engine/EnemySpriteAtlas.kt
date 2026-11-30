package com.example.game.engine

import android.content.res.Resources
import android.graphics.BitmapFactory
import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.example.R
import com.example.game.model.EmpireType

/**
 * Holds decoded cheerful cartoon/anime 2D sprite assets for all four Empires'
 * aerial enemies (Attack Helicopter & Fighter Aircraft) and flagship Big Bosses.
 */
class EnemySpriteAtlas(
    private val enemySprites: Map<Pair<EmpireType, EnemyCategory>, ImageBitmap>,
    private val bossSprites: Map<EmpireType, ImageBitmap>
) {
    fun getEnemySprite(empire: EmpireType, category: EnemyCategory): ImageBitmap? =
        enemySprites[empire to category]

    fun getBossSprite(empire: EmpireType): ImageBitmap? =
        bossSprites[empire]

    fun getEndlessBossSprite(bossType: EndlessBossType, fallbackEmpire: EmpireType): ImageBitmap? =
        bossSprites[empireForEndlessBoss(bossType)] ?: bossSprites[fallbackEmpire]

    fun loadedEnemyCount(): Int = enemySprites.size

    fun loadedBossCount(): Int = bossSprites.size

    companion object {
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
            val enemies = buildMap {
                for ((key, resId) in ENEMY_DRAWABLE_IDS) {
                    decodeSprite(resources, resId)?.let { put(key, it) }
                }
            }
            val bosses = buildMap {
                for ((empire, resId) in BOSS_DRAWABLE_IDS) {
                    decodeSprite(resources, resId)?.let { put(empire, it) }
                }
            }
            return EnemySpriteAtlas(enemies, bosses)
        }

        private fun decodeSprite(resources: Resources, @DrawableRes resId: Int): ImageBitmap? {
            return runCatching {
                val options = BitmapFactory.Options().apply {
                    inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeResource(resources, resId, options)?.asImageBitmap()
            }.getOrNull()
        }
    }
}
