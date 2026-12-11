/*
 * ParamTypeAtTest.kt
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

import avail.descriptor.numbers.InfinityDescriptor.Companion.positiveInfinity
import avail.descriptor.representation.A_Type.Companion.argsTupleType
import avail.descriptor.representation.A_Type.Companion.sizeRange
import avail.descriptor.representation.A_Type.Companion.upperBound
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tuple
import avail.descriptor.types.BottomTypeDescriptor.Companion.bottom
import avail.descriptor.types.FunctionTypeDescriptor.Companion.functionType
import avail.descriptor.types.InstanceMetaDescriptor.Companion.instanceMeta
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.inclusive
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.singleInt
import avail.descriptor.types.PrimitiveTypeDescriptor.Types.ANY
import avail.descriptor.types.PrimitiveTypeDescriptor.Types.TOP
import avail.interpreter.primitive.Primitive.Fallibility.CallSiteCanFail
import avail.interpreter.primitive.Primitive.Fallibility.CallSiteCannotFail
import avail.interpreter.primitive.functions.P_ParamTypeAt
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Tests of what [P_ParamTypeAt] claims about its own failure from the types
 * of its arguments.  Function types are contravariant in their parameters, so
 * an instance of a function type's metatype may accept more parameters than
 * the function type does.  In particular `⊥`, which is an instance of every
 * function metatype, accepts any number of them.  The primitive can therefore
 * never be sure to fail, and it can only be sure to succeed when the index
 * cannot exceed the function type's own count of parameters.
 */
class ParamTypeAtTest
{
	/** A function type with exactly two parameters. */
	private val twoParameters = functionType(tuple(ANY(), ANY()), TOP())

	/** The metatype whose instances are [twoParameters] and its subtypes. */
	private val twoParametersMeta = instanceMeta(twoParameters)

	/**
	 * `⊥` is an instance of a two-parameter function type's metatype, and
	 * accepts any number of parameters, so an index past two may succeed.
	 */
	@Test
	fun indexPastArityMightSucceed()
	{
		assertTrue(bottom.isInstanceOf(twoParametersMeta))
		assertEquals(positiveInfinity, bottom.argsTupleType.sizeRange.upperBound)
		assertEquals(
			CallSiteCanFail,
			P_ParamTypeAt.fallibilityForArgumentTypes(
				listOf(twoParametersMeta, singleInt(3))))
	}

	/**
	 * An index that may or may not exceed the function type's count of
	 * parameters may fail, as it does for an actual two-parameter function
	 * type and an index of three.
	 */
	@Test
	fun indexStraddlingArityMightFail()
	{
		assertEquals(
			CallSiteCanFail,
			P_ParamTypeAt.fallibilityForArgumentTypes(
				listOf(twoParametersMeta, inclusive(1, 3))))
	}

	/**
	 * An index that cannot exceed the function type's count of parameters
	 * cannot fail, since every instance of the metatype accepts at least that
	 * many.
	 */
	@Test
	fun indexWithinArityCannotFail()
	{
		assertEquals(
			CallSiteCannotFail,
			P_ParamTypeAt.fallibilityForArgumentTypes(
				listOf(twoParametersMeta, inclusive(1, 2))))
	}
}
