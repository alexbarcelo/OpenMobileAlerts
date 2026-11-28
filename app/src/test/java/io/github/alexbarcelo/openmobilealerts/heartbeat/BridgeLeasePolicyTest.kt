package io.github.alexbarcelo.openmobilealerts.heartbeat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeLeasePolicyTest {
    private val registeredAt = 1_000_000L
    private val ttl = 259_200L
    private val expiresAt = registeredAt + ttl * 1000L

    @Test
    fun `lease ends ttl after registration`() {
        assertEquals(expiresAt, BridgeLeasePolicy.expiresAt(registeredAt, ttl))
        assertNull(BridgeLeasePolicy.expiresAt(registeredAt, null))
        assertNull(BridgeLeasePolicy.expiresAt(registeredAt, 0))
    }

    @Test
    fun `renew once half the lease has passed`() {
        val half = registeredAt + ttl * 500L
        assertEquals(half, BridgeLeasePolicy.renewAt(registeredAt, expiresAt))
        assertFalse(BridgeLeasePolicy.needsRenewal(registeredAt, expiresAt, registeredAt + 60_000))
        assertFalse(BridgeLeasePolicy.needsRenewal(registeredAt, expiresAt, half))
        assertTrue(BridgeLeasePolicy.needsRenewal(registeredAt, expiresAt, half + 1))
        assertTrue(BridgeLeasePolicy.needsRenewal(registeredAt, expiresAt, expiresAt + 1))
    }

    @Test
    fun `without a ttl the periodic sync renews`() {
        assertFalse(BridgeLeasePolicy.needsRenewal(registeredAt, null, Long.MAX_VALUE))
        assertFalse(BridgeLeasePolicy.needsRenewal(null, null, Long.MAX_VALUE))
        assertNull(BridgeLeasePolicy.renewAt(registeredAt, registeredAt))
    }
}
