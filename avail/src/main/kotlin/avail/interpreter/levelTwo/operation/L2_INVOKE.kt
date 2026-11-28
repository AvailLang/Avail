/*
 * L2_INVOKE.kt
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

import avail.descriptor.representation.A_Function
import avail.descriptor.representation.A_RawFunction.Companion.returnTypeIfPrimitiveFails
import avail.descriptor.representation.A_Type
import avail.descriptor.representation.A_Type.Companion.argsTupleType
import avail.descriptor.representation.A_Type.Companion.instances
import avail.descriptor.representation.A_Type.Companion.isSubtypeOf
import avail.descriptor.representation.A_Type.Companion.returnType
import avail.descriptor.representation.A_Type.Companion.typeAtIndex
import avail.descriptor.representation.A_Type.Companion.typeIntersection
import avail.descriptor.representation.A_Type.Companion.typeUnion
import avail.descriptor.representation.AvailObject
import avail.descriptor.sets.SetDescriptor.Companion.toSet
import avail.descriptor.types.FunctionTypeDescriptor.Companion.mostGeneralFunctionType
import avail.interpreter.execution.Interpreter
import avail.interpreter.levelTwo.HiddenVariable
import avail.interpreter.levelTwo.HiddenVariable.CURRENT_CONTINUATION
import avail.interpreter.levelTwo.HiddenVariable.CURRENT_FUNCTION
import avail.interpreter.levelTwo.HiddenVariable.GLOBAL_STATE
import avail.interpreter.levelTwo.HiddenVariable.LATEST_RETURN_VALUE
import avail.interpreter.levelTwo.HiddenVariable.STACK_REIFIER
import avail.interpreter.levelTwo.L2Chunk
import avail.interpreter.levelTwo.L2NamedOperandType.Purpose.OFF_RAMP
import avail.interpreter.levelTwo.L2NamedOperandType.Purpose.SUCCESS
import avail.interpreter.levelTwo.L2OperandType
import avail.interpreter.levelTwo.On
import avail.interpreter.levelTwo.ReadsHiddenVariable
import avail.interpreter.levelTwo.WritesHiddenVariable
import avail.interpreter.levelTwo.operand.L2ArbitraryConstantOperand
import avail.interpreter.levelTwo.operand.L2ConstantOperand
import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedVectorOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedVectorOperand
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType
import avail.interpreter.primitive.Primitive
import avail.interpreter.primitive.Primitive.Flag
import avail.interpreter.primitive.Primitive.Fallibility.CallSiteCannotFail
import avail.interpreter.primitive.Primitive.Fallibility.CallSiteMustFail
import avail.interpreter.primitive.functions.P_CloseFunction
import avail.optimizer.ExecutableChunk
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.L2SplitCondition
import avail.optimizer.L2SplitCondition.Companion.knownExactlyConditions
import avail.optimizer.L2SplitCondition.Companion.knownRawFunctionConditions
import avail.optimizer.PostPhiData
import avail.optimizer.StackReifier
import avail.optimizer.jvm.JVMTranslator
import org.objectweb.asm.Label
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Opcodes.DUP
import org.objectweb.asm.Type

/**
 * The given function is invoked.  The function may be a primitive, and the
 * primitive may succeed, fail, or replace the current continuation (after
 * reifying the stack).  It may also trigger reification of this frame by
 * Java-returning a [StackReifier] instead of null.
 *
 * The return value can be picked up from [Interpreter.getLatestResult] in a
 * subsequent [L2_GET_LATEST_RETURN_VALUE] instruction. Note that the value that
 * was returned has not been dynamically type-checked yet, so if its validity
 * can't be proven statically by the VM, the calling function should check the
 * type against its expectation (prior to the value getting captured in any
 * continuation).
 *
 * Note that the invoked function might read or write any of the state variables
 * covered by [HiddenVariable], so this instruction has the same broad flags to
 * prevent other instructions from being reordered around an invocation, unless
 * they're completely free of these constraints.
 *
 * @author Mark van Gulik &lt;mark@availlang.org&gt;
 * @author Todd L Smith &lt;todd@availlang.org&gt;
 *
 * @property calledFunction
 *   The function to invoke.
 * @property arguments
 *   The arguments to pass to it.
 * @property mayGenerateInPlace
 *   Whether the function's [Primitive], if it has one, may generate code in
 *   place of this call when the graph is regenerated.  It is `false` for the
 *   call that a primitive generating in place falls back to, since the
 *   primitive already declined there, and asking it again at each
 *   regeneration would nest another copy of its code each time.
 * @property result
 *   Where to write the value it returns.
 * @property returningFunction
 *   Either empty, or a single write of the function that returned the
 *   [result], which is where a failed check of the result's type puts the
 *   blame.  It is written only when the result must be checked.  The invoked
 *   function need not be the one that returns, since a function can replace
 *   its own continuation, so it is read from the interpreter after the return.
 * @property ifReturn
 *   Where to continue after a normal return.
 * @property ifReification
 *   Where to continue if the stack is reified during the call.
 */
@WritesHiddenVariable(
	CURRENT_CONTINUATION::class,
	CURRENT_FUNCTION::class,
	LATEST_RETURN_VALUE::class,
	STACK_REIFIER::class,
	GLOBAL_STATE::class)
@ReadsHiddenVariable(
	CURRENT_CONTINUATION::class,
	CURRENT_FUNCTION::class,
	LATEST_RETURN_VALUE::class,
	STACK_REIFIER::class,
	GLOBAL_STATE::class)
class L2_INVOKE(
	var calledFunction: L2ReadBoxedOperand,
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
	 * If every function that may be called makes a cold call (see
	 * [isColdCallOf]), treat the block as cold, and don't bother splitting
	 * paths that lead only to it and other cold blocks.  If the functions are
	 * not known, the call is cold if the function type is bottom-valued.
	 */
	override val isCold: Boolean
		get()
		{
			val functionType = basicBlock().postPhiData!!.run {
				calledFunction.restriction.type
			}
			assert(functionType.isSubtypeOf(mostGeneralFunctionType))
			return when
			{
				functionType.isEnumeration ->
					toSet(functionType.instances).all { function: A_Function ->
						isColdCallOf(function)
					}
				else -> functionType.returnType.isBottom
			}
		}

	/**
	 * If some function that may be called switches continuations instead of
	 * returning, as a restart does to continue a loop (see
	 * [isContinuingCallOf]), treat the block as warm, although its return
	 * edge is unreachable.
	 */
	override val isWarm: Boolean
		get()
		{
			val functionType = basicBlock().postPhiData!!.run {
				calledFunction.restriction.type
			}
			return functionType.isEnumeration
				&& toSet(functionType.instances).any { function: A_Function ->
					isContinuingCallOf(function)
				}
		}

	/**
	 * Wish to know the called function exactly, which would turn this into an
	 * [L2_INVOKE_CONSTANT_FUNCTION], or at least to know its raw function,
	 * which says what code this call will run.  A wish for the raw function
	 * that survives to the top of the graph says that something passed in
	 * would specialize this call.
	 */
	override fun PostPhiData.interestingConditions() = buildList {
		val register = calledFunction.register()
		addAll(knownExactlyConditions(listOf(register)))
		addAll(knownRawFunctionConditions(register))
	}

	/**
	 * Along the [ifReturn] edge, claim a wish that the [result] meets a
	 * restriction if some function that may be called guarantees a result
	 * that meets it.  The wish then survives up to wherever the called
	 * function becomes known, and splits the paths between there and here,
	 * along which this invoke becomes an [L2_INVOKE_CONSTANT_FUNCTION]
	 * guaranteeing that narrower result.  The functions that may be called
	 * are known only if the [calledFunction]'s type is an enumeration, as it
	 * is after a method lookup.
	 */
	override fun conditionsSatisfiableByExpansion(
		edge: L2PcOperand,
		conditions: Set<L2SplitCondition>
	): Set<L2SplitCondition> = basicBlock().postPhiData!!.run {
		if (edge !== ifReturn) return emptySet()
		val functionType = calledFunction.type
		if (!functionType.isEnumeration) return emptySet()
		val argumentTypes = arguments.elements.map { it.type }
		val resultRestrictions = toSet(functionType.instances).map {
			function: A_Function ->
			restrictionForType(guaranteedResultType(function, argumentTypes))
		}
		val resultValues = result.semanticValues()
		conditions.filterTo(mutableSetOf()) { condition ->
			val required = condition.restrictionRequiredOf(resultValues)
			required !== null
				&& resultRestrictions.any { it.isStrongerThan(required) }
		}
	}

	/**
	 * This is rewritten whenever its function is known exactly, or is known
	 * to run code with a [Primitive] (see [emitTransformedInstruction]).
	 */
	override fun PostPhiData.rewritesWhenRegenerated(): Boolean =
		calledFunction.constantOrNull !== null
			|| (mayGenerateInPlace.constant
				&& P_CloseFunction.rawFunctionIn(
					ifReturn.manifest(), calledFunction.semanticValue()
				)?.codePrimitive() !== null)

	/**
	 * If the function is known exactly, rewrite this as an
	 * [L2_INVOKE_CONSTANT_FUNCTION], which does its own further rewriting.
	 * Otherwise, if the function is known to run code with a [Primitive], as
	 * when it was closed in this chunk (see [P_CloseFunction.rawFunctionIn]),
	 * and [mayGenerateInPlace], let the primitive generate code in place of
	 * the call, through a [RewrittenCallSite].  Otherwise keep the call.
	 */
	override fun L2GeneratorInterface.emitTransformedInstruction()
	{
		calledFunction.constantOrNull?.let { constantFunction ->
			// Rewrite it as a constant function invocation, allowing that emit
			// operation to do its own further optimizations.
			L2_INVOKE_CONSTANT_FUNCTION(
				L2ConstantOperand(constantFunction),
				arguments,
				mayGenerateInPlace,
				result,
				returningFunction,
				ifReturn,
				ifReification
			).run {
				emitTransformedInstruction()
			}
			return
		}
		val rawFunction = determineRawFunction(calledFunction)
		val primitive = rawFunction?.codePrimitive()
		if (primitive !== null && mayGenerateInPlace.constant)
		{
			val callSite = RewrittenCallSite(
				this,
				calledFunction,
				result,
				returningFunction,
				ifReturn,
				ifReification)
			if (tryToGeneratePrimitiveInPlace(
					calledFunction,
					rawFunction,
					primitive,
					arguments.elements,
					callSite))
			{
				return
			}
		}
		+this@L2_INVOKE
	}

	override fun StringBuilder.appendToWithWarnings(
		desiredOperandTypes: Set<L2OperandType>,
		ignoreMisconnections: Boolean,
		warningStyleChange: (Boolean)->Unit)
	{
		renderPreamble()
		append(' ')
		append(result.registerString())
		append(" ← ")
		append(calledFunction.registerString())
		append("(")
		append(arguments.elements.joinToString(", "))
		append(")")
		renderOperandsExcludingFields(
			desiredOperandTypes,
			::result,
			::calledFunction,
			::arguments)
	}

	override fun JVMTranslator.translateToJVM()
	{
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
		// :: interpreter, callingChunk, callingFn, interpreter
		load(calledFunction)
		// :: interpreter, callingChunk, callingFn, interpreter, calledFn
		generatePushArgumentsAndInvoke(
			arguments.elements,
			result,
			returningFunction,
			ifReturn,
			ifReification)
	}

	companion object
	{
		/**
		 * Answer whether a call of the given function is one that code
		 * splitting should treat as cold.  A bottom-valued function never
		 * returns: it must raise an exception, loop forever, terminate the
		 * fiber, or exit or restart a continuation.  All of those are rare
		 * except the last, which a primitive that [can&#32;switch
		 * continuations][Flag.CanSwitchContinuations] and
		 * [can&#32;be&#32;inlined][Flag.CanInline] generates as a jump, such as
		 * the restart that makes a loop.  So the call is cold if the function
		 * is bottom-valued and is not such a primitive.
		 *
		 * @param function
		 *   The [A_Function] to be called.
		 * @return
		 *   Whether the call is cold.
		 */
		fun isColdCallOf(function: A_Function): Boolean
		{
			val rawFunction = function.code()
			if (!rawFunction.functionType().returnType.isBottom) return false
			val primitive = rawFunction.codePrimitive() ?: return true
			return !primitive.hasFlag(Flag.CanSwitchContinuations)
				|| !primitive.hasFlag(Flag.CanInline)
		}

		/**
		 * Answer whether a call of the given function never returns, but
		 * continues by switching continuations in a way that is not cold
		 * (see [isColdCallOf]), as the restart that makes a loop does.  Such
		 * a call is warm although its return edge is unreachable.
		 *
		 * @param function
		 *   The [A_Function] to be called.
		 * @return
		 *   Whether the call continues by switching continuations.
		 */
		fun isContinuingCallOf(function: A_Function): Boolean =
			function.code().functionType().returnType.isBottom
				&& !isColdCallOf(function)

		/**
		 * Answer the type of value that the VM guarantees an invocation of
		 * the given function answers, if it returns, when its arguments have
		 * the given types.  For a function with a [Primitive], this is what
		 * the primitive guarantees for those types, combined with what the
		 * function's fallback code answers, according to whether the
		 * primitive can fail for them.
		 *
		 * @param function
		 *   The [A_Function] to be invoked.
		 * @param argumentTypes
		 *   The types of the arguments it is to be invoked with.
		 * @return
		 *   The guaranteed type of the invocation's result.
		 */
		fun guaranteedResultType(
			function: A_Function,
			argumentTypes: List<A_Type>
		): A_Type
		{
			val rawFunction = function.code()
			val functionType = rawFunction.functionType()
			val primitive = rawFunction.codePrimitive()
				?: return functionType.returnType
			val signatureTupleType = functionType.argsTupleType
			val intersectedArgumentTypes =
				argumentTypes.mapIndexed { zeroIndex, type ->
					type.typeIntersection(
						signatureTupleType.typeAtIndex(zeroIndex + 1))
				}
			val failedType = rawFunction.returnTypeIfPrimitiveFails
			val successType by lazy {
				primitive.guaranteedRestriction(
					rawFunction, intersectedArgumentTypes
				).type
			}
			return when (
				primitive.fallibilityForArgumentTypes(intersectedArgumentTypes))
			{
				CallSiteCannotFail -> successType
				CallSiteMustFail -> failedType
				else -> successType.typeUnion(failedType)
			}
		}

		/**
		 * An array of [Interpreter.preinvokeMethod] variants, where the
		 * index in the array is the number of arguments.
		 */
		private val preinvokeMethods = arrayOf(
			Interpreter.preinvoke0Method,
			Interpreter.preinvoke1Method,
			Interpreter.preinvoke2Method,
			Interpreter.preinvoke3Method,
			Interpreter.preinvoke4Method,
			Interpreter.preinvoke5Method)

		/**
		 * Generate code to push the arguments and invoke.  This expects the
		 * stack to already contain the [Interpreter], the calling [L2Chunk],
		 * the calling [A_Function], another occurrence of the [Interpreter],
		 * and the function to call.
		 *
		 * @receiver
		 *   The translator on which to generate the invocation.
		 * @param argsRegsList
		 *   The [List] of [L2ReadBoxedOperand] arguments.
		 * @param result
		 *   Where to write the return result if the call returns without
		 *   reification.
		 * @param returningFunction
		 *   Either empty, or a single write of the function that returned, read
		 *   from the interpreter after a return without reification.
		 * @param onNormalReturn
		 *   Where to jump if the call completes.
		 * @param onReification
		 *   Where to jump if reification is requested during the call.
		 */
		fun JVMTranslator.generatePushArgumentsAndInvoke(
			argsRegsList: List<L2ReadBoxedOperand>,
			result: L2WriteBoxedOperand,
			returningFunction: L2WriteBoxedVectorOperand,
			onNormalReturn: L2PcOperand,
			onReification: L2PcOperand)
		{
			// Caller set up:
			// :: interpreter, callingChunk, callingFn, interpreter, fn
			val numArgs = argsRegsList.size
			if (numArgs < preinvokeMethods.size)
			{
				argsRegsList.forEach { load(it) }
				// :: interp, callingChunk, callingFn, interp, fn, [args...]
				generateCall(preinvokeMethods[numArgs])
			}
			else
			{
				objectArray(argsRegsList, AvailObject::class.java)
				// :: interp, callingChunk, callingFn,  interp, fn, argsArray
				generateCall(Interpreter.preinvokeMethod)
			}
			// :: interpreter, callingChunk, callingFn, executableChunk
			loadInterpreter()
			// :: interpreter, callingChunk, callingFn, executableChunk, interp
			intConstant(0)
			// :: interp, callingChunk, callingFn, executableChunk, interp, 0
			generateCall(ExecutableChunk.runChunkMethod)
			// :: interpreter, callingChunk, callingFn, valueOrNull
			generateCall(Interpreter.postinvokeMethod)
			// :: valueOrNull
			method.visitInsn(DUP)
			// :: valueOrNull, valueOrNull
			val isReification = Label()
			method.visitJumpInsn(Opcodes.IFNULL, isReification)
			// :: value
			store(result.register())
			// ::
			returningFunction.elements.forEach { write ->
				// :: returningFunction = interpreter.returningFunction;
				loadInterpreter()
				load(Interpreter.returningFunctionField)
				method.visitTypeInsn(
					Opcodes.CHECKCAST,
					Type.getInternalName(AvailObject::class.java))
				store(write.register())
			}
			jump(onNormalReturn)

			method.visitLabel(isReification)
			// :: [null]
			method.visitInsn(Opcodes.POP)
			// :: []
			generateReificationPreamble(onReification)
		}
	}
}
