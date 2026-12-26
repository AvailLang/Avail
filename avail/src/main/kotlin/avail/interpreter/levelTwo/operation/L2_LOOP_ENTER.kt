/*
 * L2_LOOP_ENTER.kt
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

import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedVectorOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedVectorOperand
import avail.interpreter.levelTwo.register.RegisterKind
import avail.optimizer.L2BasicBlock
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.manifest.L2ValueManifest
import avail.optimizer.values.L2SemanticPrimitiveInvocation
import avail.optimizer.values.L2SemanticValue
import avail.utility.cast

/**
 * Enter the loop formed by restarts of a frame, jumping to the loop's head
 * with the frame's initial arguments.  The head is an [L2BasicBlock] whose
 * [loopingFrame][L2BasicBlock.loopingFrame] is that frame, and it begins with
 * an [L2_LOOP_HEAD], which writes the arguments afresh.  Each restart of the
 * frame is an [L2_JUMP_BACK] to the same head, supplying new arguments.  The
 * three instructions' argument vectors correspond positionally, and together
 * they take the place of phis at the head (see [L2LoopJump]).
 *
 * The edge into the head keeps only the values that stay the same while the
 * frame loops (see [L2SemanticValue.isInvariantWhileLooping]): the values of
 * the frame's slots, of frames inside it, and anything computed from them
 * are dropped, and the head starts with the rest, in the same registers.
 * Every jump back supplies those same registers, which the loop's entry
 * dominates, so the head needs no phis for them.  Once phi moves have been
 * inserted, the edge keeps the head's registers of the arguments as well,
 * and nothing else of the looping frame, so that the registers that held the
 * initial arguments are not live in the loop.
 *
 * A value may be only postponed when the loop is entered, as when a caller
 * closes a function that it passes into an embedded callee's loop.  Its
 * postponed instruction is forced before the entry (see [aboutToAdd]), so
 * that it isn't computed again on every pass, unless the value is a constant
 * or a primitive invocation, which the edge into the head keeps postponed.
 *
 * @constructor
 *   Create a new [L2_LOOP_ENTER].
 * @param target
 *   The [L2PcOperand] leading to the loop's head.
 * @param arguments
 *   The [L2ReadBoxedVectorOperand] of the frame's initial arguments.
 * @param headArguments
 *   The [L2WriteBoxedVectorOperand] of the head's registers that receive the
 *   [arguments], once phi moves have been inserted, otherwise empty.
 */
class L2_LOOP_ENTER(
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
	) = L2_LOOP_ENTER(target, arguments, headArguments)

	/**
	 * Besides producing the arguments, force each postponed instruction, so
	 * that its value is in a register that dominates the loop, rather than
	 * postponed into it, where it would be computed again on every pass.
	 * Each is forced only in the [RegisterKind] it was postponed in; no other
	 * representation is made for the loop's sake.
	 *
	 * A postponed instruction is left alone if its synonym includes a
	 * semantic constant (see [L2SemanticValue.constant]) or an
	 * [L2SemanticPrimitiveInvocation], since either one says how to produce
	 * the value again wherever it's needed.
	 */
	override fun aboutToAdd(generator: L2GeneratorInterface): Boolean
	{
		if (!super.aboutToAdd(generator)) return false
		if (!generator.currentManifest.caresAboutSemanticValues) return true
		// Forcing one instruction may force others, so recheck each.
		generator.currentManifest.allPostponedInstructions().forEach {
			(instruction, synonym) ->
			val members = synonym.semanticValues()
			if (members.any {
					it.constant !== null
						|| it is L2SemanticPrimitiveInvocation
				})
			{
				return@forEach
			}
			val semanticValue = members.first()
			val kind: RegisterKind<*> = instruction.writeOperands.single().kind
			if (!generator.currentlyReachable()) return false
			generator.currentManifest
				.postponedInstructionFor(semanticValue, kind.cast())
				?: return@forEach
			generator.forceTranslationForRead(semanticValue, kind.cast())
		}
		return generator.currentlyReachable()
	}

	/**
	 * The edge into the loop decides whether this instruction can be
	 * reached, so an entry along an impossible edge becomes impossible code
	 * instead.
	 */
	override fun L2GeneratorInterface.emitWithoutImpossibleEdges(
		impossible: List<L2PcOperand>
	): Unit = error("a loop entry has no edge it can do without")

	override fun instructionWasAdded(
		manifest: L2ValueManifest)
	{
		arguments.instructionWasAdded(manifest)
		headArguments.instructionWasAdded(manifest)
		val loopingFrame = target.targetBlock().loopingFrame!!
		val edgeManifest = L2ValueManifest(manifest)
		val invariants = edgeManifest.liveOrPostponedSemanticValues()
			.filterTo(mutableSetOf()) {
				it.isInvariantWhileLooping(loopingFrame)
			}
		// A constant needs no register, so don't carry one around the loop.
		val invariantRegisters = L2ValueManifest(edgeManifest)
			.apply {
				retainSemanticValues(
					invariants.filterTo(mutableSetOf()) {
						restrictionFor(it).constantOrNull === null
					})
			}
			.allRegistersForChecking
		// Once phi moves have been inserted, the head's registers of the
		// arguments are written here instead of by the head.  Record them as
		// the head's writes would be: afresh, with the head's restrictions,
		// and synonymous with nothing that was known only on entry, since
		// each jump back supplies other values.  A head register may hold an
		// invariant on entry, so it must not carry that invariant in.
		edgeManifest.retainSemanticValues(invariants)
		edgeManifest.retainRegisters(
			invariantRegisters - headArguments.registers().toSet())
		headArguments.elements.forEach(edgeManifest::recordDefinition)
		target.instructionWasAdded(edgeManifest)
	}
}
