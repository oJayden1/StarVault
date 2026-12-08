package com.example.data.remote.ai

import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class AiHttpException(
    val statusCode: Int,
    override val message: String,
    cause: Throwable? = null
) : Exception(message, cause)

interface AiProvider {
    suspend fun testKey(
        apiKey: String,
        modelId: String,
        baseUrl: String = ""
    ): Result<String>

    suspend fun generateJson(
        apiKey: String,
        modelId: String,
        baseUrl: String = "",
        systemPrompt: String,
        userPrompt: String
    ): Result<String>
}

class GeminiAiProvider : AiProvider {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun testKey(
        apiKey: String,
        modelId: String,
        baseUrl: String
    ): Result<String> = executeRequest(
        apiKey = apiKey,
        modelId = modelId,
        systemPrompt = null,
        userPrompt = "Reply with OK",
        expectJson = false
    )

    override suspend fun generateJson(
        apiKey: String,
        modelId: String,
        baseUrl: String,
        systemPrompt: String,
        userPrompt: String
    ): Result<String> = executeRequest(
        apiKey = apiKey,
        modelId = modelId,
        systemPrompt = systemPrompt,
        userPrompt = userPrompt,
        expectJson = true
    )

    private suspend fun executeRequest(
        apiKey: String,
        modelId: String,
        systemPrompt: String?,
        userPrompt: String,
        expectJson: Boolean
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val cleanKey = apiKey.trim()
            if (cleanKey.isEmpty()) {
                return@withContext Result.failure(
                    AiHttpException(0, "Enter your Gemini API key in Settings first.")
                )
            }
            val cleanModel = modelId.trim().ifEmpty { "gemini-3.5-flash-lite" }
            val encodedModel = URLEncoder.encode(cleanModel, "UTF-8").replace("+", "%20")
            val encodedKey = URLEncoder.encode(cleanKey, "UTF-8")
            val endpoint =
                "https://generativelanguage.googleapis.com/v1beta/models/$encodedModel:generateContent?key=$encodedKey"

            val payload = buildJsonObject {
                if (!systemPrompt.isNullOrBlank()) {
                    put("systemInstruction", buildJsonObject {
                        put("parts", buildJsonArray {
                            add(buildJsonObject { put("text", systemPrompt) })
                        })
                    })
                }
                put("contents", buildJsonArray {
                    add(buildJsonObject {
                        put("role", "user")
                        put("parts", buildJsonArray {
                            add(buildJsonObject { put("text", userPrompt) })
                        })
                    })
                })
                if (expectJson) {
                    put("generationConfig", buildJsonObject {
                        put("responseMimeType", "application/json")
                        put("temperature", 0.2)
                    })
                } else {
                    put("generationConfig", buildJsonObject {
                        put("maxOutputTokens", 16)
                        put("temperature", 0.0)
                    })
                }
            }.toString()

            val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 20_000
                readTimeout = 45_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("User-Agent", "StarVault-Android")
            }

            try {
                connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                if (code !in 200..299) {
                    val errBody = runCatching {
                        connection.errorStream?.bufferedReader()?.use { it.readText() }
                    }.getOrNull().orEmpty()
                    throw AiHttpException(code, extractApiErrorMessage(json, code, errBody))
                }

                val body = connection.inputStream.bufferedReader().use { it.readText() }
                val root = json.parseToJsonElement(body).jsonObject
                val text = extractGeminiText(root)
                    ?: throw AiHttpException(500, "Gemini returned an empty response.")
                Result.success(text.trim())
            } finally {
                connection.disconnect()
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Throwable) {
            Result.failure(mapAiNetworkException(e))
        }
    }

    private fun extractGeminiText(root: JsonObject): String? {
        val candidates = root["candidates"] as? JsonArray ?: return null
        val first = candidates.firstOrNull()?.jsonObject ?: return null
        val content = first["content"] as? JsonObject ?: return null
        val parts = content["parts"] as? JsonArray ?: return null
        return parts.mapNotNull { part ->
            (part as? JsonObject)?.get("text")?.let { (it as? JsonPrimitive)?.content }
        }.joinToString("").takeIf { it.isNotBlank() }
    }
}

class OpenAiCompatibleProvider : AiProvider {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun testKey(
        apiKey: String,
        modelId: String,
        baseUrl: String
    ): Result<String> = executeChatCompletion(
        apiKey = apiKey,
        modelId = modelId,
        baseUrl = baseUrl,
        systemPrompt = null,
        userPrompt = "Reply with OK",
        maxTokens = 16
    )

    override suspend fun generateJson(
        apiKey: String,
        modelId: String,
        baseUrl: String,
        systemPrompt: String,
        userPrompt: String
    ): Result<String> = executeChatCompletion(
        apiKey = apiKey,
        modelId = modelId,
        baseUrl = baseUrl,
        systemPrompt = systemPrompt,
        userPrompt = userPrompt,
        maxTokens = null
    )

    private suspend fun executeChatCompletion(
        apiKey: String,
        modelId: String,
        baseUrl: String,
        systemPrompt: String?,
        userPrompt: String,
        maxTokens: Int?
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val cleanKey = apiKey.trim()
            if (cleanKey.isEmpty()) {
                return@withContext Result.failure(
                    AiHttpException(0, "Enter your API key in Settings first.")
                )
            }
            val cleanModel = modelId.trim().ifEmpty { "gpt-4o-mini" }
            val endpoint = resolveOpenAiEndpoint(baseUrl)

            val payload = buildJsonObject {
                put("model", cleanModel)
                put("messages", buildJsonArray {
                    if (!systemPrompt.isNullOrBlank()) {
                        add(buildJsonObject {
                            put("role", "system")
                            put("content", systemPrompt)
                        })
                    }
                    add(buildJsonObject {
                        put("role", "user")
                        put("content", userPrompt)
                    })
                })
                put("temperature", if (maxTokens != null) 0.0 else 0.2)
                if (maxTokens != null) {
                    put("max_tokens", maxTokens)
                }
            }.toString()

            val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 20_000
                readTimeout = 45_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Authorization", "Bearer $cleanKey")
                setRequestProperty("User-Agent", "StarVault-Android")
            }

            try {
                connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                if (code !in 200..299) {
                    val errBody = runCatching {
                        connection.errorStream?.bufferedReader()?.use { it.readText() }
                    }.getOrNull().orEmpty()
                    throw AiHttpException(code, extractApiErrorMessage(json, code, errBody))
                }

                val body = connection.inputStream.bufferedReader().use { it.readText() }
                val root = json.parseToJsonElement(body).jsonObject
                val choices = root["choices"] as? JsonArray
                val content = choices?.firstOrNull()?.jsonObject
                    ?.get("message")?.jsonObject
                    ?.get("content")?.jsonPrimitive?.content
                    ?.takeIf { it.isNotBlank() }
                    ?: throw AiHttpException(500, "Provider returned an empty response.")
                Result.success(content.trim())
            } finally {
                connection.disconnect()
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Throwable) {
            Result.failure(mapAiNetworkException(e))
        }
    }

    companion object {
        const val DEFAULT_ENDPOINT = "https://api.openai.com/v1/chat/completions"

        fun resolveOpenAiEndpoint(configuredUrl: String): String {
            val trimmed = configuredUrl.trim()
            if (trimmed.isEmpty()) return DEFAULT_ENDPOINT
            if (trimmed.endsWith("/chat/completions", ignoreCase = true)) return trimmed
            if (trimmed.endsWith("/v1", ignoreCase = true) || trimmed.endsWith("/v1/", ignoreCase = true)) {
                return "${trimmed.trimEnd('/')}/chat/completions"
            }
            return trimmed
        }
    }
}

private fun extractApiErrorMessage(json: Json, code: Int, errBody: String): String {
    val parsedMsg = runCatching {
        val elem = json.parseToJsonElement(errBody)
        when (elem) {
            is JsonObject -> elem["error"]?.jsonObject?.get("message")?.jsonPrimitive?.content
                ?: elem["message"]?.jsonPrimitive?.content
            is JsonArray -> elem.firstOrNull()?.jsonObject?.get("error")?.jsonObject?.get("message")?.jsonPrimitive?.content
            else -> null
        }
    }.getOrNull()

    return if (!parsedMsg.isNullOrBlank()) {
        "HTTP $code: $parsedMsg"
    } else if (errBody.isNotBlank()) {
        "HTTP $code: ${errBody.take(180)}"
    } else {
        "AI request failed (HTTP $code)"
    }
}

private fun mapAiNetworkException(e: Throwable): AiHttpException {
    if (e is AiHttpException) return e
    val msg = when (e) {
        is UnknownHostException, is ConnectException ->
            "No internet connection or unreachable endpoint"
        is SocketTimeoutException ->
            "AI request timed out — please try again"
        is IOException ->
            "Network error while contacting AI provider: ${e.message ?: "I/O failure"}"
        else -> e.message ?: "AI request failed"
    }
    return AiHttpException(0, msg, e)
}
