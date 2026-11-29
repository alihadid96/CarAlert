package com.caralert.app.push

import android.os.Bundle
import java.time.Instant

/** Parsed FCM data payload sent to the admin's phone (see backend services/alerts.js). */
data class PushData(
    val kind: String, val alertId: String, val ref: String, val type: String, val message: String,
    val carName: String, val customerName: String, val customerPhone: String, val customerLinked: Boolean,
    val createdAtMillis: Long, val test: Boolean,
) {
    fun toBundle() = Bundle().apply {
        putString("kind", kind); putString("alertId", alertId); putString("ref", ref); putString("type", type)
        putString("message", message); putString("carName", carName); putString("customerName", customerName)
        putString("customerPhone", customerPhone); putBoolean("customerLinked", customerLinked)
        putLong("createdAt", createdAtMillis); putBoolean("test", test)
    }

    companion object {
        fun from(m: Map<String, String>) = PushData(
            kind = m["kind"].orEmpty(), alertId = m["alertId"].orEmpty(), ref = m["ref"].orEmpty(), type = m["type"].orEmpty(),
            message = m["message"].orEmpty(), carName = m["carName"].orEmpty(), customerName = m["customerName"].orEmpty(),
            customerPhone = m["customerPhone"].orEmpty(), customerLinked = m["customerLinked"] != "0",
            createdAtMillis = runCatching { Instant.parse(m["createdAt"]).toEpochMilli() }.getOrDefault(System.currentTimeMillis()),
            test = m["test"] == "1",
        )
        fun from(b: Bundle) = PushData(
            kind = b.getString("kind").orEmpty(), alertId = b.getString("alertId").orEmpty(), ref = b.getString("ref").orEmpty(),
            type = b.getString("type").orEmpty(), message = b.getString("message").orEmpty(), carName = b.getString("carName").orEmpty(),
            customerName = b.getString("customerName").orEmpty(), customerPhone = b.getString("customerPhone").orEmpty(),
            customerLinked = b.getBoolean("customerLinked", true), createdAtMillis = b.getLong("createdAt"), test = b.getBoolean("test"),
        )
    }
}
