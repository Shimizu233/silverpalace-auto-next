package io.github.silverpalace.auto.core.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

enum class Suit(val code: Char, val zhName: String) {
    MOON('M', "月牙"),
    ROSE('R', "蔷薇"),
    SNOW('S', "雪花"),
    FEATHER('F', "羽毛"),
    ;

    companion object {
        fun fromCode(code: Char): Suit = when (code.uppercaseChar()) {
            'M' -> MOON
            'R' -> ROSE
            'S' -> SNOW
            'F' -> FEATHER
            else -> throw IllegalArgumentException("Unknown suit code: $code")
        }

        fun fromCodeOrNull(code: Char): Suit? = when (code.uppercaseChar()) {
            'M' -> MOON
            'R' -> ROSE
            'S' -> SNOW
            'F' -> FEATHER
            else -> null
        }
    }
}

enum class Rank(val code: Char, val index: Int, val chipValue: Int) {
    TWO('2', 0, 2),
    THREE('3', 1, 3),
    FOUR('4', 2, 4),
    FIVE('5', 3, 5),
    SIX('6', 4, 6),
    SEVEN('7', 5, 7),
    EIGHT('8', 6, 8),
    NINE('9', 7, 9),
    TEN('T', 8, 10),
    JACK('J', 9, 10),
    QUEEN('Q', 10, 10),
    KING('K', 11, 10),
    ACE('A', 12, 11),
    ;

    val isFace: Boolean get() = this == JACK || this == QUEEN || this == KING
    val isEven: Boolean get() = this == TWO || this == FOUR || this == SIX || this == EIGHT || this == TEN
    val isOddTrigger: Boolean get() = this == THREE || this == FIVE || this == SEVEN || this == NINE || this == ACE

    companion object {
        /** Order matching Python `recog.py` (`A23456789TJQK`). */
        val RECOG_ORDER: List<Rank> = listOf(
            ACE, TWO, THREE, FOUR, FIVE, SIX, SEVEN, EIGHT, NINE, TEN, JACK, QUEEN, KING,
        )

        /** Order matching Python `score.py` (`23456789TJQKA`). */
        val SCORE_ORDER: List<Rank> = entries

        fun fromCode(code: Char): Rank = when (code.uppercaseChar()) {
            '2' -> TWO
            '3' -> THREE
            '4' -> FOUR
            '5' -> FIVE
            '6' -> SIX
            '7' -> SEVEN
            '8' -> EIGHT
            '9' -> NINE
            'T' -> TEN
            'J' -> JACK
            'Q' -> QUEEN
            'K' -> KING
            'A' -> ACE
            else -> throw IllegalArgumentException("Unknown rank code: $code")
        }

        fun fromCodeOrNull(code: Char): Rank? = entries.firstOrNull { it.code == code.uppercaseChar() }
    }
}

object CardSerializer : KSerializer<Card> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("Card", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: Card) = encoder.encodeString(value.code)
    override fun deserialize(decoder: Decoder): Card = Card.parse(decoder.decodeString())
}

@Serializable(with = CardSerializer::class)
data class Card(val rank: Rank, val suit: Suit) {
    val code: String get() = "${rank.code}${suit.code}"

    override fun toString(): String = code

    companion object {
        fun parse(raw: String): Card {
            val normalized = raw.trim().uppercase().replace("10", "T")
            require(normalized.length == 2) {
                "Invalid card '$raw': expected rank+suit (e.g. AM, 10M, 9R, 8S, 7F)"
            }
            return Card(Rank.fromCode(normalized[0]), Suit.fromCode(normalized[1]))
        }

        fun parseHand(hand: String): List<Card> {
            val tokens = hand.trim().uppercase().replace("10", "T")
                .split(Regex("\\s+"))
                .filter { it.isNotEmpty() }
            require(tokens.size in 1..12) {
                "Expected 1..12 cards, got ${tokens.size} in '$hand'"
            }
            return tokens.map { parse(it) }
        }
    }
}

enum class HandType(val zhName: String, val baseBlue: Int, val baseRed: Int) {
    ROYAL_FLUSH("族中秘闻", 100, 10),
    FOUR_OF_A_KIND("四家族", 80, 8),
    FULL_HOUSE("三二互证", 60, 6),
    FLUSH("同族", 50, 6),
    STRAIGHT("连环", 40, 4),
    THREE_OF_A_KIND("三方", 40, 3),
    TWO_PAIR("双发", 40, 2),
    PAIR("成对", 30, 2),
    HIGH_CARD("散证", 10, 1),
    ;

    val isPairFamily: Boolean
        get() = this == PAIR || this == TWO_PAIR || this == THREE_OF_A_KIND ||
            this == FULL_HOUSE || this == FOUR_OF_A_KIND

    val isFlushFamily: Boolean
        get() = this == FLUSH || this == ROYAL_FLUSH

    val isStraightFamily: Boolean
        get() = this == STRAIGHT || this == ROYAL_FLUSH

    companion object {
        private val byName = entries.associateBy { it.zhName }
        fun fromZhName(name: String): HandType? = byName[name]
    }
}
