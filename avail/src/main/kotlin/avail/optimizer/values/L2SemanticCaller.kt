/*
 * L2SemanticCaller.kt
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
package avail.optimizer.values

import avail.descriptor.representation.NilDescriptor.Companion.nil
import avail.descriptor.types.PrimitiveTypeDescriptor.Types
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType

/**
 * A semantic value which represents the fully reified caller of the current
 * [Frame].  When the frame is inlined into another, its caller is the parent
 * frame stopped at the call site, not the parent frame's [L2SemanticLabel],
 * which names the parent's invocation from its start.
 *
 * @author Mark van Gulik &lt;mark@availlang.org&gt;
 *
 * @constructor
 * Create a new `L2SemanticCaller` semantic value.
 *
 * @param frame
 *   The frame for which this represents the reified caller.
 */
internal class L2SemanticCaller constructor(frame: Frame)
	: L2FrameSpecificSemanticValue(frame, 0x5A9556AA)
{
	override fun equalsSemanticValue(other: L2SemanticValue): Boolean =
		other is L2SemanticCaller && super.equalsSemanticValue(other)

	/** A restart keeps the looping frame's caller. */
	override fun isInvariantWhileLooping(loopingFrame: Frame): Boolean =
		frame == loopingFrame || super.isInvariantWhileLooping(loopingFrame)

	override fun transform(
		semanticValueTransformer:
			(L2SemanticValue) -> L2SemanticValue,
		frameTransformer: (Frame) -> Frame
	): L2SemanticValue =
		frameTransformer(frame).let { newFrame ->
			if (newFrame == frame) this else L2SemanticCaller(newFrame)
		}

	/**
	 * Even though it might actually be [nil] for the topmost continuation, we
	 * won't be doing any code analysis that examines the caller, so it's fine.
	 * This is more about inlining a frame within another known one.
	 */
	override val defaultRestriction: TypeRestriction
		get() = continuationRestriction

	override val primaryVisualSortKey get() = PrimaryVisualSortKey.CALLER

	override fun toString(): String =
		"ReifiedCaller${if (frame.depth() == 1) "" else "[of $frame]"}"

	companion object
	{
		/** The default restriction for continuations. */
		private val continuationRestriction =
			restrictionForType(Types.CONTINUATION())
	}
}
