package dev.pfongkye.ideas.expenses.bank

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class BankMapperTest {
    @Test
    fun aDebitBecomesAPositiveAmountInMinorUnits() {
        val tx = BankMapper.map(dto(amount = "12.50", id = "T1", booking = "2026-03-12", creditor = "CARREFOUR"))!!
        assertEquals(1250L, tx.amountMinor)
        assertEquals("EUR", tx.currency)
        assertEquals(LocalDate.of(2026, 3, 12).toEpochDay(), tx.dateDay)
        assertEquals("T1", tx.extKey)
        assertTrue(tx.booked)
        assertEquals("CARREFOUR", tx.label)
    }

    @Test
    fun creditsAndRefundsAreSkipped() {
        assertNull(BankMapper.map(dto(indicator = "CRDT")))
        assertNull(BankMapper.map(dto(indicator = "")))
    }

    @Test
    fun badAmountsOrMissingDatesAreSkipped() {
        assertNull(BankMapper.map(dto(amount = "abc")))
        assertNull(BankMapper.map(dto(amount = "0.00")))
        assertNull(BankMapper.map(dto(booking = null)))
    }

    @Test
    fun transactionDateWinsOverBookingDateAndEntryReferenceIsTheFallbackId() {
        val tx = BankMapper.map(dto(ref = "E9", booking = "2026-03-14", transaction = "2026-03-12"))!!
        assertEquals(LocalDate.of(2026, 3, 12).toEpochDay(), tx.dateDay)
        assertEquals("E9", tx.extKey)
        assertNull(BankMapper.map(dto())!!.extKey)
        assertEquals("T", BankMapper.map(dto(id = "T", ref = "E"))!!.extKey)
    }

    @Test
    fun pendingIsNotBooked() {
        assertFalse(BankMapper.map(dto(status = "PDNG"))!!.booked)
    }

    @Test
    fun amountsFollowTheCurrencyDigits() {
        assertEquals(500L, BankMapper.amountMinor("500", "JPY"))
        assertEquals(1235L, BankMapper.amountMinor("12.345", "EUR"))
        assertEquals(1234L, BankMapper.amountMinor("-12.34", "EUR"))
    }

    @Test
    fun labelUsesTheRemittanceWhenThereIsNoMerchantName() {
        val tx = BankMapper.map(dto(remittance = listOf("CB CARREFOUR MARKET 12/03 CARTE 4974XXXXXXXX1234")))!!
        assertEquals("CARREFOUR MARKET", tx.label)
        assertNotNull(tx.rawLabel)
    }

    @Test
    fun labelCleaningStripsPaymentWordsDatesAndCardNumbers() {
        assertEquals("BOULANGERIE DUPONT", BankLabel.clean("CARTE 12/03/26 CB BOULANGERIE DUPONT"))
        assertEquals("EDF", BankLabel.clean("PRLV SEPA EDF 123456789"))
        assertEquals("SNCF", BankLabel.clean("VIR SNCF 4974********1234"))
        assertEquals("carrefour market", BankLabel.key("CB Carrefour Market 12/03"))
    }

    @Test
    fun similarMerchantsShareAWordOrAPrefix() {
        assertTrue(BankLabel.similar("CB CARREFOUR MARKET 12/03", "Carrefour"))
        assertTrue(BankLabel.similar("CARREFOUR", "Carrefour Market Lyon"))
        assertFalse(BankLabel.similar("CB CARREFOUR", "Boulangerie"))
        assertFalse(BankLabel.similar("CB", "Groceries"))
    }
}
