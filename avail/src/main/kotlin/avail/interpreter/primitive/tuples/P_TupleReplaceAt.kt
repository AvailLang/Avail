/*
 * P_TupleReplaceAt.kt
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
package avail.interpreter.primitive.tuples

import avail.descriptor.numbers.IntegerDescriptor.Companion.fromInt
import avail.descriptor.representation.A_BasicObject
import avail.descriptor.representation.A_Number.Companion.extractInt
import avail.descriptor.representation.A_Number.Companion.greaterThan
import avail.descriptor.representation.A_Number.Companion.isInt
import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.A_Tuple.Companion.tupleAtPuttingCanDestroy
import avail.descriptor.representation.A_Tuple.Companion.tupleSize
import avail.descriptor.representation.A_Type
import avail.descriptor.representation.A_Type.Companion.defaultType
import avail.descriptor.representation.A_Type.Companion.lowerBound
import avail.descriptor.representation.A_Type.Companion.sizeRange
import avail.descriptor.representation.A_Type.Companion.typeAtIndex
import avail.descriptor.representation.A_Type.Companion.typeTuple
import avail.descriptor.representation.A_Type.Companion.typeUnion
import avail.descriptor.representation.A_Type.Companion.upperBound
import avail.descriptor.representation.AvailObject
import avail.descriptor.sets.SetDescriptor.Companion.set
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tuple
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tupleFromList
import avail.descriptor.tuples.TupleDescriptor
import avail.descriptor.types.AbstractEnumerationTypeDescriptor.Companion.enumerationWith
import avail.descriptor.types.FunctionTypeDescriptor.Companion.functionType
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.naturalNumbers
import avail.descriptor.types.PrimitiveTypeDescriptor.Types.ANY
import avail.descriptor.types.TupleTypeDescriptor.Companion.mostGeneralTupleType
import avail.descriptor.types.TupleTypeDescriptor.Companion.tupleTypeForSizesTypesDefaultType
import avail.exceptions.AvailErrorCode.E_SUBSCRIPT_OUT_OF_BOUNDS
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType
import avail.interpreter.primitive.Primitive.Flag.CanInline
import avail.interpreter.primitive.PrimitiveContext
import avail.interpreter.primitive.PrimitiveIsolated3
import avail.interpreter.primitive.Stable
import kotlin.math.max
import kotlin.math.min

/**
 * **Primitive:** Answer a [tuple][TupleDescriptor] like the given one, but with
 * an element changed as indicated.
 */
@Suppress("unused")
object P_TupleReplaceAt : PrimitiveIsolated3(CanInline), Stable
{
	override fun attemptIsolated(
		context: PrimitiveContext,
		tuple: AvailObject,
		indexObject: AvailObject,
		value: AvailObject
	): A_BasicObject?
	{
		if (!indexObject.isInt)
		{
			return context.fail(E_SUBSCRIPT_OUT_OF_BOUNDS)
		}
		val index = indexObject.extractInt
		return if (index > tuple.tupleSize)
		{
			context.fail(E_SUBSCRIPT_OUT_OF_BOUNDS)
		}
		else tuple.tupleAtPuttingCanDestroy(index, value, true)
	}

	/**
	 * A measure of complexity beyond which we don't bother computing a precise
	 * guarantee about the resulting type, since the cost of computing it might
	 * be higher than the potential savings.
	 */
	private val maximumComplexity = fromInt(1000)

	override fun privateBlockTypeRestriction(): A_Type =
		functionType(
			tuple(
				mostGeneralTupleType,
				naturalNumbers,
				ANY()),
			mostGeneralTupleType)

	/**
	 * Answer the type of the updated tuple, element by element.  Each
	 * position that the subscript cannot name keeps its original type.  When
	 * the subscript is a single value, its position *must* hold the new
	 * element; otherwise each position it may name holds either its old type
	 * or the new one.
	 *
	 * Positions are described individually up to the last that the subscript
	 * can name, or for an unbounded subscript up to the one before the first
	 * it can name, and at least through the original leading types, but
	 * never beyond the largest size of the tuple.  The positions beyond those
	 * take the default type, which admits the new element only when the
	 * subscript is unbounded.
	 *
	 * @param rawFunction
	 *   The [A_RawFunction] being invoked, if available.
	 * @param argumentTypes
	 *   The types of the tuple, the subscript, and the new element.
	 * @return
	 *   The restriction on the updated tuple.
	 */
	context(_: Protected)
	override fun restrictionGuaranteedByVM(
		rawFunction: A_RawFunction?,
		argumentTypes: List<A_Type>): TypeRestriction
	{
		val (originalTupleType, subscripts, newElementType) = argumentTypes
		val lowerBound = subscripts.lowerBound
		val upperBound = subscripts.upperBound
		val singleSubscript = lowerBound.equals(upperBound)
		if (lowerBound.greaterThan(maximumComplexity)
			|| (upperBound.isFinite
				&& upperBound.greaterThan(maximumComplexity)))
		{
			// Too expensive.  Fall back on the primitive's basic type.
			return super.restrictionGuaranteedByVM(rawFunction, argumentTypes)
		}
		val minSubscript = max(lowerBound.extractInt, 1)
		val maxSubscript = when
		{
			upperBound.isFinite -> upperBound.extractInt
			else -> Int.MAX_VALUE
		}
		val subscriptCount = when
		{
			upperBound.isFinite -> maxSubscript
			else -> minSubscript - 1
		}
		val count = max(originalTupleType.typeTuple.tupleSize, subscriptCount)
		val largestSize = originalTupleType.sizeRange.upperBound
		val describedCount = when
		{
			largestSize.isInt -> min(count, largestSize.extractInt)
			else -> count
		}
		val typeList = (1 .. describedCount).map { i ->
			val original = originalTupleType.typeAtIndex(i)
			when
			{
				i < minSubscript || i > maxSubscript -> original
				singleSubscript -> newElementType
				else -> original.typeUnion(newElementType)
			}
		}
		val newDefaultType = when
		{
			upperBound.isFinite -> originalTupleType.defaultType
			else -> originalTupleType.defaultType.typeUnion(newElementType)
		}
		return restrictionForType(
			tupleTypeForSizesTypesDefaultType(
				originalTupleType.sizeRange,
				tupleFromList(typeList),
				newDefaultType))
	}

	override fun privateFailureVariableType(): A_Type =
		enumerationWith(set(E_SUBSCRIPT_OUT_OF_BOUNDS))
}
