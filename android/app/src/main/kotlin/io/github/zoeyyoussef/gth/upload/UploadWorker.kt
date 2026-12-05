package io.github.zoeyyoussef.gth.upload

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters
import io.github.zoeyyoussef.gth.Storage
import java.io.File

/**
 * Uploads one recording directory and waits for the Mac's verdict (docs/upload.md,
 * "Client"). The steps, each safe to repeat after a retry or a killed process:
 *
 * 1. `key` = [Protocol.recordingKey] of meta.toml; hash the five files.
 * 2. `GET` the status. `uploading`: `PUT` each of `missing_files`, then `POST` the commit.
 * 3. `stored` or `verifying`: retry later (the verify takes as long as the replay).
 * 4. `verified`: delete the phone's copy. This is the only place a recording is deleted.
 * 5. `desynced`: keep the copy, record the detail for Home, succeed (no retry: only the
 *    user clears these, in Settings).
 * 6. `unverifiable`: keep the copy and record the reason for Home, as for `desynced`, but
 *    ask again when the app next starts: the Mac tries these again each time its receiver
 *    starts (a ROM was added, the app's game list and the Mac's checkout agree again).
 */
class UploadWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val dir = File(inputData.getString(KEY_DIR) ?: return Result.failure())
        if (!dir.isDirectory) return Result.success() // already verified and deleted
        if (Pairing.load(Storage(applicationContext).pairingFile) == null) {
            return Result.retry() // not paired yet: the recording waits
        }
        // TODO(B5): run `step` with HttpsUploadClient(pairing, discovery) and map its
        // outcome: Done -> success (after deleting or recording the final status), Wait ->
        // retry, Refused -> record the refusal for Home and fail (a retry can't help).
        // Unit-test `step` on the JVM with a fake UploadClient and the committed testcore
        // recording under src/test/resources (no ROM involved): a fresh upload, a resume
        // after two files, a duplicate commit, verified deletes, desynced keeps, a refused
        // PUT stops, an IOException retries.
        return Result.retry()
    }

    /** What one pass over a recording decided. */
    sealed interface Outcome {
        /** A final status: [report] says which. */
        data class Done(val report: StatusReport) : Outcome

        /** Not final yet, or the Mac is unreachable: try again later. */
        data object Wait : Outcome

        /** The Mac refused the recording for good. */
        data class Refused(val reason: String) : Outcome
    }

    companion object {
        const val KEY_DIR = "dir"

        /**
         * One pass of the steps above for the recording in [dir], over [client]. Pure of
         * Android, so it is tested on the JVM. Never deletes: the caller does, on
         * `Done(VERIFIED)`.
         */
        // TODO(B5): implement as documented on the class.
        fun step(dir: File, client: UploadClient): Outcome {
            Protocol.recordingFiles(dir) ?: return Outcome.Refused("${dir.name} is incomplete")
            return Outcome.Wait
        }
    }
}
