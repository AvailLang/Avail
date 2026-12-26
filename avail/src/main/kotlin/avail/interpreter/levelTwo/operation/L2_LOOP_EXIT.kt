/*
 * L2_LOOP_EXIT.kt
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
import avail.interpreter.levelTwo.L2OperandType
import avail.interpreter.levelTwo.operand.L2CommentOperand
import avail.optimizer.L2BasicBlock
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.jvm.JVMTranslator
import avail.optimizer.manifest.L2ValueManifest
import avail.optimizer.reoptimizer.L2Inliner

/**
 * Leave the innermost loop that encloses this position, as recorded by the
 * [L2BasicBlock.enclosingLoopHeads].  It generates no code.  It marks where
 * control passes from inside a loop to a place outside it, so that a restart
 * generated after it cannot jump back to the loop it left, even if the
 * looping frame's label is still known there (a label may outlive its frame,
 * and can still be restarted, but not by a jump).
 *
 * Together with [L2_LOOP_ENTER], [L2_LOOP_HEAD], and [L2_JUMP_BACK], it tells
 * a generator which loops enclose each position, however the graph's blocks
 * are later split or joined.  Leaving several loops at once takes a chain of
 * these, one per loop, innermost first.  Control that leaves the chunk, by a
 * return of its outermost frame, a reification, a freeze, or a restart of a
 * reified label, passes through none.
 *
 * Loops are left this way where an embedded callee that loops returns (see
 * [L2Inliner]), and where a restart of a frame is issued from inside loops
 * nested within that frame's own loop (see
 * [L2GeneratorInterface.generateRestartOfFrame]).
 *
 * @property comment
 *   An [L2CommentOperand] naming the code whose loop is left, for
 *   visualization.
 * @constructor
 *   Create a new [L2_LOOP_EXIT].
 */
class L2_LOOP_EXIT(
	var comment: L2CommentOperand
): L2Instruction()
{
	/**
	 * Create a new [L2_LOOP_EXIT] that leaves the innermost loop enclosing
	 * the current position of the given generator.
	 *
	 * @param generator
	 *   The [L2GeneratorInterface] about to add the new instruction.
	 */
	constructor(generator: L2GeneratorInterface) : this(
		L2CommentOperand(
			"leave loop of " + generator.currentBlock()
				.enclosingLoopHeads.last().loopingFrame!!.codeName))

	/**
	 * Keep this instruction, since the position of every exit is what tells
	 * which loops enclose the code after it.
	 */
	override val hasSideEffect get() = true

	override fun canBePostponed(manifest: L2ValueManifest): Boolean = false

	/**
	 * The code after this instruction runs outside the innermost loop, so pop
	 * it from the [L2BasicBlock.enclosingLoopHeads].
	 */
	override fun instructionWasAdded(manifest: L2ValueManifest)
	{
		super.instructionWasAdded(manifest)
		val block = basicBlock()
		assert(block.enclosingLoopHeads.isNotEmpty()) {
			"leaving a loop where none encloses ${block.name()}"
		}
		block.enclosingLoopHeads = block.enclosingLoopHeads.dropLast(1)
	}

	override fun StringBuilder.appendToWithWarnings(
		desiredOperandTypes: Set<L2OperandType>,
		ignoreMisconnections: Boolean,
		warningStyleChange: (Boolean)->Unit)
	{
		renderPreamble()
		append(' ')
		append(comment.comment)
	}

	override val producesAnyJvmCode get() = false

	override fun JVMTranslator.translateToJVM()
	{
		// Leaving a loop takes no code.
	}
}
