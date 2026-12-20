/*
 * L2_RESTART_CONTINUATION_WITH_ARGUMENTS.kt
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

import avail.descriptor.representation.A_Continuation
import avail.descriptor.representation.AvailObject
import avail.interpreter.execution.Interpreter
import avail.interpreter.levelTwo.Chunk
import avail.interpreter.levelTwo.L2OperandType
import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedVectorOperand
import avail.interpreter.primitive.controlflow.P_RestartContinuationWithArguments
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.jvm.JVMTranslator
import org.objectweb.asm.Opcodes

/**
 * Restart the given [continuation][A_Continuation], which already has the
 * correct program counter and level two offset (in case the [Chunk] is
 * still valid).  The function will start at the beginning, using the supplied
 * arguments, rather than the ones that were captured within the continuation.
 *
 * This operation does the same thing as running
 * [P_RestartContinuationWithArguments], but avoids the need for a reified
 * calling continuation.
 *
 * @author Mark van Gulik &lt;mark@availlang.org&gt;
 * @author Todd L Smith &lt;todd@availlang.org&gt;
 */
class L2_RESTART_CONTINUATION_WITH_ARGUMENTS(
	var continuationToRestart: L2ReadBoxedOperand,
	var arguments: L2ReadBoxedVectorOperand
): L2ControlFlowInstruction()
{
	override val hasSideEffect get() = true

	/** A restart replaces the running frame, disqualifying the callee. */
	override val isEmbeddable get() = false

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
		append(continuationToRestart.registerString())
		append("(")
		append(arguments.elements)
		append(")")
	}

	override fun JVMTranslator.translateToJVM()
	{
		// :: return interpreter.reifierToRestart(continuation, argsArray);
		loadInterpreter()
		// :: interpreter
		load(continuationToRestart)
		// :: interpreter, continuation
		objectArray(
			arguments.elements,
			AvailObject::class.java)
		// :: interpreter, continuation, array(arg1, arg2...)
		generateCall(Interpreter.createReifierToRestartWithArgumentsMethod)
		// :: null (as a nullable AvailObject)
		method.visitInsn(Opcodes.ARETURN)
	}
}
