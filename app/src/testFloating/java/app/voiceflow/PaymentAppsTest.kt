package app.voiceflow

import org.junit.Assert.*
import org.junit.Test

class PaymentAppsTest {
    @Test
    fun paymentAppsFollowTheBuiltInListUnlessTheUserChanges() {
        val none = emptySet<String>()
        assertTrue(isPaymentApp("com.google.android.apps.nbu.paisa.user", none, none))
        assertTrue(isPaymentApp("com.phonepe.app", none, none))
        assertTrue(isPaymentApp("com.example.mobilebanking", none, none))
        assertFalse(isPaymentApp("com.whatsapp", none, none))
        assertTrue(isPaymentApp("com.whatsapp", setOf("com.whatsapp"), none))
        assertFalse(isPaymentApp("com.phonepe.app", none, setOf("com.phonepe.app")))
    }

    @Test
    fun turningTheServiceOnKeepsOtherServices() {
        assertEquals("app/.Voice", withService(null, "app/.Voice"))
        assertEquals("other/.A:app/.Voice", withService("other/.A", "app/.Voice"))
        assertEquals("app/.Voice:other/.A", withService("app/.Voice:other/.A", "app/.Voice"))
    }
}
