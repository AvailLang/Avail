/*
 * L2LoopJump.kt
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
import avail.interpreter.levelTwo.operand.L2WriteBoxedOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedVectorOperand
import avail.interpreter.levelTwo.register.L2Register
import avail.optimizer.L2BasicBlock
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.L2Optimizer
import avail.optimizer.L2RegisterColorer
import avail.optimizer.jvm.JVMTranslator
import avail.optimizer.manifest.L2ValueManifest
import avail.optimizer.values.L2SemanticValue
import avail.utility.cast
import avail.utility.mapToSet

/**
 * A jump to the head of a loop formed by restarts of a frame, supplying the
 * frame's arguments: either the loop's entry, an [L2_LOOP_ENTER], or one of
 * its restarts, an [L2_JUMP_BACK].  The head begins with an [L2_LOOP_HEAD],
 * whose argument vector corresponds positionally with this instruction's
 * [arguments].
 *
 * While the graph is in SSA form, the [L2_LOOP_HEAD] writes the arguments,
 * and the [headArguments] are empty.  When phi moves are inserted (see
 * [L2Optimizer.insertPhiMoves]), this instruction takes over those writes as
 * its [headArguments], transferring every argument into its register at the
 * head at once, as a parallel move.  The arguments of one iteration end their
 * lives here, as the registers of the next iteration begin theirs, so
 * register coloring sees no interference between an argument and the head
 * register it is transferred into, and may give them the same color, which
 * elides the transfer ([sourceOfMoveToRegister]).  The rest are transferred
 * through the JVM operand stack ([JVMTranslator.transferPairwise]), so a
 * register of the head may supply another even while it is itself being
 * replaced, as when two arguments trade places, with no temporary register
 * and no ordering of moves.
 *
 * @property target
 *   The [L2PcOperand] leading to the loop's head.
 * @property arguments
 *   The [L2ReadBoxedVectorOperand] of the arguments with which to start the
 *   next iteration of the loop.
 * @property headArguments
 *   The [L2WriteBoxedVectorOperand] of the head's registers that receive the
 *   [arguments], once phi moves have been inserted, otherwise empty.
 * @constructor
 *   Create a new jump to a loop's head.
 */
abstract class L2LoopJump(
	var target: L2PcOperand,
	var arguments: L2ReadBoxedVectorOperand,
	var headArguments: L2WriteBoxedVectorOperand
): L2ControlFlowInstruction()
{
	/** It jumps, which counts as a side effect. */
	override val hasSideEffect get() = true

	/**
	 * Record this instruction without narrowing its operands to what the
	 * manifest knows here.  The [headArguments] are written by every jump to
	 * the head, so what one jump knows about its arguments must not narrow
	 * them.  A loop entered with a constant would otherwise make that constant
	 * the head's argument on every iteration.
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
			manifest.removeRegisters(writeOperands.mapToSet { it.register() })
		}
		basicBlock().postPhiData = manifest.extractPostPhiData()
		instructionWasAdded(manifest)
	}

	/**
	 * Answer a new instruction of the same kind as the receiver, with the
	 * given operands.
	 *
	 * @param target
	 *   The [L2PcOperand] leading to the loop's head.
	 * @param arguments
	 *   The [L2ReadBoxedVectorOperand] of the arguments.
	 * @param headArguments
	 *   The [L2WriteBoxedVectorOperand] of the head's registers that receive
	 *   them, or an empty vector.
	 * @return
	 *   The new [L2LoopJump].
	 */
	abstract fun copyWith(
		target: L2PcOperand,
		arguments: L2ReadBoxedVectorOperand,
		headArguments: L2WriteBoxedVectorOperand
	): L2LoopJump

	/**
	 * Answer each argument paired with the head's register that receives it,
	 * omitting any that already occupies that register, so that nothing need
	 * be transferred.  Before register coloring, only a register supplying
	 * itself is omitted.  While the graph is in SSA form, there are none.
	 */
	private val transfers:
			List<Pair<L2ReadBoxedOperand, L2WriteBoxedOperand>>
		get() = arguments.elements.zip(headArguments.elements)
			.filter { (read, write) ->
				val source = read.register()
				val destination = write.register()
				source !== destination
					&& (source.finalIndex == -1
						|| source.finalIndex != destination.finalIndex)
			}

	/**
	 * Don't replace the arguments with constants, which would leave a
	 * register of the head with nothing to transfer into it, and would not
	 * add any value.
	 */
	override fun replaceConstantReads(
		generator: L2GeneratorInterface,
		registerToValueMap: MutableMap<L2Register<*>, L2SemanticValue>)
	{
		// Leave the arguments alone.
	}

	/**
	 * An argument that is transferred to another register may then be held
	 * in two registers, or in a head register while another use of it
	 * follows, so it is treated as consumed, just as the source of an
	 * [L2_MOVE] is.  An argument already in its head register is merely
	 * passed through, and is not consumed.
	 */
	override val readsThatMightDestroy: List<L2ReadBoxedOperand>
		get() = transfers.map { it.first }

	/**
	 * Each register of the head receives the argument in the same position,
	 * as though by a move, which [L2RegisterColorer] may coalesce.
	 */
	override fun sourceOfMoveToRegister(
		destinationRegister: L2Register<*>
	): L2Register<*>?
	{
		val index = headArguments.registers().indexOf(destinationRegister)
		assert(index != -1)
		return arguments.elements[index].register()
	}

	/**
	 * Keep only the arguments whose registers at the loop's head are really
	 * used (see [L2_LOOP_HEAD.keptIndices]), along with the head registers
	 * that receive them.
	 */
	override fun withoutShuffledOnlyValues(
		shuffledOnly: Set<L2Register<*>>
	): L2Instruction?
	{
		val kept = L2_LOOP_HEAD.of(target).keptIndices(shuffledOnly)
		if (kept.size == arguments.elements.size) return this
		val keptHeadArguments: List<L2WriteBoxedOperand> = when
		{
			headArguments.elements.isEmpty() -> emptyList()
			else -> kept.map { headArguments.elements[it].clone().cast() }
		}
		return adoptAsSource(
			copyWith(
				target.clone().cast(),
				L2ReadBoxedVectorOperand(
					kept.map { arguments.elements[it].clone().cast() }),
				L2WriteBoxedVectorOperand(keptHeadArguments)))
	}

	override val producesAnyJvmCode: Boolean
		get() = transfers.isNotEmpty()
			|| offset == -1
			|| target.offset() != offset

	override fun JVMTranslator.translateToJVM()
	{
		transferPairwise(arguments.registers(), headArguments.registers())
		// :: goto offset;
		jumpOrFallThrough(target)
	}
}
