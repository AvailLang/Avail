/*
 * L2_RUN_INFALLIBLE_PRIMITIVE.kt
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

import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.AvailObject
import avail.interpreter.execution.Interpreter
import avail.interpreter.levelTwo.L2Instruction
import avail.interpreter.levelTwo.L2OperandType
import avail.interpreter.levelTwo.operand.L2ArbitraryConstantOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedVectorOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedOperand
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForConstant
import avail.interpreter.levelTwo.operation.L2_RUN_INFALLIBLE_PRIMITIVE.Companion.frameSensitivePrimitiveFlags
import avail.interpreter.levelTwo.register.L2BoxedRegister
import avail.interpreter.primitive.Isolated
import avail.interpreter.primitive.Primitive
import avail.interpreter.primitive.Primitive.Flag
import avail.interpreter.primitive.Primitive.Flag.AlwaysSwitchesContinuation
import avail.interpreter.primitive.Primitive.Flag.CanFold
import avail.interpreter.primitive.Primitive.Flag.CanSuspend
import avail.interpreter.primitive.Primitive.Flag.CanSwitchContinuations
import avail.interpreter.primitive.Primitive.Flag.CatchException
import avail.interpreter.primitive.Primitive.Flag.Invokes
import avail.interpreter.primitive.Primitive.Flag.Unknown
import avail.interpreter.primitive.objects.P_PrivateGetSpecificObjectField
import avail.interpreter.primitive.privatehelpers.P_GetGlobalVariableValue
import avail.interpreter.primitive.types.P_Satisfactions
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.L2SplitCondition.Companion.ancestralConstants
import avail.optimizer.L2SplitCondition.Companion.existsCondition
import avail.optimizer.L2SplitCondition.Companion.knownExactlyConditions
import avail.optimizer.PostPhiData
import avail.optimizer.jvm.JVMTranslator
import avail.optimizer.manifest.L2ValueManifest
import avail.optimizer.values.L2SemanticPrimitiveInvocation
import avail.optimizer.values.L2SemanticValue

/**
 * Execute a primitive with the provided arguments, writing the result into the
 * specified register.  The primitive must not fail.  Don't check the result
 * type, since the VM has already guaranteed it is correct.
 *
 * Unlike for [L2_INVOKE] and related operations, we do not provide the calling
 * continuation here.  That's because by inlining the primitive attempt we have
 * avoided (or at worst postponed) construction of the continuation that reifies
 * the current function execution.  This is a Good Thing, performance-wise.
 *
 * The run supplies the primitive with its arguments, but not with a function
 * or [A_RawFunction], so only a primitive that needs neither may be run this
 * way.  A primitive that reads its function's literals or outers, such as
 * [P_GetGlobalVariableValue] or [P_PrivateGetSpecificObjectField], always
 * generates other code in place of its call instead.
 *
 * @author Mark van Gulik &lt;mark@availlang.org&gt;
 * @author Todd L Smith &lt;todd@availlang.org&gt;
 *
 * @property primitive
 *   The [Primitive] to run.
 * @property arguments
 *   The arguments to supply to the primitive.
 * @property canExpand
 *   Whether the [primitive] may generate other code in place of this run when
 *   the graph is regenerated.  It is `false` for the run that a primitive's
 *   generated code falls back to, since the primitive already declined there,
 *   and the condition under which it declined is named by a
 *   [P_Satisfactions] count on the path to the fallback.  Runs that differ
 *   only in this flag are not equivalent (see [InstructionEquivalence]).
 * @property result
 *   Where to write the primitive's result.
 * @constructor
 * Construct an `L2_RUN_INFALLIBLE_PRIMITIVE`.
 */
class L2_RUN_INFALLIBLE_PRIMITIVE
constructor(
	var primitive: L2ArbitraryConstantOperand<Primitive>,
	var arguments: L2ReadBoxedVectorOperand,
	var canExpand: L2ArbitraryConstantOperand<Boolean>,
	var result: L2WriteBoxedOperand
): L2Instruction()
{
	/**
	 * Construct an `L2_RUN_INFALLIBLE_PRIMITIVE`.
	 *
	 * @param primitive
	 *   The [Primitive] to run.
	 * @param arguments
	 *   The arguments to supply to the primitive.
	 * @param result
	 *   Where to write the primitive's result.
	 * @param canExpand
	 *   Whether the [primitive] may generate other code in place of this run
	 *   when the graph is regenerated.  It is `false` only for a primitive's
	 *   fallback to running itself.
	 */
	constructor(
		primitive: Primitive,
		arguments: L2ReadBoxedVectorOperand,
		result: L2WriteBoxedOperand,
		canExpand: Boolean = true
	) : this(
		L2ArbitraryConstantOperand(primitive),
		arguments,
		L2ArbitraryConstantOperand(canExpand),
		result)

	override val readsHiddenVariablesMask: Int
		get() = primitive.constant.l2ReadInterferenceMask

	override val writesHiddenVariablesMask: Int
		get() = primitive.constant.l2WriteInterferenceMask

	/** It depends on the primitive. */
	override val hasSideEffect: Boolean
		get() = primitive.constant.l2HasSideEffect

	/**
	 * It can be embedded unless its primitive needs the frame running it
	 * (see [frameSensitivePrimitiveFlags]).
	 */
	override val isEmbeddable: Boolean
		get() = frameSensitivePrimitiveFlags.none(
			primitive.constant::hasFlag)

	/** Defer to the primitive. */
	override fun canBePostponed(manifest: L2ValueManifest): Boolean =
		primitive.constant.canBePostponed(arguments.elements, manifest)

	/** Only an [Isolated] primitive can run without an interpreter. */
	override val canRunInFreeze get() = primitive.constant is Isolated

	/**
	 * Answer whether this instruction's result names the invocation of its
	 * [Isolated] primitive on its arguments, so that the invocation alone says
	 * how to produce the value again, even in a freeze subgraph.  An argument
	 * of the invocation need not be the very semantic value that the
	 * instruction reads, only a synonym of it in the [manifest].
	 *
	 * @param manifest
	 *   The [L2ValueManifest] that says which values are synonyms.
	 * @return
	 *   Whether the result names such an invocation.
	 */
	private fun runsInvocationItProduces(manifest: L2ValueManifest): Boolean
	{
		if (!canRunInFreeze) return false
		// A value the manifest doesn't know stands only for itself.
		val synonymOf = { value: L2SemanticValue ->
			manifest.semanticValueToSynonymOrNull(value) ?: value
		}
		val argumentSynonyms =
			arguments.elements.map { synonymOf(it.semanticValue()) }
		return result.semanticValues().any {
			it is L2SemanticPrimitiveInvocation
				&& it.primitive === primitive.constant
				&& it.argumentSemanticValues.map(synonymOf) == argumentSynonyms
		}
	}

	/**
	 * The instruction need not be recorded when its result names the
	 * invocation of its primitive on its arguments, since that invocation says
	 * how to produce the value again.  Producing it again may happen in a
	 * freeze subgraph, so only an [Isolated] primitive's instruction is
	 * elided.
	 */
	override fun canBeElidedFromPostponement(
		manifest: L2ValueManifest
	): Boolean = runsInvocationItProduces(manifest)

	/**
	 * The instruction may be left behind at a merge that carries its result
	 * past as an implicit value when it merely runs the invocation that names
	 * that result, since the implicit value is produced after the merge by
	 * running that same invocation.
	 */
	override fun canBeLeftBehindAtMerge(manifest: L2ValueManifest): Boolean =
		runsInvocationItProduces(manifest)

	override val name: String get() = "Prim"

	override fun StringBuilder.appendToWithWarnings(
		desiredOperandTypes: Set<L2OperandType>,
		ignoreMisconnections: Boolean,
		warningStyleChange: (Boolean)->Unit)
	{
		renderPreamble()
		append(" ")
		val before = length
		primitive.constant.run { describeL2Invocation(arguments.elements) }
		if (length > before + 80) append("\n\t→ ")
		else append(" → ")
		append(result.registerString())
		if (!canExpand.constant) append(" (no expand)")
	}

	override fun simpleAppendTo(builder: StringBuilder): Unit = builder.run {
		renderPreamble()
		append(" ")
		arguments.elements.joinTo(this@run, ", ", "${primitive.constant.name}(", ")") {
			it.registerString()
		}
		append(" → ")
		append(result.register().toString())
		if (!canExpand.constant) append(" (no expand)")
	}

	/**
	 * Answer the [TypeRestriction] this invocation's result is guaranteed to
	 * satisfy, given the [TypeRestriction]s of the arguments.  This is the
	 * single definition of "what this primitive guarantees", shared by
	 * [emitTransformedInstruction] and [impliedWriteRestriction] so that eager
	 * narrowing cannot drift from what is finally emitted.
	 *
	 * @param argumentRestrictions
	 *   The [TypeRestriction]s of the arguments, in order.
	 * @return
	 *   The strengthened [TypeRestriction] for [result].
	 */
	private fun resultRestrictionGiven(
		argumentRestrictions: List<TypeRestriction>
	): TypeRestriction
	{
		foldedResultOrNull(argumentRestrictions)?.let { folded ->
			return result.restriction().intersection(
				restrictionForConstant(folded))
		}
		if (argumentRestrictions.any { it.isImpossible })
			return TypeRestriction.bottomRestriction
		return result.restriction().intersection(
			primitive.constant.guaranteedRestrictionFromArguments(
				null, argumentRestrictions))
	}

	/**
	 * If this invocation can be folded and every argument is now known to be a
	 * particular constant, evaluate the primitive and answer its result,
	 * otherwise answer `null`.
	 *
	 * A call whose arguments are constants is already folded when its
	 * primitive is generated in place of the call (see
	 * [L2GeneratorInterface.tryToGeneratePrimitiveInPlace]).  This is the same
	 * thing for an invocation that was *postponed* while its arguments were
	 * still unknown, and only became constant afterwards - typically because
	 * it was sunk past a branch that narrowed one of them.  Without this, such
	 * an invocation is emitted as a real call even though its answer is
	 * already determined.
	 *
	 * Answers `null` rather than folding when there is no [Interpreter] on this
	 * thread, since a foldable primitive is evaluated by running it.
	 *
	 * @param argumentRestrictions
	 *   The [TypeRestriction]s of the arguments, in order.
	 * @return
	 *   The constant result, already immutable, or `null`.
	 */
	private fun foldedResultOrNull(
		argumentRestrictions: List<TypeRestriction>
	): AvailObject?
	{
		val prim = primitive.constant
		if (!prim.hasFlag(CanFold) || hasSideEffect) return null
		val constants = argumentRestrictions.map { restriction ->
			restriction.constantOrNull ?: return null
		}
		val interpreter = Interpreter.currentOrNull() ?: return null
		return prim.foldedResultOrNull(interpreter, constants)
	}

	override fun impliedWriteRestriction(
		readRestrictions: List<TypeRestriction>
	): TypeRestriction = resultRestrictionGiven(readRestrictions)

	/**
	 * Narrow the result to what the primitive guarantees for the arguments as
	 * they are now known, and fold the run if that leaves one foldable value.
	 * Otherwise, if the run [canExpand], offer the primitive the run's
	 * [InfallibleRunCallSite], through [Primitive.tryToGenerateInPlace], so
	 * that it may generate something more specific than the run, such as
	 * unboxed arithmetic or an algebraic identity, just as it would in place
	 * of a call.  The paths that complete the run converge, and generation
	 * continues from there.  If the primitive generates nothing, or the run
	 * cannot expand, keep the run.
	 */
	override fun L2GeneratorInterface.emitTransformedInstruction()
	{
		val strongerRestriction = resultRestrictionGiven(
			arguments.elements.map { it.restriction })
		val strongerResult = L2WriteBoxedOperand(
			result.semanticValues(), strongerRestriction)
		strongerRestriction.constantOrNull?.let { constant ->
			if (primitive.constant.hasFlag(CanFold))
			{
				// This invocation is now known to produce a constant that can
				// be folded.  Generate a constant move instead.
				moveConstant(
					constant,
					strongerResult.semanticValues())
				return
			}
		}
		if (!canExpand.constant)
		{
			// The primitive already declined to generate other code here.
			+L2_RUN_INFALLIBLE_PRIMITIVE(
				primitive, arguments, canExpand, strongerResult)
			return
		}
		val prim = primitive.constant
		val callSite = InfallibleRunCallSite(this, prim, strongerResult)
		val elements = arguments.elements
		val generated = prim.run {
			tryToGenerateInPlace(elements, elements.map { it.type }, callSite)
		}
		when
		{
			generated -> callSite.finish()
			else -> +L2_RUN_INFALLIBLE_PRIMITIVE(
				primitive, arguments, canExpand, strongerResult)
		}
	}

	override fun PostPhiData.interestingConditions() = buildList {
		// Split based on whether a value for an equivalent primitive invocation
		// already exists in some history.
		add(existsCondition(result.semanticValues()))
		// We can't quite split based on whether *all* inputs to the primitive
		// are simultaneously true, so we check if each argument *could* be
		// constant, and if the product of the argument constant counts is
		// acceptably low.  If so, we split on each argument constant
		// individually, hoping that sometimes the combination will allow
		// folding along some split paths.
		if (primitive.constant.hasFlag(CanFold))
		{
			val argumentRegisters =
				arguments.elements.map { setOf(it.register()) }
			// See how many distinct *combinations* of constants might occur.
			val explosion = argumentRegisters
				.map { ancestralConstants(it).size.toLong() }
				.fold(1L, Long::times)
			if (explosion > 0 && explosion <= 20)
			{
				// This seems like an acceptable number of code splits, since
				// they will *probably* lead to folded primitives, and hopefully
				// not lead to too much nearby code being duplicated.
				argumentRegisters.forEach { registers ->
					addAll(knownExactlyConditions(registers))
				}
			}
		}
	}

	override fun JVMTranslator.translateToJVM()
	{
		primitive.constant.run {
			generateJvmCode(arguments, result)
		}
	}

	/**
	 * A result that is a part of one of the arguments (see
	 * [Primitive.resultImmutableWithArgument]) is already immutable where that
	 * argument is, so it only joins the possibly mutable registers where that
	 * argument might be mutable.
	 */
	override fun propagateMutability(
		firstUses: MutableMap<L2BoxedRegister, Pair<Int, L2ReadBoxedOperand>>,
		mutables: MutableSet<L2BoxedRegister>)
	{
		val whole = primitive.constant.resultImmutableWithArgument
			?.let { arguments.elements[it].register() }
		if (whole === null || whole in mutables)
		{
			super.propagateMutability(firstUses, mutables)
			return
		}
		val register = result.register()
		firstUses.remove(register)
		mutables.remove(register)
	}

	override val readsThatMightDestroy: List<L2ReadBoxedOperand>
		get() = when (primitive.constant.canDestroyArguments)
		{
			true -> super.readsThatMightDestroy
			else -> emptyList()
		}

	companion object
	{
		/**
		 * The [Flag]s of a primitive that needs the frame running it, so that
		 * a run of it cannot be embedded in a caller.
		 */
		private val frameSensitivePrimitiveFlags = listOf(
			CanSuspend,
			Invokes,
			CanSwitchContinuations,
			AlwaysSwitchesContinuation,
			CatchException,
			Unknown)
	}
}
