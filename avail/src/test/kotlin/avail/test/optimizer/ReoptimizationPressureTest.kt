/*
 * ReoptimizationPressureTest.kt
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
package avail.test.optimizer

import avail.descriptor.numbers.IntegerDescriptor.Companion.fromInt
import avail.descriptor.representation.A_Bundle.Companion.bundleMethod
import avail.descriptor.representation.A_Method.Companion.definitionsTuple
import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.A_RawFunction.Companion.addReoptimizationPressure
import avail.descriptor.representation.A_RawFunction.Companion.countdownToReoptimize
import avail.descriptor.representation.A_RawFunction.Companion.reoptimizationCountdown
import avail.descriptor.representation.A_RawFunction.Companion.startingChunk
import avail.descriptor.representation.A_Sendable.Companion.bodyBlock
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.integers
import avail.interpreter.levelOne.L1Operation.L1_doPushLocal
import avail.interpreter.levelTwo.L2JVMChunk
import avail.interpreter.levelTwo.operation.L2_INVOKE
import avail.interpreter.primitive.numbers.P_Addition
import avail.interpreter.primitive.rawfunctions.P_PrivateForceOptimizationForTests
import avail.optimizer.OptimizationLevel
import avail.optimizer.OptimizationLevel.Companion.countdownResetAfterEnoughPressure
import avail.optimizer.OptimizationLevel.Companion.pendingEmbeddingPressure
import avail.optimizer.OptimizationLevel.Companion.reoptimizationPressureThreshold
import avail.optimizer.OptimizationLevel.Companion.slowLookupPressure
import avail.optimizer.reoptimizer.L2Inliner
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInfo

/**
 * Tests of reoptimization pressure (see [addReoptimizationPressure]), which
 * slow lookups, and calls of callees not yet optimized enough to embed, add
 * to the code of the chunk running them, so that it is reoptimized soon
 * once enough has accumulated.
 */
class ReoptimizationPressureTest
{
	/** The [OptimizerTestHelper] that holds this test's runtime. */
	lateinit var helper: OptimizerTestHelper

	/**
	 * Create the runtime, with the primitives these tests call.
	 *
	 * @param testInfo
	 *   The JUnit description of the test about to run.
	 */
	@BeforeEach
	fun setUp(testInfo: TestInfo)
	{
		helper = OptimizerTestHelper(testInfo.displayName)
		helper.definePrimitives(
			"PrivateForceOptimizationForTests:_" to
				P_PrivateForceOptimizationForTests,
			"_+_" to P_Addition)
	}

	/** Shut down this test's runtime. */
	@AfterEach
	fun tearDown()
	{
		helper.runtime.destroy()
	}

	/**
	 * Answer the [A_RawFunction] of the sole definition of the named method.
	 *
	 * @param name
	 *   The method's name.
	 * @return
	 *   The body of its definition.
	 */
	private fun soleBodyOf(name: String): A_RawFunction =
		helper.lookup(name).bundleMethod.definitionsTuple.single()
			.bodyBlock().code()

	/**
	 * Define `inner_`, which adds one to its argument, and `outer_`, which
	 * calls it.
	 *
	 * @return
	 *   The bodies of `inner_` and `outer_`.
	 */
	private fun defineInnerAndOuter(): Pair<A_RawFunction, A_RawFunction>
	{
		helper.defineMethod("inner_", integers) {
			argumentTypes(integers)
			L1_doPushLocal(1)
			pushLiteral(fromInt(1))
			call("_+_", integers)
		}
		helper.defineMethod("outer_", integers) {
			argumentTypes(integers)
			L1_doPushLocal(1)
			call("inner_", integers)
		}
		return soleBodyOf("inner_") to soleBodyOf("outer_")
	}

	/**
	 * Only the addition of pressure that reaches
	 * [reoptimizationPressureThreshold] resets the countdown, to
	 * [countdownResetAfterEnoughPressure].  A slow lookup weighs ten times a
	 * call awaiting embedding, so a thousand slow lookups, or ten thousand
	 * such calls, or any mix of the same weight, reach it.
	 */
	@Test
	fun testCrossingThresholdResetsCountdownOnce()
	{
		val code = helper.rawFunction(integers) {
			pushLiteral(fromInt(1))
		}
		val countdown = 1_000_000L
		code.countdownToReoptimize(countdown)
		assertEquals(countdown, code.reoptimizationCountdown.get())
		assertEquals(10 * pendingEmbeddingPressure, slowLookupPressure)
		val lookups = reoptimizationPressureThreshold / slowLookupPressure - 1
		repeat(lookups.toInt()) {
			code.addReoptimizationPressure(slowLookupPressure)
		}
		repeat(9) {
			code.addReoptimizationPressure(pendingEmbeddingPressure)
		}
		assertEquals(
			countdown,
			code.reoptimizationCountdown.get(),
			"Expected no reset just short of the threshold")
		code.addReoptimizationPressure(pendingEmbeddingPressure)
		assertEquals(
			countdownResetAfterEnoughPressure,
			code.reoptimizationCountdown.get(),
			"Expected a reset when the threshold was reached")
		code.countdownToReoptimize(countdown)
		code.addReoptimizationPressure(slowLookupPressure)
		assertEquals(
			countdown,
			code.reoptimizationCountdown.get(),
			"Expected no further reset past the threshold")
	}

	/**
	 * A function awaits optimization, for embedding, until it has a valid
	 * chunk that kept its inlinable graph.  A function with a primitive never
	 * does, since it is never embedded.
	 */
	@Test
	fun testCalleeAwaitsOptimizationUntilOptimized()
	{
		val (inner, _) = defineInnerAndOuter()
		assertTrue(
			L2Inliner.awaitsOptimization(inner),
			"Expected the unoptimized callee to await optimization")
		helper.testOptimize(inner)
		assertTrue((inner.startingChunk as L2JVMChunk).inlinableGraph !== null)
		assertFalse(
			L2Inliner.awaitsOptimization(inner),
			"Expected the optimized callee to be ready to embed")
		val addition = soleBodyOf("_+_")
		assertTrue(addition.codePrimitive() !== null)
		assertFalse(
			L2Inliner.awaitsOptimization(addition),
			"Expected a primitive never to await optimization")
	}

	/**
	 * A chunk that calls a callee because the callee was not yet optimized
	 * when the chunk was built adds [pendingEmbeddingPressure] on each such
	 * call, so after ten thousand calls it is due for reoptimization soon,
	 * when a later optimization may embed the callee.  The test is skipped
	 * when the [OptimizationLevel] countdowns are too short for the countdown
	 * to outlast those calls on its own, as when they are lowered to drive
	 * more code through optimization.
	 */
	@Test
	fun testCallAwaitingOptimizationPressesForReoptimization()
	{
		val (inner, outer) = defineInnerAndOuter()
		helper.testOptimize(outer)
		assertTrue(
			L2Inliner.awaitsOptimization(inner),
			"Expected inner_ not to have been optimized")
		assertTrue(
			outer.finalL2Instructions
				.filterIsInstance<L2_INVOKE>()
				.any { call ->
					helper.knownFunctionOf(call)?.code()?.equals(inner) == true
				},
			"Expected outer_ to call inner_")
		val calls = reoptimizationPressureThreshold / pendingEmbeddingPressure
		val start = outer.reoptimizationCountdown.get()
		assumeTrue(
			start > calls + countdownResetAfterEnoughPressure,
			"The countdown runs out by itself at these optimization levels")
		repeat((calls - 1).toInt()) {
			helper.executeRawFunction(outer, listOf(fromInt(it)))
		}
		assertTrue(
			outer.reoptimizationCountdown.get()
				> countdownResetAfterEnoughPressure,
			"Expected no reset just short of the threshold")
		assertEquals(
			fromInt(43),
			helper.executeRawFunction(outer, listOf(fromInt(42))))
		assertTrue(
			outer.reoptimizationCountdown.get()
				<= countdownResetAfterEnoughPressure,
			"Expected the countdown to be reset once the threshold was reached")
	}
}
