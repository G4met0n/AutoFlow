package com.meatproxy.autoflow.triggers.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.meatproxy.autoflow.data.db.dao.ExecutionLogDao
import com.meatproxy.autoflow.engine.model.ContinuationCheckpoint
import com.meatproxy.autoflow.engine.model.ExecutionRunRecord
import com.meatproxy.autoflow.engine.model.ExecutionStatus
import com.meatproxy.autoflow.engine.runtime.AstInterpreter
import com.meatproxy.autoflow.engine.runtime.InterpreterOutcome
import com.meatproxy.autoflow.engine.spi.Clock
import com.meatproxy.autoflow.engine.spi.ContinuationRepository
import com.meatproxy.autoflow.engine.spi.ContinuationSchedulerPort
import com.meatproxy.autoflow.engine.spi.ExecutionJournal
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Schedules OS-managed wakeups for checkpointed long `WaitDuration` / `WaitUntil` frames
 * so AutoFlow never keeps WakeLocks or stalling `delay()` coroutines inside a frozen process.
 */
@Singleton
class ContinuationSchedulerImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val clock: Clock
) : ContinuationSchedulerPort {

    private val workManager: WorkManager
        get() = WorkManager.getInstance(context)

    override suspend fun schedule(checkpoint: ContinuationCheckpoint) {
        val resumeAt = checkpoint.resumeAtEpochMs ?: return
        val delayMs = (resumeAt - clock.nowEpochMs()).coerceAtLeast(0L)
        val request = OneTimeWorkRequestBuilder<ContinuationWorker>()
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .setInputData(workDataOf(KEY_CONTINUATION_ID to checkpoint.continuationId))
            .build()
        workManager.enqueueUniqueWork(
            "cont_${checkpoint.continuationId}",
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    override suspend fun cancel(continuationId: String) {
        workManager.cancelUniqueWork("cont_$continuationId")
    }

    companion object {
        const val KEY_CONTINUATION_ID = "continuation_id"
    }
}

@HiltWorker
class ContinuationWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val continuationRepository: ContinuationRepository,
    private val interpreter: AstInterpreter,
    private val executionJournal: ExecutionJournal,
    private val continuationScheduler: ContinuationSchedulerPort,
    private val clock: Clock
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val continuationId = inputData.getString(ContinuationSchedulerImpl.KEY_CONTINUATION_ID)
            ?: return Result.failure()
        val checkpoint = continuationRepository.get(continuationId) ?: return Result.success()

        val startMs = clock.nowEpochMs()
        val outcome = interpreter.resume(checkpoint)
        val durMs = (clock.nowEpochMs() - startMs).coerceAtLeast(0L)

        val status = when (outcome) {
            is InterpreterOutcome.Completed -> ExecutionStatus.SUCCESS
            is InterpreterOutcome.Failed -> ExecutionStatus.FAILED
            is InterpreterOutcome.Cancelled -> ExecutionStatus.CANCELLED
            is InterpreterOutcome.SuspendedForContinuation -> {
                continuationScheduler.schedule(outcome.checkpoint)
                ExecutionStatus.SUSPENDED_CONTINUATION
            }
        }

        executionJournal.recordRunComplete(
            ExecutionRunRecord(
                runId = checkpoint.runId,
                automationId = checkpoint.automationId,
                triggerTypeId = "continuation.resume",
                status = status,
                startedAtMs = startMs,
                durationMs = durMs,
                errorMessage = (outcome as? InterpreterOutcome.Failed)?.message
            )
        )
        return Result.success()
    }
}

/**
 * Daily idle+charging maintenance worker enforcing the execution step ring buffer
 * so SQLite storage remains strictly bounded.
 */
@HiltWorker
class LogPruningWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val executionLogDao: ExecutionLogDao,
    private val clock: Clock
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val cutoffMs = clock.nowEpochMs() - SEVEN_DAYS_MS
        executionLogDao.pruneStepsKeepingLatest(MAX_STEPS_KEEP)
        executionLogDao.pruneRunsOlderThan(cutoffMs)
        return Result.success()
    }

    companion object {
        const val UNIQUE_WORK_NAME = "autoflow_log_pruning"
        const val MAX_STEPS_KEEP = 5_000
        const val SEVEN_DAYS_MS = 7L * 24L * 60L * 60L * 1_000L

        fun enqueuePeriodic(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiresDeviceIdle(true)
                .setRequiresCharging(true)
                .build()
            val req = PeriodicWorkRequestBuilder<LogPruningWorker>(1, TimeUnit.DAYS)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }
    }
}
