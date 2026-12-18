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

import avail.interpreter.levelTwo.L2Instruction
import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedVectorOperand
import avail.interpreter.levelTwo.operand.L2ReadVectorOperand
import avail.interpreter.levelTwo.register.L2Register
import avail.optimizer.L2BasicBlock
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.jvm.JVMTranslator
import avail.optimizer.manifest.L2ValueManifest
import avail.optimizer.values.L2SemanticValue
import avail.utility.cast
import avail.utility.mapToSet

/**
 * Unconditionally jump to the level two offset in my [L2PcOperand], while also
 * limiting that edge's [L2ValueManifest] to the [L2ReadVectorOperand]'s reads.
 *
 * @author Mark van Gulik &lt;mark@availlang.org&gt;
 * @author Todd L Smith &lt;todd@availlang.org&gt;
 */
class L2_JUMP_BACK(
	var target: L2PcOperand,
	var registersToKeep: L2ReadBoxedVectorOperand
): L2ControlFlowInstruction()
{
	// It jumps, which counts as a side effect.
	override val hasSideEffect get() = true

	/**
	 * A backward edge is never checked for impossibility as it is added,
	 * since the loop head it leads to has already been generated.
	 */
	override fun L2GeneratorInterface.emitWithoutImpossibleEdges(
		impossible: List<L2PcOperand>
	): Unit = error("a backward jump has no edge it can do without")

	/** A loop's jump back to its head is warm, since the loop runs again. */
	override val isWarm get() = true

	override fun instructionWasAdded(
		manifest: L2ValueManifest)
	{
		// Play the reads against the old manifest, which is then filtered.
		registersToKeep.instructionWasAdded(manifest)
		val semanticValuesToKeep = mutableSetOf<L2SemanticValue>()
		val registersToKeep = mutableSetOf<L2Register<*>>()
		this.registersToKeep.elements.forEach { read: L2ReadBoxedOperand ->
			semanticValuesToKeep.add(read.semanticValue())
			manifest.constantOrNullFor(read.semanticValue())?.let { constant ->
				// Also include any associated semantic constant, to ensure the
				// invariant of the manifest is maintained – i.e., that any
				// synonym of boxed values constrained to a constant must
				// include a semantic constant.
				semanticValuesToKeep.add(L2SemanticValue.constant(constant))
			}
			registersToKeep.add(read.register())
		}
		val edgeManifest = L2ValueManifest(manifest)
		edgeManifest.clearPostponedInstructions()
		edgeManifest.retainSemanticValues(semanticValuesToKeep)
		edgeManifest.retainRegisters(registersToKeep)
		target.instructionWasAdded(edgeManifest)
		target.forcedClampedRegisters = registersToKeep
		target.forcedClampedSemanticValues = semanticValuesToKeep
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

	override fun replaceConstantReads(
		generator: L2GeneratorInterface,
		registerToValueMap: MutableMap<L2Register<*>, L2SemanticValue>)
	{
		// Don't replace my registersToKeep with constants, since that makes it
		// too confusing to process backward jumps and doesn't add any value.
	}

	/**
	 * Don't count the [registersToKeep] as being consumed by this instruction,
	 * as they'll already be counted as consumed by the backward edge, and we
	 * don't want to unnecessarily force them to be immutable due to the two
	 * uses.
	 */
	override val readsThatMightDestroy get() = emptyList<L2ReadBoxedOperand>()

	/** Keep only what the loop head really uses. */
	override fun withoutShuffledOnlyValues(
		shuffledOnly: Set<L2Register<*>>
	): L2Instruction?
	{
		val kept = registersToKeep.elements.filter {
			it.register() !in shuffledOnly
		}
		if (kept.size == registersToKeep.elements.size) return this
		return adoptAsSource(
			L2_JUMP_BACK(
				target.clone().cast(),
				L2ReadBoxedVectorOperand(kept.map { it.clone().cast() })))
	}

	override fun JVMTranslator.translateToJVM()
	{
		// :: goto offset;
		jumpOrFallThrough(target)
	}
}
