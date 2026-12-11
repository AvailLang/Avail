/*
 * P_CreatePojoInstanceMethodFunction.kt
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
package avail.interpreter.primitive.pojos

import avail.descriptor.functions.FunctionDescriptor.Companion.createWithOuters2
import avail.descriptor.maps.MapDescriptor.Companion.emptyMap
import avail.descriptor.pojos.RawPojoDescriptor.Companion.equalityPojo
import avail.descriptor.pojos.RawPojoDescriptor.Companion.identityPojo
import avail.descriptor.representation.A_BasicObject
import avail.descriptor.representation.A_Function
import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.A_String
import avail.descriptor.representation.A_Tuple
import avail.descriptor.representation.A_Tuple.Companion.concatenateWith
import avail.descriptor.representation.A_Type
import avail.descriptor.representation.A_Type.Companion.typeVariables
import avail.descriptor.representation.AvailObject
import avail.descriptor.sets.SetDescriptor.Companion.set
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.generateObjectTupleFrom
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tuple
import avail.descriptor.types.AbstractEnumerationTypeDescriptor.Companion.enumerationWith
import avail.descriptor.types.FunctionTypeDescriptor.Companion.functionType
import avail.descriptor.types.FunctionTypeDescriptor.Companion.functionTypeReturning
import avail.descriptor.types.InstanceMetaDescriptor.Companion.anyMeta
import avail.descriptor.types.PojoTypeDescriptor.Companion.marshalDefiningType
import avail.descriptor.types.PojoTypeDescriptor.Companion.marshalTypes
import avail.descriptor.types.PojoTypeDescriptor.Companion.resolvePojoType
import avail.descriptor.types.PrimitiveTypeDescriptor.Types.RAW_POJO
import avail.descriptor.types.PrimitiveTypeDescriptor.Types.TOP
import avail.descriptor.types.TupleTypeDescriptor.Companion.oneOrMoreOf
import avail.descriptor.types.TupleTypeDescriptor.Companion.stringType
import avail.descriptor.types.TupleTypeDescriptor.Companion.zeroOrMoreOf
import avail.exceptions.AvailErrorCode
import avail.exceptions.AvailErrorCode.E_JAVA_METHOD_NOT_AVAILABLE
import avail.exceptions.AvailErrorCode.E_JAVA_METHOD_REFERENCE_IS_AMBIGUOUS
import avail.exceptions.MarshalingException
import avail.interpreter.execution.Interpreter
import avail.interpreter.primitive.Foldable
import avail.interpreter.primitive.Primitive.Flag.CanInline
import avail.interpreter.primitive.Primitive3
import avail.interpreter.primitive.PrimitiveHelper.lookupMethod
import avail.interpreter.primitive.PrimitiveHelper.rawPojoInvokerFunctionFromFunctionType
import avail.interpreter.primitive.Stable
import avail.utility.Mutable
import avail.utility.cast
import java.lang.reflect.Method
import java.util.WeakHashMap

/**
 * **Primitive:** Given a [type][A_Type] that can be successfully marshaled to a
 * Java type, a [string][A_String] that names an instance [method][Method] of
 * that type, and a [tuple][A_Tuple] of parameter [types][A_Type], create a
 * [function][A_Function] that when applied will invoke the instance method. The
 * instance method is invoked with arguments conforming to the marshaling of the
 * receiver type and then the parameter types. If the return value has a
 * preferred Avail surrogate type, then marshal the value to the surrogate type
 * prior to answering it.
 *
 * Should the Java method raise an exception, re-raise it within Avail as a pojo
 * exception.
 *
 * It is [Foldable] but not [Stable], since each call creates a new raw
 * function, and raw functions are compared by identity.
 *
 * @author Todd L Smith &lt;todd@availlang.org&gt;
 */
@Suppress("unused")
object P_CreatePojoInstanceMethodFunction : Primitive3(CanInline), Foldable
{
	override fun attempt3(
		interpreter: Interpreter,
		pojoType: AvailObject,
		methodName: AvailObject,
		paramTypes: AvailObject
	): A_BasicObject? = interpreter.run {
		availLoaderOrNull()?.statementCanBeSummarized(false)

		// Marshal the argument types.
		val method: Method?
		val marshaledTypesTuple: A_Tuple
		try
		{
			val marshaledTypes = marshalTypes(paramTypes)
			val errorOut = Mutable<AvailErrorCode?>(null)
			method = lookupMethod(
				pojoType, methodName, marshaledTypes, errorOut)
			if (method === null)
			{
				return fail(errorOut.value!!)
			}
			// The indices are fiddly because we need to make room for the
			// receiver type at the front.
			marshaledTypesTuple =
				generateObjectTupleFrom(marshaledTypes.size + 1) {
					if (it == 1)
						identityPojo(marshalDefiningType(pojoType))
					else
						equalityPojo(marshaledTypes[it - 2])
				}
		}
		catch (e: MarshalingException)
		{
			return fail(e.errorCode)
		}

		val returnType = resolvePojoType(
			method.genericReturnType,
			if (pojoType.isPojoType) pojoType.typeVariables else emptyMap)
		val paramTypesWithReceiver =
			tuple(pojoType).concatenateWith(paramTypes, false)
		val functionType = functionType(paramTypesWithReceiver, returnType)
		val rawFunction = synchronized(rawFunctionCache) {
			rawFunctionCache.computeIfAbsent(functionType) {
				rawPojoInvokerFunctionFromFunctionType(
					P_InvokeInstancePojoMethod,
					it,
					// Outer#1 = Instance method to invoke.
					RAW_POJO(),
					// Outer#2 = Marshaled type parameters, starting with the
					// receiver.
					oneOrMoreOf(RAW_POJO()))
			}
		}
		val function = createWithOuters2(
			rawFunction,
			// Outer#1 = Instance method to invoke.
			equalityPojo(method),
			// Outer#2 = Marshaled type parameters.
			marshaledTypesTuple.cast())
		return function
	}

	/**
	 * Cache of [A_RawFunction]s, keyed by the function [A_Type].
	 */
	private val rawFunctionCache = WeakHashMap<A_Type, A_RawFunction>()


	override fun privateBlockTypeRestriction(): A_Type =
		functionType(
			tuple(
				anyMeta,
				stringType,
				zeroOrMoreOf(anyMeta)),
			functionTypeReturning(TOP()))

	override fun privateFailureVariableType(): A_Type =
		enumerationWith(set(
			E_JAVA_METHOD_NOT_AVAILABLE,
			E_JAVA_METHOD_REFERENCE_IS_AMBIGUOUS))
}
