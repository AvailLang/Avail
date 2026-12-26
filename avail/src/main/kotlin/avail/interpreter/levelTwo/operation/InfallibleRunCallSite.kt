/*
 * InfallibleRunCallSite.kt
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

import avail.descriptor.representation.A_BasicObject
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedVectorOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedOperand
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.primitive.Primitive
import avail.optimizer.L2BasicBlock
import avail.optimizer.L2CallSite
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.values.Frame

/**
 * The [L2CallSite] of an [L2_RUN_INFALLIBLE_PRIMITIVE] whose [Primitive] is
 * generating code in place of the run during regeneration.  The run cannot
 * fail or reify, and has no function, so its answer needs no check and is
 * attributed to no function.  Each path that completes the run writes the
 * answer to the run's [result] and continues at the [success] block, where
 * the paths converge, and from which [finish] lets generation continue past
 * the run.
 *
 * Since the run has no function, a primitive cannot invoke another function
 * or restart a frame in its place; asking to is a programming error.  Its
 * fallback is a run of the primitive itself, which by default may not
 * generate code in its place again (see
 * [L2_RUN_INFALLIBLE_PRIMITIVE.canExpand]).
 *
 * @property generator
 *   The generator regenerating the graph.
 * @property primitive
 *   The [Primitive] that the run runs.
 * @property result
 *   The run's write of its result.
 * @constructor
 * Create the call site, and the block in which its paths converge.
 */
internal class InfallibleRunCallSite(
	override val generator: L2GeneratorInterface,
	private val primitive: Primitive,
	private val result: L2WriteBoxedOperand
) : L2CallSite
{
	/** The block at which the paths that complete the run converge. */
	private val success: L2BasicBlock =
		generator.createBasicBlock("after ${primitive.name}")

	/** A run has no function. */
	override val calledFunction: L2ReadBoxedOperand? get() = null

	/** What the run promises about its answer, as its result says. */
	override val answerRestriction: TypeRestriction
		get() = result.restriction()

	/** A run cannot fail. */
	override val cannotFail: Boolean get() = true

	override fun useAnswer(
		answer: L2ReadBoxedOperand,
		calledFunction: L2ReadBoxedOperand?
	) = generator.run {
		if (answer.type.isBottom)
		{
			// The VM says the answer cannot actually be produced.
			addUnreachableCode()
			return@run
		}
		// The run's result promises its restriction, which the answer meets.
		val destinations = result.semanticValues()
		move(answer.semanticValue(), destinations)
		currentManifest.updateRestriction(destinations.first()) {
			intersection(result.restriction())
		}
		jumpTo(success)
	}

	override fun useConstantAnswer(constantAnswer: A_BasicObject) =
		generator.run {
			if (!currentlyReachable()) return@run
			moveConstant(constantAnswer, result.semanticValues())
			jumpTo(success)
		}

	override fun generateFallback(
		arguments: List<L2ReadBoxedOperand>,
		answerRestriction: TypeRestriction,
		canExpand: Boolean
	) = generator.run {
		+L2_RUN_INFALLIBLE_PRIMITIVE(
			primitive,
			L2ReadBoxedVectorOperand(arguments),
			boxedWrite(
				result.semanticValues(),
				result.restriction().intersection(answerRestriction)),
			canExpand)
		jumpTo(success)
	}

	override fun generateFailureFallback(
		arguments: List<L2ReadBoxedOperand>
	): Unit = error("the run of '${primitive.name}' cannot fail")

	override fun generateGeneralFunctionInvocation(
		functionToCall: L2ReadBoxedOperand,
		arguments: List<L2ReadBoxedOperand>,
		answerRestriction: TypeRestriction
	): Unit = error(
		"the run of '${primitive.name}' cannot invoke another function")

	override fun generateRestartOfFrame(
		frame: Frame,
		restartArguments: List<L2ReadBoxedOperand>
	): Unit = error(
		"the run of '${primitive.name}' cannot restart a frame")

	/**
	 * Continue generation where the paths that completed the run converge.
	 * If no path completed it, the generator is left unreachable.
	 */
	fun finish() = generator.startBlock(success)
}
