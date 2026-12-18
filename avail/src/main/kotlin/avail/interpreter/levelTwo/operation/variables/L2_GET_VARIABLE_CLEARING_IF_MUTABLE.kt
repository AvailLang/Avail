/*
 * L2_GET_VARIABLE_CLEARING_IF_MUTABLE.kt
 * Copyright © 1993-2024, The Avail Foundation, LLC.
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

package avail.interpreter.levelTwo.operation.variables

import avail.interpreter.execution.Interpreter
import avail.interpreter.levelTwo.L2NamedOperandType.Purpose.OFF_RAMP
import avail.interpreter.levelTwo.L2NamedOperandType.Purpose.SUCCESS
import avail.interpreter.levelTwo.L2OperandType
import avail.interpreter.levelTwo.On
import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedOperand
import avail.interpreter.levelTwo.operation.L2ControlFlowInstruction
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.jvm.JVMTranslator

/**
 * Extract the value of a variable, clearing it if the variable is still
 * mutable. If the variable is unassigned, then branch to the specified
 * [offset][Interpreter.offset].
 *
 * @author Mark van Gulik &lt;mark@availlang.org&gt;
 * @author Todd L Smith &lt;todd@availlang.org&gt;
 */
class L2_GET_VARIABLE_CLEARING_IF_MUTABLE(
	var variable: L2ReadBoxedOperand,
	@On(SUCCESS) var extractedValue: L2WriteBoxedOperand,
	@On(SUCCESS) var ifReadSucceeded: L2PcOperand,
	@On(OFF_RAMP) var ifReadFailed: L2PcOperand
) : L2ControlFlowInstruction()
{
	// Subtle. Reading from a variable can fail, so don't remove this.
	// Also it clears the variable.
	override val hasSideEffect get() = true

	/**
	 * If the read must fail, jump to [ifReadFailed], whose code performs the
	 * read in full, since the instruction neither reads nor clears the
	 * variable before failing.  Nothing else reads the variable, so a read
	 * that can't fail keeps its failure edge, leading nowhere.
	 */
	override fun L2GeneratorInterface.emitWithoutImpossibleEdges(
		impossible: List<L2PcOperand>)
	{
		if (ifReadSucceeded in impossible)
		{
			jumpTo(ifReadFailed.targetBlock())
			return
		}
		emitWithUnreachableEdges(impossible)
	}

	override fun StringBuilder.appendToWithWarnings(
		desiredOperandTypes: Set<L2OperandType>,
		ignoreMisconnections: Boolean,
		warningStyleChange: (Boolean)->Unit)
	{
		renderPreamble()
		append(' ')
		append(extractedValue.registerString())
		append(" ← ↓")
		append(variable.registerString())
		renderOperandsExcludingFields(
			desiredOperandTypes, ::variable, ::extractedValue)
	}

	/**
	 * Dissolve the read if the variable has not been created yet (see
	 * [dissolveVariableRead]), and otherwise emit it.  Not clearing a
	 * variable is always safe, since clearing only spares the value from
	 * being made immutable.
	 */
	override fun L2GeneratorInterface.emitTransformedInstruction()
	{
		if (!dissolveVariableRead(
				variable, extractedValue, ifReadSucceeded, ifReadFailed))
		{
			analyzeAndOptionallyRewrite()?.let { +it }
		}
	}

	override fun JVMTranslator.translateToJVM()
	{
		GetClearMode.ClearIfMutable.run {
			translateJvmVariableRead(
				variable,
				extractedValue,
				ifReadSucceeded = ifReadSucceeded,
				ifReadFailed = ifReadFailed)
		}
	}
}
