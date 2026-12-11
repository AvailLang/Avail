/*
 * StableTest.kt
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

import avail.descriptor.representation.A_Type.Companion.returnType
import avail.descriptor.types.PrimitiveTypeDescriptor.Types.CONTINUATION
import avail.descriptor.types.TupleTypeDescriptor.Companion.zeroOrOneOf
import avail.interpreter.primitive.Foldable
import avail.interpreter.primitive.Primitive
import avail.interpreter.primitive.Primitive.Flag.CanFold
import avail.interpreter.primitive.Stable
import avail.interpreter.primitive.continuations.P_ContinuationCaller
import avail.interpreter.primitive.continuations.P_LabelCaller
import avail.interpreter.primitive.functions.P_CreateStubFunction
import avail.interpreter.primitive.functions.P_DecompileFunction
import avail.interpreter.primitive.maps.P_MapBindings
import avail.interpreter.primitive.maps.P_MapValuesAsTuple
import avail.interpreter.primitive.modules.P_PrivateCreateModuleVariable
import avail.interpreter.primitive.numbers.P_Addition
import avail.interpreter.primitive.pojos.P_CreatePojoConstructorFunction
import avail.interpreter.primitive.pojos.P_CreatePojoInstanceMethodFunction
import avail.interpreter.primitive.pojos.P_CreatePojoStaticMethodFunction
import avail.interpreter.primitive.sets.P_SetToTuple
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Tests of [Stable], the [Foldable] primitives whose calls with equal
 * arguments always answer equal results, so that the optimizer may treat their
 * calls as values.  A primitive that answers a new object compared by identity
 * must not be stable, since folding it twice would produce two unequal
 * constants for the same call.
 */
class StableTest
{
	/**
	 * A stable primitive is also foldable, and so has the [CanFold] flag.
	 */
	@Test
	fun stablePrimitiveIsFoldable()
	{
		assertTrue((P_Addition as Any) is Stable)
		assertTrue((P_Addition as Any) is Foldable)
		assertTrue(P_Addition.hasFlag(CanFold))
	}

	/**
	 * A primitive that creates a new variable or a new raw function on each
	 * call may still be folded, but it is not stable.  Neither is one that
	 * answers the elements of a set or map in its arbitrary order, since equal
	 * sets or maps may enumerate their elements differently.
	 */
	@Test
	fun unstableResultsAreFoldableButNotStable()
	{
		listOf<Primitive>(
			P_PrivateCreateModuleVariable,
			P_CreatePojoConstructorFunction,
			P_CreatePojoInstanceMethodFunction,
			P_CreatePojoStaticMethodFunction,
			P_SetToTuple,
			P_MapValuesAsTuple,
			P_MapBindings
		).forEach { primitive ->
			assertTrue(
				(primitive as Any) is Foldable,
				"${primitive.name} should be foldable")
			assertFalse(
				(primitive as Any) is Stable,
				"${primitive.name} should not be stable")
		}
	}

	/**
	 * Decompiling a function answers a new phrase, and creating a stub answers
	 * a new raw function, and neither is folded.
	 */
	@Test
	fun newPhrasesAndStubsAreNotFoldable()
	{
		listOf<Primitive>(P_DecompileFunction, P_CreateStubFunction)
			.forEach { primitive ->
				assertFalse(
					(primitive as Any) is Foldable,
					"${primitive.name} should not be foldable")
				assertFalse(primitive.hasFlag(CanFold))
			}
	}

	/**
	 * The caller of a label or continuation is answered as a tuple of at
	 * most one continuation, which is equal from call to call, so both
	 * primitives are stable.
	 */
	@Test
	fun callersAreStableOptionalContinuations()
	{
		listOf<Primitive>(P_LabelCaller, P_ContinuationCaller)
			.forEach { primitive ->
				assertTrue(
					(primitive as Any) is Stable,
					"${primitive.name} should be stable")
				assertEquals(
					zeroOrOneOf(CONTINUATION()),
					primitive.blockTypeRestriction().returnType)
			}
	}
}
