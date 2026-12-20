/*
 * L2SemanticPrimitiveInvocation.kt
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

import avail.descriptor.representation.A_Type.Companion.returnType
import avail.descriptor.representation.AvailObject
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType
import avail.interpreter.primitive.Primitive
import avail.interpreter.primitive.Stable
import avail.interpreter.primitive.general.P_ExtractTagOrdinal
import avail.optimizer.ValueClass
import avail.optimizer.manifest.L2ValueManifest
import avail.utility.cast

/**
 * An [L2SemanticValue] which represents the result produced by a [Primitive]
 * when supplied a list of argument [L2SemanticValue]s.  The primitive must be
 * stable (same result), pure (no side-effects), and successful for the supplied
 * arguments.
 *
 * @author Mark van Gulik &lt;mark@availlang.org&gt;
 * @author Todd L Smith &lt;todd@availlang.org&gt;
 *
 * Only a [Stable] primitive can be named this way, since equivalent
 * invocations share one result.  The constructor is private, and the only way
 * to create one is the companion's [invoke][Companion.invoke], whose type
 * parameter is bounded by both [Primitive] and [Stable].
 *
 * @property primitive
 *   The [Stable] [Primitive] whose invocation is being represented.
 * @property argumentSemanticValues
 *   The [List] of [L2SemanticValue]s that represent the arguments to the
 *   invocation of the primitive.
 *
 * @constructor
 * Create a new `L2SemanticPrimitiveInvocation` semantic value.
 *
 * @param primitive
 *   The stable primitive whose invocation is being represented.
 * @param argumentSemanticValues
 *   The semantic values supplied as arguments.
 */
class L2SemanticPrimitiveInvocation
private constructor(
	val primitive: Primitive,
	val argumentSemanticValues: List<L2SemanticValue>
) : L2SemanticValue(computeHash(primitive, argumentSemanticValues))
{
	override fun equalsSemanticValue(other: L2SemanticValue) =
		(other is L2SemanticPrimitiveInvocation
			&& primitive === other.primitive
			&& argumentSemanticValues == other.argumentSemanticValues)

	override fun toString(): String = primitive.printSemanticInvocation(this)

	/** An invocation is invariant if all of its arguments are. */
	override fun isInvariantWhileLooping(loopingFrame: Frame): Boolean =
		argumentSemanticValues.all {
			it.isInvariantWhileLooping(loopingFrame)
		}

	override fun transform(
		semanticValueTransformer:
			(L2SemanticValue) -> L2SemanticValue,
		frameTransformer: (Frame) -> Frame
	): L2SemanticValue
	{
		val numArgs = argumentSemanticValues.size
		val newArguments = argumentSemanticValues.mapTo(mutableListOf()) {
			it.transform(semanticValueTransformer, frameTransformer)
		}
		if ((0 until numArgs)
				.all { newArguments[it] == argumentSemanticValues[it] })
		{
			return this
		}
		// The primitive was proven stable when this invocation was created.
		return L2SemanticPrimitiveInvocation(primitive, newArguments.cast())
	}

	override fun makeShared()
	{
		argumentSemanticValues.forEach(L2SemanticValue::makeShared)
	}

	override val defaultRestriction: TypeRestriction
		get() = primitive.defaultRestrictionFor(argumentSemanticValues)

	override val primaryVisualSortKey get() =
		PrimaryVisualSortKey.PRIMITIVE_INVOCATION

	override fun recordUsesIn(
		manifest: L2ValueManifest,
		valueClass: ValueClass
	) = manifest.recordInvocationUse(this, valueClass)

	override val isExtractTag: Boolean
		get() = primitive == P_ExtractTagOrdinal

	override fun requiresParentheses(): Boolean =
		primitive.semanticInfixOperatorString !== null

	companion object
	{
		/**
		 * Create a semantic value representing the result of invoking the
		 * given stable primitive with the given argument semantic values.
		 *
		 * @param primitive
		 *   The primitive whose invocation is being represented, which must
		 *   be both a [Primitive] and [Stable].
		 * @param argumentSemanticValues
		 *   The semantic values supplied as arguments.
		 * @return
		 *   The new [L2SemanticPrimitiveInvocation].
		 */
		operator fun <P> invoke(
			primitive: P,
			argumentSemanticValues: List<L2SemanticValue>
		): L2SemanticPrimitiveInvocation
			where
				P: Primitive,
				P: Stable
		{
			return L2SemanticPrimitiveInvocation(
				primitive, argumentSemanticValues)
		}

		/**
		 * Compute the permanent hash for this semantic value.
		 *
		 * @param primitive
		 *   The primitive that was invoked.
		 * @param argumentSemanticValues
		 *   The semantic values of arguments that were supplied to the
		 *   primitive.
		 * @return
		 *   A hash of the inputs.
		 */
		private fun computeHash(
			primitive: Primitive,
			argumentSemanticValues: List<L2SemanticValue>): Int
		{
			var h = primitive.name.hashCode() xor 0x72C5FD8B
			for (argument in argumentSemanticValues)
			{
				h *= AvailObject.multiplier
				h = h xor argument.hashCode()
			}
			return h
		}
	}
}
