package com.example.game.duel.online

import com.example.game.duel.ai.DuelAiDifficulty
import com.example.game.duel.model.DuelConfig
import com.example.game.duel.model.DuelMatchStatus
import com.example.game.duel.model.DuelOutcome
import com.example.game.duel.model.DuelPilotState
import com.example.game.duel.model.DuelProjectile
import com.example.game.duel.model.DuelProjectileKind
import com.example.game.duel.model.DuelStatBalanceMode
import com.example.game.duel.model.DuelStateSnapshot
import com.example.game.duel.model.DuelWinReason
import com.example.game.duel.model.PilotSlot
import com.example.game.engine.Vector3D
import com.example.game.model.EmpireType
import com.example.game.model.HelicopterClass
import com.example.game.model.HelicopterSkin
import com.example.game.model.HelicopterUpgrades
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Protocol v1 + Compact Snapshot v2 contract mirroring online-server/src/network/Protocol.ts
 * and online-server/src/network/SnapshotCodec.ts.
 *
 * Security invariants:
 * - Client never sends authoritative state fields (hp, damage, position, velocity, hitConfirm, winner).
 * - Incoming compact snapshots are strictly validated for schema version, tuple length, finite numbers,
 *   and enum bounds before reaching the renderer.
 */
object OnlineProtocol {
    const val PROTOCOL_VERSION = 1
    const val SNAPSHOT_ENCODING_VERSION = 2
    const val COMPACT_SNAPSHOT_ENCODING = "c2"
    const val MAX_PROJECTILES_PER_SNAPSHOT = 512

    val PROJECTILE_KINDS: Array<DuelProjectileKind> = arrayOf(
        DuelProjectileKind.AUTOCANNON,
        DuelProjectileKind.PLASMA_OVERDRIVE,
        DuelProjectileKind.MRL_ROCKET,
        DuelProjectileKind.GUIDED_MISSILE
    )

    val WIN_REASONS: Array<DuelWinReason> = arrayOf(
        DuelWinReason.OPPONENT_DESTROYED,
        DuelWinReason.TIME_EXPIRED_HIGHER_HP,
        DuelWinReason.TIE_DRAW,
        DuelWinReason.FORFEIT
    )

    private val FORBIDDEN_INPUT_KEYS = setOf(
        "hp", "health", "armor", "shield", "damage", "kills", "winner", "result",
        "x", "y", "z", "vx", "vy", "vz", "velocity", "position", "hitConfirm",
        "lockedTarget", "flareActive", "cooldown", "uid"
    )

    fun newMessageId(prefix: String = "cli"): String =
        "$prefix-${UUID.randomUUID().toString().take(12)}"

    fun encodeAuth(idToken: String, reconnectMatchId: String? = null): String {
        val obj = JSONObject()
            .put("protocolVersion", PROTOCOL_VERSION)
            .put("type", "AUTH")
            .put("messageId", newMessageId("auth"))
            .put("idToken", idToken)
        if (!reconnectMatchId.isNullOrBlank()) {
            obj.put("reconnectMatchId", reconnectMatchId)
        }
        return obj.toString()
    }

    fun encodeQueueJoin(loadout: OnlinePilotLoadout): String {
        val loadoutObj = JSONObject()
            .put("helicopterClass", loadout.helicopterClass.name)
            .put("empire", loadout.empire.name)
            .put("balanceMode", loadout.balanceMode.name)
        return JSONObject()
            .put("protocolVersion", PROTOCOL_VERSION)
            .put("type", "QUEUE_JOIN")
            .put("messageId", newMessageId("qj"))
            .put("loadout", loadoutObj)
            .toString()
    }

    fun encodeQueueCancel(): String =
        JSONObject()
            .put("protocolVersion", PROTOCOL_VERSION)
            .put("type", "QUEUE_CANCEL")
            .put("messageId", newMessageId("qc"))
            .toString()

    fun encodePlayerReady(matchId: String, ready: Boolean = true): String =
        JSONObject()
            .put("protocolVersion", PROTOCOL_VERSION)
            .put("type", "PLAYER_READY")
            .put("messageId", newMessageId("rdy"))
            .put("matchId", matchId)
            .put("ready", ready)
            .toString()

    fun encodePlayerInput(
        matchId: String,
        sequence: Long,
        input: OnlinePlayerInput
    ): String {
        val moveX = if (input.moveX.isFinite()) input.moveX.coerceIn(-1f, 1f).toDouble() else 0.0
        val moveY = if (input.moveY.isFinite()) input.moveY.coerceIn(-1f, 1f).toDouble() else 0.0
        val inputObj = JSONObject()
            .put("moveX", moveX)
            .put("moveY", moveY)
            .put("firePrimary", input.firePrimary)
            .put("fireRocket", input.fireRocket)
            .put("fireMissile", input.fireMissile)
            .put("deployFlare", input.deployFlare)
            .put("clientTick", input.clientTick.coerceAtLeast(0L))

        val keys = inputObj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            check(k !in FORBIDDEN_INPUT_KEYS) { "Forbidden input field: $k" }
        }

        return JSONObject()
            .put("protocolVersion", PROTOCOL_VERSION)
            .put("type", "PLAYER_INPUT")
            .put("messageId", newMessageId("in"))
            .put("matchId", matchId)
            .put("sequence", sequence.coerceAtLeast(0L))
            .put("input", inputObj)
            .toString()
    }

    fun encodePing(clientTimeMs: Long): String =
        JSONObject()
            .put("protocolVersion", PROTOCOL_VERSION)
            .put("type", "PING")
            .put("messageId", newMessageId("ping"))
            .put("clientTimeMs", clientTimeMs)
            .toString()

    sealed class ParseResult {
        data class Ok(val message: OnlineServerMessage) : ParseResult()
        data class Invalid(val reason: String) : ParseResult()
    }

    fun parseServerMessage(rawJson: String): ParseResult {
        if (rawJson.isBlank()) return ParseResult.Invalid("Empty message.")
        val obj = try {
            JSONObject(rawJson)
        } catch (t: Throwable) {
            return ParseResult.Invalid("Malformed JSON payload.")
        }

        val protoVersion = obj.optInt("protocolVersion", -1)
        if (protoVersion != PROTOCOL_VERSION) {
            return ParseResult.Invalid("Unsupported protocolVersion: $protoVersion")
        }

        val type = obj.optString("type", "")
        val messageId = obj.optString("messageId", "")
        val serverTimeMs = obj.optLong("serverTimeMs", 0L)
        if (type.isBlank() || messageId.isBlank()) {
            return ParseResult.Invalid("Missing type or messageId.")
        }

        return when (type) {
            "AUTH_SUCCESS" -> {
                val uid = obj.optString("uid", "")
                val displayName = obj.optString("displayName", "Pilot")
                if (uid.isBlank()) return ParseResult.Invalid("AUTH_SUCCESS missing uid.")
                val reconnectedMatchId = if (obj.isNull("reconnectedMatchId")) {
                    null
                } else {
                    obj.optString("reconnectedMatchId", "").ifBlank { null }
                }
                ParseResult.Ok(
                    OnlineServerMessage.AuthSuccess(
                        uid = uid,
                        displayName = displayName,
                        reconnectedMatchId = reconnectedMatchId,
                        serverTimeMs = serverTimeMs
                    )
                )
            }

            "AUTH_FAILED" -> ParseResult.Ok(
                OnlineServerMessage.AuthFailed(
                    code = obj.optString("code", "AUTH_FAILED"),
                    reason = obj.optString("reason", "Authentication failed."),
                    serverTimeMs = serverTimeMs
                )
            )

            "QUEUE_JOINED" -> ParseResult.Ok(
                OnlineServerMessage.QueueJoined(
                    queuePosition = obj.optInt("queuePosition", 1).coerceAtLeast(1),
                    aiFallbackAfterSec = obj.optInt("aiFallbackAfterSec", 25).coerceAtLeast(1),
                    matchmakingTimeoutSec = obj.optInt("matchmakingTimeoutSec", 60).coerceAtLeast(5),
                    serverTimeMs = serverTimeMs
                )
            )

            "MATCH_FOUND" -> parseMatchFound(obj, serverTimeMs)
            "MATCH_ASSIGNED" -> parseMatchAssigned(obj, serverTimeMs)

            "COUNTDOWN" -> {
                val matchId = obj.optString("matchId", "")
                if (matchId.isBlank()) return ParseResult.Invalid("COUNTDOWN missing matchId.")
                val secs = obj.optDouble("secondsRemaining", Double.NaN)
                if (!secs.isFinite() || secs < 0.0) return ParseResult.Invalid("Invalid countdown seconds.")
                ParseResult.Ok(
                    OnlineServerMessage.Countdown(
                        matchId = matchId,
                        secondsRemaining = secs.toFloat(),
                        serverTimeMs = serverTimeMs
                    )
                )
            }

            "MATCH_START" -> {
                val matchId = obj.optString("matchId", "")
                if (matchId.isBlank()) return ParseResult.Invalid("MATCH_START missing matchId.")
                ParseResult.Ok(
                    OnlineServerMessage.MatchStart(
                        matchId = matchId,
                        matchDurationSec = obj.optDouble("matchDurationSec", 180.0).toFloat().coerceAtLeast(1f),
                        simulationReady = obj.optBoolean("simulationReady", false),
                        serverTimeMs = serverTimeMs
                    )
                )
            }

            "STATE_SNAPSHOT" -> parseCompactSnapshot(obj, serverTimeMs)

            "OPPONENT_DISCONNECTED" -> {
                val matchId = obj.optString("matchId", "")
                if (matchId.isBlank()) return ParseResult.Invalid("OPPONENT_DISCONNECTED missing matchId.")
                ParseResult.Ok(
                    OnlineServerMessage.OpponentDisconnected(
                        matchId = matchId,
                        gracePeriodSec = obj.optInt("gracePeriodSec", 20).coerceAtLeast(0),
                        expiresAtServerMs = obj.optLong("expiresAtServerMs", 0L),
                        serverTimeMs = serverTimeMs
                    )
                )
            }

            "OPPONENT_RECONNECTING" -> {
                val matchId = obj.optString("matchId", "")
                if (matchId.isBlank()) return ParseResult.Invalid("OPPONENT_RECONNECTING missing matchId.")
                ParseResult.Ok(
                    OnlineServerMessage.OpponentReconnecting(
                        matchId = matchId,
                        remainingGraceSec = obj.optInt("remainingGraceSec", 0).coerceAtLeast(0),
                        serverTimeMs = serverTimeMs
                    )
                )
            }

            "OPPONENT_RECONNECTED" -> {
                val matchId = obj.optString("matchId", "")
                if (matchId.isBlank()) return ParseResult.Invalid("OPPONENT_RECONNECTED missing matchId.")
                ParseResult.Ok(
                    OnlineServerMessage.OpponentReconnected(
                        matchId = matchId,
                        serverTimeMs = serverTimeMs
                    )
                )
            }

            "MATCH_RESULT" -> parseMatchResult(obj, serverTimeMs)

            "PONG" -> ParseResult.Ok(
                OnlineServerMessage.Pong(
                    clientTimeMs = obj.optLong("clientTimeMs", 0L),
                    serverTimeMs = serverTimeMs
                )
            )

            "ERROR" -> ParseResult.Ok(
                OnlineServerMessage.ServerError(
                    code = obj.optString("code", "INTERNAL_ERROR"),
                    message = obj.optString("message", "Server error."),
                    matchId = obj.optString("matchId", "").ifBlank { null },
                    serverTimeMs = serverTimeMs
                )
            )

            else -> ParseResult.Invalid("Unknown message type: $type")
        }
    }

    private fun parseLoadout(obj: JSONObject?): OnlinePilotLoadout? {
        if (obj == null) return null
        val helo = parseEnum<HelicopterClass>(obj.optString("helicopterClass", "")) ?: return null
        val empire = parseEnum<EmpireType>(obj.optString("empire", "")) ?: return null
        val mode = parseEnum<DuelStatBalanceMode>(obj.optString("balanceMode", "")) ?: return null
        return OnlinePilotLoadout(helicopterClass = helo, empire = empire, balanceMode = mode)
    }

    private fun parseMatchFound(obj: JSONObject, serverTimeMs: Long): ParseResult {
        val matchId = obj.optString("matchId", "")
        val oppObj = obj.optJSONObject("opponent")
        if (matchId.isBlank() || oppObj == null) {
            return ParseResult.Invalid("MATCH_FOUND missing matchId or opponent.")
        }
        val loadout = parseLoadout(oppObj.optJSONObject("loadout"))
            ?: return ParseResult.Invalid("MATCH_FOUND has invalid opponent loadout.")
        val isAi = obj.optBoolean("isAiOpponent", false) || oppObj.optBoolean("isAiOpponent", false)
        val oppType = obj.optString("opponentType", if (isAi) "AI_FALLBACK" else "HUMAN")
        val aiDiff = if (isAi) {
            parseEnum<DuelAiDifficulty>(oppObj.optString("aiDifficulty", "VETERAN")) ?: DuelAiDifficulty.VETERAN
        } else {
            null
        }
        return ParseResult.Ok(
            OnlineServerMessage.MatchFound(
                matchId = matchId,
                isAiOpponent = isAi,
                opponentType = oppType,
                readyTimeoutSec = obj.optInt("readyTimeoutSec", 15).coerceAtLeast(1),
                opponent = OnlineOpponentSummary(
                    displayName = oppObj.optString("displayName", if (isAi) "AI Pilot" else "Challenger"),
                    isAiOpponent = isAi,
                    opponentType = oppType,
                    aiDifficulty = aiDiff,
                    loadout = loadout
                ),
                serverTimeMs = serverTimeMs
            )
        )
    }

    private fun parseMatchAssigned(obj: JSONObject, serverTimeMs: Long): ParseResult {
        val matchId = obj.optString("matchId", "")
        val slot = parseEnum<PilotSlot>(obj.optString("localSlot", ""))
        if (matchId.isBlank() || slot == null) {
            return ParseResult.Invalid("MATCH_ASSIGNED missing matchId or valid localSlot.")
        }
        val isAi = obj.optBoolean("isAiOpponent", false)
        return ParseResult.Ok(
            OnlineServerMessage.MatchAssigned(
                matchId = matchId,
                localSlot = slot,
                opponentType = obj.optString("opponentType", if (isAi) "AI_FALLBACK" else "HUMAN"),
                isAiOpponent = isAi,
                enforceAiStandoff = obj.optBoolean("enforceAiStandoff", isAi),
                aiMinSeparationDistance = obj.optDouble("aiMinSeparationDistance", 108.0).toFloat()
                    .coerceAtLeast(DuelConfig.MIN_AI_SEPARATION_FLOOR),
                endlessArena = obj.optBoolean("endlessArena", true),
                countdownSec = obj.optDouble("countdownSec", 5.0).toFloat().coerceAtLeast(0f),
                matchDurationSec = obj.optDouble("matchDurationSec", 180.0).toFloat().coerceAtLeast(1f),
                simulationReady = obj.optBoolean("simulationReady", false),
                serverTimeMs = serverTimeMs
            )
        )
    }

    private fun parseMatchResult(obj: JSONObject, serverTimeMs: Long): ParseResult {
        val matchId = obj.optString("matchId", "")
        if (matchId.isBlank()) return ParseResult.Invalid("MATCH_RESULT missing matchId.")
        val winnerUid = if (obj.isNull("winnerUid")) null else obj.optString("winnerUid", "").ifBlank { null }
        val loserUid = if (obj.isNull("loserUid")) null else obj.optString("loserUid", "").ifBlank { null }
        val winnerSlot = if (obj.isNull("winnerSlot")) {
            null
        } else {
            parseEnum<PilotSlot>(obj.optString("winnerSlot", ""))
        }
        val reason = parseEnum<DuelWinReason>(obj.optString("reason", ""))
            ?: return ParseResult.Invalid("MATCH_RESULT invalid reason.")
        return ParseResult.Ok(
            OnlineServerMessage.MatchResult(
                matchId = matchId,
                winnerUid = winnerUid,
                loserUid = loserUid,
                winnerSlot = winnerSlot,
                isDraw = obj.optBoolean("isDraw", false),
                isAiOpponent = obj.optBoolean("isAiOpponent", false),
                reason = reason,
                serverTimeMs = serverTimeMs
            )
        )
    }

    private fun parseCompactSnapshot(obj: JSONObject, serverTimeMs: Long): ParseResult {
        val sv = obj.optInt("sv", -1)
        val enc = obj.optString("enc", "")
        if (sv != SNAPSHOT_ENCODING_VERSION || enc != COMPACT_SNAPSHOT_ENCODING) {
            return ParseResult.Invalid("Unsupported snapshot encoding (sv=$sv, enc=$enc).")
        }
        val matchId = obj.optString("matchId", "")
        if (matchId.isBlank()) return ParseResult.Invalid("STATE_SNAPSHOT missing matchId.")

        val tick = obj.optLong("tick", -1L)
        if (tick < 0L) return ParseResult.Invalid("STATE_SNAPSHOT invalid tick.")

        val status = parseEnum<DuelMatchStatus>(obj.optString("status", ""))
            ?: return ParseResult.Invalid("STATE_SNAPSHOT invalid status.")

        val rem = obj.optDouble("rem", Double.NaN)
        if (!rem.isFinite() || rem < 0.0) return ParseResult.Invalid("STATE_SNAPSHOT invalid rem.")

        val authBit = obj.optInt("auth", -1)
        if (authBit != 0 && authBit != 1) return ParseResult.Invalid("STATE_SNAPSHOT invalid auth bit.")
        if (serverTimeMs <= 0L) return ParseResult.Invalid("STATE_SNAPSHOT invalid serverTimeMs.")

        val p1Arr = obj.optJSONArray("p1") ?: return ParseResult.Invalid("STATE_SNAPSHOT missing p1 tuple.")
        val p2Arr = obj.optJSONArray("p2") ?: return ParseResult.Invalid("STATE_SNAPSHOT missing p2 tuple.")
        val p1 = decodePilotTuple(p1Arr, PilotSlot.PLAYER_1)
            ?: return ParseResult.Invalid("STATE_SNAPSHOT invalid p1 tuple.")
        val p2 = decodePilotTuple(p2Arr, PilotSlot.PLAYER_2)
            ?: return ParseResult.Invalid("STATE_SNAPSHOT invalid p2 tuple.")

        val prArr = obj.optJSONArray("pr") ?: return ParseResult.Invalid("STATE_SNAPSHOT missing pr array.")
        if (prArr.length() > MAX_PROJECTILES_PER_SNAPSHOT) {
            return ParseResult.Invalid("STATE_SNAPSHOT exceeded projectile safety limit.")
        }
        val projectiles = ArrayList<OnlineProjectileSnapshot>(prArr.length())
        for (i in 0 until prArr.length()) {
            val tuple = prArr.optJSONArray(i)
                ?: return ParseResult.Invalid("STATE_SNAPSHOT pr[$i] is not a tuple array.")
            val decoded = decodeProjectileTuple(tuple)
                ?: return ParseResult.Invalid("STATE_SNAPSHOT pr[$i] is invalid.")
            projectiles.add(decoded)
        }

        val outcome: OnlineOutcomeSummary? = if (obj.isNull("out")) {
            null
        } else {
            val outArr = obj.optJSONArray("out")
                ?: return ParseResult.Invalid("STATE_SNAPSHOT invalid out tuple.")
            if (outArr.length() != 3) return ParseResult.Invalid("STATE_SNAPSHOT out tuple length != 3.")
            val wIdx = outArr.optInt(0, -99)
            val drawBit = outArr.optInt(1, -1)
            val reasonIdx = outArr.optInt(2, -1)
            if ((wIdx != -1 && wIdx != 0 && wIdx != 1) || (drawBit != 0 && drawBit != 1)) {
                return ParseResult.Invalid("STATE_SNAPSHOT invalid outcome winner/draw bits.")
            }
            if (reasonIdx !in WIN_REASONS.indices) {
                return ParseResult.Invalid("STATE_SNAPSHOT invalid outcome reasonIdx.")
            }
            OnlineOutcomeSummary(
                winnerSlot = decodeOptionalSlot(wIdx),
                isDraw = drawBit == 1,
                reason = WIN_REASONS[reasonIdx]
            )
        }

        return ParseResult.Ok(
            OnlineServerMessage.StateSnapshot(
                matchId = matchId,
                tick = tick,
                status = status,
                remainingTimeSec = rem.toFloat(),
                simulationAuthoritative = authBit == 1,
                player1 = p1,
                player2 = p2,
                projectiles = projectiles,
                outcome = outcome,
                serverTimeMs = serverTimeMs
            )
        )
    }

    private fun decodePilotTuple(arr: JSONArray, expectedSlot: PilotSlot): OnlinePilotSnapshot? {
        if (arr.length() != 28) return null
        val values = DoubleArray(28)
        for (i in 0 until 28) {
            val d = arr.optDouble(i, Double.NaN)
            if (!d.isFinite()) return null
            values[i] = d
        }
        val slot = decodeOptionalSlot(values[0].toInt())
        if (slot != expectedSlot || values[0] != values[0].toInt().toDouble()) return null

        val aliveBit = values[15]
        val isAiBit = values[16]
        val flareActBit = values[22]
        val nextMlBit = values[24]
        if (!isBit(aliveBit) || !isBit(isAiBit) || !isBit(flareActBit) || !isBit(nextMlBit)) return null

        val lockedRaw = values[26]
        if (lockedRaw != -1.0 && lockedRaw != 0.0 && lockedRaw != 1.0) return null

        // Enforce basic durability sanity bounds
        if (values[10] <= 0.0 || values[9] < 0.0 || values[11] < 0.0 || values[12] < 0.0 || values[13] < 0.0 || values[14] < 0.0) {
            return null
        }

        return OnlinePilotSnapshot(
            slot = slot,
            x = values[1].toFloat(),
            y = values[2].toFloat(),
            z = values[3].toFloat(),
            vx = values[4].toFloat(),
            vy = values[5].toFloat(),
            headingAngle = values[6].toFloat(),
            rollAngle = values[7].toFloat(),
            pitchAngle = values[8].toFloat(),
            hp = values[9].toFloat(),
            maxHp = values[10].toFloat(),
            armor = values[11].toFloat(),
            maxArmor = values[12].toFloat(),
            shield = values[13].toFloat(),
            maxShield = values[14].toFloat(),
            alive = aliveBit == 1.0,
            isAi = isAiBit == 1.0,
            rocketAmmo = values[17].toInt().coerceAtLeast(0),
            missileAmmo = values[18].toInt().coerceAtLeast(0),
            rocketCd = values[19].toFloat().coerceAtLeast(0f),
            missileCd = values[20].toFloat().coerceAtLeast(0f),
            flareCd = values[21].toFloat().coerceAtLeast(0f),
            flareActive = flareActBit == 1.0,
            flareTimer = values[23].toFloat().coerceAtLeast(0f),
            nextMissileLeft = nextMlBit == 1.0,
            lockProgress = values[25].toFloat().coerceIn(0f, 1f),
            lockedTargetSlot = decodeOptionalSlot(lockedRaw.toInt()),
            lastAckSequence = values[27].toLong()
        )
    }

    private fun decodeProjectileTuple(arr: JSONArray): OnlineProjectileSnapshot? {
        if (arr.length() != 10) return null
        val values = DoubleArray(10)
        for (i in 0 until 10) {
            val d = arr.optDouble(i, Double.NaN)
            if (!d.isFinite()) return null
            values[i] = d
        }
        val ownerSlot = decodeOptionalSlot(values[1].toInt()) ?: return null
        if (values[1] != values[1].toInt().toDouble()) return null
        val kindIdx = values[2].toInt()
        if (values[2] != kindIdx.toDouble() || kindIdx !in PROJECTILE_KINDS.indices) return null
        val targetRaw = values[9]
        if (targetRaw != -1.0 && targetRaw != 0.0 && targetRaw != 1.0) return null

        return OnlineProjectileSnapshot(
            id = values[0].toLong(),
            ownerSlot = ownerSlot,
            kind = PROJECTILE_KINDS[kindIdx],
            x = values[3].toFloat(),
            y = values[4].toFloat(),
            z = values[5].toFloat(),
            vx = values[6].toFloat(),
            vy = values[7].toFloat(),
            vz = values[8].toFloat(),
            targetSlot = decodeOptionalSlot(targetRaw.toInt())
        )
    }

    private fun isBit(v: Double): Boolean = v == 0.0 || v == 1.0

    private fun decodeOptionalSlot(idx: Int): PilotSlot? = when (idx) {
        0 -> PilotSlot.PLAYER_1
        1 -> PilotSlot.PLAYER_2
        else -> null
    }

    private inline fun <reified T : Enum<T>> parseEnum(raw: String): T? {
        if (raw.isBlank()) return null
        return enumValues<T>().firstOrNull { it.name == raw }
    }
}

data class OnlinePilotLoadout(
    val helicopterClass: HelicopterClass,
    val empire: EmpireType,
    val balanceMode: DuelStatBalanceMode
)

data class OnlineOpponentSummary(
    val displayName: String,
    val isAiOpponent: Boolean,
    val opponentType: String,
    val aiDifficulty: DuelAiDifficulty?,
    val loadout: OnlinePilotLoadout
)

data class OnlinePlayerInput(
    val moveX: Float = 0f,
    val moveY: Float = 0f,
    val firePrimary: Boolean = false,
    val fireRocket: Boolean = false,
    val fireMissile: Boolean = false,
    val deployFlare: Boolean = false,
    val clientTick: Long = 0L
)

data class OnlineProjectileSnapshot(
    val id: Long,
    val ownerSlot: PilotSlot,
    val kind: DuelProjectileKind,
    val x: Float,
    val y: Float,
    val z: Float,
    val vx: Float,
    val vy: Float,
    val vz: Float,
    val targetSlot: PilotSlot?
)

data class OnlinePilotSnapshot(
    val slot: PilotSlot,
    val x: Float,
    val y: Float,
    val z: Float,
    val vx: Float,
    val vy: Float,
    val headingAngle: Float,
    val rollAngle: Float,
    val pitchAngle: Float,
    val hp: Float,
    val maxHp: Float,
    val armor: Float,
    val maxArmor: Float,
    val shield: Float,
    val maxShield: Float,
    val alive: Boolean,
    val isAi: Boolean,
    val rocketAmmo: Int,
    val missileAmmo: Int,
    val rocketCd: Float,
    val missileCd: Float,
    val flareCd: Float,
    val flareActive: Boolean,
    val flareTimer: Float,
    val nextMissileLeft: Boolean,
    val lockProgress: Float,
    val lockedTargetSlot: PilotSlot?,
    val lastAckSequence: Long
)

data class OnlineOutcomeSummary(
    val winnerSlot: PilotSlot?,
    val isDraw: Boolean,
    val reason: DuelWinReason
)

sealed class OnlineServerMessage {
    data class AuthSuccess(
        val uid: String,
        val displayName: String,
        val reconnectedMatchId: String?,
        val serverTimeMs: Long
    ) : OnlineServerMessage()

    data class AuthFailed(
        val code: String,
        val reason: String,
        val serverTimeMs: Long
    ) : OnlineServerMessage()

    data class QueueJoined(
        val queuePosition: Int,
        val aiFallbackAfterSec: Int,
        val matchmakingTimeoutSec: Int,
        val serverTimeMs: Long
    ) : OnlineServerMessage()

    data class MatchFound(
        val matchId: String,
        val isAiOpponent: Boolean,
        val opponentType: String,
        val readyTimeoutSec: Int,
        val opponent: OnlineOpponentSummary,
        val serverTimeMs: Long
    ) : OnlineServerMessage()

    data class MatchAssigned(
        val matchId: String,
        val localSlot: PilotSlot,
        val opponentType: String,
        val isAiOpponent: Boolean,
        val enforceAiStandoff: Boolean,
        val aiMinSeparationDistance: Float,
        val endlessArena: Boolean,
        val countdownSec: Float,
        val matchDurationSec: Float,
        val simulationReady: Boolean,
        val serverTimeMs: Long
    ) : OnlineServerMessage()

    data class Countdown(
        val matchId: String,
        val secondsRemaining: Float,
        val serverTimeMs: Long
    ) : OnlineServerMessage()

    data class MatchStart(
        val matchId: String,
        val matchDurationSec: Float,
        val simulationReady: Boolean,
        val serverTimeMs: Long
    ) : OnlineServerMessage()

    data class StateSnapshot(
        val matchId: String,
        val tick: Long,
        val status: DuelMatchStatus,
        val remainingTimeSec: Float,
        val simulationAuthoritative: Boolean,
        val player1: OnlinePilotSnapshot,
        val player2: OnlinePilotSnapshot,
        val projectiles: List<OnlineProjectileSnapshot>,
        val outcome: OnlineOutcomeSummary?,
        val serverTimeMs: Long
    ) : OnlineServerMessage()

    data class OpponentDisconnected(
        val matchId: String,
        val gracePeriodSec: Int,
        val expiresAtServerMs: Long,
        val serverTimeMs: Long
    ) : OnlineServerMessage()

    data class OpponentReconnecting(
        val matchId: String,
        val remainingGraceSec: Int,
        val serverTimeMs: Long
    ) : OnlineServerMessage()

    data class OpponentReconnected(
        val matchId: String,
        val serverTimeMs: Long
    ) : OnlineServerMessage()

    data class MatchResult(
        val matchId: String,
        val winnerUid: String?,
        val loserUid: String?,
        val winnerSlot: PilotSlot?,
        val isDraw: Boolean,
        val isAiOpponent: Boolean,
        val reason: DuelWinReason,
        val serverTimeMs: Long
    ) : OnlineServerMessage()

    data class Pong(
        val clientTimeMs: Long,
        val serverTimeMs: Long
    ) : OnlineServerMessage()

    data class ServerError(
        val code: String,
        val message: String,
        val matchId: String?,
        val serverTimeMs: Long
    ) : OnlineServerMessage()
}

/**
 * Pure visual projection mapper converting a server-authoritative OnlineServerMessage.StateSnapshot
 * into a DuelStateSnapshot consumable by the existing Renderer3D.renderDuel and DuelHudOverlay.
 * Does NOT run any local damage, collision, cooldown, or outcome logic.
 */
object OnlineSnapshotMapper {
    fun toDuelStateSnapshot(
        snap: OnlineServerMessage.StateSnapshot,
        p1Callsign: String,
        p2Callsign: String,
        p1Class: HelicopterClass,
        p2Class: HelicopterClass,
        p1Skin: HelicopterSkin,
        p2Skin: HelicopterSkin = HelicopterSkin.TACTICAL_BLACK,
        elapsedMatchSec: Float,
        countdownRemainingSec: Float = 0f,
        interpP1Pos: Vector3D? = null,
        interpP2Pos: Vector3D? = null
    ): DuelStateSnapshot {
        val p1Id = "slot_p1"
        val p2Id = "slot_p2"

        val p1State = toPilotState(
            p = snap.player1,
            pilotId = p1Id,
            opponentId = p2Id,
            callsign = p1Callsign,
            heloClass = p1Class,
            skin = p1Skin,
            overridePos = interpP1Pos,
            rotorSpin = elapsedMatchSec * 36f
        )
        val p2State = toPilotState(
            p = snap.player2,
            pilotId = p2Id,
            opponentId = p1Id,
            callsign = p2Callsign,
            heloClass = p2Class,
            skin = p2Skin,
            overridePos = interpP2Pos,
            rotorSpin = elapsedMatchSec * 36f
        )

        val projectiles = snap.projectiles.map { proj ->
            val ownerId = if (proj.ownerSlot == PilotSlot.PLAYER_1) p1Id else p2Id
            val targetId = when (proj.targetSlot) {
                PilotSlot.PLAYER_1 -> p1Id
                PilotSlot.PLAYER_2 -> p2Id
                null -> null
            }
            DuelProjectile(
                id = proj.id.toString(),
                ownerId = ownerId,
                targetId = targetId,
                kind = proj.kind,
                pos = Vector3D(proj.x, proj.y, proj.z),
                velocity = Vector3D(proj.vx, proj.vy, proj.vz),
                damage = 0f, // Visual only — damage is strictly server-authoritative
                life = 1f
            )
        }

        val outcome: DuelOutcome = when {
            snap.outcome == null -> DuelOutcome.None
            snap.outcome.isDraw -> DuelOutcome.Draw(snap.outcome.reason)
            snap.outcome.winnerSlot == PilotSlot.PLAYER_1 -> DuelOutcome.Victory(
                winnerId = p1Id,
                loserId = p2Id,
                reason = snap.outcome.reason
            )
            snap.outcome.winnerSlot == PilotSlot.PLAYER_2 -> DuelOutcome.Victory(
                winnerId = p2Id,
                loserId = p1Id,
                reason = snap.outcome.reason
            )
            else -> DuelOutcome.Draw(snap.outcome.reason)
        }

        return DuelStateSnapshot(
            status = snap.status,
            countdownRemainingSec = countdownRemainingSec.coerceAtLeast(0f),
            matchTimeRemainingSec = snap.remainingTimeSec.coerceAtLeast(0f),
            elapsedMatchSec = elapsedMatchSec.coerceAtLeast(0f),
            player1 = p1State,
            player2 = p2State,
            projectiles = projectiles,
            particles = emptyList(),
            outcome = outcome,
            fixedStepCount = snap.tick
        )
    }

    /**
     * Produces a HUD-oriented copy where `player1` is always the local player ("YOU")
     * and `player2` is always the remote opponent, without altering the 3D world snapshot.
     */
    fun toLocalPerspectiveHudSnapshot(
        worldSnapshot: DuelStateSnapshot,
        localSlot: PilotSlot
    ): DuelStateSnapshot {
        if (localSlot == PilotSlot.PLAYER_1) return worldSnapshot
        return worldSnapshot.copy(
            player1 = worldSnapshot.player2,
            player2 = worldSnapshot.player1
        )
    }

    private fun toPilotState(
        p: OnlinePilotSnapshot,
        pilotId: String,
        opponentId: String,
        callsign: String,
        heloClass: HelicopterClass,
        skin: HelicopterSkin,
        overridePos: Vector3D?,
        rotorSpin: Float
    ): DuelPilotState {
        val facingSign = if (p.slot == PilotSlot.PLAYER_1) 1f else -1f
        val lockedId = if (p.lockedTargetSlot != null) opponentId else null
        return DuelPilotState(
            pilotId = pilotId,
            slot = p.slot,
            callsign = callsign,
            heloClass = heloClass,
            skin = skin,
            upgrades = HelicopterUpgrades(),
            pos = overridePos?.copy() ?: Vector3D(p.x, p.y, p.z),
            velocity = Vector3D(p.vx, p.vy, 0f),
            facingSign = facingSign,
            headingAngle = p.headingAngle,
            rollAngle = p.rollAngle,
            pitchAngle = p.pitchAngle,
            mainRotorAngle = rotorSpin,
            tailRotorAngle = rotorSpin * 1.8f,
            health = p.hp,
            maxHealth = p.maxHp,
            armor = p.armor,
            maxArmor = p.maxArmor,
            shield = p.shield,
            maxShield = p.maxShield,
            shieldRechargeRate = 0f,
            flightSpeed = 0f,
            mgDamage = 0f,
            mgFireRate = 0.1f,
            rocketDamage = 0f,
            rocketAmmo = p.rocketAmmo,
            maxRocketAmmo = maxOf(12, p.rocketAmmo),
            rocketCooldown = p.rocketCd,
            rocketCooldownMax = 2.6f,
            rocketRechargeInterval = 1.5f,
            missileDamage = 0f,
            missileAmmo = p.missileAmmo,
            maxMissileAmmo = maxOf(6, p.missileAmmo),
            missileCooldown = p.missileCd,
            missileCooldownMax = 3.6f,
            missileRechargeInterval = 3.0f,
            nextMissilePodLeft = p.nextMissileLeft,
            flareCooldown = p.flareCd,
            flareCooldownMax = 8.0f,
            flareActiveTimer = if (p.flareActive) p.flareTimer.coerceAtLeast(0.05f) else 0f,
            lockedTargetId = lockedId,
            lockProgress = p.lockProgress,
            radarRange = 0f,
            lockSpeed = 0f,
            isAlive = p.alive,
            powerRating = 0
        )
    }
}
