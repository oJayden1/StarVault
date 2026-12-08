package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AtomicJsonStorage
import com.example.data.model.VaultLibrarySnapshot
import com.example.data.repository.StarVaultRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("StarVault", appName)
  }

  @Test
  fun `repository initializes 5 sample stars and persists edits atomically`() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val repo = StarVaultRepository(context)

    val initial = repo.library.value
    assertEquals(5, initial.repos.size)
    assertFalse(initial.hasRealSyncOccurred)

    val firstId = initial.repos.first().id
    repo.updatePersonalNote(firstId, "Saved via Robolectric test")
    repo.addCustomTag(firstId, "tested")

    val storage = AtomicJsonStorage(context)
    val persisted = storage.read("starvault_library.json", VaultLibrarySnapshot.serializer())
    assertNotNull(persisted)
    val reloadedRepo = persisted!!.repos.first { it.id == firstId }
    assertEquals("Saved via Robolectric test", reloadedRepo.personalNote)
    assertEquals(true, reloadedRepo.customTags.contains("tested"))
  }

  @Test
  fun `bulk assign, reanalyze reset, and clear local cache persist cleanly`() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val repo = StarVaultRepository(context)

    val ids = repo.library.value.repos.take(2).map { it.id }.toSet()
    val createdFolder = repo.createCollection("Self-Hosting", "dns")!!
    repo.bulkAssignCollection(ids, createdFolder.id)
    repo.bulkAddTag(ids, "self-hosted")

    val afterBulk = repo.library.value
    assertEquals(2, afterBulk.repos.count { it.collectionId == createdFolder.id })
    assertEquals(2, afterBulk.repos.count { "self-hosted" in it.customTags })

    repo.resetAllAiAnalysisFlags()
    assertEquals(0, repo.library.value.repos.count { it.isAiAnalyzed })

    repo.clearLocalCache()
    val cleared = repo.library.value
    assertEquals(0, cleared.repos.size)
    assertFalse(cleared.hasRealSyncOccurred)
    assertEquals(true, cleared.isPreviewDismissed)
  }

  @Test
  fun `singleton repository skips duplicate syncs, updates lastSyncTimestamp, and caps background AI at 15`() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val first = StarVaultRepository.getInstance(context)
    val second = StarVaultRepository.getInstance(context)
    assertEquals(true, first === second)

    val syncStarted = CompletableDeferred<Unit>()
    val releaseSync = CompletableDeferred<Unit>()
    val deferredSyncClient = object : com.example.data.remote.GitHubSyncClient() {
      override suspend fun fetchDeltaStarredRepos(
        personalAccessToken: String,
        knownRepoIds: Set<Long>
      ): Result<List<com.example.data.model.StarredRepo>> {
        syncStarted.complete(Unit)
        releaseSync.await()
        val items = (1L..18L).map { id ->
          com.example.data.model.StarredRepo(
            id = 5000L + id,
            fullName = "owner/repo-$id",
            name = "repo-$id",
            owner = "owner",
            description = "Detailed description long enough to skip README fetch number $id",
            htmlUrl = "https://github.com/owner/repo-$id"
          )
        }
        return Result.success(items)
      }
    }

    var aiTaggedCount = 0
    val fakeAiService = com.example.data.remote.ai.StarVaultAiService(
      geminiProvider = object : com.example.data.remote.ai.AiProvider {
        override suspend fun testKey(apiKey: String, modelId: String, baseUrl: String) = Result.success("OK")
        override suspend fun generateJson(
          apiKey: String,
          modelId: String,
          baseUrl: String,
          systemPrompt: String,
          userPrompt: String
        ): Result<String> {
          val ids = Regex("""ID:\s*(\d+)""").findAll(userPrompt).map { it.groupValues[1].toLong() }.toList()
          aiTaggedCount += ids.size
          val jsonArray = ids.joinToString(prefix = "[", postfix = "]") { id ->
            """{"id": $id, "summary": "Summary for $id.", "tags": ["auto"]}"""
          }
          return Result.success(jsonArray)
        }
      }
    )

    val testRepo = StarVaultRepository(
      context = context,
      gitHubClientOverride = deferredSyncClient,
      aiService = fakeAiService,
      clockMillis = { 1_764_439_200_000L }
    )
    testRepo.updatePreferences { it.copy(githubPat = "ghp_test", aiApiKey = "sk-test", lastSyncTimestamp = 0L) }

    val sync1 = async { testRepo.deltaSyncFromGitHub() }
    syncStarted.await()
    val sync2 = testRepo.deltaSyncFromGitHub()
    releaseSync.complete(Unit)

    assertEquals(true, sync2.getOrThrow().skipped)
    val delta1 = sync1.await().getOrThrow()
    assertFalse(delta1.skipped)
    assertEquals(18, delta1.addedRepoIds.size)
    assertEquals(1_764_439_200_000L, testRepo.preferences.value.lastSyncTimestamp)

    val aiSummary = testRepo.autoOrganizeNewlyAdded(delta1.addedRepoIds.toSet(), maxReposPerRun = 15)
    assertEquals(15, aiSummary.totalAttempted)
    assertEquals(15, aiTaggedCount)
  }

  @Test
  fun `WorkManager unique periodic sync schedules and cancels cleanly`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    if (!androidx.work.WorkManager.isInitialized()) {
      val config = androidx.work.Configuration.Builder().build()
      androidx.work.WorkManager.initialize(context, config)
    }

    com.example.data.sync.StarSyncScheduler.schedule(context)
    val workInfos = androidx.work.WorkManager.getInstance(context)
      .getWorkInfosForUniqueWork(com.example.data.sync.StarSyncScheduler.UNIQUE_WORK_NAME)
      .get()
    assertEquals(1, workInfos.size)

    com.example.data.sync.StarSyncScheduler.cancel(context)
    val afterCancel = androidx.work.WorkManager.getInstance(context)
      .getWorkInfosForUniqueWork(com.example.data.sync.StarSyncScheduler.UNIQUE_WORK_NAME)
      .get()
    assertEquals(androidx.work.WorkInfo.State.CANCELLED, afterCancel.first().state)
  }
}
