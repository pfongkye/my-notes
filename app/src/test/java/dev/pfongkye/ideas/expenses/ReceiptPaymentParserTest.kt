package dev.pfongkye.ideas.expenses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** Synthetic French receipts (no real shop data, names and numbers are made up). */
class ReceiptPaymentParserTest {
    private val today = LocalDate.of(2026, 3, 14)

    private val cardAndVoucher = """
        INTERMARCHE EXEMPLEVILLE
        12 RUE DES TILLEULS
        33000 EXEMPLEVILLE 05.00.00.00.00
        Scan Libre Service
        PAIN COMPLET 400G 2,10 EUR A
        SALADE COMPOSEE 4,95 EUR A
        PLAT CUISINE 7,40 EUR A
        JUS ORANGE 1L 2,30 EUR A
        LESSIVE 3L 18,95 EUR B
        2EME A -60% YAOURT -0,90
        MONTANT DU 47,80 EUR
        CB EMV 32,80 EUR
        TITRE RESTAURANT 15,00 EUR
        TOTAL ELIGIBLE TRD 14,45 EUR
        A RENDRE 0,00 EUR
        ESPECES 0,00 EUR
        REMISES IMMEDIATES 1 -0,90 EUR
        TOTAL AVANTAGES CARTE CUMULES 12,40
        ANCIEN SOLDE 3,00
        12/03/2026 12:47
        Merci de votre visite
    """.trimIndent()

    private fun parse(text: String) = ReceiptTextParser.parse(text, today)

    @Test
    fun cardAndMealVoucher_withDiscount() {
        val d = parse(cardAndVoucher)
        assertEquals(4780L, d.amountMinor)
        val p = d.payments!!
        assertEquals(4780L, p.totalMinor)
        assertEquals(3280L, p.cardMinor)
        assertEquals(1500L, p.voucherMinor)
        assertNull("zero cash is not a payment", p.cashMinor)
        assertNull(p.otherMinor)
        assertEquals(90L, p.discountMinor)
    }

    @Test
    fun storeNameAddressPostcodeTownDateAndTime() {
        val s = parse(cardAndVoucher).store!!
        assertEquals("Intermarche Exempleville", s.name)
        assertEquals("12 Rue Des Tilleuls", s.address)
        assertEquals("33000", s.postcode)
        assertEquals("Exempleville", s.town)
        assertEquals(LocalDate.of(2026, 3, 12), s.date)
        assertEquals(12 * 60 + 47, s.timeMinuteOfDay)
    }

    @Test
    fun cashOnly() {
        val p = parse(
            """
            BOULANGERIE DU PORT
            4 quai des Pecheurs
            17000 LA ROCHELLE
            Baguette 1,10
            Croissant 1,40
            TOTAL 2,50
            ESPECES 5,00
            RENDU 2,50
            """.trimIndent(),
        ).payments!!
        assertEquals(500L, p.cashMinor)
        assertNull("the change is not a payment", p.cardMinor)
    }

    @Test
    fun cardOnly_printedTwice_countsOnce() {
        val p = parse(
            """
            LIDL
            1 place du Marche
            44000 NANTES
            Lait 1,05
            Pain 1,45
            TOTAL TTC 2,50 EUR
            Paiement CB 2,50 EUR
            CARTE BANCAIRE 2,50
            """.trimIndent(),
        ).payments!!
        assertEquals(250L, p.cardMinor)
        assertNull(p.voucherMinor)
    }

    @Test
    fun cardAndLoyaltyBalance() {
        val p = parse(
            """
            CARREFOUR MARKET
            5 rue Victor
            31000 TOULOUSE
            Riz 2,00
            Huile 3,00
            Net a payer 25,00
            Cagnotte 5,00
            CB 20,00
            """.trimIndent(),
        ).payments!!
        assertEquals(2000L, p.cardMinor)
        assertEquals(500L, p.otherMinor)
    }

    @Test
    fun swileAndEdenredVariants_amountOnTheNextLine() {
        val swile = parse(
            """
            PRET A MANGER
            2 rue Haute
            69001 LYON
            Menu midi 14,90
            TOTAL 14,90
            Paiement Swile
            10,00
            CB sans contact 4,90
            """.trimIndent(),
        ).payments!!
        assertEquals(1000L, swile.voucherMinor)
        assertEquals(490L, swile.cardMinor)

        val edenred = parse("BRASSERIE\nPlat 12,00\nTOTAL 12,00\nEDENRED 12,00\n").payments!!
        assertEquals(1200L, edenred.voucherMinor)
        assertNull(edenred.cardMinor)
    }

    @Test
    fun savingsLineGivesTheDiscount() {
        val p = parse("MONOPRIX\nPates 2,00\nTOTAL 8,00\nCB 8,00\nVous avez economise 3,25 EUR\n").payments!!
        assertEquals(325L, p.discountMinor)
    }

    @Test
    fun accentsStrippedAndOcrNoise() {
        val d = parse(
            """
            INTERMARCHE  CESTAS
            8 AVENUE DE VERDUN
            33610  CESTAS  05.57.00.00.00
            MONTANT   DU    20,50   EUR
            C.B.   EMV   10,50   EUR
            Titres-Restaurant   10,00   EUR
            ESPECES  0,00
            le 02/03/2026 a 19h05
            """.trimIndent(),
        )
        assertEquals(1050L, d.payments!!.cardMinor)
        assertEquals(1000L, d.payments!!.voucherMinor)
        assertEquals("Cestas", d.store!!.town)
        assertEquals("33610", d.store!!.postcode)
        assertEquals(19 * 60 + 5, d.store!!.timeMinuteOfDay)
        assertEquals(LocalDate.of(2026, 3, 2), d.store!!.date)
    }

    @Test
    fun existingIntermarcheFixture_cardOnlyWithRemisesAndNoVoucher() {
        val text = javaClass.getResource("/receipts/intermarche-cestas-2026-12-24.txt")!!.readText()
        val d = ReceiptTextParser.parse(text, LocalDate.of(2026, 12, 30))
        val p = d.payments!!
        assertEquals(14944L, p.cardMinor)
        assertNull("TOTAL ELIGIBLE TRD is not a voucher payment", p.voucherMinor)
        assertNull("the loyalty statement is not a payment", p.otherMinor)
        assertNull(p.cashMinor)
        assertEquals(155L, p.discountMinor)
        assertEquals("33610", d.store!!.postcode)
        assertEquals("Cestas", d.store!!.town)
        assertEquals("8 Avenue De Verdun", d.store!!.address)
    }

    @Test
    fun noPaymentLineGivesNoPayments_andNoStoreBlockGivesNoStore() {
        val d = parse("Quelque chose\nTOTAL 3,00")
        assertNull(d.payments)
        assertNull(d.store!!.postcode)
        assertNotNull(d.store)
        assertNull(ReceiptPaymentParser.store("", null, null))
    }

    @Test
    fun filledFromKeepsTheFirstReadingAndFillsGaps() {
        val a = ReceiptPayments(totalMinor = 1000, cardMinor = 600)
        val b = ReceiptPayments(totalMinor = 900, cardMinor = 100, voucherMinor = 400)
        assertEquals(ReceiptPayments(1000, 600, 400), a.filledFrom(b))
        assertEquals(ReceiptStoreInfo(name = "A", town = "T"), ReceiptStoreInfo(name = "A").filledFrom(ReceiptStoreInfo(name = "B", town = "T")))
    }
}
