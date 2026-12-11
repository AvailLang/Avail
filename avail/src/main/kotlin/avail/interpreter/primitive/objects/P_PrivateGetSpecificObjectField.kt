/*
 * P_PrivateGetSpecificObjectField.kt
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
package avail.interpreter.primitive.objects

import avail.descriptor.objects.ObjectDescriptor
import avail.descriptor.representation.A_Atom
import avail.descriptor.representation.A_BasicObject
import avail.descriptor.representation.A_Function.Companion.numOuterVars
import avail.descriptor.representation.A_Number.Companion.equalsInt
import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.A_RawFunction.Companion.outerTypeAt
import avail.descriptor.representation.A_Type
import avail.descriptor.representation.A_Type.Companion.instance
import avail.descriptor.representation.A_Type.Companion.instanceCount
import avail.descriptor.representation.A_Type.Companion.returnType
import avail.descriptor.representation.AvailObject
import avail.descriptor.types.BottomTypeDescriptor.Companion.bottom
import avail.interpreter.execution.Interpreter
import avail.interpreter.levelTwo.operand.L2ConstantOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedVectorOperand
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType
import avail.interpreter.levelTwo.operation.L2_GET_OBJECT_FIELD
import avail.interpreter.levelTwo.operation.L2_RUN_INFALLIBLE_PRIMITIVE
import avail.interpreter.primitive.Primitive.Flag.CanInline
import avail.interpreter.primitive.Primitive.Flag.CannotFail
import avail.interpreter.primitive.Primitive.Flag.Private
import avail.interpreter.primitive.Primitive1
import avail.interpreter.primitive.semanticInvocation
import avail.optimizer.L2CallSite
import avail.optimizer.L2GeneratorInterface

/**
 * **Primitive:** Given an [object][ObjectDescriptor], extract the field
 * corresponding to the [A_Atom] saved in the sole outer variable.
 *
 * This primitive is private, and an [A_RawFunction] using it can only be
 * constructed via [P_CreateObjectFieldGetter].  That primitive ensures that
 * <em>this</em> primitive's raw function has a type-safe signature and cannot
 * fail.
 *
 * @author Mark van Gulik &lt;mark@availlang.org&gt;
 */
@Suppress("unused")
object P_PrivateGetSpecificObjectField : Primitive1(
	Private, CanInline, CannotFail)
{
	override fun attempt1(
		interpreter: Interpreter,
		obj: AvailObject
	): A_BasicObject? = interpreter.run {
		val primitiveFunction = function!!
		//TODO Comment out these assertions.
		assert(primitiveFunction.code().codePrimitive() ===
			this@P_PrivateGetSpecificObjectField)
		assert(primitiveFunction.numOuterVars == 1)
		val field = primitiveFunction.outerVarAt(1)
		assert(field.isAtom)
		return obj.fieldAt(field)
	}

	/** Specific [A_RawFunction]s will have suitable signatures. */
	override fun privateBlockTypeRestriction(): A_Type = bottom

	context(_: Protected)
	override fun restrictionGuaranteedByVM(
		rawFunction: A_RawFunction?,
		argumentTypes: List<A_Type>
	): TypeRestriction
	{
		// We don't have the function closure, so we don't have the field atom,
		// so we simply use the raw function's function type's return type.
		return restrictionForType(rawFunction!!.functionType().returnType)
	}

	override fun L2GeneratorInterface.tryToGenerateSpecialPrimitiveInvocation(
		functionToCallReg: L2ReadBoxedOperand,
		rawFunction: A_RawFunction,
		arguments: List<L2ReadBoxedOperand>,
		argumentTypes: List<A_Type>,
		callSite: L2CallSite
	): Boolean
	{
		// The field atom is the function's sole outer.  When the function is
		// not known, read the outer, which may be the value captured where the
		// function was closed.  The primitive must never become an infallible
		// run, which would not supply the function it reads the atom from.
		val objectReg = arguments[0]
		val fieldAtomRead = extractFunctionOuter(
			functionToCallReg, 1, rawFunction.outerTypeAt(1))
		val semanticFieldValue = P_GetObjectField.semanticInvocation(
			objectReg.semanticValue(),
			fieldAtomRead.semanticValue())
		val fieldAtom = fieldAtomRead.constantOrNull
		if (fieldAtom === null)
		{
			// The function was built by P_CreateObjectFieldGetter, which
			// ensured that every object this function accepts has the field,
			// so reading the field cannot fail.
			+L2_RUN_INFALLIBLE_PRIMITIVE(
				P_GetObjectField,
				L2ReadBoxedVectorOperand(listOf(objectReg, fieldAtomRead)),
				boxedWrite(
					semanticFieldValue,
					restrictionForType(
						rawFunction.functionType().returnType)))
			callSite.useAnswer(readBoxed(semanticFieldValue))
			return true
		}
		val fieldType = argumentTypes[0].fieldTypeAt(fieldAtom)
		val constant = objectReg.constantOrNull
		when
		{
			// Do the folding here.  If we made this primitive CanFold, it would
			// attempt to access the interpreter's function during evaluation,
			// which is not available during folding.
			constant !== null ->
			{
				moveConstant(
					constant.fieldAt(fieldAtom),
					setOf(semanticFieldValue))
			}

			fieldType.isEnumeration
				&& !fieldType.isInstanceMeta
				&& fieldType.instanceCount.equalsInt(1) ->
			{
				moveConstant(
					fieldType.instance,
					setOf(semanticFieldValue))
			}

			else ->
			{
				+L2_GET_OBJECT_FIELD(
					objectReg,
					L2ConstantOperand(fieldAtom),
					boxedWrite(
						semanticFieldValue, restrictionForType(fieldType)))
				//TODO - Generate L2 code to collect statistics on the variants
				// that are encountered, then at the next reoptimization, inline
				// L2 instructions that access the field by index.
			}
		}
		callSite.useAnswer(readBoxed(semanticFieldValue))
		return true
	}
}
