package io.github.silverpalace.auto.core.model

class LayoutNotCalibratedException(val fieldName: String) :
    IllegalStateException("Layout anchor '$fieldName' is not calibrated yet. Supply mobile screenshots to populate LayoutProfile.")

/**
 * Relative offsets around a shop offer buy button center (x, y).
 */
data class ShopSlotLayout(
    val buyButtons: List<Point>,
    val titleOffsetX: Int,
    val titleOffsetY: Int,
    val titleTolX: Int,
    val titleTolY: Int,
    val rereadRectOffset: Rect,
    val descRectOffset: Rect,
    val emptyRectOffset: Rect,
    val priceCropOffset: Rect,
    val displayedPriceTolY: Int,
    val displayedPriceMergedTolX: Int,
    val displayedPriceSeparateOffsetX: Int,
    val displayedPriceSeparateTolX: Int,
)

/**
 * Left-side held knower list and its sell popup geometry.
 */
data class KnowerListLayout(
    val slotX: Int,
    val labelMaxX: Int,
    val labelMaxY: Int,
    val firstSlotOffsetFromLabelY: Int,
    val validFirstSlotMinY: Int,
    val validFirstSlotMaxY: Int,
    val pitchUpToFive: Int,
    val pitchAboveFive: Int,
    val popupMinX: Int,
    val popupMaxX: Int,
    val popupOffsetYTop: Int,
    val popupOffsetYBottom: Int,
    val sellBtnExpectedX: Int,
    val sellBtnTolX: Int,
    val sellBtnTolY: Int,
    val sellTitleExpectedX: Int,
    val sellTitleTolX: Int,
    val sellTitleOffsetY: Int,
    val sellTitleTolY: Int,
    val sellPriceExpectedX: Int,
    val sellPriceTolX: Int,
    val sellPriceTolY: Int,
    val sellPriceCropOffset: Rect,
    val sellRereadOffset: Rect,
    val sellDescMinX: Int,
    val sellDescMaxX: Int,
    val sellDescLeftEdgeMaxX: Int,
    val sellDescCharWidthPx: Int,
    val sellDescOffsetYTop: Int,
    val sellDescOffsetYBottom: Int,
    val popupDismissPoint: Point,
)

/**
 * Anchor region for matching the `n/m` hand size counter below cards.
 */
data class HandCounterLayout(
    val centerX: Int,
    val tolX: Int,
    val minY: Int,
    val maxY: Int,
)

/**
 * All fixed screen coordinates, ROIs, and UI anchor offsets for Scarlet Gambit (`红藤秘弈`).
 *
 * Production builds start with [UNCONFIGURED] until real mobile screenshots are calibrated.
 * [PC_1080P_REFERENCE] mirrors upstream 1920x1080 PC constants strictly for parity unit tests.
 */
data class LayoutProfile(
    val name: String,
    val referenceWidth: Int? = null,
    val referenceHeight: Int? = null,
    val playButton: Point? = null,
    val discardButton: Point? = null,
    val myScoreRect: Rect? = null,
    val oppScoreRect: Rect? = null,
    val moneyRect: Rect? = null,
    val moneyFallbackRect: Rect? = null,
    val shopNextRoundButton: Point? = null,
    val shopNextRoundTolX: Int? = null,
    val shopNextRoundTolY: Int? = null,
    val shopRerollButton: Point? = null,
    val shopRerollTolX: Int? = null,
    val shopRerollTolY: Int? = null,
    val shopTitleRowYs: List<Int> = emptyList(),
    val shopTitleRowTolY: Int? = null,
    val roundBannerDismiss: Point? = null,
    val victoryDismiss: Point? = null,
    val resetButtonAnchor: Point? = null,
    val resetButtonTolX: Int? = null,
    val resetButtonTolY: Int? = null,
    val menuChallengeButton: Point? = null,
    val menuStartButton: Point? = null,
    val menuRightArrow: Point? = null,
    val menuSettleButton: Point? = null,
    val menuSkipButton: Point? = null,
    val menuCancelButton: Point? = null,
    val menuContinuePoint: Point? = null,
    val staminaMinX: Int? = null,
    val staminaMaxY: Int? = null,
    val handCounter: HandCounterLayout? = null,
    val shopSlots: ShopSlotLayout? = null,
    val knowerList: KnowerListLayout? = null,
) {
    fun requirePoint(value: Point?, fieldName: String): Point =
        value ?: throw LayoutNotCalibratedException(fieldName)

    fun requireRect(value: Rect?, fieldName: String): Rect =
        value ?: throw LayoutNotCalibratedException(fieldName)

    fun <T> requireValue(value: T?, fieldName: String): T =
        value ?: throw LayoutNotCalibratedException(fieldName)

    companion object {
        /** Default mobile profile with every fixed coordinate intentionally left blank. */
        val UNCONFIGURED = LayoutProfile(name = "android-unconfigured")

        /** Upstream 1920x1080 PC reference layout for unit-test parity only. */
        val PC_1080P_REFERENCE = LayoutProfile(
            name = "pc-1920x1080-reference",
            referenceWidth = 1920,
            referenceHeight = 1080,
            playButton = Point(1227, 692),
            discardButton = Point(692, 692),
            myScoreRect = Rect(1576, 137, 1656, 177),
            oppScoreRect = Rect(1803, 137, 1900, 177),
            moneyRect = Rect(330, 38, 430, 92),
            moneyFallbackRect = Rect(342, 38, 420, 88),
            shopNextRoundButton = Point(1203, 967),
            shopNextRoundTolX = 25,
            shopNextRoundTolY = 20,
            shopRerollButton = Point(748, 967),
            shopRerollTolX = 25,
            shopRerollTolY = 25,
            shopTitleRowYs = listOf(309, 531),
            shopTitleRowTolY = 10,
            roundBannerDismiss = Point(960, 300),
            victoryDismiss = Point(960, 250),
            resetButtonAnchor = Point(350, 810),
            resetButtonTolX = 65,
            resetButtonTolY = 40,
            menuChallengeButton = Point(1680, 950),
            menuStartButton = Point(1666, 986),
            menuRightArrow = Point(1844, 530),
            menuSettleButton = Point(699, 969),
            menuSkipButton = Point(706, 989),
            menuCancelButton = Point(788, 763),
            menuContinuePoint = Point(960, 900),
            staminaMinX = 1480,
            staminaMaxY = 130,
            handCounter = HandCounterLayout(
                centerX = 965,
                tolX = 80,
                minY = 980,
                maxY = 1030,
            ),
            shopSlots = ShopSlotLayout(
                buyButtons = listOf(
                    Point(857, 476),
                    Point(1397, 476),
                    Point(857, 698),
                    Point(1397, 698),
                ),
                titleOffsetX = -211,
                titleOffsetY = -167,
                titleTolX = 55,
                titleTolY = 12,
                rereadRectOffset = Rect(-290, -182, -130, -152),
                descRectOffset = Rect(-294, -150, 80, -42),
                emptyRectOffset = Rect(-340, -205, 95, 25),
                priceCropOffset = Rect(-36, -12, -5, 12),
                displayedPriceTolY = 12,
                displayedPriceMergedTolX = 20,
                displayedPriceSeparateOffsetX = -22,
                displayedPriceSeparateTolX = 14,
            ),
            knowerList = KnowerListLayout(
                slotX = 340,
                labelMaxX = 500,
                labelMaxY = 400,
                firstSlotOffsetFromLabelY = 48,
                validFirstSlotMinY = 245,
                validFirstSlotMaxY = 310,
                pitchUpToFive = 63,
                pitchAboveFive = 55,
                popupMinX = 400,
                popupMaxX = 610,
                popupOffsetYTop = -75,
                popupOffsetYBottom = 230,
                sellBtnExpectedX = 511,
                sellBtnTolX = 24,
                sellBtnTolY = 26,
                sellTitleExpectedX = 548,
                sellTitleTolX = 40,
                sellTitleOffsetY = 43,
                sellTitleTolY = 13,
                sellPriceExpectedX = 442,
                sellPriceTolX = 20,
                sellPriceTolY = 18,
                sellPriceCropOffset = Rect(-84, -14, -52, 14),
                sellRereadOffset = Rect(-20, 26, 90, 60),
                sellDescMinX = 430,
                sellDescMaxX = 630,
                sellDescLeftEdgeMaxX = 500,
                sellDescCharWidthPx = 9,
                sellDescOffsetYTop = 75,
                sellDescOffsetYBottom = 200,
                popupDismissPoint = Point(1700, 160),
            ),
        )
    }
}
