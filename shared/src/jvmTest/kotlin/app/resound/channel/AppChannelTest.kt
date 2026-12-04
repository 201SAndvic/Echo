package app.resound.channel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppChannelTest {
    @Test fun directUsesIndependentDistribution() {
        val channel = AppChannel.fromId("direct")
        assertEquals(AppChannel.DIRECT, channel)
        assertFalse(channel.selfUpdateEnabled)
        assertEquals(PaymentChannels(false, false, false), channel.paymentChannels)
    }

    @Test fun storeDisablesSelfUpdateAndAllPayments() {
        val channel = AppChannel.fromId("store")
        assertEquals(AppChannel.STORE, channel)
        assertFalse(channel.selfUpdateEnabled)
        assertEquals(PaymentChannels(redemptionCode = false, wechat = false, alipay = false), channel.paymentChannels)
    }
}
