/*
 * P_BitShiftLeft.kt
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

import avail.descriptor.numbers.AbstractNumberDescriptor.Companion.numericComparator
import avail.descriptor.numbers.InfinityDescriptor.Companion.negativeInfinity
import avail.descriptor.numbers.InfinityDescriptor.Companion.positiveInfinity
import avail.descriptor.numbers.IntegerDescriptor.Companion.fromInt
import avail.descriptor.numbers.IntegerDescriptor.Companion.negativeOne
import avail.descriptor.numbers.IntegerDescriptor.Companion.one
import avail.descriptor.numbers.IntegerDescriptor.Companion.zero
import avail.descriptor.representation.A_BasicObject
import avail.descriptor.representation.A_Number
import avail.descriptor.representation.A_Number.Companion.bitShift
import avail.descriptor.representation.A_Number.Companion.extractLong
import avail.descriptor.representation.A_Number.Companion.greaterThan
import avail.descriptor.representation.A_Number.Companion.isInt
import avail.descriptor.representation.A_Number.Companion.lessOrEqual
import avail.descriptor.representation.A_Number.Companion.lessThan
import avail.descriptor.representation.A_Number.Companion.minusCanDestroy
import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.A_Set.Companion.setSize
import avail.descriptor.representation.A_Set.Companion.setWithElementCanDestroy
import avail.descriptor.representation.A_Type
import avail.descriptor.representation.A_Type.Companion.instances
import avail.descriptor.representation.A_Type.Companion.isSubtypeOf
import avail.descriptor.representation.A_Type.Companion.lowerBound
import avail.descriptor.representation.A_Type.Companion.upperBound
import avail.descriptor.representation.AvailObject
import avail.descriptor.sets.SetDescriptor.Companion.emptySet
import avail.descriptor.sets.SetDescriptor.Companion.set
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tuple
import avail.descriptor.types.AbstractEnumerationTypeDescriptor.Companion.enumerationWith
import avail.descriptor.types.FunctionTypeDescriptor.Companion.functionType
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.i64
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.inclusive
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.integerRangeType
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.integers
import avail.exceptions.ArithmeticException
import avail.exceptions.AvailErrorCode.E_TOO_LARGE_TO_REPRESENT
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType
import avail.interpreter.levelTwo.operation.numbers.L2_BIT_LOGIC_OP
import avail.interpreter.levelTwo.operation.numbers.L2_BIT_LOGIC_OP.BitOperation.Shl
import avail.interpreter.levelTwo.operation.numbers.L2_BIT_LOGIC_OP.BitOperation.Shr
import avail.interpreter.primitive.Primitive.Flag.CanInline
import avail.interpreter.primitive.PrimitiveContext
import avail.interpreter.primitive.PrimitiveIsolated2
import avail.interpreter.primitive.Stable
import avail.interpreter.primitive.attemptToGenerateTwoIntToIntPrimitive
import avail.interpreter.primitive.guaranteeFoldLimit
import avail.optimizer.L2CallSite
import avail.optimizer.L2GeneratorInterface
import avail.utility.notNullAnd

/**
 * **Primitive:** Given any integer B, and a shift factor S, compute
 * ⌊B×2<sup>S</sup>⌋.  This is the left-shift operation, but when S is negative
 * it acts as a right-shift.
 *
 * @author Mark van Gulik &lt;mark@availlang.org&gt;
 */
@Suppress("unused")
object P_BitShiftLeft : PrimitiveIsolated2(CanInline), Stable
{
	override fun attemptIsolated(
		context: PrimitiveContext,
		baseInteger: AvailObject,
		shiftFactor: AvailObject
	): A_BasicObject?
	{
		return try
		{
			baseInteger.bitShift(shiftFactor, true)
		}
		catch (e: ArithmeticException)
		{
			context.fail(e.errorCode)
		}
	}

	override fun fallibilityForArgumentTypes(
		argumentTypes: List<A_Type>
	): Fallibility
	{
		val (baseRange, shiftFactors) = argumentTypes
		return when
		{
			shiftFactors.upperBound.lessOrEqual(zero) ->
			{
				// A left shift by a non-positive amount is a right shift by a
				// non-negative amount, so it can't exceed the limit if the base
				// wasn't already in violation.
				Fallibility.CallSiteCannotFail
			}
			shiftFactors.upperBound.isInt && baseRange.isSubtypeOf(i64) ->
			{
				// The base is at most 8 bytes of data, and the shift amount is
				// at most 2^31.  It might be big, but it won't overflow.
				Fallibility.CallSiteCannotFail
			}
 			else -> super.fallibilityForArgumentTypes(argumentTypes)
		}
	}

	context(_: Protected)
	override fun restrictionGuaranteedByVM(
		rawFunction: A_RawFunction?,
		argumentTypes: List<A_Type>
	): TypeRestriction
	{
		val (baseIntegers: A_Type, shiftFactors: A_Type) = argumentTypes
		if (baseIntegers.isEnumeration
			&& shiftFactors.isEnumeration
			&& shiftFactors.upperBound.lessOrEqual(analysisShiftLimit))
		{
			val bases = baseIntegers.instances
			val leftShifts = shiftFactors.instances
			// If there are sufficiently few combinations, compute them all.
			if (bases.setSize.toLong() * leftShifts.setSize.toLong() <=
				guaranteeFoldLimit)
			{
				var results = emptySet
				leftShifts.forEach { leftShift ->
					bases.forEach { base ->
						results = results.setWithElementCanDestroy(
							base.bitShift(leftShift, false), true)
					}
				}
				return restrictionForType(enumerationWith(results))
			}
		}
		val lowBase = baseIntegers.lowerBound
		val highBase = baseIntegers.upperBound
		val leastLeftShift = shiftFactors.lowerBound
		val mostLeftShift = shiftFactors.upperBound
		val mostRightShift = zero.minusCanDestroy(leastLeftShift, false)
		//val leastRightShift = zero.minusCanDestroy(mostRightShift, false)
		if (baseIntegers.isSubtypeOf(inclusive(negativeOne, zero)))
		{
			// Shifting 0 or -1 by any finite amount, left or right, should
			// have no effect on the value.
			return restrictionForType(baseIntegers)
		}
		// Shifting is monotonic, so calculate the four potential boundaries and
		// use [min, max] of them, excluding infinities.  Also include whichever
		// of the fixed points {0, -1} are present.
		val bounds = mutableListOf<A_Number>()
		if (zero.isInstanceOf(baseIntegers)) bounds.add(zero)
		if (negativeOne.isInstanceOf(baseIntegers)) bounds.add(negativeOne)
		// Deal with the negatives below -1.
		if (lowBase.lessThan(negativeOne))
		{
			// There are values < -1, which can grow in magnitude under shifts.
			// If the left shift would be huge, estimate it as -∞ instead.
			bounds.add(
				if (mostLeftShift.greaterThan(analysisShiftLimit))
					negativeInfinity
				else lowBase.bitShift(mostLeftShift, false))
			// Now find the negative output with least magnitude.
			val highBaseBelowNegativeOne =
				if (highBase.lessThan(negativeOne)) highBase
				else fromInt(-2)
			bounds.add(
				when
				{
					mostRightShift.equals(positiveInfinity) -> negativeOne
					// A huge left shift only increases the magnitude, so the
					// unshifted value bounds it.
					leastLeftShift.greaterThan(analysisShiftLimit) ->
						highBaseBelowNegativeOne
					else ->
						highBaseBelowNegativeOne.bitShift(leastLeftShift, false)
				})
		}
		// Now for the strictly positives (>0).
		if (highBase.greaterThan(zero))
		{
			// There are values > 0, which can grow in magnitude under shifts.
			// If the left shift would be huge, estimate it as ∞ instead.
			bounds.add(
				if (mostLeftShift.greaterThan(analysisShiftLimit))
					positiveInfinity
				else highBase.bitShift(mostLeftShift, false))
			// Now find the positive output with least magnitude.
			val lowBaseAboveZero =
				if (lowBase.greaterThan(zero)) lowBase
				else one
			bounds.add(
				when
				{
					mostRightShift.equals(positiveInfinity) -> zero
					// A huge left shift only increases the magnitude, so the
					// unshifted value bounds it.
					leastLeftShift.greaterThan(analysisShiftLimit) ->
						lowBaseAboveZero
					else -> lowBaseAboveZero.bitShift(leastLeftShift, false)
				})
		}
		val min = bounds.minWithOrNull(numericComparator)!!
		val max = bounds.maxWithOrNull(numericComparator)!!
		return restrictionForType(
			integerRangeType(min, min.isFinite, max, max.isFinite))
	}

	/**
	 * The largest left shift for which the result type is computed exactly.
	 * Beyond it, the result is estimated as unbounded rather than computed,
	 * since it could be too large to represent.  [P_BitShiftRight] shares
	 * it, since a negative right shift is a left shift.
	 */
	val analysisShiftLimit = fromInt(10_000)

	override fun L2GeneratorInterface.tryToGenerateInPlace(
		arguments: List<L2ReadBoxedOperand>,
		argumentTypes: List<A_Type>,
		callSite: L2CallSite
	): Boolean = attemptToGenerateTwoIntToIntPrimitive(
		callSite,
		arguments,
		argumentTypes,
		ifOutputIsInt = {
			val outputType = intWrite.restriction().type
			when
			{
				outputType.lowerBound.equals(outputType.upperBound) ->
				{
					// The resulting value is known precisely.
					moveConstant(
						outputType.lowerBound,
						intWrite.semanticValues())
				}
				intA.type.isSubtypeOf(inclusive(-1, 0)) ||
					intB.type.isSubtypeOf(inclusive(0, 0)) ->
				{
					// Either:
					//   1. The base is always in [-1, 0], so the shift, whether
					//      left or right, has no effect, or
					//   2. The shift is always zero, likewise having no effect.
					move(intA.semanticValue(), intWrite.semanticValues())
				}
				intB.type.isSubtypeOf(inclusive(0, 63)) ->
				{
					// The shift is in [0..63], so the JVM can directly handle
					// it.
					+L2_BIT_LOGIC_OP(Shl, intA, intB, intWrite)
				}
				intB.constantOrNull.notNullAnd { extractLong in -63L..0L } ->
				{
					// The shift is a constant in [-63..0], so we can convert it
					// to a constant right shift that the JVM can handle.
					+L2_BIT_LOGIC_OP(
						Shr,
						intA,
						unboxedIntConstant(-intB.constantOrNull!!.extractLong),
						intWrite)
				}
				else ->
				{
					// This is already a rare situation, so just fall back, even
					// though we know the value would fit in an i64.  If we ever
					// need to optimize the remaining case, we'll have to emit
					// tests for the shift factors falling into [MIN_LONG..-64],
					// [-63..-1], [0..63], and [64..MAX_LONG], and generate
					// separate code to handle each reachable case separately.
					jumpTo(this.intFailure)
				}
			}
		},
		ifOutputIsPossiblyInt = {
			// Fall back completely if the shift could overflow an i64.
			jumpTo(intFailure)
		},
		range = i64)

	override fun privateBlockTypeRestriction(): A_Type =
		functionType(
			tuple(
				integers,
				integers),
			integers)

	override fun privateFailureVariableType(): A_Type =
		enumerationWith(set(E_TOO_LARGE_TO_REPRESENT))

	override val semanticInfixOperatorString: String? get() = "Shl"
}
