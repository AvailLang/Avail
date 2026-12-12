/*
 * CreateIntegerRangeTest.kt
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

import avail.descriptor.representation.A_Type
import avail.descriptor.types.EnumerationTypeDescriptor.Companion.booleanType
import avail.descriptor.types.EnumerationTypeDescriptor.Companion.falseType
import avail.descriptor.types.InstanceMetaDescriptor.Companion.instanceMeta
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.extendedIntegers
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.extendedIntegersMeta
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.inclusive
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.singleInt
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.wholeNumbers
import avail.interpreter.primitive.integers.P_CreateIntegerRange
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Tests of what [P_CreateIntegerRange] guarantees about the integer range
 * type it answers, from the types of its bounds and of their inclusivity
 * flags.  Every range it can build lies within the range from the least
 * possible lower bound to the greatest possible upper bound, so it answers
 * an instance of that range's metatype.
 */
class CreateIntegerRangeTest
{
	/**
	 * Answer the type that [P_CreateIntegerRange] guarantees for its result,
	 * given the types of its four arguments.
	 *
	 * @param argumentTypes
	 *   The types of the lower bound, its inclusivity, the upper bound, and
	 *   its inclusivity, in that order.
	 * @return
	 *   The guaranteed type of the result.
	 */
	private fun guaranteedType(vararg argumentTypes: A_Type): A_Type =
		P_CreateIntegerRange.guaranteedRestriction(null, argumentTypes.toList())
			.type

	/**
	 * A lower bound of exactly one and an upper bound in `[0..10]`, both
	 * possibly inclusive, build a range within `[1..10]`, so the answer is
	 * an instance of `[1..10]`'s metatype.  An optimizer that knows this
	 * need not test the range against a wider metatype a semantic
	 * restriction promises.
	 */
	@Test
	fun boundsNarrowTheMetatype()
	{
		assertEquals(
			instanceMeta(inclusive(1, 10)),
			guaranteedType(
				singleInt(1), booleanType, inclusive(0, 10), booleanType))
	}

	/**
	 * Bounds that are always exclusive exclude the least lower bound and the
	 * greatest upper bound, so a lower bound in `[1..5]` and an upper bound in
	 * `[3..8]`, both exclusive, build a range within `[2..7]`.
	 */
	@Test
	fun exclusiveBoundsNarrowFurther()
	{
		assertEquals(
			instanceMeta(inclusive(2, 7)),
			guaranteedType(
				inclusive(1, 5), falseType, inclusive(3, 8), falseType))
	}

	/**
	 * A range can include an infinity only when that infinity may be its
	 * bound and the bound may be inclusive.  Whole-number bounds never build
	 * a range that includes negative infinity, but unrestricted extended
	 * integers can build any integer range type.
	 */
	@Test
	fun infinitiesOnlyWhenPossibleBounds()
	{
		assertEquals(
			instanceMeta(wholeNumbers),
			guaranteedType(
				wholeNumbers, booleanType, wholeNumbers, falseType))
		assertEquals(
			extendedIntegersMeta,
			guaranteedType(
				extendedIntegers, booleanType, extendedIntegers, booleanType))
	}
}
