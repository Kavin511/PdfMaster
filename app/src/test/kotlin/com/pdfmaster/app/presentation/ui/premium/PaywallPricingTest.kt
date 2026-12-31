package com.pdfmaster.app.presentation.ui.premium

import com.pdfmaster.app.billing.PlanPrice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class PaywallPricingTest {

    private val india = Locale("en", "IN")

    @Test
    fun trialLabelComesFromPlayPeriod() {
        assertEquals("3-day free trial", freeTrialLabel("P3D"))
        assertEquals("1-week free trial", freeTrialLabel("P1W"))
        assertNull(freeTrialLabel(null))
        assertNull(freeTrialLabel("garbage"))
    }

    @Test
    fun savingsUseThePlayCurrencyNotDollars() {
        val weekly = PlanPrice("₹99.00", 99_000_000, "INR", "P3D")
        val annual = PlanPrice("₹799.00", 799_000_000, "INR", null)
        val note = annualPlanNote(weekly, annual, india)!!
        assertEquals("Save 84% vs weekly · ₹66.58/mo", note)
        assertFalse(note.contains("$"))
    }

    @Test
    fun usdMatchesThePlayConsolePrices() {
        val weekly = PlanPrice("$4.99", 4_990_000, "USD", "P3D")
        val annual = PlanPrice("$39.99", 39_990_000, "USD", null)
        assertEquals("Save 84% vs weekly · $3.33/mo", annualPlanNote(weekly, annual, Locale.US))
    }

    @Test
    fun noSavingsClaimWithoutAWeeklyPriceInTheSameCurrency() {
        val annual = PlanPrice("€39.99", 39_990_000, "EUR", null)
        assertEquals("€3.33/mo", annualPlanNote(null, annual, Locale.US))
        assertEquals("€3.33/mo", annualPlanNote(PlanPrice("$4.99", 4_990_000, "USD", null), annual, Locale.US))
        assertNull(annualPlanNote(PlanPrice("$4.99", 4_990_000, "USD", null), null, Locale.US))
    }
}
