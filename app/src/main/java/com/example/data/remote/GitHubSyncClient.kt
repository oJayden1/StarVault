package com.example.data.remote

import com.example.data.model.StarredRepo
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import java.text.DateFormat
import java.util.Date
import kotlin.coroutines.coroutineContext
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
private data class GitHubOwnerDto(
    val login: String = ""
)

@Serializable
private data class GitHubRepoDto(
    val id: Long,
    val name: String,
    @SerialName("full_name") val fullName: String,
    val owner: GitHubOwnerDto = GitHubOwnerDto(),
    val description: String? = null,
    @SerialName("html_url") val htmlUrl: String,
    val language: String? = null,
    @SerialName("stargazers_count") val stargazersCount: Int = 0,
    val topics: List<String> = emptyList(),
    @SerialName("updated_at") val updatedAt: String = ""
)

@Serializable
private data class GitHubUserDto(
    val login: String,
    val name: String? = null
)

@Serializable
private data class GitHubReadmeDto(
    val content: String? = null,
    val encoding: String? = null
)

class GitHubApiException(message: String, cause: Throwable? = null) : Exception(message, cause)

open class GitHubSyncClient(
    private val tokenProvider: () -> String = { "" }
) {

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    suspend fun testConnection(personalAccessToken: String): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val token = personalAccessToken.trim()
                if (token.isEmpty()) {
                    return@withContext Result.failure(
                        GitHubApiException("Enter your GitHub Personal Access Token first.")
                    )
                }

                val connection = openGitHubGetConnection(
                    urlString = "https://api.github.com/user",
                    token = token
                )
                try {
                    val code = connection.responseCode
                    if (code !in 200..299) {
                        throw buildHttpException(connection, code)
                    }
                    val body = connection.inputStream.bufferedReader().use { it.readText() }
                    val user = json.decodeFromString<GitHubUserDto>(body)
                    Result.success(user.login)
                } finally {
                    connection.disconnect()
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Throwable) {
                Result.failure(mapNetworkException(e))
            }
        }

    open suspend fun fetchStarredRepos(
        personalAccessToken: String,
        onProgress: (fetchedCount: Int) -> Unit = {}
    ): Result<List<StarredRepo>> = withContext(Dispatchers.IO) {
        try {
            val token = personalAccessToken.trim()
            if (token.isEmpty()) {
                return@withContext Result.failure(
                    GitHubApiException("Enter your GitHub Personal Access Token in Settings.")
                )
            }

            val collected = mutableListOf<StarredRepo>()
            var nextUrl: String? = "https://api.github.com/user/starred?per_page=100&page=1"
            var orderIndex = 0

            while (nextUrl != null) {
                coroutineContext.ensureActive()

                val connection = openGitHubGetConnection(urlString = nextUrl, token = token)
                try {
                    val code = connection.responseCode
                    if (code !in 200..299) {
                        throw buildHttpException(connection, code)
                    }

                    val body = connection.inputStream.bufferedReader().use { it.readText() }
                    coroutineContext.ensureActive()

                    val pageItems = json.decodeFromString<List<GitHubRepoDto>>(body)
                    pageItems.forEach { dto ->
                        collected += StarredRepo(
                            id = dto.id,
                            fullName = dto.fullName,
                            name = dto.name,
                            owner = dto.owner.login.ifBlank {
                                dto.fullName.substringBefore('/', "")
                            },
                            description = dto.description,
                            htmlUrl = dto.htmlUrl,
                            language = dto.language,
                            stargazersCount = dto.stargazersCount,
                            githubTopics = dto.topics,
                            updatedAt = dto.updatedAt,
                            starredOrderIndex = orderIndex++
                        )
                    }

                    onProgress(collected.size)
                    nextUrl = parseNextLinkUrl(connection.getHeaderField("Link"))
                } finally {
                    connection.disconnect()
                }
            }

            Result.success(collected)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Throwable) {
            Result.failure(mapNetworkException(e))
        }
    }

    /**
     * Fetches newly starred repositories sorted newest-first and stops paginating as soon as a
     * response page contains any repository ID already stored locally.
     */
    open suspend fun fetchDeltaStarredRepos(
        personalAccessToken: String,
        knownRepoIds: Set<Long>
    ): Result<List<StarredRepo>> = withContext(Dispatchers.IO) {
        try {
            val token = personalAccessToken.trim()
            if (token.isEmpty()) {
                return@withContext Result.failure(
                    GitHubApiException("Enter your GitHub Personal Access Token in Settings.")
                )
            }

            val collectedNew = mutableListOf<StarredRepo>()
            var nextUrl: String? =
                "https://api.github.com/user/starred?per_page=100&page=1&sort=created&direction=desc"

            while (nextUrl != null) {
                coroutineContext.ensureActive()

                val connection = openGitHubGetConnection(urlString = nextUrl, token = token)
                try {
                    val code = connection.responseCode
                    if (code !in 200..299) {
                        throw buildHttpException(connection, code)
                    }

                    val body = connection.inputStream.bufferedReader().use { it.readText() }
                    coroutineContext.ensureActive()

                    val (pageNew, encounteredKnown) = parseDeltaPage(
                        rawJson = body,
                        knownRepoIds = knownRepoIds,
                        startOrderIndex = collectedNew.size
                    )
                    collectedNew += pageNew

                    if (encounteredKnown) {
                        break
                    }
                    nextUrl = parseNextLinkUrl(connection.getHeaderField("Link"))
                } finally {
                    connection.disconnect()
                }
            }

            Result.success(collectedNew)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Throwable) {
            Result.failure(mapNetworkException(e))
        }
    }

    internal fun parseDeltaPage(
        rawJson: String,
        knownRepoIds: Set<Long>,
        startOrderIndex: Int = 0
    ): Pair<List<StarredRepo>, Boolean> {
        val pageItems = json.decodeFromString<List<GitHubRepoDto>>(rawJson)
        val newRepos = mutableListOf<StarredRepo>()
        var encounteredKnown = false
        var orderIndex = startOrderIndex

        for (dto in pageItems) {
            if (dto.id in knownRepoIds) {
                encounteredKnown = true
            } else {
                newRepos += StarredRepo(
                    id = dto.id,
                    fullName = dto.fullName,
                    name = dto.name,
                    owner = dto.owner.login.ifBlank {
                        dto.fullName.substringBefore('/', "")
                    },
                    description = dto.description,
                    htmlUrl = dto.htmlUrl,
                    language = dto.language,
                    stargazersCount = dto.stargazersCount,
                    githubTopics = dto.topics,
                    updatedAt = dto.updatedAt,
                    starredOrderIndex = orderIndex++
                )
            }
        }
        return newRepos to encounteredKnown
    }

    /**
     * Fetches a repository's README via GitHub REST API, Base64-decodes it, strips markdown
     * image/badge syntax, and truncates to the first 1,500 characters. Returns null on 404 or error.
     */
    open suspend fun fetchTruncatedReadme(owner: String, repo: String): String? =
        withContext(Dispatchers.IO) {
            try {
                val safeOwner = encodePathSegment(owner)
                val safeRepo = encodePathSegment(repo)
                val url = "https://api.github.com/repos/$safeOwner/$safeRepo/readme"
                val token = tokenProvider().trim()
                val connection = openGitHubGetConnection(urlString = url, token = token)

                try {
                    val code = connection.responseCode
                    if (code == HttpURLConnection.HTTP_NOT_FOUND || code !in 200..299) {
                        return@withContext null
                    }
                    val body = connection.inputStream.bufferedReader().use { it.readText() }
                    val dto = json.decodeFromString<GitHubReadmeDto>(body)
                    val encodedContent = dto.content?.takeIf { it.isNotBlank() } ?: return@withContext null
                    decodeAndCleanReadme(encodedContent)
                } finally {
                    connection.disconnect()
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }
        }

    private fun openGitHubGetConnection(urlString: String, token: String): HttpURLConnection {
        val url = URL(urlString)
        return (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Accept", "application/vnd.github+json")
            if (token.isNotEmpty()) {
                setRequestProperty("Authorization", "Bearer $token")
            }
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", "StarVault-Android")
        }
    }

    private fun buildHttpException(connection: HttpURLConnection, code: Int): GitHubApiException {
        val rateRemaining = connection.getHeaderField("X-RateLimit-Remaining")
        val rateResetHeader = connection.getHeaderField("X-RateLimit-Reset")
        val errBody = runCatching {
            connection.errorStream?.bufferedReader()?.use { it.readText() }
        }.getOrNull().orEmpty()

        val message = when (code) {
            HttpURLConnection.HTTP_UNAUTHORIZED ->
                "Invalid or expired GitHub token — check Settings"
            HttpURLConnection.HTTP_FORBIDDEN, 429 -> {
                val isRateLimited = code == 429 ||
                    rateRemaining == "0" ||
                    errBody.contains("rate limit", ignoreCase = true)
                if (isRateLimited) {
                    formatRateLimitMessage(rateResetHeader)
                } else {
                    "GitHub access forbidden (403) — verify your token permissions"
                }
            }
            else -> "GitHub API error (HTTP $code)"
        }
        return GitHubApiException(message)
    }

    private fun mapNetworkException(e: Throwable): GitHubApiException {
        if (e is GitHubApiException) return e
        val msg = when (e) {
            is UnknownHostException, is ConnectException ->
                "No internet connection — check your network and try again"
            is SocketTimeoutException ->
                "GitHub request timed out — please try again"
            is IOException ->
                "Network error while contacting GitHub — please try again"
            else -> e.message ?: "GitHub sync failed"
        }
        return GitHubApiException(msg, e)
    }

    companion object {
        private val LINK_NEXT_REGEX = Regex("""<([^>]+)>\s*;\s*[^,]*rel\s*=\s*"next"""")
        private val LINKED_BADGE_REGEX = Regex("""\[!\[[^\]]*\]\([^\)]*\)\]\([^\)]*\)""")
        private val REF_BADGE_REGEX = Regex("""\[!\[[^\]]*\]\[[^\]]*\]\]\[[^\]]*\]""")
        private val IMAGE_REGEX = Regex("""!\[[^\]]*\]\([^\)]*\)""")
        private val REF_IMAGE_REGEX = Regex("""!\[[^\]]*\]\[[^\]]*\]""")
        private val HTML_IMG_REGEX = Regex("""<img\b[^>]*>""", RegexOption.IGNORE_CASE)
        private val MULTI_NEWLINE_REGEX = Regex("""\n{3,}""")

        fun parseNextLinkUrl(linkHeader: String?): String? {
            if (linkHeader.isNullOrBlank()) return null
            return LINK_NEXT_REGEX.find(linkHeader)?.groupValues?.getOrNull(1)
        }

        fun formatRateLimitMessage(rateResetEpochSecondsHeader: String?): String {
            val epochSeconds = rateResetEpochSecondsHeader?.trim()?.toLongOrNull()
            return if (epochSeconds != null && epochSeconds > 0L) {
                val resetTime = DateFormat.getTimeInstance(DateFormat.SHORT)
                    .format(Date(epochSeconds * 1000L))
                "GitHub rate limit exceeded — resets at $resetTime"
            } else {
                "GitHub rate limit exceeded — try again later"
            }
        }

        @OptIn(ExperimentalEncodingApi::class)
        fun decodeAndCleanReadme(base64Content: String): String? {
            val sanitized = base64Content.replace("\n", "").replace("\r", "").trim()
            if (sanitized.isEmpty()) return null
            val decoded = runCatching {
                Base64.decode(sanitized).toString(Charsets.UTF_8)
            }.getOrNull() ?: return null
            return cleanReadmeMarkdown(decoded)
        }

        fun cleanReadmeMarkdown(rawMarkdown: String): String {
            val stripped = rawMarkdown
                .replace(LINKED_BADGE_REGEX, "")
                .replace(REF_BADGE_REGEX, "")
                .replace(IMAGE_REGEX, "")
                .replace(REF_IMAGE_REGEX, "")
                .replace(HTML_IMG_REGEX, "")
                .replace("\r\n", "\n")
                .replace(MULTI_NEWLINE_REGEX, "\n\n")
                .trim()
            return stripped.take(1500)
        }

        private fun encodePathSegment(segment: String): String {
            return URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
        }
    }
}
