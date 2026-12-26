/*
 * L2CallSite.kt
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
package avail.optimizer

import avail.descriptor.representation.A_BasicObject
import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.A_RawFunction.Companion.returnTypeIfPrimitiveFails
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.anyRestriction
import avail.interpreter.levelTwo.operation.L2_INVOKE
import avail.interpreter.levelTwo.operation.L2_RUN_INFALLIBLE_PRIMITIVE
import avail.interpreter.primitive.Foldable
import avail.interpreter.primitive.Primitive
import avail.interpreter.primitive.types.P_Satisfactions
import avail.optimizer.values.Frame

/**
 * A call of a known primitive whose invocation is being generated, as seen by
 * the [Primitive] that generates code in place of the call.  The primitive
 * emits its code on the [generator], then ends every path that completes the
 * call either by handing the call's answer to [useAnswer] or
 * [useConstantAnswer], by falling back to running itself through
 * [generateFallback], or by generating the invocation of some other function
 * whose answer is the call's, through [generateGeneralFunctionInvocation].
 *
 * Where the call's answer goes, whether it must still be checked against the
 * type the call site expects, and where a call reifies are the call site's
 * business, so a primitive generates the same code whatever kind of call site
 * it is in.  There are two kinds:
 * * The site of an [L2_INVOKE], whose answer may have to be checked, and which
 *   may reify.  It knows the [calledFunction].
 * * The site of an [L2_RUN_INFALLIBLE_PRIMITIVE], which cannot fail or reify,
 *   and whose answer needs no check.  It has no function, so it can neither
 *   invoke another function nor restart a frame.  Once the primitive has
 *   generated its code, the paths that completed the run converge, and the
 *   generator continues from there.
 */
interface L2CallSite
{
	/** The generator on which to emit the call's code. */
	val generator: L2GeneratorInterface

	/**
	 * The register holding the function that the call invokes, or `null` if
	 * the call is a run of a primitive with no function.  An answer produced
	 * in place of the call is attributed to this function by default (see
	 * [useAnswer]).
	 */
	val calledFunction: L2ReadBoxedOperand?

	/**
	 * What is already known about the call's answer, beyond what its
	 * function's type says.  For example, a primitive that generated code in
	 * place of an enclosing call may have found that the answer cannot fit in
	 * an unboxed register.  A primitive need not generate code for answers
	 * outside this restriction.
	 */
	val answerRestriction: TypeRestriction

	/**
	 * Whether the invocation is already known to succeed, whatever its
	 * argument types say.  A run of a primitive cannot fail, since it was
	 * only generated where its primitive was proven to succeed, sometimes by
	 * knowledge that its arguments' types do not carry.  A call has to check
	 * its argument types (see [Primitive.cannotFailAt]).
	 */
	val cannotFail: Boolean

	/**
	 * Record that the call has produced its answer in the given register, and
	 * end the current path.  The answer satisfies the VM's guarantees for the
	 * call, but may not yet satisfy the type the call site expects, which the
	 * call site checks if necessary.  If a failed check must blame the
	 * function that produced the answer, it blames the given one.
	 *
	 * @param answer
	 *   The register holding the call's answer.
	 * @param calledFunction
	 *   The register holding the function that produced the answer, which is
	 *   the call site's own [calledFunction] unless the primitive produced it
	 *   by running some other function in place.
	 */
	fun useAnswer(
		answer: L2ReadBoxedOperand,
		calledFunction: L2ReadBoxedOperand? = this.calledFunction)

	/**
	 * Record that the call produces the given constant, and end the current
	 * path, if it is reachable.  No invocation remains to produce it, so no
	 * function is named as having produced it.
	 *
	 * @param constantAnswer
	 *   The call's answer.
	 */
	fun useConstantAnswer(constantAnswer: A_BasicObject)

	/**
	 * Generate the primitive's own general invocation with the given
	 * arguments, as the primitive's fallback where the code it generated in
	 * place of the call does not apply, and end the current path.  By
	 * default the fallback is never asked to generate code in place again
	 * (see [L2_INVOKE.canExpand] and [L2_RUN_INFALLIBLE_PRIMITIVE.canExpand]),
	 * so the primitive names the condition under which it falls back, as with
	 * [P_Satisfactions], for the code after the fallback to rely on.
	 *
	 * A primitive that falls back only to record what it learned about the
	 * answer from the manifest, which the argument types alone would not
	 * reveal, lets the fallback expand again, since a later regeneration may
	 * know more.
	 *
	 * @param arguments
	 *   The registers supplying the arguments.
	 * @param answerRestriction
	 *   What is known about the answer along this path, beyond the
	 *   [answerRestriction] of the call itself.
	 * @param canExpand
	 *   Whether the fallback may generate code in place of itself when the
	 *   graph is next regenerated.
	 */
	fun generateFallback(
		arguments: List<L2ReadBoxedOperand>,
		answerRestriction: TypeRestriction = anyRestriction,
		canExpand: Boolean = false)

	/**
	 * Generate the primitive's own general invocation with the given
	 * arguments, where the primitive is known to fail for them, and end the
	 * current path.  The primitive must be [Foldable], since a foldable
	 * primitive's failure recurs just as its success does: the invocation
	 * attempts the primitive again, which fails again, and runs the
	 * function's code for a failed primitive.  The invocation therefore
	 * answers only what that code answers (see
	 * [A_RawFunction.returnTypeIfPrimitiveFails]), and if that code cannot
	 * return, neither can the invocation.
	 *
	 * @param arguments
	 *   The registers supplying the arguments.
	 */
	fun generateFailureFallback(arguments: List<L2ReadBoxedOperand>)

	/**
	 * Generate the invocation of some other function with the given
	 * arguments, whose answer is the call's answer, and end the current path.
	 * That function's primitive, if it has one, is asked at once to generate
	 * code in place of the invocation, and again whenever the graph is
	 * regenerated.  The invocation reifies along the call's own reification
	 * path, since a primitive that invokes another function in its place,
	 * such as `If|if_then_else_`, does not appear as a frame of its own.
	 *
	 * Only the site of an [L2_INVOKE] can invoke another function.
	 *
	 * @param functionToCall
	 *   The register holding the function to invoke.
	 * @param arguments
	 *   The registers supplying the arguments.
	 * @param answerRestriction
	 *   What is known about the answer along this path, beyond the
	 *   [answerRestriction] of the call itself.
	 */
	fun generateGeneralFunctionInvocation(
		functionToCall: L2ReadBoxedOperand,
		arguments: List<L2ReadBoxedOperand>,
		answerRestriction: TypeRestriction = anyRestriction)

	/**
	 * Generate a restart of the given frame, with the given arguments, which
	 * ends the current path.  The frame's loop must enclose the call (see
	 * [L2GeneratorInterface.enclosingLoopHeadOf]).
	 *
	 * Only the site of an [L2_INVOKE] can restart a frame.
	 *
	 * @param frame
	 *   The [Frame] to restart: the one making the call, or one that it runs
	 *   inside.
	 * @param restartArguments
	 *   The registers supplying the arguments with which to restart it.
	 */
	fun generateRestartOfFrame(
		frame: Frame,
		restartArguments: List<L2ReadBoxedOperand>)
}
