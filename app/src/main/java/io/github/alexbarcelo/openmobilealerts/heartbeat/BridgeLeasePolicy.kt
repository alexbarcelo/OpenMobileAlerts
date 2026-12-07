package io.github.alexbarcelo.openmobilealerts.heartbeat

/**
 * Renewal of the device's registration lease at the bridge (protocol §4.3.1). The bridge keeps
 * registrations in memory for `ttl` seconds and forgets them on restart; the app registers again
 * at least every `ttl / 2`.
 */
object BridgeLeasePolicy {
    /** End of a lease of [ttlSeconds] granted at [registeredAt], or null if the bridge sent no `ttl`. */
    fun expiresAt(registeredAt: Long, ttlSeconds: Long?): Long? =
        ttlSeconds?.takeIf { it > 0 }?.let { registeredAt + it * 1000L }

    /** Time after which the lease should be renewed: half of it has passed. */
    fun renewAt(registeredAt: Long?, expiresAt: Long?): Long? {
        if (registeredAt == null || expiresAt == null || expiresAt <= registeredAt) return null
        return registeredAt + (expiresAt - registeredAt) / 2
    }

    /**
     * True if the lease should be renewed now. Without a known lease (no registration yet, or no
     * `ttl` from the bridge) this is false and the periodic sync does the renewing.
     */
    fun needsRenewal(registeredAt: Long?, expiresAt: Long?, now: Long): Boolean =
        renewAt(registeredAt, expiresAt)?.let { now > it } ?: false

    /** Syncs skip registering when the current endpoint was registered less than this ago. */
    const val SYNC_DEBOUNCE_MS = 10 * 60_000L

    /**
     * True if a sync should register (renew) now: the current endpoint is not registered, or its last
     * registration is at least [SYNC_DEBOUNCE_MS] old. Endpoint changes and checks always register.
     */
    fun shouldRegisterOnSync(isRegistered: Boolean, registeredAt: Long?, now: Long): Boolean =
        !isRegistered || registeredAt == null || now - registeredAt !in 0 until SYNC_DEBOUNCE_MS
}
