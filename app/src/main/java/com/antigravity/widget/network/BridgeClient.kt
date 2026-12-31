package com.antigravity.widget.network

import com.antigravity.widget.data.BridgeStatusResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed class BridgeFetchResult {
    data class Success(
        val response: BridgeStatusResponse,
        val fetchedAtEpochMs: Long
    ) : BridgeFetchResult()

    data class Failure(
        val message: String,
        val fetchedAtEpochMs: Long
    ) : BridgeFetchResult()

    data object Skipped : BridgeFetchResult()
}

class BridgeClient(
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val json: Json = defaultJson()
) {

    suspend fun fetchStatus(
        rawBridgeUrl: String,
        bearerToken: String = ""
    ): BridgeFetchResult = withContext(Dispatchers.IO) {
        val trimmed = rawBridgeUrl.trim()
        if (trimmed.isEmpty()) return@withContext BridgeFetchResult.Skipped

        val now = System.currentTimeMillis()
        val resolvedUrl = normalizeStatusUrl(trimmed)
            ?: return@withContext BridgeFetchResult.Failure(
                message = "Invalid bridge URL",
                fetchedAtEpochMs = now
            )

        val requestBuilder = Request.Builder()
            .url(resolvedUrl)
            .get()
            .header("Accept", "application/json")

        val token = bearerToken.trim()
        if (token.isNotEmpty()) {
            requestBuilder.header("Authorization", "Bearer $token")
        }

        return@withContext try {
            httpClient.newCall(requestBuilder.build()).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@use BridgeFetchResult.Failure(
                        message = "HTTP ${response.code}${if (response.message.isNotBlank()) " ${response.message}" else ""}",
                        fetchedAtEpochMs = System.currentTimeMillis()
                    )
                }
                if (body.isBlank()) {
                    return@use BridgeFetchResult.Failure(
                        message = "Empty response body",
                        fetchedAtEpochMs = System.currentTimeMillis()
                    )
                }
                parseStatusPayload(body, System.currentTimeMillis())
            }
        } catch (e: IOException) {
            BridgeFetchResult.Failure(
                message = e.localizedMessage ?: "Network unreachable",
                fetchedAtEpochMs = System.currentTimeMillis()
            )
        } catch (e: Exception) {
            BridgeFetchResult.Failure(
                message = e.localizedMessage ?: "Unexpected fetch error",
                fetchedAtEpochMs = System.currentTimeMillis()
            )
        }
    }

    fun parseStatusPayload(
        rawJson: String,
        fetchedAtEpochMs: Long = System.currentTimeMillis()
    ): BridgeFetchResult {
        return try {
            val parsed = json.decodeFromString<BridgeStatusResponse>(rawJson)
            BridgeFetchResult.Success(
                response = parsed,
                fetchedAtEpochMs = fetchedAtEpochMs
            )
        } catch (e: Exception) {
            BridgeFetchResult.Failure(
                message = "Malformed JSON: ${e.message?.take(80) ?: "parse error"}",
                fetchedAtEpochMs = fetchedAtEpochMs
            )
        }
    }

    companion object {
        fun normalizeStatusUrl(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val withScheme = if (trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true)
            ) {
                trimmed
            } else {
                "http://$trimmed"
            }
            val parsed = withScheme.toHttpUrlOrNull() ?: return null
            val isRootPath = parsed.encodedPath.isEmpty() || parsed.encodedPath == "/"
            return if (isRootPath) {
                parsed.newBuilder().addPathSegment("status").build().toString()
            } else {
                parsed.toString()
            }
        }

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

        fun defaultJson(): Json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            coerceInputValues = true
            encodeDefaults = true
        }
    }
}
