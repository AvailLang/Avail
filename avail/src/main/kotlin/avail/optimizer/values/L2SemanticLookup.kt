/*
 * L2SemanticLookup.kt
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
package avail.optimizer.values

import avail.descriptor.types.FunctionTypeDescriptor.Companion.mostGeneralFunctionType
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType
import avail.interpreter.levelTwo.operation.L2_INVOKE
import avail.interpreter.levelTwo.operation.L2_LOOKUP_BY_VALUES
import avail.utility.ifZero

/**
 * A semantic value which represents the function that a call site in some
 * [Frame] looked up, and is about to invoke.  The call site is identified by
 * the calling frame and the Level One pc of the call, so the
 * [L2_LOOKUP_BY_VALUES] of a send writes it and the [L2_INVOKE] of the same
 * send reads it, whichever registers end up holding it.
 *
 * Where the lookup's dispatch logic determines the definition along some
 * path, it writes the definition's body function into this value as a
 * constant there.  That function is then also the [L2SemanticFunction] of the
 * callee's [Frame] along that path, and the two are synonyms.
 *
 * @property pc
 *   The Level One pc of the call in the [frame], which distinguishes the call
 *   sites of the frame.
 *
 * @constructor
 * Create a new `L2SemanticLookup` semantic value.
 *
 * @param frame
 *   The calling frame.
 * @param pc
 *   The Level One pc of the call in that frame.
 */
internal class L2SemanticLookup constructor(
	frame: Frame,
	val pc: Int
) : L2FrameSpecificSemanticValue(frame, pc xor 0x5D2C3A71)
{
	override fun equalsSemanticValue(other: L2SemanticValue) =
		other is L2SemanticLookup
			&& super.equalsSemanticValue(other)
			&& pc == other.pc

	override val defaultRestriction: TypeRestriction
		get() = restrictionForType(mostGeneralFunctionType)

	override fun transform(
		semanticValueTransformer:
			(L2SemanticValue) -> L2SemanticValue,
		frameTransformer: (Frame) -> Frame
	): L2SemanticValue =
		frameTransformer(frame).let { newFrame ->
			if (newFrame == frame) this else L2SemanticLookup(newFrame, pc)
		}

	override fun secondaryCompare(other: L2SemanticValue): Int
	{
		if (other !is L2SemanticLookup)
			return super.secondaryCompare(other)
		return frame.compareTo(other.frame).ifZero { pc.compareTo(other.pc) }
	}

	override fun toString(): String =
		"Lookup@$pc${if (frame.depth() == 1) "" else "[$frame]"}"
}
