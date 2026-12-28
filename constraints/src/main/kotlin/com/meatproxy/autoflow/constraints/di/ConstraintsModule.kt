package com.meatproxy.autoflow.constraints.di

import com.meatproxy.autoflow.constraints.ExpressionConstraintDescriptor
import com.meatproxy.autoflow.constraints.ExpressionConstraintEvaluator
import com.meatproxy.autoflow.constraints.VariableCompareConstraintDescriptor
import com.meatproxy.autoflow.constraints.VariableCompareConstraintEvaluator
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.ConstraintEvaluator
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoMap
import dagger.multibindings.IntoSet
import dagger.multibindings.StringKey

@Module
@InstallIn(SingletonComponent::class)
abstract class ConstraintsModule {
    @Binds @IntoSet abstract fun bindExprDesc(impl: ExpressionConstraintDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindVarCompareDesc(impl: VariableCompareConstraintDescriptor): BlockDescriptor

    @Binds @IntoMap @StringKey(ExpressionConstraintEvaluator.TYPE_ID)
    abstract fun bindExprEval(impl: ExpressionConstraintEvaluator): ConstraintEvaluator

    @Binds @IntoMap @StringKey(VariableCompareConstraintEvaluator.TYPE_ID)
    abstract fun bindVarCompareEval(impl: VariableCompareConstraintEvaluator): ConstraintEvaluator
}
