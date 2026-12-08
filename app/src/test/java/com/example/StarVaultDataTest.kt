package com.example

import com.example.data.local.SampleStarsProvider
import com.example.data.model.StarredRepo
import com.example.data.model.VaultLibrarySnapshot
import com.example.data.remote.GitHubSyncClient
import com.example.data.remote.ai.AiJsonParser
import com.example.data.remote.ai.OpenAiCompatibleProvider
import com.example.data.repository.StarVaultRepository
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StarVaultDataTest {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun mergeGitHubUpdate_preservesUserAndAiFields() {
        val existing = StarredRepo(
            id = 42L,
            fullName = "octocat/hello-world",
            name = "hello-world",
            owner = "octocat",
            description = "Old description",
            htmlUrl = "https://github.com/octocat/hello-world",
            language = "Kotlin",
            stargazersCount = 100,
            githubTopics = listOf("old"),
            updatedAt = "2026-01-01T00:00:00Z",
            starredOrderIndex = 5,
            aiSummary = "My preserved AI summary",
            aiTags = listOf("ai-tag"),
            customTags = listOf("favorite"),
            collectionId = "col_android",
            personalNote = "Do not overwrite this note",
            isAiAnalyzed = true
        )

        val incoming = StarredRepo(
            id = 42L,
            fullName = "octocat/hello-world",
            name = "hello-world",
            owner = "octocat",
            description = "Fresh GitHub description",
            htmlUrl = "https://github.com/octocat/hello-world",
            language = "Rust",
            stargazersCount = 250,
            githubTopics = listOf("new-topic"),
            updatedAt = "2026-11-29T08:00:00Z",
            starredOrderIndex = 0
        )

        val merged = existing.mergeGitHubUpdate(incoming)

        assertEquals("Fresh GitHub description", merged.description)
        assertEquals("Rust", merged.language)
        assertEquals(250, merged.stargazersCount)
        assertEquals(listOf("new-topic"), merged.githubTopics)
        assertEquals(0, merged.starredOrderIndex)
        assertEquals("My preserved AI summary", merged.aiSummary)
        assertEquals(listOf("ai-tag"), merged.aiTags)
        assertEquals(listOf("favorite"), merged.customTags)
        assertEquals("col_android", merged.collectionId)
        assertEquals("Do not overwrite this note", merged.personalNote)
        assertTrue(merged.isAiAnalyzed)
    }

    @Test
    fun snapshotSerialization_roundTripPreservesSampleData() {
        val initial = SampleStarsProvider.initialSnapshot()
        val encoded = json.encodeToString(VaultLibrarySnapshot.serializer(), initial)
        val decoded = json.decodeFromString(VaultLibrarySnapshot.serializer(), encoded)

        assertEquals(5, decoded.repos.size)
        assertEquals(3, decoded.collections.size)
        assertEquals(initial.repos, decoded.repos)
        assertEquals(initial.collections, decoded.collections)
    }

    @Test
    fun parseNextLinkUrl_extractsRelNextAcrossHeaderFormats() {
        val middleHeader = """<https://api.github.com/user/starred?per_page=100&page=3>; rel="next", <https://api.github.com/user/starred?per_page=100&page=12>; rel="last""""
        assertEquals(
            "https://api.github.com/user/starred?per_page=100&page=3",
            GitHubSyncClient.parseNextLinkUrl(middleHeader)
        )

        val lastPageHeader = """<https://api.github.com/user/starred?per_page=100&page=11>; rel="prev", <https://api.github.com/user/starred?per_page=100&page=1>; rel="first""""
        assertNull(GitHubSyncClient.parseNextLinkUrl(lastPageHeader))
        assertNull(GitHubSyncClient.parseNextLinkUrl(null))
    }

    @OptIn(ExperimentalEncodingApi::class)
    @Test
    fun decodeAndCleanReadme_stripsBadgesImagesAndTruncatesTo1500Chars() {
        val rawReadme = buildString {
            append("# StarVault\n")
            append("[![CI](https://img.shields.io/badge/ci-passing-green)](https://example.com)\n")
            append("![Banner](https://example.com/banner.png)\n")
            append("<img src=\"https://example.com/logo.svg\" width=\"120\" />\n\n")
            append("A clean organizer for GitHub stars. ")
            append("x".repeat(2000))
        }
        val base64WithNewlines = Base64.encode(rawReadme.toByteArray(Charsets.UTF_8))
            .chunked(60)
            .joinToString("\n")

        val cleaned = GitHubSyncClient.decodeAndCleanReadme(base64WithNewlines)
        assertNotNull(cleaned)
        assertFalse(cleaned!!.contains("shields.io"))
        assertFalse(cleaned.contains("banner.png"))
        assertFalse(cleaned.contains("<img"))
        assertTrue(cleaned.startsWith("# StarVault"))
        assertEquals(1500, cleaned.length)
    }

    @Test
    fun mergeSyncedRepos_dropsMocksOnFirstSyncAndRespectsKeepUnstarredToggle() {
        val sampleSnapshot = SampleStarsProvider.initialSnapshot()
        val remotePage = listOf(
            StarredRepo(
                id = 9001L,
                fullName = "kotlin/kotlinx.coroutines",
                name = "kotlinx.coroutines",
                owner = "kotlin",
                description = "Library support for Kotlin coroutines",
                htmlUrl = "https://github.com/kotlin/kotlinx.coroutines",
                language = "Kotlin",
                stargazersCount = 13200,
                starredOrderIndex = 0
            )
        )

        val (firstSyncSnap, _) = StarVaultRepository.mergeSyncedRepos(
            currentSnapshot = sampleSnapshot,
            remoteRepos = remotePage,
            keepUnstarredWithNotes = false,
            syncTimestamp = "2026-11-29T09:00:00Z"
        )
        assertTrue(firstSyncSnap.hasRealSyncOccurred)
        assertEquals(1, firstSyncSnap.repos.size)
        assertEquals(9001L, firstSyncSnap.repos.first().id)

        val annotatedSnap = firstSyncSnap.copy(
            repos = firstSyncSnap.repos.map {
                it.copy(personalNote = "Essential structured concurrency guide", customTags = listOf("async"))
            }
        )

        val (removedSnap, keptZero) = StarVaultRepository.mergeSyncedRepos(
            currentSnapshot = annotatedSnap,
            remoteRepos = emptyList(),
            keepUnstarredWithNotes = false,
            syncTimestamp = "2026-11-29T09:05:00Z"
        )
        assertEquals(0, keptZero)
        assertTrue(removedSnap.repos.isEmpty())

        val (keptSnap, keptOne) = StarVaultRepository.mergeSyncedRepos(
            currentSnapshot = annotatedSnap,
            remoteRepos = emptyList(),
            keepUnstarredWithNotes = true,
            syncTimestamp = "2026-11-29T09:05:00Z"
        )
        assertEquals(1, keptOne)
        assertEquals(1, keptSnap.repos.size)
        assertTrue(keptSnap.repos.first().isUnstarredOnGitHub)
        assertEquals("Essential structured concurrency guide", keptSnap.repos.first().personalNote)
    }

    @Test
    fun aiJsonParser_stripsFencesNormalizesTagsAndSkipsMalformedBatchItems() {
        val singleRaw = """
            ```json
            {
              "summary": "Fast Rust-based Python linter and formatter for CI pipelines.",
              "tags": ["#Python", "Rust Tooling", "linter", "extra-fourth-tag"]
            }
            ```
        """.trimIndent()
        val single = AiJsonParser.parseSingleRepoResult(singleRaw)
        assertNotNull(single)
        assertEquals("Fast Rust-based Python linter and formatter for CI pipelines.", single!!.summary)
        assertEquals(listOf("python", "rust-tooling", "linter"), single.tags)

        val batchRaw = """
            ```json
            [
              {"id": 1001, "summary": "Official Compose UI samples.", "tags": ["compose", "android"]},
              {"bad_missing_id": true, "summary": "Should be skipped"},
              {"id": 1002, "summary": "Fast Python linter.", "tags": ["python"]}
            ]
            ```
        """.trimIndent()
        val errors = mutableListOf<String>()
        val batch = AiJsonParser.parseBatchRepoResults(batchRaw) { errors += it }
        assertEquals(2, batch.size)
        assertEquals(1001L, batch[0].id)
        assertEquals(1002L, batch[1].id)
        assertEquals(1, errors.size)
    }

    @Test
    fun compactSearchIndex_formatsAndTruncatesEachLineTo140Chars() {
        val longRepo = StarredRepo(
            id = 555L,
            fullName = "immich-app/immich",
            name = "immich",
            owner = "immich-app",
            description = "High performance self-hosted photo and video management solution with mobile backup and AI face recognition features across devices",
            htmlUrl = "https://github.com/immich-app/immich",
            language = "TypeScript",
            aiTags = listOf("photos", "self-hosted", "backup")
        )

        val index = AiJsonParser.buildCompactSearchIndex(listOf(longRepo))
        val lines = index.lines()
        assertEquals(1, lines.size)
        assertTrue(lines[0].startsWith("555|immich-app/immich|TypeScript|photos,self-hosted,backup|"))
        assertTrue(lines[0].length <= 140)
    }

    @Test
    fun aiSearchParser_andOpenAiEndpointResolution_workCleanly() {
        val searchRaw = """
            ```json
            [
              {"id": 77, "reason": "Self-hosted Go photo backup server matching your query."},
              {"id": 88, "reason": "Lightweight photo gallery."}
            ]
            ```
        """.trimIndent()
        val matches = AiJsonParser.parseAiSearchResults(searchRaw)
        assertEquals(2, matches.size)
        assertEquals(77L, matches[0].id)
        assertTrue(matches[0].reason.contains("Go"))

        assertEquals(
            OpenAiCompatibleProvider.DEFAULT_ENDPOINT,
            OpenAiCompatibleProvider.resolveOpenAiEndpoint("")
        )
        assertEquals(
            "https://openrouter.ai/api/v1/chat/completions",
            OpenAiCompatibleProvider.resolveOpenAiEndpoint("https://openrouter.ai/api/v1")
        )
        assertEquals(
            "https://api.openai.com/v1/chat/completions",
            OpenAiCompatibleProvider.resolveOpenAiEndpoint("https://api.openai.com/v1/chat/completions")
        )
    }

    @Test
    fun mergeImportedBackup_restoresEmptyLibraryAndMergesIntoSyncedLibrary() {
        val backupRepo = StarredRepo(
            id = 501L,
            fullName = "compose/material3-catalog",
            name = "material3-catalog",
            owner = "compose",
            description = "Catalog",
            htmlUrl = "https://github.com/compose/material3-catalog",
            language = "Kotlin",
            aiSummary = "Restored AI summary",
            aiTags = listOf("compose", "ui"),
            customTags = listOf("must-read"),
            collectionId = "col_custom",
            personalNote = "Great M3 patterns",
            isAiAnalyzed = true
        )
        val backupFolder = com.example.data.model.CollectionFolder(
            id = "col_custom",
            name = "Design Systems",
            iconName = "palette"
        )
        val backupSnapshot = VaultLibrarySnapshot(
            repos = listOf(backupRepo),
            collections = listOf(backupFolder),
            hasRealSyncOccurred = true,
            isPreviewDismissed = true
        )

        // Case 1: Empty or un-synced device restores full backup directly
        val emptyCurrent = VaultLibrarySnapshot(repos = emptyList(), hasRealSyncOccurred = false)
        val restored = StarVaultRepository.mergeImportedBackup(emptyCurrent, backupSnapshot)
        assertEquals(1, restored.repos.size)
        assertEquals("Restored AI summary", restored.repos.first().aiSummary)
        assertEquals("col_custom", restored.repos.first().collectionId)

        // Case 2: Already-synced device merges notes, tags, AI fields, and collections without losing newer local data
        val syncedCurrent = VaultLibrarySnapshot(
            repos = listOf(
                StarredRepo(
                    id = 501L,
                    fullName = "compose/material3-catalog",
                    name = "material3-catalog",
                    owner = "compose",
                    description = "Updated GitHub description",
                    htmlUrl = "https://github.com/compose/material3-catalog",
                    stargazersCount = 9999,
                    customTags = listOf("android")
                )
            ),
            collections = listOf(
                com.example.data.model.CollectionFolder(id = "col_existing", name = "Existing", iconName = "folder")
            ),
            hasRealSyncOccurred = true,
            isPreviewDismissed = true
        )
        val merged = StarVaultRepository.mergeImportedBackup(syncedCurrent, backupSnapshot)
        assertEquals(2, merged.collections.size)
        val mergedRepo = merged.repos.first { it.id == 501L }
        assertEquals("Updated GitHub description", mergedRepo.description)
        assertEquals("Restored AI summary", mergedRepo.aiSummary)
        assertEquals("Great M3 patterns", mergedRepo.personalNote)
        assertEquals("col_custom", mergedRepo.collectionId)
        assertTrue(mergedRepo.customTags.containsAll(listOf("android", "must-read")))
        assertTrue(mergedRepo.isAiAnalyzed)
    }

    @Test
    fun parseDeltaPage_stopsOnKnownIdAndCollectsOnlyNewRepos() {
        val client = GitHubSyncClient()
        val pageJson = """
            [
              {
                "id": 999,
                "name": "brand-new",
                "full_name": "dev/brand-new",
                "owner": {"login": "dev"},
                "description": "Brand new repo",
                "html_url": "https://github.com/dev/brand-new",
                "language": "Kotlin",
                "stargazers_count": 42,
                "topics": ["kotlin"],
                "updated_at": "2026-11-29T09:00:00Z"
              },
              {
                "id": 100,
                "name": "already-known",
                "full_name": "dev/already-known",
                "owner": {"login": "dev"},
                "description": "Already local",
                "html_url": "https://github.com/dev/already-known",
                "language": "Rust",
                "stargazers_count": 1200,
                "topics": [],
                "updated_at": "2026-11-28T09:00:00Z"
              }
            ]
        """.trimIndent()

        val (newRepos, encounteredKnown) = client.parseDeltaPage(
            rawJson = pageJson,
            knownRepoIds = setOf(100L)
        )
        assertTrue(encounteredKnown)
        assertEquals(1, newRepos.size)
        assertEquals(999L, newRepos.first().id)

        val (allNew, encounteredNone) = client.parseDeltaPage(
            rawJson = pageJson,
            knownRepoIds = setOf(555L)
        )
        assertFalse(encounteredNone)
        assertEquals(2, allNew.size)
    }

    @Test
    fun mergeDeltaSyncedRepos_prependsNewReposShiftsOrderAndPreservesLocalFields() {
        val existingRepo = StarredRepo(
            id = 100L,
            fullName = "dev/existing",
            name = "existing",
            owner = "dev",
            htmlUrl = "https://github.com/dev/existing",
            starredOrderIndex = 0,
            aiSummary = "Keep me",
            aiTags = listOf("kept"),
            customTags = listOf("fav"),
            collectionId = "col_dev",
            personalNote = "Important local note",
            isAiAnalyzed = true
        )
        val currentSnapshot = VaultLibrarySnapshot(
            repos = listOf(existingRepo),
            hasRealSyncOccurred = true,
            isPreviewDismissed = true
        )
        val newlyStarred = listOf(
            StarredRepo(
                id = 201L,
                fullName = "dev/newest",
                name = "newest",
                owner = "dev",
                htmlUrl = "https://github.com/dev/newest"
            ),
            StarredRepo(
                id = 200L,
                fullName = "dev/second-newest",
                name = "second-newest",
                owner = "dev",
                htmlUrl = "https://github.com/dev/second-newest"
            )
        )

        val (merged, addedIds) = StarVaultRepository.mergeDeltaSyncedRepos(
            currentSnapshot = currentSnapshot,
            newRepos = newlyStarred,
            syncTimestamp = "2026-11-29T10:00:00Z"
        )

        assertEquals(listOf(201L, 200L), addedIds)
        assertEquals(3, merged.repos.size)
        assertEquals(201L, merged.repos[0].id)
        assertEquals(0, merged.repos[0].starredOrderIndex)
        assertEquals(200L, merged.repos[1].id)
        assertEquals(1, merged.repos[1].starredOrderIndex)
        assertEquals(100L, merged.repos[2].id)
        assertEquals(2, merged.repos[2].starredOrderIndex)
        assertEquals("Keep me", merged.repos[2].aiSummary)
        assertEquals("Important local note", merged.repos[2].personalNote)
        assertEquals("col_dev", merged.repos[2].collectionId)
    }

    @Test
    fun vaultPreferences_defaultsAutoSyncOnAndParsesLegacySettingsJson() {
        val legacyJson = """{"githubPat":"ghp_abc","keepUnstarredWithNotes":true}"""
        val decoded = json.decodeFromString(com.example.data.model.VaultPreferences.serializer(), legacyJson)
        assertTrue(decoded.autoSyncEnabled)
        assertEquals(0L, decoded.lastSyncTimestamp)
        assertTrue(decoded.keepUnstarredWithNotes)
    }

    @Test
    fun cloudMergePreferences_mergesTokensNonDestructivelyAndPreservesLocalSyncTimestamp() {
        val local = com.example.data.model.VaultPreferences(
            githubPat = "ghp_local_only",
            aiProvider = com.example.data.model.AiProviderType.GEMINI,
            aiApiKey = "",
            aiModelId = "gemini-3.5-flash-lite",
            lastSyncTimestamp = 99_999L,
            prefsUpdatedAtMillis = 1_000L
        )
        val cloud = com.example.data.remote.cloud.CloudPreferencesDoc(
            userId = "uid_1",
            githubPat = "",
            aiProvider = "OPENAI_COMPATIBLE",
            aiApiKey = "sk-cloud-key",
            aiModelId = "gpt-4o-mini",
            customBaseUrl = "https://openrouter.ai/api/v1/chat/completions",
            keepUnstarredWithNotes = true,
            autoSyncEnabled = false,
            prefsUpdatedAtMillis = 2_000L
        )

        val result = com.example.data.repository.CloudMergeEngine.mergePreferences(local, cloud)
        assertTrue(result.shouldPushToCloud)
        assertEquals("ghp_local_only", result.merged.githubPat)
        assertEquals("sk-cloud-key", result.merged.aiApiKey)
        assertEquals(com.example.data.model.AiProviderType.OPENAI_COMPATIBLE, result.merged.aiProvider)
        assertEquals("gpt-4o-mini", result.merged.aiModelId)
        assertTrue(result.merged.keepUnstarredWithNotes)
        assertFalse(result.merged.autoSyncEnabled)
        assertEquals(99_999L, result.merged.lastSyncTimestamp)
        assertEquals(2_000L, result.merged.prefsUpdatedAtMillis)
    }

    @Test
    fun cloudMergeLibrary_unionsTagsNotesFoldersAndOverlaysPendingMetaOnGitHubSync() {
        val localFolder = com.example.data.model.CollectionFolder(
            id = "col_local",
            name = "Local Only",
            iconName = "folder",
            updatedAtMillis = 1_500L
        )
        val localDeleted = mapOf("col_old" to 3_000L)
        val localRepo = StarredRepo(
            id = 101L,
            fullName = "kotlin/compose",
            name = "compose",
            owner = "kotlin",
            htmlUrl = "https://github.com/kotlin/compose",
            customTags = listOf("Android", "ui"),
            personalNote = "Local note",
            metaUpdatedAtMillis = 1_500L
        )
        val localSnap = VaultLibrarySnapshot(
            repos = listOf(localRepo),
            collections = listOf(localFolder),
            hasRealSyncOccurred = true,
            isPreviewDismissed = true,
            deletedCollectionIds = localDeleted
        )

        val cloudFolders = listOf(
            com.example.data.remote.cloud.CloudCollectionDoc(
                id = "col_cloud",
                userId = "uid_1",
                name = "Cloud AI",
                iconName = "auto_awesome",
                deleted = false,
                clientUpdatedAtMillis = 2_000L
            ),
            com.example.data.remote.cloud.CloudCollectionDoc(
                id = "col_old",
                userId = "uid_1",
                name = "Old Folder",
                iconName = "folder",
                deleted = false,
                clientUpdatedAtMillis = 1_000L
            )
        )
        val cloudMeta = listOf(
            com.example.data.remote.cloud.CloudRepoMetaDoc(
                id = "101",
                userId = "uid_1",
                collectionId = "col_cloud",
                aiSummary = "Compose toolkit",
                aiTags = listOf("compose", "kotlin"),
                customTags = listOf("ui", "jetpack"),
                personalNote = "",
                aiAnalyzed = true,
                clientUpdatedAtMillis = 2_000L
            ),
            com.example.data.remote.cloud.CloudRepoMetaDoc(
                id = "202",
                userId = "uid_1",
                collectionId = "col_cloud",
                aiSummary = "Pending repo summary",
                aiTags = listOf("ai"),
                customTags = listOf("saved-on-other-device"),
                personalNote = "Sync me when GitHub stars arrive",
                aiAnalyzed = true,
                clientUpdatedAtMillis = 2_500L
            )
        )

        val mergedResult = com.example.data.repository.CloudMergeEngine.mergeLibraryWithCloud(
            local = localSnap,
            cloudCollections = cloudFolders,
            cloudRepoMeta = cloudMeta,
            mode = com.example.data.repository.CloudMergeMode.INITIAL_MERGE
        )

        // col_old stays deleted because local deletion timestamp 3000 > cloud 1000
        assertEquals(listOf("col_cloud", "col_local"), mergedResult.mergedSnapshot.collections.map { it.id })
        assertTrue(mergedResult.deletedTombstonesToPush.containsKey("col_old"))
        assertEquals(listOf("col_local"), mergedResult.foldersToPush.map { it.id })

        // Repo 101 merges tags, keeps local non-blank note, gains cloud AI summary & collection
        val repo101 = mergedResult.mergedSnapshot.repos.first { it.id == 101L }
        assertEquals(listOf("Android", "ui", "jetpack"), repo101.customTags)
        assertEquals(listOf("compose", "kotlin"), repo101.aiTags)
        assertEquals("Local note", repo101.personalNote)
        assertEquals("Compose toolkit", repo101.aiSummary)
        assertEquals("col_cloud", repo101.collectionId)
        assertTrue(repo101.isAiAnalyzed)

        // Repo 202 is stored in pendingCloudRepoMeta and automatically attaches when GitHub syncs it
        assertTrue(mergedResult.mergedSnapshot.pendingCloudRepoMeta.containsKey(202L))
        val (afterGitHubSync, _) = StarVaultRepository.mergeSyncedRepos(
            currentSnapshot = mergedResult.mergedSnapshot,
            remoteRepos = listOf(
                StarredRepo(
                    id = 101L,
                    fullName = "kotlin/compose",
                    name = "compose",
                    owner = "kotlin",
                    htmlUrl = "https://github.com/kotlin/compose"
                ),
                StarredRepo(
                    id = 202L,
                    fullName = "ai/toolkit",
                    name = "toolkit",
                    owner = "ai",
                    htmlUrl = "https://github.com/ai/toolkit"
                )
            ),
            keepUnstarredWithNotes = false,
            syncTimestamp = "2026-12-08T20:00:00Z"
        )
        val synced202 = afterGitHubSync.repos.first { it.id == 202L }
        assertEquals("Pending repo summary", synced202.aiSummary)
        assertEquals("Sync me when GitHub stars arrive", synced202.personalNote)
        assertEquals("col_cloud", synced202.collectionId)
        assertTrue(afterGitHubSync.pendingCloudRepoMeta.isEmpty())
    }

    @Test
    fun cloudPayloadMapper_neverIncludesDocumentIdOrNullValues() {
        val repo = StarredRepo(
            id = 777L,
            fullName = "user/repo",
            name = "repo",
            owner = "user",
            htmlUrl = "https://github.com/user/repo",
            collectionId = null,
            aiSummary = null,
            aiTags = listOf("a", "b"),
            customTags = listOf("c"),
            personalNote = "note",
            isAiAnalyzed = true,
            metaUpdatedAtMillis = 1234L
        )
        val createMap = com.example.data.remote.cloud.CloudPayloadMapper.repoMetaCreateMap("uid_abc", repo)
        assertFalse(createMap.containsKey("id"))
        assertFalse(createMap.containsKey("collectionId"))
        assertFalse(createMap.containsKey("aiSummary"))
        assertFalse(createMap.containsKey("isAiAnalyzed"))
        assertTrue(createMap.containsKey("aiAnalyzed"))
        assertEquals("uid_abc", createMap["userId"])
    }
}
