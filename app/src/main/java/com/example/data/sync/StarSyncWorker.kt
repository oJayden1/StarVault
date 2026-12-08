package com.example.data.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.data.repository.StarVaultRepository
import kotlinx.coroutines.CancellationException

class StarSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        return try {
            val repository = StarVaultRepository.getInstance(applicationContext)
            val prefs = repository.currentPreferencesSnapshot()

            if (!prefs.autoSyncEnabled || prefs.githubPat.isBlank()) {
                return Result.success()
            }

            val deltaResult = repository.deltaSyncFromGitHub()
            if (deltaResult.isFailure) {
                return Result.success()
            }

            val summary = deltaResult.getOrThrow()
            if (summary.skipped || summary.addedRepoIds.isEmpty()) {
                return Result.success()
            }

            val latestPrefs = repository.currentPreferencesSnapshot()
            if (latestPrefs.aiApiKey.isNotBlank()) {
                repository.autoOrganizeNewlyAdded(
                    targetRepoIds = summary.addedRepoIds.toSet(),
                    maxReposPerRun = MAX_AI_REPOS_PER_RUN
                )
            }

            Result.success()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            // Save whatever succeeded and never retry endlessly on quota/network errors
            Result.success()
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "starvault_auto_sync"
        private const val MAX_AI_REPOS_PER_RUN = 15
    }
}
