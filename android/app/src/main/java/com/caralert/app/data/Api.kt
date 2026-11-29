package com.caralert.app.data

import com.caralert.app.data.model.*
import com.google.gson.Gson
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.*
import java.io.IOException
import java.util.concurrent.TimeUnit

interface CarAlertApi {
    @GET("api/config") suspend fun config(): AppConfig

    @POST("api/auth/login") suspend fun login(@Body body: Map<String, String>): AuthResponse
    @POST("api/auth/register") suspend fun register(@Body body: Map<String, String?>): AuthResponse

    @GET("api/me") suspend fun me(): User
    @PATCH("api/me") suspend fun updateMe(@Body body: Map<String, String?>): User
    @POST("api/me/password") suspend fun changePassword(@Body body: Map<String, String>): Map<String, Any>
    @HTTP(method = "DELETE", path = "api/me", hasBody = true) suspend fun deleteMe(@Body body: Map<String, String>): Map<String, Any>

    @GET("api/customers") suspend fun customers(): List<Customer>
    @GET("api/customers/{id}") suspend fun customer(@Path("id") id: String): Customer
    @POST("api/customers") suspend fun createCustomer(@Body body: Map<String, String?>): Customer
    @PATCH("api/customers/{id}") suspend fun updateCustomer(@Path("id") id: String, @Body body: Map<String, String?>): Customer
    @DELETE("api/customers/{id}") suspend fun deleteCustomer(@Path("id") id: String): Map<String, Any>
    @POST("api/customers/{id}/telegram-link") suspend fun newCustomerLink(@Path("id") id: String): Customer
    @POST("api/customers/{id}/test") suspend fun testCustomer(@Path("id") id: String): Map<String, Any>

    @GET("api/cars") suspend fun cars(@Query("customerId") customerId: String? = null): List<Car>
    @GET("api/cars/{id}") suspend fun car(@Path("id") id: String): Car
    @POST("api/cars") suspend fun createCar(@Body body: Map<String, String?>): Car
    @PATCH("api/cars/{id}") suspend fun updateCar(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Car
    @POST("api/cars/{id}/regenerate-qr") suspend fun regenerateQr(@Path("id") id: String): Car
    @DELETE("api/cars/{id}") suspend fun deleteCar(@Path("id") id: String): Map<String, Any>

    @GET("api/alerts") suspend fun alerts(@Query("carId") carId: String? = null, @Query("customerId") customerId: String? = null,
                                          @Query("limit") limit: Int = 100, @Query("before") before: String? = null): List<AlertItem>
    @GET("api/alerts/{id}") suspend fun alert(@Path("id") id: String): AlertItem
    @POST("api/alerts/{id}/ack") suspend fun ack(@Path("id") id: String, @Body body: Map<String, String> = mapOf("via" to "app")): AckResponse

    @GET("api/stats") suspend fun stats(): Stats

    @POST("api/devices") suspend fun registerDevice(@Body body: Map<String, String>): Map<String, Any>
    @HTTP(method = "DELETE", path = "api/devices", hasBody = true) suspend fun unregisterDevice(@Body body: Map<String, String>): Map<String, Any>

    @GET("api/settings") suspend fun settings(): NotifSettings
    @PATCH("api/settings") suspend fun updateSettings(@Body body: Map<String, @JvmSuppressWildcards Any>): NotifSettings
    @POST("api/settings/telegram/link") suspend fun telegramLink(): TelegramLink
    @DELETE("api/settings/telegram") suspend fun telegramUnlink(): NotifSettings
    @POST("api/settings/test") suspend fun sendTest(@Body body: Map<String, String>): Map<String, Any>
}

object Api {
    private var cachedBase: String? = null
    private var cached: CarAlertApi? = null
    val gson = Gson()

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val token = Prefs.token
                val req = if (token.isNullOrEmpty()) chain.request()
                else chain.request().newBuilder().header("Authorization", "Bearer $token").build()
                chain.proceed(req)
            }
            .build()
    }

    /** Retrofit instance for the configured server (rebuilt when the address changes). */
    val service: CarAlertApi
        @Synchronized get() {
            val base = normalize(Prefs.serverUrl)
            if (cached == null || base != cachedBase) {
                cached = Retrofit.Builder().baseUrl(base).client(http)
                    .addConverterFactory(GsonConverterFactory.create(gson)).build()
                    .create(CarAlertApi::class.java)
                cachedBase = base
            }
            return cached!!
        }

    fun normalize(url: String): String {
        var u = url.trim().ifEmpty { "http://localhost" }
        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://$u"
        return if (u.endsWith("/")) u else "$u/"
    }

    /** Human readable error message (server message when available). */
    fun errorMessage(t: Throwable, networkText: String): String = when (t) {
        is HttpException -> parse(t.response()?.errorBody())?.message ?: "HTTP ${t.code()}"
        is IOException -> networkText
        else -> t.message ?: networkText
    }

    fun isUnauthorized(t: Throwable) = t is HttpException && t.code() == 401

    private fun parse(body: ResponseBody?): ApiError? = try {
        body?.string()?.let { gson.fromJson(it, ApiError::class.java) }
    } catch (_: Exception) { null }
}
