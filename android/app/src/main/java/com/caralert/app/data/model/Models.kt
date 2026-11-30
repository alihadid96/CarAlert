package com.caralert.app.data.model

import com.google.gson.JsonElement

data class User(val id: String, val name: String, val email: String, val phone: String?, val lang: String?)
data class AuthResponse(val token: String, val user: User)

data class Customer(
    val id: String, val name: String, val phone: String?, val notes: String?,
    val telegramLinked: Boolean, val telegramName: String?, val linkedAt: String?, val linkUrl: String?,
    val carCount: Int?, val alertCount: Int?, val createdAt: String?,
)

data class Car(
    val id: String, val customerId: String, val customerName: String?, val name: String, val brand: String?, val model: String?, val color: String?, val plate: String?,
    val active: Boolean, val scanCount: Int, val qrUrl: String, val createdAt: String?,
    val alertCount: Int?, val lastAlertAt: String?,
)

data class AlertItem(
    val id: String, val ref: String, val carId: String, val carName: String?,
    val customerId: String?, val customerName: String?, val customerPhone: String?,
    val type: String, val message: String?,
    val createdAt: String, val acknowledgedAt: String?, val ackVia: String?,
    val escalationState: String, val escalateAt: String?, val escalatedAt: String?,
    val notifyResult: JsonElement?, val escalationResult: JsonElement?,
)
data class AckResponse(val ok: Boolean, val changed: Boolean, val alert: AlertItem?)

data class TypeCount(val type: String, val n: Int)
data class CarStat(val carId: String, val name: String, val scans: Int, val alerts: Int)
data class DayCount(val day: String, val n: Int)
data class Stats(
    val total: Int, val acknowledged: Int, val escalated: Int, val avgAckSeconds: Int?, val last30Days: Int,
    val totalScans: Int, val byType: List<TypeCount>, val byCar: List<CarStat>, val daily: List<DayCount>,
    val customers: Int, val customersLinked: Int,
)

data class Availability(val push: Boolean, val telegram: Boolean)
data class NotifSettings(
    val pushEnabled: Boolean, val adminCopyAll: Boolean, val adminOnEscalation: Boolean,
    val telegramEnabled: Boolean, val telegramLinked: Boolean, val escalationSeconds: Int,
    val adminDevices: Int, val telegramBot: String?, val available: Availability,
)
data class TelegramLink(val url: String, val expiresInSeconds: Int)

data class FcmConfig(val apiKey: String, val appId: String, val projectId: String, val senderId: String)
data class AppConfig(val publicBaseUrl: String?, val fcm: FcmConfig?, val telegramBot: String?)

data class ApiError(val error: String?, val message: String?)
