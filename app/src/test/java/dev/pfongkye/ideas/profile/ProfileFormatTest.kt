package dev.pfongkye.ideas.profile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileFormatTest {
    @Test
    fun dates() {
        assertEquals("1985-05-17", ProfileFormat.check(FieldKind.DATE, "17/05/1985").value)
        assertEquals("1985-05-07", ProfileFormat.check(FieldKind.DATE, "7-5-1985").value)
        assertEquals("17/05/1985", ProfileFormat.formatDate("1985-05-17"))
        assertEquals("1985-05-17", ProfileFormat.formatDate("1985-05-17", "yyyy-MM-dd"))
        assertNull(ProfileFormat.parseDate("31/02/2020"))
        assertFalse(ProfileFormat.check(FieldKind.DATE, "demain").valid)
    }

    @Test
    fun phones() {
        assertEquals("06 12 34 56 78", ProfileFormat.formatPhone("0612345678"))
        assertEquals("06 12 34 56 78", ProfileFormat.formatPhone("06.12.34.56.78"))
        assertEquals("+33 6 12 34 56 78", ProfileFormat.formatPhone("+33612345678"))
        assertTrue(ProfileFormat.isValidPhone("06 12 34 56 78"))
        assertFalse(ProfileFormat.isValidPhone("0612"))
    }

    @Test
    fun postalCodeAndEmail() {
        assertTrue(ProfileFormat.isValidPostalCode("75011"))
        assertFalse(ProfileFormat.isValidPostalCode("7501"))
        assertTrue(ProfileFormat.isValidEmail("camille.durand@example.org"))
        assertFalse(ProfileFormat.isValidEmail("camille@"))
    }

    @Test
    fun socialSecurityOnlyWarns() {
        val ok = ProfileFormat.check(FieldKind.SOCIAL_SECURITY, "185057800608436")
        assertEquals("1 85 05 78 006 084 36", ok.value)
        assertFalse(ok.warning)
        val short = ProfileFormat.check(FieldKind.SOCIAL_SECURITY, "1850578")
        assertTrue(short.valid)
        assertTrue(short.warning)
    }

    @Test
    fun names() {
        assertTrue(ProfileFormat.isValidName("Jean-Pierre"))
        assertTrue(ProfileFormat.isValidName("Éloïse d'Aubigné"))
        assertFalse(ProfileFormat.isValidName("R2D2"))
        assertFalse(ProfileFormat.isValidName(""))
        assertEquals("Jean-Pierre Éloï", ProfileFormat.formatName("  jean-PIERRE   éloï "))
    }
}
