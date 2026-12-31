package dev.pfongkye.ideas.expenses.links

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ReceiptLinkScorerTest {
    private val day = LocalDate.of(2026, 3, 12).toEpochDay()

    private fun receipt(
        merchant: String? = "Intermarche",
        total: Long? = 4780,
        date: Long? = day,
        town: String? = null,
        postcode: String? = null,
        minute: Int? = null,
        card: Long? = null,
        voucher: Long? = null,
        cash: Long? = null,
        other: Long? = null,
        discount: Long? = null,
    ) = ReceiptFacts(merchant, town, postcode, date, minute, total, card, voucher, cash, other, discount)

    private fun bank(amount: Long = 4780, gap: Long = 0, label: String = "CB ITM SA", minute: Int? = null, id: Long = 1) =
        BankFacts(id, amount, day + gap, label, minute)

    private fun score(r: ReceiptFacts, b: BankFacts) = ReceiptLinkScorer.score(r, b)

    // Merchant

    @Test
    fun theRetailerAliasMatchesWhenNoWordIsShared() {
        val p = score(receipt(), bank(label = "CB ITM SA"))!!
        assertTrue(LinkReason.MERCHANT in p.reasons)
        assertEquals(75, p.score)
        assertEquals(LinkLevel.PROBABLE, p.level)
    }

    @Test
    fun aSimilarLabelMatchesWithoutAnAlias() {
        val p = score(receipt(merchant = "Boulangerie Dupont"), bank(label = "CB BOULANGERIE DUPONT 12/03"))
        assertNotNull(p)
        assertTrue(LinkReason.MERCHANT in p!!.reasons)
    }

    @Test
    fun anAliasIsMatchedAsWholeWordsOnly() {
        assertNull(score(receipt(), bank(label = "CB EXTENSION")))
        assertNull(score(receipt(), bank(label = "CB CARREFOUR MARKET")))
    }

    @Test
    fun aDifferentShopGivesNull() {
        assertNull(score(receipt(), bank(label = "CB BOULANGERIE DUPONT")))
    }

    @Test
    fun noMerchantGivesNull() {
        assertNull(score(receipt(merchant = null), bank()))
        assertNull(score(receipt(merchant = "  "), bank()))
    }

    // Date

    @Test
    fun theDateGivesDecreasingPointsFromSameDayToThreeDaysLater() {
        val scores = (0L..3L).map { score(receipt(), bank(gap = it))!!.score }
        assertEquals(listOf(75, 71, 67, 63), scores)
        assertTrue(LinkReason.SAME_DAY in score(receipt(), bank(gap = 0))!!.reasons)
        assertTrue(LinkReason.DAYS_AFTER in score(receipt(), bank(gap = 2))!!.reasons)
    }

    @Test
    fun aBookingBeforeTheReceiptDateIsRejected() {
        assertNull(score(receipt(), bank(gap = -1)))
        assertNull(score(receipt(), bank(gap = -1, label = "CB ITM SA 12/03")))
    }

    @Test
    fun fourDaysLaterIsOutsideTheWindowWithoutALabelDate() {
        assertNull(score(receipt(), bank(gap = 4)))
    }

    @Test
    fun aLabelDateEqualToTheReceiptDayIsTheStrongSignalAndWidensTheWindow() {
        val p = score(receipt(), bank(gap = 6, label = "CB ITM SA 12/03"))!!
        assertTrue(LinkReason.DATE_IN_LABEL in p.reasons)
        assertEquals(85, p.score)
        assertEquals(6, p.dayGap)
        assertNull(score(receipt(), bank(gap = 8, label = "CB ITM SA 12/03")))
    }

    @Test
    fun aLabelDateThatIsNotTheReceiptDayDoesNotWidenTheWindow() {
        assertNull(score(receipt(), bank(gap = 6, label = "CB ITM SA 05/03")))
    }

    @Test
    fun noReceiptDateGivesNull() {
        assertNull(score(receipt(date = null), bank()))
    }

    // Amount

    @Test
    fun theCardAmountScoresThirty() {
        val p = score(receipt(card = 3280, voucher = 1500), bank(amount = 3280))!!
        assertTrue(LinkReason.AMOUNT_CARD in p.reasons)
        assertEquals(80, p.score)
    }

    @Test
    fun cardPlusVoucherEqualToTheTotalGivesTheBankAmountAsTotalMinusVoucher() {
        val p = score(receipt(voucher = 1500), bank(amount = 3280))!!
        assertTrue(LinkReason.AMOUNT_AFTER_VOUCHERS in p.reasons)
        assertEquals(80, p.score)
        // Cash and other payments are taken off too.
        assertEquals(80, score(receipt(voucher = 1000, cash = 300, other = 200), bank(amount = 3280))!!.score)
    }

    @Test
    fun theTotalWithNoBreakdownScoresTwentyFive() {
        val p = score(receipt(), bank())!!
        assertTrue(LinkReason.AMOUNT_TOTAL in p.reasons)
        assertEquals(75, p.score)
    }

    @Test
    fun aLowerAmountIsAWeakSignalForAnUnlistedLunchCardOrADiscount() {
        val lunch = score(receipt(), bank(amount = 3280))!!
        assertTrue(LinkReason.AMOUNT_BELOW_TOTAL in lunch.reasons)
        assertEquals(60, lunch.score)
        assertEquals(LinkLevel.POSSIBLE, lunch.level)
        val discount = score(receipt(discount = 300), bank(amount = 4480))!!
        assertTrue(LinkReason.AMOUNT_BELOW_TOTAL in discount.reasons)
        assertEquals(60, discount.score)
    }

    @Test
    fun aBankAmountLargerThanTheTotalGivesNull() {
        assertNull(score(receipt(), bank(amount = 4781)))
        assertNull(score(receipt(total = null), bank()))
    }

    // Location and time

    @Test
    fun theTownOfTheReceiptInTheLabelAddsTen() {
        val base = score(receipt(town = "Exempleville"), bank())!!.score
        val withTown = score(receipt(town = "Exempleville"), bank(label = "CB ITM SA EXEMPLEVILLE"))!!
        assertTrue(LinkReason.SAME_TOWN in withTown.reasons)
        assertEquals(base + 10, withTown.score)
        // A town inside another word is not a match.
        assertFalse(LinkReason.SAME_TOWN in score(receipt(town = "Exemple"), bank(label = "CB ITM SA EXEMPLEVILLE"))!!.reasons)
    }

    @Test
    fun thePostcodeOfTheReceiptInTheLabelAddsTen() {
        val base = score(receipt(postcode = "33000"), bank())!!.score
        val withCode = score(receipt(postcode = "33000"), bank(label = "CB ITM SA 33000"))!!
        assertTrue(LinkReason.SAME_POSTCODE in withCode.reasons)
        assertEquals(base + 10, withCode.score)
    }

    @Test
    fun theTimeCountsOnlyWhenTheBankGaveOneAndItIsWithin45Minutes() {
        val r = receipt(minute = 12 * 60 + 47)
        val base = score(r, bank())!!.score
        val close = score(r, bank(minute = 13 * 60 + 20))!!
        assertTrue(LinkReason.TIME_CLOSE in close.reasons)
        assertEquals(base + 5, close.score)
        assertEquals(base, score(r, bank(minute = 15 * 60))!!.score)
        assertEquals(base, score(r, bank(minute = null))!!.score)
        assertEquals(base, score(receipt(minute = null), bank(minute = 13 * 60))!!.score)
    }

    @Test
    fun theScoreIsCappedAtOneHundred() {
        val p = score(receipt(town = "Exempleville", minute = 767, card = 4780), bank(label = "CB ITM SA 12/03 EXEMPLEVILLE", minute = 770))!!
        assertEquals(100, p.score)
    }

    // Levels and ordering

    @Test
    fun seventyIsProbableAndBelowIsPossible() {
        // Same day (20) + below the total (10) + town (10) + shop (30) = 70.
        val seventy = score(receipt(town = "Exempleville"), bank(amount = 3000, label = "CB ITM SA EXEMPLEVILLE"))!!
        assertEquals(70, seventy.score)
        assertEquals(LinkLevel.PROBABLE, seventy.level)
        // Same day, below the total, no town: 60.
        val sixty = score(receipt(), bank(amount = 3000))!!
        assertEquals(LinkLevel.POSSIBLE, sixty.level)
        // Weakest case that is still kept: shop 30, 3 days later 8, below the total 10.
        val weakest = score(receipt(), bank(amount = 3000, gap = 3))!!
        assertEquals(48, weakest.score)
        assertEquals(LinkLevel.POSSIBLE, weakest.level)
    }

    @Test
    fun theBestThreeComeFirstBestScoreThenSmallerGapThenSmallerId() {
        val banks = listOf(
            bank(amount = 3000, gap = 0, id = 5),
            bank(amount = 4780, gap = 0, id = 4),
            bank(amount = 4780, gap = 1, id = 2),
            bank(amount = 4780, gap = 1, id = 1),
            bank(amount = 3000, gap = 3, id = 3),
            bank(amount = 4780, gap = 0, label = "CB BOULANGERIE", id = 9),
        )
        val best = ReceiptLinkScorer.best(receipt(), banks)
        assertEquals(listOf(4L, 1L, 2L), best.map { it.bankTxId })
        assertEquals(5, ReceiptLinkScorer.best(receipt(), banks, limit = 10).size)
    }
}
