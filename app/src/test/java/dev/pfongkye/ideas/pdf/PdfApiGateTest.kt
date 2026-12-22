package dev.pfongkye.ideas.pdf

import android.graphics.pdf.PdfRenderer
import dev.pfongkye.ideas.pdf.PdfApiGate.FormSupport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfApiGateTest {
    private fun gate(sdk: Int, ext: Int) = PdfApiGate(sdk, { ext })

    @Test
    fun formsNeedApi35OrExtension13() {
        assertTrue(gate(35, 0).formEditing)
        assertTrue(gate(36, 0).formEditing)
        assertTrue(gate(34, 13).formEditing)
        assertTrue(gate(34, 20).formEditing)
        assertFalse(gate(34, 12).formEditing)
        assertFalse(gate(34, 0).formEditing)
    }

    @Test
    fun annotationsNeedExtension18() {
        assertTrue(gate(36, 18).annotations)
        assertTrue(gate(34, 18).annotations)
        assertFalse(gate(36, 17).annotations)
        assertFalse(gate(35, 13).annotations)
    }

    @Test
    fun supportPerFormType() {
        assertEquals(FormSupport.NO_FORM, gate(36, 18).support(PdfFormType.NONE))
        assertEquals(FormSupport.FIELDS, gate(36, 18).support(PdfFormType.ACRO_FORM))
        assertEquals(FormSupport.XFA, gate(36, 18).support(PdfFormType.XFA))
        assertEquals(FormSupport.DEVICE_TOO_OLD, gate(34, 5).support(PdfFormType.ACRO_FORM))
        // XFA is reported as such even when the device could edit AcroForms.
        assertEquals(FormSupport.XFA, gate(34, 5).support(PdfFormType.XFA))
    }

    @Test
    fun platformFormTypesAreMapped() {
        assertEquals(PdfFormType.NONE, FormWidgetMapping.formType(PdfRenderer.PDF_FORM_TYPE_NONE))
        assertEquals(PdfFormType.ACRO_FORM, FormWidgetMapping.formType(PdfRenderer.PDF_FORM_TYPE_ACRO_FORM))
        assertEquals(PdfFormType.XFA, FormWidgetMapping.formType(PdfRenderer.PDF_FORM_TYPE_XFA_FULL))
        assertEquals(PdfFormType.XFA, FormWidgetMapping.formType(PdfRenderer.PDF_FORM_TYPE_XFA_FOREGROUND))
    }
}
