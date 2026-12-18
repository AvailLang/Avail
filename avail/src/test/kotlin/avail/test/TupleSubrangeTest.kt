/*
 * TupleSubrangeTest.kt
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
import avail.descriptor.representation.A_Tuple.Companion.copyTupleFromToCanDestroy
import avail.descriptor.representation.A_Tuple.Companion.tupleAt
import avail.descriptor.representation.A_Tuple.Companion.tupleReverse
import avail.descriptor.representation.A_Tuple.Companion.tupleSize
import avail.descriptor.representation.FillerDescriptor
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.generateObjectTupleFrom
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tuple
import avail.descriptor.tuples.ReverseTupleDescriptor
import avail.descriptor.tuples.StringDescriptor.Companion.stringFrom
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Tests of copying part of a tuple, as by [copyTupleFromToCanDestroy].  A copy
 * that may destroy the original tuple must leave intact the elements it
 * copies, since the new tuple refers to them.
 */
class TupleSubrangeTest
{
	/**
	 * Copying part of a mutable object tuple, destroying the original, must
	 * not destroy the mutable elements that the copy holds.  This mimics how
	 * optimized code builds a file path from a directory and a fresh file
	 * name: the name is a mutable string from a concatenation, the pair of
	 * directory and name is a new mutable tuple, the name is extracted from
	 * the pair as a one-element subtuple, which may destroy the pair, and the
	 * directory's string is prepended.  Making the path immutable, as
	 * iterating over it does, must then find no destroyed element.
	 */
	@Test
	fun testDestructiveSubrangeKeepsCopiedMutableElements()
	{
		val name = stringFrom("0123-4567").concatenateWith(
			stringFrom(".txt"), true)
		val directory = stringFrom("/tmp/test")
		val pair = tuple(directory, name)
		assertTrue(name.descriptor.isMutable)
		assertTrue(pair.descriptor.isMutable)
		assertEquals(2, pair.tupleSize)

		val rest = pair.copyTupleFromToCanDestroy(2, 2, true)
		assertNotSame(FillerDescriptor.mutable, rest.tupleAt(1).descriptor)
		val path = tuple(stringFrom("/tmp/test")).concatenateWith(rest, true)
		path.makeImmutable()
		assertEquals(2, path.tupleSize)
		assertEquals(stringFrom("/tmp/test"), path.tupleAt(1))
		assertEquals(stringFrom("0123-4567.txt"), path.tupleAt(2))
	}

	/**
	 * Copying part of a mutable reverse tuple, destroying the original, must
	 * not destroy the mutable elements that the copy holds.  Those elements
	 * live in the reverse tuple's mutable origin tuple, which the destruction
	 * of the reverse tuple reaches.
	 */
	@Test
	fun testDestructiveReverseSubrangeKeepsCopiedMutableElements()
	{
		val origin = generateObjectTupleFrom(40) {
			stringFrom("element ").concatenateWith(stringFrom("$it"), true)
		}
		val reversed = origin.tupleReverse()
		assertTrue(origin.descriptor.isMutable)
		assertTrue(origin.tupleAt(40).descriptor.isMutable)
		assertTrue(reversed.descriptor is ReverseTupleDescriptor)
		assertTrue(reversed.descriptor.isMutable)

		val copy = reversed.copyTupleFromToCanDestroy(1, 2, true)
		assertEquals(2, copy.tupleSize)
		assertNotSame(FillerDescriptor.mutable, copy.tupleAt(1).descriptor)
		assertNotSame(FillerDescriptor.mutable, copy.tupleAt(2).descriptor)
		assertEquals(stringFrom("element 40"), copy.tupleAt(1))
		assertEquals(stringFrom("element 39"), copy.tupleAt(2))
	}
}
