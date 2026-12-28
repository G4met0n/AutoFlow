package com.meatproxy.autoflow.ui

import com.meatproxy.autoflow.engine.model.ActionNode
import com.meatproxy.autoflow.engine.model.AutomationKind
import com.meatproxy.autoflow.engine.model.AutomationRule
import com.meatproxy.autoflow.engine.model.ConditionalBranch
import com.meatproxy.autoflow.engine.model.ConstraintNode
import com.meatproxy.autoflow.engine.model.TriggerRole
import com.meatproxy.autoflow.engine.model.TriggerSpec
import com.meatproxy.autoflow.engine.model.VariableScope
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Curated starter templates installable in 1 tap (disabled by default until reviewed). */
object StarterTemplates {

    fun all(nowMs: Long = System.currentTimeMillis()): List<AutomationRule> = listOf(
        AutomationRule(
            id = "tpl_work_silent",
            name = "Work Hours Silent Profile",
            description = "State profile that enables Priority DND during work hours and restores prior DND state on exit.",
            kind = AutomationKind.PROFILE,
            enabled = false,
            category = "Productivity",
            priority = 5,
            restoreSettingsOnExit = true,
            triggers = listOf(TriggerSpec("t1", "trigger.wifi", TriggerRole.STATE, config = buildJsonObject { put("ssid", "OfficeWiFi") })),
            rootConstraint = ConstraintNode.Leaf("c1", "constraint.time_window", buildJsonObject { put("start", "09:00"); put("end", "17:30") }),
            entryAst = ActionNode.InvokeAction("a1", "action.dnd", buildJsonObject { put("mode", "priority") }),
            exitAst = ActionNode.InvokeAction("ax1", "action.log", buildJsonObject { put("message", "Left work profile; restoring DND.") }),
            createdAtMs = nowMs, updatedAtMs = nowMs
        ),
        AutomationRule(
            id = "tpl_low_battery",
            name = "Low Battery Guard",
            description = "Drops brightness to 25% and notifies when battery drops below 20% while unplugged.",
            kind = AutomationKind.MACRO,
            enabled = false,
            category = "Battery",
            triggers = listOf(TriggerSpec("t1", "trigger.battery", TriggerRole.EVENT, config = buildJsonObject { put("belowLevel", 20); put("charging", false) })),
            entryAst = ActionNode.Sequence(
                "s1",
                listOf(
                    ActionNode.InvokeAction("a1", "action.brightness", buildJsonObject { put("percent", 25) }),
                    ActionNode.InvokeAction("a2", "action.notify", buildJsonObject { put("title", "Low Battery ({{ trigger.level }}%)"); put("body", "Brightness reduced to save power.") })
                )
            ),
            createdAtMs = nowMs, updatedAtMs = nowMs
        ),
        AutomationRule(
            id = "tpl_night_movie",
            name = "Night Movie Auto-Dim",
            description = "High-priority profile dimming screen to 10% and setting media volume when watching video at night.",
            kind = AutomationKind.PROFILE,
            enabled = false,
            category = "Media",
            priority = 10,
            restoreSettingsOnExit = true,
            triggers = listOf(TriggerSpec("t1", "trigger.app_launch", TriggerRole.STATE, config = buildJsonObject { put("packageName", "com.google.android.youtube") })),
            rootConstraint = ConstraintNode.Leaf("c1", "constraint.time_window", buildJsonObject { put("start", "21:30"); put("end", "06:00") }),
            entryAst = ActionNode.Sequence(
                "s1",
                listOf(
                    ActionNode.InvokeAction("a1", "action.brightness", buildJsonObject { put("percent", 10) }),
                    ActionNode.InvokeAction("a2", "action.volume", buildJsonObject { put("stream", "media"); put("percent", 45) })
                )
            ),
            createdAtMs = nowMs, updatedAtMs = nowMs
        ),
        AutomationRule(
            id = "tpl_shake_torch",
            name = "Shake for Flashlight",
            description = "Toggles the torch when shaken (automatically pauses sensor while screen is off).",
            kind = AutomationKind.MACRO,
            enabled = false,
            category = "Utilities",
            triggers = listOf(TriggerSpec("t1", "trigger.shake", TriggerRole.EVENT, config = buildJsonObject { put("thresholdG", 2.5) })),
            entryAst = ActionNode.InvokeAction("a1", "action.flashlight", buildJsonObject { put("state", "toggle") }),
            createdAtMs = nowMs, updatedAtMs = nowMs
        ),
        AutomationRule(
            id = "tpl_otp_log",
            name = "Loop & Logic Demo",
            description = "Demonstrates SetVariable, ForEachLoop, and IfBranch with canonical {{ expression }} syntax.",
            kind = AutomationKind.MACRO,
            enabled = false,
            category = "Starter",
            triggers = listOf(TriggerSpec("t1", "trigger.manual", TriggerRole.EVENT)),
            entryAst = ActionNode.Sequence(
                "seq_root",
                listOf(
                    ActionNode.SetVariable("sv1", VariableScope.LOCAL, "items", "['home', 'work', 'gym']"),
                    ActionNode.ForEachLoop(
                        "fe1", "items", "item", "idx",
                        ActionNode.InvokeAction("lg", "action.log", buildJsonObject { put("message", "{{ idx }}: {{ upper(item) }}") })
                    ),
                    ActionNode.IfBranch(
                        "if1",
                        listOf(
                            ConditionalBranch(
                                ConstraintNode.Leaf("c1", "constraint.expression", buildJsonObject { put("expression", "len(items) > 2") }),
                                ActionNode.InvokeAction("lg2", "action.log", buildJsonObject { put("message", "Checked {{ len(items) }} places") })
                            )
                        )
                    )
                )
            ),
            createdAtMs = nowMs, updatedAtMs = nowMs
        ),
        AutomationRule(
            id = "tpl_webhook_sync",
            name = "Local Webhook Receiver",
            description = "Starts the embedded Ktor CIO webhook server on :8765/hook and logs JSON payloads.",
            kind = AutomationKind.MACRO,
            enabled = false,
            category = "IoT",
            triggers = listOf(TriggerSpec("t1", "trigger.webhook", TriggerRole.EVENT, config = buildJsonObject { put("port", 8765); put("path", "/hook"); put("method", "POST") })),
            entryAst = ActionNode.InvokeAction("a1", "action.log", buildJsonObject { put("message", "Webhook {{ trigger.method }} {{ trigger.path }}: {{ trigger.body }}") }),
            createdAtMs = nowMs, updatedAtMs = nowMs
        ),
        AutomationRule(
            id = "tpl_bedtime_qs",
            name = "Bedtime Quick Toggles",
            description = "Every night at 23:00: turns on Priority DND, Dark Mode, Battery Saver, and drops brightness to 15%.",
            kind = AutomationKind.MACRO,
            enabled = false,
            category = "Quick Settings",
            triggers = listOf(TriggerSpec("t1", "trigger.time", TriggerRole.EVENT, config = buildJsonObject { put("time", "23:00"); put("exact", false) })),
            entryAst = ActionNode.Sequence(
                "s1",
                listOf(
                    ActionNode.InvokeAction("a1", "action.dnd", buildJsonObject { put("mode", "priority") }),
                    ActionNode.InvokeAction("a2", "action.dark_mode", buildJsonObject { put("mode", "on") }),
                    ActionNode.InvokeAction("a3", "action.battery_saver", buildJsonObject { put("mode", "on") }),
                    ActionNode.InvokeAction("a4", "action.brightness", buildJsonObject { put("auto", false); put("percent", 15) })
                )
            ),
            createdAtMs = nowMs, updatedAtMs = nowMs
        ),
        AutomationRule(
            id = "tpl_headphones_music",
            name = "Headphones → Launch Music",
            description = "When headphones plug in, sets media volume to 65% and opens your music app (edit app after installing).",
            kind = AutomationKind.MACRO,
            enabled = false,
            category = "Apps",
            triggers = listOf(TriggerSpec("t1", "trigger.headset", TriggerRole.EVENT, config = buildJsonObject { put("connected", true) })),
            entryAst = ActionNode.Sequence(
                "s1",
                listOf(
                    ActionNode.InvokeAction("a1", "action.volume", buildJsonObject { put("stream", "media"); put("percent", 65) }),
                    ActionNode.InvokeAction("a2", "action.launch_app", buildJsonObject { put("packageName", "com.spotify.music"); put("appLabel", "Spotify"); put("mode", "launch") })
                )
            ),
            createdAtMs = nowMs, updatedAtMs = nowMs
        )
    )
}
