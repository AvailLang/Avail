/*
 * P_Addition.kt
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
package avail.interpreter.primitive.numbers

import avail.descriptor.numbers.AbstractNumberDescriptor
import avail.descriptor.numbers.AbstractNumberDescriptor.Companion.binaryNumericOperationTypeBound
import avail.descriptor.numbers.InfinityDescriptor.Companion.negativeInfinity
import avail.descriptor.numbers.InfinityDescriptor.Companion.positiveInfinity
import avail.descriptor.representation.A_BasicObject
import avail.descriptor.representation.A_Number.Companion.equalsInt
import avail.descriptor.representation.A_Number.Companion.plusCanDestroy
import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.A_Type
import avail.descriptor.representation.A_Type.Companion.lowerBound
import avail.descriptor.representation.A_Type.Companion.upperBound
import avail.descriptor.representation.AvailObject
import avail.descriptor.sets.SetDescriptor.Companion.set
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tuple
import avail.descriptor.types.AbstractEnumerationTypeDescriptor.Companion.enumerationWith
import avail.descriptor.types.FunctionTypeDescriptor.Companion.functionType
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.extendedIntegers
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.i64
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.integerRangeTypeWithInfinities
import avail.descriptor.types.PrimitiveTypeDescriptor.Types.NUMBER
import avail.exceptions.ArithmeticException
import avail.exceptions.AvailErrorCode.E_CANNOT_ADD_UNLIKE_INFINITIES
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType
import avail.interpreter.levelTwo.operation.numbers.L2_ADD_INT_TO_INT
import avail.interpreter.levelTwo.operation.numbers.L2_BIT_LOGIC_OP
import avail.interpreter.levelTwo.operation.numbers.L2_BIT_LOGIC_OP.BitOperation.Add
import avail.interpreter.primitive.Primitive.Fallibility.CallSiteCanFail
import avail.interpreter.primitive.Primitive.Fallibility.CallSiteCannotFail
import avail.interpreter.primitive.Primitive.Flag.CanInline
import avail.interpreter.primitive.PrimitiveContext
import avail.interpreter.primitive.PrimitiveIsolated2
import avail.interpreter.primitive.Stable
import avail.interpreter.primitive.attemptToGenerateTwoIntToIntPrimitive
import avail.optimizer.L2CallSite
import avail.optimizer.L2Generator.Companion.edgeTo
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.manifest.L2ValueManifest
import avail.optimizer.values.L2SemanticValue
import avail.optimizer.values.L2SemanticValue.Companion.primitiveInvocation
import avail.utility.notNullAnd

/**
 * **Primitive:** Add two [numbers][AbstractNumberDescriptor].
 */
@Suppress("unused")
object P_Addition : PrimitiveIsolated2(CanInline), Stable
{
	override fun attemptIsolated(
		context: PrimitiveContext,
		a: AvailObject,
		b: AvailObject
	): A_BasicObject?
	{
		return try
		{
			a.plusCanDestroy(b, true)
		}
		catch (e: ArithmeticException)
		{
			context.fail(e.errorCode)
		}
	}

	override fun privateBlockTypeRestriction(): A_Type =
		functionType(tuple(NUMBER(), NUMBER()), NUMBER())

	override fun privateFailureVariableType(): A_Type =
		enumerationWith(set(E_CANNOT_ADD_UNLIKE_INFINITIES))

	context(_: Protected)
	override fun restrictionGuaranteedByVM(
		rawFunction: A_RawFunction?,
		argumentTypes: List<A_Type>
	): TypeRestriction
	{
		val (aType, bType) = argumentTypes
		try
		{
			if (aType.isIntegerRangeType && bType.isIntegerRangeType)
			{
				val low = aType.lowerBound.plusCanDestroy(
					bType.lowerBound, false)
				val high = aType.upperBound.plusCanDestroy(
					bType.upperBound, false)
				val includesNegativeInfinity =
					negativeInfinity.isInstanceOf(aType)
						|| negativeInfinity.isInstanceOf(bType)
				val includesInfinity =
					positiveInfinity.isInstanceOf(aType)
						|| positiveInfinity.isInstanceOf(bType)
				return restrictionForType(
					integerRangeTypeWithInfinities(
						low, high, includesNegativeInfinity, includesInfinity))
			}
		}
		catch (e: ArithmeticException)
		{
			// $FALL-THROUGH$
		}

		return restrictionForType(binaryNumericOperationTypeBound(aType, bType))
	}

	override fun fallibilityForArgumentTypes(
		argumentTypes: List<A_Type>): Fallibility
	{
		val (aType, bType) = argumentTypes

		val aTypeIncludesNegativeInfinity = negativeInfinity.isInstanceOf(aType)
		val aTypeIncludesInfinity = positiveInfinity.isInstanceOf(aType)
		val bTypeIncludesNegativeInfinity = negativeInfinity.isInstanceOf(bType)
		val bTypeIncludesInfinity = positiveInfinity.isInstanceOf(bType)
		return if (aTypeIncludesInfinity && bTypeIncludesNegativeInfinity
			|| aTypeIncludesNegativeInfinity && bTypeIncludesInfinity)
		{
			CallSiteCanFail
		}
		else
		{
			CallSiteCannotFail
		}
	}

	/**
	 * Answer a sum that the arguments already determine, then the identities
	 * `0 + x = x` and `x + 0 = x` for an extended integer `x`, which cannot
	 * fail, and otherwise generate the unboxed forms, if the types allow.
	 */
	override fun L2GeneratorInterface.tryToGenerateInPlace(
		arguments: List<L2ReadBoxedOperand>,
		argumentTypes: List<A_Type>,
		callSite: L2CallSite
	): Boolean
	{
		val (arg1, arg2) = arguments
		val resultType = callSite.answerRestriction.intersection(
			guaranteedRestriction(null, argumentTypes)).type
		if (resultType.isIntegerRangeType
			&& resultType.lowerBound.equals(resultType.upperBound)
			&& cannotFailAt(callSite, argumentTypes))
		{
			// The arguments determine the sum.
			callSite.useConstantAnswer(resultType.lowerBound)
			return true
		}
		// Only check for identities if the inputs are extended integers.
		if (arg1.restriction.containedByType(extendedIntegers)
			&& arg2.restriction.containedByType(extendedIntegers))
		{
			if (arg1.constantOrNull.notNullAnd { equalsInt(0) })
			{
				// 0 + x = x  (since x is an extended integer).
				callSite.useAnswer(arg2)
				return true
			}
			if (arg2.constantOrNull.notNullAnd { equalsInt(0) })
			{
				// x + 0 = x  (since x is an extended integer).
				callSite.useAnswer(arg1)
				return true
			}
			// TODO We could look for chains of additions and subtractions where
			//  every value was an integer, and commute/associate all the
			//  constants together, folding them.
		}
		return attemptToGenerateTwoIntToIntPrimitive(
			callSite,
			arguments,
			argumentTypes,
			ifOutputIsInt = {
				+L2_BIT_LOGIC_OP(Add, intA, intB, intWrite)
			},
			ifOutputIsPossiblyInt = {
				L2_ADD_INT_TO_INT(
					augend = intA,
					addend = intB,
					sum = intWrite,
					inRange = edgeTo(intSuccess),
					outOfRange = edgeTo(outputOutOfRange)
				).run { emitTransformedInstruction() }
			},
			range = i64)
	}

	override fun propagateManifestRestrictions(
		arguments: List<L2SemanticValue>,
		manifest: L2ValueManifest,
		restriction: TypeRestriction)
	{
		val regular = primitiveInvocation(this, arguments)
		val commuted = primitiveInvocation(this, arguments.reversed())
		manifest.mergeSemanticValueEquivalentsIfPresent(commuted, regular)
	}

	override val semanticInfixOperatorString: String? get() = "Add"
}
