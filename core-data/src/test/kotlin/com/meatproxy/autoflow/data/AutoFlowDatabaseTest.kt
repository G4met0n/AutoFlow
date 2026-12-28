package com.meatproxy.autoflow.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.meatproxy.autoflow.data.db.AutoFlowDatabase
import com.meatproxy.autoflow.data.db.entity.ExecutionRunEntity
import com.meatproxy.autoflow.data.db.entity.ExecutionStepEntity
import com.meatproxy.autoflow.data.db.entity.SettingRestoreClaimEntity
import com.meatproxy.autoflow.data.repo.RoomAutomationRepository
import com.meatproxy.autoflow.data.repo.RoomContinuationRepository
import com.meatproxy.autoflow.data.repo.RoomVariableRepository
import com.meatproxy.autoflow.data.security.InMemorySecretsVault
import com.meatproxy.autoflow.engine.model.ActionNode
import com.meatproxy.autoflow.engine.model.AutomationKind
import com.meatproxy.autoflow.engine.model.AutomationRule
import com.meatproxy.autoflow.engine.model.ContinuationCheckpoint
import com.meatproxy.autoflow.engine.model.TriggerRole
import com.meatproxy.autoflow.engine.model.TriggerSpec
import com.meatproxy.autoflow.engine.model.VariableEntry
import com.meatproxy.autoflow.engine.model.VariableScope
import com.meatproxy.autoflow.engine.model.VariableValue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AutoFlowDatabaseTest {

    private lateinit var db: AutoFlowDatabase
    private lateinit var json: Json

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AutoFlowDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            classDiscriminator = "ntype"
        }
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun `atomic upsertWithTriggers syncs trigger_index and cascades delete`() = runTest {
        val repo = RoomAutomationRepository(db.automationDao(), json)
        val rule = AutomationRule(
            id = "auto-1",
            name = "Test Macro",
            kind = AutomationKind.MACRO,
            enabled = true,
            triggers = listOf(
                TriggerSpec("t1", "trigger.manual", TriggerRole.EVENT, config = buildJsonObject { put("k", "v") })
            ),
            entryAst = ActionNode.InvokeAction("a1", "action.log", buildJsonObject { put("message", "hello") })
        )

        repo.upsertRule(rule)
        assertEquals(1, db.triggerIndexDao().getAllEnabled().size)

        repo.setEnabled("auto-1", false)
        assertTrue(db.triggerIndexDao().getAllEnabled().isEmpty())
        assertFalse(repo.getRule("auto-1")!!.enabled)

        repo.deleteRule("auto-1")
        assertTrue(db.triggerIndexDao().getForAutomation("auto-1").isEmpty())
    }

    @Test
    fun `secret variables are encrypted in SQLite and decrypted transparently`() = runTest {
        val vault = InMemorySecretsVault()
        val repo = RoomVariableRepository(db.variableDao(), vault, json)

        repo.putVariable(
            VariableEntry(
                scope = VariableScope.GLOBAL,
                ownerId = "__global__",
                name = "api_key",
                value = VariableValue.Str("sk_live_12345"),
                isSecret = true,
                updatedAtMs = 100L
            )
        )

        val rawEntity = db.variableDao().get("GLOBAL", "__global__", "api_key")!!
        assertTrue(rawEntity.isSecret)
        assertNotEquals("sk_live_12345", rawEntity.valueJson)
        assertFalse(rawEntity.valueJson.contains("sk_live_12345"))

        val loaded = repo.getVariable(VariableScope.GLOBAL, "__global__", "api_key")!!
        assertEquals("sk_live_12345", loaded.value.asDisplayString())
        assertTrue(loaded.isSecret)
    }

    @Test
    fun `restore stack ordering continuation roundtrip pruning and telemetry rollups`() = runTest {
        val autoRepo = RoomAutomationRepository(db.automationDao(), json)
        autoRepo.upsertRule(
            AutomationRule(id = "p1", name = "P1", kind = AutomationKind.PROFILE, entryAst = ActionNode.StopExecution("s1"))
        )
        autoRepo.upsertRule(
            AutomationRule(id = "p2", name = "P2", kind = AutomationKind.PROFILE, entryAst = ActionNode.StopExecution("s2"))
        )

        db.restoreStackDao().insert(
            SettingRestoreClaimEntity(
                settingKey = "brightness", actionTypeId = "a", automationId = "p1",
                priority = 5, originalValueJson = "50", appliedValueJson = "30", acquiredAtMs = 100L
            )
        )
        db.restoreStackDao().insert(
            SettingRestoreClaimEntity(
                settingKey = "brightness", actionTypeId = "a", automationId = "p2",
                priority = 10, originalValueJson = "50", appliedValueJson = "10", acquiredAtMs = 200L
            )
        )
        val ordered = db.restoreStackDao().getForSetting("brightness")
        assertEquals(listOf("p2", "p1"), ordered.map { it.automationId })

        val contRepo = RoomContinuationRepository(db.continuationDao())
        val cp = ContinuationCheckpoint("c1", "r1", "p1", "n1", "[]", "{}", resumeAtEpochMs = 5000L)
        contRepo.save(cp)
        assertEquals(1, contRepo.listDue(5000L).size)
        assertNotNull(contRepo.get("c1"))
        contRepo.delete("c1")
        assertTrue(contRepo.listDue(9999L).isEmpty())

        db.executionLogDao().upsertRun(
            ExecutionRunEntity("r_old", "p1", "t", "SUCCESS", 100L, 5L, 2L, 4L, null)
        )
        repeat(5) { i ->
            db.executionLogDao().insertStep(
                ExecutionStepEntity(runId = "r_old", nodeId = "n$i", actionTypeId = "log", status = "SUCCESS", durationMs = 1L, inputSummary = "", outputSummary = "")
            )
        }
        assertEquals(5, db.executionLogDao().countSteps())
        db.executionLogDao().pruneStepsKeepingLatest(2)
        assertEquals(2, db.executionLogDao().countSteps())

        db.telemetryDao().incrementRollup("p1", 100L, 1, 1, 10L, 4L, 8L, 1, 0)
        db.telemetryDao().incrementRollup("p1", 100L, 2, 1, 20L, 6L, 12L, 1, 1)
        val bucket = db.telemetryDao().getBucket("p1", 100L)!!
        assertEquals(3, bucket.triggerCount)
        assertEquals(2, bucket.executionCount)
        assertEquals(30L, bucket.totalDurationMs)
        assertEquals(20L, bucket.totalWakeLockMs)
        assertEquals(1, bucket.errorCount)
    }
}
