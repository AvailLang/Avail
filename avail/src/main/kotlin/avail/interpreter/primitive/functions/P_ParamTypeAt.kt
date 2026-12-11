/*
 * P_ParamTypeAt.kt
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
package avail.interpreter.primitive.functions

import avail.descriptor.representation.A_BasicObject
import avail.descriptor.representation.A_Number.Companion.extractInt
import avail.descriptor.representation.A_Number.Companion.greaterThan
import avail.descriptor.representation.A_Number.Companion.isInt
import avail.descriptor.representation.A_Number.Companion.lessOrEqual
import avail.descriptor.representation.A_Number.Companion.lessThan
import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.A_Type
import avail.descriptor.representation.A_Type.Companion.argsTupleType
import avail.descriptor.representation.A_Type.Companion.defaultType
import avail.descriptor.representation.A_Type.Companion.instance
import avail.descriptor.representation.A_Type.Companion.lowerBound
import avail.descriptor.representation.A_Type.Companion.sizeRange
import avail.descriptor.representation.A_Type.Companion.typeAtIndex
import avail.descriptor.representation.A_Type.Companion.upperBound
import avail.descriptor.representation.AvailObject
import avail.descriptor.sets.SetDescriptor.Companion.set
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tuple
import avail.descriptor.types.AbstractEnumerationTypeDescriptor.Companion.enumerationWith
import avail.descriptor.types.FunctionTypeDescriptor.Companion.functionMeta
import avail.descriptor.types.FunctionTypeDescriptor.Companion.functionType
import avail.descriptor.types.InstanceMetaDescriptor.Companion.anyMeta
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.naturalNumbers
import avail.exceptions.AvailErrorCode.E_SUBSCRIPT_OUT_OF_BOUNDS
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operation.L2_GET_TYPE
import avail.interpreter.levelTwo.register.BOXED_KIND
import avail.interpreter.primitive.Primitive.Fallibility.CallSiteCanFail
import avail.interpreter.primitive.Primitive.Fallibility.CallSiteCannotFail
import avail.interpreter.primitive.Primitive.Flag.CanInline
import avail.interpreter.primitive.PrimitiveContext
import avail.interpreter.primitive.PrimitiveIsolated2
import avail.interpreter.primitive.Stable
import avail.optimizer.L2CallSite
import avail.optimizer.L2GeneratorInterface

/**
 * **Primitive:** Answer the type of the parameter at the given index within the
 * given functionType.
 */
@Suppress("unused")
object P_ParamTypeAt : PrimitiveIsolated2(CanInline), Stable
{
	override fun attemptIsolated(
		context: PrimitiveContext,
		functionType: AvailObject,
		indexObject: AvailObject
	): A_BasicObject?
	{
		val parametersType = functionType.argsTupleType
		val sizeRange = parametersType.sizeRange
		if (sizeRange.upperBound.lessThan(indexObject)) {
			return context.fail(E_SUBSCRIPT_OUT_OF_BOUNDS)
		}
		if (!indexObject.isInt) {
			// The function type must accept a very large number of arguments.
			return parametersType.defaultType
		}
		val index = indexObject.extractInt
		return functionType.argsTupleType.typeAtIndex(index)
	}

	override fun privateFailureVariableType(): A_Type =
		enumerationWith(set(E_SUBSCRIPT_OUT_OF_BOUNDS))

	override fun privateBlockTypeRestriction(): A_Type =
		functionType(
			tuple(
				functionMeta(),
				naturalNumbers),
			anyMeta)

	/**
	 * Function types are contravariant in their parameters, so each instance
	 * of the function type's metatype accepts at least as many parameters as
	 * the function type itself, and perhaps more.  In particular `⊥`, an
	 * instance of every function metatype, accepts any number of them.  So
	 * the call cannot fail when the index cannot exceed the function type's
	 * greatest count of parameters, and is never sure to fail.
	 */
	override fun fallibilityForArgumentTypes(
		argumentTypes: List<A_Type>): Fallibility
	{
		val (functionMeta: A_Type, indexType) = argumentTypes

		val functionType = functionMeta.instance
		val sizeRange = functionType.argsTupleType.sizeRange
		return when
		{
			// We know nothing about the actual function's parameter count.
			sizeRange.isBottom -> CallSiteCanFail
			indexType.upperBound.lessOrEqual(sizeRange.upperBound) ->
				CallSiteCannotFail
			else -> CallSiteCanFail
		}
	}

	override fun L2GeneratorInterface.tryToGenerateSpecialPrimitiveInvocation(
		functionToCallReg: L2ReadBoxedOperand,
		rawFunction: A_RawFunction,
		arguments: List<L2ReadBoxedOperand>,
		argumentTypes: List<A_Type>,
		callSite: L2CallSite
	): Boolean
	{
		val (functionTypeRead, _) = arguments
		val (functionMeta, indexType) = argumentTypes

		val functionTypeDefinition = currentManifest
			.getDefinitionOrNull(functionTypeRead.semanticValue(), BOXED_KIND)
			?.run { definition().instruction }
			?: currentManifest.postponedInstructionFor(
				functionTypeRead.semanticValue(),
				BOXED_KIND)
		val exactIndex = indexType.lowerBound
		if (!indexType.upperBound.equals(exactIndex)) return false
		// The exact index is known.
		val argsRange = functionMeta.instance.argsTupleType.sizeRange
		val minArgs = argsRange.lowerBound
		if (!minArgs.isInt || exactIndex.greaterThan(minArgs)) return false
		// The exact index will always be in range.
		if (functionTypeDefinition !is L2_GET_TYPE) return false
		// This is the pattern "x's type [y]".  Since x is some actual
		// function, the resulting argument type can't be top or bottom.
		val read = callSite.generator.extractParameterTypeFromFunction(
			functionTypeDefinition.value, exactIndex.extractInt)
		callSite.useAnswer(read)
		return true
	}
}
