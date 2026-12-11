/*
 * ConcatenatedTupleTypeTest.kt
 * Copyright © 1993-2026, The Avail Foundation, LLC.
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

package avail.test

import avail.descriptor.numbers.IntegerDescriptor.Companion.fromInt
import avail.descriptor.numbers.IntegerDescriptor.Companion.fromLong
import avail.descriptor.representation.A_Type.Companion.isSubtypeOf
import avail.descriptor.representation.A_Type.Companion.typeAtIndex
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tuple
import avail.descriptor.tuples.TupleDescriptor.Companion.emptyTuple
import avail.descriptor.types.ConcatenatedTupleTypeDescriptor
import avail.descriptor.types.ConcatenatedTupleTypeDescriptor.Companion.concatenatingAnd
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.integerRangeType
import avail.descriptor.types.PrimitiveTypeDescriptor.Types.ANY
import avail.descriptor.types.PrimitiveTypeDescriptor.Types.CHARACTER
import avail.descriptor.types.TupleTypeDescriptor.Companion.tupleTypeForSizesTypesDefaultType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Tests of [ConcatenatedTupleTypeDescriptor], the lazy representation of the
 * type of the concatenation of tuples of two tuple types.
 */
class ConcatenatedTupleTypeTest
{
	/**
	 * A tuple type's size bounds can exceed the range of an `Int`, although a
	 * tuple's size cannot, since a bound may come from arithmetic on sizes,
	 * such as the guarantee of a primitive.  Concatenating such a type with
	 * another must not try to convert its bounds to `Int`s.  Here the first
	 * type's sizes reach just past 2³¹, as when a size near the `Int` limit
	 * has had a few elements prepended, and resolving the concatenation into
	 * a real tuple type answers the types of its elements.
	 */
	@Test
	fun concatenationWithSizeBoundBeyondIntRange()
	{
		val character = CHARACTER()
		val first = tupleTypeForSizesTypesDefaultType(
			integerRangeType(fromInt(7), true, fromLong(2147483684L), true),
			tuple(character, character, character),
			character)
		val second = tupleTypeForSizesTypesDefaultType(
			integerRangeType(fromInt(3), true, fromInt(38), true),
			emptyTuple,
			character)
		val concatenated = concatenatingAnd(first, second)
		assertEquals(character, concatenated.typeAtIndex(8))
		val anyTuples = tupleTypeForSizesTypesDefaultType(
			integerRangeType(fromInt(0), true, fromLong(1L shl 40), true),
			emptyTuple,
			ANY())
		assertTrue(concatenated.isSubtypeOf(anyTuples))
	}
}
