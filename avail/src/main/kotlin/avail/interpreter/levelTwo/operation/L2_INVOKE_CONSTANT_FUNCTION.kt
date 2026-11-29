/*
 * L2_INVOKE_CONSTANT_FUNCTION.kt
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
package avail.interpreter.levelTwo.operation

import avail.descriptor.representation.A_RawFunction.Companion.addReoptimizationPressure
import avail.descriptor.representation.A_RawFunction.Companion.declarationNames
import avail.descriptor.representation.A_RawFunction.Companion.methodName
import avail.descriptor.representation.A_RawFunction.Companion.numArgs
import avail.descriptor.representation.A_String.Companion.asNativeString
import avail.descriptor.representation.A_Type.Companion.returnType
import avail.interpreter.execution.Interpreter
import avail.interpreter.levelTwo.HiddenVariable.CURRENT_FUNCTION
import avail.interpreter.levelTwo.HiddenVariable.LATEST_RETURN_VALUE
import avail.interpreter.levelTwo.L2NamedOperandType.Purpose.OFF_RAMP
import avail.interpreter.levelTwo.L2NamedOperandType.Purpose.SUCCESS
import avail.interpreter.levelTwo.L2OperandType
import avail.interpreter.levelTwo.On
import avail.interpreter.levelTwo.WritesHiddenVariable
import avail.interpreter.levelTwo.operand.L2ArbitraryConstantOperand
import avail.interpreter.levelTwo.operand.L2ConstantOperand
import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedVectorOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedVectorOperand
import avail.interpreter.primitive.Primitive
import avail.interpreter.primitive.Primitive.Fallibility.CallSiteCanFail
import avail.interpreter.primitive.Primitive.Flag.CanInline
import avail.interpreter.primitive.Primitive.Flag.CanSwitchContinuations
import avail.interpreter.primitive.Primitive.Flag.Invokes
import avail.interpreter.primitive.Primitive.Flag.Unknown
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.L2SplitCondition
import avail.optimizer.OptimizationLevel.Companion.pendingEmbeddingPressure
import avail.optimizer.PostPhiData
import avail.optimizer.StackReifier
import avail.optimizer.jvm.CheckedMethod
import avail.optimizer.jvm.CheckedMethod.Companion.staticMethod
import avail.optimizer.jvm.JVMTranslator
import avail.optimizer.jvm.ReferencedInGeneratedCode
import avail.optimizer.reoptimizer.L2Inliner
import avail.utility.Strings.increaseIndentation

/**
 * The given (constant) function is invoked.  The function may be a primitive,
 * and the primitive may succeed, fail, or replace the current continuation
 * (after reifying the stack).  It may also trigger reification of this frame by
 * Java-returning a [StackReifier] instead of null.
 *
 * The return value can be picked up from
 * [latestResult][Interpreter.getLatestResult] in a subsequent
 * [L2_GET_LATEST_RETURN_VALUE] instruction. Note that the value that was
 * returned has not been dynamically type-checked yet, so if its validity can't
 * be proven statically by the VM, the calling function should check the type
 * against its expectation (prior to the value getting captured in any
 * continuation).
 *
 * @author Mark van Gulik &lt;mark@availlang.org&gt;
 * @author Todd L Smith &lt;todd@availlang.org&gt;
 *
 * @property constantFunction
 *   The function to invoke.
 * @property arguments
 *   The arguments to pass to it.
 * @property mayGenerateInPlace
 *   Whether the function's [Primitive], if it has one, may generate code in
 *   place of this call when the graph is regenerated (see
 *   [L2_INVOKE.mayGenerateInPlace]).
 * @property result
 *   Where to write the value it returns.
 * @property returningFunction
 *   Either empty, or a single write of the function that returned the
 *   [result], which is where a failed check of the result's type puts the
 *   blame.  It is written only when the result must be checked (see
 *   [L2_INVOKE.returningFunction]).  When this invocation is replaced by code
 *   that produces the result in place, the invoked function is the one that
 *   produced it.
 * @property ifReturn
 *   Where to continue after a normal return.
 * @property ifReification
 *   Where to continue if the stack is reified during the call.
 */
@WritesHiddenVariable(
	CURRENT_FUNCTION::class,
	LATEST_RETURN_VALUE::class)
class L2_INVOKE_CONSTANT_FUNCTION(
	var constantFunction: L2ConstantOperand,
	var arguments: L2ReadBoxedVectorOperand,
	var mayGenerateInPlace: L2ArbitraryConstantOperand<Boolean>,
	@On(SUCCESS) var result: L2WriteBoxedOperand,
	@On(SUCCESS) var returningFunction: L2WriteBoxedVectorOperand,
	@On(SUCCESS) var ifReturn: L2PcOperand,
	@On(OFF_RAMP) var ifReification: L2PcOperand
): L2ControlFlowInstruction()
{
	override val hasSideEffect get() = true

	/**
	 * If the call is cold (see [L2_INVOKE.isColdCallOf]), treat the block as
	 * cold, and don't bother splitting paths that lead only to it and other
	 * cold blocks.
	 */
	override val isCold: Boolean
		get() = L2_INVOKE.isColdCallOf(constantFunction.constant)

	/**
	 * If the call switches continuations instead of returning, as a restart
	 * does to continue a loop (see [L2_INVOKE.isContinuingCallOf]), treat the
	 * block as warm, although its return edge is unreachable.
	 */
	override val isWarm: Boolean
		get() = L2_INVOKE.isContinuingCallOf(constantFunction.constant)

	override fun StringBuilder.appendToWithWarnings(
		desiredOperandTypes: Set<L2OperandType>,
		ignoreMisconnections: Boolean,
		warningStyleChange: (Boolean)->Unit)
	{
		val function = constantFunction.constant
		val code = function.code()
		renderPreamble()
		append(' ')
		append(result.registerString())
		append(" ← /* ")
		append(function.code().methodName.asNativeString())
		append(" */\n")
		append(function)
		append("(")
		val argNames = code.declarationNames.take(code.numArgs())
		arguments.elements.zip(argNames).joinTo(this, ",") { (arg, name) ->
			val valueString = increaseIndentation(arg.registerString(), 2)
			"\n\t\t${name.asNativeString()} ← $valueString"
		}
		append(")")
		renderOperandsExcludingFields(
			desiredOperandTypes, ::constantFunction, ::arguments)
	}

	override fun PostPhiData.interestingConditions(): List<L2SplitCondition?>
	{
		val rawFunction = constantFunction.constant.code()
		val argumentTypes = arguments.elements.map { it.type }
		rawFunction.codePrimitive()?.run {
			when
			{
				!hasFlag(CanInline) -> { }
				hasFlag(CanSwitchContinuations) -> { }
				hasFlag(Invokes) -> { }
				hasFlag(Unknown) -> { }
				fallibilityForArgumentTypes(argumentTypes) == CallSiteCanFail ->
				{
					// The call site is *sometimes* fallible, so ask the
					// primitive to produce any interesting conditions that
					// might make it entirely infallible along some split
					// paths.
					return interestingSplitConditions(arguments.elements)
				}
			}
		}
		return emptyList()
	}

	/**
	 * If the function has a primitive, and [mayGenerateInPlace], let it
	 * generate code in place of this call, through a [RewrittenCallSite].
	 * This is asked again whenever the graph is regenerated, since the
	 * arguments' types may have narrowed enough to reveal a new opportunity.
	 * Otherwise keep the call, with its
	 * [result] narrowed to what this function guarantees for these arguments
	 * (see [L2_INVOKE.guaranteedResultType]).  The call may have been an
	 * [L2_INVOKE] of any of several functions, promising only what they all
	 * guarantee, until code splitting separated the paths that call each.
	 */
	override fun L2GeneratorInterface.emitTransformedInstruction()
	{
		val function = constantFunction.constant
		val rawFunction = function.code()
		val primitive = rawFunction.codePrimitive()
		if (primitive !== null && mayGenerateInPlace.constant)
		{
			val functionRead = boxedConstant(function)
			val callSite = RewrittenCallSite(
				this,
				functionRead,
				result,
				returningFunction,
				ifReturn,
				ifReification)
			if (tryToGeneratePrimitiveInPlace(
					functionRead,
					rawFunction,
					primitive,
					arguments.elements,
					callSite))
			{
				return
			}
		}
		val guaranteed = L2_INVOKE.guaranteedResultType(
			function, arguments.elements.map { it.type })
		val promised = result.restriction()
		if (guaranteed.isVacuousType || promised.containedByType(guaranteed))
		{
			+this@L2_INVOKE_CONSTANT_FUNCTION
			return
		}
		+L2_INVOKE_CONSTANT_FUNCTION(
			constantFunction,
			arguments,
			mayGenerateInPlace,
			boxedWrite(
				result.semanticValues(),
				promised.intersectionWithType(guaranteed)),
			returningFunction,
			ifReturn,
			ifReification)
	}

	/**
	 * A function with a [Primitive] is asked again to generate code in place
	 * of the call whenever the graph is regenerated, if [mayGenerateInPlace].
	 */
	override fun PostPhiData.rewritesWhenRegenerated(): Boolean =
		mayGenerateInPlace.constant
			&& constantFunction.constant.code().codePrimitive() !== null


	/**
	 * Translate the call.  If it is in warm code, and its function could not
	 * be embedded only because the function had not yet been optimized
	 * enough (see [L2Inliner.awaitsOptimization]), first add
	 * [pendingEmbeddingPressure] to the running code, since a later
	 * optimization of it may embed the function.
	 */
	override fun JVMTranslator.translateToJVM()
	{
		val rawFunction = constantFunction.constant.code()
		if (!basicBlock().isCold
			&& !rawFunction.equals(code)
			&& L2Inliner.awaitsOptimization(rawFunction))
		{
			loadInterpreter()
			// :: interpreter
			generateCall(addPendingEmbeddingPressureMethod)
			// ::
		}
		loadInterpreter()
		// :: interpreter
		loadInterpreter()
		// :: interpreter, interpreter
		load(Interpreter.chunkField)
		// :: interpreter, callingChunk
		loadInterpreter()
		// :: interpreter, callingChunk, interpreter
		load(Interpreter.interpreterFunctionField)
		// :: interpreter, callingChunk, callingFn
		loadInterpreter()
		// :: [interpreter, callingChunk, callingFn, interpreter
		loadLiteralObject(constantFunction.constant)
		// :: [interpreter, callingChunk, callingFn, interpreter, calledFn
		L2_INVOKE.run {
			generatePushArgumentsAndInvoke(
				arguments.elements,
				result,
				returningFunction,
				ifReturn,
				ifReification)
		}
	}

	companion object
	{
		/**
		 * Add [pendingEmbeddingPressure] to the code of the running chunk,
		 * which is about to call a function that it could not embed only
		 * because the function had not yet been optimized enough.  This is
		 * invoked by the code generated for such a call.
		 *
		 * @param interpreter
		 *   The [Interpreter] running the chunk.
		 */
		@ReferencedInGeneratedCode
		@JvmStatic
		fun addPendingEmbeddingPressure(interpreter: Interpreter)
		{
			interpreter.chunk!!.code!!
				.addReoptimizationPressure(pendingEmbeddingPressure)
		}

		/** The [CheckedMethod] for [addPendingEmbeddingPressure]. */
		private val addPendingEmbeddingPressureMethod = staticMethod(
			::addPendingEmbeddingPressure,
			Interpreter::class.java)
	}
}
