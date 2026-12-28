package com.meatproxy.autoflow.di

import android.content.Context
import com.meatproxy.autoflow.engine.codec.AutomationJsonCodec
import com.meatproxy.autoflow.engine.codec.TemplateRiskAnalyzer
import com.meatproxy.autoflow.engine.expr.ExpressionEvaluator
import com.meatproxy.autoflow.engine.expr.TemplateInterpolator
import com.meatproxy.autoflow.engine.runtime.AstInterpreter
import com.meatproxy.autoflow.engine.runtime.CatalogRegistryImpl
import com.meatproxy.autoflow.engine.runtime.CompiledRuleRegistry
import com.meatproxy.autoflow.engine.runtime.ConstraintTreeEvaluator
import com.meatproxy.autoflow.engine.runtime.EventMacroOrchestrator
import com.meatproxy.autoflow.engine.runtime.InteractiveDebugController
import com.meatproxy.autoflow.engine.runtime.ResourceGraphPlanner
import com.meatproxy.autoflow.engine.runtime.StateProfileReconciler
import com.meatproxy.autoflow.engine.runtime.SystemFactsProvider
import com.meatproxy.autoflow.engine.spi.ActionExecutor
import com.meatproxy.autoflow.engine.spi.AutomationRepository
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.CatalogRegistry
import com.meatproxy.autoflow.engine.spi.Clock
import com.meatproxy.autoflow.engine.spi.ConstraintEvaluator
import com.meatproxy.autoflow.engine.spi.ContinuationRepository
import com.meatproxy.autoflow.engine.spi.ContinuationSchedulerPort
import com.meatproxy.autoflow.engine.spi.ExecutionJournal
import com.meatproxy.autoflow.engine.spi.ProfileStateRepository
import com.meatproxy.autoflow.engine.spi.VariableRepository
import com.meatproxy.autoflow.engine.spi.WakeLockLeaseManager
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object EngineModule {

    @Provides
    @Singleton
    fun provideCatalogRegistry(
        descriptors: Set<@JvmSuppressWildcards BlockDescriptor>
    ): CatalogRegistry = CatalogRegistryImpl(descriptors)

    @Provides
    @Singleton
    fun provideInteractiveDebugController(): InteractiveDebugController =
        InteractiveDebugController()

    @Provides
    @Singleton
    fun provideExpressionEvaluator(clock: Clock): ExpressionEvaluator =
        ExpressionEvaluator(clock)

    @Provides
    @Singleton
    fun provideTemplateInterpolator(evaluator: ExpressionEvaluator): TemplateInterpolator =
        TemplateInterpolator(evaluator)

    @Provides
    @Singleton
    fun provideConstraintTreeEvaluator(
        evaluators: Map<String, @JvmSuppressWildcards ConstraintEvaluator>
    ): ConstraintTreeEvaluator = ConstraintTreeEvaluator(evaluators)

    @Provides
    @Singleton
    fun provideCompiledRuleRegistry(
        constraintEvaluator: ConstraintTreeEvaluator
    ): CompiledRuleRegistry = CompiledRuleRegistry(constraintEvaluator)

    @Provides
    @Singleton
    fun provideAstInterpreter(
        actionExecutors: Map<String, @JvmSuppressWildcards ActionExecutor>,
        constraintEvaluator: ConstraintTreeEvaluator,
        expressionEvaluator: ExpressionEvaluator,
        templateInterpolator: TemplateInterpolator,
        variableRepository: VariableRepository,
        continuationRepository: ContinuationRepository,
        executionJournal: ExecutionJournal,
        automationRepository: AutomationRepository,
        clock: Clock,
        systemFacts: SystemFactsProvider
    ): AstInterpreter = AstInterpreter(
        actionExecutors = actionExecutors,
        constraintEvaluator = constraintEvaluator,
        expressionEvaluator = expressionEvaluator,
        templateInterpolator = templateInterpolator,
        variableRepository = variableRepository,
        continuationRepository = continuationRepository,
        executionJournal = executionJournal,
        subroutineLookup = { id -> automationRepository.getRule(id)?.entryAst },
        clock = clock,
        systemFacts = systemFacts
    )

    @Provides
    @Singleton
    fun provideEventMacroOrchestrator(
        ruleRegistry: CompiledRuleRegistry,
        automationRepository: AutomationRepository,
        variableRepository: VariableRepository,
        constraintEvaluator: ConstraintTreeEvaluator,
        interpreter: AstInterpreter,
        expressionEvaluator: ExpressionEvaluator,
        templateInterpolator: TemplateInterpolator,
        executionJournal: ExecutionJournal,
        wakeLockLeaseManager: WakeLockLeaseManager,
        continuationScheduler: ContinuationSchedulerPort,
        clock: Clock,
        systemFacts: SystemFactsProvider
    ): EventMacroOrchestrator = EventMacroOrchestrator(
        ruleRegistry = ruleRegistry,
        automationRepository = automationRepository,
        variableRepository = variableRepository,
        constraintEvaluator = constraintEvaluator,
        interpreter = interpreter,
        expressionEvaluator = expressionEvaluator,
        templateInterpolator = templateInterpolator,
        executionJournal = executionJournal,
        wakeLockLeaseManager = wakeLockLeaseManager,
        continuationScheduler = continuationScheduler,
        clock = clock,
        systemFacts = systemFacts
    )

    @Provides
    @Singleton
    fun provideStateProfileReconciler(
        profileStateRepository: ProfileStateRepository,
        variableRepository: VariableRepository,
        actionExecutors: Map<String, @JvmSuppressWildcards ActionExecutor>,
        constraintEvaluator: ConstraintTreeEvaluator,
        interpreter: AstInterpreter,
        expressionEvaluator: ExpressionEvaluator,
        templateInterpolator: TemplateInterpolator,
        clock: Clock,
        systemFacts: SystemFactsProvider
    ): StateProfileReconciler = StateProfileReconciler(
        profileStateRepository = profileStateRepository,
        variableRepository = variableRepository,
        actionExecutors = actionExecutors,
        constraintEvaluator = constraintEvaluator,
        interpreter = interpreter,
        expressionEvaluator = expressionEvaluator,
        templateInterpolator = templateInterpolator,
        clock = clock,
        systemFacts = systemFacts
    )

    @Provides
    @Singleton
    fun provideResourceGraphPlanner(
        catalogRegistry: CatalogRegistry,
        @ApplicationContext context: Context
    ): ResourceGraphPlanner = ResourceGraphPlanner(
        catalogRegistry = catalogRegistry,
        ownPackage = context.packageName
    )

    @Provides
    @Singleton
    fun provideAutomationJsonCodec(json: Json): AutomationJsonCodec = AutomationJsonCodec(json)

    @Provides
    @Singleton
    fun provideTemplateRiskAnalyzer(): TemplateRiskAnalyzer = TemplateRiskAnalyzer()
}
