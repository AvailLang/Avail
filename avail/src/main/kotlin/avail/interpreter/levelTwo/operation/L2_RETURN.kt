/*
 * L2_RETURN.kt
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

import avail.interpreter.execution.Interpreter
import avail.interpreter.levelTwo.Chunk
import avail.interpreter.levelTwo.L2OperandType
import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.L2SplitCondition.Companion.knownExactlyConditions
import avail.optimizer.PostPhiData
import avail.optimizer.jvm.JVMTranslator
import avail.optimizer.reoptimizer.L2Inliner
import avail.optimizer.values.Frame
import org.objectweb.asm.Opcodes

/**
 * Return from the current [Chunk] with the given return value.  The
 * value to return will be stored in [Interpreter.setLatestResult], so the
 * caller will need to look there.
 *
 * Record the running chunk's function as the
 * [Interpreter.returningFunction], so that a caller whose check of the value
 * fails can say which function produced it.  The interpreter's
 * [function][Interpreter.function] is the running chunk's whenever its code
 * runs, since each call restores it on return.
 *
 * @author Mark van Gulik &lt;mark@availlang.org&gt;
 * @author Todd L Smith &lt;todd@availlang.org&gt;
 */
class L2_RETURN(
	var returnValue: L2ReadBoxedOperand
): L2ControlFlowInstruction()
{
	override val hasSideEffect get() = true

	/**
	 * Make the result the inlined frame's [result][Frame.result], leave the
	 * callee's loop, if it has one (see [L2Inliner.leaveCalleeLoops]), and
	 * continue with the code after the call.
	 */
	override fun embedIn(inliner: L2Inliner)
	{
		inliner.move(
			inliner.translateRead(returnValue).semanticValue(),
			listOf(inliner.inlinedFrame.result()))
		inliner.leaveCalleeLoops()
		inliner.jumpTo(inliner.returnBlock)
	}

	/** This has no edges, so none of them can be impossible. */
	override fun L2GeneratorInterface.emitWithoutImpossibleEdges(
		impossible: List<L2PcOperand>
	): Unit = error("an instruction without edges has none to do without")

	override fun StringBuilder.appendToWithWarnings(
		desiredOperandTypes: Set<L2OperandType>,
		ignoreMisconnections: Boolean,
		warningStyleChange: (Boolean)->Unit)
	{
		renderPreamble()
		append(' ')
		append(returnValue.registerString())
	}

	override fun PostPhiData.interestingConditions() = buildList {
		// If other instructions have ended up in the same block as the return,
		// avoid replicaating it.  Otherwise, split it for constant returns.
		if (basicBlock().instructions().all {
			it is L2_PHI<*> || it is L2_NOP || it is L2_RETURN
		})
		{
			addAll(knownExactlyConditions(listOf(returnValue.register())))
		}
	}

	override fun JVMTranslator.translateToJVM()
	{
		// :: interpreter.returningFunction = interpreter.function;
		loadInterpreter()
		loadInterpreter()
		load(Interpreter.interpreterFunctionField)
		store(Interpreter.returningFunctionField)
		// :: return returnValue
		load(returnValue)
		method.visitInsn(Opcodes.ARETURN)
	}
}
