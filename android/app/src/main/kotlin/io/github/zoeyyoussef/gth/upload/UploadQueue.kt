package io.github.zoeyyoussef.gth.upload

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The queue of recordings waiting for the Mac (docs/android.md, "Upload"). The recordings
 * directory is the queue's truth: a recording is queued exactly while its directory
 * exists there, so nothing is lost if WorkManager's own state is cleared. [enqueue] only
 * makes sure a worker will look at it.
 */
class UploadQueue(private val context: Context) {
    /**
     * Called for every `RecordingFinished` and every `Rewound` clip. Safe to call twice for
     * the same recording: the work is unique by directory name.
     */
    fun enqueue(recordingDir: File) {
        val request = OneTimeWorkRequestBuilder<UploadWorker>()
            .setInputData(workDataOf(UploadWorker.KEY_DIR to recordingDir.path))
            // Unmetered only: start states are megabytes, and the Mac is on the home Wi-Fi.
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build(),
            )
            // A sleeping Mac just delays the queue.
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork("upload:${recordingDir.name}", ExistingWorkPolicy.KEEP, request)
    }

    /** Recordings still on the phone, by what is known of them, for Home's badge. */
    // TODO(B5): count by the status the worker last saw. Store it beside each recording
    // (a small `<name>.gthrec.upload` JSON file in recordingsDir: last status, detail,
    // time), not in WorkManager's output data, which is pruned. Home shows queued,
    // uploaded (stored/verifying), desynced and unverifiable; a desync shows its detail.
    // Also: at app start, enqueue every complete recording in recordingsDir that has no
    // final status (the process may have died between `RecordingFinished` and `enqueue`).
    fun counts(recordingsDir: File): Counts {
        val waiting = recordingsDir.listFiles { file -> file.name.endsWith(".gthrec") }.orEmpty()
        return Counts(queued = waiting.size, desynced = 0, unverifiable = 0)
    }

    data class Counts(val queued: Int, val desynced: Int, val unverifiable: Int)
}
