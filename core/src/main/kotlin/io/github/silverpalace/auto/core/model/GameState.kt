package io.github.silverpalace.auto.core.model

import kotlinx.serialization.Serializable

@Serializable
data class Knower(
    val id: String = "named",
    val name: String,
    val blue: Int = 0,
    val red: Double = 0.0,
    val mult: Double = 1.0,
    val joy: Double = 1.0,
    val paid: Int? = null,
    val fated: Boolean? = null,
    val sellable: Boolean? = null,
    val desc: String? = null,
    val staticGrowth: Boolean = false,
)

@Serializable
data class HandLevel(
    val blue: Int,
    val red: Int,
)

@Serializable
data class ShopRefreshState(
    val round: String,
    val count: Int = 0,
    val expected: Int? = null,
)

@Serializable
data class GameState(
    val levels: Map<HandType, HandLevel> = emptyMap(),
    val knowers: List<Knower> = emptyList(),
    val seals: List<String> = emptyList(),
    val lastDiscards: Int = 3,
    val maxDisc: Int = 3,
    val maxPlays: Int = 3,
    val plays: Int = 3,
    val disc: Int = 3,
    val slots: Int = 6,
    val baseHand: Int = 8,
    val curRound: String? = null,
    val banner: String? = null,
    val verifiedRound: String? = null,
    val verifiedTarget: Int? = null,
    val rewardedRound: String? = null,
    val balanceRound: String? = null,
    val shopRefresh: ShopRefreshState? = null,
    val money: Int? = null,
    val pred: Int = 0,
    val seen: List<Card> = emptyList(),
    val played: Map<HandType, Int> = emptyMap(),
    val owned: List<String> = emptyList(),
    val pending: Knower? = null,
    val selecting: Boolean = false,
    val unsure: Int = 0,
    val wonWait: Int = 0,
    val lastPlay: Boolean = false,
    val noFace: Boolean = false,
    val moonFeather: Boolean = false,
    val preferFlush: Boolean = false,
    val focusShop: Boolean = false,
    val enhanced: Boolean = false,
    val offlineEval: Boolean = false,
    val targets: Map<String, Map<String, Int>> = emptyMap(),
) {
    fun levelOf(handType: HandType): HandLevel =
        levels[handType] ?: HandLevel(handType.baseBlue, handType.baseRed)

    val knowerNames: Set<String> get() = knowers.mapTo(HashSet()) { it.name }
}

data class Point(val x: Int, val y: Int)

data class Rect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top

    fun containsCenter(cx: Int, cy: Int): Boolean =
        cx in left until right && cy in top until bottom
}

data class OcrLine(
    val text: String,
    val cx: Int,
    val cy: Int,
    val bounds: Rect? = null,
)

data class RecognizedCard(
    val card: Card,
    val rankConf: Double,
    val suitConf: Double,
    val x: Int,
    val y: Int,
    val selected: Boolean,
)

data class EvalResult(
    val handType: HandType,
    val scoringCards: List<Card>,
    val blue: Int,
    val red: Double,
    val score: Int,
    val positions: List<Int> = emptyList(),
    val playedCards: List<Card> = emptyList(),
)

enum class MoveKind { PLAY, DISCARD }

data class MoveDecision(
    val kind: MoveKind,
    val positions: List<Int>,
    val eval: EvalResult,
)

data class ShopItem(
    val name: String,
    val price: Int,
    val desc: String = "",
)

sealed class ShopDecision {
    data class Buy(val slot: Int) : ShopDecision()
    data class Swap(val slot: Int, val sellIndex: Int) : ShopDecision()
    data object Reroll : ShopDecision()
    data object Leave : ShopDecision()
}

@Serializable
data class CharacterRules(
    val noFace: Boolean = false,
    val moonFeather: Boolean = false,
)
