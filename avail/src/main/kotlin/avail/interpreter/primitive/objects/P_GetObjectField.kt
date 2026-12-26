/*
 * P_GetObjectField.kt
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

import avail.descriptor.atoms.AtomDescriptor
import avail.descriptor.objects.ObjectDescriptor
import avail.descriptor.objects.ObjectTypeDescriptor.Companion.mostGeneralObjectType
import avail.descriptor.objects.ObjectTypeDescriptor.Companion.objectTypeFromTuple
import avail.descriptor.representation.A_Atom
import avail.descriptor.representation.A_Atom.Companion.atomName
import avail.descriptor.representation.A_Atom.Companion.fieldAtomConstraint
import avail.descriptor.representation.A_BasicObject
import avail.descriptor.representation.A_Map.Companion.hasKey
import avail.descriptor.representation.A_Map.Companion.mapAtOrNull
import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.A_String.Companion.asNativeString
import avail.descriptor.representation.A_Type
import avail.descriptor.representation.A_Type.Companion.fieldTypeMap
import avail.descriptor.representation.A_Type.Companion.instances
import avail.descriptor.representation.A_Type.Companion.typeIntersection
import avail.descriptor.representation.A_Type.Companion.typeUnion
import avail.descriptor.representation.AvailObject
import avail.descriptor.sets.SetDescriptor.Companion.set
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tuple
import avail.descriptor.types.AbstractEnumerationTypeDescriptor.Companion.enumerationWith
import avail.descriptor.types.BottomTypeDescriptor.Companion.bottom
import avail.descriptor.types.FunctionTypeDescriptor.Companion.functionType
import avail.descriptor.types.PrimitiveTypeDescriptor.Types.ANY
import avail.descriptor.types.PrimitiveTypeDescriptor.Types.ATOM
import avail.exceptions.AvailErrorCode.E_NO_SUCH_FIELD
import avail.interpreter.levelTwo.operand.L2ConstantOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType
import avail.interpreter.levelTwo.operation.L2_GET_OBJECT_FIELD
import avail.interpreter.primitive.Primitive.Fallibility.CallSiteCanFail
import avail.interpreter.primitive.Primitive.Fallibility.CallSiteCannotFail
import avail.interpreter.primitive.Primitive.Fallibility.CallSiteMustFail
import avail.interpreter.primitive.Primitive.Flag.CanInline
import avail.interpreter.primitive.PrimitiveContext
import avail.interpreter.primitive.PrimitiveIsolated2
import avail.interpreter.primitive.Stable
import avail.optimizer.L2CallSite
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.manifest.L2ValueManifest
import avail.optimizer.values.L2SemanticPrimitiveInvocation
import avail.optimizer.values.L2SemanticValue

/**
 * **Primitive:** Extract the specified [field][AtomDescriptor] from the
 * [object][ObjectDescriptor].
 */
@Suppress("unused")
object P_GetObjectField : PrimitiveIsolated2(CanInline), Stable
{
	override fun attemptIsolated(
		context: PrimitiveContext,
		obj: AvailObject,
		field: AvailObject
	): A_BasicObject?
	{
		return when (val fieldValue = obj.fieldAtOrNull(field))
		{
			null -> context.fail(E_NO_SUCH_FIELD)
			else -> fieldValue
		}
	}

	context(_: Protected)
	override fun restrictionGuaranteedByVM(
		rawFunction: A_RawFunction?,
		argumentTypes: List<A_Type>): TypeRestriction
	{
		val (objectType, fieldType) = argumentTypes

		if (objectType.isBottom)
		{
			return restrictionForType(bottom)
		}
		val fieldTypeMap = objectType.fieldTypeMap
		if (fieldType.isEnumeration)
		{
			var union = bottom
			for (possibleField in fieldType.instances)
			{
				val newType = fieldTypeMap.mapAtOrNull(possibleField) ?:
					// Unknown field, so the type could be anything.
					return restrictionForType(ANY())
				union = union.typeUnion(newType)
			}
			return restrictionForType(union)
		}
		return super.restrictionGuaranteedByVM(rawFunction, argumentTypes)
	}

	override fun privateBlockTypeRestriction(): A_Type =
		functionType(tuple(mostGeneralObjectType, ATOM()), ANY())

	override fun fallibilityForArgumentTypes(argumentTypes: List<A_Type>)
		: Fallibility
	{
		val (objectType, fieldType) = argumentTypes
		if (objectType.isBottom)
		{
			// No object can be supplied, as along a path that code splitting
			// has proven impossible, so the call cannot succeed.
			return CallSiteMustFail
		}
		if (fieldType.isEnumeration)
		{
			val fieldTypeMap = objectType.fieldTypeMap
			for (possibleField in fieldType.instances)
			{
				if (!fieldTypeMap.hasKey(possibleField))
				{
					// Unknown field.
					return CallSiteCanFail
				}
			}
			return CallSiteCannotFail
		}
		return CallSiteCanFail
	}

	/**
	 * Where the field is a known atom and the object certainly has it, read
	 * the field directly, or answer it outright from a known object.  A
	 * field that may be any of several atoms is left to the primitive.
	 */
	override fun L2GeneratorInterface.tryToGenerateInPlace(
		arguments: List<L2ReadBoxedOperand>,
		argumentTypes: List<A_Type>,
		callSite: L2CallSite
	): Boolean
	{
		val (objectRead, fieldTypeRead) = arguments
		val fieldAtom = fieldTypeRead.constantOrNull ?: return false
		if (!cannotFailAt(callSite, argumentTypes)) return false
		objectRead.constantOrNull?.let { exactObject ->
			callSite.useConstantAnswer(exactObject.fieldAt(fieldAtom))
			return true
		}
		assert(objectRead.type.fieldTypeAtOrNull(fieldAtom) !== null)
		val fieldValue = newTemp("field value")
		+L2_GET_OBJECT_FIELD(
			objectRead,
			L2ConstantOperand(fieldAtom),
			boxedWrite(
				fieldValue,
				guaranteedRestriction(null, argumentTypes)))
		callSite.useAnswer(readBoxed(fieldValue))
		return true
	}

	override fun propagateManifestRestrictions(
		arguments: List<L2SemanticValue>,
		manifest: L2ValueManifest,
		restriction: TypeRestriction)
	{
		// We've narrowed a field of some object.  Narrow the type of that
		// object accordingly.
		val (containingObject, field) = arguments
		// Only works if we know which field statically.
		val fieldAtom = field.constant ?: return
		assert(fieldAtom.isAtom)
		// See if the object that we represent the field of is listed under an
		// equivalent semantic value.
		val equivalentObject =
			manifest.equivalentSemanticValue(containingObject) ?: return
		// The field's value always satisfies the atom's field constraint, and
		// the object type cannot be built with a field type that doesn't.
		val fieldType = restriction.type.typeIntersection(
			fieldAtom.fieldAtomConstraint)
		manifest.intersectType(
			equivalentObject,
			objectTypeFromTuple(tuple(tuple(fieldAtom, fieldType))))
	}

	override val resultImmutableWithArgument: Int? get() = 0

	override fun privateFailureVariableType(): A_Type =
		enumerationWith(set(E_NO_SUCH_FIELD))

	override fun printSemanticInvocation(
		invocation: L2SemanticPrimitiveInvocation
	): String
	{
		assert(invocation.primitive == this)
		val (obj, field) = invocation.argumentSemanticValues
		if (!field.isConstant) return super.printSemanticInvocation(invocation)
		val fieldAtom: A_Atom = field.constant!!
		val fieldName = fieldAtom.atomName.asNativeString()
		var objString = obj.toString()
		if (obj.requiresParentheses()) objString = "($objString)"
		return "$objString.$fieldName"
	}
}
