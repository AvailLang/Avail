/*
 * P_Instances.kt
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
package avail.interpreter.primitive.types

import avail.descriptor.numbers.IntegerDescriptor.Companion.zero
import avail.descriptor.representation.A_BasicObject
import avail.descriptor.representation.A_Type
import avail.descriptor.representation.A_Type.Companion.instance
import avail.descriptor.representation.A_Type.Companion.instances
import avail.descriptor.representation.A_Type.Companion.isSubtypeOf
import avail.descriptor.representation.A_Type.Companion.typeUnion
import avail.descriptor.representation.A_Type.Companion.upperBound
import avail.descriptor.representation.AvailObject
import avail.descriptor.sets.SetDescriptor.Companion.emptySet
import avail.descriptor.sets.SetDescriptor.Companion.set
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tuple
import avail.descriptor.types.AbstractEnumerationTypeDescriptor.Companion.enumerationWith
import avail.descriptor.types.BottomTypeDescriptor.Companion.bottom
import avail.descriptor.types.FunctionTypeDescriptor.Companion.functionType
import avail.descriptor.types.InstanceMetaDescriptor.Companion.topMeta
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.inclusive
import avail.descriptor.types.PrimitiveTypeDescriptor.Types.ANY
import avail.descriptor.types.SetTypeDescriptor.Companion.mostGeneralSetType
import avail.descriptor.types.SetTypeDescriptor.Companion.setTypeForSizesContentType
import avail.exceptions.AvailErrorCode.E_NOT_AN_ENUMERATION
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForConstant
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType
import avail.interpreter.primitive.Primitive.Fallibility.CallSiteCanFail
import avail.interpreter.primitive.Primitive.Fallibility.CallSiteCannotFail
import avail.interpreter.primitive.Primitive.Flag.CanInline
import avail.interpreter.primitive.PrimitiveContext
import avail.interpreter.primitive.PrimitiveIsolated1
import avail.interpreter.primitive.Stable
import avail.interpreter.primitive.semanticInvocation
import avail.optimizer.L2CallSite
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.L2SplitCondition
import avail.optimizer.L2SplitCondition.Companion.existsCondition
import avail.optimizer.L2SplitCondition.Companion.typeRestrictionConditions
import avail.optimizer.PostPhiData

/**
 * **Primitive:** Obtain the instances of the specified [type][topMeta].
 */
@Suppress("unused")
object P_Instances : PrimitiveIsolated1(CanInline), Stable
{
	override fun attemptIsolated(
		context: PrimitiveContext,
		type: AvailObject
	): A_BasicObject?
	{
		return if (!type.isEnumeration)
		{
			context.fail(E_NOT_AN_ENUMERATION)
		}
		else type.instances
	}

	override fun privateBlockTypeRestriction(): A_Type =
		functionType(
			tuple(topMeta),
			mostGeneralSetType())

	override fun PostPhiData.interestingSplitConditions(
		readBoxedOperands: List<L2ReadBoxedOperand>
	): List<L2SplitCondition?> = buildList {
		// It would be nice to know the number of instances.  For now, split on
		// whether the given type is bottom – and therefore has ∅ as its
		// instances.
		val typeRegister = readBoxedOperands[0].register()
		addAll(
			typeRestrictionConditions(
				setOf(typeRegister),
				restrictionForConstant(bottom)))
		// Knowing the instance count can help constrain the set size.
		add(
			existsCondition(
				setOf(
					P_InstanceCount.semanticInvocation(
						readBoxedOperands[0].semanticValue()))))
	}

	/**
	 * Use what the manifest knows about the argument's instance count, which
	 * code splitting may have sharpened beyond what the argument's type
	 * says.  A count of zero means the argument is `⊥`, whose instances are
	 * `∅`.  A finite count bounds the size of the answer, which the
	 * primitive's own invocation then promises, and which may sharpen again
	 * when the graph is next regenerated.
	 */
	override fun L2GeneratorInterface.tryToGenerateInPlace(
		arguments: List<L2ReadBoxedOperand>,
		argumentTypes: List<A_Type>,
		callSite: L2CallSite
	): Boolean
	{
		val argument = arguments[0]
		val manifest = currentManifest
		val countSemanticValue =
			P_InstanceCount.semanticInvocation(argument.semanticValue())
		val equivalentCount = manifest.equivalentSemanticValue(
			countSemanticValue) ?: return false
		val countRange = manifest.restrictionFor(equivalentCount).type
		if (countRange.isSubtypeOf(inclusive(zero, zero)))
		{
			// The input must be bottom, so the output should be ∅.
			callSite.useConstantAnswer(emptySet)
			return true
		}
		if (!countRange.upperBound.isFinite) return false
		// We've deduced the possible sizes of the set of instances.  The
		// elements are instances of the argument, which is a type that the
		// argument's metatype admits.  Metatypes are covariant, so the
		// argument may be any subtype of the types the metatype lists, and
		// its instances are instances of their union.
		val argumentMeta = argument.type
		val elementType = when
		{
			argumentMeta.isEnumeration ->
				argumentMeta.instances.fold(bottom) { union, type ->
					union.typeUnion(type)
				}
			else -> ANY()
		}
		callSite.generateFallback(
			arguments,
			restrictionForType(
				setTypeForSizesContentType(countRange, elementType)),
			canExpand = true)
		return true
	}

	override fun fallibilityForArgumentTypes(
		argumentTypes: List<A_Type>
	): Fallibility
	{
		val meta = argumentTypes[0]
		return if (meta.instance.isEnumeration) CallSiteCannotFail
			else CallSiteCanFail
	}

	override fun privateFailureVariableType(): A_Type =
		enumerationWith(set(E_NOT_AN_ENUMERATION))
}
