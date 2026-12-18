/*
 * P_FunctionOuter.kt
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

package avail.interpreter.primitive.functions

import avail.descriptor.functions.FunctionDescriptor
import avail.descriptor.numbers.IntegerDescriptor.Companion.fromInt
import avail.descriptor.representation.A_BasicObject
import avail.descriptor.representation.A_Number.Companion.extractInt
import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.A_RawFunction.Companion.declarationNames
import avail.descriptor.representation.A_RawFunction.Companion.numOuters
import avail.descriptor.representation.A_RawFunction.Companion.outerTypeAt
import avail.descriptor.representation.A_String.Companion.asNativeString
import avail.descriptor.representation.A_Tuple.Companion.tupleAt
import avail.descriptor.representation.A_Tuple.Companion.tupleSize
import avail.descriptor.representation.A_Type
import avail.descriptor.representation.AvailObject
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tuple
import avail.descriptor.types.FunctionTypeDescriptor.Companion.functionType
import avail.descriptor.types.FunctionTypeDescriptor.Companion.mostGeneralFunctionType
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.naturalNumbers
import avail.descriptor.types.PrimitiveTypeDescriptor.Types.TOP
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedVectorOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedOperand
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType
import avail.interpreter.levelTwo.operation.L2_RUN_INFALLIBLE_PRIMITIVE
import avail.interpreter.primitive.Primitive.Flag.CanInline
import avail.interpreter.primitive.Primitive.Flag.CannotFail
import avail.interpreter.primitive.Primitive.Flag.Private
import avail.interpreter.primitive.PrimitiveContext
import avail.interpreter.primitive.PrimitiveIsolated2
import avail.interpreter.primitive.Stable
import avail.interpreter.primitive.semanticInvocation
import avail.interpreter.primitive.tuples.P_CreateTuple
import avail.interpreter.primitive.tuples.P_TupleAt
import avail.optimizer.L2CallSite
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.jvm.JVMTranslator
import avail.optimizer.manifest.L2ValueManifest
import avail.optimizer.values.Frame
import avail.optimizer.values.L2SemanticFunction
import avail.optimizer.values.L2SemanticPrimitiveInvocation
import avail.optimizer.values.L2SemanticValue
import avail.optimizer.values.L2SemanticValue.Companion.constant

/**
 * **Primitive:** Answer the outer value at the given one-based index of the
 * given [function][FunctionDescriptor].  If the outer is a variable, the
 * variable itself is answered, not its value.  It cannot fail.
 *
 * This is how the optimizer represents reading a function's outer, both as
 * the [L2_RUN_INFALLIBLE_PRIMITIVE] that reads it and as the
 * [L2SemanticPrimitiveInvocation] that names it.  It is the counterpart of
 * [P_CloseFunction], as [P_TupleAt] is of [P_CreateTuple]: the outer at index
 * `i` of a function closed over `a₁, …, aₙ` is `aᵢ`, and the manifest knows
 * them to be the same value wherever it knows how the function was closed
 * (see [knownEqualValueIn]).  Because an outer is named by the function that
 * holds it, the outers of two functions are distinct even when they are
 * closings of one raw function, and an outer that a manifest knows can always
 * be produced again from its function.
 *
 * The function argument is an [L2SemanticFunction] wherever the function's
 * synonym holds one (see [outerOf]), since that names the [Frame] running
 * the function, whose raw function says what the outer is called and what
 * type it has.
 *
 * Like [P_CloseFunction], it is not available to Avail code; only the
 * optimizer produces it, with an index that is always within range.
 */
@Suppress("unused")
object P_FunctionOuter
	: PrimitiveIsolated2(Private, CannotFail, CanInline), Stable
{
	override fun attemptIsolated(
		context: PrimitiveContext,
		function: AvailObject,
		index: AvailObject
	): A_BasicObject = function.outerVarAt(index.extractInt)

	override fun privateBlockTypeRestriction(): A_Type =
		functionType(tuple(mostGeneralFunctionType, naturalNumbers), TOP())

	/**
	 * The outer is a part of the function, so it is immutable whenever the
	 * function is.
	 */
	override val resultImmutableWithArgument get() = 0

	/**
	 * Answer the [L2SemanticPrimitiveInvocation] that names the outer at the
	 * given index of the function held by the given [L2SemanticValue].  If
	 * the function's synonym in the given manifest holds an
	 * [L2SemanticFunction], that is used as the function argument, so that
	 * the outer can be described by its name and the [Frame] whose function
	 * holds it.  Otherwise the given value is used.  The choice does not
	 * affect which value is named, since invocations whose arguments are
	 * synonyms are themselves synonyms.
	 *
	 * @param manifest
	 *   The [L2ValueManifest] in which to look for an [L2SemanticFunction].
	 * @param function
	 *   The [L2SemanticValue] of the function.
	 * @param index
	 *   The one-based index of the outer.
	 * @return
	 *   The [L2SemanticPrimitiveInvocation] naming the outer.
	 */
	fun outerOf(
		manifest: L2ValueManifest,
		function: L2SemanticValue,
		index: Int
	): L2SemanticPrimitiveInvocation
	{
		val chosen = when (function)
		{
			is L2SemanticFunction -> function
			else -> manifest.semanticValueToSynonymOrNull(function)
				?.semanticValues()
				?.firstOrNull { it is L2SemanticFunction }
				?: function
		}
		return outerOf(chosen, index)
	}

	/**
	 * Answer the [L2SemanticPrimitiveInvocation] that names the outer at the
	 * given index of the function held by the given [L2SemanticValue].
	 *
	 * @param function
	 *   The [L2SemanticValue] of the function, ideally an
	 *   [L2SemanticFunction] (see [outerOf]).
	 * @param index
	 *   The one-based index of the outer.
	 * @return
	 *   The [L2SemanticPrimitiveInvocation] naming the outer.
	 */
	fun outerOf(
		function: L2SemanticValue,
		index: Int
	): L2SemanticPrimitiveInvocation =
		semanticInvocation(function, constant(fromInt(index)))

	/**
	 * Answer the name that the given raw function declares for the outer at
	 * the given index, or `null` if it declares no name for it.
	 *
	 * @param rawFunction
	 *   The [A_RawFunction] that declares the outer.
	 * @param index
	 *   The one-based index of the outer.
	 * @return
	 *   The outer's name, or `null`.
	 */
	fun outerName(rawFunction: A_RawFunction, index: Int): String?
	{
		val allNames = rawFunction.declarationNames
		val nameIndex = allNames.tupleSize - rawFunction.numOuters + index
		return when (nameIndex in 1 .. allNames.tupleSize)
		{
			true -> allNames.tupleAt(nameIndex).asNativeString()
			false -> null
		}
	}

	/**
	 * Answer the [Frame] and index of the outer named by the given arguments
	 * of an invocation of this primitive, if its function argument is an
	 * [L2SemanticFunction] and its index is a constant, otherwise `null`.
	 *
	 * @param arguments
	 *   The function and index arguments of the invocation.
	 * @return
	 *   The [Frame] whose function holds the outer, and the outer's index,
	 *   or `null`.
	 */
	private fun frameAndIndexOrNull(
		arguments: List<L2SemanticValue>
	): Pair<Frame, Int>?
	{
		val (function, indexValue) = arguments
		val index = indexValue.constant?.extractInt ?: return null
		return (function as? L2SemanticFunction)?.let { it.frame to index }
	}

	/**
	 * An outer of a function running in a known [Frame] has the type that the
	 * frame's raw function declares for it.
	 */
	override fun defaultRestrictionFor(
		arguments: List<L2SemanticValue>
	): TypeRestriction
	{
		val (frame, index) = frameAndIndexOrNull(arguments)
			?: return super.defaultRestrictionFor(arguments)
		return restrictionForType(frame.code.outerTypeAt(index))
	}

	override val canEqualKnownValue get() = true

	/**
	 * The outer of a function closed by [P_CloseFunction] is the value it
	 * captured (see [P_CloseFunction.capturedOuterIn]).
	 */
	override fun knownEqualValueIn(
		arguments: List<L2SemanticValue>,
		manifest: L2ValueManifest
	): L2SemanticValue?
	{
		val (function, indexValue) = arguments
		val index = indexValue.constant?.extractInt ?: return null
		return P_CloseFunction.capturedOuterIn(manifest, function, index)
	}

	/**
	 * If the function was closed here and the value it captured can be
	 * produced, that value is the outer, and the function may never have to
	 * be created at all.  This is what lets a callee embedded in a caller read
	 * its outers straight from the caller's values.  Otherwise read the outer
	 * from the function.
	 */
	override fun L2GeneratorInterface.tryToGenerateInPlace(
		arguments: List<L2ReadBoxedOperand>,
		argumentTypes: List<A_Type>,
		callSite: L2CallSite
	): Boolean
	{
		val captured = knownEqualValueIn(
			arguments.map(L2ReadBoxedOperand::semanticValue),
			currentManifest)
		if (captured === null || !currentManifest.isProducible(captured))
		{
			return false
		}
		callSite.useAnswer(readBoxed(captured))
		return true
	}

	/**
	 * Name the outer as the [Frame]'s raw function does, followed by the
	 * frame if it is an embedded one, as in `Outer#3(id) [§27(…)]`.  An outer
	 * of a function not known to be running in a frame is shown with that
	 * function.
	 */
	override fun printSemanticInvocation(
		invocation: L2SemanticPrimitiveInvocation
	): String
	{
		assert(invocation.primitive === this)
		val arguments = invocation.argumentSemanticValues
		val (function, indexValue) = arguments
		val index = indexValue.constant?.extractInt
			?: return super.printSemanticInvocation(invocation)
		val (frame, _) = frameAndIndexOrNull(arguments)
			?: return "Outer#$index of $function"
		return buildString {
			append("Outer#$index")
			outerName(frame.code, index)?.let { append("($it)") }
			if (frame.depth() > 1) append(" [$frame]")
		}
	}

	/**
	 * Show the outer's index and name, as in `FunctionOuter(f, 3=id)`, when the
	 * index read names its constant.
	 */
	override fun StringBuilder.describeL2Invocation(
		arguments: List<L2ReadBoxedOperand>)
	{
		append(this@P_FunctionOuter.name)
		append("(")
		val (function, indexRead) = arguments
		val index = indexRead.semanticValue().constant?.extractInt
		append(function)
		append(", ")
		append(index ?: indexRead)
		val frame = (function.semanticValue() as? L2SemanticFunction)?.frame
		if (frame !== null && index !== null)
		{
			outerName(frame.code, index)?.let { append("=$it") }
		}
		append(")")
	}

	/** Read the outer straight from the function. */
	override fun JVMTranslator.generateJvmCodeWithoutTracking(
		arguments: L2ReadBoxedVectorOperand,
		result: L2WriteBoxedOperand)
	{
		val (function, indexRead) = arguments.elements
		load(function)
		// :: function
		intConstant(indexRead.restriction.constantOrNull!!.extractInt)
		// :: function, index
		generateCall(FunctionDescriptor.outerVarAtMethod)
		// :: outer
		store(result.register())
	}
}
