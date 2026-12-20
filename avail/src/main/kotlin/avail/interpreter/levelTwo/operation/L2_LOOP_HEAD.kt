/*
 * L2_LOOP_HEAD.kt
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

import avail.interpreter.levelTwo.L2Instruction
import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedVectorOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedVectorOperand
import avail.interpreter.levelTwo.register.L2Register
import avail.optimizer.DeadCodeAnalyzer
import avail.optimizer.L2BasicBlock
import avail.optimizer.L2Optimizer
import avail.optimizer.jvm.JVMTranslator
import avail.optimizer.reoptimizer.L2Inliner
import avail.utility.cast

/**
 * The first instruction of the head of a loop formed by restarts of a frame
 * (see [L2BasicBlock.loopingFrame]).  It writes the frame's arguments, which
 * the loop's [L2_LOOP_ENTER] and each of its [L2_JUMP_BACK]s supply in their
 * own argument vectors, in corresponding positions.  The restriction of each
 * argument is its declared parameter type, which every supplied value
 * satisfies.  A loop head block has no phis: these writes take their place
 * for the arguments, and every other value at the head comes unchanged from
 * the loop's entry.
 *
 * When phi moves are inserted (see [L2Optimizer.insertPhiMoves]), the
 * entry and each jump back take over the writes of this instruction's
 * registers, transferring their arguments into them (see [L2LoopJump]), and
 * this instruction is replaced by one that reads those registers instead, as
 * its [carriedArguments].  It generates no code, but keeps the arguments'
 * registers and restrictions visible at the head after the graph has left
 * SSA form.
 *
 * @property arguments
 *   The [L2WriteBoxedVectorOperand] of the frame's arguments, while the graph
 *   is in SSA form, otherwise empty.
 * @property carriedArguments
 *   The [L2ReadBoxedVectorOperand] of the registers holding the frame's
 *   arguments at the head, once phi moves have been inserted, otherwise
 *   empty.
 * @constructor
 *   Create a new [L2_LOOP_HEAD].
 */
class L2_LOOP_HEAD(
	var arguments: L2WriteBoxedVectorOperand,
	var carriedArguments: L2ReadBoxedVectorOperand
): L2Instruction()
{
	/**
	 * Keep this instruction, since it defines the arguments for the whole
	 * loop, and records them at the head even when it no longer defines them.
	 */
	override val hasSideEffect get() = true

	/** The carried arguments stay where they are, so nothing is consumed. */
	override val readsThatMightDestroy get() = emptyList<L2ReadBoxedOperand>()

	/**
	 * Answer the positions of the arguments that are kept when dead code is
	 * removed, which are those whose registers at the head are really used
	 * (see [DeadCodeAnalyzer.shuffledOnlyRegisters]).  Carried arguments are
	 * always kept, since this instruction reads them.
	 *
	 * @param shuffledOnly
	 *   The registers whose values are never really used.
	 * @return
	 *   The indices of the kept arguments, in ascending order.
	 */
	fun keptIndices(shuffledOnly: Set<L2Register<*>>): List<Int> = when
	{
		arguments.elements.isEmpty() -> carriedArguments.elements.indices
			.toList()
		else -> arguments.elements.indices.filter {
			arguments.elements[it].register() !in shuffledOnly
		}
	}

	/**
	 * Answer a read of each register that this instruction writes, in order,
	 * for the [L2_LOOP_HEAD] that replaces it once phi moves have been
	 * inserted.
	 *
	 * @return
	 *   The [L2ReadBoxedOperand]s.
	 */
	fun argumentReads(): List<L2ReadBoxedOperand> = arguments.elements.map {
		L2ReadBoxedOperand(it.pickSemanticValue(), it.register())
	}

	/** Drop each argument whose register is never really used. */
	override fun withoutShuffledOnlyValues(
		shuffledOnly: Set<L2Register<*>>
	): L2Instruction?
	{
		if (arguments.elements.isEmpty()) return this
		val kept = keptIndices(shuffledOnly)
		if (kept.size == arguments.elements.size) return this
		return adoptAsSource(
			L2_LOOP_HEAD(
				L2WriteBoxedVectorOperand(
					kept.map { arguments.elements[it].clone().cast() }),
				carriedArguments.clone().cast()))
	}

	/**
	 * An embedded callee has no loop, so the loop's entry is the head's only
	 * predecessor, and each argument written here is the very value the
	 * entry supplied, along with what the caller knows about it.  Identify
	 * the two, rather than writing the argument afresh with only its declared
	 * type.  Regeneration may have given the entry's read a different synonym
	 * of the value than the one written here, so they are identified, not
	 * assumed equal.
	 */
	override fun embedIn(inliner: L2Inliner)
	{
		val entry: L2_LOOP_ENTER =
			basicBlock().predecessorEdges().single().instruction.cast()
		entry.arguments.elements.zip(arguments.elements) { argument, write ->
			inliner.identify(argument, write)
		}
	}

	override val producesAnyJvmCode get() = false

	override fun JVMTranslator.translateToJVM()
	{
		// The arguments are already in their registers.
	}

	companion object
	{
		/**
		 * Answer the [L2_LOOP_HEAD] at the start of the loop head block that
		 * the given edge leads to.
		 *
		 * @param edge
		 *   An [L2PcOperand] of an [L2_LOOP_ENTER] or an [L2_JUMP_BACK].
		 * @return
		 *   The loop head's [L2_LOOP_HEAD].
		 */
		fun of(edge: L2PcOperand): L2_LOOP_HEAD =
			edge.targetBlock().instructions().first().cast()
	}
}
