/*
 * L2_ENTER_L2_CHUNK.kt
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

import avail.descriptor.representation.A_RegisterDump
import avail.descriptor.representation.AvailObject
import avail.interpreter.execution.Interpreter
import avail.interpreter.execution.Interpreter.Companion.interpreterRunChunkMethod
import avail.interpreter.levelOne.L1Chunk.DefaultEntryPoint
import avail.interpreter.levelTwo.HiddenVariable.CURRENT_CONTINUATION
import avail.interpreter.levelTwo.L2Instruction
import avail.interpreter.levelTwo.L2OperandType
import avail.interpreter.levelTwo.ReadsHiddenVariable
import avail.interpreter.levelTwo.WritesHiddenVariable
import avail.interpreter.levelTwo.operand.L2CommentOperand
import avail.interpreter.levelTwo.operand.L2IntImmediateOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedVectorOperand
import avail.interpreter.levelTwo.register.L2Register
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.jvm.JVMTranslator
import avail.optimizer.manifest.L2ValueManifest
import avail.utility.cast
import org.objectweb.asm.Label
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type

/**
 * This marks the entry point into optimized (level two) code.  At entry, the
 * arguments are expected to be in the [Interpreter.argsBuffer].  Set up fresh
 * registers for this chunk, but do not write to them yet.
 *
 * This instruction also occurs at places that a reified continuation can be
 * re-entered, such as returning into it, restarting it, or continuing it after
 * an interrupt has been handled.  In that case, the entry point is looked up
 * during JVM code generation in the [JVMTranslator.entryPointLiveInfo], and any
 * registers saved by the [L2_SAVE_ALL_AND_PC_TO_INT] into an [A_RegisterDump]
 * will be restored in the generated JVM code.
 *
 * Where a value is returned into the reified continuation, the entry point
 * itself captures it from the [Interpreter.getLatestResult], into its
 * [writeReturnedValue], and the function that returned it from the
 * [Interpreter.returningFunction], into its [writeReturningFunction].  An entry
 * point can be neither postponed nor moved, so no other instruction reads
 * those interpreter fields, and nothing has to keep such a read from drifting
 * past an invocation that would overwrite them.  Each write is optional, so
 * dead code elimination removes it when nothing reads it.
 *
 * @property entryPointOffsetInDefaultChunk
 *   The offset in the default chunk at which to resume if this chunk has
 *   become invalid, or [DefaultEntryPoint.TRANSIENT]'s offset if it cannot.
 * @property chunkEntryPointName
 *   A description of the entry point, for display.
 * @property writeReturnedValue
 *   Either empty, or a single write for the value being returned into the
 *   resumed continuation.
 * @property writeReturningFunction
 *   Either empty, or a single write for the function that returned that
 *   value, for reporting a failed check of its type.
 */
@ReadsHiddenVariable(CURRENT_CONTINUATION::class)
@WritesHiddenVariable(CURRENT_CONTINUATION::class)
class L2_ENTER_L2_CHUNK
constructor(
	var entryPointOffsetInDefaultChunk: L2IntImmediateOperand,
	var chunkEntryPointName: L2CommentOperand,
	var writeReturnedValue: L2WriteBoxedVectorOperand =
		L2WriteBoxedVectorOperand(emptyList()),
	var writeReturningFunction: L2WriteBoxedVectorOperand =
		L2WriteBoxedVectorOperand(emptyList())
): L2Instruction()
{
	init
	{
		assert(writeReturnedValue.elements.size <= 1)
		assert(writeReturningFunction.elements.size <= 1)
	}

	override val isEntryPoint get() = true

	override val hasSideEffect get() = true

	/**
	 * It resumes the chunk after an embedded call reifies, so it embeds as
	 * it is, as an entry point of the chunk embedding it.
	 */
	override val isEmbeddable get() = true

	/**
	 * Where every path here leaves an invocation that cannot return (see
	 * [L2ValueManifest.isDoomed]), no value can be returned into the frame
	 * here.  The entry point is still emitted, so the frame can be captured
	 * consistently, but without its writes, and followed by unreachable code.
	 */
	override fun L2GeneratorInterface.emitTransformedInstruction()
	{
		if (currentManifest.isDoomed
			&& writeReturnedValue.elements.isNotEmpty())
		{
			+L2_ENTER_L2_CHUNK(
				entryPointOffsetInDefaultChunk.clone().cast(),
				chunkEntryPointName.clone().cast())
			addUnreachableCode()
			return
		}
		+this@L2_ENTER_L2_CHUNK
	}

	/** Stop capturing what was returned if it's never really used. */
	override fun withoutShuffledOnlyValues(
		shuffledOnly: Set<L2Register<*>>
	): L2Instruction?
	{
		fun L2WriteBoxedVectorOperand.used() =
			L2WriteBoxedVectorOperand(
				elements
					.filter { it.register() !in shuffledOnly }
					.map { it.clone().cast() })
		if ((writeReturnedValue.elements + writeReturningFunction.elements)
			.none { it.register() in shuffledOnly })
		{
			return this
		}
		return adoptAsSource(
			L2_ENTER_L2_CHUNK(
				entryPointOffsetInDefaultChunk.clone().cast(),
				chunkEntryPointName.clone().cast(),
				writeReturnedValue.used(),
				writeReturningFunction.used()))
	}

	override fun StringBuilder.appendToWithWarnings(
		desiredOperandTypes: Set<L2OperandType>,
		ignoreMisconnections: Boolean,
		warningStyleChange: (Boolean)->Unit)
	{
		renderPreamble()
		writeReturnedValue.elements.forEach { write ->
			append("\n\t")
			append(write.registerString())
			append(" = returned value")
		}
		writeReturningFunction.elements.forEach { write ->
			append("\n\t")
			append(write.registerString())
			append(" = returning function")
		}
	}

	override fun JVMTranslator.translateToJVM()
	{
		// Skip the validity check for transient entry points, which can't
		// become invalid during their lifetimes.
		if (entryPointOffsetInDefaultChunk.intValue !=
			DefaultEntryPoint.TRANSIENT.offset)
		{
			// :: if (checkValidity()) {
			loadInterpreter()
			intConstant(entryPointOffsetInDefaultChunk.intValue)
			generateCall(Interpreter.checkValidityMethod)
			val isValidLabel = Label()
			method.visitJumpInsn(Opcodes.IFNE, isValidLabel)
			// ::    return interpreter.runChunk()
			loadInterpreter()
			generateCall(interpreterRunChunkMethod)
			method.visitInsn(Opcodes.ARETURN)

			// Happy path, chunk is still valid.
			method.visitLabel(isValidLabel)
		}

		// Extract register values that were saved in a register dump by the
		// corresponding L2_SAVE_ALL_AND_PC_TO_INT instruction, which nicely set
		// up for us the lists of registers that were saved.  The interpreter
		// should have extracted the registerDump for us already.
		entryPointLiveInfo[offset]?.let { layout ->
			if (!layout.isEmpty)
			{
				// Extract the register dump from the current continuation.
				loadInterpreter()
				// :: [interpreter]
				generateCall(Interpreter.getReifiedContinuationMethod)
				// :: [continuation]
				generateCall(AvailObject.registerDumpMethod)
				// :: [registerDump]
				restoreRegistersFromDump(layout)
				// :: []
			}
		}
		// :: interpreter.popContinuation();
		loadInterpreter()
		// :: [interpreter]
		generateCall(Interpreter.popContinuationMethod)
		// :: [poppedContinuation]
		method.visitInsn(Opcodes.POP)
		// :: []
		writeReturnedValue.elements.forEach { write ->
			// :: register = interpreter.getLatestResult();
			loadInterpreter()
			generateCall(Interpreter.getLatestResultMethod)
			store(write.register())
		}
		writeReturningFunction.elements.forEach { write ->
			// :: register = interpreter.returningFunction;
			loadInterpreter()
			load(Interpreter.returningFunctionField)
			method.visitTypeInsn(
				Opcodes.CHECKCAST,
				Type.getInternalName(AvailObject::class.java))
			store(write.register())
		}
	}
}
