/*
 * P_CreateIntegerRange.kt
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
package avail.interpreter.primitive.integers

import avail.descriptor.atoms.AtomDescriptor.Companion.trueObject
import avail.descriptor.representation.A_Atom.Companion.extractBoolean
import avail.descriptor.representation.A_BasicObject
import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.A_Type
import avail.descriptor.representation.A_Type.Companion.lowerBound
import avail.descriptor.representation.A_Type.Companion.upperBound
import avail.descriptor.representation.AvailObject
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tuple
import avail.descriptor.types.EnumerationTypeDescriptor.Companion.booleanType
import avail.descriptor.types.FunctionTypeDescriptor.Companion.functionType
import avail.descriptor.types.InstanceMetaDescriptor.Companion.instanceMeta
import avail.descriptor.types.IntegerRangeTypeDescriptor
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.extendedIntegers
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.extendedIntegersMeta
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.integerRangeType
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType
import avail.interpreter.primitive.Primitive.Flag.CanInline
import avail.interpreter.primitive.Primitive.Flag.CannotFail
import avail.interpreter.primitive.PrimitiveContext
import avail.interpreter.primitive.PrimitiveIsolated4
import avail.interpreter.primitive.Stable

/**
 * **Primitive:** Answer the [integer&#32;range][IntegerRangeTypeDescriptor]
 * constrained by the specified upper and lower bounds. The provided
 * [booleans][booleanType] indicate whether their corresponding bounds are
 * inclusive (`true`) or exclusive (`false`).
 */
@Suppress("unused")
object P_CreateIntegerRange
	: PrimitiveIsolated4(CannotFail, CanInline), Stable
{
	override fun attemptIsolated(
		context: PrimitiveContext,
		min: AvailObject,
		minInc: AvailObject,
		max: AvailObject,
		maxInc: AvailObject
	): A_BasicObject?
	{
		return integerRangeType(
			min, minInc.extractBoolean, max, maxInc.extractBoolean)
	}

	override fun privateBlockTypeRestriction(): A_Type =
		functionType(
			tuple(
				extendedIntegers,
				booleanType,
				extendedIntegers,
				booleanType),
			extendedIntegersMeta)

	/**
	 * Every range this builds lies within the range from the least possible
	 * lower bound to the greatest possible upper bound, so the result is an
	 * instance of that range's metatype.  Each end of that range is
	 * inclusive only when its bound's type admits that extreme value and its
	 * flag's type admits `true`; otherwise every range built excludes the
	 * extreme value.
	 */
	context(_: Protected)
	override fun restrictionGuaranteedByVM(
		rawFunction: A_RawFunction?,
		argumentTypes: List<A_Type>
	): TypeRestriction
	{
		val (minType, minIncType, maxType, maxIncType) = argumentTypes
		val min = minType.lowerBound
		val max = maxType.upperBound
		val hull = integerRangeType(
			min,
			min.isInstanceOf(minType) && trueObject.isInstanceOf(minIncType),
			max,
			max.isInstanceOf(maxType) && trueObject.isInstanceOf(maxIncType))
		return restrictionForType(instanceMeta(hull))
	}
}
