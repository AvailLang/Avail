/*
 * TupleConcatenationTest.kt
 * Copyright © 1993-2026, The Avail Foundation, LLC.
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 *  * Redistributions of source code must retain the above copyright notice,
 *    this list of conditions and the following disclaimer.
 *
 *  * Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 *  * Neither the name of the copyright holder nor the names of the contributors
 *    may be used to endorse or promote products derived from this software
 *    without specific prior written permission.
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

import avail.descriptor.representation.A_Tuple.Companion.concatenateWith
import avail.descriptor.representation.A_Tuple.Companion.tupleAt
import avail.descriptor.tuples.ObjectTupleDescriptor
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tuple
import avail.descriptor.tuples.StringDescriptor.Companion.stringFrom
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Tests of concatenating tuples, as by [concatenateWith].  A concatenation
 * that must keep its inputs intact shares their elements with its result, so
 * those elements must no longer be mutable.
 */
class TupleConcatenationTest
{
	/**
	 * Concatenating small object tuples without permission to destroy them
	 * must make the elements the result shares with them immutable.
	 * Otherwise a destructive operation on an element of the result would
	 * also change the inputs.
	 */
	@Test
	fun testNondestructiveConcatenationSharesOnlyImmutableElements()
	{
		val first = stringFrom("first ")
			.concatenateWith(stringFrom("1"), true)
		val second = stringFrom("second ")
			.concatenateWith(stringFrom("2"), true)
		val left = tuple(first)
		val right = tuple(second)
		assertTrue(first.descriptor.isMutable)
		assertTrue(second.descriptor.isMutable)
		assertTrue(left.descriptor is ObjectTupleDescriptor)
		assertTrue(right.descriptor is ObjectTupleDescriptor)

		val result = left.concatenateWith(right, false)
		// Check mutability before comparing, since comparing equal objects
		// may make them immutable.
		assertFalse(result.tupleAt(1).descriptor.isMutable)
		assertFalse(result.tupleAt(2).descriptor.isMutable)
		assertEquals(
			tuple(stringFrom("first 1"), stringFrom("second 2")),
			result)
	}
}
