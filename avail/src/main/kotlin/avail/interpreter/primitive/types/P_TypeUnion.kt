/*
 * P_TypeUnion.kt
 * Copyright © 1993-2022, The Avail Foundation, LLC.
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * * Redistributions of source code must retain the above copyright notice, this
 *   list of conditions and the following disclaimer.
 *
 * * Redistributions in binary form must reproduce the above copyright notice,
 *   this list of conditions and the following disclaimer in the documentation
 *   and/or other materials provided with the distribution.
 *
 * * Neither the name of the copyright holder nor the names of the contributors
 *   may be used to endorse or promote products derived from this software
 *   without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
 * ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE
 * LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
 * CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
 * SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
 * INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN
 * CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
 * ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE
 * POSSIBILITY OF SUCH DAMAGE.
 */
package avail.interpreter.primitive.types

import avail.descriptor.representation.A_BasicObject
import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.A_Type
import avail.descriptor.representation.A_Type.Companion.typeUnion
import avail.descriptor.representation.AvailObject
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tuple
import avail.descriptor.types.BottomTypeDescriptor.Companion.bottom
import avail.descriptor.types.BottomTypeDescriptor.Companion.bottomMeta
import avail.descriptor.types.FunctionTypeDescriptor.Companion.functionType
import avail.descriptor.types.InstanceMetaDescriptor.Companion.instanceMeta
import avail.descriptor.types.InstanceMetaDescriptor.Companion.topMeta
import avail.descriptor.types.PrimitiveTypeDescriptor.Types.TOP
import avail.descriptor.types.TypeDescriptor
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForConstant
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType
import avail.interpreter.levelTwo.operation.L2_TYPE_UNION
import avail.interpreter.primitive.Primitive.Flag.CanInline
import avail.interpreter.primitive.Primitive.Flag.CannotFail
import avail.interpreter.primitive.PrimitiveContext
import avail.interpreter.primitive.PrimitiveIsolated2
import avail.interpreter.primitive.Stable
import avail.optimizer.L2CallSite
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.L2SplitCondition
import avail.optimizer.L2SplitCondition.Companion.typeRestrictionConditions
import avail.optimizer.PostPhiData
import avail.utility.notNullAnd

/**
 * **Primitive:** Answer the type union of the specified
 * [types][TypeDescriptor].
 */
@Suppress("unused")
object P_TypeUnion : PrimitiveIsolated2(CannotFail, CanInline), Stable
{
	override fun attemptIsolated(
		context: PrimitiveContext,
		type1: AvailObject,
		type2: AvailObject
	): A_BasicObject?
	{
		return type1.typeUnion(type2).makeImmutable()
	}

	override fun privateBlockTypeRestriction(): A_Type =
		functionType(
			tuple(topMeta, topMeta),
			topMeta)

	context(_: Protected)
	override fun restrictionGuaranteedByVM(
		rawFunction: A_RawFunction?,
		argumentTypes: List<A_Type>): TypeRestriction
	{
		val (meta1, meta2) = argumentTypes
		// By metavariance.
		return restrictionForType(meta1.typeUnion(meta2))
	}

	override fun PostPhiData.interestingSplitConditions(
		readBoxedOperands: List<L2ReadBoxedOperand>
	): List<L2SplitCondition?> = buildList {
		val (arg1, arg2) = readBoxedOperands
		// Since we can optimize based on whether ⊥ is possible for one or the
		// other argument, whether only ⊥ is present, and whether only ⊤ is
		// present, try to avoid merges that destroy that information.
		addAll(
			typeRestrictionConditions(
				setOf(arg1.register(), arg2.register()),
				restrictionForConstant(bottom)))
		addAll(
			typeRestrictionConditions(
				setOf(arg1.register(), arg2.register()),
				restrictionForConstant(TOP())))
		addAll(
			typeRestrictionConditions(
				setOf(arg1.register(), arg2.register()),
				restrictionForType(topMeta).minusValue(bottom)))
	}

	override fun L2GeneratorInterface.tryToGenerateSpecialPrimitiveInvocation(
		functionToCallReg: L2ReadBoxedOperand,
		rawFunction: A_RawFunction,
		arguments: List<L2ReadBoxedOperand>,
		argumentTypes: List<A_Type>,
		callSite: L2CallSite
	): Boolean
	{
		val (arg1, arg2) = arguments
		val (argType1, argType2) = argumentTypes
		val restriction1 = arg1.restriction
		val restriction2 = arg2.restriction
		val const1 = arg1.constantOrNull
		val const2 = arg2.constantOrNull
		val answer = when
		{
			// ⊥ ∪ t = t.
			const1.notNullAnd { isBottom } -> arg2
			// t ∪ ⊥ = t.
			const2.notNullAnd { isBottom } -> arg1
			// Fold constant types.
			const1 !== null && const2 !== null ->
				boxedConstant(const1.typeUnion(const2))
			// Every t ⊆ const1, so const1 ∪ t = const1.
			const1 !== null
				&& restriction2.containedByType(instanceMeta(const1)) -> arg1
			// Every t ⊆ const2, so t ∪ const2 = const2.
			const2 !== null
				&& restriction1.containedByType(instanceMeta(const2)) -> arg2
			else -> null
		}
		if (answer !== null)
		{
			callSite.useAnswer(answer)
			return true
		}
		// Compute the union of the metatypes (the argTypes), which will be the
		// bound for the resulting type (arg1 ∪ arg2), due to metacovariance.
		// If neither argument can be ⊥, neither can their union, so exclude
		// it as a potential performance nicety.
		var restriction = restrictionForType(argType1.typeUnion(argType2))
		if (!restriction1.containsEntireType(bottomMeta)
			&& !restriction2.containsEntireType(bottomMeta))
		{
			restriction = restriction.minusValue(bottom)
		}
		val writer = boxedWriteTemp("type union", restriction)
		+L2_TYPE_UNION(arg1, arg2, writer)
		callSite.useAnswer(readBoxed(writer))
		return true
	}
}
