/*
 * L2_FALL_BACK_TO_L1.kt
 * Copyright © 1993-2019, The Avail Foundation, LLC.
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

import avail.descriptor.representation.A_BasicObject
import avail.descriptor.representation.A_Type.Companion.returnType
import avail.descriptor.types.PrimitiveTypeDescriptor.Types.ANY
import avail.interpreter.execution.Interpreter
import avail.interpreter.execution.Interpreter.Companion.fallBackToL1Method
import avail.interpreter.levelOne.L1Chunk
import avail.interpreter.levelTwo.HiddenVariable.CURRENT_FUNCTION
import avail.interpreter.levelTwo.L2OperandType
import avail.interpreter.levelTwo.WritesHiddenVariable
import avail.interpreter.levelTwo.operand.L2IntImmediateOperand
import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedVectorOperand
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType
import avail.optimizer.L2Generator.Companion.edgeTo
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.jvm.JVMTranslator
import avail.optimizer.reoptimizer.L2Inliner
import org.objectweb.asm.Opcodes

/**
 * Fall back to the L1 [L1Chunk], continuing with the data provided for
 * reconstituting this frame for resumption.
 *
 * Since the lifetime of that dummy continuation is limited, and can't be
 * observed externally, we do something kind of sneaky.  The continuation that
 * we create has as its caller [Interpreter.theReifiedContinuation], even if
 * there are unreified frames on the JVM call stack that would reify themselves
 * if asked. Those frames will remain on the JVM call stack, ready to return or
 * reify when the [L1Chunk] says to, so all should continue to work as
 * expected.
 *
 * Note that it implicitly uses the [Interpreter.theReifiedContinuation].  The
 * frame's [function] is read explicitly, since the frame may be one embedded
 * by [L2Inliner], not the chunk's own.
 *
 * @author Mark van Gulik &lt;mark@availlang.org&gt;
 *
 * @property function
 *   The function whose frame continues running in L1.
 * @property pc
 *   The L1 program counter at which to continue.
 * @property stackp
 *   The L1 stack pointer at which to continue.
 * @property frameValues
 *   The values of the frame's slots.
 */
@WritesHiddenVariable(CURRENT_FUNCTION::class)
class L2_FALL_BACK_TO_L1(
	var function: L2ReadBoxedOperand,
	var pc: L2IntImmediateOperand,
	var stackp: L2IntImmediateOperand,
	var frameValues: L2ReadBoxedVectorOperand
) : L2ControlFlowInstruction()
{
	override val isCold: Boolean get() = true

	// Never remove this.
	override val hasSideEffect get() = true

	/**
	 * Once embedded, it continues in L1 through an
	 * [L2_INLINED_FALL_BACK_TO_L1] instead (see [embedIn]).
	 */
	override val isEmbeddable get() = true

	/**
	 * Become an [L2_INLINED_FALL_BACK_TO_L1], which continues the callee in
	 * L1, then either continues like a return or, if the L1 code reifies,
	 * reifies the caller's frame through the call site's reification path.
	 */
	override fun embedIn(inliner: L2Inliner)
	{
		val fallBack = inliner.translated(this)
		val inlinedFrame = inliner.inlinedFrame
		val resultType = inlinedFrame.code.functionType().returnType
		inliner.run {
			+L2_INLINED_FALL_BACK_TO_L1(
				fallBack.function,
				fallBack.pc,
				fallBack.stackp,
				fallBack.frameValues,
				boxedWrite(
					inlinedFrame.result(),
					restrictionForType(
						if (resultType.isBottom) ANY() else resultType)),
				edgeTo(returnBlock),
				edgeTo(reificationTarget))
		}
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
		append(" function: ${function.registerString()},")
		append(" pc: ${pc.value}, stackp: ${stackp.value},")
		append("\n\tframe data:")
		frameValues.elements.joinTo(this) { "\n\t\t" + it.registerString() }
	}

	override fun JVMTranslator.translateToJVM()
	{
		loadInterpreter()
		// :: interpreter
		load(function)
		// :: interpreter, function
		intConstant(pc.intValue)
		// :: interpreter, function, pc
		intConstant(stackp.intValue)
		// :: interpreter, function, pc, stackp
		objectArray(
			frameValues.elements,
			A_BasicObject::class.java)
		// :: interpreter, function, pc, stackp, frameValues
		generateCall(fallBackToL1Method)
		// :: return value or null
		method.visitInsn(Opcodes.ARETURN)
	}
}
