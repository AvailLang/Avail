/*
 * L2ConditionalJump.kt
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
import avail.interpreter.levelTwo.NonOperandField
import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.jvm.JVMTranslator
import avail.optimizer.manifest.L2ValueManifest

/**
 * Jump to `"if satisfied"` if some condition is met, otherwise jump to
 * `"if unsatisfied"`.
 *
 * @author Mark van Gulik &lt;mark@availlang.org&gt;
 * @author Todd L Smith &lt;todd@availlang.org&gt;
 *
 * @constructor
 * Protect the constructor so the subclasses can maintain a fly-weight
 * pattern (or arguably a singleton).
 *
 * By convention, there are always 2 [targetEdges], the first of which is the
 * "taken" branch, and the second of which is the "not taken" branch.
 */
abstract class L2ConditionalJump : L2ControlFlowInstruction()
{
	/**
	 * A copy of the manifest just before this branch, captured when the
	 * instruction is added to its block, or `null` before then.  If every
	 * target edge turns out to lead to the same block through blocks holding
	 * only a jump, the branch can be replaced by a jump to that block, and this
	 * is what that jump's edge knows.  The edges' own manifests won't do, since
	 * each records its own outcome of the test, which no longer holds once the
	 * test is gone.
	 */
	@NonOperandField
	var preBranchManifest: L2ValueManifest? = null
		private set

	/**
	 * Answer a clone of this instruction, with its own copy of the
	 * [preBranchManifest], since a manifest is mutable.
	 *
	 * @return
	 *   The clone.
	 */
	override fun clone(): L2Instruction =
		super.clone().also { clone ->
			clone as L2ConditionalJump
			clone.preBranchManifest = preBranchManifest?.let {
				L2ValueManifest(it)
			}
		}

	override fun makeOperandsShared()
	{
		super.makeOperandsShared()
		preBranchManifest?.makeAllShared()
	}

	override fun justAdded(manifest: L2ValueManifest)
	{
		preBranchManifest = L2ValueManifest(manifest)
		super.justAdded(manifest)
	}

	override fun instructionWasAdded(
		manifest: L2ValueManifest)
	{
		super.instructionWasAdded(manifest)
		targetEdges.forEach(L2PcOperand::installCounter)
	}

	/** This instruction jumps, which counts as a side effect. */
	override val hasSideEffect: Boolean get() = true

	/**
	 * A test with only one possible outcome reduces to an [L2_JUMP] along the
	 * edge for that outcome.  A test with more than two outcomes overrides
	 * this to drop just the impossible ones.
	 */
	override fun L2GeneratorInterface.emitWithoutImpossibleEdges(
		impossible: List<L2PcOperand>)
	{
		+L2_JUMP(targetEdges.single { it !in impossible })
	}

	companion object
	{
		/**
		 * Emit a conditional branch, including an increment for the counters
		 * along each path.
		 *
		 * @receiver
		 *   The [JVMTranslator] controlling code generation.
		 * @param instruction
		 *   The [L2Instruction] causing this code generation.
		 * @param opcode
		 *   The Java bytecode to emit for the branch instruction.
		 * @param conditionHolds
		 *   Where to jump if the condition holds.
		 * @param conditionDoesNotHold
		 *   Where to jump if the condition does not hold.
		 */
		@JvmStatic
		protected fun JVMTranslator.emitBranch(
			instruction: L2Instruction,
			opcode: Int,
			conditionHolds: L2PcOperand,
			conditionDoesNotHold: L2PcOperand)
		{
			branch(
				instruction,
				opcode,
				conditionHolds,
				conditionDoesNotHold,
				conditionHolds.counter!!,
				conditionDoesNotHold.counter!!)
		}
	}
}
