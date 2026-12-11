/*
 * P_InstanceCount.kt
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

import avail.descriptor.numbers.InfinityDescriptor.Companion.positiveInfinity
import avail.descriptor.numbers.IntegerDescriptor.Companion.one
import avail.descriptor.numbers.IntegerDescriptor.Companion.zero
import avail.descriptor.representation.A_BasicObject
import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.A_Type
import avail.descriptor.representation.A_Type.Companion.instance
import avail.descriptor.representation.A_Type.Companion.instanceCount
import avail.descriptor.representation.A_Type.Companion.isSubtypeOf
import avail.descriptor.representation.A_Type.Companion.lowerBound
import avail.descriptor.representation.A_Type.Companion.upperBound
import avail.descriptor.representation.AvailObject
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tuple
import avail.descriptor.types.BottomTypeDescriptor.Companion.bottom
import avail.descriptor.types.BottomTypeDescriptor.Companion.bottomMeta
import avail.descriptor.types.FunctionTypeDescriptor.Companion.functionType
import avail.descriptor.types.InstanceMetaDescriptor.Companion.topMeta
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.inclusive
import avail.descriptor.types.PrimitiveTypeDescriptor.Types
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForConstant
import avail.interpreter.primitive.Primitive.Flag.CanInline
import avail.interpreter.primitive.Primitive.Flag.CannotFail
import avail.interpreter.primitive.PrimitiveContext
import avail.interpreter.primitive.PrimitiveIsolated1
import avail.interpreter.primitive.Stable
import avail.optimizer.PostPhiData
import avail.optimizer.L2SplitCondition
import avail.optimizer.L2SplitCondition.Companion.typeRestrictionConditions

/**
 * **Primitive:** How many instances does the specified [type][topMeta] have?
 */
@Suppress("unused")
object P_InstanceCount : PrimitiveIsolated1(CannotFail, CanInline), Stable
{
	override fun attemptIsolated(
		context: PrimitiveContext,
		type: AvailObject
	): A_BasicObject?
	{
		return type.instanceCount
	}

	context(_: Protected)
	override fun restrictionGuaranteedByVM(
		rawFunction: A_RawFunction?,
		argumentTypes: List<A_Type>
	): TypeRestriction
	{
		val type = argumentTypes[0]

		if (type.equals(bottomMeta)) return restrictionForConstant(zero)
		val general =
			super.restrictionGuaranteedByVM(rawFunction, argumentTypes)
		if (!type.isInstanceMeta) return general
		val innerType = type.instance
		val maxCount = when
		{
			// The argument is a metatype or ⊥, with at most one instance.
			innerType.isInstanceMeta -> one
			// Say we statically have a metatype whose instance is an
			// enumeration type of N non-types.  For example, boolean's type
			// has the instance boolean, which is just an enumeration of the
			// true and false atoms.  If a call site for this primitive has
			// the argument typed as boolean's type, then it may be called at
			// runtime with boolean, {true}ᵀ, {false}ᵀ, or ⊥.  These would
			// have an instance count of 2, 1, 1, and 0, respectively.
			innerType.isSubtypeOf(Types.NONTYPE()) -> innerType.instanceCount
			else -> positiveInfinity
		}
		return general.intersectionWithType(inclusive(zero, maxCount))
	}

	/**
	 * A type other than `⊥` has at least one instance, so if the argument
	 * cannot be `⊥`, neither can the count be zero.  A count that is then
	 * determined is answered as that constant.
	 */
	override fun guaranteedRestrictionFromArguments(
		rawFunction: A_RawFunction?,
		argumentRestrictions: List<TypeRestriction>
	): TypeRestriction
	{
		var restriction = super.guaranteedRestrictionFromArguments(
			rawFunction, argumentRestrictions)
		if (!argumentRestrictions[0].canBeBottom)
		{
			restriction = restriction.intersectionWithType(
				inclusive(one, positiveInfinity))
		}
		val range = restriction.type
		return when
		{
			range.isIntegerRangeType
				&& range.lowerBound.equals(range.upperBound) ->
				restrictionForConstant(range.lowerBound)
			else -> restriction
		}
	}

	override fun PostPhiData.interestingSplitConditions(
		readBoxedOperands: List<L2ReadBoxedOperand>
	): List<L2SplitCondition?> = buildList {
		// If we can separate knowledge of whether the argument is bottomMeta,
		// we can produce 0 along that path.
		val argument = readBoxedOperands[0]
		if (argument.restriction.intersectsType(bottomMeta))
		{
			addAll(
				typeRestrictionConditions(
					setOf(argument.register()),
					restrictionForConstant(bottom)))
		}
	}

	override fun privateBlockTypeRestriction(): A_Type =
		functionType(
			tuple(topMeta),
			inclusive(zero, positiveInfinity))

	override val canDestroyArguments get() = false
}
