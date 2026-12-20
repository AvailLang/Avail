/*
 * L2_GET_LATEST_RETURN_VALUE.kt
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
import avail.interpreter.levelTwo.HiddenVariable.LATEST_RETURN_VALUE
import avail.interpreter.levelTwo.L2Instruction
import avail.interpreter.levelTwo.L2OperandType
import avail.interpreter.levelTwo.ReadsHiddenVariable
import avail.interpreter.levelTwo.operand.L2WriteBoxedOperand
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.jvm.JVMTranslator
import avail.optimizer.manifest.L2ValueManifest

/**
 * Ask the [Interpreter] for its [Interpreter.getLatestResult], which is how
 * functions return values.
 *
 * @author Mark van Gulik &lt;mark@availlang.org&gt;
 * @author Todd L Smith &lt;todd@availlang.org&gt;
 */
@ReadsHiddenVariable(LATEST_RETURN_VALUE::class)
class L2_GET_LATEST_RETURN_VALUE(
	var latestResult: L2WriteBoxedOperand
): L2Instruction()
{
	/**
	 * Technically, it doesn't have a side effect, but it does have a read
	 * dependency on the [Interpreter.latestResult] field.  Until we've written
	 * code to track a directed graph of dependencies between postponed
	 * instructions, this will work just fine.
	 */
	override val hasSideEffect: Boolean get() = true

	/** It receives the result of an embedded call, so it embeds as it is. */
	override val isEmbeddable get() = true

	/**
	 * Where every path here leaves an invocation that cannot return (see
	 * [L2ValueManifest.isDoomed]), no value can have been returned into the
	 * frame, so this is unreachable.
	 */
	override fun L2GeneratorInterface.emitTransformedInstruction()
	{
		if (currentManifest.isDoomed)
		{
			addUnreachableCode()
			return
		}
		+this@L2_GET_LATEST_RETURN_VALUE
	}

	override fun StringBuilder.appendToWithWarnings(
		desiredOperandTypes: Set<L2OperandType>,
		ignoreMisconnections: Boolean,
		warningStyleChange: (Boolean)->Unit)
	{
		renderPreamble()
		append(' ')
		append(latestResult.registerString())
	}

	override fun JVMTranslator.translateToJVM()
	{
		// :: target = interpreter.getLatestResult();
		loadInterpreter()
		generateCall(Interpreter.getLatestResultMethod)
		store(latestResult.register())
	}
}
