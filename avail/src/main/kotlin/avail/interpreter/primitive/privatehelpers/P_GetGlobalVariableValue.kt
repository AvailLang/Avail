/*
 * P_GetGlobalVariableValue.kt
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
package avail.interpreter.primitive.privatehelpers

import avail.descriptor.representation.A_BasicObject
import avail.descriptor.representation.A_Function
import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.A_RawFunction.Companion.literalAt
import avail.descriptor.representation.A_Tuple
import avail.descriptor.representation.A_Tuple.Companion.tupleAt
import avail.descriptor.representation.A_Tuple.Companion.tupleSize
import avail.descriptor.representation.A_Type
import avail.descriptor.representation.A_Type.Companion.readType
import avail.descriptor.representation.A_Variable.Companion.getValue
import avail.descriptor.representation.A_Variable.Companion.globalName
import avail.descriptor.representation.A_Variable.Companion.hasValue
import avail.descriptor.representation.A_Variable.Companion.valueWasStablyComputed
import avail.descriptor.representation.AvailObject
import avail.descriptor.types.BottomTypeDescriptor.Companion.bottom
import avail.exceptions.VariableGetException
import avail.interpreter.execution.Interpreter
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType
import avail.interpreter.levelTwo.operation.variables.GetClearMode.NeverClear
import avail.interpreter.levelTwoSimple.L2SimpleTranslator
import avail.interpreter.levelTwoSimple.StateOfL1
import avail.interpreter.levelTwoSimple.instructions.L2Simple_MoveConstant
import avail.interpreter.levelTwoSimple.instructions.registers.Read
import avail.interpreter.levelTwoSimple.instructions.registers.ReadArray
import avail.interpreter.levelTwoSimple.instructions.registers.Write
import avail.interpreter.primitive.Primitive.Flag.CanInline
import avail.interpreter.primitive.Primitive.Flag.CannotFail
import avail.interpreter.primitive.Primitive.Flag.Private
import avail.interpreter.primitive.Primitive.Flag.SpecialForm
import avail.interpreter.primitive.Primitive1
import avail.optimizer.L2CallSite
import avail.optimizer.L2Generator.Companion.edgeTo
import avail.optimizer.L2GeneratorInterface

/**
 * **Primitive:** A global variable's value is being returned.
 */
@Suppress("unused")
object P_GetGlobalVariableValue : Primitive1(
	SpecialForm, CanInline, Private, CannotFail)
{
	override fun attempt1(
		interpreter: Interpreter,
		atom: AvailObject
	): A_BasicObject? = interpreter.run {
		val code = function!!.code()
		val literalVariable = code.literalAt(1)
		try
		{
			return literalVariable.getValue()
		}
		catch (e: VariableGetException)
		{
			throw AssertionError("A write-only variable must be assigned!", e)
		}
	}

	context(_: Protected)
	override fun restrictionGuaranteedByVM(
		rawFunction: A_RawFunction?,
		argumentTypes: List<A_Type>
	): TypeRestriction =
		restrictionForType(rawFunction!!.literalAt(1).kind().readType)

	/**
	 * This primitive is suitable for any function with any as the return type.
	 * We can't express that yet, so we allow any function.
	 */
	override fun privateBlockTypeRestriction(): A_Type = bottom

	override fun checkSpecialForm(
		numArgs: Int,
		literals: A_Tuple
	): Boolean = literals.tupleSize >= 1 &&
		literals.tupleAt(1).isInitializedWriteOnceVariable

	override fun L2GeneratorInterface.tryToGenerateSpecialPrimitiveInvocation(
		functionToCallReg: L2ReadBoxedOperand,
		rawFunction: A_RawFunction,
		arguments: List<L2ReadBoxedOperand>,
		argumentTypes: List<A_Type>,
		callSite: L2CallSite
	): Boolean
	{
		// The variable is the raw function's first literal, so every closure
		// of it reads the same variable, and the function itself need not be
		// known.  The primitive must never become an infallible run, which
		// would not supply the function it reads the variable from.
		val variable = rawFunction.literalAt(1)
		// Avoid generating a constant move if the value wasn't stably computed.
		// While it would be the correct value, it wouldn't trigger the fast
		// loader suppression necessary to indicate that an unstable global
		// constant had been accessed, and a new global constant initialization
		// running this L2Chunk wouldn't be flagged correctly as also unstable.
		if (variable.isInitializedWriteOnceVariable &&
			variable.valueWasStablyComputed)
		{
			// The variable is permanently set to this value.
			callSite.useAnswer(boxedConstant(variable.getValue()))
			return true
		}
		val temp = newTemp("value of global ${variable.globalName}")
		val write = boxedWrite(
			temp, restrictionForType(variable.kind().readType))
		val success = createBasicBlock("successfully read global")
		val unassigned = createBasicBlock(
			"global is unassigned", isCold = true)
		+NeverClear.createInstruction(
			boxedConstant(variable), write, edgeTo(success), edgeTo(unassigned))
		// The function itself reports the unassigned variable, when its
		// primitive fails.
		startBlock(unassigned)
		callSite.generateFallback(arguments)
		startBlock(success)
		callSite.useAnswer(readBoxed(temp))
		return true
	}

	override fun L2SimpleTranslator.attemptToGenerateSimpleInvocation(
		functionIfKnown: A_Function?,
		rawFunction: A_RawFunction,
		functionRead: Read,
		expectedType: A_Type,
		args: ReadArray,
		argRestrictions: List<TypeRestriction>,
		stateOfL1: StateOfL1,
		answer: Write
	): Boolean
	{
		val variable = rawFunction.literalAt(1)
		if (!variable.isInitializedWriteOnceVariable ||
			!variable.valueWasStablyComputed ||
			!variable.hasValue())
		{
			// The variable is not an initialized stable global.
			return defaultAttemptToGenerateSimpleInvocation(
				functionIfKnown = functionIfKnown,
				rawFunction = rawFunction,
				argRestrictions = argRestrictions,
				expectedType = expectedType,
				arguments = args,
				stateOfL1 = stateOfL1,
				answer = answer)
		}
		// The variable is permanently set to this value.
		val constant = try
		{
			variable.getValue()
		}
		catch (e : VariableGetException)
		{
			throw RuntimeException(
				"Assigned write-once variable should not fail in getValue()")
		}
		+L2Simple_MoveConstant(value = constant, to = answer)
		return true
	}
}
