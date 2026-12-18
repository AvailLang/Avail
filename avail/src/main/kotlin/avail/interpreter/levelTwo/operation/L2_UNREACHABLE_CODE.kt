/*
 * L2_UNREACHABLE_CODE.kt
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
import avail.optimizer.L2BasicBlock
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.jvm.CheckedMethod
import avail.optimizer.jvm.CheckedMethod.Companion.staticMethod
import avail.optimizer.jvm.JVMTranslator
import avail.optimizer.jvm.ReferencedInGeneratedCode
import org.objectweb.asm.Opcodes

/**
 * This instruction should never be reached.  Stop the VM if it is.  We need the
 * instruction for dealing with labels that should never be jumped to, but still
 * need to be provided for symmetry reasons, and after calls that can't return.
 *
 * It also ends a block whose contradiction can't be propagated back past a
 * [reachability barrier][L2BasicBlock.isBehindReachabilityBarrier], such as a
 * block on the return path of a call whose result contradicts what follows.
 * The contradiction shows that the call never returns there, but not that the
 * call can't be made, so it stands in for an [L2_IMPOSSIBLE_CODE] there.
 *
 * @author Mark van Gulik &lt;mark@availlang.org&gt;
 * @author Todd L Smith &lt;todd@availlang.org&gt;
 */
class L2_UNREACHABLE_CODE(
): L2ControlFlowInstruction()
{
	override val isCold get() = true

	override val hasSideEffect get() = true

	/** This has no edges, so none of them can be impossible. */
	override fun L2GeneratorInterface.emitWithoutImpossibleEdges(
		impossible: List<L2PcOperand>
	): Unit = error("an instruction without edges has none to do without")

	/**
	 * [UnreachableCodeException] is thrown only if unreachable code is actually
	 * reached.
	 */
	class UnreachableCodeException : RuntimeException()

	override fun JVMTranslator.translateToJVM()
	{
		// :: throw throwUnreachableCodeException();
		generateCall(throwUnreachableCodeExceptionMethod)
		method.visitInsn(Opcodes.ATHROW)
	}

	companion object
	{
		/**
		 * Throw an [UnreachableCodeException], but pretend to return one to
		 * make JVM data flow analysis happy (and keep instruction count low in
		 * the generated code for `L2_UNREACHABLE_CODE`).
		 *
		 * @return
		 * Never returns, always throws `UnreachableCodeException`.
		 */
		@ReferencedInGeneratedCode
		@JvmStatic
		fun throwUnreachableCodeException(): UnreachableCodeException
		{
			throw UnreachableCodeException()
		}

		/**
		 * The [CheckedMethod] for [throwUnreachableCodeException].
		 */
		val throwUnreachableCodeExceptionMethod = staticMethod(
			::throwUnreachableCodeException)
	}
}
