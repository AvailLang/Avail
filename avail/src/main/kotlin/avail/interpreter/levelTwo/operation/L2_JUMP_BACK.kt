/*
 * L2_JUMP_BACK.kt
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

import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedVectorOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedVectorOperand
import avail.optimizer.L2BasicBlock
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.L2RegisterColorer
import avail.optimizer.manifest.L2ValueManifest
import avail.utility.mapToSet

/**
 * Restart a looping frame, jumping back to its loop's head with new
 * arguments.  The loop was entered by an [L2_LOOP_ENTER], and its head begins
 * with an [L2_LOOP_HEAD], whose argument vector corresponds positionally with
 * this instruction's [arguments] (see [L2LoopJump]).
 *
 * The edge's [L2ValueManifest] is the one the head started with, which holds
 * just the values that stay the same while the frame loops, in the registers
 * that held them when the loop was entered.  Those registers dominate the
 * loop, so this edge supplies them unchanged, and the head needs no phis.
 * The edge's clamped registers and semantic values are that manifest's, so
 * that liveness need not iterate around the loop.
 *
 * @constructor
 *   Create a new [L2_JUMP_BACK].
 * @param target
 *   The backward [L2PcOperand] leading to the loop's head.
 * @param arguments
 *   The [L2ReadBoxedVectorOperand] of the arguments with which to restart the
 *   frame.
 * @param headArguments
 *   The [L2WriteBoxedVectorOperand] of the head's registers that receive the
 *   [arguments], once phi moves have been inserted, otherwise empty.
 * @author Mark van Gulik &lt;mark@availlang.org&gt;
 * @author Todd L Smith &lt;todd@availlang.org&gt;
 */
class L2_JUMP_BACK(
	target: L2PcOperand,
	arguments: L2ReadBoxedVectorOperand,
	headArguments: L2WriteBoxedVectorOperand =
		L2WriteBoxedVectorOperand(emptyList())
): L2LoopJump(target, arguments, headArguments)
{
	override fun copyWith(
		target: L2PcOperand,
		arguments: L2ReadBoxedVectorOperand,
		headArguments: L2WriteBoxedVectorOperand
	) = L2_JUMP_BACK(target, arguments, headArguments)

	/**
	 * A backward edge is never checked for impossibility as it is added,
	 * since the loop head it leads to has already been generated.
	 */
	override fun L2GeneratorInterface.emitWithoutImpossibleEdges(
		impossible: List<L2PcOperand>
	): Unit = error("a backward jump has no edge it can do without")

	/** A loop's jump back to its head is warm, since the loop runs again. */
	override val isWarm get() = true

	/**
	 * Coalescing a register of the head with the argument it receives here
	 * saves a transfer on every iteration of the loop, while coalescing it
	 * with the argument the [L2_LOOP_ENTER] supplies saves one only on entry,
	 * so [L2RegisterColorer] considers these pairings first.
	 */
	override val moveCoalescingPriority get() = 1

	override fun instructionWasAdded(
		manifest: L2ValueManifest)
	{
		arguments.instructionWasAdded(manifest)
		headArguments.instructionWasAdded(manifest)
		val entry = target.targetBlock().predecessorEdges().single {
			!it.isBackward
		}
		val edgeManifest = L2ValueManifest(entry.manifest())
		target.instructionWasAdded(edgeManifest)
		target.forcedClampedRegisters = edgeManifest.allRegistersForChecking
		target.forcedClampedSemanticValues =
			edgeManifest.allSemanticValuesForChecking
	}

	/**
	 * This instruction was just added to its [L2BasicBlock].
	 *
	 * @param manifest
	 *   The [L2ValueManifest] that is active where this instruction was just
	 *   added to its [L2BasicBlock].
	 */
	override fun justAdded(manifest: L2ValueManifest)
	{
		operands.forEach { it.setInstruction(this) }
		if (manifest.hasEliminatedPhis)
		{
			// Remove register definitions for any registers that are about to
			// be overwritten by this instruction.
			val registersToBeOverwritten =
				writeOperands.mapToSet { it.register() }
			manifest.removeRegisters(registersToBeOverwritten)
		}
		basicBlock().postPhiData = manifest.extractPostPhiData()
		instructionWasAdded(manifest)
		// Don't do any other post-adjustment of the manifest.
	}
}
