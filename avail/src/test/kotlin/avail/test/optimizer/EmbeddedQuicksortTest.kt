/*
 * EmbeddedQuicksortTest.kt
 * Copyright © 1993-2026, The Avail Foundation, LLC.
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * * Redistributions of source code must retain the above copyright notice,
 *   this list of conditions and the following disclaimer.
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

import avail.AvailRuntime
import avail.descriptor.atoms.AtomDescriptor.Companion.trueObject
import avail.descriptor.fiber.FiberDescriptor
import avail.descriptor.fiber.FiberDescriptor.Companion.createFiber
import avail.descriptor.functions.FunctionDescriptor.Companion.createFunction
import avail.descriptor.functions.PrimitiveCompiledCodeDescriptor.Companion.newPrimitiveRawFunction
import avail.descriptor.numbers.IntegerDescriptor.Companion.fromInt
import avail.descriptor.representation.A_Atom.Companion.bundleOrNil
import avail.descriptor.representation.A_BasicObject
import avail.descriptor.representation.A_Bundle
import avail.descriptor.representation.A_Bundle.Companion.bundleMethod
import avail.descriptor.representation.A_Fiber.Companion.setSuccessAndFailure
import avail.descriptor.representation.A_Function
import avail.descriptor.representation.A_Method.Companion.definitionsTuple
import avail.descriptor.representation.A_Method.Companion.lookupByTypesFromTuple
import avail.descriptor.representation.A_Module.Companion.trueNamesForStringName
import avail.descriptor.representation.A_Number.Companion.extractInt
import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.A_RawFunction.Companion.literalAt
import avail.descriptor.representation.A_RawFunction.Companion.methodName
import avail.descriptor.representation.A_RawFunction.Companion.numLiterals
import avail.descriptor.representation.A_RawFunction.Companion.startingChunk
import avail.descriptor.representation.A_Sendable.Companion.bodyBlock
import avail.descriptor.representation.A_Sendable.Companion.bodySignature
import avail.descriptor.representation.A_Type.Companion.argsTupleType
import avail.descriptor.representation.A_Type.Companion.lowerBound
import avail.descriptor.representation.A_Type.Companion.sizeRange
import avail.descriptor.representation.A_Type.Companion.tupleOfTypesFromTo
import avail.descriptor.representation.A_Type.Companion.typeAtIndex
import avail.descriptor.representation.A_Type.Companion.upperBound
import avail.descriptor.representation.AvailObject
import avail.descriptor.representation.NilDescriptor.Companion.nil
import avail.descriptor.sets.SetDescriptor.Companion.setFromCollection
import avail.descriptor.tuples.StringDescriptor.Companion.stringFrom
import avail.descriptor.tuples.TupleDescriptor.Companion.emptyTuple
import avail.descriptor.tuples.TupleDescriptor.Companion.tupleFromIntegerList
import avail.descriptor.types.AbstractEnumerationTypeDescriptor.Companion.enumerationWith
import avail.descriptor.types.CompiledCodeTypeDescriptor.Companion.mostGeneralCompiledCodeType
import avail.descriptor.types.EnumerationTypeDescriptor.Companion.booleanType
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.naturalNumbers
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.singleInt
import avail.descriptor.types.PrimitiveTypeDescriptor.Types
import avail.descriptor.types.PrimitiveTypeDescriptor.Types.TOP
import avail.descriptor.types.TupleTypeDescriptor.Companion.tupleTypeForSizesTypesDefaultType
import avail.descriptor.types.TupleTypeDescriptor.Companion.zeroOrMoreOf
import avail.descriptor.types.VariableTypeDescriptor.Companion.variableTypeFor
import avail.exceptions.MethodDefinitionException
import avail.interpreter.levelOne.L1InstructionWriter
import avail.interpreter.levelOne.L1Operation.L1_doCall
import avail.interpreter.levelOne.L1Operation.L1_doGetLocal
import avail.interpreter.levelOne.L1Operation.L1_doPushLiteral
import avail.interpreter.levelOne.L1Operation.L1_doSetLocal
import avail.interpreter.levelTwo.L2JVMChunk
import avail.interpreter.primitive.Primitive.Flag.CannotFail
import avail.interpreter.primitive.rawfunctions.P_PrivateForceOptimizationForTests
import avail.test.AvailRuntimeTestHelper
import java.util.concurrent.LinkedBlockingQueue
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

/**
 * Tests of embedding library code that itself embeds a callee more than once,
 * using the real `quicksort_` and `filter_by_` of the standard library.
 * `quicksort_` filters the same tuple twice, through two embeddings of
 * `filter_by_`, and a caller that passes it a constant tuple embeds
 * `quicksort_` in turn.  Each chunk is built by forcing its optimization, in
 * dependency order, so the outcome does not depend on when the runtime happens
 * to reoptimize anything.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class EmbeddedQuicksortTest
{
	/** The helper holding a runtime with the standard library loaded. */
	private lateinit var helper: AvailRuntimeTestHelper

	/** The loaded runtime. */
	private val runtime: AvailRuntime get() = helper.runtime

	/** Load the standard library once for all tests. */
	@BeforeAll
	fun loadLibrary()
	{
		L2JVMChunk.retainFinalGraphs = true
		helper = AvailRuntimeTestHelper(false)
		assertTrue(helper.loadModule(libraryModuleName))
	}

	/**
	 * Answer the names of the functions that the final graph of the given
	 * [A_RawFunction]'s optimized chunk embeds, once for each block that
	 * notes an embedding.
	 *
	 * @param rawFunction
	 *   The [A_RawFunction] whose chunk to examine.
	 * @return
	 *   The embedded functions' names.
	 */
	private fun embeddedNames(rawFunction: A_RawFunction): List<String>
	{
		val chunk = rawFunction.startingChunk as L2JVMChunk
		val graph = L2JVMChunk.finalGraphOf(chunk)!!
		return graph.basicBlockOrder.flatMap { block ->
			block.debugNote.lines()
				.filter { it.startsWith("INLINING: ") }
				.map { it.removePrefix("INLINING: ") }
		}
	}

	/** Tear down the runtime. */
	@AfterAll
	fun tearDown()
	{
		helper.tearDownRuntime()
	}

	/**
	 * Answer the bodies of the definitions of the method that the
	 * [tuplesModuleName] module knows by the given name.
	 *
	 * @param name
	 *   The method's name, as written in Avail.
	 * @return
	 *   The [A_RawFunction] of each definition's body.
	 */
	private fun bodiesOf(name: String): List<A_RawFunction>
	{
		val module = runtime.moduleAt(stringFrom(tuplesModuleName))
		val atom = module.trueNamesForStringName(stringFrom(name)).single()
		return atom.bundleOrNil.bundleMethod.definitionsTuple.map {
			it.bodyBlock().code()
		}
	}

	/**
	 * Answer the body of the definition of `quicksort_` that sorts a tuple of
	 * at least two numbers, the one that filters.
	 */
	private fun quicksortBody(): A_RawFunction
	{
		val module = runtime.moduleAt(stringFrom(tuplesModuleName))
		val atom = module.trueNamesForStringName(stringFrom("quicksort_"))
			.single()
		return atom.bundleOrNil.bundleMethod.definitionsTuple
			.single {
				it.bodySignature().argsTupleType.typeAtIndex(1)
					.sizeRange.lowerBound.extractInt == 2
			}
			.bodyBlock()
			.code()
	}

	/**
	 * Answer the [A_RawFunction]s of the blocks nested within the given one,
	 * at any depth, each after the blocks nested within it.
	 *
	 * @param rawFunction
	 *   The [A_RawFunction] whose literals to search.
	 * @return
	 *   The nested blocks' [A_RawFunction]s, innermost first.
	 */
	private fun nestedBlocks(rawFunction: A_RawFunction): List<A_RawFunction> =
		(1 .. rawFunction.numLiterals).flatMap {
			val literal = rawFunction.literalAt(it)
			val nested: A_RawFunction? = when
			{
				literal.isFunction -> literal.code()
				literal.isInstanceOf(mostGeneralCompiledCodeType()) -> literal
				else -> null
			}
			nested?.let { block -> nestedBlocks(block) + block } ?: emptyList()
		}

	/**
	 * Run the given function in a new fiber of the [runtime], and answer its
	 * result.
	 *
	 * @param function
	 *   The [A_Function] to run.
	 * @param arguments
	 *   Its arguments.
	 * @return
	 *   The function's result.
	 * @throws Throwable
	 *   If the fiber fails, or the runtime reports an internal failure.
	 */
	private fun run(
		function: A_Function,
		arguments: List<A_BasicObject> = emptyList()
	): AvailObject
	{
		val fiber = createFiber(
			TOP(),
			runtime,
			null,
			runtime.textInterface(),
			FiberDescriptor.commandPriority)
		{
			stringFrom("Running function for EmbeddedQuicksortTest")
		}
		val queue = LinkedBlockingQueue<AvailObject>()
		var error: Throwable? = null
		var internalError: Throwable? = null
		val previousOnFailure = runtime.testHarnessOnFailure
		runtime.testHarnessOnFailure = { throwable ->
			if (internalError === null)
			{
				internalError = throwable
				queue.put(nil)
			}
		}
		fiber.setSuccessAndFailure(
			onSuccess = queue::put,
			onFailure = {
				error = it
				queue.put(nil)
			})
		val result = try
		{
			runtime.runOutermostFunction(fiber, function, arguments, false)
			queue.take()
		}
		finally
		{
			runtime.testHarnessOnFailure = previousOnFailure
		}
		internalError?.let { internal ->
			error?.let(internal::addSuppressed)
			throw internal
		}
		error?.let { throw it }
		return result
	}

	/**
	 * Force the given [A_RawFunction] to be translated at the first level
	 * that embeds callees.  First expand the lookup tree of each method it
	 * calls for the argument types of each definition, as calls would have,
	 * so that the translation can tell which definition each call reaches.
	 *
	 * @param rawFunction
	 *   The [A_RawFunction] to optimize.
	 */
	private fun forceOptimization(rawFunction: A_RawFunction)
	{
		(1 .. rawFunction.numLiterals).forEach {
			val literal = rawFunction.literalAt(it)
			if (!literal.isInstanceOfKind(Types.MESSAGE_BUNDLE()))
			{
				return@forEach
			}
			val method = literal.bundleMethod
			method.definitionsTuple.forEach { definition ->
				val argumentsType = definition.bodySignature().argsTupleType
				try
				{
					method.lookupByTypesFromTuple(
						argumentsType.tupleOfTypesFromTo(
							1, argumentsType.sizeRange.upperBound.extractInt))
				}
				catch (e: MethodDefinitionException)
				{
					// The signature is ambiguous or matches nothing, but the
					// lookup still expanded the tree along its way.
				}
			}
		}
		val code = newPrimitiveRawFunction(
			P_PrivateForceOptimizationForTests, nil, 0)
		run(createFunction(code, emptyTuple), listOf(rawFunction))
	}

	/**
	 * Answer the [A_Bundle] of the method that the [tuplesModuleName] module
	 * knows by the given name.
	 *
	 * @param name
	 *   The method's name, as written in Avail.
	 * @return
	 *   The method's [A_Bundle].
	 */
	private fun bundleOf(name: String): A_Bundle =
		runtime.moduleAt(stringFrom(tuplesModuleName))
			.trueNamesForStringName(stringFrom(name))
			.single()
			.bundleOrNil

	/**
	 * Answer a function of no arguments that sorts the given constant tuple
	 * with `quicksort_`, as the Avail test "small quicksort" does:
	 *
	 * ```
	 * ref : <natural number…|>;
	 * ref := quicksort <4,6,1>;
	 * <1,4,6> = ref
	 * ```
	 *
	 * The call site expects what `quicksort_`'s semantic restriction answers
	 * for a constant tuple, a tuple of the same size drawn from its elements.
	 * The function answers whether the result is the sorted tuple.
	 *
	 * @param numbers
	 *   The numbers to sort.
	 * @return
	 *   The new [A_RawFunction].
	 */
	private fun quicksortCaller(numbers: List<Int>): A_RawFunction
	{
		val expected = tupleTypeForSizesTypesDefaultType(
			singleInt(numbers.size),
			emptyTuple,
			enumerationWith(setFromCollection(numbers.map(::fromInt))))
		val writer = L1InstructionWriter(nil, 0, nil)
		writer.returnType = booleanType
		writer.returnTypeIfPrimitiveFails = booleanType
		val ref = writer.createLocal(
			variableTypeFor(zeroOrMoreOf(naturalNumbers)))
		writer.write(
			0,
			L1_doPushLiteral,
			writer.addLiteral(tupleFromIntegerList(numbers)))
		writer.write(
			0,
			L1_doCall,
			writer.addLiteral(bundleOf("quicksort_")),
			writer.addLiteral(expected))
		writer.write(0, L1_doSetLocal, ref)
		writer.write(
			0,
			L1_doPushLiteral,
			writer.addLiteral(tupleFromIntegerList(numbers.sorted())))
		writer.write(0, L1_doGetLocal, ref)
		writer.write(
			0,
			L1_doCall,
			writer.addLiteral(bundleOf("_=_")),
			writer.addLiteral(booleanType))
		return writer.compiledCode().apply {
			methodName = stringFrom("quicksort caller")
		}
	}

	/**
	 * A caller that embeds `quicksort_`, which embeds `filter_by_` twice,
	 * keeps both embeddings and sorts a constant tuple correctly.
	 *
	 * The caller's second embedding pass embeds `quicksort_#1`, which makes
	 * the pivot constant, and then replays what a block of the earlier graph
	 * knew about the second `filter_by_` call's arguments.  That narrows the
	 * type `<any…|2>` of an element of the argument tuple by `<{4,1,6}ᵀ,
	 * {1,6}ᵀ, {1,6}ᵀ, {1}ᵀ…|0..4>`, a tuple type with more leading types than
	 * the other's maximum size.  If that intersection were taken to be ⊥, the
	 * block would be pruned as impossible, along with the path through the
	 * second `filter_by_`.
	 */
	@Test
	fun quicksortOfConstantTupleAfterEmbedding()
	{
		bodiesOf("filter_by_").forEach(::forceOptimization)
		val quicksort = quicksortBody()
		// Optimize quicksort_'s outer blocks, then quicksort_, while the
		// blocks nested within those have no chunks.  quicksort_ then embeds
		// quicksort_#1, which still calls quicksort_#1#2.  Optimize the
		// innermost blocks afterward, so only the caller's second embedding
		// pass embeds quicksort_#1#2.
		val blocks = nestedBlocks(quicksort)
			.filter { it.codePrimitive()?.hasFlag(CannotFail) != true }
		val outerBlocks = (1 .. quicksort.numLiterals)
			.map { quicksort.literalAt(it) }
			.filter { it.isFunction }
			.map { it.code() }
			.filter { it in blocks }
		outerBlocks.forEach(::forceOptimization)
		forceOptimization(quicksort)
		(blocks - outerBlocks.toSet()).forEach(::forceOptimization)
		val quicksortEmbeds = embeddedNames(quicksort)
		assertTrue(
			quicksortEmbeds.count { it == "filter_by_" } >= 2,
			"Expected quicksort_ to embed filter_by_ twice: $quicksortEmbeds")
		assertNotNull((quicksort.startingChunk as L2JVMChunk).inlinableGraph)
		val numbers = listOf(4, 6, 1)
		val caller = quicksortCaller(numbers)
		forceOptimization(caller)
		val callerEmbeds = embeddedNames(caller)
		assertTrue(
			"quicksort_" in callerEmbeds,
			"Expected the caller to embed quicksort_: $callerEmbeds")
		// Both filter_by_ calls survive into the caller.  Wrongly deciding
		// that the argument tuple of one of them is impossible removes the
		// path through that call.
		assertTrue(
			callerEmbeds.count { it == "filter_by_" } >= 2,
			"Expected the caller to embed filter_by_ twice: $callerEmbeds")
		val result = run(createFunction(caller, emptyTuple))
		assertEquals(trueObject, result)
	}

	companion object
	{
		/** The module whose loading provides `quicksort_`. */
		const val libraryModuleName = "/avail/Avail"

		/** The module that defines `quicksort_` and sees `filter_by_`. */
		const val tuplesModuleName = "/avail/Avail/Foundation/Tuples"
	}
}
