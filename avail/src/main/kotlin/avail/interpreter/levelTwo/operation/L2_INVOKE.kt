
/*
 * L2_INVOKE.kt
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
package avail.interpreter.levelTwo.operation

import avail.descriptor.representation.A_Function
import avail.descriptor.representation.A_RawFunction.Companion.addReoptimizationPressure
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
import avail.interpreter.levelTwo.Chunk
import avail.interpreter.levelTwo.HiddenVariable
import avail.interpreter.levelTwo.HiddenVariable.CURRENT_CONTINUATION
import avail.interpreter.levelTwo.HiddenVariable.CURRENT_FUNCTION
import avail.interpreter.levelTwo.HiddenVariable.GLOBAL_STATE
import avail.interpreter.levelTwo.HiddenVariable.STACK_REIFIER
import avail.interpreter.levelTwo.HideInSimpleVisualization
import avail.interpreter.levelTwo.L2NamedOperandType.Purpose.OFF_RAMP
import avail.interpreter.levelTwo.L2NamedOperandType.Purpose.SUCCESS
import avail.interpreter.levelTwo.L2OperandType
import avail.interpreter.levelTwo.On
import avail.interpreter.levelTwo.ReadsHiddenVariable
import avail.interpreter.levelTwo.WritesHiddenVariable
import avail.interpreter.levelTwo.operand.L2ArbitraryConstantOperand
import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.interpreter.levelTwo.operand.L2PcVectorOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedVectorOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedVectorOperand
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType
import avail.interpreter.levelTwo.operation.L2_UNREACHABLE_CODE.Companion.throwUnreachableCodeExceptionMethod
import avail.interpreter.levelTwo.operation.L2_UNREACHABLE_CODE.UnreachableCodeException
import avail.interpreter.levelTwo.register.L2Register
import avail.interpreter.primitive.Primitive
import avail.interpreter.primitive.Primitive.Fallibility.CallSiteCanFail
import avail.interpreter.primitive.Primitive.Fallibility.CallSiteCannotFail
import avail.interpreter.primitive.Primitive.Fallibility.CallSiteMustFail
import avail.interpreter.primitive.Primitive.Flag
import avail.interpreter.primitive.functions.P_CloseFunction
import avail.optimizer.L2Generator.Companion.edgeTo
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.L2SplitCondition
import avail.optimizer.L2SplitCondition.Companion.knownExactlyConditions
import avail.optimizer.L2SplitCondition.Companion.knownRawFunctionConditions
import avail.optimizer.OptimizationLevel.Companion.pendingEmbeddingPressure
import avail.optimizer.PostPhiData
import avail.optimizer.StackReifier
import avail.optimizer.jvm.CheckedMethod
import avail.optimizer.jvm.CheckedMethod.Companion.staticMethod
import avail.optimizer.jvm.JVMTranslator
import avail.optimizer.jvm.ReferencedInGeneratedCode
import avail.optimizer.manifest.L2ValueManifest
import avail.optimizer.reoptimizer.L2Inliner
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
 * A normal return writes the returned value into the [result].  If the call
 * reifies instead, the value is later returned into the continuation that
 * captures this frame, and the [L2_ENTER_L2_CHUNK] that resumes it writes the
 * value into a register of its own.  Note that the value that was returned
 * has not been dynamically type-checked yet, so if its validity can't be
 * proven statically by the VM, the calling function should check the type
 * against its expectation (prior to the value getting captured in any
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
 * The function may be known exactly, as a constant restriction on
 * [calledFunction] in the context where this is examined.  The call is then
 * treated as a call of that function: it is cold or warm according to that
 * function alone, its result is narrowed to what that function guarantees for
 * the arguments, and the function is loaded as a literal.  A late pass also
 * replaces a register restricted to a constant with one whose
 * [constant][L2Register.constant] is set, so no separate instruction is needed
 * for a call of a known function.
 *
 * @property calledFunction
 *   The function to invoke.
 * @property arguments
 *   The arguments to pass to it.
 * @property canExpand
 *   Whether the function's [Primitive], if it has one, may generate code in
 *   place of this call when the graph is regenerated.  It is `false` for the
 *   call that a primitive generating in place falls back to, since the
 *   primitive already declined there, and asking it again at each
 *   regeneration would nest another copy of its code each time.
 * @property result
 *   Either empty, if the call cannot return, or a single write of the value
 *   it returns.
 * @property returningFunction
 *   Either empty, or a single write of the function that returned the
 *   [result], which is where a failed check of the result's type puts the
 *   blame.  It is written only when the result must be checked.  The invoked
 *   function need not be the one that returns, since a function can replace
 *   its own continuation, so it is read from the interpreter after the return.
 * @property ifReturn
 *   Either empty, if the call cannot return, or the single edge along which
 *   to continue after a normal return.  A call that cannot return may still
 *   reify, but nothing can be returned into the continuation that captures
 *   its frame either, so the manifests of its edges are
 *   [doomed][L2ValueManifest.isDoomed].
 * @property ifReification
 *   Where to continue if the stack is reified during the call.
 */
@WritesHiddenVariable(
	CURRENT_CONTINUATION::class,
	CURRENT_FUNCTION::class,
	STACK_REIFIER::class,
	GLOBAL_STATE::class)
@ReadsHiddenVariable(
	CURRENT_CONTINUATION::class,
	CURRENT_FUNCTION::class,
	STACK_REIFIER::class,
	GLOBAL_STATE::class)
class L2_INVOKE(
	var calledFunction: L2ReadBoxedOperand,
	var arguments: L2ReadBoxedVectorOperand,
	@HideInSimpleVisualization
	var canExpand: L2ArbitraryConstantOperand<Boolean>,
	@On(SUCCESS) var result: L2WriteBoxedVectorOperand,
	@HideInSimpleVisualization
	@On(SUCCESS) var returningFunction: L2WriteBoxedVectorOperand,
	@On(SUCCESS) var ifReturn: L2PcVectorOperand,
	@On(OFF_RAMP) var ifReification: L2PcOperand
): L2ControlFlowInstruction()
{
	override val hasSideEffect get() = true

	/**
	 * A call embeds as it is, along with the reification of the callee's
	 * frame when the call reifies, which builds the chunk's one
	 * continuation, and the frames around it only when that continuation
	 * freezes.
	 */
	override val isEmbeddable get() = true

	/**
	 * Only [ifReturn] can be impossible here, since otherwise the call can't
	 * be made at all.  The call then can't return, so it becomes a call that
	 * can't, writing nothing, and keeping whether it [canExpand].
	 */
	override fun L2GeneratorInterface.emitWithoutImpossibleEdges(
		impossible: List<L2PcOperand>)
	{
		assert(ifReification !in impossible)
		+L2_INVOKE(
			calledFunction = calledFunction,
			arguments = arguments,
			canExpand = canExpand,
			result = L2WriteBoxedVectorOperand(emptyList()),
			returningFunction = L2WriteBoxedVectorOperand(emptyList()),
			ifReturn = L2PcVectorOperand(emptyList()),
			ifReification = ifReification)
	}

	/** Whether the call can return, which is when it has an [ifReturn]. */
	val canReturn: Boolean get() = ifReturn.edges.isNotEmpty()

	/** The write of the returned value, or `null` if it cannot return. */
	val resultOrNull: L2WriteBoxedOperand?
		get() = result.elements.singleOrNull()

	/** The edge for a normal return, or `null` if it cannot return. */
	val ifReturnOrNull: L2PcOperand? get() = ifReturn.edges.singleOrNull()

	/**
	 * Where the call cannot return, mark the manifest
	 * [doomed][L2ValueManifest.isDoomed] before the edges copy it, since no
	 * value can be returned into this frame along either of them.
	 */
	override fun instructionWasAdded(manifest: L2ValueManifest)
	{
		if (!canReturn) manifest.isDoomed = true
		super.instructionWasAdded(manifest)
	}

	/**
	 * Only the reification path decides whether the call can be made, since
	 * a contradiction along [ifReturn] may stem from the returned value.
	 */
	override val reachabilityDecidingEdges get() = listOf(ifReification)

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
	 * If the called function is known exactly, and its [Primitive] can fail
	 * for only some of the arguments it may receive here, ask the primitive
	 * for conditions that would make it infallible along some split paths.
	 *
	 * Otherwise, wish to know the called function exactly, or at least to know
	 * its raw function, which says what code this call will run.  A wish for
	 * the raw function that survives to the top of the graph says that
	 * something passed in would specialize this call.
	 */
	override fun PostPhiData.interestingConditions(
	): List<L2SplitCondition?> = buildList {
		val function: A_Function? = calledFunction.constantOrNull
		if (function === null)
		{
			val register = calledFunction.register()
			addAll(knownExactlyConditions(listOf(register)))
			addAll(knownRawFunctionConditions(register))
			return@buildList
		}
		val primitive = function.code().codePrimitive() ?: return@buildList
		if (primitive.hasFlag(Flag.CanInline)
			&& !primitive.hasFlag(Flag.CanSwitchContinuations)
			&& !primitive.hasFlag(Flag.Invokes)
			&& !primitive.hasFlag(Flag.Unknown)
			&& primitive.fallibilityForArgumentTypes(
					arguments.elements.map { it.type })
				== CallSiteCanFail)
		{
			addAll(
				primitive.run {
					interestingSplitConditions(arguments.elements)
				})
		}
	}

	/**
	 * Along the [ifReturn] edge, claim a wish that the [result] meets a
	 * restriction if some function that may be called guarantees a result
	 * that meets it.  The wish then survives up to wherever the called
	 * function becomes known, and splits the paths between there and here,
	 * along which this invoke calls a known function guaranteeing that
	 * narrower result.  The functions that may be called
	 * are known only if the [calledFunction]'s type is an enumeration, as it
	 * is after a method lookup.
	 */
	override fun conditionsSatisfiableByExpansion(
		edge: L2PcOperand,
		conditions: Set<L2SplitCondition>
	): Set<L2SplitCondition> = basicBlock().postPhiData!!.run {
		if (edge !== ifReturnOrNull) return emptySet()
		val functionType = calledFunction.type
		if (!functionType.isEnumeration) return emptySet()
		val argumentTypes = arguments.elements.map { it.type }
		val resultRestrictions = toSet(functionType.instances).map {
			function: A_Function ->
			restrictionForType(guaranteedResultType(function, argumentTypes))
		}
		val resultValues = resultOrNull!!.semanticValues()
		conditions.filterTo(mutableSetOf()) { condition ->
			val required = condition.restrictionRequiredOf(resultValues)
			required !== null
				&& resultRestrictions.any { it.isStrongerThan(required) }
		}
	}

	/**
	 * This is rewritten whenever its function is known to run code with a
	 * [Primitive], which may be folded or run directly even if it cannot
	 * [expand][canExpand], or is known exactly and guarantees a narrower
	 * result than the [result] promises, or none at all (see
	 * [emitTransformedInstruction]).
	 */
	override fun PostPhiData.rewritesWhenRegenerated(): Boolean
	{
		val function: A_Function? = calledFunction.constantOrNull
		val rawFunction = function?.code()
			?: P_CloseFunction.rawFunctionIn(
				ifReification.manifest(), calledFunction.semanticValue())
		if (rawFunction?.codePrimitive() !== null) return true
		function ?: return false
		val write = resultOrNull ?: return false
		val guaranteed = guaranteedResultType(
			function, arguments.elements.map { it.type })
		return guaranteed.isVacuousType
			|| !write.restriction().containedByType(guaranteed)
	}

	/**
	 * If the function is known to run code with a [Primitive], either because
	 * it is known exactly or because it was closed in this chunk (see
	 * [P_CloseFunction.rawFunctionIn]), try to generate code in place of the
	 * call, through a [RewrittenCallSite] (see
	 * [L2GeneratorInterface.tryToGeneratePrimitiveInPlace]).  The primitive
	 * generates its own code there only if [canExpand], but it may be folded
	 * or run directly either way.  This is tried again whenever the graph is
	 * regenerated, since the arguments' types may have narrowed enough to
	 * reveal a new opportunity.
	 *
	 * Otherwise keep the call.  If the function is known exactly, narrow the
	 * [result] to what it guarantees for these arguments (see
	 * [guaranteedResultType]).  The call may have been of any of several
	 * functions, promising only what they all guarantee, until code splitting
	 * separated the paths that call each.  If it guarantees no result at all,
	 * the call cannot return, and loses its [result] and [ifReturn].  A call
	 * that already cannot return may still have code generated in its place,
	 * such as a restart that becomes a jump, but any answer produced there is
	 * unreachable.
	 */
	override fun L2GeneratorInterface.emitTransformedInstruction()
	{
		val function: A_Function? = calledFunction.constantOrNull
		val rawFunction = function?.code()
			?: determineRawFunction(calledFunction)
		val primitive = rawFunction?.codePrimitive()
		if (primitive !== null)
		{
			val callSite = RewrittenCallSite(
				this,
				calledFunction,
				resultOrNull,
				returningFunction,
				ifReturnOrNull
			) { edgeTo(ifReification.targetBlock()) }
			if (tryToGeneratePrimitiveInPlace(
					calledFunction,
					rawFunction,
					primitive,
					arguments.elements,
					callSite,
					canExpand.constant))
			{
				return
			}
		}
		val write = resultOrNull
		if (function === null || write === null)
		{
			+this@L2_INVOKE
			return
		}
		val guaranteed = guaranteedResultType(
			function, arguments.elements.map { it.type })
		val promised = write.restriction()
		when
		{
			// The function cannot return here, so neither can the call.
			guaranteed.isVacuousType -> +L2_INVOKE(
				calledFunction,
				arguments,
				canExpand,
				L2WriteBoxedVectorOperand(emptyList()),
				L2WriteBoxedVectorOperand(emptyList()),
				L2PcVectorOperand(emptyList()),
				ifReification)
			promised.containedByType(guaranteed) -> +this@L2_INVOKE
			else -> +L2_INVOKE(
				calledFunction,
				arguments,
				canExpand,
				L2WriteBoxedVectorOperand(
					listOf(
						boxedWrite(
							write.semanticValues(),
							promised.intersectionWithType(guaranteed)))),
				returningFunction,
				ifReturn,
				ifReification)
		}
	}

	override fun simpleAppendTo(builder: StringBuilder): Unit = builder.run {
		builder.renderPreamble()
		append(' ')
		append(resultOrNull?.registerString() ?: "(cannot return)")
		append(" ← ")
		append(calledFunction.registerString())
		append("(")
		append(arguments.elements.joinToString(", "))
		append(")")
		if (!canExpand.constant) append(" (no expand)")
		returningFunction.elements.singleOrNull()?.let {
			append(" (returningFunction → $it)")
		}
	}

	override fun StringBuilder.appendToWithWarnings(
		desiredOperandTypes: Set<L2OperandType>,
		ignoreMisconnections: Boolean,
		warningStyleChange: (Boolean)->Unit)
	{
		renderPreamble()
		append(' ')
		append(resultOrNull?.registerString() ?: "(cannot return)")
		append(" ← ")
		append(calledFunction.registerString())
		append("(")
		append(arguments.elements.joinToString(", "))
		append(")")
		if (!canExpand.constant) append(" (no expand)")
		returningFunction.elements.singleOrNull()?.let {
			append(" (returningFunction → $it)")
		}
	}

	/**
	 * Translate the call.  If the function is known exactly, it is loaded as
	 * a literal.  If, in addition, the call is in warm code, and the function
	 * could not be embedded only because it had not yet been optimized enough
	 * (see [L2Inliner.awaitsOptimization]), first add
	 * [pendingEmbeddingPressure] to the running code, since a later
	 * optimization of it may embed the function.
	 */
	override fun JVMTranslator.translateToJVM()
	{
		val function: A_Function? = calledFunction.restriction.constantOrNull
		if (function !== null
			&& !basicBlock().isCold
			&& !function.code().equals(code)
			&& L2Inliner.awaitsOptimization(function.code()))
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
		// :: interpreter, callingChunk, callingFn, interpreter
		when (function)
		{
			null -> load(calledFunction)
			else -> loadLiteralObject(function)
		}
		// :: interpreter, callingChunk, callingFn, interpreter, calledFn
		generatePushArgumentsAndInvoke(
			arguments.elements,
			resultOrNull,
			returningFunction,
			ifReturnOrNull,
			ifReification)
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
			interpreter.chunk!!.code
				.addReoptimizationPressure(pendingEmbeddingPressure)
		}

		/** The [CheckedMethod] for [addPendingEmbeddingPressure]. */
		private val addPendingEmbeddingPressureMethod = staticMethod(
			::addPendingEmbeddingPressure,
			Interpreter::class.java)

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
		 * stack to already contain the [Interpreter], the calling [Chunk],
		 * the calling [A_Function], another occurrence of the [Interpreter],
		 * and the function to call.
		 *
		 * @receiver
		 *   The translator on which to generate the invocation.
		 * @param argsRegsList
		 *   The [List] of [L2ReadBoxedOperand] arguments.
		 * @param result
		 *   Where to write the return result if the call returns without
		 *   reification, or `null` if it cannot return.
		 * @param returningFunction
		 *   Either empty, or a single write of the function that returned, read
		 *   from the interpreter after a return without reification.
		 * @param onNormalReturn
		 *   Where to jump if the call completes, or `null` if it cannot
		 *   return, in which case a return throws an
		 *   [UnreachableCodeException].
		 * @param onReification
		 *   Where to jump if reification is requested during the call.
		 */
		fun JVMTranslator.generatePushArgumentsAndInvoke(
			argsRegsList: List<L2ReadBoxedOperand>,
			result: L2WriteBoxedOperand?,
			returningFunction: L2WriteBoxedVectorOperand,
			onNormalReturn: L2PcOperand?,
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
			// :: interpreter, callingChunk, callingFn, calleeChunk
			loadInterpreter()
			// :: interpreter, callingChunk, callingFn, calleeChunk, interp
			intConstant(0)
			// :: interp, callingChunk, callingFn, calleeChunk, interp, 0
			generateCall(Chunk.runChunkMethod)
			// :: interpreter, callingChunk, callingFn, valueOrNull
			generateCall(Interpreter.postinvokeMethod)
			// :: valueOrNull
			method.visitInsn(DUP)
			// :: valueOrNull, valueOrNull
			val isReification = Label()
			method.visitJumpInsn(Opcodes.IFNULL, isReification)
			// :: value
			if (result === null || onNormalReturn === null)
			{
				// The VM guarantees that the call cannot return.
				method.visitInsn(Opcodes.POP)
				// :: throw throwUnreachableCodeException();
				generateCall(throwUnreachableCodeExceptionMethod)
				method.visitInsn(Opcodes.ATHROW)
			}
			else
			{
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
			}

			method.visitLabel(isReification)
			// :: [null]
			method.visitInsn(Opcodes.POP)
			// :: []
			generateReificationPreamble(onReification)
		}
	}
}
