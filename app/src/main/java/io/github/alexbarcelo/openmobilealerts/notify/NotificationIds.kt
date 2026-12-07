package io.github.alexbarcelo.openmobilealerts.notify

import java.nio.ByteBuffer
import java.security.MessageDigest

/** Stable notification ids and group keys derived from profile and alert identity. */
object NotificationIds {
    fun alert(profileId: String, fingerprint: String): Int = hash("alert", profileId, fingerprint)

    /** The per-profile pipeline problem notification (same id as the 0.2 "lost contact" one). */
    fun pipeline(profileId: String): Int = hash("heartbeat", profileId)

    fun test(profileId: String): Int = hash("test", profileId)

    fun groupSummary(group: String): Int = hash("group", group)

    fun group(profileId: String, groupKey: String?): String = "oma:$profileId:${groupKey ?: "-"}"

    private fun hash(vararg parts: String): Int {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(parts.joinToString("\u0000").toByteArray(Charsets.UTF_8))
        return ByteBuffer.wrap(digest, 0, Int.SIZE_BYTES).int
    }
}
