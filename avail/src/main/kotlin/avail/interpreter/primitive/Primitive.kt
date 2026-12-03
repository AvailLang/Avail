/*
 * Primitive.kt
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

package avail.interpreter.primitive

import avail.AvailRuntime.HookType.IMPLICIT_OBSERVE
import avail.AvailRuntimeSupport.captureNanos
import avail.annotations.DSLHelper
import avail.compiler.PragmaKind
import avail.descriptor.functions.CompiledCodeDescriptor.Companion.specialPrimitivePatterns
import avail.descriptor.methods.MethodDescriptor.SpecialMethodAtom
import avail.descriptor.representation.A_BasicObject
import avail.descriptor.representation.A_Function
import avail.descriptor.representation.A_Number.Companion.extractInt
import avail.descriptor.representation.A_Phrase
import avail.descriptor.representation.A_Phrase.Companion.declaredType
import avail.descriptor.representation.A_Phrase.Companion.token
import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.A_Set.Companion.setSize
import avail.descriptor.representation.A_Tuple
import avail.descriptor.representation.A_Type
import avail.descriptor.representation.A_Type.Companion.argsTupleType
import avail.descriptor.representation.A_Type.Companion.instances
import avail.descriptor.representation.A_Type.Companion.isSubtypeOf
import avail.descriptor.representation.A_Type.Companion.returnType
import avail.descriptor.representation.A_Type.Companion.sizeRange
import avail.descriptor.representation.A_Type.Companion.typeAtIndex
import avail.descriptor.representation.A_Type.Companion.typeIntersection
import avail.descriptor.representation.A_Type.Companion.upperBound
import avail.descriptor.representation.AvailObject
import avail.descriptor.representation.NilDescriptor.Companion.nil
import avail.descriptor.sets.SetDescriptor.Companion.setFromCollection
import avail.descriptor.types.AbstractEnumerationTypeDescriptor.Companion.enumerationWith
import avail.descriptor.types.BottomTypeDescriptor.Companion.bottom
import avail.descriptor.types.FunctionTypeDescriptor
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.i32
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.i64
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.naturalNumbers
import avail.descriptor.types.PrimitiveTypeDescriptor.Types.TOP
import avail.descriptor.types.TypeDescriptor
import avail.interpreter.JavaLibrary
import avail.interpreter.execution.Interpreter
import avail.interpreter.execution.Interpreter.Companion.afterAttemptPrimitiveMethod
import avail.interpreter.execution.Interpreter.Companion.argsBufferField
import avail.interpreter.execution.Interpreter.Companion.beforeAttemptPrimitiveMethod
import avail.interpreter.levelOne.L1InstructionWriter
import avail.interpreter.levelOne.L1Operation
import avail.interpreter.levelTwo.HiddenVariable
import avail.interpreter.levelTwo.HiddenVariable.CURRENT_CONTINUATION
import avail.interpreter.levelTwo.HiddenVariable.CURRENT_FUNCTION
import avail.interpreter.levelTwo.HiddenVariable.GLOBAL_STATE
import avail.interpreter.levelTwo.HiddenVariable.LATEST_RETURN_VALUE
import avail.interpreter.levelTwo.L2Chunk
import avail.interpreter.levelTwo.L2Instruction
import avail.interpreter.levelTwo.L2SimpleChunk
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedVectorOperand
import avail.interpreter.levelTwo.operand.L2ReadIntOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedOperand
import avail.interpreter.levelTwo.operand.L2WriteIntOperand
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType
import avail.interpreter.levelTwo.operation.InfallibleRunCallSite
import avail.interpreter.levelTwo.operation.L2_RUN_INFALLIBLE_PRIMITIVE
import avail.interpreter.levelTwo.register.BOXED_KIND
import avail.interpreter.levelTwoSimple.L2SimpleTranslator
import avail.interpreter.levelTwoSimple.StateOfL1
import avail.interpreter.levelTwoSimple.instructions.L2Simple_RunInfalliblePrimitiveNoCheck
import avail.interpreter.levelTwoSimple.instructions.registers.Read
import avail.interpreter.levelTwoSimple.instructions.registers.ReadArray
import avail.interpreter.levelTwoSimple.instructions.registers.Write
import avail.interpreter.primitive.Primitive.Flag
import avail.interpreter.primitive.Primitive.Flag.SpecialForm
import avail.interpreter.primitive.controlflow.P_CatchException
import avail.interpreter.primitive.hooks.P_SetImplicitObserveFunction
import avail.interpreter.primitive.privatehelpers.P_PushConstant
import avail.optimizer.ExecutableChunk
import avail.optimizer.L2BasicBlock
import avail.optimizer.L2CallSite
import avail.optimizer.L2Generator
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.L2GeneratorInterface.Companion.readTwoInts
import avail.optimizer.L2Optimizer
import avail.optimizer.L2SplitCondition
import avail.optimizer.PostPhiData
import avail.optimizer.StackReifier
import avail.optimizer.StackReifier.AfterReification.CONTINUE_FIBER
import avail.optimizer.StackReifier.AfterReification.SWITCH_FROM_FIBER
import avail.optimizer.jvm.CheckedMethod
import avail.optimizer.jvm.CheckedMethod.Companion.instanceMethod
import avail.optimizer.jvm.JVMTranslator
import avail.optimizer.jvm.ReferencedInGeneratedCode
import avail.optimizer.manifest.L2ValueManifest
import avail.optimizer.values.L2SemanticPrimitiveInvocation
import avail.optimizer.values.L2SemanticValue
import avail.optimizer.values.L2SemanticValue.Companion.primitiveInvocation
import avail.performance.Statistic
import avail.performance.StatisticReport
import avail.performance.StatisticReport.PRIMITIVES
import avail.performance.StatisticReport.PRIMITIVE_RETURNER_TYPE_CHECKS
import avail.performance.StatisticReport.REIFICATIONS
import avail.utility.bitfield.BitFlag
import avail.utility.bitfield.PackedBits
import avail.utility.cartesianProductForEach
import avail.utility.cast
import avail.utility.isNullOr
import java.io.BufferedReader
import java.io.InputStreamReader
import java.lang.String.format
import java.nio.charset.StandardCharsets.UTF_8
import java.util.regex.Pattern
import org.objectweb.asm.Opcodes.DUP
import org.objectweb.asm.Opcodes.POP

/**
 * This abstraction represents the interface between Avail's Level One
 * nybblecode interpreter and the underlying interfaces of the built-in objects,
 * providing functionality that is (generally) inexpressible within Level One in
 * terms of other Level One operations.  A conforming Avail implementation must
 * provide these primitives with equivalent semantics and names.
 *
 * The subclasses must define [attempt], which expects its arguments to be
 * accessed via [Interpreter.argument].  Each subclass operates on its arguments
 * to produce a side-effect and/or produce a result.  The primitive's [Flag]s
 * indicate any special preparations that must be made before the invocation,
 * such as reifying the Java stack.
 *
 * Primitives may succeed or fail, or cause some other action like non-local
 * control flow.  This is handled via the return from the [attempt] method,
 * where a non-null value means primitive success, and null means either a
 * reification or a primitive failure has happened.  If a primitive fails, the
 * statements in the containing function will be invoked, as though the
 * primitive had never been attempted.
 *
 * In addition, the `Primitive` subclasses collaborate with the
 * [L2GeneratorInterface], whether translating or regenerating, to produce
 * appropriate [L2Instruction]s and ultimately JVM bytecode instructions within
 * a calling [ExecutableChunk].  Again, the [Flag]s
 * and some `Primitive` methods indicate general properties of the primitive,
 * like whether it can be applied ahead of time ([Flag.CanFold]) to constant
 * arguments, whether it could fail, given particular types of arguments, and
 * what return type it guarantees to produce, given particular argument types.
 *
 * The main hook for primitive-specific optimization is
 * [tryToGenerateSpecialPrimitiveInvocation].  Because of the way the L2
 * translation makes use of [L2SemanticValue]s, and
 * [L2SemanticPrimitiveInvocation]s in particular, a primitive can effectively
 * examine the history of its arguments and compose or cancel a chain of actions
 * in the L2 code.  For example, a primitive that extracts an element of a tuple
 * might notice that the tuple was created by a tuple-building primitive, and
 * then choose to directly use one of the inputs to the tuple-building
 * primitive, rather than decompose the tuple. If all such uses of the tuple
 * disappear, the invocation of the tuple-building primitive can be elided
 * entirely, since it has no side-effects.  Arithmetic provides similarly rich
 * opportunities for these high-level optimizations.
 *
 * @author Mark van Gulik &lt;mark@availlang.org&gt;
 *
 * @property argCount
 *   The number of arguments the primitive expects.  The value -1 is used by
 *   the special primitive [P_PushConstant] to indicate it may have any
 *   number of arguments.  However, note that that primitive cannot be used
 *   explicitly in Avail code.
 *
 * @constructor
 * Construct a new [Primitive].  The first argument is the number of arguments
 * with which the primitive expects to be invoked, and the remaining arguments
 * are [flags][Flag].  The name of the primitive is implicit in the name of the
 * class that it's an instance of, by stripping off the "P_" prefix.
 *
 * Note that it's essential that this method, invoked during static
 * initialization of each Primitive subclass, install this new instance into
 * this primitive's [PrimitiveHolder.holdersByClassName].
 *
 * @param argCount
 *   The number of arguments the primitive expects.  The value -1 is used by
 *   the special primitive [P_PushConstant] to indicate it may have any
 *   number of arguments.  However, note that that primitive cannot be used
 *   explicitly in Avail code.
 * @param flags
 *   The flags that describe how the [Interpreter] and [L2Generator] should deal
 *   with this primitive.
 */
abstract class Primitive
constructor(
	val argCount: Int,
	vararg flags: Flag
): PackedBits<Flag>(setupFlags = {
	assert(flags.size == flags.distinct().size) {
		"Duplicate flag in ${javaClass.simpleName}"
	}
	// Sanity check certain conditions.
	assert(Flag.CanFold !in flags)
	{
		"CanFold is implied by implementing Foldable, not passed as a flag"
	}
	assert(Flag.Invokes !in flags || Flag.CanInline in flags)
	{
		"A primitive has Invokes without CanInline"
	}
	flags.forEach { flag -> flag(true) }
})
{
	init
	{
		// A foldable primitive says so by its type, so the flag that the rest
		// of the VM tests is derived from that, before anything reads it.
		if (this is Foldable)
		{
			assert(this[Flag.CanInline])
			{
				"Primitive ${javaClass.simpleName} is Foldable without " +
					"CanInline"
			}
			this[Flag.CanFold] = true
		}
	}

	/**
	 * This primitive itself.  A [Foldable] primitive implements
	 * [Foldable.thisPrimitive] with this inherited member, so code holding a
	 * `Foldable` reaches all of the primitive's capabilities without a cast.
	 */
	val thisPrimitive: Primitive get() = this

	/**
	 * To simplify styling during bootstrapping, a method defined by the
	 * [pragma][PragmaKind] mechanism can have its primitive declare a styler
	 * primitive to plug in as that method definition's styler.
	 */
	open fun bootstrapStyler(): Primitive? = null

	/**
	 * A [function&#32;type][FunctionTypeDescriptor] that restricts the type of
	 * block that can use this primitive.  This is set during initialization to
	 * the value provided by [privateBlockTypeRestriction], to avoid having to
	 * compute this function type multiple times.
	 */
	@Suppress("LeakingThis")
	private val blockTypeRestriction =
		privateBlockTypeRestriction().makeShared()

	/** Capture the name of the primitive class once for performance. */
	val name: String = PrimitiveHolder.holdersByClassName[javaClass.name]!!.name

	/** Capture the simpleName of the primitive class once for performance. */
	val simpleName: String = javaClass.simpleName

	/**
	 * A [type][TypeDescriptor] to constrain the local constant holding the
	 * reason that this primitive failed.  The actual failure constant's type
	 * must be this or a supertype.
	 */
	val failureVariableType: AvailObject =
		privateFailureVariableType().makeShared()

	/**
	 * A performance metric indicating how long was spent executing each
	 * primitive.
	 */
	private val runningNanos: Statistic =
		Statistic(PRIMITIVES, "$simpleName (running)")

	/**
	 * A performance metric indicating how long a successful nilpotent attempt
	 * took in an [L2SimpleChunk].
	 */
	val l2SimpleNilpotentSuccessStatistic = Statistic(
		StatisticReport.L2SIMPLE_NILPOTENT, "success: $simpleName")

	/**
	 * A performance metric indicating how long an aborted nilpotent attempt
	 * took in an [L2SimpleChunk].
	 */
	val l2SimpleNilpotentAbortStatistic = Statistic(
		StatisticReport.L2SIMPLE_NILPOTENT, "aborted: $simpleName")

	/**
	 * The [Statistic] for abandoning the stack due to a primitive attempt
	 * changing the continuaation.
	 */
	val reificationAbandonmentStat: Statistic? = when {
		hasFlag(Flag.CanSwitchContinuations) ->
			Statistic(
				REIFICATIONS, "Abandoned for continuation change from $name")
		else -> null
	}

	/**
	 * The [Statistic] for reification prior to invoking a primitive that
	 * *does not* have [Flag.CanInline] set.
	 */
	val reificationForNoninlineStat: Statistic? = when {
		!hasFlag(Flag.CanInline) ->
			Statistic(REIFICATIONS, "Reification for $name")
		else -> null
	}

	/**
	 * A performance metric indicating how long was spent checking the return
	 * result for all invocations of this primitive in level two code.  An
	 * excessively large value indicates a profitable opportunity for
	 * [restrictionGuaranteedByVM] to return a stronger type, perhaps allowing
	 * the level two optimizer to skip more checks.
	 */
	private val resultTypeCheckingNanos = Statistic(
		PRIMITIVE_RETURNER_TYPE_CHECKS,
		"$simpleName (checking result)")

	/**
	 * The [Int] mask of the ways in which this primitive might be reading from
	 * [HiddenVariable]s.
	 */
	val l2ReadInterferenceMask: Int = run {
		// Set up interference flags for when this primitive is used in an
		// L2_RUN_INFALLIBLE_PRIMITIVE.
		when {
			hasFlag(Flag.HasSideEffect) -> GLOBAL_STATE.mask
			hasFlag(Flag.Unknown) -> GLOBAL_STATE.mask
			hasFlag(Flag.ReadsFromHiddenGlobalState) -> GLOBAL_STATE.mask
			else -> 0
		}
	}

	/**
	 * The [Int] mask of the ways in which this primitive might be writing to
	 * [HiddenVariable]s.
	 */
	val l2WriteInterferenceMask: Int = run {
		val rw = hasFlag(Flag.HasSideEffect) || hasFlag(Flag.Unknown)
		val reads = rw || hasFlag(Flag.ReadsFromHiddenGlobalState)
		val writes = rw || hasFlag(Flag.WritesToHiddenGlobalState)
		var writeHidden = buildSet {
			when
			{
				reads && writes ->
				{
					add(CURRENT_CONTINUATION)
					add(CURRENT_FUNCTION)
					add(LATEST_RETURN_VALUE)
					add(GLOBAL_STATE)
				}
				writes ->
				{
					add(CURRENT_CONTINUATION)
					add(CURRENT_FUNCTION)
					add(LATEST_RETURN_VALUE)
					add(GLOBAL_STATE)
				}
				reads ->
				{
					add(CURRENT_CONTINUATION)
					add(CURRENT_FUNCTION)
					add(LATEST_RETURN_VALUE)
				}
				// A side-effectless primitive writes nothing hidden: its
				// result goes straight into its result register, never into
				// the interpreter's latest result.
				else -> Unit
			}
		}
		writeHidden.map { it.mask }.fold(0, Int::or)
	}

	/**
	 * A cached decision about whether this primitive is considered to have a
	 * side-effect when used in an [L2_RUN_INFALLIBLE_PRIMITIVE].
	 */
	val l2HasSideEffect: Boolean =
		(hasFlag(Flag.HasSideEffect)
			|| hasFlag(Flag.CatchException)
			|| hasFlag(Flag.Invokes)
			|| hasFlag(Flag.CanSwitchContinuations)
			|| hasFlag(Flag.ReadsFromHiddenGlobalState)
			|| hasFlag(Flag.WritesToHiddenGlobalState)
			|| hasFlag(Flag.Unknown))

	/**
	 * Answer whether an [L2_RUN_INFALLIBLE_PRIMITIVE] running this primitive
	 * on the given arguments may be postponed until its result is needed.  By
	 * default, a primitive may be postponed when it neither reads nor writes
	 * hidden state and has no side effects.
	 *
	 * @param arguments
	 *   The [L2ReadBoxedOperand]s supplying the primitive's arguments.
	 * @param manifest
	 *   The [L2ValueManifest] in effect where the primitive would run.
	 * @return
	 *   Whether running the primitive may be postponed.
	 */
	open fun canBePostponed(
		arguments: List<L2ReadBoxedOperand>,
		manifest: L2ValueManifest
	): Boolean = l2ReadInterferenceMask == 0
		&& l2WriteInterferenceMask == 0
		&& !l2HasSideEffect

	/**
	 * These flags are used by the execution machinery and optimizer to indicate
	 * the potential mischief that the corresponding primitives may get into.
	 */
	enum class Flag : BitFlag<Flag>
	{
		/**
		 * The primitive can be attempted by the `L2Generator` at
		 * re-optimization time if the arguments are known constants. The result
		 * should be stable, such that invoking the primitive again with the
		 * same arguments should produce the same value. The primitive should
		 * not have side-effects.
		 *
		 * This flag is never passed to a primitive's constructor.  It is set
		 * exactly when the primitive implements [Foldable].
		 */
		CanFold,

		/**
		 * The invocation of the primitive can be safely inlined. In particular,
		 * it simply computes a value or changes the state of something and does
		 * not replace the current continuation in unusual ways. Thus, something
		 * more specific than a general invocation can be embedded in the
		 * calling [L2Chunk].  Since code for potential reification is
		 * still needed in the failure case, this flag is less useful than it
		 * used to be when a continuation had to be reified on *every*
		 * non-primitive call.
		 */
		CanInline,

		/**
		 * A primitive must have this flag if it might suspend the current
		 * fiber.  The L2 invocation machinery ensures the Java stack has been
		 * reified into a continuation chain *prior* to invoking the
		 * primitive.
		 */
		CanSuspend,

		/**
		 * The primitive has a side-effect, such as writing to a file, modifying
		 * a variable, or defining a new method.
		 */
		HasSideEffect,

		/**
		 * The primitive can invoke a function. If the function is a
		 * non-primitive (or a primitive that fails), the current continuation
		 * must be reified before the call.
		 */
		Invokes,

		/**
		 * The primitive can replace the current continuation, and care should
		 * be taken to ensure the current continuation is fully reified prior to
		 * attempting this primitive. Note that the primitive is not obligated
		 * to switch continuations.
		 */
		CanSwitchContinuations,

		/**
		 * The primitive is guaranteed to replace the current continuation, and
		 * care should be taken to ensure that the current continuation is fully
		 * reified prior to attempting this primitive.
		 */
		AlwaysSwitchesContinuation,

		/**
		 * The raw function has a particular form that qualifies it as a special
		 * primitive, such as immediately returning a constant or argument.  The
		 * raw function won't be displayed as a primitive, but it will execute
		 * and be inlineable as one.
		 */
		SpecialForm,

		/**
		 * The primitive cannot fail. Hence, there is no need for Avail code
		 * to run in the event of a primitive failure. Hence, such code is
		 * forbidden (because it would be unreachable).
		 */
		CannotFail,

		/**
		 * The primitive is not exposed to an Avail program. The compiler
		 * forbids direct compilation of primitive linkages to such primitives.
		 * [A_RawFunction]-creating primitives also forbid creation of
		 * code that links a `Private` primitive.
		 */
		Private,

		/**
		 * This is a bootstrap primitive. It must be made available to the
		 * origin module of an Avail system via a special pragma.
		 */
		Bootstrap,

		/**
		 * The primitive is the special exception catching primitive. Its sole
		 * purpose is to fail, causing an actual continuation to be built. The
		 * exception raising mechanism searches for such a continuation to find
		 * a suitable handler function.
		 */
		CatchException,

		/**
		 * The "guard" local variable of a [P_CatchException] frame should not
		 * be cleared after its last usage.
		 */
		PreserveGuardVariable,

		/**
		 * The primitive arguments should not be cleared after their last
		 * usages.
		 */
		PreserveArguments,

		/**
		 * The primitive writes to some global state that isn't directly
		 * accessible with Avail code.  An example would be modifying the global
		 * implicit observer function ([P_SetImplicitObserveFunction]).
		 */
		WritesToHiddenGlobalState,

		/**
		 * The primitive reads from some global state that isn't directly
		 * accessible with Avail code.  An example would be fetching the global
		 * implicit observer function ([IMPLICIT_OBSERVE]).
		 */
		ReadsFromHiddenGlobalState,

		/**
		 * The semantics of the primitive fall outside the usual capacity of the
		 * [L2Generator]. The current continuation should be reified prior
		 * to attempting the primitive. Do not attempt to fold or inline this
		 * primitive.
		 */
		Unknown
	}

	/**
	 * The actual fallibility of a fallible [Primitive] when invoked
	 * with arguments of specific [types][TypeDescriptor].
	 */
	enum class Fallibility
	{
		/**
		 * The fallible [primitive][Primitive] cannot fail when
		 * invoked with arguments of the specified [types][TypeDescriptor].
		 */
		CallSiteCannotFail,

		/**
		 * The fallible [primitive][Primitive] can indeed fail when
		 * invoked with arguments of the specified [types][TypeDescriptor].
		 */
		CallSiteCanFail,

		/**
		 * The fallible [primitive][Primitive] must fail when invoked
		 * with arguments of the specified [types][TypeDescriptor].
		 */
		CallSiteMustFail,

		/**
		 * The fallible [primitive][Primitive] may have the effect of invoking
		 * some function body, which makes it subject to reification while it
		 * runs.  The call site should be prepared to produce a reified
		 * continuation if this happens.
		 */
		CallSiteMayInvoke
	}

	/**
	 * Attempt this primitive with the given [Interpreter].  The interpreter's
	 * [argument&#32;list][Interpreter.argsBuffer] must be set up prior to this
	 * call.  If the primitive fails, it should set the primitive failure code
	 * by calling [Interpreter.fail] and return null.  If the primitive
	 * needs to reify and then perform some action that suspends or terminates
	 * the fiber, or performs a context change with a fully reified stack, it
	 * should set the [Interpreter.currentReifier], and have
	 * that reifier's [StackReifier.postReificationAction] return either
	 * [CONTINUE_FIBER] or [SWITCH_FROM_FIBER].
	 *
	 * @param interpreter
	 *   The [Interpreter] that is executing.
	 * @return
	 *   The resulting [A_BasicObject] if successful, otherwise `null` to
	 *   indicate either a primitive failure or reification.
	 */
	@ReferencedInGeneratedCode
	abstract fun attempt(interpreter: Interpreter): A_BasicObject?

	/**
	 * Return a function type that restricts actual primitive blocks defined
	 * using that primitive.  The actual block's argument types must be at least
	 * as specific as this function type's argument types, and the actual
	 * block's return type must be at least as general as this function type's
	 * return type.  That's equivalent to the condition that the actual block's
	 * type is a subtype of this function type.
	 *
	 * @return
	 * A function type that restricts the type of a block that uses
	 * this primitive.
	 */
	protected abstract fun privateBlockTypeRestriction(): A_Type

	/**
	 * Return a function type that restricts actual primitive blocks defined
	 * using that primitive.  The actual block's argument types must be at least
	 * as specific as this function type's argument types, and the actual
	 * block's return type must be at least as general as this function type's
	 * return type.  That's equivalent to the condition that the actual block's
	 * type is a subtype of this function type.
	 *
	 * Cache the value in this `Primitive` so subsequent requests are
	 * fast.
	 *
	 * @return
	 *   A function type that restricts the type of a block that uses this
	 *   primitive.
	 */
	fun blockTypeRestriction(): A_Type = blockTypeRestriction

	/**
	 * The context in which [restrictionGuaranteedByVM] may be called, named
	 * for the access it grants: a member that takes it as a context parameter
	 * is in effect `protected`, in the sense Java gives the word.  Subclasses
	 * override such a member and may call `super`, since an override already
	 * holds the context, but nothing else can call it.  Overrides name it in
	 * their signatures, where it resolves without an import, but its only
	 * instance, [ProtectedInstance], is private to [Primitive], and it is
	 * sealed, so no other package can make one.  Only [guaranteedRestriction]
	 * can therefore call a primitive's own answer, which it then narrows.
	 */
	sealed interface Protected

	/** The only [Protected], held by [guaranteedRestriction]. */
	private object ProtectedInstance : Protected

	/**
	 * Answer the [TypeRestriction] on the result that will be produced by a
	 * call site with the given argument types.  Don't include semantic
	 * restrictions defined in the Avail code, but if convenient answer
	 * something stronger than the return type in the primitive's basic
	 * function type.  A restriction can say more than a type, such as a range
	 * with a gap in it, or whether the result can be ⊥.
	 *
	 * Only [guaranteedRestriction] can call this, since only it holds a
	 * [Protected] context; everything else calls [guaranteedRestriction],
	 * which narrows this answer further for a [Foldable] primitive.  An
	 * override may still call `super`, whose context it already holds.
	 *
	 * @param rawFunction
	 *   The [A_RawFunction] being invoked, if available.
	 * @param argumentTypes
	 *   A [List] of argument [types][TypeDescriptor].
	 * @return
	 *   The restriction on the result guaranteed by the VM at some call site.
	 */
	context(_: Protected)
	open fun restrictionGuaranteedByVM(
		rawFunction: A_RawFunction?,
		argumentTypes: List<A_Type>): TypeRestriction
	{
		assert(rawFunction.isNullOr { codePrimitive() == this@Primitive })
		return restrictionForType(blockTypeRestriction().returnType)
	}

	/**
	 * Answer the [TypeRestriction] on the result that a successful call of
	 * this primitive will produce, given the argument types.  This is the
	 * primitive's own [restrictionGuaranteedByVM], narrowed further when the
	 * primitive is [Foldable] and every argument type is an enumeration other
	 * than a metatype, whose instances combine in at most 256 ways: the
	 * primitive is folded on every combination, and the answer is intersected
	 * with the enumeration of the results.  A combination whose fold fails
	 * contributes nothing, since the guarantee describes only successful
	 * calls; if every one fails, the unnarrowed answer stands.  A metatype is
	 * excluded because metatypes are covariant: its one instance is a type,
	 * and the subtypes of that type are values it admits as well.
	 *
	 * Folding runs the primitive, so it needs the current [Interpreter]; on a
	 * thread without one, the answer is not narrowed.
	 *
	 * @param rawFunction
	 *   The [A_RawFunction] being invoked, if available.
	 * @param argumentTypes
	 *   A [List] of argument [types][TypeDescriptor].
	 * @return
	 *   The restriction on the result guaranteed by the VM at some call site.
	 */
	fun guaranteedRestriction(
		rawFunction: A_RawFunction?,
		argumentTypes: List<A_Type>
	): TypeRestriction
	{
		val guaranteed = context(ProtectedInstance) {
			restrictionGuaranteedByVM(rawFunction, argumentTypes)
		}
		// Metatypes are covariant: a metatype's one instance, a type, stands
		// for the type's subtypes as well, so it doesn't list every value.
		if (this !is Foldable
			|| guaranteed.type.isBottom
			|| !argumentTypes.all { it.isEnumeration && !it.isInstanceMeta })
		{
			return guaranteed
		}
		// Only fold on values the primitive accepts.
		val parameterTypes = blockTypeRestriction().argsTupleType
		val argumentInstances = argumentTypes.mapIndexed { i, argumentType ->
			argumentType
				.typeIntersection(parameterTypes.typeAtIndex(i + 1))
				.instances
		}
		var combinationCount = 1L
		argumentInstances.forEach { instances ->
			combinationCount *= instances.setSize
			if (combinationCount > guaranteeFoldLimit) return guaranteed
		}
		val interpreter = Interpreter.currentOrNull() ?: return guaranteed
		val results = mutableListOf<AvailObject>()
		argumentInstances.cartesianProductForEach { constants ->
			foldedResultOrNull(interpreter, constants)?.let(results::add)
		}
		if (results.isEmpty()) return guaranteed
		return guaranteed.intersectionWithType(
			enumerationWith(setFromCollection(results)))
	}

	/**
	 * Answer the [TypeRestriction] on the result that a successful call of
	 * this primitive will produce, given the arguments' [TypeRestriction]s.
	 * A restriction can say more than its type, such as which types and
	 * values it excludes, and a primitive whose result reflects that
	 * overrides this to say so.  By default it answers what
	 * [guaranteedRestriction] says about the restrictions' types.
	 *
	 * @param rawFunction
	 *   The [A_RawFunction] being invoked, if available.
	 * @param argumentRestrictions
	 *   The arguments' [TypeRestriction]s, in order.
	 * @return
	 *   The restriction on the result guaranteed by the VM at some call site.
	 */
	open fun guaranteedRestrictionFromArguments(
		rawFunction: A_RawFunction?,
		argumentRestrictions: List<TypeRestriction>
	): TypeRestriction =
		guaranteedRestriction(
			rawFunction, argumentRestrictions.map(TypeRestriction::type))

	/**
	 * Answer the result of running this [Foldable] primitive on the given
	 * constant arguments, or `null` if the primitive fails or would reify the
	 * stack.  The [interpreter]'s function, arguments, and latest result are
	 * restored afterward, so this may run in the middle of translating or
	 * executing other code.  A foldable primitive must not require access to
	 * the enclosing function, so the function is cleared while it runs.
	 *
	 * @param interpreter
	 *   The current [Interpreter], which runs the primitive.
	 * @param constants
	 *   The argument values, which the primitive must accept.
	 * @return
	 *   The immutable result, or `null`.
	 */
	internal fun foldedResultOrNull(
		interpreter: Interpreter,
		constants: List<AvailObject>
	): AvailObject?
	{
		assert(this is Foldable)
		val savedFunction = interpreter.function
		val savedArguments = interpreter.argsBuffer.toList()
		val savedLatestResult = interpreter.latestResultOrNull()
		interpreter.function = null
		val value = try
		{
			interpreter.argsBuffer.clear()
			interpreter.argsBuffer.addAll(constants)
			attempt(interpreter)
		}
		finally
		{
			interpreter.function = savedFunction
			interpreter.argsBuffer.clear()
			interpreter.argsBuffer.addAll(savedArguments)
			when (savedLatestResult)
			{
				null -> interpreter.clearLatestResult()
				else -> interpreter.setLatestResult(savedLatestResult)
			}
		}
		if (value === null || interpreter.currentReifier !== null) return null
		return value.makeImmutable().cast()
	}

	/**
	 * Compute the type guaranteed by the VM for this primitive, given the two
	 * argument types.
	 *
	 * This may only be used for 2-argument primitives, and only if they don't
	 * also require access to the called [A_RawFunction].
	 *
	 * @param argType1
	 *   The type of the first operand to the primitive call.
	 * @param argType2
	 *   The type of the second operand to the primitive call.
	 * @return
	 *   A return type guaranteed by the VM when invoking the primitive with
	 *   arguments satisfying the given types.
	 *
	 */
	fun binaryBound(
		argType1: A_Type,
		argType2: A_Type
	): A_Type
	{
		assert(argCount == 2)
		return guaranteedRestriction(null, listOf(argType1, argType2)).type
	}

	/**
	 * If `true`, which is the default, this primitive can be considered to
	 * destroy any of its arguments if they're mutable.  It doesn't *have* to
	 * destroy them, but it *may*.
	 *
	 * Override (with `false`) for primitives for which the following conditions
	 * are *all* true:
	 *  * It doesn't alter the arguments,
	 *  * It doesn't answer a subobject of any of its arguments, and
	 *  * It doesn't embed the arguments or any parts of the arguments into the
	 *    result.
	 */
	open val canDestroyArguments get() = true

	/**
	 * Return an Avail [type][TypeDescriptor] that a failure variable
	 * must accept in order to be compliant with this primitive.  A more general
	 * type is acceptable for the variable.  This type is cached upon first
	 * request and should be accessed via [failureVariableType].
	 *
	 * By default, expect the primitive to fail with a natural number.
	 *
	 * @return
	 *   A type which is at least as specific as the type of the failure
	 *   variable declared in a block using this primitive.
	 */
	protected open fun privateFailureVariableType(): A_Type =
		if (hasFlag(Flag.CannotFail)) bottom
		else naturalNumbers

	/**
	 * Answer the [fallibility][Fallibility] of the [primitive][Primitive] for a
	 * call site with the given argument [types][TypeDescriptor].
	 *
	 * @param argumentTypes
	 *   A [list][List] of argument types.
	 * @return
	 *   The fallibility of the call site.
	 */
	open fun fallibilityForArgumentTypes(
		argumentTypes: List<A_Type>
	): Fallibility =
		if (hasFlag(Flag.CannotFail)) Fallibility.CallSiteCannotFail
		else Fallibility.CallSiteCanFail

	/**
	 * Test whether the specified [Flag] is set for this primitive.
	 *
	 * @param flag
	 *   The `Flag` to test.
	 * @return Whether that `Flag` is set for this primitive.
	 */
	fun hasFlag(flag: Flag): Boolean = this[flag]

	/**
	 * A helper class to assist with lazy loading of [Primitive]s.
	 *
	 * @property name
	 *   The name by which a primitive function is declared in Avail code.
	 * @property className
	 *   The full name of the Java class implementing the primitive.
	 * @property classLoader
	 *   The [ClassLoader] used to load the [Primitive] [className].
	 *
	 * @constructor
	 * Construct a new `PrimitiveHolder`.
	 *
	 * @param name
	 *   The primitive's textual name.
	 * @param className
	 *   The fully qualified name of the Primitive subclass.
	 *
	 */
	class PrimitiveHolder internal constructor(
		val name: String,
		val className: String,
		internal val classLoader: ClassLoader)
	{
		/**
		 * The sole instance of the specific subclass of [Primitive].  It is
		 * initialized only when needed for the first time, since that causes
		 * Java class loading to happen, and we'd rather smear out that startup
		 * performance cost.
		 */
		val primitive: Primitive by lazy {
			try
			{
				val primClass = classLoader.loadClass(className)
				// Trigger the linker.
				primClass.kotlin.objectInstance as Primitive
			}
			catch (e: ClassNotFoundException)
			{
				throw RuntimeException(e)
			}
			catch (e: NoSuchFieldException)
			{
				throw RuntimeException(e)
			}
			catch (e: IllegalAccessException)
			{
				throw RuntimeException(e)
			}
		}

		companion object
		{
			/** A map of all [PrimitiveHolder]s, by name. */
			val holdersByName: MutableMap<String, PrimitiveHolder>

			/** A map of all [PrimitiveHolder]s, by class name. */
			internal val holdersByClassName: MutableMap<String, PrimitiveHolder>

			/**
			 * The name of a generated file which lists all primitive classes.
			 * The file is generated by the build process and is included in
			 * build products as necessary.
			 */
			private const val allPrimitivesFileName =
				"/avail/interpreter/All_Primitives.txt"

			/**
			 * The pattern of the simple names of [Primitive] classes.
			 */
			private val primitiveNamePattern = Pattern.compile("P_(\\w+)")

			/**
			 * Split the fully qualified class name into its package parts with
			 * the last element in the list being the
			 * [simple class name][Class.getSimpleName].
			 *
			 * @param className
			 *   The [binary name][ClassLoader] of the class to split.
			 */
			fun splitClassName (className: String): List<String> =
				className
					.split("\\.".toRegex())
					.dropLastWhile { it.isEmpty() }

			/*
			 * Read from allPrimitivesFileName to get a complete manifest of
			 * accessible primitives.  Don't actually load the primitives yet.
			 */
			init
			{
				val byNames = mutableMapOf<String, PrimitiveHolder>()
				val byClassNames = mutableMapOf<String, PrimitiveHolder>()
				try
				{
					val resource = PrimitiveHolder::class.java
						.getResource(allPrimitivesFileName)!!
					BufferedReader(
						InputStreamReader(resource.openStream(), UTF_8)
					).use { input ->
						val loader = Primitive::class.java.classLoader
						while (true)
						{
							val className = input.readLine() ?: break
							val parts = splitClassName(className)
							val lastPart = parts.last()
							val matcher = primitiveNamePattern.matcher(lastPart)
							if (matcher.matches())
							{
								val name = matcher.group(1)
								assert(!byNames.containsKey(name))
								val holder = PrimitiveHolder(
									name, className, loader)
								byNames[name] = holder
								byClassNames[className] = holder
							}
						}
					}
				} catch (e: Exception)
				{
					throw RuntimeException(e)
				}
				holdersByName = byNames
				holdersByClassName = byClassNames
			}

			/**
			 * Given a primitive name, look it up and answer the `Primitive` if
			 * found, or `null` if not found.
			 *
			 * @param name
			 *   The primitive name to look up.
			 * @return The primitive, or `null` if the name is not a valid
			 *   primitive.
			 */
			fun primitiveByName(name: String): Primitive? =
				holdersByName[name]?.primitive
		}
	}

	/**
	 * Answer whether a raw function using this primitive can/should have
	 * nybblecode instructions.
	 *
	 * @return Whether this primitive has failure/alternative code.
	 */
	fun canHaveNybblecodes(): Boolean =
		!hasFlag(Flag.CannotFail) || hasFlag(Flag.SpecialForm)

	/**
	 * Determine whether this [Primitive], already identified as a [SpecialForm]
	 * by the [specialPrimitivePatterns] map, actually applies, given the number
	 * of arguments and the first literal, if any. This should only be called if
	 * it has the flag [SpecialForm].  Return true if the primitive applies, or
	 * false if it doesn't.
	 *
	 * @param numArgs
	 *   The number of arguments the function takes.
	 * @param literals
	 *   The tuple of literals.
	 * @return
	 *   Whether the primitive applies to this situation.
	 */
	open fun checkSpecialForm(
		numArgs: Int,
		literals: A_Tuple
	): Boolean
	{
		assert(hasFlag(Flag.SpecialForm))
		return false
	}

	/**
	 * Generate suitable primitive failure code on the given
	 * [L1InstructionWriter]. Some primitives may have special requirements, but
	 * most (fallible) primitives follow the same pattern.
	 *
	 * @param lineNumber
	 *   The line number at which to consider a future failure to occur.
	 * @param writer
	 *   Where to write the failure code.
	 * @param numArgs
	 *   The number of arguments that the function will accept.
	 */
	open fun writeDefaultFailureCode(
		lineNumber: Int,
		writer: L1InstructionWriter,
		numArgs: Int)
	{
		if (!hasFlag(Flag.CannotFail))
		{
			// Produce failure code.  First declare the local that holds
			// primitive failure information.
			val failureConstant = writer.createConstant(failureVariableType)
			for (i in 1 .. numArgs)
			{
				writer.write(lineNumber, L1Operation.L1_doPushLastLocal, i)
			}
			// Get the failure code.
			writer.write(
				lineNumber, L1Operation.L1_doPushLocal, failureConstant)
			// Put the arguments and failure code into a tuple.
			writer.write(lineNumber, L1Operation.L1_doMakeTuple, numArgs + 1)
			// Call the Crash function with tha tuple.
			writer.write(
				lineNumber,
				L1Operation.L1_doCall,
				writer.addLiteral(SpecialMethodAtom.CRASH.bundle),
				writer.addLiteral(bottom))
		}
	}

	/**
	 * Record that some number of nanoseconds were just expended running this
	 * primitive.
	 *
	 * @param deltaNanoseconds
	 *   The sample to add, in nanoseconds.
	 * @param interpreterIndex
	 *   The contention bin in which to add the sample.
	 */
	fun addNanosecondsRunning(
		deltaNanoseconds: Long,
		interpreterIndex: Int
	) = runningNanos.record(deltaNanoseconds, interpreterIndex)

	/**
	 * Record that some number of nanoseconds were just expended checking the
	 * type of the value returned by this primitive.
	 *
	 * @param deltaNanoseconds
	 *   The amount of time just spent checking the result type.
	 * @param interpreterIndex
	 *   The interpreterIndex of the current thread's interpreter.
	 */
	fun addNanosecondsCheckingResultType(
		deltaNanoseconds: Long,
		interpreterIndex: Int
	) = resultTypeCheckingNanos.record(deltaNanoseconds, interpreterIndex)

	/**
	 * The primitive couldn't be folded out, and the primitive failed to produce
	 * specialized L2 instructions for itself.  If the primitive is still known
	 * to be infallible (and does not affect the continuation stack) at this
	 * site, generate an [L2_RUN_INFALLIBLE_PRIMITIVE] for it and answer `true`,
	 * ensuring control flow will go to the appropriate [L2CallSite] exit
	 * point, and leave the generator unreachable.
	 *
	 * If the primitive might fail for this site, do not generate anything,
	 * answer `false`, and generate nothing.
	 *
	 * @receiver
	 *   The [L2GeneratorInterface] on which to emit code, if possible.
	 * @param rawFunction
	 *   The primitive raw function whose invocation is being generated.
	 * @param arguments
	 *   The argument [L2ReadBoxedOperand]s supplied to the function.
	 * @param argumentTypes
	 *   The list of [A_Type]s of the arguments.
	 * @param callSite
	 *   Information about the call site being generated.
	 * @param canExpand
	 *   Whether the run may generate code in place of itself when the graph is
	 *   regenerated (see [L2_RUN_INFALLIBLE_PRIMITIVE.canExpand]).
	 * @return
	 *   `true` if a specialized [L2Instruction] sequence was generated, `false`
	 *   if nothing was emitted and the general mechanism should be used
	 *   instead.
	 */
	fun L2GeneratorInterface.tryToGenerateGeneralPrimitiveInvocation(
		rawFunction: A_RawFunction,
		arguments: List<L2ReadBoxedOperand>,
		argumentTypes: List<A_Type>,
		callSite: L2CallSite,
		canExpand: Boolean
	): Boolean
	{
		// In the general case, avoid producing failure and reification code if
		// the primitive is infallible.  However, if the primitive can suspend
		// the fiber (which can happen even if it's infallible), be careful not
		// to inline it.
		if (hasFlag(Flag.CanSuspend)
			|| hasFlag(Flag.Invokes)
			|| !hasFlag(Flag.CanInline)
			|| hasFlag(Flag.CanSwitchContinuations)
			|| hasFlag(Flag.Unknown)
			|| fallibilityForArgumentTypes(argumentTypes)
				!= Fallibility.CallSiteCannotFail
		)
		{
			return false
		}
		// The primitive cannot fail at this site.  Output code to run the
		// primitive as simply as possible, feeding a register with as strong a
		// type as possible.
		val guaranteed = guaranteedRestriction(rawFunction, argumentTypes)
		val guaranteedType = guaranteed.type
		val restriction = when
		{
			guaranteedType.isBottom -> restrictionForType(TOP())
			else -> guaranteed
		}
		val semanticValue: L2SemanticValue
		val self = this@Primitive
		if (self is Foldable && !guaranteedType.isBottom)
		{
			semanticValue = primitiveInvocation(
				self,
				arguments.map(L2ReadBoxedOperand::semanticValue))
			// See if we already have a value for an equivalent invocation.
			currentManifest.equivalentLiveSemanticValue(
				semanticValue,
				BOXED_KIND
			)?.let { equivalent ->
				// Reuse the previously computed result.
				currentManifest.updateRestriction(equivalent) {
					intersection(guaranteed)
				}
				callSite.useAnswer(readBoxed(equivalent))
				return true
			}
		}
		else
		{
			semanticValue = newTemp("$name result")
		}
		val writer = boxedWrite(semanticValue, restriction)
		+L2_RUN_INFALLIBLE_PRIMITIVE(
			this@Primitive,
			L2ReadBoxedVectorOperand(arguments),
			writer,
			canExpand)
		when
		{
			guaranteedType.isBottom -> addUnreachableCode()
			else -> callSite.useAnswer(readBoxed(writer))
		}
		return true
	}


	/**
	 * The primitive couldn't be folded out, so see if alternative instructions
	 * can be generated for its invocation.  If so, answer `true`, ensure
	 * control flow will go to the appropriate [L2CallSite] exit point,
	 * and leave the translator NOT at a currentReachable() point.  If
	 * the alternative instructions could not be generated for this primitive,
	 * answer `false`, and generate nothing.
	 *
	 * Override this only for code that needs the function being invoked, its
	 * raw function, or the ability to invoke another function or restart a
	 * frame.  By default, the primitive generates the code that it would
	 * generate in place of a run of it (see [tryToGenerateInPlace]), so
	 * that code is equally available wherever the primitive is invoked.
	 *
	 * @param functionToCallReg
	 *   The [L2ReadBoxedOperand] register that holds the function being
	 *   invoked.  The function's primitive is known to be the receiver.
	 * @param rawFunction
	 *   The primitive raw function whose invocation is being generated.
	 * @param arguments
	 *   The argument [L2ReadBoxedOperand]s supplied to the function.
	 * @param argumentTypes
	 *   The list of [A_Type]s of the arguments.
	 * @param callSite
	 *   Information about the call site being generated.
	 * @return
	 *   `true` if a specialized [L2Instruction] sequence was generated, `false`
	 *   if nothing was emitted and the general mechanism should be used
	 *   instead.
	 */
	open fun L2GeneratorInterface.tryToGenerateSpecialPrimitiveInvocation(
		functionToCallReg: L2ReadBoxedOperand,
		rawFunction: A_RawFunction,
		arguments: List<L2ReadBoxedOperand>,
		argumentTypes: List<A_Type>,
		callSite: L2CallSite
	): Boolean = tryToGenerateInPlace(arguments, argumentTypes, callSite)

	/**
	 * Attempt to generate a simplified, faster invocation of the given constant
	 * function, with the given argument restrictions.  The arguments have
	 * already been assembled for this function into a [ReadArray], and
	 * arrangements should be made to write the result to
	 * [answer], if the receiver primitive can do that in some way.  In that
	 * case, answer true, indicate the code generation was successful.
	 * Otherwise answer false to allow a general call to be created.
	 *
	 * If a subclass needs to access [Primitive]'s implementation, it can't just
	 * do a super call, because of the secondary receiver.  Therefore, a base
	 * implementation is provided in [defaultAttemptToGenerateSimpleInvocation].
	 */
	open fun L2SimpleTranslator.attemptToGenerateSimpleInvocation(
		functionIfKnown: A_Function?,
		rawFunction: A_RawFunction,
		functionRead: Read,
		expectedType: A_Type,
		args: ReadArray,
		argRestrictions: List<TypeRestriction>,
		stateOfL1: StateOfL1,
		answer: Write,
	): Boolean =
		defaultAttemptToGenerateSimpleInvocation(
			functionIfKnown = functionIfKnown,
			rawFunction = rawFunction,
			argRestrictions = argRestrictions,
			expectedType = expectedType,
			arguments = args,
			stateOfL1 = stateOfL1,
			answer = answer)

	/**
	 * Attempt to generate a simplified, faster invocation of the given constant
	 * function, with the given argument restrictions.  The arguments will be on
	 * the stack, the last-pushed one at stackp.  Return null to fall back
	 * statically to a regular invocation if the primitive can't guarantee to
	 * meet the strengthened type at this call site.  Likewise fall back if the
	 * primitive might fail or suspend.
	 *
	 * If this code generation attempt is successful, return a
	 * [TypeRestriction], indicating the guaranteed result type for the call.
	 * An invocation will be emitted to the [L2SimpleTranslator] in this case.
	 *
	 * This is the (final) default implementation.  Subclasses can perform more
	 * specific operations by overriding [attemptToGenerateSimpleInvocation],
	 * but can still fall back to this method (they can't just do a Kotlin super
	 * call because the method has a secondary receiver).
	 */
	fun L2SimpleTranslator.defaultAttemptToGenerateSimpleInvocation(
		functionIfKnown: A_Function?,
		rawFunction: A_RawFunction,
		argRestrictions: List<TypeRestriction>,
		expectedType: A_Type,
		arguments: ReadArray,
		stateOfL1: StateOfL1,
		answer: Write
	): Boolean
	{
		if (functionIfKnown === null)
		{
			// Subclasses may be more lenient about the function being absent.
			return false
		}
		if (!canRunAtSimpleCallSite)
		{
			// The primitive might suspend or invoke.  Fall back to a general
			// invocation.
			return false
		}
		val argTypes = argRestrictions.map { it.type }
		val guaranteed = guaranteedRestriction(rawFunction, argTypes)
		if (!guaranteed.containedByType(expectedType))
		{
			// The result isn't strong enough to satisfy the expectedType.
			return false
		}
		when (fallibilityForArgumentTypes(argTypes))
		{
			Fallibility.CallSiteCanFail ->
			{
				// This primitive invocation might fail.  However, this might be
				// a very rare situation.  If the primitive has no side-effect
				// on failure, it may be beneficial to just try it, falling back
				// to a general invocation dynamically – which re-attempts the
				// primitive.
				val nilpotentAttempt = simplePrimitiveNilpotentInvocation(
					functionIfKnown,
					rawFunction,
					argRestrictions,
					expectedType)
				if (nilpotentAttempt !== null)
				{
					generateGeneralInvocation(
						nilpotentAttempt = nilpotentAttempt,
						calledCode = rawFunction,
						calledFunction = constant(functionIfKnown),
						arguments = arguments,
						argumentRestrictions = argRestrictions,
						expectedType = expectedType,
						stateOfL1 = stateOfL1,
						answer = answer)
					return true
				}
				// It can fail, but there's no nilpotent function to invoke.
				// Fall back to a general invocation.
				return false
			}
			Fallibility.CallSiteCannotFail ->
			{
				// The primitive cannot fail.
				+L2Simple_RunInfalliblePrimitiveNoCheck(
					function = functionIfKnown,
					rawFunction = rawFunction,
					arguments = arguments,
					answer = answer)
				return true
			}
			else ->
			{
				// Fall back to a general invocation.
				return false
			}
		}
	}

	/**
	 * This call site may fail.  The result type must have been verified strong
	 * enough for this call site.  Answer a function that will attempt to run a
	 * specialized version of the fallible primitive, answering the result, or
	 * `null` if there was a problem. This will be plugged into the L2Simple
	 * code in such a way that if the primitive fails, a full invocation will
	 * take place instead.
	 *
	 * Answer null if the fallible primitive invocation should not happen this
	 * way, which will cause a regular function invocation to occur instead.
	 */
	open fun L2SimpleTranslator.simplePrimitiveNilpotentInvocation(
		functionIfKnown: A_Function?,
		rawFunction: A_RawFunction,
		argRestrictions: List<TypeRestriction>,
		expectedType: A_Type
	): ((Interpreter)->A_BasicObject?)?
	{
		functionIfKnown ?: return null
		// A primitive that might suspend or invoke can't be attempted in
		// place, since it may need the stack reified first.
		if (!canRunAtSimpleCallSite) return null
		return ::nilpotentAttempt
	}

	/**
	 * Whether L2Simple code may run this primitive directly at a call site,
	 * either inline or as a nilpotent attempt, instead of through a general
	 * invocation.  A primitive that might suspend its fiber, switch
	 * continuations, invoke a function, or behave in ways the translator
	 * cannot model must go through a general invocation, which reifies the
	 * stack first.
	 */
	private val canRunAtSimpleCallSite: Boolean
		get() = hasFlag(Flag.CanInline)
			&& !hasFlag(Flag.CanSwitchContinuations)
			&& !hasFlag(Flag.CanSuspend)
			&& !hasFlag(Flag.Invokes)
			&& !hasFlag(Flag.Unknown)

	/**
	 * A convenient operation that satisfies the function signature for the
	 * returned function from [simplePrimitiveNilpotentInvocation].  While this
	 * can just as easily be a lambda, it prints itself nicer if it's a named
	 * function reference instead.
	 */
	open fun nilpotentAttempt(interpreter: Interpreter): A_BasicObject?
	{
		// At this point, the arguments have been pushed in the interpreter.
		val before = captureNanos()
		val valueOrNull = interpreter.afterAttemptPrimitive(
			this,
			interpreter.beforeAttemptPrimitive(this),
			attempt(interpreter))
		assert(valueOrNull != null || interpreter.currentReifier == null)
		val stat = when (valueOrNull)
		{
			null -> l2SimpleNilpotentAbortStatistic
			else -> l2SimpleNilpotentSuccessStatistic
		}
		stat.record(captureNanos() - before, interpreter.interpreterIndex)
		return valueOrNull
	}

	/**
	 * Re-emit an infallible primitive invocation to the [L2GeneratorInterface]
	 * in the implicit receiver, as the graph is regenerated.  Specific
	 * primitives might strengthen the invocation into custom instructions due
	 * to code splitting or other type strengthening, as by recognizing an
	 * algebraic identity.  By default, and wherever an override finds nothing
	 * more specific, the primitive is offered the run's [L2CallSite] (see
	 * [emitExpandedInfalliblePrimitive]).
	 *
	 * Whatever is generated, the generator is left reachable, after the
	 * [result] has been written, unless the run's answer cannot be produced.
	 *
	 * @receiver
	 *   The [L2GeneratorInterface] on which to emit the instructions.
	 * @param arguments
	 *   The [L2ReadBoxedVectorOperand] containing the sources of the arguments
	 *   being passed to the primitive function.
	 * @param result
	 *   The [L2WriteBoxedOperand] in which to store the result of the primitive
	 *   invocation.
	 */
	open fun L2GeneratorInterface.emitTransformedInfalliblePrimitive(
		arguments: L2ReadBoxedVectorOperand,
		result: L2WriteBoxedOperand
	) = emitExpandedInfalliblePrimitive(arguments, result)

	/**
	 * Offer the primitive the [L2CallSite] of a run of it, through
	 * [tryToGenerateInPlace], so that it may generate code in place
	 * of the run, such as unboxed arithmetic, much as it would in place of a
	 * call.  The paths that complete the run converge, and generation
	 * continues from there.  If the primitive generates nothing, emit the run
	 * itself (see [emitBasicInfalliblePrimitive]).
	 *
	 * This is the body of the default [emitTransformedInfalliblePrimitive],
	 * which overrides call when they find nothing more specific, since an
	 * instance method with an implied receiver can't be invoked with the super
	 * syntax.
	 *
	 * @receiver
	 *   The [L2GeneratorInterface] on which to emit the instructions.
	 * @param arguments
	 *   The [L2ReadBoxedVectorOperand] containing the sources of the arguments
	 *   being passed to the primitive function.
	 * @param result
	 *   The [L2WriteBoxedOperand] in which to store the result of the primitive
	 *   invocation.
	 */
	fun L2GeneratorInterface.emitExpandedInfalliblePrimitive(
		arguments: L2ReadBoxedVectorOperand,
		result: L2WriteBoxedOperand)
	{
		val callSite = InfallibleRunCallSite(this, this@Primitive, result)
		val elements = arguments.elements
		if (tryToGenerateInPlace(elements, elements.map { it.type }, callSite))
		{
			callSite.finish()
			return
		}
		emitBasicInfalliblePrimitive(arguments, result)
	}

	/**
	 * Try to generate code in place of an invocation of this primitive that
	 * needs nothing of the invoked function, ending each path that completes
	 * the invocation through the [callSite].  Answer whether anything was
	 * generated; if not, the caller generates the invocation itself.
	 *
	 * The [callSite] may be that of a call (see
	 * [tryToGenerateSpecialPrimitiveInvocation], which defers to this) or
	 * that of a run of the primitive, which cannot fail (see
	 * [emitExpandedInfalliblePrimitive]), so the code generated here is
	 * equally available to both.  It may use the [callSite]'s answers and its
	 * [fallback][L2CallSite.generateFallback], but not invoke another
	 * function or restart a frame, which a run cannot do.
	 *
	 * @receiver
	 *   The [L2GeneratorInterface] on which to emit code, if possible.
	 * @param arguments
	 *   The argument [L2ReadBoxedOperand]s supplied to the primitive.
	 * @param argumentTypes
	 *   The list of [A_Type]s of the arguments.
	 * @param callSite
	 *   The [L2CallSite] of the call or run.
	 * @return
	 *   Whether any code was generated.
	 */
	open fun L2GeneratorInterface.tryToGenerateInPlace(
		arguments: List<L2ReadBoxedOperand>,
		argumentTypes: List<A_Type>,
		callSite: L2CallSite
	): Boolean = false

	/**
	 * Generate an [L2_RUN_INFALLIBLE_PRIMITIVE] for this primitive, which may
	 * generate code in place of the run when the graph is next regenerated.
	 *
	 * @receiver
	 *   The [L2GeneratorInterface] on which to emit the instructions.
	 * @param arguments
	 *   The [L2ReadBoxedVectorOperand] containing the sources of the arguments
	 *   being passed to the primitive function.
	 * @param result
	 *   The [L2WriteBoxedOperand] in which to store the result of the primitive
	 *   invocation.
	 */
	fun L2GeneratorInterface.emitBasicInfalliblePrimitive(
		arguments: L2ReadBoxedVectorOperand,
		result: L2WriteBoxedOperand)
	{
		+L2_RUN_INFALLIBLE_PRIMITIVE(this@Primitive, arguments, result)
	}

	/**
	 * A syntactic helper class for
	 * [Foldable.attemptToGenerateTwoIntToIntPrimitive] to use as the receiver
	 * when invoking its lambdas that produce code that operates on ints.
	 *
	 * Note that this class's val fields are visible to the lambdas.
	 *
	 * @property intA
	 *   The first argument, unboxed.
	 * @property intB
	 *   The second argument, unboxed.
	 * @property intWrite
	 *   Where to write the unboxed result.
	 * @property boxedWrite
	 *   Where the boxed result is written.
	 * @property intSuccess
	 *   Where to continue once the unboxed result has been written.
	 * @property intFailure
	 *   Where to continue when the unboxed code cannot compute the result,
	 *   which the boxed fallback then computes.
	 * @property outputOutOfRange
	 *   Where to continue when the result is known not to fit in the range of
	 *   the unboxed registers, as after an overflow.  The boxed fallback then
	 *   computes it, with that knowledge recorded on its answer, so that
	 *   regenerating the fallback does not try the unboxed code again.
	 */
	@DSLHelper
	class BinaryIntGeneratorHelper(
		val intA: L2ReadIntOperand,
		val intB: L2ReadIntOperand,
		val intWrite: L2WriteIntOperand,
		val boxedWrite: L2WriteBoxedOperand,
		val intSuccess: L2BasicBlock,
		val intFailure: L2BasicBlock,
		val outputOutOfRange: L2BasicBlock,
		private val translator: L2GeneratorInterface
	) : L2GeneratorInterface by translator

	/**
	 * A syntactic helper class for
	 * [Foldable.attemptToGenerateTwoIntToIntPrimitive] to use as the receiver
	 * when invoking its fallback lambda, which produces code that operates on
	 * the boxed values.
	 *
	 * Note that this class's val fields are visible to the lambdas.
	 *
	 * @property boxedA
	 *   The first argument, boxed.
	 * @property boxedB
	 *   The second argument, boxed.
	 * @property boxedWrite
	 *   Where the boxed result is written.
	 * @property answerRestriction
	 *   What is known about the answer along this fallback path, such as that
	 *   it does not fit in the range of the unboxed registers.
	 * @property translator
	 *   The generator on which to emit the fallback.
	 */
	@DSLHelper
	class BinaryNonIntGeneratorHelper(
		@Suppress("unused")
		val boxedA: L2ReadBoxedOperand,
		@Suppress("unused")
		val boxedB: L2ReadBoxedOperand,
		val boxedWrite: L2WriteBoxedOperand,
		val answerRestriction: TypeRestriction,
		val translator: L2GeneratorInterface
	) : L2GeneratorInterface by translator

	/**
	 * Generate code to extract two boxed values into int registers.  If
	 * there's a path where they both succeed, return the [Pair] of
	 * [L2ReadIntOperand]s, with the generator positioned at the success
	 * path.  If there was a way for one or the other extraction to fail,
	 * there will be a path to the supplied onFailure [L2BasicBlock].  If
	 * one of the extractions *cannot* succeed, return `null`.
	 *
	 * @param semanticValue1
	 *   The first [L2SemanticValue] to read as an unboxed int.
	 * @param semanticValue2
	 *   The second [L2SemanticValue] to read as an unboxed int.
	 * @param onFailure
	 *   Where to jump in the event that a dynamic type test against the
	 *   [range] fails. The manifest at this location will not contain bindings
	 *   for the unboxed `int` (since unboxing was not possible).
	 * @param range
	 *   The integer range that each unboxed value must lie within, at most
	 *   [i64].
	 * @return
	 *   If the two unboxings are both possible, the [Pair] of unboxed
	 *   [L2ReadIntOperand]s, with this generator set to the success path,
	 *   otherwise `null`.
	 */
	open fun L2GeneratorInterface.readAsTwoInts(
		semanticValue1: L2SemanticValue,
		semanticValue2: L2SemanticValue,
		onFailure: L2BasicBlock,
		range: A_Type = i32
	): Pair<L2ReadIntOperand, L2ReadIntOperand>? =
		readTwoInts(semanticValue1, semanticValue2, onFailure, range)

	/**
	 * Describe an [L2_RUN_INFALLIBLE_PRIMITIVE] of this primitive with the
	 * given arguments, as it follows the result and its arrow in a rendering
	 * of the instruction.  By default this is the primitive's name and its
	 * arguments.  A primitive can say something more readable about what its
	 * invocation makes.
	 *
	 * @receiver
	 *   The [StringBuilder] on which to describe the invocation.
	 * @param arguments
	 *   The [L2ReadBoxedOperand]s supplying the arguments.
	 */
	open fun StringBuilder.describeL2Invocation(
		arguments: List<L2ReadBoxedOperand>)
	{
		append(this@Primitive)
		append('(')
		append(arguments)
		append(')')
	}

	/**
	 * Write a JVM invocation of this primitive, *under the assumption that the
	 * primitive cannot fail or reify*.  This sets up the interpreter, calls
	 * [Interpreter.beforeAttemptPrimitive], calls [Primitive.attempt], calls
	 * [Interpreter.afterAttemptPrimitive], and records statistics as needed. It
	 * also deals with primitive failures, and reifications.
	 *
	 * Subclasses may do something more specific and efficient, and should be
	 * free to neglect the statistics.  However, the [result] register must be
	 * written, even if it's always [nil], to satisfy the JVM bytecode verifier.
	 *
	 * @receiver
	 *   The [JVMTranslator] through which to write bytecodes.
	 * @param arguments
	 *   The [L2ReadBoxedVectorOperand] containing arguments for the primitive.
	 * @param result
	 *   The [L2WriteBoxedOperand] that will be assigned the result of running
	 *   the primitive.
	 */
	fun JVMTranslator.generateJvmCode(
		arguments: L2ReadBoxedVectorOperand,
		result: L2WriteBoxedOperand)
	{
		// The freeze method has no interpreter to track statistics with.
		if (Interpreter.trackInlineInfalliblePrimitives && !isGeneratingFreeze)
		{
			generateJvmCodeWithTracking(arguments, result)
		}
		else
		{
			generateJvmCodeWithoutTracking(arguments, result)
		}
	}

	/**
	 * Write a JVM invocation of this primitive, *under the assumption that the
	 * primitive cannot fail or reify*.  This sets up the interpreter, calls
	 * [Interpreter.beforeAttemptPrimitive], calls [Primitive.attempt], calls
	 * [Interpreter.afterAttemptPrimitive], and records statistics as needed. It
	 * also deals with primitive failures, and reifications.
	 *
	 * Subclasses may do something more specific and efficient, and should be
	 * free to neglect the statistics.  However, the [result] register must be
	 * written, even if it's always [nil], to satisfy the JVM bytecode verifier.
	 *
	 * @receiver
	 *   The [JVMTranslator] through which to write bytecodes.
	 * @param arguments
	 *   The [L2ReadBoxedVectorOperand] containing arguments for the primitive.
	 * @param result
	 *   The [L2WriteBoxedOperand] that will be assigned the result of running
	 *   the primitive.
	 */
	fun JVMTranslator.generateJvmCodeWithTracking(
		arguments: L2ReadBoxedVectorOperand,
		result: L2WriteBoxedOperand)
	{
		// :: argsBuffer = interpreter.argsBuffer;
		loadInterpreter()
		// [interpreter]
		load(argsBufferField)
		// [argsBuffer]
		when (arguments.elements.size)
		{
			0 ->
			{
				// :: argsBuffer.clear();
				generateCall(JavaLibrary.listClearMethod)
			}
			else ->
			{
				method.visitInsn(DUP)
				// [argsBuffer, argsBuffer]
				// :: argsBuffer.clear();
				generateCall(JavaLibrary.listClearMethod)
				// [argsBuffer]
				val limit = arguments.elements.size
				for (i in 0 until limit)
				{
					// :: argsBuffer.add(«argument[i]»);
					if (i < limit - 1)
					{
						method.visitInsn(DUP)
						// :: [argsBuffer, argsBuffer]
					}
					// :: argsBuffer.add(«arguments[i]»);
					load(arguments.elements[i])
					// :: [{argsBuffer}, argsBuffer, arg]
					generateCall(JavaLibrary.listAddMethod)
					// :: [{argsBuffer}, boolean]
					method.visitInsn(POP)
					// :: [{argsBuffer}]
				}
				// :: []
			}
		}
		// []
		loadInterpreter()
		// [interpreter]
		loadLiteralObject(this@Primitive)
		// [interpreter, prim]
		loadInterpreter()
		// [interpreter, prim, interpreter]
		loadLiteralObject(this@Primitive)
		// [interpreter, prim, interpreter, prim]
		// :: long timeBefore = beforeAttemptPrimitive(primitive);
		generateCall(beforeAttemptPrimitiveMethod)
		// [interpreter, prim, timeBeforeLong]
		loadLiteralObject(this@Primitive)
		// [interpreter, prim, timeBeforeLong, prim]
		loadInterpreter()
		// [interpreter, prim, timeBeforeLong, prim, interpreter]
		// :: Result success = primitive.attempt(interpreter)
		generateCall(attemptMethod)
		// [interpreter, prim, timeBeforeLong, valueOrNull]
		// :: afterAttemptPrimitive(primitive, timeBeforeLong, valueOrNull)
		generateCall(afterAttemptPrimitiveMethod)
		// :: [valueOrNull] (returned as a nicety by afterAttemptPrimitive)
		// Write the result into the given [result] register.
		store(result.register())
	}

	/**
	 * Write a JVM invocation of this primitive, under the assumption that the
	 * primitive *cannot fail or reify*.  It *does not* measure the primitive's
	 * performance with [Interpreter.beforeAttemptPrimitive] and
	 * [Interpreter.afterAttemptPrimitive], nor record an invocation occurrence.
	 * An [Isolated] primitive runs in the translator's
	 * [primitive&#32;context][JVMTranslator.loadPrimitiveContext], so it can
	 * also run in a chunk's freeze method, which has no interpreter.
	 *
	 * Subclasses may do something more specific and efficient, and should be
	 * free to neglect the statistics.  However, the [result] register must be
	 * written, even if it's always [nil], to satisfy the JVM bytecode verifier.
	 *
	 * @receiver
	 *   The [JVMTranslator] through which to write bytecodes.
	 * @param arguments
	 *   The [L2ReadBoxedVectorOperand] containing arguments for the primitive.
	 * @param result
	 *   The [L2WriteBoxedOperand] that will be assigned the result of running
	 *   the primitive.
	 */
	open fun JVMTranslator.generateJvmCodeWithoutTracking(
		arguments: L2ReadBoxedVectorOperand,
		result: L2WriteBoxedOperand)
	{
		loadLiteralObject(this@Primitive)
		if (this@Primitive is Isolated)
		{
			// It needs only a context, which the freeze method has too.
			loadPrimitiveContext()
			val method: CheckedMethod = when (this@Primitive)
			{
				is PrimitiveIsolated0 -> attemptIsolated0Method
				is PrimitiveIsolated1 -> attemptIsolated1Method
				is PrimitiveIsolated2 -> attemptIsolated2Method
				is PrimitiveIsolated3 -> attemptIsolated3Method
				is PrimitiveIsolated4 -> attemptIsolated4Method
				is PrimitiveIsolatedN ->
				{
					objectArray(arguments.elements, AvailObject::class.java)
					generateCall(attemptIsolatedNMethod)
					store(result.register())
					return
				}
				else -> error("Unsupported isolated primitive")
			}
			arguments.elements.forEach<L2ReadBoxedOperand>(::load)
			generateCall(method)
			store(result.register())
			return
		}
		loadInterpreter()
		val method: CheckedMethod = when (this@Primitive)
		{
			is Primitive0 -> Primitive.attempt0Method
			is Primitive1 -> Primitive.attempt1Method
			is Primitive2 -> Primitive.attempt2Method
			is Primitive3 -> Primitive.attempt3Method
			is Primitive4 -> Primitive.attempt4Method
			is PrimitiveN ->
			{
				objectArray(arguments.elements, AvailObject::class.java)
				generateCall(Primitive.attemptNMethod)
				store(result.register())
				return
			}
			else -> error("Unsupported primitive argument count")
		}
		arguments.elements.forEach<L2ReadBoxedOperand>(::load)
		generateCall(method)
		store(result.register())
	}

	/**
	 * Answer the list of [L2SplitCondition]s which, if true, would allow better
	 * L2 code to be regenerated.  The [L2Optimizer] checks if any of these are
	 * true on edges leading to ancestor phis, and if so, it may perform code
	 * splitting to avoid erasing that information prematurely through a control
	 * flow merge.
	 *
	 * @return
	 *   The [List] of [L2SplitCondition]s which would be profitable to preserve
	 *   upstream.
	 */
	open fun PostPhiData.interestingSplitConditions(
		readBoxedOperands: List<L2ReadBoxedOperand>
	): List<L2SplitCondition?> = emptyList()

	/**
	 * The [manifest] has just gotten a narrower [TypeRestriction] set for a
	 * semantic invocation of this primitive with the given semantic
	 * [arguments].  Within the given [manifest], propagate that narrowing to
	 * any related [L2SemanticValue]s.
	 *
	 * @param arguments
	 *   The argument [L2SemanticValue]s of the primitive invocation.
	 * @param manifest
	 *   The [L2ValueManifest] to update.
	 * @param restriction
	 *   The current boxed [TypeRestriction] of the primitive invocation.
	 */
	open fun propagateManifestRestrictions(
		arguments: List<L2SemanticValue>,
		manifest: L2ValueManifest,
		restriction: TypeRestriction)
	{
		// Do nothing by default.
	}

	override fun toString(): String
	{
		return this::class.java.simpleName
	}

	/**
	 * Given a [L2SemanticPrimitiveInvocation] whose primitive is the receiver,
	 * render it as text.
	 */
	open fun printSemanticInvocation(
		invocation: L2SemanticPrimitiveInvocation
	): String
	{
		assert(invocation.primitive == this)
		semanticInfixOperatorString?.let { infix ->
			assert(argCount == 2)
			val (left, right) = invocation.argumentSemanticValues
			var leftString =
				left.constant?.let(AvailObject::toString) ?: left.toString()
			if (left.requiresParentheses()) leftString = "($leftString)"
			var rightString =
				right.constant?.let(AvailObject::toString) ?: right.toString()
			if (right.requiresParentheses()) rightString = "($rightString)"
			return "$leftString $infix $rightString"
		}
		return invocation.argumentSemanticValues.joinToString(
			separator = ", ",
			prefix = "$name(",
			postfix = ")" )
		{
			it.constant?.let(AvailObject::toString) ?: it.toString()
		}
	}

	/**
	 * If an [L2SemanticPrimitiveInvocation] of this primitive should be
	 * described with an infix syntax, answer the infix operator string,
	 * otherwise `null`.
	 */
	open val semanticInfixOperatorString: String? get() = null

	companion object
	{
		/**
		 * Determine whether the specified primitive declaration is acceptable
		 * to be used with the given list of parameter declarations.  Answer
		 * null if they are acceptable, otherwise answer a suitable `String`
		 * that is expected to appear after the prefix "Expecting...".
		 *
		 * @param primitive
		 *   Which primitive.
		 * @param arguments
		 *   The argument declarations that we should check are legal for this
		 *   primitive.
		 * @return Whether the primitive accepts arguments with types that
		 *   conform to the given argument declarations.
		 */
		fun validatePrimitiveAcceptsArguments(
			primitive: Primitive,
			arguments: List<A_Phrase>): String?
		{
			val expected = primitive.argCount
			if (expected == -1) return null
			if (arguments.size != expected)
			{
				return format(
					"number of declared arguments (%d) to agree with " +
						"primitive's required number of arguments (%d).",
					arguments.size,
					expected)
			}
			val expectedTypes = primitive.blockTypeRestriction().argsTupleType
			assert(expectedTypes.sizeRange.upperBound.extractInt == expected)
			val string = buildString {
				for (i in 1 .. expected)
				{
					val declaredType = arguments[i - 1].declaredType
					val expectedType = expectedTypes.typeAtIndex(i)
					if (!declaredType.isSubtypeOf(expectedType))
					{
						if (isNotEmpty()) append("\n")
						append(
							format(
								"argument #%d (%s) of primitive %s to be a " +
									"subtype of %s, not %s.",
								i,
								arguments[i - 1].token.string(),
								primitive.name,
								expectedType,
								declaredType))
					}
				}
			}
			return string.ifEmpty { null }
		}

		/** The method [attempt]. */
		val attemptMethod = instanceMethod(
			Primitive::attempt,
			Interpreter::class.java)

		/** The method [Primitive0.attempt0]. */
		val attempt0Method = instanceMethod(
			Primitive0::attempt0,
			Interpreter::class.java)

		/** The method [Primitive1.attempt1]. */
		val attempt1Method = instanceMethod(
			Primitive1::attempt1,
			Interpreter::class.java,
			AvailObject::class.java)

		/** The method [Primitive2.attempt2]. */
		val attempt2Method = instanceMethod(
			Primitive2::attempt2,
			Interpreter::class.java,
			AvailObject::class.java,
			AvailObject::class.java)

		/** The method [Primitive3.attempt3]. */
		val attempt3Method = instanceMethod(
			Primitive3::attempt3,
			Interpreter::class.java,
			AvailObject::class.java,
			AvailObject::class.java,
			AvailObject::class.java)

		/** The method [Primitive4.attempt4]. */
		val attempt4Method = instanceMethod(
			Primitive4::attempt4,
			Interpreter::class.java,
			AvailObject::class.java,
			AvailObject::class.java,
			AvailObject::class.java,
			AvailObject::class.java)

		/** The method [PrimitiveN.attemptN]. */
		val attemptNMethod = instanceMethod(
			PrimitiveN::attemptN,
			Interpreter::class.java,
			Array<AvailObject>::class.java)

		/** The method [PrimitiveIsolated0.attemptIsolated]. */
		val attemptIsolated0Method = instanceMethod(
			PrimitiveIsolated0::attemptIsolated,
			PrimitiveContext::class.java)

		/** The method [PrimitiveIsolated1.attemptIsolated]. */
		val attemptIsolated1Method = instanceMethod(
			PrimitiveIsolated1::attemptIsolated,
			PrimitiveContext::class.java,
			AvailObject::class.java)

		/** The method [PrimitiveIsolated2.attemptIsolated]. */
		val attemptIsolated2Method = instanceMethod(
			PrimitiveIsolated2::attemptIsolated,
			PrimitiveContext::class.java,
			AvailObject::class.java,
			AvailObject::class.java)

		/** The method [PrimitiveIsolated3.attemptIsolated]. */
		val attemptIsolated3Method = instanceMethod(
			PrimitiveIsolated3::attemptIsolated,
			PrimitiveContext::class.java,
			AvailObject::class.java,
			AvailObject::class.java,
			AvailObject::class.java)

		/** The method [PrimitiveIsolated4.attemptIsolated]. */
		val attemptIsolated4Method = instanceMethod(
			PrimitiveIsolated4::attemptIsolated,
			PrimitiveContext::class.java,
			AvailObject::class.java,
			AvailObject::class.java,
			AvailObject::class.java,
			AvailObject::class.java)

		/** The method [PrimitiveIsolatedN.attemptIsolated]. */
		val attemptIsolatedNMethod = instanceMethod(
			PrimitiveIsolatedN::attemptIsolated,
			PrimitiveContext::class.java,
			Array<AvailObject>::class.java)
	}
}

/**
 * [Primitive.guaranteedRestriction] folds a [Foldable] primitive over the
 * Cartesian product of its arguments' enumerations only when the product has
 * at most this many combinations, keeping type computation cheap.
 */
private const val guaranteeFoldLimit = 256L
