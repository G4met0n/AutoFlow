package com.meatproxy.autoflow.engine.runtime

import com.meatproxy.autoflow.engine.model.AccessibilityMaskPlan
import com.meatproxy.autoflow.engine.model.ActionNode
import com.meatproxy.autoflow.engine.model.ActiveResourcePlan
import com.meatproxy.autoflow.engine.model.AutomationRule
import com.meatproxy.autoflow.engine.model.FgsReason
import com.meatproxy.autoflow.engine.model.FgsTypeFlag
import com.meatproxy.autoflow.engine.model.TriggerLifecycleRequirement
import com.meatproxy.autoflow.engine.spi.CatalogRegistry
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

/**
 * Pure function computing the exact minimal set of OS listeners, manifest receivers,
 * Accessibility event masks, sensors, and Foreground Service flags needed by enabled rules.
 */
class ResourceGraphPlanner(
    private val catalogRegistry: CatalogRegistry,
    private val ownPackage: String
) {
    fun plan(enabledRules: List<AutomationRule>): ActiveResourcePlan {
        val activeRules = enabledRules.filter { it.enabled }
        val manifestComponents = LinkedHashSet<String>()
        val dynamicBroadcasts = LinkedHashSet<String>()
        val activeSensors = LinkedHashSet<String>()
        val geofenceIds = LinkedHashSet<String>()
        val scheduledIds = LinkedHashSet<String>()
        val fgsTypeFlags = LinkedHashSet<FgsTypeFlag>()
        val fgsReasons = ArrayList<FgsReason>()

        var needsNotificationListener = false
        var accEventMask = 0
        var accFilterKeys = false
        var accReportViewIds = false
        var accEnabled = false
        var accWildcardPackage = false
        val accPackages = LinkedHashSet<String>()
        var accTimeoutMs = 500L

        for (rule in activeRules) {
            for (trigger in rule.triggers) {
                val desc = catalogRegistry.findDescriptor(trigger.typeId) ?: continue

                desc.manifestComponentName?.let(manifestComponents::add)
                dynamicBroadcasts.addAll(desc.dynamicBroadcastActions)
                desc.sensorTypeId?.let(activeSensors::add)
                if (desc.isGeofence) geofenceIds.add(trigger.id)
                if (desc.isScheduled) scheduledIds.add(trigger.id)

                when (desc.lifecycleRequirement) {
                    TriggerLifecycleRequirement.NOTIFICATION_LISTENER -> {
                        needsNotificationListener = true
                    }
                    TriggerLifecycleRequirement.ACCESSIBILITY_SERVICE -> {
                        accEnabled = true
                        accEventMask = accEventMask or desc.accessibilityEventMask
                        if (desc.accessibilityFilterKeyEvents) accFilterKeys = true
                        if (desc.accessibilityReportViewIds) accReportViewIds = true

                        val pkgKey = desc.accessibilityPackageConfigKey
                        if (pkgKey != null) {
                            val elem = trigger.config[pkgKey]
                            val extracted = when (elem) {
                                is JsonPrimitive -> elem.content.takeIf { it.isNotBlank() }?.let(::listOf).orEmpty()
                                is JsonArray -> elem.mapNotNull { runCatching { it.jsonPrimitive.content }.getOrNull() }
                                    .filter { it.isNotBlank() }
                                else -> emptyList()
                            }
                            if (extracted.isEmpty() || extracted.contains("*")) {
                                accWildcardPackage = true
                            } else {
                                accPackages.addAll(extracted)
                            }
                        } else if (desc.accessibilityEventMask and AccessibilityMaskPlan.EVENT_WINDOW_STATE_CHANGED != 0) {
                            // App launch/close trigger needs to observe window state across apps
                            accWildcardPackage = true
                        }
                    }
                    TriggerLifecycleRequirement.FOREGROUND_SERVICE_SPECIAL_USE -> {
                        fgsTypeFlags.add(FgsTypeFlag.SPECIAL_USE)
                        fgsReasons.add(
                            FgsReason(
                                automationId = rule.id,
                                automationName = rule.name,
                                triggerTypeId = trigger.typeId,
                                reason = desc.fgsDescription ?: desc.displayName
                            )
                        )
                    }
                    TriggerLifecycleRequirement.FOREGROUND_SERVICE_CONNECTED_DEVICE -> {
                        fgsTypeFlags.add(FgsTypeFlag.CONNECTED_DEVICE)
                        fgsReasons.add(
                            FgsReason(
                                automationId = rule.id,
                                automationName = rule.name,
                                triggerTypeId = trigger.typeId,
                                reason = desc.fgsDescription ?: desc.displayName
                            )
                        )
                    }
                    TriggerLifecycleRequirement.NONE,
                    TriggerLifecycleRequirement.MANIFEST_RECEIVER,
                    TriggerLifecycleRequirement.OS_PERSISTENT_CALLBACK -> Unit
                }
            }

            // Check if any action inside entry/exit AST requires Accessibility or NLS transiently
            val actionIds = HashSet<String>()
            collectActionTypeIds(rule.entryAst, actionIds)
            rule.exitAst?.let { collectActionTypeIds(it, actionIds) }
            for (actionTypeId in actionIds) {
                val desc = catalogRegistry.findDescriptor(actionTypeId) ?: continue
                if (desc.lifecycleRequirement == TriggerLifecycleRequirement.NOTIFICATION_LISTENER) {
                    needsNotificationListener = true
                }
                // Note: UI-only actions keep eventTypesMask = 0 while idle!
            }
        }

        if (accEnabled) {
            accTimeoutMs = if (accEventMask and AccessibilityMaskPlan.EVENT_WINDOW_STATE_CHANGED != 0 &&
                accEventMask and AccessibilityMaskPlan.EVENT_WINDOW_CONTENT_CHANGED == 0
            ) {
                100L
            } else if (accEventMask and AccessibilityMaskPlan.EVENT_WINDOW_CONTENT_CHANGED != 0) {
                200L
            } else {
                200L
            }
        }

        val accessibilityPlan = if (!accEnabled) {
            AccessibilityMaskPlan.idle(ownPackage)
        } else {
            AccessibilityMaskPlan(
                enabled = true,
                eventTypesMask = accEventMask,
                filterKeyEvents = accFilterKeys,
                reportViewIds = accReportViewIds,
                watchedPackages = if (accWildcardPackage) null else accPackages.toSet(),
                notificationTimeoutMs = accTimeoutMs
            )
        }

        val requiresFgs = fgsTypeFlags.isNotEmpty()
        return ActiveResourcePlan(
            enabledManifestComponents = manifestComponents,
            dynamicBroadcastActions = dynamicBroadcasts,
            accessibilityPlan = accessibilityPlan,
            needsNotificationListener = needsNotificationListener,
            activeSensorTypes = activeSensors,
            geofenceTriggerIds = geofenceIds,
            scheduledTriggerIds = scheduledIds,
            requiresForegroundService = requiresFgs,
            fgsTypeFlags = fgsTypeFlags,
            fgsReasons = fgsReasons
        )
    }

    private fun collectActionTypeIds(node: ActionNode, out: MutableSet<String>) {
        when (node) {
            is ActionNode.InvokeAction -> out.add(node.typeId)
            is ActionNode.Sequence -> node.nodes.forEach { collectActionLeavesId(it, out) }
            is ActionNode.IfBranch -> {
                node.branches.forEach { collectActionTypeIds(it.body, out) }
                node.elseBranch?.let { collectActionTypeIds(it, out) }
            }
            is ActionNode.ForEachLoop -> collectActionTypeIds(node.body, out)
            is ActionNode.WhileLoop -> collectActionTypeIds(node.body, out)
            is ActionNode.TryCatch -> {
                collectActionTypeIds(node.tryBody, out)
                collectActionTypeIds(node.catchBody, out)
            }
            else -> Unit
        }
    }

    private fun collectActionLeavesId(node: ActionNode, out: MutableSet<String>) =
        collectActionTypeIds(node, out)
}
