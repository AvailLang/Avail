/*
 * SimpleOptimizerTest.kt
 * Copyright © 1993-2025, The Avail Foundation, LLC.
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 *  * Redistributions of source code must retain the above copyright notice,
 *    this list of conditions and the following disclaimer.
 *
 *  * Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 *  * Neither the name of the copyright holder nor the names of the contributors
 *    may be used to endorse or promote products derived from this software
 *    without specific prior written permission.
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

package avail.test.optimizer

import avail.descriptor.atoms.AtomDescriptor
import avail.descriptor.atoms.AtomDescriptor.Companion.createAtom
import avail.descriptor.atoms.AtomDescriptor.Companion.falseObject
import avail.descriptor.atoms.AtomDescriptor.Companion.trueObject
import avail.descriptor.functions.FunctionDescriptor.Companion.createFunction
import avail.descriptor.numbers.DoubleDescriptor.Companion.fromDouble
import avail.descriptor.numbers.InfinityDescriptor.Companion.positiveInfinity
import avail.descriptor.numbers.IntegerDescriptor.Companion.fromBigInteger
import avail.descriptor.numbers.IntegerDescriptor.Companion.fromInt
import avail.descriptor.numbers.IntegerDescriptor.Companion.fromLong
import avail.descriptor.numbers.IntegerDescriptor.Companion.negativeOne
import avail.descriptor.numbers.IntegerDescriptor.Companion.one
import avail.descriptor.numbers.IntegerDescriptor.Companion.two
import avail.descriptor.numbers.IntegerDescriptor.Companion.zero
import avail.descriptor.representation.A_Bundle.Companion.bundleMethod
import avail.descriptor.representation.A_Method.Companion.definitionsTuple
import avail.descriptor.representation.A_Method.Companion.lookupByValuesFromList
import avail.descriptor.representation.A_Number.Companion.asBigInteger
import avail.descriptor.representation.A_Number.Companion.bitShift
import avail.descriptor.representation.A_Number.Companion.extractInt
import avail.descriptor.representation.A_Number.Companion.minusCanDestroy
import avail.descriptor.representation.A_Number.Companion.noFailMinusCanDestroy
import avail.descriptor.representation.A_Number.Companion.plusCanDestroy
import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.A_RawFunction.Companion.methodName
import avail.descriptor.representation.A_RawFunction.Companion.numArgs
import avail.descriptor.representation.A_RawFunction.Companion.numOuters
import avail.descriptor.representation.A_RawFunction.Companion.startingChunk
import avail.descriptor.representation.A_Sendable.Companion.bodyBlock
import avail.descriptor.representation.A_Sendable.Companion.bodySignature
import avail.descriptor.representation.A_Tuple.Companion.tupleAt
import avail.descriptor.representation.A_Tuple.Companion.tupleSize
import avail.descriptor.representation.A_Type
import avail.descriptor.representation.A_Type.Companion.argsTupleType
import avail.descriptor.representation.A_Type.Companion.instance
import avail.descriptor.representation.A_Type.Companion.isSubtypeOf
import avail.descriptor.representation.A_Type.Companion.readType
import avail.descriptor.representation.A_Type.Companion.typeAtIndex
import avail.descriptor.representation.A_Type.Companion.typeUnion
import avail.descriptor.representation.A_Variable
import avail.descriptor.representation.A_Variable.Companion.clearValue
import avail.descriptor.representation.A_Variable.Companion.getValue
import avail.descriptor.representation.A_Variable.Companion.hasValue
import avail.descriptor.representation.A_Variable.Companion.setValue
import avail.descriptor.representation.NilDescriptor.Companion.nil
import avail.descriptor.sets.SetDescriptor.Companion.emptySet
import avail.descriptor.sets.SetDescriptor.Companion.set
import avail.descriptor.sets.SetDescriptor.Companion.setFromCollection
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tuple
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tupleFromArray
import avail.descriptor.tuples.StringDescriptor.Companion.stringFrom
import avail.descriptor.tuples.TupleDescriptor.Companion.emptyTuple
import avail.descriptor.tuples.TupleDescriptor.Companion.tupleFromIntegerList
import avail.descriptor.types.AbstractEnumerationTypeDescriptor.Companion.enumerationWith
import avail.descriptor.types.BottomTypeDescriptor.Companion.bottom
import avail.descriptor.types.BottomTypeDescriptor.Companion.bottomMeta
import avail.descriptor.types.EnumerationTypeDescriptor.Companion.booleanType
import avail.descriptor.types.EnumerationTypeDescriptor.Companion.falseType
import avail.descriptor.types.EnumerationTypeDescriptor.Companion.trueType
import avail.descriptor.types.FiberTypeDescriptor.Companion.mostGeneralFiberType
import avail.descriptor.types.FunctionTypeDescriptor.Companion.functionMeta
import avail.descriptor.types.FunctionTypeDescriptor.Companion.functionType
import avail.descriptor.types.InstanceMetaDescriptor.Companion.anyMeta
import avail.descriptor.types.InstanceMetaDescriptor.Companion.instanceMeta
import avail.descriptor.types.InstanceMetaDescriptor.Companion.topMeta
import avail.descriptor.types.InstanceTypeDescriptor.Companion.instanceType
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.extendedIntegers
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.extendedIntegersMeta
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.i63
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.i64
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.inclusive
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.integerRangeType
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.integers
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.naturalNumbers
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.singleInt
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.u32
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.u8
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.wholeNumbers
import avail.descriptor.types.LabelTypeDescriptor.Companion.mostGeneralLabelType
import avail.descriptor.types.MapTypeDescriptor.Companion.mapMeta
import avail.descriptor.types.PhraseTypeDescriptor.PhraseKind.EXPRESSION_PHRASE
import avail.descriptor.types.PhraseTypeDescriptor.PhraseKind.PARSE_PHRASE
import avail.descriptor.types.PhraseTypeDescriptor.PhraseKind.SEND_PHRASE
import avail.descriptor.types.PrimitiveTypeDescriptor.Types
import avail.descriptor.types.PrimitiveTypeDescriptor.Types.NUMBER
import avail.descriptor.types.PrimitiveTypeDescriptor.Types.TOP
import avail.descriptor.types.ReadWriteVariableTypeDescriptor.Companion.fromReadAndWriteTypes
import avail.descriptor.types.SetTypeDescriptor.Companion.mostGeneralSetType
import avail.descriptor.types.SetTypeDescriptor.Companion.setMeta
import avail.descriptor.types.SetTypeDescriptor.Companion.setTypeForSizesContentType
import avail.descriptor.types.TupleTypeDescriptor.Companion.mostGeneralTupleType
import avail.descriptor.types.TupleTypeDescriptor.Companion.nonemptyStringType
import avail.descriptor.types.TupleTypeDescriptor.Companion.oneOrMoreOf
import avail.descriptor.types.TupleTypeDescriptor.Companion.stringType
import avail.descriptor.types.TupleTypeDescriptor.Companion.tupleMeta
import avail.descriptor.types.TupleTypeDescriptor.Companion.tupleTypeForSizesTypesDefaultType
import avail.descriptor.types.TupleTypeDescriptor.Companion.tupleTypeForTypes
import avail.descriptor.types.TupleTypeDescriptor.Companion.zeroOrMoreOf
import avail.descriptor.types.TupleTypeDescriptor.Companion.zeroOrOneOf
import avail.descriptor.types.TypeTag
import avail.descriptor.types.VariableTypeDescriptor.Companion.mostGeneralVariableType
import avail.descriptor.types.VariableTypeDescriptor.Companion.variableReadWriteType
import avail.descriptor.types.VariableTypeDescriptor.Companion.variableTypeFor
import avail.descriptor.variables.VariableDescriptor.Companion.newVariableWithContentType
import avail.dispatch.TypeTagDecisionStep
import avail.interpreter.levelOne.L1Operation.L1Ext_doGetLiteral
import avail.interpreter.levelOne.L1Operation.L1Ext_doPermute
import avail.interpreter.levelOne.L1Operation.L1Ext_doPushLabel
import avail.interpreter.levelOne.L1Operation.L1Ext_doSetLiteral
import avail.interpreter.levelOne.L1Operation.L1Ext_doSetLocalSlot
import avail.interpreter.levelOne.L1Operation.L1_doClose
import avail.interpreter.levelOne.L1Operation.L1_doGetLastOuter
import avail.interpreter.levelOne.L1Operation.L1_doGetLocal
import avail.interpreter.levelOne.L1Operation.L1_doGetLocalClearing
import avail.interpreter.levelOne.L1Operation.L1_doGetOuter
import avail.interpreter.levelOne.L1Operation.L1_doMakeTuple
import avail.interpreter.levelOne.L1Operation.L1_doPop
import avail.interpreter.levelOne.L1Operation.L1_doPushLastLocal
import avail.interpreter.levelOne.L1Operation.L1_doPushLastOuter
import avail.interpreter.levelOne.L1Operation.L1_doPushLiteral
import avail.interpreter.levelOne.L1Operation.L1_doPushLocal
import avail.interpreter.levelOne.L1Operation.L1_doPushOuter
import avail.interpreter.levelOne.L1Operation.L1_doSetLocal
import avail.interpreter.levelOne.L1Operation.L1_doSetOuter
import avail.interpreter.levelTwo.L2Instruction
import avail.interpreter.levelTwo.L2JVMChunk
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedVectorOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedOperand
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForConstant
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType
import avail.interpreter.levelTwo.operation.L2_CREATE_CONTINUATION
import avail.interpreter.levelTwo.operation.L2_ENTER_FREEZE
import avail.interpreter.levelTwo.operation.L2_ENTER_L2_CHUNK_FOR_CALL
import avail.interpreter.levelTwo.operation.L2_IMPOSSIBLE_CODE
import avail.interpreter.levelTwo.operation.L2_INVOKE
import avail.interpreter.levelTwo.operation.L2_INVOKE_INVALID_MESSAGE_RESULT_FUNCTION
import avail.interpreter.levelTwo.operation.L2_JUMP
import avail.interpreter.levelTwo.operation.L2_JUMP_BACK
import avail.interpreter.levelTwo.operation.L2_JUMP_IF_EQUALS_CONSTANT
import avail.interpreter.levelTwo.operation.L2_JUMP_IF_KIND_OF_OBJECT
import avail.interpreter.levelTwo.operation.L2_LOOKUP_BY_VALUES
import avail.interpreter.levelTwo.operation.L2_LOOKUP_BY_VALUES.LookupKind.DispatchFallback
import avail.interpreter.levelTwo.operation.L2_LOOKUP_BY_VALUES.LookupKind.Expandable
import avail.interpreter.levelTwo.operation.L2_LOOP_ENTER
import avail.interpreter.levelTwo.operation.L2_LOOP_HEAD
import avail.interpreter.levelTwo.operation.L2_PHI
import avail.interpreter.levelTwo.operation.L2_RETURN
import avail.interpreter.levelTwo.operation.L2_RUN_INFALLIBLE_PRIMITIVE
import avail.interpreter.levelTwo.operation.L2_SAVE_ALL_AND_PC_TO_INT
import avail.interpreter.levelTwo.operation.L2_TYPE_UNION
import avail.interpreter.levelTwo.operation.L2_UNREACHABLE_CODE
import avail.interpreter.levelTwo.operation.NumericComparator
import avail.interpreter.levelTwo.operation.numbers.L2_ADD_INT_TO_INT
import avail.interpreter.levelTwo.operation.numbers.L2_BIT_LOGIC_OP.BitOperation.Add
import avail.interpreter.levelTwo.operation.numbers.L2_BIT_LOGIC_OP.BitOperation.And
import avail.interpreter.levelTwo.operation.numbers.L2_BIT_LOGIC_OP.BitOperation.Div
import avail.interpreter.levelTwo.operation.numbers.L2_BIT_LOGIC_OP.BitOperation.Mul
import avail.interpreter.levelTwo.operation.numbers.L2_BIT_LOGIC_OP.BitOperation.Or
import avail.interpreter.levelTwo.operation.numbers.L2_BIT_LOGIC_OP.BitOperation.SelectBit
import avail.interpreter.levelTwo.operation.numbers.L2_BIT_LOGIC_OP.BitOperation.Shl
import avail.interpreter.levelTwo.operation.numbers.L2_BIT_LOGIC_OP.BitOperation.Shr
import avail.interpreter.levelTwo.operation.numbers.L2_BIT_LOGIC_OP.BitOperation.Sub
import avail.interpreter.levelTwo.operation.numbers.L2_BIT_LOGIC_OP.BitOperation.Xor
import avail.interpreter.levelTwo.operation.numbers.L2_BOX_INT
import avail.interpreter.levelTwo.operation.numbers.L2_DIVIDE_INT_BY_INT
import avail.interpreter.levelTwo.operation.numbers.L2_JUMP_IF_COMPARE_INT
import avail.interpreter.levelTwo.operation.numbers.L2_MULTIPLY_INT_BY_INT
import avail.interpreter.levelTwo.operation.numbers.L2_SUBTRACT_INT_MINUS_INT
import avail.interpreter.levelTwo.operation.numbers.L2_UNBOX_INT
import avail.interpreter.levelTwo.operation.tuples.L2_TUPLE_LONG_AT_NO_FAIL
import avail.interpreter.levelTwo.operation.variables.L2_CREATE_VARIABLE
import avail.interpreter.levelTwo.operation.variables.L2_GET_VARIABLE
import avail.interpreter.levelTwo.operation.variables.L2_GET_VARIABLE_CLEARING
import avail.interpreter.levelTwo.operation.variables.L2_GET_VARIABLE_CLEARING_IF_MUTABLE
import avail.interpreter.levelTwo.operation.variables.L2_SET_VARIABLE
import avail.interpreter.levelTwo.operation.variables.L2_SET_VARIABLE_NO_CHECK
import avail.interpreter.primitive.Primitive
import avail.interpreter.primitive.Primitive.BinaryIntGeneratorHelper
import avail.interpreter.primitive.controlflow.P_ExitContinuationWithResultIf
import avail.interpreter.primitive.controlflow.P_IfFalseThenElse
import avail.interpreter.primitive.controlflow.P_IfTrueThenElse
import avail.interpreter.primitive.controlflow.P_InvokeWithTuple
import avail.interpreter.primitive.controlflow.P_RestartContinuationWithArguments
import avail.interpreter.primitive.controlflow.P_ShortCircuitHelper
import avail.interpreter.primitive.doubles.P_DoubleFloor
import avail.interpreter.primitive.fibers.P_CurrentFiber
import avail.interpreter.primitive.floats.P_FloatFloor
import avail.interpreter.primitive.functions.P_CloseFunction
import avail.interpreter.primitive.functions.P_ParamTypeAt
import avail.interpreter.primitive.general.P_EmergencyExit
import avail.interpreter.primitive.general.P_Equality
import avail.interpreter.primitive.integers.P_BitShiftLeft
import avail.interpreter.primitive.integers.P_BitShiftRight
import avail.interpreter.primitive.integers.P_BitTest
import avail.interpreter.primitive.integers.P_BitwiseAnd
import avail.interpreter.primitive.integers.P_BitwiseOr
import avail.interpreter.primitive.integers.P_BitwiseXor
import avail.interpreter.primitive.integers.P_LowerBound
import avail.interpreter.primitive.maps.P_KeyInMap
import avail.interpreter.primitive.maps.P_MapAtKey
import avail.interpreter.primitive.maps.P_MapSize
import avail.interpreter.primitive.maps.P_MapTypeKeyType
import avail.interpreter.primitive.maps.P_MapTypeValueType
import avail.interpreter.primitive.numbers.P_Addition
import avail.interpreter.primitive.numbers.P_Division
import avail.interpreter.primitive.numbers.P_LessOrEqual
import avail.interpreter.primitive.numbers.P_LessThan
import avail.interpreter.primitive.numbers.P_Multiplication
import avail.interpreter.primitive.numbers.P_Subtraction
import avail.interpreter.primitive.phrases.P_LiteralTokenTypeValueType
import avail.interpreter.primitive.phrases.P_PhraseExpressionType
import avail.interpreter.primitive.phrases.P_PhraseTypeExpressionType
import avail.interpreter.primitive.privatehelpers.P_PushArgument1
import avail.interpreter.primitive.privatehelpers.P_PushConstant
import avail.interpreter.primitive.privatehelpers.P_PushLastOuter
import avail.interpreter.primitive.rawfunctions.P_PrivateForceOptimizationForTests
import avail.interpreter.primitive.sets.P_ElementInSet
import avail.interpreter.primitive.sets.P_SetIsSubset
import avail.interpreter.primitive.sets.P_SetSize
import avail.interpreter.primitive.sets.P_SetToTuple
import avail.interpreter.primitive.sets.P_TupleToSet
import avail.interpreter.primitive.tuples.P_ConcatenateTuples
import avail.interpreter.primitive.tuples.P_ExtractSubtuple
import avail.interpreter.primitive.tuples.P_IntegerIntervalTuple
import avail.interpreter.primitive.tuples.P_TupleAt
import avail.interpreter.primitive.tuples.P_TupleReplaceAt
import avail.interpreter.primitive.tuples.P_TupleSize
import avail.interpreter.primitive.tuples.P_TupleTypeAt
import avail.interpreter.primitive.tuples.P_TupleTypeAtThrough
import avail.interpreter.primitive.tuples.P_TupleTypeLeadingTypes
import avail.interpreter.primitive.types.P_CastIntoElse
import avail.interpreter.primitive.types.P_CreateEnumeration
import avail.interpreter.primitive.types.P_InstanceCount
import avail.interpreter.primitive.types.P_Instances
import avail.interpreter.primitive.types.P_IsInstanceOf
import avail.interpreter.primitive.types.P_IsSubtypeOf
import avail.interpreter.primitive.types.P_Satisfactions
import avail.interpreter.primitive.types.P_Type
import avail.interpreter.primitive.types.P_TypeIntersection
import avail.interpreter.primitive.types.P_TypeUnion
import avail.interpreter.primitive.variables.P_GetClearing
import avail.interpreter.primitive.variables.P_GetValue
import avail.interpreter.primitive.variables.P_SetValue
import avail.interpreter.primitive.variables.P_VariableReadType
import avail.optimizer.L2BasicBlock
import avail.optimizer.L2Generator
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.L2Optimizer.GenerationMode.BySemanticValue
import avail.optimizer.L2Optimizer.Companion.shouldSanityCheck
import avail.optimizer.L2Optimizer.GenerationMode.WithFixedRegisterMap
import avail.optimizer.L2Synonym
import avail.optimizer.manifest.L2ValueManifest
import avail.optimizer.values.Frame
import avail.optimizer.values.L2SemanticDummy
import avail.optimizer.values.L2SemanticTemp
import avail.optimizer.values.L2SemanticValue
import avail.test.optimizer.OptimizerTestHelper.SimpleWriter
import avail.utility.notNullAnd
import java.math.BigInteger
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInfo
import org.junit.jupiter.api.assertNotNull

class SimpleOptimizerTest
{
	lateinit var helper: OptimizerTestHelper

	@BeforeEach
	fun setUp(testInfo: TestInfo)
	{
		helper = OptimizerTestHelper(testInfo.displayName)
		helper.defineAbstractMethods(
			"⌊_⌋" to listOf(NUMBER()) to NUMBER()
		)
		helper.definePrimitives(
			"PrivateForceOptimizationForTests:_" to
				P_PrivateForceOptimizationForTests,
			"Crash:_" to P_EmergencyExit,
			"_+_" to P_Addition,
			"_-_" to P_Subtraction,
			"_×_" to P_Multiplication,
			"_÷_" to P_Division,
			"_<<_" to P_BitShiftLeft,
			"_>>_" to P_BitShiftRight,
			"_bit∧_" to P_BitwiseAnd,
			"_bit∨_" to P_BitwiseOr,
			"_bit⊕_" to P_BitwiseXor,
			"_bit_" to P_BitTest,
			"⌊_⌋" to P_DoubleFloor,
			"⌊_⌋" to P_FloatFloor,
			"_'s⁇genuine lower bound" to P_LowerBound,
			"_=_" to P_Equality,
			"_<_" to P_LessThan,
			"_≤_" to P_LessOrEqual,
			"`|_`|" to P_TupleSize,
			"`|_`|" to P_SetSize,
			"`|_`|" to P_MapSize,
			"`|_`|" to P_InstanceCount,
			"_[_]" to P_TupleAt,
			"_[_]" to P_TupleTypeAt,
			"_[_]" to P_MapAtKey,
			"_[_]" to P_ParamTypeAt,
			"_[_.._]" to P_ExtractSubtuple,
			"_[_]→_" to P_TupleReplaceAt,
			"_→tuple" to P_SetToTuple,
			"_→set" to P_TupleToSet,
			"enumeration of_" to P_CreateEnumeration,
			"_⊆_" to P_IsSubtypeOf,
			"_⊆_" to P_SetIsSubset,
			"_∈_" to P_KeyInMap,
			"_∈_" to P_ElementInSet,
			"_∈_" to P_IsInstanceOf,
			"_'s⁇leading types" to P_TupleTypeLeadingTypes,
			"∪_[_.._]" to P_TupleTypeAtThrough,
			"_'s⁇type" to P_Type,
			"_'s⁇key type" to P_MapTypeKeyType,
			// Two definitions, so that a call must dispatch.  Their argument
			// types (map meta and literal token meta) intersect at bottom meta,
			// which is what produces the interesting branch.
			"_'s⁇value type" to P_MapTypeValueType,
			"_'s⁇value type" to P_LiteralTokenTypeValueType,
			"_'s⁇instances" to P_Instances,
			"_'s⁇read type" to P_VariableReadType,
			"_∩_" to P_TypeIntersection,
			"_∪_" to P_TypeUnion,
			"_to_by_" to P_IntegerIntervalTuple,
			"Invoke_with tuple_" to P_InvokeWithTuple,
			"Cast|cast_into_else_" to P_CastIntoElse,
			"Exit_with_if_" to P_ExitContinuationWithResultIf,
			"Restart_with_" to P_RestartContinuationWithArguments,
			"eject_↑" to P_GetClearing,
			"↓_" to P_GetValue,
			"_`?=_" to P_SetValue,
			"current fiber" to P_CurrentFiber)
		helper.defineMethod("-_", extendedIntegers) {
			argumentTypes(extendedIntegers)
			pushLiteral(stringFrom("-_ is a stub"))
			call("Crash:_", bottom)
		}
		helper.defineMethod("_to_by_", mostGeneralTupleType) {
			argumentTypes(integers, integers, instanceType(zero))
			pushLiteral(stringFrom("_to_by_ with zero delta is a stub"))
			call("Crash:_", bottom)
		}
		helper.defineMethod("If_then_", TOP()) {
			argumentTypes(booleanType, functionType(emptyTuple, TOP()))
			primitive = P_ShortCircuitHelper
		}
		helper.defineMethod("If_then_", TOP()) {
			argumentTypes(falseType, functionType(emptyTuple, TOP()))
			pushLiteral(nil)
		}
		helper.defineMethod("Unless_then_", TOP()) {
			argumentTypes(booleanType, functionType(emptyTuple, TOP()))
			primitive = P_ShortCircuitHelper
		}
		helper.defineMethod("Unless_then_", TOP()) {
			argumentTypes(trueType, functionType(emptyTuple, TOP()))
			pushLiteral(nil)
		}
		helper.addAlias("_<_", "_②>_①")
		val nullFunctionReturningString = functionType(emptyTuple, stringType)
		helper.defineMethod("Assert:_with function_", TOP()) {
			argumentTypes(booleanType, nullFunctionReturningString)
			write(0, L1_doPushLiteral, addLiteral(nil))
		}
		helper.defineMethod("Assert:_with function_", bottom) {
			argumentTypes(falseType, nullFunctionReturningString)
			pushLiteral(stringFrom("Assertion failed"))
			call("Crash:_", bottom)
		}
		helper.defineMethod("Require:_", TOP()) {
			argumentTypes(booleanType)
			pushLiteral(nil)
		}
		helper.defineMethod("Require:_", TOP()) {
			argumentTypes(falseType)
			pushLiteral(stringFrom("Require:_ is a stub."))
			call("Crash:_", bottom)
		}
		helper.defineMethod("_`?→_†", Types.ANY()) {
			argumentTypes(Types.ANY(), anyMeta)
			L1_doPushLastLocal(1)
		}
		helper.defineMethod("If_then_else_", TOP()) {
			argumentTypes(
				booleanType,
				functionType(emptyTuple, TOP()),
				functionType(emptyTuple, TOP()))
			primitive = P_IfFalseThenElse
		}
		helper.defineMethod("If_then_else_", TOP()) {
			argumentTypes(
				trueType,
				functionType(emptyTuple, TOP()),
				functionType(emptyTuple, TOP()))
			primitive = P_IfTrueThenElse
		}
		helper.defineMethod("Do_while_", TOP()) {
			argumentTypes(
				functionType(emptyTuple, TOP()),
				functionType(emptyTuple, booleanType))
			pushLiteral(stringFrom("Do_while_ is a stub."))
			call("Crash:_", bottom)
		}
		helper.defineMethod("While_do_", TOP()) {
			argumentTypes(
				functionType(emptyTuple, booleanType),
				functionType(emptyTuple, TOP()))
			pushLiteral(stringFrom("While_do_ is a stub."))
			call("Crash:_", bottom)
		}
		helper.defineMethod("Until_do_", TOP()) {
			argumentTypes(
				functionType(emptyTuple, booleanType),
				functionType(emptyTuple, TOP()))
			pushLiteral(stringFrom("Until_do_ is a stub."))
			call("Crash:_", bottom)
		}
		helper.defineMethod("map_through_", mostGeneralTupleType) {
			argumentTypes(
				mostGeneralTupleType,
				functionType(tuple(bottom), Types.ANY()))
			pushLiteral(stringFrom("map_through_ is a stub."))
			call("Crash:_", bottom)
		}
		helper.defineMethod("_↑+=_", TOP()) {
			argumentTypes(
				fromReadAndWriteTypes(mostGeneralTupleType, bottom),
				Types.ANY())
			pushLiteral(stringFrom("\"_↑+=_\" is a stub."))
			call("Crash:_", bottom)
		}
		helper.defineMethod("⌊_⌋", extendedIntegers) {
			argumentTypes(extendedIntegers)
			primitive = P_PushArgument1
			L1_doPushLocal(1)
		}
		helper.defineMethod("⌊_⌋", extendedIntegers) {
			argumentTypes(extendedIntegersMeta)
			L1_doPushLocal(1)
			call("_'s⁇genuine lower bound", extendedIntegers)
		}
		helper.defineMethod("⌊_⌋", wholeNumbers) {
			argumentTypes(tupleMeta)
			pushLiteral(stringFrom("\"⌊_⌋\" for tupleMeta is a stub."))
			call("Crash:_", bottom)
		}
		helper.defineMethod("⌊_⌋", bottom) {
			argumentTypes(bottomMeta)
			L1_doPushLocal(1)
			call("Crash:_", bottom)
		}

		helper.defineMethod("⌊_⌋is inclusive", booleanType) {
			argumentTypes(extendedIntegersMeta)
			pushLiteral(stringFrom("\"⌊_⌋is inclusive\" is a stub."))
			call("Crash:_", bottom)
		}
		helper.defineMethod("⌈_⌉", extendedIntegers) {
			argumentTypes(extendedIntegersMeta)
			pushLiteral(stringFrom("\"⌈_⌉\" is a stub."))
			call("Crash:_", bottom)
		}
		helper.defineMethod("⌈_⌉", inclusive(zero, positiveInfinity)) {
			argumentTypes(tupleMeta)
			pushLiteral(stringFrom("\"⌈_⌉\" for tupleMeta is a stub."))
			call("Crash:_", bottom)
		}
		helper.defineMethod("⌈_⌉", bottom) {
			argumentTypes(bottomMeta)
			L1_doPushLocal(1)
			call("Crash:_", bottom)
		}
		helper.defineMethod("⌈_⌉is inclusive", booleanType) {
			argumentTypes(extendedIntegersMeta)
			pushLiteral(stringFrom("\"⌈_⌉is inclusive\" is a stub."))
			call("Crash:_", bottom)
		}
		// Note that the result type is top, to satisfy primitive function
		// construction, but calls will use the stronger type, 'boolean'.
		helper.defineMethod("_∨_", TOP()) {
			argumentTypes(
				booleanType,
				functionType(emptyTuple, booleanType))
			primitive = P_ShortCircuitHelper
		}
		helper.defineMethod("_∨_", trueType) {
			argumentTypes(
				trueType,
				functionType(emptyTuple, booleanType))
			primitive = P_PushConstant
			pushLiteral(trueObject)
		}
		helper.defineMethod("{«_‡,»}ᵀ", instanceMeta(TOP())) {
			argumentTypes(
				tupleTypeForSizesTypesDefaultType(
					wholeNumbers,
					emptyTuple,
					Types.NONTYPE()))
			val instances = declareName("instances")

			L1_doPushLastLocal(instances)
			call("_→set", mostGeneralSetType())
			call("enumeration of_", anyMeta)
		}
		helper.defineMethod(
			"attempt extract_or_then_",
			TOP(),
			suppressLookup = true)
		{
			argumentTypes(
				zeroOrOneOf(SEND_PHRASE.mostGeneralType),
				PARSE_PHRASE.mostGeneralType,
				functionType(
					tuple(SEND_PHRASE.mostGeneralType),
					TOP()))
			declareName("optionalSend")
			declareName("transformedPhrase")
			declareName("action")

			pushLiteral(nil)
		}
		helper.defineMethod("attempt extract_or_then_", TOP()) {
			argumentTypes(
				tupleTypeForTypes(SEND_PHRASE.mostGeneralType),
				PARSE_PHRASE.mostGeneralType,
				functionType(
					tuple(SEND_PHRASE.mostGeneralType),
					TOP()))
			declareName("optionalSend")
			declareName("transformedPhrase")
			declareName("action")

			pushLiteral(stringFrom("Dummy non-trivial implementation 1"))
			call("Crash:_", bottom)
		}
		helper.defineMethod("attempt extract_or_then_", TOP()) {
			argumentTypes(
				tupleTypeForTypes(),
				SEND_PHRASE.mostGeneralType,
				functionType(
					tuple(SEND_PHRASE.mostGeneralType),
					TOP()))
			declareName("optionalSend")
			declareName("transformedPhrase")
			declareName("action")

			pushLiteral(stringFrom("Dummy non-trivial implementation 2"))
			call("Crash:_", bottom)
		}
		// Necessary for shortcutting the lookup in testFunctionTypePrint_2_2.
		helper.defineMethod("_[_]", bottomMeta) {
			argumentTypes(bottomMeta, naturalNumbers)
			pushLiteral(bottom)
		}
		helper.defineMethod("“_”", stringType) {
			argumentTypes(bottomMeta)
			declareName("arg")
			pushLiteral(stringFrom("⊥"))
		}
		helper.defineMethod("“_”", stringType) {
			argumentTypes(setMeta())
			declareName("aSetType")
			pushLiteral(stringFrom("some set type"))
		}
		helper.defineMethod("“_”", stringType) {
			argumentTypes(mapMeta())
			declareName("aMapType")
			pushLiteral(stringFrom("some map type"))
		}
		helper.defineMethod("“_”", stringType) {
			argumentTypes(instanceType(emptySet))
			declareName("theEmptySet")
			pushLiteral(stringFrom("∅"))
		}
		helper.defineMethod("“_”", stringType) {
			argumentTypes(instanceType(one))
			declareName("one")
			pushLiteral(stringFrom("1"))
		}
		helper.defineMethod("“_”", stringType) {
			argumentTypes(instanceType(two))
			declareName("two")
			pushLiteral(stringFrom("2"))
		}
		helper.defineMethod("(++_↑)", NUMBER()) {
			argumentTypes(fromReadAndWriteTypes(NUMBER(), bottom))
			val varArgument = declareName("var")
			// :: var ?= eject var + 1;
			L1_doPushLocal(varArgument)
			L1_doPushLocal(varArgument)
			call("eject_↑", NUMBER())
			pushLiteral(one)
			call("_+_", NUMBER())
			call("_`?=_", NUMBER())
			L1_doPop()
			// :: ↓var
			L1_doPushLastLocal(varArgument)
			call("↓_", NUMBER())
		}
		helper.defineMethod("«_‡max»", NUMBER()) {
			argumentTypes(oneOrMoreOf(NUMBER()))
			declareName("values")
			pushLiteral(stringFrom("«_‡max» is a stub"))
			call("Crash:_", bottom)
		}
		helper.defineMethod("<«_‡,»`…`|_.._>", tupleMeta) {
			argumentTypes(
				oneOrMoreOf(anyMeta),
				wholeNumbers,
				inclusive(zero, positiveInfinity))
			declareName("elementTypes")
			declareName("lowerBound")
			declareName("upperBound")
			pushLiteral(stringFrom("<«_‡,»`…`|_.._> is a stub"))
			call("Crash:_", bottom)
		}

		// Force lookup by value, otherwise only the bypassForTypeLookup will
		// get warmed up.  Specifically, we want the tree to dispatch by
		// constant hash first (looking for ⊥), then in the noMatch branch using
		// the tag.
		helper.lookup("“_”").bundleMethod
			.lookupByValuesFromList(listOf(bottom), null)
		helper.lookup("“_”").bundleMethod
			.lookupByValuesFromList(listOf(mostGeneralSetType()), null)

	}

	@AfterEach
	fun tearDown()
	{
		helper.runtime.destroy()
	}

	/** Check that we can create a function that adds 3 and 4 to produce 7. */
	@Test
	fun callAdditionTest()
	{
		val three = fromInt(3)
		val four = fromInt(4)
		val seven = fromInt(7)
		val rawFunction = helper.rawFunction(instanceType(seven)) {
			pushLiteral(fromInt(3))
			pushLiteral(four)
			call("_+_", returnType!!)
		}
		val result = helper.executeRawFunction(rawFunction)
		assertEquals(seven, result)

		helper.testOptimize(rawFunction)

		val result2 = helper.executeRawFunction(rawFunction)
		assertEquals(seven, result2)
	}

	/** Boundary and in-between values spanning the whole range of a long. */
	private val wideLongSamples = listOf(
		Long.MIN_VALUE, Long.MIN_VALUE + 1, -(1L shl 40) - 7, -1L, 0L, 1L,
		1L shl 31, 1L shl 32, (1L shl 41) + 3, Long.MAX_VALUE - 1,
		Long.MAX_VALUE)

	/**
	 * Optimize a function that applies a binary integer operation to two
	 * arguments of the given range, check that the optimized code uses an
	 * expected unboxed instruction, then run it on each pair of the samples,
	 * comparing against [BigInteger] arithmetic.
	 *
	 * @param name
	 *   The name of the operation's bundle.
	 * @param range
	 *   The type of both arguments.
	 * @param samples
	 *   The values to try for each argument.
	 * @param expectedInstruction
	 *   Whether an instruction is the expected unboxed one, or `null` if the
	 *   operation isn't expected to be unboxed.
	 * @param expected
	 *   The operation on [BigInteger]s.
	 * @param range2
	 *   The type of the second argument, if different.
	 * @param samples2
	 *   The values to try for the second argument, if different.
	 */
	private fun checkBinaryIntegerOperation(
		name: String,
		range: A_Type,
		samples: List<Long>,
		expectedInstruction: ((L2Instruction) -> Boolean)?,
		expected: (BigInteger, BigInteger) -> BigInteger,
		range2: A_Type = range,
		samples2: List<Long> = samples)
	{
		val rawFunction = helper.rawFunction(integers) {
			argumentTypes(range, range2)
			val a = declareName("a")
			val b = declareName("b")
			L1_doPushLastLocal(a)
			L1_doPushLastLocal(b)
			call(name, integers)
		}
		helper.testOptimize(rawFunction)
		// Make sure the operation happens in int registers.
		expectedInstruction?.let { isExpected ->
			assertTrue(
				rawFunction.finalL2Instructions.any {
					it is L2Instruction && isExpected(it)
				},
				"Expected unboxed $name on $range")
		}
		for (x in samples)
		{
			for (y in samples2)
			{
				val result = helper.executeRawFunction(
					rawFunction, listOf(fromLong(x), fromLong(y)))
				assertEquals(
					expected(BigInteger.valueOf(x), BigInteger.valueOf(y)),
					result.asBigInteger(),
					"$x $name $y")
			}
		}
	}

	/**
	 * Check that optimized addition, subtraction, and multiplication give exact
	 * results for operands beyond 32 bits.  The wide operand ranges force the
	 * checked operations, which fall back to boxed arithmetic when the result
	 * overflows a long.  The narrower ranges let the unchecked operations be
	 * used, since the result always fits in a long.
	 */
	@Test
	fun testLongArithmeticBeyondInt()
	{
		val wide = inclusive(Long.MIN_VALUE, Long.MAX_VALUE)
		val wideSamples = wideLongSamples
		val narrow = inclusive(-(1L shl 40), 1L shl 40)
		val narrowSamples = listOf(
			-(1L shl 40), -(1L shl 33) + 5, -1L, 0L, 7L, 1L shl 32, 1L shl 40)
		val forProduct = inclusive(-(1L shl 30), 1L shl 30)
		val productSamples =
			listOf(-(1L shl 30), -12345L, 0L, 99999L, 1L shl 30)
		checkBinaryIntegerOperation(
			"_+_",
			wide,
			wideSamples,
			{ it is L2_ADD_INT_TO_INT },
			BigInteger::add)
		// Operands of any integer type need a dynamic test that they're longs
		// before they can be unboxed.
		checkBinaryIntegerOperation(
			"_+_",
			integers,
			wideSamples,
			{ it is L2_JUMP_IF_KIND_OF_OBJECT },
			BigInteger::add)
		checkBinaryIntegerOperation(
			"_-_",
			wide,
			wideSamples,
			{ it is L2_SUBTRACT_INT_MINUS_INT },
			BigInteger::subtract)
		checkBinaryIntegerOperation(
			"_×_",
			wide,
			wideSamples,
			{ it is L2_MULTIPLY_INT_BY_INT },
			BigInteger::multiply)
		checkBinaryIntegerOperation(
			"_+_",
			narrow,
			narrowSamples,
			{ it.isBitLogicOperation(Add) },
			BigInteger::add)
		checkBinaryIntegerOperation(
			"_-_",
			narrow,
			narrowSamples,
			{ it.isBitLogicOperation(Sub) },
			BigInteger::subtract)
		checkBinaryIntegerOperation(
			"_×_",
			forProduct,
			productSamples,
			{ it.isBitLogicOperation(Mul) },
			BigInteger::multiply)
	}

	/**
	 * Check that optimized bitwise and, or, and xor give exact results for
	 * operands anywhere in the range of a long.
	 */
	@Test
	fun testLongBitwiseBeyondInt()
	{
		val wide = inclusive(Long.MIN_VALUE, Long.MAX_VALUE)
		checkBinaryIntegerOperation(
			"_bit∧_",
			wide,
			wideLongSamples,
			{ it.isBitLogicOperation(And) },
			BigInteger::and)
		checkBinaryIntegerOperation(
			"_bit∨_",
			wide,
			wideLongSamples,
			{ it.isBitLogicOperation(Or) },
			BigInteger::or)
		checkBinaryIntegerOperation(
			"_bit⊕_",
			wide,
			wideLongSamples,
			{ it.isBitLogicOperation(Xor) },
			BigInteger::xor)
	}

	/**
	 * Check that an elided local variable whose value lives in an int register
	 * beyond 32 bits keeps its whole value when its reified continuation
	 * becomes shared.  The callee pushes a label and writes it into a shared
	 * variable, which shares the caller's continuation.  That runs the freeze
	 * subgraph ([L2_ENTER_FREEZE]) of the chunk, which creates the elided
	 * local from values saved in the register dump, before the continuation
	 * resumes in L1.
	 */
	@Test
	fun testElidedLocalBeyondIntSurvivesSharing()
	{
		val sharedVariable =
			newVariableWithContentType(mostGeneralLabelType)
				.makeShared()
		defineShareCaller(sharedVariable)
		val rawFunction = helper.rawFunction(i64) {
			argumentTypes(i64, i64)
			val x = createLocal(variableTypeFor(i64))
			// :: x := a bit∧ b;
			L1_doPushLocal(1)
			L1_doPushLocal(2)
			call("_bit∧_", i64)
			L1_doSetLocal(x)
			// :: share caller;
			call("share caller", TOP())
			L1_doPop()
			// :: x
			L1_doGetLocal(x)
		}
		helper.testOptimize(rawFunction)
		assertTrue(
			rawFunction.finalL2Instructions.any {
				it is L2_ENTER_FREEZE
			},
			"Expected the local's creation to be elided across the call")
		for (value in listOf((1L shl 40) + 5, Long.MIN_VALUE, -7L))
		{
			sharedVariable.clearValue()
			val result = helper.executeRawFunction(
				rawFunction, listOf(fromLong(value), fromLong(-1L)))
			assertTrue(
				sharedVariable.hasValue()
					&& sharedVariable.getValue().descriptor.isShared,
				"Expected the callee to share a label")
			assertEquals(value, result.asBigInteger().toLong())
		}
	}

	/**
	 * Check that optimizing a function whose outer tuple type may be ⊥ leaves
	 * no [L2_IMPOSSIBLE_CODE] behind.  The function is a reduction of block #1
	 * of the semantic restriction of the list phrase notation in
	 * `Phrases.avail`:
	 *
	 * ```
	 * [
	 *     tTuple[1]'s semantic type;
	 *     variable := variable;
	 *     true
	 * ]
	 * ```
	 *
	 * Subscripting dispatches on whether `tTuple` is a tuple type or ⊥, and
	 * on the ⊥ path every value derived from it is the type ⊥, which is a
	 * legitimate value here.  None of those paths is impossible.  Both
	 * definitions of the semantic type and the variable's read and write are
	 * needed to provoke the impossible code.
	 */
	@Test
	fun testBottomTupleTypeLeavesNoImpossibleCode()
	{
		val tupleTypeType = defineBottomTupleTypeSubscript()
		val rawFunction = helper.rawFunction(trueType) {
			val tTuple = createOuter(tupleTypeType)
			val variable = createOuter(variableTypeFor(Types.ANY()))
			// :: tTuple[1]'s semantic type;
			L1_doPushLastOuter(tTuple)
			pushLiteral(one)
			call("_⟦_⟧", anyMeta)
			call("_'s⁇semantic type", topMeta)
			L1_doPop()
			// :: variable := variable;
			L1_doGetLastOuter(variable)
			L1_doSetOuter(variable)
			// :: true
			pushLiteral(trueObject)
		}
		helper.testOptimize(rawFunction)
		val impossible = rawFunction.l2Instructions
			.filterIsInstance<L2_IMPOSSIBLE_CODE>()
		assertTrue(
			impossible.isEmpty(),
			"Expected no impossible code, but found it in " +
				impossible.map { it.basicBlock().name() })
	}

	/**
	 * Check that a function whose outer tuple type may be ⊥ translates to a
	 * JVM chunk that passes verification.  The function is block #1 of the
	 * semantic restriction of the list phrase notation in `Phrases.avail`,
	 * without its final assignment:
	 *
	 * ```
	 * [ i : natural number |
	 *     phraseType ::= tTuple[i] ?→ phrase meta;
	 *     semanticType ::= phraseType's semantic type;
	 *     true ]
	 * ```
	 *
	 * A JVM local that the tuple type subscript's primitive reads must be
	 * written along every path that reaches it, or the class fails to load,
	 * and the translation fails with it.
	 */
	@Test
	fun testBottomTupleTypeTranslatesToVerifiableCode()
	{
		val phraseMeta = instanceMeta(PARSE_PHRASE.mostGeneralType)
		val tupleTypeType = defineBottomTupleTypeSubscript()
		val rawFunction = helper.rawFunction(trueType) {
			argumentTypes(naturalNumbers)
			val phraseType = createConstant(phraseMeta)
			val semanticType = createConstant(topMeta)
			val tTuple = createOuter(tupleTypeType)
			// :: phraseType ::= tTuple[i] ?→ phrase meta;
			L1_doPushLastOuter(tTuple)
			L1_doPushLastLocal(1)
			call("_⟦_⟧", anyMeta)
			pushLiteral(phraseMeta)
			call("_`?→_†", phraseMeta)
			L1Ext_doSetLocalSlot(phraseType)
			// :: semanticType ::= phraseType's semantic type;
			L1_doPushLastLocal(phraseType)
			call("_'s⁇semantic type", topMeta)
			L1Ext_doSetLocalSlot(semanticType)
			// :: true
			pushLiteral(trueObject)
		}
		helper.testOptimize(rawFunction)
	}

	/**
	 * Check that a reification whose save-all code splitting has duplicated
	 * still freezes correctly.  The function dispatches on its first argument,
	 * assigns an elided local, calls "share caller", then dispatches on the
	 * same argument again.  Code splitting copies the path between the two
	 * dispatches, call site included, so two save-alls fall through to the one
	 * continuation creation, whose freeze subgraph needs room in either one's
	 * register dump.
	 */
	@Test
	fun testFreezeWithSplitSaveAlls()
	{
		val sharedVariable =
			newVariableWithContentType(mostGeneralLabelType)
				.makeShared()
		defineShareCaller(sharedVariable)
		helper.defineMethod("sign of_", integers) {
			argumentTypes(integers)
			pushLiteral(fromInt(-1))
		}
		helper.defineMethod("sign of_", integers) {
			argumentTypes(naturalNumbers)
			pushLiteral(fromInt(1))
		}
		val rawFunction = helper.rawFunction(i64) {
			argumentTypes(i64, i64)
			val x = createLocal(variableTypeFor(i64))
			// :: sign of a;
			L1_doPushLocal(1)
			call("sign of_", integers)
			L1_doPop()
			// :: x := a bit∧ b;
			L1_doPushLocal(1)
			L1_doPushLocal(2)
			call("_bit∧_", i64)
			L1_doSetLocal(x)
			// :: share caller;
			call("share caller", TOP())
			L1_doPop()
			// :: sign of a;
			L1_doPushLocal(1)
			call("sign of_", integers)
			L1_doPop()
			// :: x
			L1_doGetLocal(x)
		}
		helper.testOptimize(rawFunction)
		val freezingCreates = rawFunction.l2Instructions
			.filterIsInstance<L2_CREATE_CONTINUATION>()
			.filter { it.freeze.edges.isNotEmpty() }
		assertTrue(
			freezingCreates.any { it.feedingSaveAllCount() > 1 },
			"Expected a freezing continuation creation fed by several " +
				"save-alls")
		for (value in listOf(5L, -7L, (1L shl 40) + 3))
		{
			sharedVariable.clearValue()
			val result = helper.executeRawFunction(
				rawFunction, listOf(fromLong(value), fromLong(-1L)))
			assertTrue(
				sharedVariable.hasValue()
					&& sharedVariable.getValue().descriptor.isShared,
				"Expected the callee to share a label")
			assertEquals(value, result.asBigInteger().toLong())
		}
	}

	/**
	 * Answer how many [L2_SAVE_ALL_AND_PC_TO_INT]s reach the receiver along
	 * their fall-through edges, perhaps through some jumps.
	 */
	private fun L2_CREATE_CONTINUATION.feedingSaveAllCount(): Int
	{
		val visited = mutableSetOf<L2BasicBlock>()
		val toVisit = mutableListOf(basicBlock())
		var count = 0
		while (toVisit.isNotEmpty())
		{
			val block = toVisit.removeLast()
			if (!visited.add(block)) continue
			block.predecessorEdges().forEach { edge ->
				when (val predecessor = edge.instruction)
				{
					is L2_SAVE_ALL_AND_PC_TO_INT -> count++
					is L2_JUMP -> toVisit.add(predecessor.basicBlock())
					else -> { }
				}
			}
		}
		return count
	}

	/**
	 * Answer the [L2Instruction]s of the receiver's optimized chunk.
	 */
	private val A_RawFunction.l2Instructions: List<L2Instruction>
		get() = finalL2Instructions

	/**
	 * Answer whether the receiver is in the block of a freeze subgraph, which
	 * starts with an [L2_ENTER_FREEZE].
	 */
	private val L2Instruction.isInFreezeBlock: Boolean
		get() = basicBlock().instructions().any { it is L2_ENTER_FREEZE }

	/**
	 * Define "share caller", which pushes a label for its caller and writes it
	 * into the given shared variable.  That shares the caller's continuation,
	 * which runs the caller's freeze subgraph if it has elided locals.
	 *
	 * @param sharedVariable
	 *   The shared variable to receive the label.
	 */
	private fun defineShareCaller(sharedVariable: A_Variable)
	{
		helper.defineMethod("share caller", TOP()) {
			L1Ext_doPushLabel()
			L1Ext_doSetLiteral(addLiteral(sharedVariable))
			pushLiteral(zero)
		}
	}

	/**
	 * Define "_'s⁇semantic type" for both expression phrase types and phrase
	 * type types, and a tuple type subscript "_⟦_⟧" that dispatches on whether
	 * its tuple type is a real tuple type, answering its element type, or ⊥,
	 * answering ⊥.  The subscript has a name of its own, so that the fixture's
	 * tuple subscript takes no part.  Looking up either of its definitions by
	 * its own signature is ambiguous, since ⊥ is an instance of every
	 * metatype, so its lookup tree is warmed by values instead, as calls
	 * would warm it.
	 *
	 * @return
	 *   The type of the tuple types that the subscript is warmed with, the
	 *   metatype of tuples of expression phrases.
	 */
	private fun defineBottomTupleTypeSubscript(): A_Type
	{
		val tupleTypeType =
			instanceMeta(zeroOrMoreOf(EXPRESSION_PHRASE.create(Types.ANY())))
		helper.definePrimitives(
			"_'s⁇semantic type" to P_PhraseExpressionType,
			"_'s⁇semantic type" to P_PhraseTypeExpressionType)
		helper.defineMethod("_⟦_⟧", anyMeta, suppressLookup = true) {
			argumentTypes(tupleMeta, naturalNumbers)
			primitive = P_TupleTypeAt
		}
		helper.defineMethod("_⟦_⟧", bottom, suppressLookup = true) {
			argumentTypes(instanceMeta(bottom), naturalNumbers)
			pushLiteral(bottom)
		}
		helper.lookupOrCreate("_⟦_⟧").bundleMethod.run {
			lookupByValuesFromList(listOf(bottom, one), null)
			lookupByValuesFromList(
				listOf(tupleTypeType.instance, one), null)
		}
		return tupleTypeType
	}

	/**
	 * Check that a read of an elided local whose creation is still postponed
	 * takes its value from that creation's initial value, so that the
	 * local's variable is never created outside a freeze subgraph.  The
	 * function assigns its argument to a local, then reads it twice, the
	 * second time clearing it, and adds the two reads.
	 */
	@Test
	fun testElidedLocalReadNeedsNoVariable()
	{
		val rawFunction = helper.rawFunction(integers) {
			argumentTypes(integers)
			val x = createLocal(variableTypeFor(integers))
			// :: x := a;
			L1_doPushLocal(1)
			L1_doSetLocal(x)
			// :: x + x
			L1_doGetLocal(x)
			L1_doGetLocalClearing(x)
			call("_+_", integers)
		}
		helper.testOptimize(rawFunction)
		val instructions = rawFunction.l2Instructions
		assertTrue(
			instructions.isNotEmpty(),
			"Expected the function to have an optimized chunk")
		assertTrue(
			instructions.none {
				it is L2_GET_VARIABLE
					|| it is L2_GET_VARIABLE_CLEARING_IF_MUTABLE
			},
			"Expected every read of the local to become a move")
		assertTrue(
			instructions.all {
				it !is L2_CREATE_VARIABLE || it.isInFreezeBlock
			},
			"Expected the local to be created only when frozen")
		val result = helper.executeRawFunction(rawFunction, listOf(fromInt(21)))
		assertEquals(fromInt(42), result)
	}

	/**
	 * A function without outers is known exactly, so its chunk uses the
	 * function as a constant, and the function captured on entry only passes
	 * through the strips.  Dead code elimination must notice that, and stop
	 * capturing it, so that no register holds it.
	 */
	@Test
	fun testExactFunctionIsNotCaptured()
	{
		val rawFunction = helper.rawFunction(integers) {
			argumentTypes(integers)
			L1_doPushLocal(1)
			L1_doPushLocal(1)
			call("_+_", integers)
		}
		assertEquals(0, rawFunction.numOuters)
		helper.testOptimize(rawFunction)
		val entries = rawFunction.l2Instructions
			.filterIsInstance<L2_ENTER_L2_CHUNK_FOR_CALL>()
		assertEquals(1, entries.size, "Expected one entry for a call")
		assertTrue(
			entries.single().writeFunction.elements.isEmpty(),
			"Expected the unused function not to be captured")
		val result = helper.executeRawFunction(rawFunction, listOf(fromInt(21)))
		assertEquals(fromInt(42), result)
	}

	/**
	 * Two calls in a row that dispatch on the variant of the same object test
	 * the variant only once.  The dispatch of the second call wishes its
	 * variant id were known exactly, which, traced back to the object, is a
	 * wish to know the object's variant.  Each arm of the first dispatch knows
	 * it, so code splitting keeps the arms apart through the merge after the
	 * first call, and each arm calls the matching definition of the second
	 * method directly.
	 */
	@Test
	fun testVariantIsDispatchedOncePerValue()
	{
		val dispatch = helper.defineVariantDispatch()
		val rawFunction = helper.rawFunction(mostGeneralTupleType) {
			argumentTypes(dispatch.commonType)
			// :: <first x, second x>
			L1_doPushLocal(1)
			call("first_", integers)
			L1_doPushLocal(1)
			call("second_", integers)
			L1_doMakeTuple(2)
		}
		helper.testOptimize(rawFunction)
		dispatch.assertSecondFollowsFirstDirectly(rawFunction)
		dispatch.assertComputesPairs(rawFunction)
	}

	/**
	 * A closing counts as consuming the outers it captures.  The function it
	 * makes holds them, so a mutable boxed integer read only by a closing must
	 * not be altered or offered to the recycling pool afterward, or a later
	 * boxing could overwrite the closure's outer in place.  Treating the
	 * capture as a destroying read is what keeps it out of the pool.  The
	 * function closes a block over the constant `c ::= a + 1`, then boxes
	 * `b + 2`, and answers both.
	 */
	@Test
	fun testClosingConsumesItsOuters()
	{
		val block = helper.rawFunction(integers) {
			val outer = createOuter(integers)
			// Touch the outer, so that the block is not just a primitive.
			L1_doPushOuter(outer)
			L1_doPop()
			L1_doPushOuter(outer)
		}
		val rawFunction = helper.rawFunction(mostGeneralTupleType) {
			argumentTypes(integers, integers)
			val c = createConstant(integers)
			// :: c ::= a + 1;
			L1_doPushLocal(1)
			pushLiteral(fromInt(1))
			call("_+_", integers)
			L1Ext_doSetLocalSlot(c)
			// :: <[c], b + 2>
			L1_doPushLastLocal(c)
			L1_doClose(1, addLiteral(block))
			L1_doPushLocal(2)
			pushLiteral(fromInt(2))
			call("_+_", integers)
			L1_doMakeTuple(2)
		}
		helper.testOptimize(rawFunction)
		val closings = rawFunction.l2Instructions.filter {
			it is L2_RUN_INFALLIBLE_PRIMITIVE
				&& it.primitive.constant === P_CloseFunction
		}
		assertTrue(closings.isNotEmpty(), "Expected the closing to be emitted")
		closings.forEach { closing ->
			val outers = (closing as L2_RUN_INFALLIBLE_PRIMITIVE)
				.arguments.elements.drop(1)
			assertTrue(
				closing.readsThatMightDestroy.containsAll(outers),
				"Expected the closing to consume its outers: $closing")
		}
		val result = helper.executeRawFunction(
			rawFunction, listOf(fromInt(100), fromInt(200)))
		assertEquals(fromInt(202), result.tupleAt(2))
		assertEquals(fromInt(101), result.tupleAt(1).outerVarAt(1))
	}

	/**
	 * Invoking a closure whose block only answers its outer reads the value
	 * it captured, without creating the closure or calling it.  The closing
	 * names the closure by its raw function and outers, so the invocation
	 * knows it will run that block's primitive, which answers the outer, and
	 * the outer is the value that was captured.  The closure is still made
	 * where a frame is reified or frozen, which needs it in a slot, but only
	 * there.
	 */
	@Test
	fun testInvokedClosureOfOuterAnswersCapturedValue()
	{
		val block = helper.rawFunction(integers) {
			primitive = P_PushLastOuter
			val outer = createOuter(integers)
			L1_doPushLastOuter(outer)
		}
		assertSame(P_PushLastOuter, block.codePrimitive())
		val rawFunction = helper.rawFunction(integers) {
			argumentTypes(integers)
			// :: invoke [x] with <>
			L1_doPushLocal(1)
			L1_doClose(1, addLiteral(block))
			pushLiteral(emptyTuple)
			call("Invoke_with tuple_", integers)
		}
		helper.testOptimize(rawFunction)
		val warm = rawFunction.l2Instructions.filterNot {
			it.basicBlock().isCold
		}
		assertTrue(
			warm.none { it is L2_INVOKE },
			"Expected no call of the closure: $warm")
		assertTrue(
			warm.none {
				it is L2_RUN_INFALLIBLE_PRIMITIVE
					&& it.primitive.constant === P_CloseFunction
			},
			"Expected the closure not to be made when warm: $warm")
		assertEquals(
			fromInt(42),
			helper.executeRawFunction(rawFunction, listOf(fromInt(42))))
	}

	/**
	 * A send that may reach either of two definitions is translated as a slow
	 * lookup and one call of whatever it finds, and code splitting expands the
	 * lookup into dispatch logic, splitting the call into one for each
	 * definition.  Each definition's body is a primitive, one answering its
	 * argument and one a constant, so each arm generates its answer in place
	 * of the call.  The only slow lookup left is the dispatch's cold fallback,
	 * for values the lookup tree has not been expanded to decide, and the
	 * only call left is the one of whatever that fallback finds.
	 */
	@Test
	fun testPolymorphicSendExpandsIntoDispatch()
	{
		val probe = "dispatch probe_"
		helper.defineMethod(probe, naturalNumbers) {
			primitive = P_PushArgument1
			argumentTypes(naturalNumbers)
			L1_doPushLastLocal(1)
		}
		helper.defineMethod(probe, integers) {
			argumentTypes(stringType)
			pushLiteral(two)
		}
		val definitions = helper.lookupOrCreate(probe).bundleMethod
			.definitionsTuple
		assertEquals(2, definitions.tupleSize)
		assertSame(
			P_PushArgument1,
			definitions.tupleAt(1).bodyBlock().code().codePrimitive())
		val rawFunction = helper.rawFunction(naturalNumbers) {
			argumentTypes(naturalNumbers.typeUnion(stringType))
			L1_doPushLocal(1)
			call(probe, naturalNumbers)
		}
		helper.testOptimize(rawFunction)
		val instructions = rawFunction.l2Instructions
		val lookups = instructions.filterIsInstance<L2_LOOKUP_BY_VALUES>()
		assertTrue(
			lookups.all {
				it.kind.constant == DispatchFallback && it.basicBlock().isCold
			},
			"Expected only the dispatch's cold fallback lookup: $instructions")
		assertTrue(
			instructions
				.filterIsInstance<L2_INVOKE>()
				.none { helper.knownFunctionOf(it) !== null },
			"Expected each arm to answer in place: $instructions")
		assertTrue(
			instructions.count { it is L2_INVOKE } <= lookups.size,
			"Expected calls only after fallback lookups: $instructions")
		assertEquals(
			fromInt(5),
			helper.executeRawFunction(rawFunction, listOf(fromInt(5))))
		assertEquals(
			two,
			helper.executeRawFunction(rawFunction, listOf(stringFrom("x"))))
		assertTrue(
			lookups.all { it.kind.constant.chargesReoptimization(it) },
			"Expected the dispatch's fallback to charge: $instructions")
	}

	/**
	 * A polymorphic send in cold code is never expanded into dispatch logic,
	 * since code splitting raises no wishes there.  Its successful lookups
	 * must therefore not charge reoptimization, which would only rebuild the
	 * same chunk, again and again.  Here the whole function is cold, since
	 * after the send it calls a method that never returns, as a primitive
	 * failure handler does when it raises an exception.
	 */
	@Test
	fun testColdPolymorphicSendDoesNotChargeReoptimization()
	{
		val probe = "cold dispatch probe_"
		helper.defineMethod(probe, integers) {
			argumentTypes(integers)
			pushLiteral(two)
		}
		helper.defineMethod(probe, Types.NUMBER()) {
			argumentTypes(Types.NUMBER())
			L1_doPushLastLocal(1)
		}
		val rawFunction = helper.rawFunction(bottom) {
			argumentTypes(Types.NUMBER())
			L1_doPushLocal(1)
			call(probe, Types.NUMBER())
			L1_doPop()
			pushLiteral(stringFrom("never returns"))
			call("Crash:_", bottom)
		}
		helper.testOptimize(rawFunction)
		val instructions = rawFunction.l2Instructions
		val lookups = instructions.filterIsInstance<L2_LOOKUP_BY_VALUES>()
		assertTrue(
			lookups.isNotEmpty()
				&& lookups.all {
					it.kind.constant == Expandable && it.basicBlock().isCold
				},
			"Expected only unexpanded lookups in cold code: $instructions")
		assertTrue(
			lookups.none { it.kind.constant.chargesReoptimization(it) },
			"Expected cold lookups not to charge: $instructions")
	}

	/**
	 * Expanding a placeholder instruction can split a cold block, continuing
	 * the rest of its code in a new block.  Coldness is recomputed after the
	 * expansion, so a polymorphic send there is still in a cold block, and
	 * its successful lookups do not charge reoptimization.  Here pushing a
	 * label expands into the code that reifies the caller, and the label is
	 * passed to a send in code that is cold, since it is followed by a call
	 * that never returns.
	 */
	@Test
	fun testColdSendAfterLabelDoesNotChargeReoptimization()
	{
		val probe = "cold label probe_with_"
		helper.defineMethod(probe, integers) {
			argumentTypes(Types.ANY(), integers)
			pushLiteral(two)
		}
		helper.defineMethod(probe, Types.NUMBER()) {
			argumentTypes(Types.ANY(), Types.NUMBER())
			L1_doPushLastLocal(2)
		}
		val rawFunction = helper.rawFunction(bottom) {
			argumentTypes(Types.NUMBER())
			L1Ext_doPushLabel()
			L1_doPushLocal(1)
			call(probe, Types.NUMBER())
			L1_doPop()
			pushLiteral(stringFrom("never returns"))
			call("Crash:_", bottom)
		}
		helper.testOptimize(rawFunction)
		val instructions = rawFunction.l2Instructions
		val lookups = instructions.filterIsInstance<L2_LOOKUP_BY_VALUES>()
		assertTrue(
			lookups.isNotEmpty()
				&& lookups.all { it.kind.constant == Expandable },
			"Expected only unexpanded lookups: $instructions")
		assertTrue(
			lookups.all { it.basicBlock().isCold },
			"Expected the lookups to be in cold blocks: $instructions")
		assertTrue(
			lookups.none { it.kind.constant.chargesReoptimization(it) },
			"Expected cold lookups not to charge: $instructions")
	}

	/**
	 * A send's result is checked against the type the call site expects,
	 * unless the function it calls guarantees that type.  Before dispatch is
	 * expanded the send may reach either of two definitions, only one of
	 * which guarantees it, so the check is generated.  The call claims the
	 * wish of that check to know its result meets the expected type, which
	 * expanding the dispatch can make true, so code splitting gives the
	 * definition that guarantees the type a call of its own whose result
	 * reaches the return unchecked.  The other definition's call is still
	 * checked.  Neither definition is a primitive, so both calls remain.
	 */
	@Test
	fun testReturnCheckSplitsAwayForGuaranteedDefinition()
	{
		val probe = "return check probe_"
		helper.defineMethod(probe, naturalNumbers) {
			argumentTypes(naturalNumbers)
			L1_doPushLocal(1)
			pushLiteral(one)
			call("_+_", naturalNumbers)
		}
		helper.defineMethod(probe, integers) {
			argumentTypes(stringType)
			pushLiteral(two)
			pushLiteral(fromInt(3))
			call("_+_", integers)
		}
		val guaranteed = helper.lookupOrCreate(probe).bundleMethod
			.definitionsTuple
			.single {
				it.bodySignature().argsTupleType.typeAtIndex(1)
					.equals(naturalNumbers)
			}
			.bodyBlock()
		assertNull(guaranteed.code().codePrimitive())
		val rawFunction = helper.rawFunction(naturalNumbers) {
			argumentTypes(naturalNumbers.typeUnion(stringType))
			L1_doPushLocal(1)
			call(probe, naturalNumbers)
		}
		helper.testOptimize(rawFunction)
		val instructions = rawFunction.l2Instructions
		assertTrue(
			instructions.any {
				it is L2_INVOKE_INVALID_MESSAGE_RESULT_FUNCTION
			},
			"Expected the other definition's result to be checked: " +
				"$instructions")
		val guaranteedCalls = instructions
			.filterIsInstance<L2_INVOKE>()
			.filter { helper.knownFunctionOf(it)?.equals(guaranteed) == true }
		assertTrue(
			guaranteedCalls.isNotEmpty(),
			"Expected a call of the guaranteeing definition: $instructions")
		guaranteedCalls.forEach { call ->
			// Follow the return edge along blocks with a single successor,
			// which a type check would not have.
			var block = call.ifReturnOrNull!!.targetBlock()
			while (block.successorEdges().size == 1)
			{
				block = block.successorEdges().single().targetBlock()
			}
			assertTrue(
				block.instructions().last() is L2_RETURN,
				"Expected the guaranteed result to reach the return " +
					"unchecked: $instructions")
		}
		assertEquals(
			fromInt(6),
			helper.executeRawFunction(rawFunction, listOf(fromInt(5))))
		assertEquals(
			fromInt(5),
			helper.executeRawFunction(rawFunction, listOf(stringFrom("x"))))
	}

	/**
	 * Answer the instructions among the given ones that test whether a value
	 * is the constant `true` or `false`.  Where a boolean was produced by
	 * branching code, such as an equality test generated in place, code
	 * splitting keeps the paths that produced each value apart, so that
	 * nothing has to test the boolean again.
	 *
	 * @param instructions
	 *   The [L2Instruction]s to search.
	 * @return
	 *   The tests of a boolean constant.
	 */
	private fun booleanRetests(
		instructions: List<L2Instruction>
	): List<L2Instruction> = instructions.filter {
		it is L2_JUMP_IF_EQUALS_CONSTANT
			&& (it.constant.constant.equals(trueObject)
				|| it.constant.constant.equals(falseObject))
	}

	/**
	 * A conditional whose condition is an equality test dispatches on the
	 * boolean that the test produces.  The equality test is generated in
	 * place as a branch, and code splitting keeps its true and false paths
	 * apart through the merge, so the dispatch on the boolean folds on each:
	 * nothing tests the boolean again, nothing is looked up, and nothing is
	 * called.
	 */
	@Test
	fun testBranchOnEqualityIsNotRetested()
	{
		val ten = fromInt(10)
		val twenty = fromInt(20)
		val thenBlock = helper.rawFunction(instanceType(ten)) {
			pushLiteral(ten)
		}
		val elseBlock = helper.rawFunction(instanceType(twenty)) {
			pushLiteral(twenty)
		}
		val rawFunction = helper.rawFunction(integers) {
			argumentTypes(integers)
			// :: If x = 0 then [10] else [20]
			L1_doPushLocal(1)
			pushLiteral(zero)
			call("_=_", booleanType)
			pushLiteral(createFunction(thenBlock, emptyTuple))
			pushLiteral(createFunction(elseBlock, emptyTuple))
			call("If_then_else_", integers)
		}
		helper.testOptimize(rawFunction)
		val instructions = rawFunction.l2Instructions
		assertTrue(
			booleanRetests(instructions).isEmpty(),
			"Expected the boolean not to be tested again: $instructions")
		assertTrue(
			instructions.none {
				it is L2_LOOKUP_BY_VALUES || it is L2_INVOKE
			},
			"Expected no lookup or call: $instructions")
		assertEquals(
			ten, helper.executeRawFunction(rawFunction, listOf(zero)))
		assertEquals(
			twenty, helper.executeRawFunction(rawFunction, listOf(one)))
	}

	/**
	 * A function that answers the boolean produced by an equality test
	 * generated in place answers `true` along one path and `false` along the
	 * other.  The return's wish to know its value exactly holds along both
	 * paths into the merge, but the paths know different values, so the wish
	 * survives and code splitting gives each path a return of its own
	 * constant.
	 */
	@Test
	fun testReturnOfBranchedBooleanIsSplitIntoConstantReturns()
	{
		val rawFunction = helper.rawFunction(booleanType) {
			argumentTypes(integers)
			// :: x = 0
			L1_doPushLocal(1)
			pushLiteral(zero)
			call("_=_", booleanType)
		}
		helper.testOptimize(rawFunction)
		val instructions = rawFunction.l2Instructions
		val returns = instructions.filterIsInstance<L2_RETURN>()
		assertTrue(
			returns.size >= 2,
			"Expected a return for each answer: $instructions")
		assertTrue(
			returns.all {
				it.returnValue.register().constant !== null
			},
			"Expected each return to answer a constant: $instructions")
		assertEquals(
			trueObject, helper.executeRawFunction(rawFunction, listOf(zero)))
		assertEquals(
			falseObject, helper.executeRawFunction(rawFunction, listOf(one)))
	}

	/**
	 * The arithmetic that seeds a Mersenne Twister's state,
	 * `(1812433253 × (x bit⊕ (x >> 30)) + i) bit∧ 4294967295`, where `x` is
	 * a u32 read from a tuple and checked as such, has every intermediate
	 * result within an i64.  So the shift, the exclusive or, the
	 * multiplication, the addition, and the masking are all generated as
	 * operations on ints, and no primitive is run on boxed values.
	 */
	@Test
	fun testMersenneSeedArithmeticOnU32IsUnboxed()
	{
		val rawFunction = helper.rawFunction(u32) {
			argumentTypes(mostGeneralTupleType, inclusive(1, 623))
			// :: (1812433253 × (t[1] bit⊕ (t[1] >> 30)) + i) bit∧ 4294967295
			pushLiteral(fromLong(1812433253L))
			L1_doPushLocal(1)
			pushLiteral(one)
			call("_[_]", u32)
			L1_doPushLocal(1)
			pushLiteral(one)
			call("_[_]", u32)
			pushLiteral(fromInt(30))
			call("_>>_", inclusive(0, 3))
			call("_bit⊕_", wholeNumbers)
			call("_×_", wholeNumbers)
			L1_doPushLocal(2)
			call("_+_", naturalNumbers)
			pushLiteral(fromLong(4294967295L))
			call("_bit∧_", u32)
		}
		helper.testOptimize(rawFunction)
		val instructions = rawFunction.l2Instructions
		assertTrue(
			instructions.none { it is L2_RUN_INFALLIBLE_PRIMITIVE },
			"Expected unboxed arithmetic: $instructions")
		assertEquals(
			fromLong(
				(1812433253L * (5L xor (5L shr 30)) + 7L) and 4294967295L),
			helper.executeRawFunction(
				rawFunction, listOf(tuple(fromInt(5)), fromInt(7))))
	}

	/**
	 * A Mersenne Twister's seeding computes an element from the last one and
	 * stores it into the state variable through an embedded method that
	 * ejects the variable's tuple and writes back a new one.  Ejecting can
	 * fall back to a call, so the element reaches the merge of that call's
	 * return and its re-entry after reification, where neither edge has
	 * computed it yet, but each can compute it by the same invocations.  It
	 * is carried past the merge and computed once on ints, rather than
	 * computed on each edge through boxed primitives and rejoined by phis.
	 */
	@Test
	fun testElementStoredThroughEmbeddedEjectIsComputedUnboxed()
	{
		val stateType = zeroOrMoreOf(u32)
		helper.defineMethod("_↑[1]:=_", TOP()) {
			argumentTypes(variableTypeFor(stateType), u32)
			// :: var ?= (eject var)[1]→element
			L1_doPushLocal(1)
			L1_doPushLocal(1)
			call("eject_↑", stateType)
			pushLiteral(one)
			L1_doPushLocal(2)
			call("_[_]→_", stateType)
			call("_`?=_", TOP())
		}
		val store = helper.lookupOrCreate("_↑[1]:=_").bundleMethod
			.definitionsTuple.single().bodyBlock().code()
		helper.testOptimize(store)
		val rawFunction = helper.rawFunction(TOP()) {
			argumentTypes(variableTypeFor(stateType), inclusive(1, 623))
			// :: x ::= (↓state)[1];
			// :: state↑[1] :=
			// ::     (1812433253 × (x bit⊕ (x >> 30)) + i) bit∧ 4294967295
			L1_doPushLocal(1)
			pushLiteral(fromLong(1812433253L))
			L1_doPushLocal(1)
			call("↓_", stateType)
			pushLiteral(one)
			call("_[_]", u32)
			L1_doPushLocal(1)
			call("↓_", stateType)
			pushLiteral(one)
			call("_[_]", u32)
			pushLiteral(fromInt(30))
			call("_>>_", inclusive(0, 3))
			call("_bit⊕_", wholeNumbers)
			call("_×_", wholeNumbers)
			L1_doPushLocal(2)
			call("_+_", naturalNumbers)
			pushLiteral(fromLong(4294967295L))
			call("_bit∧_", u32)
			call("_↑[1]:=_", TOP())
		}
		helper.testOptimize(rawFunction)
		val instructions = rawFunction.l2Instructions
		assertTrue(
			instructions.none { it is L2_RUN_INFALLIBLE_PRIMITIVE },
			"Expected unboxed arithmetic: $instructions")
		val state = newVariableWithContentType(stateType)
		state.setValue(tuple(fromInt(5)))
		helper.executeRawFunction(rawFunction, listOf(state, fromInt(7)))
		assertEquals(
			tuple(
				fromLong(
					(1812433253L * (5L xor (5L shr 30)) + 7L)
						and 4294967295L)),
			state.getValue())
	}

	/**
	 * A Mersenne Twister's seed element `y`, computed from a u32, is used as
	 * an int on one side of a conditional, which assigns `y + 1` to a local
	 * variable, and not at all on the other.  At the merge one incoming edge
	 * holds `y` in an int register, while the other knows it only by the
	 * invocations that compute it.  Using `y` after the merge computes it on
	 * ints along that other edge, rather than through boxed primitives that
	 * are then unboxed.
	 */
	@Test
	fun testSeedElementUsedOnOneSideOfMergeStaysUnboxed()
	{
		val mask = fromLong(4294967295L)
		val thenBlock = helper.rawFunction(TOP()) {
			val w = createOuter(variableTypeFor(wholeNumbers))
			val y = createOuter(u32)
			// :: w := y + 1;
			L1_doPushOuter(y)
			pushLiteral(one)
			call("_+_", naturalNumbers)
			L1_doSetOuter(w)
			// :: 0
			pushLiteral(zero)
		}
		val elseBlock = helper.rawFunction(TOP()) {
			pushLiteral(zero)
		}
		val rawFunction = helper.rawFunction(mostGeneralTupleType) {
			argumentTypes(mostGeneralTupleType, inclusive(1, 623), booleanType)
			val w = createLocal(variableTypeFor(wholeNumbers))
			val y = createConstant(u32)
			// :: w : whole number := 0;
			pushLiteral(zero)
			L1_doSetLocal(w)
			// :: y ::= (1812433253 × (t[1] bit⊕ (t[1] >> 30)) + i)
			// ::     bit∧ 4294967295;
			pushLiteral(fromLong(1812433253L))
			L1_doPushLocal(1)
			pushLiteral(one)
			call("_[_]", u32)
			L1_doPushLocal(1)
			pushLiteral(one)
			call("_[_]", u32)
			pushLiteral(fromInt(30))
			call("_>>_", inclusive(0, 3))
			call("_bit⊕_", wholeNumbers)
			call("_×_", wholeNumbers)
			L1_doPushLocal(2)
			call("_+_", naturalNumbers)
			pushLiteral(mask)
			call("_bit∧_", u32)
			L1Ext_doSetLocalSlot(y)
			// :: If flag then [w := y + 1; 0] else [0];
			L1_doPushLocal(3)
			L1_doPushLocal(w)
			L1_doPushLocal(y)
			L1_doClose(2, addLiteral(thenBlock))
			pushLiteral(createFunction(elseBlock, emptyTuple))
			call("If_then_else_", TOP())
			L1_doPop()
			// :: <(y + 1) bit∧ 4294967295, w>
			L1_doPushLocal(y)
			pushLiteral(one)
			call("_+_", naturalNumbers)
			pushLiteral(mask)
			call("_bit∧_", u32)
			L1_doGetLocal(w)
			L1_doMakeTuple(2)
		}
		helper.testOptimize(rawFunction)
		val instructions = rawFunction.l2Instructions
		val arithmetic = setOf<Primitive>(
			P_Addition,
			P_Multiplication,
			P_BitwiseXor,
			P_BitwiseAnd,
			P_BitShiftRight)
		assertTrue(
			instructions.none {
				it is L2_RUN_INFALLIBLE_PRIMITIVE
					&& it.primitive.constant in arithmetic
			},
			"Expected unboxed arithmetic: $instructions")
		val element = (1812433253L * (5L xor (5L shr 30)) + 7L) and 4294967295L
		val masked = fromLong((element + 1L) and 4294967295L)
		assertEquals(
			tuple(masked, fromLong(element + 1L)),
			helper.executeRawFunction(
				rawFunction, listOf(tuple(fromInt(5)), fromInt(7), trueObject)))
		assertEquals(
			tuple(masked, zero),
			helper.executeRawFunction(
				rawFunction,
				listOf(tuple(fromInt(5)), fromInt(7), falseObject)))
	}

	/**
	 * A local variable captured by a closure that is not embedded escapes
	 * where the closure is made, so a write after the capture must reach the
	 * variable itself, where the closure reads it, rather than dissolve into
	 * the variable's postponed creation after the closure has captured it.
	 * The function assigns `1`, closes a block over the variable, assigns
	 * `2`, invokes the block through `If_then_else_`, assigns `3`, and
	 * answers the block's answer and the variable's final value.
	 */
	@Test
	fun testWriteAfterCaptureIsSeenByClosure()
	{
		val readBlock = helper.rawFunction(TOP()) {
			val v = createOuter(variableTypeFor(integers))
			// :: v
			L1_doGetOuter(v)
		}
		val elseBlock = helper.rawFunction(TOP()) {
			pushLiteral(zero)
		}
		val rawFunction = helper.rawFunction(mostGeneralTupleType) {
			argumentTypes(booleanType)
			val v = createLocal(variableTypeFor(integers))
			// :: v : integer := 1;
			pushLiteral(one)
			L1_doSetLocal(v)
			// :: r ::= If flag then [v] (v := 2 between) else [0];
			L1_doPushLocal(1)
			L1_doPushLocal(v)
			L1_doClose(1, addLiteral(readBlock))
			pushLiteral(fromInt(2))
			L1_doSetLocal(v)
			pushLiteral(createFunction(elseBlock, emptyTuple))
			call("If_then_else_", TOP())
			// :: v := 3;
			pushLiteral(fromInt(3))
			L1_doSetLocal(v)
			// :: <r, v>
			L1_doGetLocal(v)
			L1_doMakeTuple(2)
		}
		helper.testOptimize(rawFunction)
		assertEquals(
			tuple(fromInt(2), fromInt(3)),
			helper.executeRawFunction(rawFunction, listOf(trueObject)))
		assertEquals(
			tuple(zero, fromInt(3)),
			helper.executeRawFunction(rawFunction, listOf(falseObject)))
	}

	/**
	 * Masking a number with a nonnegative constant answers a number no larger
	 * than the mask, whatever the number's own range.  Masking a code point
	 * in `[2048..65535]` with `63`, as UTF-8 encoding does, answers a value in
	 * `[0..63]`, so the masked value must not keep the code point's range,
	 * which is disjoint from the call's expected type and would make the rest
	 * of the function impossible.
	 */
	@Test
	fun testMaskedAndAnswersWithinTheMask()
	{
		val rawFunction = helper.rawFunction(inclusive(0, 63)) {
			argumentTypes(inclusive(2048, 65535))
			// :: codePoint bit∧ 63
			L1_doPushLocal(1)
			pushLiteral(fromInt(63))
			call("_bit∧_", inclusive(0, 63))
		}
		helper.testOptimize(rawFunction)
		val instructions = rawFunction.l2Instructions
		assertTrue(
			instructions.none { it is L2_IMPOSSIBLE_CODE },
			"Expected the masked value to be possible: $instructions")
		assertEquals(
			fromInt(0x2345 and 63),
			helper.executeRawFunction(rawFunction, listOf(fromInt(0x2345))))
	}

	/**
	 * Ejecting a local variable that has not been created yet dissolves
	 * into its postponed creation, which takes `nil` as its initial value, so
	 * that the variable is unassigned if it is created afterward.  The
	 * function assigns its argument to a local, ejects it, then answers the
	 * ejected value and the variable itself, which must then be created, and
	 * created unassigned.
	 */
	@Test
	fun testEjectOfPostponedLocalLeavesItUnassigned()
	{
		val rawFunction = helper.rawFunction(mostGeneralTupleType) {
			argumentTypes(integers)
			val x = createLocal(variableTypeFor(integers))
			// :: x := a;
			L1_doPushLocal(1)
			L1_doSetLocal(x)
			// :: <eject x, ↑x>
			L1_doPushLocal(x)
			call("eject_↑", integers)
			L1_doPushLocal(x)
			L1_doMakeTuple(2)
		}
		helper.testOptimize(rawFunction)
		val instructions = rawFunction.l2Instructions
		assertTrue(
			instructions.isNotEmpty(),
			"Expected the function to have an optimized chunk")
		assertTrue(
			instructions.none { it is L2_GET_VARIABLE_CLEARING },
			"Expected the eject to dissolve: $instructions")
		val result = helper.executeRawFunction(rawFunction, listOf(fromInt(5)))
		assertEquals(fromInt(5), result.tupleAt(1))
		assertFalse(
			result.tupleAt(2).hasValue(),
			"Expected the ejected variable to be unassigned")
	}

	/**
	 * A checked write of a value not known to fit a local variable that has
	 * not been created yet tests the value's type, and dissolves into the
	 * variable's postponed creation where the test passes, rather than
	 * creating the variable to write it.  The function assigns `1` to a local
	 * of `[1..10]`, writes its integer argument into it with `_?=_`, and
	 * answers the local.
	 *
	 * Where the test fails, the primitive's fallback is handed the variable,
	 * which realizes it, and that path rejoins the passing one after the
	 * call, so the variable is created there too.  Each creation must
	 * nevertheless carry the value that reached it: the passing path's holds
	 * the argument, and no write of the variable remains.
	 */
	@Test
	fun testCheckedWriteOfPostponedLocalDissolvesAfterTypeTest()
	{
		val rawFunction = helper.rawFunction(integers) {
			argumentTypes(integers)
			val x = createLocal(variableTypeFor(inclusive(1, 10)))
			// :: x := 1;
			pushLiteral(one)
			L1_doSetLocal(x)
			// :: ↑x ?= a;
			L1_doPushLocal(x)
			L1_doPushLocal(1)
			call("_`?=_", TOP())
			L1_doPop()
			// :: x
			L1_doGetLocal(x)
		}
		helper.testOptimize(rawFunction)
		val instructions = rawFunction.l2Instructions
		assertTrue(
			instructions.isNotEmpty(),
			"Expected the function to have an optimized chunk")
		assertTrue(
			instructions.none {
				it is L2_SET_VARIABLE || it is L2_SET_VARIABLE_NO_CHECK
			},
			"Expected the write to dissolve: $instructions")
		val creations = instructions
			.filterIsInstance<L2_CREATE_VARIABLE>()
			.filter { !it.isInFreezeBlock }
		assertTrue(
			creations.any { !it.initialValueOrNil.isConstantRead },
			"Expected a creation holding the argument: $creations")
		assertEquals(
			fromInt(5),
			helper.executeRawFunction(rawFunction, listOf(fromInt(5))))
	}

	/**
	 * A closure that captures a local variable, stored into that same
	 * variable, as a recursive block is, can't dissolve into the variable's
	 * postponed creation: the creation would take the closure as its initial
	 * value, while the closure needs the variable that the creation produces.
	 * The function declares a local `f`, assigns it a closure capturing `f`,
	 * and answers `f`'s value, which must be that closure, holding `f`.
	 */
	@Test
	fun testClosureCapturingItsOwnVariableIsStoredIntoIt()
	{
		val functionType = functionType(emptyTuple, TOP())
		val variableType = variableTypeFor(functionType)
		val rawFunction = helper.rawFunction(functionType) {
			argumentTypes()
			val f = createLocal(variableType)
			// :: f := [… f …];
			L1_doPushLocal(f)
			close(outers = listOf("f" to variableType), returnType = TOP())
			L1_doSetLocal(f)
			// :: f
			L1_doGetLocal(f)
		}
		helper.testOptimize(rawFunction)
		assertTrue(
			rawFunction.l2Instructions.isNotEmpty(),
			"Expected the function to have an optimized chunk")
		val closure = helper.executeRawFunction(rawFunction, emptyList())
		assertEquals(closure, closure.outerVarAt(1).getValue())
	}

	/**
	 * Checking that a sum in `[-9..11]`, held in an int register, is a
	 * natural number needs only to compare it with `1`, since the sum is
	 * already known not to exceed any natural number's upper bound.  The
	 * check is made on the int, without boxing it for a type test.
	 */
	@Test
	fun testKindCheckOfIntComparesOnlyTheBoundItNeeds()
	{
		val rawFunction = helper.rawFunction(naturalNumbers) {
			argumentTypes(inclusive(-10, 10))
			// :: x + 1, expected to be a natural number
			L1_doPushLocal(1)
			pushLiteral(one)
			call("_+_", naturalNumbers)
		}
		helper.testOptimize(rawFunction)
		val instructions = rawFunction.l2Instructions
		assertTrue(
			instructions.none { it is L2_JUMP_IF_KIND_OF_OBJECT },
			"Expected no type test of a boxed value: $instructions")
		val comparisons = instructions
			.filterIsInstance<L2_JUMP_IF_COMPARE_INT>()
		assertEquals(
			listOf(NumericComparator.GreaterOrEqual),
			comparisons.map { it.numericComparator.constant },
			"Expected only a lower bound comparison: $instructions")
		assertEquals(
			one,
			comparisons.single().int2.register().constant,
			"Expected the comparison to be with 1: $instructions")
		assertEquals(
			fromInt(6),
			helper.executeRawFunction(rawFunction, listOf(fromInt(5))))
	}

	/**
	 * Rounding a non-negative number down to a multiple of a positive one,
	 * as `(a ÷ d) × d`, cannot exceed the number, so the multiplication
	 * cannot overflow an i64 when the number is an i64, even though the
	 * product of the quotient's and the divisor's ranges could.  The
	 * multiplication is generated unchecked, as soon as the division and
	 * multiplication are generated in place of their calls (see
	 * [L2_MULTIPLY_INT_BY_INT.roundedDownBound]).
	 */
	@Test
	fun testRoundingDownToAMultipleCannotOverflow()
	{
		val rawFunction = helper.rawFunction(integers) {
			argumentTypes(inclusive(0L, 1L shl 62), inclusive(1, 1000))
			// :: (a ÷ d) × d
			L1_doPushLocal(1)
			L1_doPushLocal(2)
			call("_÷_", integers)
			L1_doPushLocal(2)
			call("_×_", integers)
		}
		helper.testOptimize(rawFunction)
		val instructions = rawFunction.l2Instructions
		assertTrue(
			instructions.none { it is L2_MULTIPLY_INT_BY_INT },
			"Expected the multiplication not to check for overflow: " +
				"$instructions")
		assertTrue(
			instructions.none { it is L2_INVOKE },
			"Expected no call: $instructions")
		val a = (1L shl 62) - 1
		assertEquals(
			fromLong(a / 1000 * 1000),
			helper.executeRawFunction(
				rawFunction, listOf(fromLong(a), fromInt(1000))))
	}

	/**
	 * An arithmetic primitive that generates unboxed code in place of its
	 * call falls back to the boxed computation where the unboxed code cannot
	 * answer.  Each later regeneration of the graph may generate the fallback
	 * in place again, but finds the same code: on the path where the
	 * argument is not an i64 its restriction says so, and on the path where
	 * the product overflowed, the fallback's answer is known not to be an
	 * i64 (see [BinaryIntGeneratorHelper.outputOutOfRange]).  So squaring an
	 * integer tests for i64 and multiplies unboxed once, without nesting
	 * another copy at each regeneration, and the boxed multiplication, which
	 * cannot fail on integers, runs directly rather than being called.
	 */
	@Test
	fun testPrimitiveFallbackIsNotExpandedAgain()
	{
		val rawFunction = helper.rawFunction(integers) {
			argumentTypes(integers)
			L1_doPushLocal(1)
			L1_doPushLocal(1)
			call("_×_", integers)
		}
		helper.testOptimize(rawFunction)
		val instructions = rawFunction.l2Instructions
		assertEquals(
			1,
			instructions.count { it is L2_MULTIPLY_INT_BY_INT },
			"Expected one unboxed multiplication: $instructions")
		assertTrue(
			instructions.none { it is L2_INVOKE },
			"Expected the boxed multiplication to run directly: " +
				"$instructions")
		assertEquals(
			fromInt(49),
			helper.executeRawFunction(rawFunction, listOf(fromInt(7))))
	}

	/**
	 * Adding two extended integers unboxes them only when both are i64s, so
	 * the two paths on which either test fails merge into one fallback.  The
	 * merge cannot keep either argument's own exclusion of i64, but the count
	 * of arguments in i64 (see [P_Satisfactions]) is at most one on both
	 * paths, and so after the merge.  Each later regeneration of the fallback
	 * therefore declines to generate the unboxed code again, so the sum
	 * tests each argument and adds unboxed once.  The fallback is the one
	 * call, since adding infinities can fail; after an overflow the
	 * arguments are i64s, whose sum cannot fail, so it runs directly.
	 */
	@Test
	fun testMergedPrimitiveFallbackIsNotExpandedAgain()
	{
		val rawFunction = checkMergedAdditionFallback(
			extendedIntegers, extendedIntegers, 1)
		assertEquals(
			positiveInfinity,
			helper.executeRawFunction(
				rawFunction, listOf(positiveInfinity, fromInt(5))))
	}

	/**
	 * Adding an integer to a whole number merges into one fallback the path
	 * where the integer is not an i64, which excludes i64 from it, and the
	 * path where the whole number is not, which narrows its type instead.
	 * Either way, the count of arguments in i64 (see [P_Satisfactions]) is
	 * at most one, and the union of those counts at the merge is too, so the
	 * fallback is not expanded again.  No call remains, since adding integers
	 * cannot fail.
	 */
	@Test
	fun testFallbackMergedWithNarrowedPathIsNotExpandedAgain()
	{
		checkMergedAdditionFallback(integers, wholeNumbers, 0)
	}

	/**
	 * Optimize a function that adds its two arguments, of the given types,
	 * and check that it tests each argument for i64 once, adds unboxed once,
	 * and makes the given number of calls, all from the fallback.  Then check
	 * that it adds small values, and values whose sum overflows an i64.
	 *
	 * @param aType
	 *   The type of the first argument.
	 * @param bType
	 *   The type of the second argument.
	 * @param expectedCalls
	 *   How many calls should remain.
	 * @return
	 *   The optimized raw function, for further checks.
	 */
	private fun checkMergedAdditionFallback(
		aType: A_Type,
		bType: A_Type,
		expectedCalls: Int
	): A_RawFunction
	{
		val sumType = extendedIntegers
		val rawFunction = helper.rawFunction(sumType) {
			argumentTypes(aType, bType)
			L1_doPushLocal(1)
			L1_doPushLocal(2)
			call("_+_", sumType)
		}
		helper.testOptimize(rawFunction)
		val instructions = rawFunction.l2Instructions
		assertEquals(
			1,
			instructions.count { it is L2_ADD_INT_TO_INT },
			"Expected one unboxed addition: $instructions")
		assertEquals(
			2,
			instructions.count { it is L2_JUMP_IF_KIND_OF_OBJECT },
			"Expected one i64 test per argument: $instructions")
		assertEquals(
			expectedCalls,
			instructions.count { it is L2_INVOKE },
			"Expected $expectedCalls call(s), on the fallback: $instructions")
		assertEquals(
			fromInt(7),
			helper.executeRawFunction(
				rawFunction, listOf(fromInt(3), fromInt(4))))
		assertEquals(
			fromLong(Long.MAX_VALUE).plusCanDestroy(one, false),
			helper.executeRawFunction(
				rawFunction, listOf(fromLong(Long.MAX_VALUE), one)))
		return rawFunction
	}

	/**
	 * A loop that exits when an equality test holds, and otherwise restarts,
	 * is warm throughout, so its wishes are granted, and the exit's test of
	 * the boolean folds on each of the equality test's paths.  The restart
	 * that makes the loop is translated as a call that never returns, whose
	 * return edge is unreachable, until it becomes a jump back to the loop's
	 * head.  The call is warm nonetheless (see [L2_INVOKE.isContinuingCallOf]),
	 * as is the jump back, so neither makes the code leading to it cold.
	 */
	@Test
	fun testLoopExitOnEqualityIsNotRetested()
	{
		val rawFunction = helper.rawFunction(integers) {
			argumentTypes(integers)
			// :: $loop;
			// :: Exit loop with x if x = 0;
			L1Ext_doPushLabel()
			L1_doPushLocal(1)
			L1_doPushLocal(1)
			pushLiteral(zero)
			call("_=_", booleanType)
			call("Exit_with_if_", TOP())
			L1_doPop()
			// :: Restart loop with <x - 1>
			L1Ext_doPushLabel()
			L1_doPushLastLocal(1)
			pushLiteral(one)
			call("_-_", integers)
			L1_doMakeTuple(1)
			call("Restart_with_", bottom)
		}
		helper.testOptimize(rawFunction)
		val instructions = rawFunction.l2Instructions
		val jumpBacks = instructions.filterIsInstance<L2_JUMP_BACK>()
		assertTrue(
			jumpBacks.isNotEmpty(),
			"Expected the restart to become a loop: $instructions")
		assertTrue(
			jumpBacks.none { it.basicBlock().isCold },
			"Expected the loop to be warm: $instructions")
		assertTrue(
			instructions.filterIsInstance<L2_RETURN>()
				.none { it.basicBlock().isCold },
			"Expected the loop's exit to be warm: $instructions")
		assertTrue(
			booleanRetests(instructions).isEmpty(),
			"Expected the boolean not to be tested again: $instructions")
		assertTrue(
			instructions.none { it is L2_LOOKUP_BY_VALUES },
			"Expected no slow lookup: $instructions")
		assertEquals(
			zero, helper.executeRawFunction(rawFunction, listOf(fromInt(3))))
	}

	/**
	 * Answer a function of three integers `a`, `b`, and `n`, which pushes a
	 * label, exits it with `a` if `n = 0`, and otherwise restarts it with the
	 * arguments that [restartArguments] pushes, followed by `n - 1`.
	 *
	 * @param restartArguments
	 *   How to push the restart's new `a` and `b`.
	 * @return
	 *   The [A_RawFunction].
	 */
	private fun loopOfThree(
		restartArguments: SimpleWriter.()->Unit
	): A_RawFunction = helper.rawFunction(integers) {
		argumentTypes(integers, integers, integers)
		// :: $loop;
		// :: Exit loop with a if n = 0;
		L1Ext_doPushLabel()
		L1_doPushLocal(1)
		L1_doPushLocal(3)
		pushLiteral(zero)
		call("_=_", booleanType)
		call("Exit_with_if_", TOP())
		L1_doPop()
		// :: Restart loop with <…, n - 1>
		L1Ext_doPushLabel()
		restartArguments()
		L1_doPushLocal(3)
		pushLiteral(one)
		call("_-_", integers)
		L1_doMakeTuple(3)
		call("Restart_with_", bottom)
	}

	/**
	 * Check the shape of a loop made by restarting a label: each
	 * [L2_JUMP_BACK] of the final code transfers every argument into the
	 * head's register for it itself, and in the inlinable graph, which is
	 * still in SSA form, the loop's head block begins with an [L2_LOOP_HEAD]
	 * and has no [L2_PHI]s, since the head writes the arguments supplied by
	 * the [L2_LOOP_ENTER] and each [L2_JUMP_BACK].
	 *
	 * @param rawFunction
	 *   The optimized [A_RawFunction] whose chunk loops.
	 */
	private fun assertLoopProtocol(rawFunction: A_RawFunction)
	{
		val instructions = rawFunction.l2Instructions
		val jumps = instructions.filterIsInstance<L2_JUMP_BACK>()
		assertTrue(
			jumps.isNotEmpty(),
			"Expected the restart to become a loop: $instructions")
		assertTrue(
			jumps.all {
				val size = it.arguments.elements.size
				size > 0 && it.headArguments.elements.size == size
			},
			"Expected each jump back to transfer its arguments: $jumps")
		val graph = (rawFunction.startingChunk as L2JVMChunk).inlinableGraph
		assertNotNull(graph, "Expected an inlinable graph")
		val heads = graph.basicBlockOrder.filter { block ->
			block.instructions().any { it is L2_LOOP_HEAD }
		}
		assertEquals(1, heads.size, "Expected one loop head: $heads")
		val head = heads.single()
		assertTrue(
			head.isLoopHead
				&& head.instructions().first() is L2_LOOP_HEAD
				&& head.instructions().none { it is L2_PHI<*> },
			"Expected a phi-free head: ${head.instructions()}")
	}

	/**
	 * A loop that restarts with its first two arguments swapped passes each
	 * head register's value to the other, a cycle that no sequence of
	 * register moves can perform without a temporary, but which the jump
	 * back transfers all at once.  Check the loop's shape (see
	 * [assertLoopProtocol]), and that an odd number of iterations answers the
	 * original second argument.
	 */
	@Test
	fun testLoopRestartWithSwappedArgumentsTradesTheirRegisters()
	{
		val rawFunction = loopOfThree {
			// :: <b, a, …>
			L1_doPushLocal(2)
			L1_doPushLocal(1)
		}
		helper.testOptimize(rawFunction)
		assertLoopProtocol(rawFunction)
		assertEquals(
			fromInt(20),
			helper.executeRawFunction(
				rawFunction, listOf(fromInt(10), fromInt(20), fromInt(3))))
		assertEquals(
			fromInt(10),
			helper.executeRawFunction(
				rawFunction, listOf(fromInt(10), fromInt(20), fromInt(4))))
	}

	/**
	 * A Fibonacci loop restarts with `<b, a + b, n - 1>`, so the old `b` in
	 * the head's second register must reach the head's first register, even
	 * though the head's second register receives the sum in the same
	 * restart.  Check the loop's shape (see [assertLoopProtocol]) and its
	 * answer.
	 */
	@Test
	fun testFibonacciLoopRestartTransfersTheOldValues()
	{
		val rawFunction = loopOfThree {
			// :: <b, a + b, …>
			L1_doPushLocal(2)
			L1_doPushLocal(1)
			L1_doPushLocal(2)
			call("_+_", integers)
		}
		helper.testOptimize(rawFunction)
		assertLoopProtocol(rawFunction)
		assertEquals(
			fromInt(55),
			helper.executeRawFunction(
				rawFunction, listOf(zero, one, fromInt(10))))
	}

	/**
	 * Check that freezing an elided local gives its variable the value of
	 * the local's latest assignment.  The function assigns one argument to the
	 * local, pushes the local's value, assigns the other argument to it, and
	 * calls a method that shares the caller's continuation.  The freeze
	 * subgraph must create the variable already holding the second argument,
	 * with the assignment folded into the creation rather than performed after
	 * it.  The continuation resumes in L1, which reads the local and adds it
	 * to the value pushed before the call.
	 */
	@Test
	fun testFrozenLocalHoldsLatestAssignment()
	{
		val sharedVariable =
			newVariableWithContentType(mostGeneralLabelType)
				.makeShared()
		defineShareCaller(sharedVariable)
		val rawFunction = helper.rawFunction(integers) {
			argumentTypes(integers, integers)
			val x = createLocal(variableTypeFor(integers))
			// :: x := a;
			L1_doPushLocal(1)
			L1_doSetLocal(x)
			// :: (x) + ...   (left on the stack)
			L1_doGetLocal(x)
			// :: x := b;
			L1_doPushLocal(2)
			L1_doSetLocal(x)
			// :: share caller;
			call("share caller", TOP())
			L1_doPop()
			// :: ... + x
			L1_doGetLocal(x)
			call("_+_", integers)
		}
		helper.testOptimize(rawFunction)
		val freezeInstructions =
			rawFunction.l2Instructions.filter { it.isInFreezeBlock }
		assertTrue(
			freezeInstructions.any { it is L2_CREATE_VARIABLE },
			"Expected the local's creation to be elided across the call")
		assertTrue(
			freezeInstructions.none {
				it is L2_SET_VARIABLE_NO_CHECK || it is L2_SET_VARIABLE
			},
			"Expected the assignments to be folded into the creation")
		for ((a, b) in listOf(3 to 4, -10 to 1000, 0 to 0))
		{
			sharedVariable.clearValue()
			val result = helper.executeRawFunction(
				rawFunction, listOf(fromInt(a), fromInt(b)))
			assertTrue(
				sharedVariable.hasValue(),
				"Expected the callee to share a label")
			assertEquals(fromInt(a + b), result)
		}
	}

	/**
	 * Check that freezing an elided local that has not yet been assigned
	 * creates an unassigned variable, which the code resumed in L1 can then
	 * assign and read.  The function calls a method that shares the caller's
	 * continuation before it assigns its local, then assigns its argument to
	 * the local and answers the local's value.
	 */
	@Test
	fun testFrozenUnassignedLocalCanBeAssigned()
	{
		val sharedVariable =
			newVariableWithContentType(mostGeneralLabelType)
				.makeShared()
		defineShareCaller(sharedVariable)
		val rawFunction = helper.rawFunction(integers) {
			argumentTypes(integers)
			val x = createLocal(variableTypeFor(integers))
			// :: share caller;
			call("share caller", TOP())
			L1_doPop()
			// :: x := a;
			L1_doPushLocal(1)
			L1_doSetLocal(x)
			// :: x
			L1_doGetLocal(x)
		}
		helper.testOptimize(rawFunction)
		assertTrue(
			rawFunction.l2Instructions.any {
				it is L2_CREATE_VARIABLE && it.isInFreezeBlock
			},
			"Expected the local's creation to be elided across the call")
		sharedVariable.clearValue()
		val result = helper.executeRawFunction(rawFunction, listOf(fromInt(7)))
		assertTrue(
			sharedVariable.hasValue(),
			"Expected the callee to share a label")
		assertEquals(fromInt(7), result)
	}

	/**
	 * Check that optimized division gives Avail's quotient, rounded toward
	 * negative infinity, for operands beyond 32 bits.  A positive divisor lets
	 * the unchecked division be used after sign checks, with negative dividends
	 * falling back to boxed arithmetic.  A divisor that might be -1 could
	 * produce 2^63, which needs the checked division.  A divisor that is always
	 * negative can't use the unboxed division at all.
	 */
	@Test
	fun testLongDivisionBeyondInt()
	{
		val floorDivide = { a: BigInteger, b: BigInteger ->
			val (quotient, remainder) = a.divideAndRemainder(b)
			when
			{
				remainder.signum() != 0 && remainder.signum() != b.signum() ->
					quotient - BigInteger.ONE
				else -> quotient
			}
		}
		checkBinaryIntegerOperation(
			"_÷_",
			inclusive(Long.MIN_VALUE, Long.MAX_VALUE),
			wideLongSamples,
			{ it.isBitLogicOperation(Div) },
			floorDivide,
			range2 = inclusive(1L, Long.MAX_VALUE),
			samples2 = listOf(1L, 2L, 3L, 7L, 1L shl 32, Long.MAX_VALUE))
		checkBinaryIntegerOperation(
			"_÷_",
			inclusive(Long.MIN_VALUE, Long.MAX_VALUE),
			wideLongSamples,
			{ it is L2_DIVIDE_INT_BY_INT },
			floorDivide,
			range2 = inclusive(-1L, 1L shl 40),
			samples2 = listOf(-1L, 1L, 3L, 1L shl 40))
		checkBinaryIntegerOperation(
			"_÷_",
			inclusive(Long.MIN_VALUE, Long.MAX_VALUE),
			wideLongSamples,
			null,
			floorDivide,
			range2 = inclusive(Long.MIN_VALUE, -1L),
			samples2 = listOf(Long.MIN_VALUE, -(1L shl 40), -3L, -1L))
	}

	/**
	 * Check that unboxed addition survives a merge with its own fallback.  A
	 * whole number may be beyond i64, so unboxing it can fail, falling back
	 * to the boxed addition, which cannot fail.  Within i64, adding a small
	 * negative number cannot overflow, so that path adds without a check.
	 * Where the two paths meet, the sum must still be produced by the
	 * unboxed addition along its own path, not discarded in favor of running
	 * the boxed addition after the merge.
	 */
	@Test
	fun testUnboxedAdditionSurvivesMergeWithFallback()
	{
		assertTrue(!wholeNumbers.isSubtypeOf(i64))
		checkBinaryIntegerOperation(
			"_+_",
			wholeNumbers,
			listOf(0L, 1L, 5L, 1L shl 40, Long.MAX_VALUE),
			{ it.isBitLogicOperation(Add) },
			BigInteger::add,
			range2 = inclusive(-5L, -1L),
			samples2 = listOf(-5L, -3L, -1L))
	}

	/**
	 * Check that optimized shifts use 64-bit shift counts: right shifts across
	 * the whole range of a long, and left shifts whose results fit in a long.
	 */
	@Test
	fun testLongShiftsBeyondInt()
	{
		checkBinaryIntegerOperation(
			"_>>_",
			inclusive(Long.MIN_VALUE, Long.MAX_VALUE),
			wideLongSamples,
			{ it.isBitLogicOperation(Shr) },
			{ a, b -> a.shiftRight(b.toInt()) },
			range2 = inclusive(0L, 63L),
			samples2 = listOf(0L, 1L, 31L, 32L, 33L, 63L))
		checkBinaryIntegerOperation(
			"_<<_",
			inclusive(-(1L shl 20), 1L shl 20),
			listOf(-(1L shl 20), -12345L, -1L, 0L, 1L, 99999L, 1L shl 20),
			{ it.isBitLogicOperation(Shl) },
			{ a, b -> a.shiftLeft(b.toInt()) },
			range2 = inclusive(0L, 40L),
			samples2 = listOf(0L, 1L, 31L, 32L, 40L))
	}

	/**
	 * Check that an optimized tuple subscript extracts long elements beyond 32
	 * bits into an int register.
	 */
	@Test
	fun testTupleLongAtBeyondInt()
	{
		val elements = listOf(
			Long.MIN_VALUE, -(1L shl 40), -1L, 0L, 1L shl 31, Long.MAX_VALUE)
		val rawFunction = helper.rawFunction(i64) {
			argumentTypes(zeroOrMoreOf(i64), inclusive(1, elements.size))
			val t = declareName("t")
			val i = declareName("i")
			L1_doPushLastLocal(t)
			L1_doPushLastLocal(i)
			call("_[_]", i64)
		}
		helper.testOptimize(rawFunction)
		assertTrue(
			rawFunction.finalL2Instructions.any {
				it is L2_TUPLE_LONG_AT_NO_FAIL
			},
			"Expected the element to be extracted as a long")
		val tupleOfLongs =
			tupleFromArray(*elements.map(::fromLong).toTypedArray())
		elements.forEachIndexed { zeroIndex, element ->
			val result = helper.executeRawFunction(
				rawFunction, listOf(tupleOfLongs, fromInt(zeroIndex + 1)))
			assertEquals(BigInteger.valueOf(element), result.asBigInteger())
		}
	}

	/**
	 * Check that an optimized bit test selects the right bit of any long,
	 * including the replicated sign bit at positions of 63 and beyond.
	 */
	@Test
	fun testLongBitTestBeyondInt()
	{
		val rawFunction = helper.rawFunction(booleanType) {
			argumentTypes(
				inclusive(Long.MIN_VALUE, Long.MAX_VALUE),
				inclusive(0L, 100L))
			val a = declareName("a")
			val b = declareName("b")
			L1_doPushLastLocal(a)
			L1_doPushLastLocal(b)
			call("_bit_", booleanType)
		}
		helper.testOptimize(rawFunction)
		assertTrue(
			rawFunction.finalL2Instructions.any {
				it is L2Instruction && it.isBitLogicOperation(SelectBit)
			},
			"Expected an unboxed bit selection")
		for (x in wideLongSamples)
		{
			for (y in listOf(0L, 1L, 31L, 32L, 62L, 63L, 64L, 100L))
			{
				val result = helper.executeRawFunction(
					rawFunction, listOf(fromLong(x), fromLong(y)))
				assertEquals(
					BigInteger.valueOf(x).testBit(y.toInt()),
					result.equals(trueObject),
					"bit $y of $x")
			}
		}
	}

	/**
	 * Test optimization of a function that asserts that the argument has only
	 * one instance, then extracts it.  This is a regression test.
	 */
	@Test
	fun optimizeInstanceTest()
	{
		val errorString = stringFrom("Expected single instance type")
		val constantErrorStringRawFunction = helper.rawFunction(
			instanceType(errorString))
		{
			pushLiteral(errorString)
		}
		constantErrorStringRawFunction.methodName = stringFrom("error string")
		val rawFunction = helper.rawFunction(Types.ANY()) {
			argumentTypes(instanceMeta(Types.ANY()))
			val t = declareName("t")

			L1_doPushLocal(t)
			call("`|_`|", inclusive(zero, positiveInfinity))
			pushLiteral(fromInt(1))
			call("_=_", booleanType)
			pushLiteral(
				createFunction(constantErrorStringRawFunction, emptyTuple))
			call("Assert:_with function_", TOP())
			L1_doPop()
			L1_doPushLastLocal(t)
			call("_'s⁇instances", mostGeneralSetType())
			call("_→tuple", mostGeneralTupleType)
			pushLiteral(fromInt(1))
			call("_[_]", Types.ANY())
		}

		helper.testOptimize(rawFunction)
	}

	/**
	 * Test optimization of a function that maps a tuple's elements through a
	 * function (same pattern as "map_through_".  This is a regression test.
	 */
	@Test
	fun optimizeTupleMapThrough()
	{
		val rawFunction = helper.rawFunction(mostGeneralTupleType) {
			argumentTypes(
				mostGeneralTupleType,
				functionType(
					tuple(bottom),
					Types.ANY()))
			createConstant(wholeNumbers) // tupleSize

			val aTuple = declareName("aTuple")
			val transformer = declareName("transformer")
			val tupleSize = declareName("tupleSize")

			// :: tupleSize := |aTuple|
			L1_doPushLocal(aTuple)
			call("`|_`|", wholeNumbers)
			L1Ext_doSetLocalSlot(tupleSize)

			// :: Exit outer with <> if tupleSize = 0
			L1Ext_doPushLabel()
			pushLiteral(emptyTuple)
			L1_doPushLocal(tupleSize)
			pushLiteral(zero)
			call("_=_", booleanType)
			call("Exit_with_if_", TOP())
			L1_doPop()

			// :: [...](1, tupleSize /→ n31,  aTuple, transformer)
			pushLiteral(
				createFunction(
					helper.createDummyRawFunction(
						arguments = listOf(
							"index" to inclusive(1, Int.MAX_VALUE),
							"end" to inclusive(1, Int.MAX_VALUE),
							"accumulator" to mostGeneralTupleType,
							"innerTuple" to mostGeneralTupleType,
							"innerTransformer" to
								functionType(tuple(bottom), Types.ANY())),
						returnType = mostGeneralTupleType),
					emptyTuple))
			pushLiteral(one)
			L1_doPushLastLocal(tupleSize)
			pushLiteral(inclusive(1, Int.MAX_VALUE))
			call("_`?→_†", inclusive(1, Int.MAX_VALUE))
			pushLiteral(emptyTuple)
			L1_doPushLastLocal(aTuple)
			L1_doPushLastLocal(transformer)
			L1_doMakeTuple (5)
			call("Invoke_with tuple_", mostGeneralTupleType)
		}

		helper.testOptimize(rawFunction)
	}

	/**
	 * Test optimization of a function that maps a tuple's elements through a
	 * function (same pattern as "any of_satisfies_[#1]", in Tuples, taking a
	 * one-argument predicate).  This is a regression test.
	 */
	@Test
	fun optimizeAnyOfSatisfies_1()
	{
		val rawFunction = helper.rawFunction(mostGeneralTupleType) {
			argumentTypes(
				naturalNumbers,
				wholeNumbers,
				mostGeneralTupleType,
				functionType(
					tuple(bottom),
					booleanType))
			createConstant(booleanType) // pastEnd
			createConstant(booleanType) // pass

			val index = declareName("index")
			val end = declareName("end")
			val innerTuple = declareName("innerTuple")
			val innerPredicate = declareName("innerPredicate")
			val pastEnd = declareName("pastEnd")
			val pass = declareName("pass")

			// :: $loop : boolean;
			// :: pastEnd ::= index > end;
			L1_doPushLocal(index)
			L1_doPushLocal(end)
			L1Ext_doPermute(addLiteral(tupleFromIntegerList(listOf(2, 1))))
			call("_②>_①", booleanType)
			L1Ext_doSetLocalSlot(pastEnd)

			// :: Exit outer with false if pastEnd;
			L1Ext_doPushLabel()
			pushLiteral(falseObject)
			L1_doPushLastLocal(pastEnd)
			call("Exit_with_if_", TOP())
			L1_doPop()

			// pass ::= innerPredicate(innerTuple[index]);
			L1_doPushLocal(innerPredicate)
			L1_doPushLocal(innerTuple)
			L1_doPushLocal(index)
			call("_[_]", Types.ANY())
			L1_doMakeTuple(1)
			call("Invoke_with tuple_", booleanType)
			L1Ext_doSetLocalSlot(pass)

			// :: Exit outer with true if pass;
			L1Ext_doPushLabel()
			pushLiteral(AtomDescriptor.trueObject)
			L1_doPushLastLocal(pass)
			call("Exit_with_if_", TOP())
			L1_doPop()

			// :: Restart loop
			//      with <index + 1, end, innerTuple, innerPredicate>;
			L1Ext_doPushLabel()
			L1_doPushLastLocal(index)
			pushLiteral(one)
			call("_+_", integerRangeType(two, true, positiveInfinity, false))
			L1_doPushLastLocal(end)
			L1_doPushLastLocal(innerTuple)
			L1_doPushLastLocal(innerPredicate)
			L1_doMakeTuple(4)
			call("Restart_with_", bottom)
		}

		helper.testOptimize(rawFunction)
	}

	/**
	 * Test optimization of a function that finds one more format site for
	 * pattern substitution.  This is equivalent to the addSite block in the
	 * Format module's "format sites for_" method.  This is a regression test.
	 */
	@Test
	fun optimizeFormatSitesFor_1()
	{
		val rawFunction = helper.rawFunction(mostGeneralTupleType) {
			val (description, text, escape) =
				listOf("description", "text", "escape").map {
					createAtom(stringFrom(it), nil)
				}
			val interpolationMode = enumerationWith(
				set(description, text, escape)
			)
			val formatSiteType = tupleTypeForTypes(
				stringType,
				interpolationMode,
				naturalNumbers,
				naturalNumbers)
			argumentTypes(
				Types.CHARACTER(),
				interpolationMode)
			// Arguments
			val closeDelimiter = 1
			val interpType = 2
			// Locals
			val start = createConstant(naturalNumbers)
			val varName = createConstant(stringType)
			// Outers
			val index = createOuter(variableTypeFor(naturalNumbers))
			val template = createOuter(stringType)
			val sites =
				createOuter(variableTypeFor(zeroOrMoreOf(formatSiteType)))

			assertEquals(closeDelimiter, declareName("closeDelimiter"))
			assertEquals(interpType, declareName("interpType"))
			assertEquals(start, declareName("start"))
			assertEquals(varName, declareName("varName"))
			declareName("index")
			declareName("template")
			declareName("sites")

			// :: start ::= index;
			L1_doGetOuter(index)
			L1Ext_doSetLocalSlot(start)
			// :: Do [...index...] while [...index,template,closeDelimiter...];
			L1_doPushOuter(index)
			close(
				outers = listOf(
					"index" to variableTypeFor(naturalNumbers)),
				returnType = TOP())
			L1_doPushOuter(index)
			L1_doPushOuter(template)
			L1_doPushLastLocal(closeDelimiter)
			close(
				outers = listOf(
					"index" to naturalNumbers,
					"template" to naturalNumbers,
					"closeDelimiter" to naturalNumbers),
				returnType = booleanType)
			call("Do_while_", TOP())
			L1_doPop()

			// :: If index - start = 1 then [...]
			L1_doGetOuter(index)
			L1_doPushLocal(start)
			call("_-_", integers)
			pushLiteral(one)
			call("_=_", booleanType)
			pushLiteral(
				createFunction(
					helper.createDummyRawFunction(
						returnType = TOP()),
					emptyTuple))
			call("If_then_", TOP())
			L1_doPop()

			// :: varName ::= template[start + 1..index - 1];
			L1_doPushLastOuter(template)
			L1_doPushLocal(start)
			pushLiteral(one)
			call("_+_", integerRangeType(two, true, positiveInfinity, false))
			L1_doGetOuter(index)
			pushLiteral(one)
			call("_-_", wholeNumbers)
			call("_[_.._]", stringType)
			L1Ext_doSetLocalSlot(varName)

			// sites += <varName, interpType, start, index>;
			L1_doPushLastOuter(sites)
			L1_doPushLastLocal(varName)
			L1_doPushLastLocal(interpType)
			L1_doPushLastLocal(start)
			L1_doGetLastOuter(index)
			L1_doMakeTuple(4)
			call("_↑+=_", TOP())
		}

		helper.testOptimize(rawFunction)
	}


	/**
	 * Using the same outer as an argument for two calls over-strengthened the
	 * restriction somehow, and failed during naive translation of the second
	 * call.  The argument for the second call had a restriction of ⊤, which is
	 * due to a default restriction being applied for the semantic value.  Say
	 * x is the semantic value for the slot for the first push of the outer,
	 * and y is the second push.  It calculated Int(Tag(x)) for dispatching the
	 * first call, performed complicated logic to do an inline division, and at
	 * the point of control flow merge prior to the next outer, it weakened the
	 * restriction on x to ⊤.  That's the defaultRestriction for boxed values,
	 * so tha might be where that restriction came from, but it's unclear why.
	 */
	@Test
	fun divisionSemanticRestriction_3_2()
	{
		val rawFunction = helper.rawFunction(mostGeneralTupleType) {
			argumentTypes()
			// Local constants:
			val numeratorMin = createConstant(extendedIntegers)
			val lowerInclusive = createConstant(booleanType)
			val numeratorMax = createConstant(extendedIntegers)
			val upperInclusive = createConstant(booleanType)
			// Outers:
			val numeratorRangeOuter = createOuter(extendedIntegersMeta)
			val denominatorOuter =
				createOuter(inclusive(zero, positiveInfinity))

			assertEquals(declareName("numeratorMin"), numeratorMin)
			assertEquals(declareName("lowerInclusive"), lowerInclusive)
			assertEquals(declareName("numeratorMax"), numeratorMax)
			assertEquals(declareName("upperInclusive"), upperInclusive)
			declareName("numeratorRangeOuter")
			declareName("denominatorOuter")

			// :: numeratorMin ::= ⌊numeratorRange⌋ ÷ denominator;
			L1_doPushOuter(numeratorRangeOuter)
			call("⌊_⌋", extendedIntegers)
			L1_doPushOuter(denominatorOuter)
			call("_÷_", extendedIntegers)
			L1Ext_doSetLocalSlot(numeratorMin)

			// :: lowerInclusive ::= ⌊numeratorRange⌋ is inclusive;
			L1_doPushOuter(numeratorRangeOuter)
			call("⌊_⌋is inclusive", booleanType)
			L1Ext_doSetLocalSlot(lowerInclusive)

			// :: numeratorMax ::= ⌈numeratorRange⌉ ÷ denominator;
			L1_doPushOuter(numeratorRangeOuter)
			call("⌈_⌉", extendedIntegers)
			L1_doPushOuter(denominatorOuter)
			call("_÷_", extendedIntegers)
			L1Ext_doSetLocalSlot(numeratorMax)

			// :: upperInclusive ::= ⌈numeratorRange⌉ is inclusive;
			L1_doPushLastOuter(numeratorRangeOuter)
			call("⌈_⌉is inclusive", booleanType)
			L1Ext_doSetLocalSlot(upperInclusive)

			// :: If denominator < 0 then [...] else [...];
			L1_doPushLastOuter(denominatorOuter)
			pushLiteral(zero)
			call("_<_", booleanType)
			pushLiteral(
				createFunction(
					helper.createDummyRawFunction(
						emptyList(), emptyList(), TOP()),
					emptyTuple))
			pushLiteral(
				createFunction(
					helper.createDummyRawFunction(
						emptyList(), emptyList(), TOP()),
					emptyTuple))
			call("If_then_else_", TOP())
		}

		helper.testOptimize(rawFunction)
	}

	/**
	 * The "_mod_" operation (modulus) produces the remainder from a division.
	 * This regression test is for an optimizer problem in Math.avail, with
	 * "_mod_" for [number, number]→number, specifically a dead code analysis
	 * that found no origin for Int(divisor-1).
	 */
	@Test
	fun modTest()
	{
		val rawFunction = helper.rawFunction(mostGeneralTupleType) {
			argumentTypes(NUMBER(), NUMBER())
			val dividend = declareName("dividend")
			val divisor = declareName("divisor")

			L1_doPushLocal(dividend)
			L1_doPushLocal(divisor)
			L1_doPushLastLocal(dividend)
			L1_doPushLastLocal(divisor)
			call("_÷_", NUMBER())
			call("⌊_⌋", NUMBER())
			call("_×_", NUMBER())
			call("_-_", NUMBER())
		}

		helper.testOptimize(rawFunction)
	}

	/**
	 * Test optimization of a function that constructs an integer interval tuple
	 * *or* fails if the delta is zero.  This is a regression test, taken from
	 * Tuple Tests.avail, "integer interval tuple".
	 *
	 * ```
	 * [
	 *     start : [-5..5],
	 *     end : [-5..5],
	 *     delta : [-5..5]
	 * |
	 *     expected : tuple := <>;
	 * ...
	 *     [
	 *         actual ::= start to end by delta;
	 *         // "Require:_=_" introduces temps tempActual1 and tempExpected1:
	 *         Require: actual = expected;
	 *         Require: 0 ≠ delta;
	 *     ]
	 * ...
	 * ]
	 * ```
	 *
	 * The actual problem was that during code splitting, the negative, zero,
	 * and positive cases for delta were split out as part of method dispatch,
	 * due to the presence of a delta=0 method definition.  Afterward, the
	 * control flow merged from the negative and positive cases, but led to a
	 * conservative type union for delta that included zero, causing the
	 * optimizer to believe that the final "Require:_" could fail.  Along that
	 * path, the semantic value propagation logic led to an impossible
	 * constraint for delta of both zero and not zero.  That happened because
	 * the *tag* included only {[TypeTag.NATURAL_NUMBER_TAG],
	 * [TypeTag.INTEGER_TAG]}, but not [TypeTag.WHOLE_NUMBER_TAG], so it deduced
	 * that zero should be excluded.  It did this after the control flow merge,
	 * at the point where delta was once again being compared to 0, and only
	 * along the ifTrue (Equal) branch.
	 *
	 * The general fix is to exclude branches where all but one edge lead to
	 * impossible cases (potentially hiding other problems that may exist during
	 * the big 2024-2025 L2 rework).
	 *
	 * The specific fix is to ensure that either the union of the delta ranges
	 * doesn't re-introduce zero (i.e., the `[-5..-1]` and `[1..5]` should
	 * produce a restriction that continues to exclude 0), and ensuring that the
	 * fact that the associated tag information excludes
	 * [TypeTag.WHOLE_NUMBER_TAG] should caause delta's restriction to likewise
	 * exclude 0.  Both are useful improvements.
	 */
	@Test
	fun optimizeIntegerIntervalTupleTest()
	{
		val rawFunction = helper.rawFunction(TOP()) {
			val minusToPlusFive = inclusive(-5, 5)
			val upToElevenValues = tupleTypeForSizesTypesDefaultType(
				inclusive(0, 11),
				emptyTuple,
				minusToPlusFive)
			argumentTypes()
			// Arguments:
			// Local constants:
			val actual = createConstant(upToElevenValues)
			declareName("actual")
			val tempActual1 = createConstant(upToElevenValues)
			declareName("tempActual1")
			val tempExpected1 = createConstant(mostGeneralTupleType)
			declareName("tempExpected1")
			val start = createOuter(minusToPlusFive)
			declareName("start")
			val end = createOuter(minusToPlusFive)
			declareName("end")
			val delta = createOuter(minusToPlusFive)
			declareName("delta")
			val expected = createOuter(variableTypeFor(mostGeneralTupleType))
			declareName("expected")

			// :: actual ::= start to end by delta;
			L1_doPushLastOuter(start)
			L1_doPushLastOuter(end)
			L1_doPushOuter(delta)
			call("_to_by_", upToElevenValues)
			L1Ext_doSetLocalSlot(actual)

			// :: tempActual1 := actual;
			L1_doPushLastLocal(actual)
			L1Ext_doSetLocalSlot(tempActual1)
			// :: tempExpected1 := expected;
			L1_doGetLastOuter(expected)
			L1Ext_doSetLocalSlot(tempExpected1)

			// :: Unless tempActual1 = tempExpected1 then [...];
			L1_doPushLocal(tempActual1)
			L1_doPushLocal(tempExpected1)
			call("_=_", booleanType)
			L1_doPushLastLocal(tempExpected1)
			L1_doPushLastLocal(tempActual1)
			close(
				outers = listOf(
					"tempExpected1" to minusToPlusFive,
					"tempActaul1" to minusToPlusFive),
				returnType = TOP())
			call("Unless_then_", TOP())
			L1_doPop()

			// :: Require: 0 ≠ delta;
			pushLiteral(zero)
			L1_doPushLastOuter(delta)
			call("_=_", booleanType)
			pushLiteral(falseObject)
			call("_=_", booleanType)
			call("Require:_", TOP())
		}

		helper.testOptimize(rawFunction)
	}

	/**
	 * This is a regression test for the Math Tests.avail, "bit∧" test, reduced
	 * to a smaller form that still exhibited the problem.
	 *
	 * It performs bitwise AND operations on powers of two, both positive and
	 * negative, to verify expected identities.
	 *
	 * The optimizer previously had trouble with this due to a pair of postponed
	 * [L2_BOX_INT] instructions that target two distinct semantic values that
	 * were already in the same synonym (because they were tested for equality
	 * earlier).  The fix was to make [L2Generator.forceTranslationForRead] more
	 * robust about existing synonyms and other postponed instructions that
	 * would populate them.
	 */
	@Test
	fun bitAndTestReduced()
	{
		val rawFunction = helper.rawFunction(TOP()) {
			// Arguments:
			val maxScale = 40
			argumentTypes(inclusive(1, maxScale))
			val i = declareName("i")

			// Local constants:
			val twoToMax = one.bitShift(fromInt(maxScale), false).makeShared()
			val twoToMaxM1 =
				twoToMax.noFailMinusCanDestroy(one, false).makeShared()
			val negTwoToMax =
				zero.noFailMinusCanDestroy(twoToMax, false).makeShared()
			val negTwo = fromInt(-2)

			val power = createConstant(inclusive(two, twoToMax))
			declareName("power")
			val tempActual4 = createConstant(inclusive(zero, twoToMaxM1))
			declareName("tempActual4")
			val tempExpected4 = createConstant(inclusive(one, twoToMaxM1))
			declareName("tempExpected4")
			val neg = createConstant(inclusive(negTwoToMax, negTwo))
			declareName("neg")
			val tempActual9 = createConstant(inclusive(zero, twoToMax))
			declareName("tempActual9")
			val tempExpected9 = createConstant(inclusive(two, twoToMax))
			declareName("tempExpected9")

			// ::  power ::= 1 << i;
			pushLiteral(one)
			L1_doPushLastLocal(i)
			call("_<<_", inclusive(two, twoToMax))
			L1Ext_doSetLocalSlot(power)

			// ::  tempActual4 ::= (power - 1) bit∧ (power - 1);
			L1_doPushLocal(power)
			pushLiteral(one)
			call("_-_", inclusive(one, twoToMaxM1))
			L1_doPushLocal(power)
			pushLiteral(one)
			call("_-_", inclusive(one, twoToMaxM1))
			call("_bit∧_", inclusive(zero, twoToMaxM1))
			L1Ext_doSetLocalSlot(tempActual4)
			// ::  tempExpected4 ::= power - 1;
			L1_doPushLocal(power)
			pushLiteral(one)
			call("_-_", inclusive(one, twoToMaxM1))
			L1Ext_doSetLocalSlot(tempExpected4)
			// ::  Unless tempActual4 = tempExpected4 then [ ... ]
			L1_doPushLocal(tempActual4)
			L1_doPushLocal(tempExpected4)
			call("_=_", booleanType)
			L1_doPushLastLocal(tempExpected4)
			L1_doPushLastLocal(tempActual4)
			close(
				outers = listOf(
					"tempExpected4" to inclusive(one, twoToMaxM1),
					"tempActual4" to inclusive(zero, twoToMaxM1)),
				returnType = bottom)
			call("Unless_then_", TOP())
			L1_doPop()

			// ::  neg ::= -power;
			L1_doPushLocal(power)
			call("-_", inclusive(negTwoToMax, negTwo))
			L1Ext_doSetLocalSlot(neg)

			// ::  tempActual9 ::= neg bit ∧ power;
			L1_doPushLastLocal(neg)
			L1_doPushLocal(power)
			call("_bit∧_", inclusive(zero, twoToMax))
			L1Ext_doSetLocalSlot(tempActual9)
			// ::  tempExpeected9 ::= power;
			L1_doPushLastLocal(power)
			L1Ext_doSetLocalSlot(tempExpected9)
			// ::  Unless tempActual9 = tempExpected9 then [ ... ];
			L1_doPushLocal(tempActual9)
			L1_doPushLocal(tempExpected9)
			call("_=_", booleanType)
			L1_doPushLastLocal(tempExpected9)
			L1_doPushLastLocal(tempActual9)
			close(
				outers = listOf(
					"tempExpected9" to inclusive(two, twoToMax),
					"tempActual9" to inclusive(zero, twoToMax)),
				returnType = bottom)
			call("Unless_then_", TOP())
		}

		helper.testOptimize(rawFunction)
	}

	/**
	 *
	 * This is a regression test for the Multiplication Tests.avail, an inner
	 * function of the "Multiplication ok" test.
	 *
	 * An outer `i` has been captured, and `j` is an argument, each in the range
	 * `[1..10]`.  The function checks `Require: i × j = j × i;`.
	 */
	@Test
	fun multiplicationCommutativityTest()
	{
		val rawFunction = helper.rawFunction(TOP()) {
			val inputRange = inclusive(1, 10)
			val productRange = inclusive(1, 100)

			// Arguments:
			argumentTypes(inputRange)
			val argJ = declareName("j")

			// Local constants:
			val tempActual = createConstant(productRange)
			declareName("tempActual")
			val tempExpected = createConstant(productRange)
			declareName("tempExpected")

			// Outers:
			val outerI = createOuter(inputRange)
			declareName("i")

			L1_doPushOuter(outerI)
			L1_doPushLocal(argJ)
			call("_×_", productRange)
			L1Ext_doSetLocalSlot(tempActual)
			L1_doPushLastLocal(argJ)
			L1_doPushLastOuter(outerI)
			call("_×_", productRange)
			L1Ext_doSetLocalSlot(tempExpected)
			L1_doPushLocal(tempActual)
			L1_doPushLocal(tempExpected)
			call("_=_", booleanType)
			L1_doPushLastLocal(tempExpected)
			L1_doPushLastLocal(tempActual)
			close(
				outers = listOf(
					"tempExpected" to productRange,
					"tempActual" to productRange),
				returnType = bottom)
			call("Unless_then_", TOP())
		}

		helper.testOptimize(rawFunction)
	}

	/**
	 * Regression test for the statement:
	 *   `Require: {1,2,"foo"}ᵀ ⊆ {1,2,3,4,"foo","bar"}ᵀ;`
	 *
	 * At the original site in the test `type algebra` of the `type test suite`,
	 * this line failed during initial code generaation while generating the
	 * polymorphic call to `"_⊆_"`.
	 */
	@Test
	fun isolatedLineFromTypeAlgebraTest()
	{
		val rawFunction = helper.rawFunction(booleanType) {
			pushLiteral(fromInt(1))
			pushLiteral(fromInt(2))
			pushLiteral(stringFrom("foo"))
			L1_doMakeTuple(3)
			call(
				"{«_‡,»}ᵀ",
				instanceMeta(
					enumerationWith(
						setFromCollection(
							listOf(
								fromInt(2),
								fromInt(1),
								stringFrom("foo"))))))
			pushLiteral(fromInt(1))
			pushLiteral(fromInt(2))
			pushLiteral(fromInt(3))
			pushLiteral(fromInt(4))
			pushLiteral(stringFrom("foo"))
			pushLiteral(stringFrom("bar"))
			L1_doMakeTuple(6)
			call(
				"{«_‡,»}ᵀ",
				instanceMeta(
					enumerationWith(
						setFromCollection(
							listOf(
								fromInt(2),
								fromInt(1),
								fromInt(3),
								fromInt(4),
								stringFrom("foo"),
								stringFrom("bar"))))))
			call("_⊆_", booleanType)
		}

		helper.testOptimize(rawFunction)
	}

	/**
	 * Taken from the test `"two intercepts (value-producing)"`.  If we push the
	 * empty tuple, push 1, then call ```"_[_]"```, it works, but if the tuple
	 * is stored in a local variable first, the discovery of the stronger type
	 * (`<>'s type`) is discovered during a postponement phase, while also
	 * postponing creation of the local, still unescaped, variable.
	 */
	@Test
	fun testTupleAtAlwaysFails()
	{
		val rawFunction = helper.rawFunction(Types.ANY()) {
			createLocal(variableTypeFor(mostGeneralTupleType))
			val t = declareName("t")

			pushLiteral(emptyTuple)
			L1_doSetLocal(t)
			L1_doGetLocalClearing(t)
			pushLiteral(fromInt(1))
			call("_[_]", Types.ANY())
		}

		helper.testOptimize(rawFunction)
	}

	/**
	 * Taken from the semantic restriction of "_bit∧_"#1 in Math.avail.
	 *
	 * TODO Verify problem after resolution.
	 *
	 * During some rework, the synonym building mechanism during postponement
	 * was failing to emit a move to populate the destination semantic values,
	 * so there were no definitions that included those semantic values.
	 */
	@Test
	fun testBitAndSemanticRestriction()
	{
		val nonemptySetOfExtendedInteger =
			setTypeForSizesContentType(naturalNumbers, extendedIntegers)
		val setOfOneOrTmoExtendedIntegers =
			setTypeForSizesContentType(inclusive(1, 2), extendedIntegers)
		val rawFunction = helper.rawFunction(nonemptySetOfExtendedInteger) {
			argumentTypes(extendedIntegers, extendedIntegers)
			val x = declareName("x")
			val y = declareName("y")

			// :: x
			L1_doPushLocal(x)
			// :: [ xi : integer | ... y ... x ... ]
			L1_doPushLocal(y)
			L1_doPushLocal(x)
			close(
				arguments = listOf("xi" to integers),
				outers = listOf(
					"y" to extendedIntegers,
					"x" to extendedIntegers),
				returnType = setOfOneOrTmoExtendedIntegers)
			// [ ... y ... x ... ]
			L1_doPushLastLocal(y)
			L1_doPushLastLocal(x)
			close(
				outers = listOf(
					"y" to extendedIntegers,
					"x" to extendedIntegers),
				returnType = setOfOneOrTmoExtendedIntegers)
			// :: cast x into [xi : integer | ...] else [...]
			call("Cast|cast_into_else_", setOfOneOrTmoExtendedIntegers)
		}

		helper.testOptimize(rawFunction)
	}

	/**
	 * Regression test for conditionalStyler in Very Early Definers.avail.
	 *
	 * The problem was simply that the fallback lookup code (the slow lookup
	 * to which dispatch logic sends the cases it leaves undecided) was calling
	 * [L2ValueManifest]`.readBoxed()`, which has since been removed to avoid
	 * confusion, instead of [L2GeneratorInterface.readBoxed].
	 */
	@Test
	fun testConditionalStyler()
	{
		val sendType = SEND_PHRASE.mostGeneralType
		val optionalSendType = zeroOrOneOf(sendType)

		val rawFunction = helper.rawFunction(TOP()) {
			argumentTypes(optionalSendType, PARSE_PHRASE.mostGeneralType)
			val optionalOriginal = declareName("optionalOriginal")
			val transformed = declareName("transformed")

			// :: attempt extract optionalOriginal
			//    or transformed
			//    then [original : send phrase | ...]
			L1_doPushLastLocal(optionalOriginal)
			L1_doPushLastLocal(transformed)
			pushLiteral(
				createFunction(
					helper.createDummyRawFunction(
						arguments = listOf(
							"original" to sendType),
						returnType = TOP()),
					emptyTuple))
			call("attempt extract_or_then_", TOP())
		}

		helper.testOptimize(rawFunction)
	}

	/**
	 * Regression test for code generated for calls to [P_ExtractSubtuple],
	 * originally encountered in the IPv4 address lexer, extracting the numeric
	 * string for the second octet.
	 *
	 * The encountered problem only showed up during the second round of code
	 * splitting, where a split path along which the start of the subrange was
	 * beyond i32, but the fallback instruction had a restriction
	 *
	 * The problem was simply that the fallback lookup code (the slow lookup
	 * to which dispatch logic sends the cases it leaves undecided) was calling
	 * [L2ValueManifest]`.readBoxed()`, which has since been removed to avoid
	 * confusion, instead of [L2GeneratorInterface.readBoxed].
	 */
	@Test
	fun testTupleSubrange()
	{
		val rawFunction = helper.rawFunction(mostGeneralSetType()) {
			argumentTypes(mostGeneralTupleType, naturalNumbers, naturalNumbers)
			val source = declareName("source")
			val firstOctetPosition = declareName("firstOctetPosition")
			val line = declareName("line")

			val iVariableType = variableTypeFor(naturalNumbers)
			val twoOrMore = integerRangeType(two, true, positiveInfinity, false)

			createLocal(iVariableType)
			val i = declareName("i")
			createConstant(wholeNumbers)
			val size = declareName("size")
			createConstant(stringType)
			val firstOctetText = declareName("firstOctetText")
			createConstant(naturalNumbers)
			val secondOctetPosition = declareName("secondOctetPosition")
			createConstant(stringType)
			val secondOctetText = declareName("secondOctetText")
			createConstant(naturalNumbers)
			val thirdOctetPosition = declareName("thirdOctetPosition")
			createConstant(stringType)
			val thirdOctetText = declareName("thirdOctetText")
			createConstant(naturalNumbers)
			val fourthOctetPosition = declareName("fourthOctetPosition")
			createConstant(stringType)
			val fourthOctetText = declareName("fourthOctetText")

			// Label
			/*val body =*/ declareName("body")

			// :: $body : {token+|};
			// :: i : natural number := firstOctetPosition;
			L1_doPushLocal(firstOctetPosition)
			L1_doSetLocal(i)

			// :: size ::= |source|;
			L1_doPushLocal(source)
			call("`|_`|", wholeNumbers)
			L1Ext_doSetLocalSlot(size)

			// :: While i ≤ size ∧ source[i] is an Arabic numeral do [i++;];
			L1_doPushLocal(i)
			L1_doPushLocal(size)
			L1_doPushLocal(source)
			close(
				outers = listOf(
					"i" to iVariableType,
					"size" to wholeNumbers,
					"source" to stringType),
				returnType = booleanType)

			L1_doPushLocal(i)
			close(
				outers = listOf(
					"i" to iVariableType),
				returnType = TOP())
			call("While_do_", TOP())
			L1_doPop()

			// :: Exit body with ∅ if i > size ∨ source[i] ≠ ¢.;
			L1Ext_doPushLabel()
			pushLiteral(emptySet)
			L1_doGetLocal(i)
			L1_doPushLocal(size)
			L1Ext_doPermute(addLiteral(tupleFromIntegerList(listOf(2, 1))))
			call("_②>_①", booleanType)
			L1_doPushLocal(source)
			L1_doPushLocal(i)
			close(
				outers = listOf(
					"source" to stringType,
					"i" to iVariableType),
				returnType = booleanType)
			call("_∨_", booleanType)
			call("Exit_with_if_", TOP())
			L1_doPop()

			// :: firstOctetText ::= source[firstOctetPosition..i-1];
			L1_doPushLocal(source)
			L1_doPushLocal(firstOctetPosition)
			L1_doGetLocal(i)
			pushLiteral(one)
			call("_-_", wholeNumbers)
			call("_[_.._]", stringType)
			L1Ext_doSetLocalSlot(firstOctetText)

			// :: secondOctetPosition ::= i + 1;
			L1_doGetLocal(i)
			pushLiteral(one)
			call("_+_", twoOrMore)
			L1Ext_doSetLocalSlot(secondOctetPosition)

			// :: Do [i++;] while i ≤ size ∧ source[i] is an Arabic numeral;
			L1_doPushLocal(i)
			close(
				outers = listOf(
					"i" to iVariableType),
				returnType = TOP())
			L1_doPushLocal(i)
			L1_doPushLocal(size)
			L1_doPushLocal(source)
			close(
				outers = listOf(
					"i" to iVariableType,
					"size" to wholeNumbers,
					"source" to stringType),
				returnType = booleanType)
			call("Do_while_", TOP())
			L1_doPop()

			// :: Exit body with ∅ if i > size ∨ source[i] ≠ ¢.;
			L1Ext_doPushLabel()
			pushLiteral(emptySet)
			L1_doGetLocal(i)
			L1_doPushLocal(size)
			L1Ext_doPermute(addLiteral(tupleFromIntegerList(listOf(2, 1))))
			call("_②>_①", booleanType)
			L1_doPushLocal(source)
			L1_doPushLocal(i)
			close(
				outers = listOf(
					"source" to stringType,
					"i" to iVariableType),
				returnType = booleanType)
			call("_∨_", booleanType)
			call("Exit_with_if_", TOP())
			L1_doPop()

			// :: secondOctetText ::= source[secondOctetPosition..i-1];
			L1_doPushLocal(source)
			L1_doPushLastLocal(secondOctetPosition)
			L1_doGetLocal(i)
			pushLiteral(one)
			call("_-_", wholeNumbers)
			call("_[_.._]", stringType)
			L1Ext_doSetLocalSlot(secondOctetText)

			// :: thirdOctetPosition ::= i + 1;
			L1_doGetLocal(i)
			pushLiteral(one)
			call("_+_", twoOrMore)
			L1Ext_doSetLocalSlot(thirdOctetPosition)

			// :: Do [i++;] while i ≤ size ∧ source[i] is an Arabic numeral;
			L1_doPushLocal(i)
			close(
				outers = listOf(
					"i" to iVariableType),
				returnType = TOP())
			L1_doPushLocal(i)
			L1_doPushLocal(size)
			L1_doPushLocal(source)
			close(
				outers = listOf(
					"i" to iVariableType,
					"size" to wholeNumbers,
					"source" to stringType),
				returnType = booleanType)
			call("Do_while_", TOP())
			L1_doPop()

			// :: Exit body with ∅ if i > size ∨ source[i] ≠ ¢.;
			L1Ext_doPushLabel()
			pushLiteral(emptySet)
			L1_doGetLocal(i)
			L1_doPushLocal(size)
			L1Ext_doPermute(addLiteral(tupleFromIntegerList(listOf(2, 1))))
			call("_②>_①", booleanType)
			L1_doPushLocal(source)
			L1_doPushLocal(i)
			close(
				outers = listOf(
					"source" to stringType,
					"i" to iVariableType),
				returnType = booleanType)
			call("_∨_", booleanType)
			call("Exit_with_if_", TOP())
			L1_doPop()

			// :: thirdOctetText ::= source[thirdOctetPosition..i-1];
			L1_doPushLocal(source)
			L1_doPushLastLocal(thirdOctetPosition)
			L1_doGetLocal(i)
			pushLiteral(one)
			call("_-_", wholeNumbers)
			call("_[_.._]", stringType)
			L1Ext_doSetLocalSlot(thirdOctetText)

			// :: fourthOctetPosition ::= i + 1;
			L1_doGetLocal(i)
			pushLiteral(one)
			call("_+_", twoOrMore)
			L1Ext_doSetLocalSlot(fourthOctetPosition)

			// :: Do [i++;] while i ≤ size ∧ source[i] is an Arabic numeral;
			L1_doPushLocal(i)
			close(
				outers = listOf(
					"i" to iVariableType),
				returnType = TOP())
			L1_doPushLocal(i)
			L1_doPushLocal(size)
			L1_doPushLocal(source)
			close(
				outers = listOf(
					"i" to iVariableType,
					"size" to wholeNumbers,
					"source" to stringType),
				returnType = booleanType)
			call("Do_while_", TOP())
			L1_doPop()

			// :: If i = fourthOctetPosition then [Reject parse...];
			L1_doGetLocal(i)
			L1_doPushLocal(fourthOctetPosition)
			call("_=_", booleanType)
			pushLiteral(
				createFunction(
					helper.createDummyRawFunction(returnType = bottom),
					emptyTuple))
			call("If_then_", TOP())
			L1_doPop()

			// :: fourthOctetText ::= source[fourthOctetPosition..i-1];
			L1_doPushLocal(source)
			L1_doPushLastLocal(fourthOctetPosition)
			L1_doGetLocal(i)
			pushLiteral(one)
			call("_-_", wholeNumbers)
			call("_[_.._]", stringType)
			L1Ext_doSetLocalSlot(fourthOctetText)


			// :: cast
			// :: 	map each x of
			// :: 		<
			// :: 			firstOctetText,
			// :: 			secondOctetText,
			// :: 			thirdOctetText,
			// :: 			fourthOctetText
			// :: 		>
			// :: 	through [x (base 10)]
			// :: into
			// :: [
			// :: 	octets : <byte…|4>
			// :: |
			// :: 	{...}
			// :: ]
			// :: else
			// :: [ Reject parse... ]
			L1_doPushLastLocal(firstOctetText)
			L1_doPushLastLocal(secondOctetText)
			L1_doPushLastLocal(thirdOctetText)
			L1_doPushLastLocal(fourthOctetText)
			L1_doMakeTuple(4)
			pushLiteral(
				createFunction(
					helper.createDummyRawFunction(
						arguments = listOf(
							"x" to stringType),
						returnType = u8),
					emptyTuple))
			call("map_through_", tupleTypeForTypes(u8, u8, u8, u8))

			L1_doPushLastLocal(source)
			L1_doPushLastLocal(firstOctetPosition)
			L1_doPushLastLocal(i)
			L1_doPushLastLocal(line)
			close(
				arguments = listOf(
					"octets" to tupleTypeForTypes(u8, u8, u8, u8)),
				outers = listOf(
					"source" to stringType,
					"firstOctetPosition" to naturalNumbers,
					"i" to iVariableType,
					"line" to naturalNumbers),
				returnType = mostGeneralSetType())
			pushLiteral(
				createFunction(
					helper.createDummyRawFunction(returnType = bottom),
					emptyTuple))
			call("Cast|cast_into_else_", mostGeneralSetType())
		}

		helper.testOptimize(rawFunction)
	}

	/**
	 * Regression test for the inner block of "Cast|cast_into«_‡,»«else_»" (from
	 * Casts.avail), which failed with an NPE due to [P_ParamTypeAt] not
	 * accounting correctly for postponed instructions producing the function
	 * type.  This appeared when the postponement mechanism was converted from
	 * being a special pass to being allowed whenever semantic values are used
	 * to tie together writes and reads (versus just registers in later phases).
	 */
	@Test
	fun testCastIntoElseInnerBlock()
	{
		val twoOrMore = integerRangeType(two, true, positiveInfinity, false)
		val elseType = zeroOrOneOf(functionType(emptyTuple, TOP()))
		val resultType = functionType(tuple(bottom), TOP())
		val caseEntryType = functionType(tuple(bottom), TOP())

		val rawFunction = helper.rawFunction(resultType) {
			argumentTypes(naturalNumbers)
			val index = declareName("index")

			// Local constants
			createConstant(booleanType)
			val pastEnd = declareName("pastEnd")
			createConstant(booleanType)
			val typeMatches = declareName("typeMatches")

			// Label
			/*val body =*/ declareName("body")

			// Outers
			val outerCaseTuple = createOuter(
				tupleTypeForSizesTypesDefaultType(
					twoOrMore, emptyTuple, caseEntryType))
			declareName("caseTuple")
			val outerElse = createOuter(elseType)
			declareName("else")
			val outerValue = createOuter(Types.ANY())
			declareName("value")

			// :: $body : [⊥]→⊤;
			// :: pastEnd ::= |caseTuple| < index;
			L1_doPushOuter(outerCaseTuple)
			call("`|_`|", twoOrMore)
			L1_doPushLocal(index)
			call("_<_", booleanType)
			L1Ext_doSetLocalSlot(pastEnd)

			// :: Exit body with [v : any | ...] if pastEnd;
			L1Ext_doPushLabel()
			L1_doPushOuter(outerElse)
			close(
				arguments = listOf("v" to Types.ANY()),
				outers = listOf("outerElse" to elseType),
				returnType = resultType)
			L1_doPushLastLocal(pastEnd)
			call("Exit_with_if_",TOP())
			L1_doPop()

			// :: typeMatches ::= value ∈ caseTuple[index]'s type[1];
			L1_doPushOuter(outerValue)
			L1_doPushOuter(outerCaseTuple)
			L1_doPushLocal(index)
			call("_[_]", caseEntryType)
			call("_'s⁇type", instanceMeta(caseEntryType))
			pushLiteral(one)
			call("_[_]", anyMeta)
			call("_∈_", booleanType)
			L1Ext_doSetLocalSlot(typeMatches)

			// :: Exit body with caseTuple[index] if typeMatches;
			L1Ext_doPushLabel()
			L1_doPushOuter(outerCaseTuple)
			L1_doPushLocal(index)
			call("_[_]", caseEntryType)
			L1_doPushLastLocal(typeMatches)
			call("Exit_with_if_", TOP())
			L1_doPop()

			// :: Restart body with <index + 1>
			L1Ext_doPushLabel()
			L1_doPushLastLocal(index)
			pushLiteral(one)
			call("_+_", naturalNumbers)
			L1_doMakeTuple(1)
			call("Restart_with_", bottom)
		}

		helper.testOptimize(rawFunction)
	}

	/**
	 * Regression test for the macro expansion of the "≤" chain in the first
	 * line of the repeated block of "next integer within range", in the
	 * "pRNG test suite (pseudo-random number generation).
	 *
	 * The first and third input arguments are constant-valued (1 and 6,
	 * respectively), which led to reads of them being replaced with constants.
	 * This caused the registers to have infinitesimal lifetimes, and not be
	 * considered to interfere with each other. They were thus mapped to the
	 * same garbage register.  But the combined definition list then had a
	 * restriction to 1 and a subsequent (intersected) restriction to 6, which
	 * led to an impossible restriction (⊥), which propagated backward to make
	 * the whole graph raise an unconditional impossible restriction exception.
	 *
	 * The resolution *wasn't* to update the coloring algorithm to add an
	 * interference edge between garbage outpet registers of an instruction,
	 * although that probably would have worked.  Instead, when the generator is
	 * [WithFixedRegisterMap], it avoids generating [L2_IMPOSSIBLE_CODE] when a
	 * bottom-restricted synonym is detected.
	 */
	@Test
	fun testLessOrEqualChainInNextIntegerWithinRange()
	{
		val onesType = instanceType(one)
		val oneToSix = inclusive(1, 6)
		val sixesType = instanceType(fromInt(6))

		val rawFunction = helper.rawFunction(booleanType) {
			argumentTypes(onesType, oneToSix, sixesType)
			val arg1 = declareName("arg1")
			val arg2 = declareName("arg2")
			val arg3 = declareName("arg3")

			// Label
			/*val exit =*/ declareName("exit")

			// :: Exit exit with false if ¬(arg1 ≤ arg2);
			L1Ext_doPushLabel()
			pushLiteral(falseObject)
			L1_doPushLocal(arg1)
			L1_doPushLocal(arg2)
			call("_≤_", booleanType)
			pushLiteral(falseObject)
			call("_=_", booleanType)
			call("Exit_with_if_", TOP())
			L1_doPop()

			// :: Exit exit with false if ¬(arg2 ≤ arg3);
			L1Ext_doPushLabel()
			pushLiteral(falseObject)
			L1_doPushLastLocal(arg2)
			L1_doPushLastLocal(arg3)
			call("_≤_", booleanType)
			pushLiteral(falseObject)
			call("_=_", booleanType)
			call("Exit_with_if_", TOP())
			L1_doPop()

			// :: true
			pushLiteral(trueObject)
		}

		helper.testOptimize(rawFunction)
		assert(rawFunction.finalL2Instructions
			.none { it is L2_IMPOSSIBLE_CODE })
	}

	/**
	 * Synchronization's "Signal_" has a block that handles a non-empty queue.
	 * When it invokes `queue[2..]`, a macro that resolves to
	 * `queue[2..|queue|]`, the primitive [P_ExtractSubtuple] attempts to
	 * perform range checks before reaching, on the happy path, an
	 * [L2_RUN_INFALLIBLE_PRIMITIVE] of itself.  During the check, it performs
	 * a subtraction `2 - 1`, which produces 1, which was not being placed in
	 * the same synonym as the 1 that was input to the subtraction.
	 *
	 * This was fixed generally at the point where a postponable instruction is
	 * added, detecting production of a constant value and ensuring that the
	 * semantic constant gets included and agglomerated with any existing
	 * synonym containing an equal semantic constant, otherwise postponing a
	 * constant move in place of the original instruction.
	 *
	 * NOTE: This test exercises object type creation code, and should be kept
	 * as an example usage of it until some other unit test uses it.  At that
	 * point this test should be removed, since it has already had its problem
	 * distilled into the far more succinct [testSubtupleFrom2].
	 */
	@Test
	fun testSignalBlock3()
	{
		// Create the atoms and object types used in the code.
		val synchronizationDeviceType =
			helper.objectType("synchronization device", true) { }
		val parkingQueueType = zeroOrMoreOf(mostGeneralFiberType())
		val nonreentrantMutexType =
			helper.objectType(
				"nonreentrant mutex",
				explicit = true,
				supertype = synchronizationDeviceType
			) {
				"mutex name"(nonemptyStringType)
				"owner"(variableTypeFor(mostGeneralFiberType()))
				"parked fibers"(variableTypeFor(parkingQueueType))
			}
		val reentrantMutexType = helper.objectType(
			"reentrant mutex",
			explicit = true,
			supertype = nonreentrantMutexType
		) { }
		val conditionType = helper.objectType(
			"condition",
			explicit = true
		) {
			"originating monitor"(reentrantMutexType)
			"condition predicate"(functionType(emptyTuple, booleanType))
			"parked fibers"(parkingQueueType)
		}
		val monitorType = helper.objectType(
			"monitor",
			explicit = false,
			reentrantMutexType
		) {
			"signaler fibers"(variableTypeFor(parkingQueueType))
		}

		val rawFunction = helper.rawFunction(TOP()) {
			argumentTypes()

			// Local constants
			val mutex = createConstant(monitorType)
			declareName("mutex")
			val head = createConstant(mostGeneralFiberType())
			declareName("head")
			val tupleTemp = createConstant(parkingQueueType)
			declareName("tupleTemp")

			// Outers
			val aCondition = createOuter(conditionType)
			declareName("aCondition")
			val queue = createOuter(variableTypeFor(parkingQueueType))
			declareName("queue")

			// :: mutex ::= aCondition's originating monitor;
			L1_doPushLastOuter(aCondition)
			callNewDummy(
				"_'s⁇originating monitor",
				listOf(conditionType),
				monitorType)
			L1Ext_doSetLocalSlot(mutex)

			// :: Ignore: priority enqueue current fiber on
			// ::     ↑mutex's signaler fibers;
			call("current fiber", mostGeneralFiberType())
			L1_doPushLocal(mutex)
			callNewDummy(
				"`↑_'s⁇signaler fibers",
				listOf(monitorType),
				variableTypeFor(parkingQueueType))
			callNewDummy(
				"priority enqueue_on_",
				listOf(
					mostGeneralFiberType(),
					variableTypeFor(parkingQueueType)),
				booleanType)
			callNewDummy(
				"Ignore:_",
				listOf(Types.ANY()),
				TOP())
			L1_doPop()

			// :: head ::= ↓queue[1];
			L1_doPushOuter(queue)
			call("↓_", parkingQueueType)
			pushLiteral(one)
			call("_[_]", mostGeneralFiberType())
			L1Ext_doSetLocalSlot(head)

			// :: queue ?= ↓queue[2..];
			L1_doPushOuter(queue)
			L1_doPushLastOuter(queue)
			call("↓_", parkingQueueType)
			L1Ext_doSetLocalSlot(tupleTemp)
			L1_doPushLocal(tupleTemp)
			pushLiteral(two)
			L1_doPushLastLocal(tupleTemp)
			call("`|_`|", wholeNumbers)
			call("_[_.._]", parkingQueueType)
			call("_`?=_", TOP())
			L1_doPop()

			// :: Ignore: priority enqueue head on ↑mutex's parked fibers;
			L1_doPushLocal(head)
			L1_doPushLocal(mutex)
			callNewDummy(
				"`↑_'s⁇parked fibers",
				listOf(monitorType),
				variableTypeFor(parkingQueueType))
			call("priority enqueue_on_", booleanType)
			call("Ignore:_", TOP())
			L1_doPop()

			// :: mutex's owner := head;
			L1_doPushLocal(mutex)
			L1_doPushLocal(head)
			callNewDummy(
				"_'s⁇owner:=_",
				listOf(monitorType, mostGeneralFiberType()),
				TOP())
			L1_doPop()

			// :: Unpark head;
			L1_doPushLastLocal(head)
			callNewDummy(
				"Unpark_",
				listOf(mostGeneralFiberType()),
				TOP())
			L1_doPop()

			// :: Until mutex's owner or zero = current fiber do
			// ::    [Park current fiber, then honor a termination request;];
			L1_doPushLastLocal(mutex)
			close(
				arguments = emptyList(),
				outers = listOf("mutex" to variableTypeFor(reentrantMutexType)),
				returnType = booleanType)
			pushLiteral(
				createFunction(
					helper.createDummyRawFunction(
						emptyList(), emptyList(), TOP()),
					emptyTuple))
			call("Until_do_", TOP())
		}

		helper.testOptimize(rawFunction)
	}

	/**
	 * Compute `aTuple[2..|aTuple|]`, which was failing during range checks that
	 * first computed the low index minus one, which in this case, equaled one,
	 * which conflicted with the existing synonym for the constant one being
	 * subtracted.  Two distinct synonyms are not allowed to be constrained to
	 * the same constant without being merged.
	 *
	 * This is a reduced test for the 3rd block of "Signal_" in Synchronization.
	 *
	 * This was fixed generally at the point where a postponable instruction is
	 * added, detecting production of a constant value and ensuring that the
	 * semantic constant gets included and agglomerated with any existing
	 * synonym containing an equal semantic constant, otherwise postponing a
	 * constant move in place of the original instruction.
	 */
	@Test
	fun testSubtupleFrom2()
	{
		val rawFunction = helper.rawFunction(mostGeneralTupleType) {
			argumentTypes(mostGeneralTupleType)
			val aTuple = declareName("aTuple")

			// :: aTuple[2..|aTuple|]
			L1_doPushLocal(aTuple)
			pushLiteral(two)
			L1_doPushLastLocal(aTuple)
			call("`|_`|", wholeNumbers)
			call("_[_.._]", mostGeneralTupleType)
		}

		helper.testOptimize(rawFunction)
	}

	/**
	 * This was taken from the implementation of `"_^_"` for *integer range
	 * types*, to produce a bounding range for a semantic restriction at a call
	 * site of `"_^_"` applied to *integers*.  In particular, this is five
	 * block levels deep inside that method, where an interesting base and an
	 * interesting power produce a value that's either inside or just outside
	 * the range being produced.
	 *
	 * The problem was related to local variable elision.
	 */
	@Test
	fun testRangePower_1_1_1_1_1()
	{
		var extendedWholeNumbers = inclusive(zero, positiveInfinity)
		val rawFunction = helper.rawFunction(TOP()) {
			argumentTypes()

			// Locals
			val value = createLocal(variableTypeFor(extendedIntegers))
			declareName("value")

			// Outers
			val interestingBaseOuter = createOuter(extendedIntegers)
			declareName("interestingBase")
			val interestingPowerOuter = createOuter(extendedWholeNumbers)
			declareName("interestingPower")
			val baseInclusiveOuter = createOuter(booleanType)
			declareName("baseInclusive")
			val powerOuter = createOuter(instanceMeta(wholeNumbers))
			declareName("power")
			val rangeOuter =
				createOuter(variableTypeFor(instanceMeta(extendedIntegers)))
			declareName("range")
			val openLimitsOuter =
				createOuter(variableTypeFor(instanceMeta(extendedIntegers)))
			declareName("openLimits")

			// :: value : extended integer :=
			//       interestingBase ^ interestingPower;
			L1_doPushLastOuter(interestingBaseOuter)
			L1_doPushOuter(interestingPowerOuter)
			callNewDummy(
				"_^_",
				listOf(extendedIntegers, extendedIntegers),
				extendedIntegers)
			L1_doSetLocal(value)

			// :: If baseInclusive ∧ interestingPower ∈ power
			//    then [...range...value...]
			//    else [...openLimits...value...];
			L1_doPushLastOuter(baseInclusiveOuter)
			L1_doPushLastOuter(interestingPowerOuter)
			L1_doPushLastOuter(powerOuter)
			close(
				outers = listOf(
					"interestingPower" to booleanType,
					"power" to instanceMeta(extendedWholeNumbers)),
				returnType = booleanType)
			callNewDummy(
				"_∧_",
				listOf(booleanType, functionType(emptyTuple, booleanType)),
				booleanType)
			L1_doPushLastOuter(rangeOuter)
			L1_doPushLocal(value)
			close(
				outers = listOf(
					"range" to variableTypeFor(instanceMeta(extendedIntegers)),
					"value" to variableTypeFor(extendedIntegers)),
				returnType = TOP())
			L1_doPushLastOuter(openLimitsOuter)
			L1_doPushLastLocal(value)
			close(
				outers = listOf(
					"openLimits" to
						variableTypeFor(instanceMeta(extendedIntegers)),
					"value" to variableTypeFor(extendedIntegers)),
				returnType = TOP())
			call("If_then_else_", TOP())
		}

		helper.testOptimize(rawFunction)
	}

	/**
	 * This was a nice short example from Function's [“_”#2#2].  After reduction
	 * of applicable dispatch branches, it had a hashed test for the function
	 * type's parameter type, specifically looking for "⊥", but using just the
	 * low bit (not optimal, but correct).  After code splitting, there was an
	 * impossible path related to the paramater extraction from the function
	 * type "⊥" producing "⊥" in every case, so the case where the low bit was
	 * *not* the same as "⊥"'s hash led to a contradiction.  During the explicit
	 * conditional postponement pass that followed, it noticed this
	 * contradiction at a time when it shouldn't have, and failed an assertion
	 * in [L2Instruction.transformedByRegenerator], where the instruction was an
	 * [L2_JUMP_IF_COMPARE_INT].
	 *
	 * The resolution was to remove an assertion in transformedByRegenerator, to
	 * allow the previous pass to leave the graph with [L2_IMPOSSIBLE_CODE]
	 * instructions.
	 */
	@Test
	fun testFunctionTypePrint_2_2()
	{
		val rawFunction = helper.rawFunction(TOP()) {
			argumentTypes()

			// Outers
			val s = createOuter(variableTypeFor(stringType))
			declareName("s")
			val t = createOuter(functionMeta())
			declareName("t")
			val index = createOuter(variableTypeFor(naturalNumbers))
			declareName("index")

			// :: s ++= “t[index]”;
			L1_doPushLastOuter(s)
			L1_doPushLastOuter(t)
			L1_doGetOuter(index)
			call("_[_]", anyMeta)
			call("“_”", stringType)
			callNewDummy(
				"_↑++=_",
				listOf(
					variableReadWriteType(mostGeneralTupleType, bottom),
					mostGeneralTupleType),
				TOP())
//			L1_doPop()
//
//			// :: index := eject index + 1;
//			L1_doPushOuter(index)
//			call("eject_↑", naturalNumbers)
//			pushLiteral(one)
//			call("_+_", integerRangeType(two, true, positiveInfinity, false))
//			L1_doSetOuter(index)
//			pushLiteral(nil)
		}

		helper.testOptimize(rawFunction)
	}

	/**
	 * This excerpt is from the trial division factorization algorithm, in
	 * particular the part where it scans for i32 factors in blocks of 30, only
	 * checking the multiple of 30 plus 1, 7, 11, 13, 17, 19, 23, and 29 (which
	 * arce the offsets that are coprime to 30).
	 *
	 * This test is a reduction to only offsets 1 and 7.  TODO Comelete
	 *
	 * TODO resolution (seems to be in multiplication instruction)
	 */
	@Test
	fun testTrialDivisionFactorization_5_1()
	{
		val rawFunction = helper.rawFunction(TOP()) {
			argumentTypes()

			// Outers
			val s = createOuter(variableTypeFor(stringType))
			declareName("s")
			val t = createOuter(functionMeta())
			declareName("t")
			val index = createOuter(variableTypeFor(naturalNumbers))
			declareName("index")

			// :: s ++= “t[index]”;
			L1_doPushLastOuter(s)
			L1_doPushLastOuter(t)
			L1_doGetOuter(index)
			call("_[_]", anyMeta)
			call("“_”", stringType)
			callNewDummy(
				"_↑++=_",
				listOf(
					variableReadWriteType(mostGeneralTupleType, bottom),
					mostGeneralTupleType),
				TOP())
//			L1_doPop()
//
//			// :: index := eject index + 1;
//			L1_doPushOuter(index)
//			call("eject_↑", naturalNumbers)
//			pushLiteral(one)
//			call("_+_", integerRangeType(two, true, positiveInfinity, false))
//			L1_doSetOuter(index)
//			pushLiteral(nil)
		}

		helper.testOptimize(rawFunction)
	}

	/**
	 * Regreession test for "a Mersenne Twister stream from_#2" in Mersenne
	 * Twister.  This particular raw function optimized to completion, but
	 * contained a flaw whereby at runtime an [L2_UNBOX_INT] instruction's
	 * JVM instructions sent [extractInt] was applied to an integer that was
	 * 63 bits long, the result of a multiplication.
	 *
	 * The cause was an incorrect merging of equivalent postponed instructions,
	 * failing to take into account the union of the restrictions on a value
	 * consumed by the instructions.  This forced the wrong restriction on the
	 * merged postponed instruction's read operand, which led to an impossible
	 * restriction later, including the removal of a branch based on the type.
	 *
	 * The operands of the merged postponed instruction are now set up correctly
	 * with the union of the incoming restrictions.
	 */
	@Test
	fun testAMersenneTwisterStreamFrom_2()
	{
		val vectorType = tupleTypeForSizesTypesDefaultType(
			inclusive(624, 624), emptyTuple, u32)
		val twoOrMore = integerRangeType(two, true, positiveInfinity, false)
		val threeOrMore =
			integerRangeType(fromInt(3), true, positiveInfinity, false)
		val rawFunction = helper.rawFunction(TOP()) {
			argumentTypes()

			// Constants
			val prevLocal = createConstant(u32)
			declareName("prev")
			val thisLocal = createConstant(u32)
			declareName("this")
			val valueLocal = createConstant(wholeNumbers)
			declareName("value")

			// Outers
			val vectorOuter = createOuter(variableTypeFor(vectorType))
			declareName("vector")
			val iOuter = createOuter(variableTypeFor(twoOrMore))
			declareName("i")

			// :: prev ::= vector[i - 1];
			L1_doGetOuter(vectorOuter)
			L1_doGetOuter(iOuter)
			pushLiteral(one)
			call("_-_", naturalNumbers)
			call("_[_]", u32)
			L1Ext_doSetLocalSlot(prevLocal)

			// :: this ::= vector[i];
			L1_doGetOuter(vectorOuter)
			L1_doGetOuter(iOuter)
			call("_[_]", u32)
			L1Ext_doSetLocalSlot(thisLocal)

			// :: value ::= (this bit⊕ ((prev bit⊕ (prev >> 30)) × 1566083941))
			//      - (i - 1);
			L1_doPushLastLocal(thisLocal)
			L1_doPushLocal(prevLocal)
			L1_doPushLastLocal(prevLocal)
			pushLiteral(fromInt(30))
			call("_>>_", inclusive(0, 3))
			call("_bit⊕_", wholeNumbers)
			pushLiteral(fromInt(1566083941))
			call("_×_", wholeNumbers)
			call("_bit⊕_", wholeNumbers)
			L1_doGetOuter(iOuter)
			pushLiteral(one)
			call("_-_", naturalNumbers)
			call("_-_", integers)
			L1Ext_doSetLocalSlot(valueLocal)

			// :: vector := vector[i]→value bit∧ ((1<<32)-1);
			L1_doGetLastOuter(vectorOuter)
			L1_doGetOuter(iOuter)
			L1_doPushLastLocal(valueLocal)
			pushLiteral(fromLong(0xFFFF_FFFFL))
			call("_bit∧_", u32)
			call("_[_]→_", vectorType)
			L1_doSetOuter(vectorOuter)

			// :: If (++i) > 624 then [...vector...i...];
			L1_doPushOuter(iOuter)
			call("(++_↑)", threeOrMore)
			pushLiteral(fromInt(624))
			L1Ext_doPermute(addLiteral(tuple(two, one)))
			call("_②>_①", booleanType)
			L1_doPushLastOuter(vectorOuter)
			L1_doPushLastOuter(iOuter)
			close(
				outers = listOf(
					"vector" to variableTypeFor(vectorType),
					"i" to variableTypeFor(twoOrMore)),
				returnType = TOP())
			call("If_then_", TOP())
		}

		helper.testOptimize(rawFunction)
	}

	/**
	 * Regreession test for the For-each block in the test "bit∧" in Math Tests,
	 * currently lines 327-339.
	 *
	 * Code splitting fails when attempting to translate an [L2_BOX_INT] from
	 * `Int(24-323 Mul 23-326)` to `24-323 Mul 23-326 & 24-331`.  In particular,
	 * the source semantic value does not exist in the manifest.
	 *
	 * The problem was ultimately found in
	 * [L2_MULTIPLY_INT_BY_INT.emitTransformedInstruction], where it reduced
	 * into a constant form.  It was failing to jump to the appropriate
	 * inRange or outOfRange target after setting up an int constant or a
	 * non-int constant, respectively.
	 */
	@Test
	fun testMathTestBitAnd_12()
	{
		val iType = inclusive(1, 100)
		// 2^100.
		val max = one.bitShift(fromInt(100), false).makeImmutable()
		assert(max.toString() == "1267650600228229401496703205376")
		// 2^100 - 1.
		val maxM1 = max.minusCanDestroy(one, false).makeImmutable()
		// -(2^100).
		val negMax = zero.minusCanDestroy(max, false).makeImmutable()
		// -(2^100) - 1.
		val negMaxM1 = negMax.minusCanDestroy(one, false).makeImmutable()
		// -(2^101).
		val neg2Max = negMax.bitShift(fromInt(-1), false).makeImmutable()
		val negTwo = fromInt(-2)
		val negThree = fromInt(-3)
		val negFour = fromInt(-4)
		val rawFunction = helper.rawFunction(TOP()) {
			argumentTypes(iType)
			val i = declareName("i")

			// Constants
			val power = createConstant(inclusive(two, max))
			declareName("power")
			val tempActual2 = createConstant(inclusive(zero, max))
			declareName("tempActual2")
			val tempExpected3 = createConstant(inclusive(two, max))
			declareName("tempExpected3")
			val tempActual4 = createConstant(inclusive(zero, maxM1))
			declareName("tempActual4")
			val tempExpected5 = createConstant(instanceType(zero))
			declareName("tempExpected5")
			val tempActual6 = createConstant(inclusive(zero, max))
			declareName("tempActual6")
			val tempExpected7 = createConstant(inclusive(two, max))
			declareName("tempExpected7")
			val tempActual8 = createConstant(inclusive(zero, maxM1))
			declareName("tempActual8")
			val tempExpected9 = createConstant(inclusive(one, maxM1))
			declareName("tempExpected9")
			// const#10:
			val neg = createConstant(inclusive(negMax, negTwo))
			declareName("neg")
			val tempActual11 = createConstant(inclusive(negMax, negTwo))
			declareName("tempActual11")
			val tempExpected12 = createConstant(inclusive(negMax, negTwo))
			declareName("tempExpected12")
			val tempActual13 = createConstant(inclusive(negMax, negTwo))
			declareName("tempActual13")
			val tempExpected14 = createConstant(inclusive(negMax, negTwo))
			declareName("tempExpected14")
			val tempActual15 = createConstant(inclusive(negMax, negThree))
			declareName("tempActual15")
			val tempExpected16 = createConstant(inclusive(neg2Max, negFour))
			declareName("tempExpected16")
			val tempActual17 = createConstant(inclusive(neg2Max, negThree))
			declareName("tempActual17")
			val tempExpected18 = createConstant(inclusive(negMaxM1, negThree))
			declareName("tempExpected18")
			val tempActual19 = createConstant(inclusive(zero, max))
			declareName("tempActual19")
			val tempExpected20 = createConstant(inclusive(two, max))
			declareName("tempExpected20")

			// :: power ::= 1 << i;
			pushLiteral(one)
			L1_doPushLastLocal(i)
			call("_<<_", inclusive(two, max))
			L1Ext_doSetLocalSlot(power)

			// :: Require: power bit∧ power = power;
			L1_doPushLocal(power)
			L1_doPushLocal(power)
			call("_bit∧_", inclusive(zero, max))
			L1Ext_doSetLocalSlot(tempActual2)
			L1_doPushLocal(power)
			L1Ext_doSetLocalSlot(tempExpected3)
			L1_doPushLocal(tempActual2)
			L1_doPushLocal(tempExpected3)
			call("_=_", booleanType)
			L1_doPushLastLocal(tempExpected3)
			L1_doPushLastLocal(tempActual2)
			close(
				outers = listOf(
					"tempExpected3" to inclusive(two, max),
					"tempActual2" to inclusive(zero, max)),
				returnType = bottom)
			call("Unless_then_", TOP())
			L1_doPop()

			// :: Require: power bit∧ (power - 1) = 0;
			L1_doPushLocal(power)
			L1_doPushLocal(power)
			pushLiteral(one)
			call("_-_", inclusive(one, maxM1))
			call("_bit∧_", inclusive(zero, maxM1))
			L1Ext_doSetLocalSlot(tempActual4)
			pushLiteral(zero)
			L1Ext_doSetLocalSlot(tempExpected5)
			L1_doPushLocal(tempActual4)
			L1_doPushLocal(tempExpected5)
			call("_=_", booleanType)
			L1_doPushLastLocal(tempExpected5)
			L1_doPushLastLocal(tempActual4)
			close(
				outers = listOf(
					"tempExpected5" to instanceType(zero),
					"tempActual4" to inclusive(zero, maxM1)),
				returnType = bottom)
			call("Unless_then_", TOP())
			L1_doPop()

			// :: Require: power bit∧ (power + 1) = power;
			L1_doPushLocal(power)
			L1_doPushLocal(power)
			pushLiteral(one)
			call("_+_", inclusive(fromInt(3), max.plusCanDestroy(one, false)))
			call("_bit∧_", inclusive(zero, max))
			L1Ext_doSetLocalSlot(tempActual6)
			L1_doPushLocal(power)
			L1Ext_doSetLocalSlot(tempExpected7)
			L1_doPushLocal(tempActual6)
			L1_doPushLocal(tempExpected7)
			call("_=_", booleanType)
			L1_doPushLastLocal(tempExpected7)
			L1_doPushLastLocal(tempActual6)
			close(
				outers = listOf(
					"tempExpected7" to inclusive(two, max),
					"tempActual6" to inclusive(zero, max)),
				returnType = bottom)
			call("Unless_then_", TOP())
			L1_doPop()

			// :: Require: (power - 1) bit∧ (power - 1) = (power - 1);
			L1_doPushLocal(power)
			pushLiteral(one)
			call("_-_", inclusive(one, maxM1))
			L1_doPushLocal(power)
			pushLiteral(one)
			call("_-_", inclusive(one, maxM1))
			call("_bit∧_", inclusive(zero, maxM1))
			L1Ext_doSetLocalSlot(tempActual8)
			L1_doPushLocal(power)
			pushLiteral(one)
			call("_-_", inclusive(one, maxM1))
			L1Ext_doSetLocalSlot(tempExpected9)
			L1_doPushLocal(tempActual8)
			L1_doPushLocal(tempExpected9)
			call("_=_", booleanType)
			L1_doPushLastLocal(tempExpected9)
			L1_doPushLastLocal(tempActual8)
			close(
				outers = listOf(
					"tempExpected9" to inclusive(one, maxM1),
					"tempActual8" to inclusive(zero, maxM1)),
				returnType = bottom)
			call("Unless_then_", TOP())
			L1_doPop()

			// :: neg ::= -power;
			L1_doPushLocal(power)
			call("-_", inclusive(negMax, negTwo))
			L1Ext_doSetLocalSlot(neg)

			// :: Require: neg bit∧ neg = neg;
			L1_doPushLocal(neg)
			L1_doPushLocal(neg)
			call("_bit∧_", inclusive(negMax, negTwo))
			L1Ext_doSetLocalSlot(tempActual11)
			L1_doPushLocal(neg)
			L1Ext_doSetLocalSlot(tempExpected12)
			L1_doPushLocal(tempActual11)
			L1_doPushLocal(tempExpected12)
			call("_=_", booleanType)
			L1_doPushLastLocal(tempExpected12)
			L1_doPushLastLocal(tempActual11)
			close(
				outers = listOf(
					"tempExpected12" to inclusive(negMax, negTwo),
					"tempActual11" to inclusive(negMax, negTwo)),
				returnType = bottom)
			call("Unless_then_", TOP())
			L1_doPop()

			// :: Require: neg bit∧ (neg + 1) = neg;
			L1_doPushLocal(neg)
			L1_doPushLocal(neg)
			pushLiteral(one)
			call(
				"_+_",
				inclusive(negMax.plusCanDestroy(one, false), negativeOne))
			call("_bit∧_", inclusive(negMax, negTwo))
			L1Ext_doSetLocalSlot(tempActual13)
			L1_doPushLocal(neg)
			L1Ext_doSetLocalSlot(tempExpected14)
			L1_doPushLocal(tempActual13)
			L1_doPushLocal(tempExpected14)
			call("_=_", booleanType)
			L1_doPushLastLocal(tempExpected14)
			L1_doPushLastLocal(tempActual13)
			close(
				outers = listOf(
					"tempExpected14" to inclusive(negMax, negTwo),
					"tempActual13" to inclusive(negMax, negTwo)),
				returnType = bottom)
			call("Unless_then_", TOP())
			L1_doPop()

			// :: Require: neg bit∧ (neg - 1) = neg × 2;
			L1_doPushLocal(neg)
			L1_doPushLocal(neg)
			pushLiteral(one)
			call("_-_", inclusive(negMaxM1, negThree))
			call("_bit∧_", inclusive(neg2Max, negThree))
			L1Ext_doSetLocalSlot(tempActual15)
			L1_doPushLocal(neg)
			pushLiteral(two)
			call("_×_", inclusive(neg2Max, negFour))
			L1Ext_doSetLocalSlot(tempExpected16)
			L1_doPushLocal(tempActual15)
			L1_doPushLocal(tempExpected16)
			call("_=_", booleanType)
			L1_doPushLastLocal(tempExpected16)
			L1_doPushLastLocal(tempActual15)
			close(
				outers = listOf(
					"tempExpected16" to inclusive(neg2Max, negFour),
					"tempActual15" to inclusive(neg2Max, negThree)),
				returnType = bottom)
			call("Unless_then_", TOP())
			L1_doPop()

			// :: Require: (neg - 1) bit∧ (neg - 1) = neg - 1;
			L1_doPushLocal(neg)
			pushLiteral(one)
			call("_-_", inclusive(negMaxM1, negThree))
			L1_doPushLocal(neg)
			pushLiteral(one)
			call("_-_", inclusive(negMaxM1, negThree))
			call("_bit∧_", inclusive(neg2Max, negThree))
			L1Ext_doSetLocalSlot(tempActual17)
			L1_doPushLocal(neg)
			pushLiteral(one)
			call("_-_", inclusive(negMaxM1, negThree))
			L1Ext_doSetLocalSlot(tempExpected18)
			L1_doPushLocal(tempActual17)
			L1_doPushLocal(tempExpected18)
			call("_=_", booleanType)
			L1_doPushLastLocal(tempExpected18)
			L1_doPushLastLocal(tempActual17)
			close(
				outers = listOf(
					"tempExpected18" to inclusive(negMaxM1, negThree),
					"tempActual17" to inclusive(neg2Max, negThree)),
				returnType = bottom)
			call("Unless_then_", TOP())
			L1_doPop()

			// :: Require: neg bit∧ power = power;
			L1_doPushLastLocal(neg)
			L1_doPushLocal(power)
			call("_bit∧_", inclusive(zero, max))
			L1Ext_doSetLocalSlot(tempActual19)
			L1_doPushLastLocal(power)
			L1Ext_doSetLocalSlot(tempExpected20)
			L1_doPushLocal(tempActual19)
			L1_doPushLocal(tempExpected20)
			call("_=_", booleanType)
			L1_doPushLastLocal(tempExpected20)
			L1_doPushLastLocal(tempActual19)
			close(
				outers = listOf(
					"tempExpected20" to inclusive(two, max),
					"tempActual19" to inclusive(zero, max)),
				returnType = bottom)
			call("Unless_then_", TOP())
		}

		helper.testOptimize(rawFunction)
	}

	/**
	 * An instruction with an edge that code splitting shows to be impossible
	 * must drop that edge, rather than keep leading it to impossible code.
	 * Here, `power` is a power of two, and once `power bit∧ (power - 1) = 0`
	 * is known to hold, `power + 1` can't overflow i64, since overflow needs
	 * `power` to be 2^63-1.  Code splitting brings the checked addition onto
	 * the path where the test held, where its overflow edge is impossible.
	 * The addition must then become the unchecked addition, so that the
	 * finished graph holds no impossible code, which the sanity checks,
	 * turned on for this test, verify.
	 */
	@Test
	fun testOverflowFoundImpossibleAfterSplittingIsDropped()
	{
		val iType = inclusive(1, 100)
		// 2^100.
		val max = one.bitShift(fromInt(100), false).makeImmutable()
		val maxM1 = max.minusCanDestroy(one, false).makeImmutable()
		val rawFunction = helper.rawFunction(TOP()) {
			argumentTypes(iType)
			val i = declareName("i")
			val power = createConstant(inclusive(two, max))
			declareName("power")
			val actual1 = createConstant(inclusive(zero, maxM1))
			declareName("actual1")
			val actual2 = createConstant(inclusive(zero, max))
			declareName("actual2")

			// :: power ::= 1 << i;
			pushLiteral(one)
			L1_doPushLastLocal(i)
			call("_<<_", inclusive(two, max))
			L1Ext_doSetLocalSlot(power)

			// :: Require: power bit∧ (power - 1) = 0;
			L1_doPushLocal(power)
			L1_doPushLocal(power)
			pushLiteral(one)
			call("_-_", inclusive(one, maxM1))
			call("_bit∧_", inclusive(zero, maxM1))
			L1Ext_doSetLocalSlot(actual1)
			L1_doPushLocal(actual1)
			pushLiteral(zero)
			call("_=_", booleanType)
			L1_doPushLastLocal(actual1)
			close(
				outers = listOf("actual1" to inclusive(zero, maxM1)),
				returnType = bottom)
			call("Unless_then_", TOP())
			L1_doPop()

			// :: Require: power bit∧ (power + 1) = power;
			L1_doPushLocal(power)
			L1_doPushLocal(power)
			pushLiteral(one)
			call("_+_", inclusive(fromInt(3), max.plusCanDestroy(one, false)))
			call("_bit∧_", inclusive(zero, max))
			L1Ext_doSetLocalSlot(actual2)
			L1_doPushLocal(actual2)
			L1_doPushLastLocal(power)
			call("_=_", booleanType)
			L1_doPushLastLocal(actual2)
			close(
				outers = listOf("actual2" to inclusive(zero, max)),
				returnType = bottom)
			call("Unless_then_", TOP())
		}
		val wasSanityChecking = shouldSanityCheck
		shouldSanityCheck = true
		try
		{
			helper.testOptimize(rawFunction)
		}
		finally
		{
			shouldSanityCheck = wasSanityChecking
		}
	}

	/**
	 * Extracting a subtuple from a freshly built tuple must not destroy an
	 * element that the subtuple keeps.  This mimics building a file path from
	 * a directory and a fresh file name, as `test directory/name` does after
	 * inlining: the name is a new mutable string from a concatenation, the
	 * pair of directory and name is a new tuple, and the path is the pair's
	 * first element, as a one-element tuple, concatenated with the pair's
	 * subtuple `[2..2]`.  The optimizer knows the pair's first element without
	 * reading the pair, so the extraction is the pair's only use.  The path is
	 * the function's result, which must hold intact strings.
	 */
	@Test
	fun testSubtupleOfFreshPairKeepsItsElements()
	{
		helper.definePrimitives("concatenate_" to P_ConcatenateTuples)
		val strings = zeroOrMoreOf(stringType)
		val rawFunction = helper.rawFunction(strings) {
			argumentTypes(stringType, stringType)
			val directory = declareName("directory")
			val unique = declareName("unique")
			val name = createConstant(stringType)
			declareName("name")
			val pair = createConstant(strings)
			declareName("pair")

			// :: name ::= unique ++ ".txt";
			L1_doPushLocal(unique)
			pushLiteral(stringFrom(".txt"))
			L1_doMakeTuple(2)
			call("concatenate_", stringType)
			L1Ext_doSetLocalSlot(name)

			// :: pair ::= <directory, name>;
			L1_doPushLocal(directory)
			L1_doPushLastLocal(name)
			L1_doMakeTuple(2)
			L1Ext_doSetLocalSlot(pair)

			// :: concatenate <<pair[1]>, pair[2..2]>
			L1_doPushLocal(pair)
			pushLiteral(one)
			call("_[_]", stringType)
			L1_doMakeTuple(1)
			L1_doPushLastLocal(pair)
			pushLiteral(two)
			pushLiteral(two)
			call("_[_.._]", strings)
			L1_doMakeTuple(2)
			call("concatenate_", strings)
		}
		helper.testOptimize(rawFunction)
		assertTrue(
			rawFunction.l2Instructions.isNotEmpty(),
			"Expected the function to have an optimized chunk")
		val result = helper.executeRawFunction(
			rawFunction,
			listOf(stringFrom("/tmp/test"), stringFrom("0123-4567")))
		result.makeImmutable()
		assertEquals(
			tuple(stringFrom("/tmp/test"), stringFrom("0123-4567.txt")),
			result)
	}

	/**
	 * Regreession test for the For-each block in the test "bit∧" in Math Tests,
	 * currently lines 327-339.  Reduced to just the definition of power and
	 * neg, and the source line containing `neg × 2`.
	 *
	 * Code splitting fails when attempting to translate an [L2_BOX_INT] from
	 * `Int(24-323 Mul 23-326)` to `24-323 Mul 23-326 & 24-331`.  In particular,
	 * the source semantic value does not exist in the manifest.
	 *
	 * The problem was ultimately found in
	 * [L2_MULTIPLY_INT_BY_INT.emitTransformedInstruction], where it reduced
	 * into a constant form.  It was failing to jump to the appropriate
	 * inRange or outOfRange target after setting up an int constant or a
	 * non-int constant, respectively.
	 */
	@Test
	fun testMathTestBitAnd_12_Reduced()
	{
		val iType = inclusive(1, 100)
		// 2^100.
		val max = one.bitShift(fromInt(100), false).makeImmutable()
		assert(max.toString() == "1267650600228229401496703205376")
		// -(2^100).
		val negMax = zero.minusCanDestroy(max, false).makeImmutable()
		// -(2^100) - 1.
		val negMaxM1 = negMax.minusCanDestroy(one, false).makeImmutable()
		// -(2^101).
		val neg2Max = negMax.bitShift(fromInt(-1), false).makeImmutable()
		val negTwo = fromInt(-2)
		val negThree = fromInt(-3)
		val negFour = fromInt(-4)
		val rawFunction = helper.rawFunction(TOP()) {
			argumentTypes(iType)
			val i = declareName("i")

			// Constants
			val power = createConstant(inclusive(two, max))
			declareName("power")
			val neg = createConstant(inclusive(negMax, negTwo))
			declareName("neg")
			val tempActual15 = createConstant(inclusive(negMax, negThree))
			declareName("tempActual15")
			val tempExpected16 = createConstant(inclusive(neg2Max, negFour))
			declareName("tempExpected16")

			// :: power ::= 1 << i;
			pushLiteral(one)
			L1_doPushLastLocal(i)
			call("_<<_", inclusive(two, max))
			L1Ext_doSetLocalSlot(power)

			// :: neg ::= -power;
			L1_doPushLocal(power)
			call("-_", inclusive(negMax, negTwo))
			L1Ext_doSetLocalSlot(neg)


			// :: /*Require:*/ /*neg bit∧*/ (neg - 1) = neg × 2;
			L1_doPushLocal(neg)
			pushLiteral(one)
			call("_-_", inclusive(negMaxM1, negThree))
			L1Ext_doSetLocalSlot(tempActual15)
			L1_doPushLocal(neg)
			pushLiteral(two)
			call("_×_", inclusive(neg2Max, negFour))
			L1Ext_doSetLocalSlot(tempExpected16)
			L1_doPushLocal(tempActual15)
			L1_doPushLocal(tempExpected16)
			call("_=_", booleanType)
		}

		helper.testOptimize(rawFunction)
	}


	/**
	 * Regreession test for the body of `"“_”"` in Tuples.avail, specifically
	 * the method for printing tuple types.
	 *
	 * During code splitting, one specialized path determined that the provided
	 * tuple type was ⊥, so its instance count ([P_InstanceCount]) was zero.
	 * This was compared against ∞, but the reduction logic in
	 * [NumericComparator.generateCompareAndBranchBoxed] skipped it because of
	 * the infinity (it wasn't in [integers]).  So it kept both branches, one
	 * of which contained a latent contradiction, which was exposed when the
	 * ifFalse edge and the ifFalse edge from another code split replica had to
	 * merge, at which time retroactive generation of t (the tuple type) caused
	 * an [L2_IMPOSSIBLE_CODE] to be emitted in the broken ifFalse edge.
	 * This would have been detected earlier if the arguments to the comparison
	 * had become properly restricted, but the graph showed that the original
	 * restrictions (from before code splitting) were still in use.
	 *
	 * The comparison input restriction computations now support extended
	 * integers, causing the replica for t=⊥ to have its comparison eliminated,
	 * replaced by an unconditional jump to the ifTrue edge.
	 *
	 * TODO – provide a secondary mechanism that handles an [L2_IMPOSSIBLE_CODE]
	 *  being generated retroactively before a merge point.  I don't know how to
	 *  make that survivable.  Perhaps re-split the edge, with the first edge
	 *  leading to a terminal [L2_IMPOSSIBLE_CODE], and the second edge that
	 *  leads to the merge point providing bogus data and having no predecessor,
	 *  causing it to be dropped in the next pass.
	 */
	@Test
	fun testTupleTypePrinting()
	{
		val rawFunction = helper.rawFunction(stringType) {
			argumentTypes(tupleMeta)
			val t = declareName("t")

			// :: if |t| < ∞ then [“(t :: nontype's type)”]
			// :: else if t = tuple then ["tuple"]
			// :: else if t = string then ["string"]
			// :: else
			// :: [
			// ::    s : nonempty string := "<";
			// ::    ...
			// ::    s ++= ">";
			// ::    s
			// :: ]
			L1_doPushLocal(t)
			call("`|_`|", inclusive(zero, positiveInfinity))
			pushLiteral(positiveInfinity)
			call("_<_", booleanType)
			L1_doPushLocal(t)
			close(
				outers = listOf(
					"t" to tupleMeta),
				returnType = stringType)
			L1_doPushLastLocal(t)
			close(
				outers = listOf(
					"t" to tupleMeta),
				returnType = TOP())
			call("If_then_else_", stringType)
		}

		helper.testOptimize(rawFunction)
	}

	/**
	 * Regreession test for the body of the 8th block in the 'continuations'
	 * test in Control Structure Tests (currently at line 86).
	 *
	 * During phi move insertion, a synonym was found to be constrained to a
	 * constant, without a corresponding semantic constant in the synonym.
	 * The constant restriction was the (boxed) integer `2`, for the semantic
	 * value `checkValue-1`.  The phi move just prior to the backward jump was
	 * correctly inserted (and for the forward jump at the start of the graph).
	 * However, [L2ValueManifest.retainSemanticValues] was then invoked for the
	 * regenerated [L2_JUMP_BACK], which stripped off the semantic constant,
	 * leaving the manifest along that back edge in an invalid state – every
	 * constant constraint has to have a semantic constant in the corresponding
	 * synonym.
	 *
	 * The fix is to have [L2ValueManifest.retainSemanticValues] (via its
	 * helper) also keep semantic constants that are synonymous with semantic
	 * values that are supposed to be retained, even if the semantic value
	 * itself is not explicitly named as retained.
	 */
	@Test
	fun testControlStructuretests_Continuations_8()
	{
		val rawFunction = helper.rawFunction(booleanType) {
			argumentTypes(integers)
			val checkValue = declareName("checkValue")

			// Label
			// :: $check : boolean;
			/*val check =*/ declareName("check")

			// :: Exit check with true if checkValue = 2;
			L1Ext_doPushLabel()
			pushLiteral(trueObject)
			L1_doPushLocal(checkValue)
			pushLiteral(two)
			call("_=_", booleanType)
			call("Exit_with_if_", TOP())
			L1_doPop()

			// :: Restart check with <2>
			L1Ext_doPushLabel()
			pushLiteral(tuple(two))
			call("Restart_with_", bottom)
		}

		helper.testOptimize(rawFunction)
	}

	/**
	 * Reduced from the outer function of `"«_‡«=|≤|<»!»"` in Dates and Times,
	 * which pushes a label, then loops over `1` to `|args| - 1` with a body
	 * capturing `args` and the label.
	 *
	 * Replacing the label's placeholder rebuilds a merge whose groups include
	 * `〖|args| - 1〗` and `〖|args| & n〗`, where `n` is the slot holding
	 * `|args|`.  Populating the first group introduced `n` as an anchor, an
	 * argument of `|args| - 1`, at its default restriction ⊤.  Populating the
	 * second then bound `|args|` into `n`'s class before narrowing that class,
	 * so binding it propagated the interim ⊤ back to `args`, and
	 * [P_TupleSize] could not build a tuple type from a size of ⊤.
	 * [L2ValueManifest.agglomerateSynonym] now narrows the surviving class
	 * before binding new members to it.
	 */
	@Test
	fun testChainedComparisonWithLabel()
	{
		val sizes = integerRangeType(fromInt(3), true, positiveInfinity, false)
		val argsType = tupleTypeForSizesTypesDefaultType(
			sizes, emptyTuple, Types.ANY())
		val rawFunction = helper.rawFunction(booleanType) {
			argumentTypes(argsType)
			val args = declareName("args")

			// Label
			/*val body =*/ declareName("body")

			// :: From 1 to |args| - 1 by 1 do [index : ℕ | …];
			pushLiteral(one)
			L1_doPushLocal(args)
			call("`|_`|", sizes)
			pushLiteral(one)
			call(
				"_-_",
				integerRangeType(two, true, positiveInfinity, false))
			pushLiteral(one)
			L1_doPushLocal(args)
			L1Ext_doPushLabel()
			close(
				arguments = listOf("index" to naturalNumbers),
				outers = listOf(
					"args" to argsType,
					"body" to mostGeneralLabelType),
				returnType = TOP())
			callNewDummy(
				"From_to_by_do_",
				listOf(
					naturalNumbers,
					wholeNumbers,
					naturalNumbers,
					functionType(tuple(naturalNumbers), TOP())),
				TOP())
			L1_doPop()

			// :: true
			pushLiteral(trueObject)
		}

		helper.testOptimize(rawFunction)
	}

	/**
	 * The initial translation of Method "_×_" in Math.avail (line ~504) had a
	 * lookup of the floor function (⌊a⌋) that failed translation to L2.  This
	 * is a greatly reduced version of just the initial instructions.
	 *
	 */
	@Test
	fun testMultiplyIntegralTypes()
	{
		val rawFunction = helper.rawFunction(extendedIntegers) {
			argumentTypes(extendedIntegersMeta)
			val a = declareName("a")
			L1_doPushLastLocal(a)
			call("⌊_⌋", extendedIntegers)
		}

		helper.testOptimize(rawFunction)
	}

	/**
	 * Regression test for the semantic restriction of `"_'s⁇bindings"` in
	 * `Early Maps.avail`, currently lines 161-166:
	 *
	 * ```
	 * Semantic restriction "_'s⁇bindings" is
	 * [
	 *     mapType : map meta
	 * |
	 *     <<>, <mapType's key type, mapType's value type…|2>… | ||mapType||>
	 * ];
	 * ```
	 *
	 * This is the L1 prefix of line 165, reduced to the two calls that matter:
	 *
	 * ```
	 * 3.  PushLocal mapType
	 * 5.  Call "_'s⁇key type", {any}ᵀ
	 * 8.  PushLocal mapType
	 * 10. Call "_'s⁇value type", {any}ᵀ
	 * 13. MakeTuple #2
	 * ```
	 *
	 * `"_'s⁇key type"` is an infallible, side-effect-free primitive, so its
	 * invocation is postponed.  `"_'s⁇value type"` has two definitions, for
	 * map meta and for literal token meta, so the call must dispatch, and it
	 * does so with a type tag test.  Along the branch where the tag is bottom
	 * (112), the argument is narrowed to **bottom meta**.
	 *
	 * The postponed [P_MapTypeKeyType] invocation should have its input
	 * specialized by that narrowing, which would make it eligible for folding.
	 * It does not, and translation to L2 fails.
	 */
	@Test
	fun earlyMapsBindingsSemanticRestriction()
	{
		val rawFunction = helper.rawFunction(mostGeneralTupleType) {
			argumentTypes(mapMeta())
			val mapType = declareName("mapType")

			L1_doPushLocal(mapType)
			call("_'s⁇key type", anyMeta)
			L1_doPushLastLocal(mapType)
			call("_'s⁇value type", anyMeta)
			L1_doMakeTuple(2)
		}

		helper.testOptimize(rawFunction)
	}

	/**
	 * Answer a fresh boxed [L2SemanticValue] suitable for manifest-level unit
	 * tests.  Deliberately *not* an [L2SemanticDummy]: those exist for the
	 * phase where the graph is held together by registers alone, and
	 * [L2ValueManifest.restrictionFor] short-circuits them to
	 * [TypeRestriction.topRestriction], which would make any assertion about
	 * restrictions vacuous.
	 *
	 * @param name
	 *   A short descriptive name.
	 * @param uniqueId
	 *   An id distinguishing this temp from others in the same test.
	 * @return
	 *   A fresh [L2SemanticValue].
	 */
	private fun newTemp(name: String, uniqueId: Int): L2SemanticValue =
		L2SemanticTemp(
			Frame(
				null,
				helper.createDummyRawFunction(returnType = TOP()),
				0,
				"test frame"),
			name,
			uniqueId)

	/**
	 * A postponed [L2Instruction] captures its operands' [TypeRestriction]s at
	 * the moment it is postponed, which may be well above a branch that later
	 * narrows what it reads.  [L2Instruction.narrowedForManifest] re-derives
	 * those restrictions.
	 *
	 * The property this pins down above all is that it **clones**.  A postponed
	 * instruction is shared by every manifest descended from the one that
	 * recorded it, including *both* outbound edges of a branch, where the
	 * narrowings are contradictory.  Narrowing in place would leak the true
	 * branch's knowledge into the false branch and miscompile.
	 */
	@Test
	fun postponedInstructionNarrowsByCloning()
	{
		val manifest = L2ValueManifest(BySemanticValue)
		// Note: not L2SemanticDummy, whose whole purpose is to carry no
		// restriction - L2ValueManifest.restrictionFor answers topRestriction
		// for those unconditionally.
		val argA: L2SemanticValue = newTemp("a", 1)
		val argB: L2SemanticValue = newTemp("b", 2)
		val result: L2SemanticValue = newTemp("result", 3)
		val wide = restrictionForType(inclusive(0, 100))
		manifest.introduceSynonym(setOf(argA), wide)
		manifest.introduceSynonym(setOf(argB), wide)
		val resultSynonym = L2Synonym(setOf(result))
		manifest.introduceSynonym(setOf(result), restrictionForType(NUMBER()))

		val instruction = L2_RUN_INFALLIBLE_PRIMITIVE(
			P_Addition,
			L2ReadBoxedVectorOperand(
				listOf(
					L2ReadBoxedOperand(argA),
					L2ReadBoxedOperand(argB))),
			L2WriteBoxedOperand(
				emptySet(), restrictionForType(NUMBER())))
		val impliedBefore = instruction.impliedWriteRestriction(
			instruction.readOperands.map(manifest::restrictionFor))

		// Nothing has narrowed yet, so there is nothing to do.  Answering null
		// rather than a copy is what lets callers skip work.
		assertNull(instruction.narrowedForManifest(manifest, resultSynonym))

		// Narrow both arguments to single values, as a branch would.
		manifest.updateRestriction(argA) {
			restrictionForConstant(fromInt(3))
		}
		manifest.updateRestriction(argB) {
			restrictionForConstant(fromInt(4))
		}

		val narrowed = instruction.narrowedForManifest(manifest, resultSynonym)
		assertNotNull(narrowed)
		// The implied result is at least as strong as before, computed by the
		// same helper that emitTransformedInstruction uses.
		val impliedAfter = narrowed.impliedWriteRestriction(
			narrowed.readOperands.map(manifest::restrictionFor))
		assertTrue(impliedAfter.isStrongerThan(impliedBefore))
	}

	/**
	 * A semantic restriction for the set building method, `"{«_‡,»}"#1`,
	 * currently in Literals.avail:581, leads to an inconsistency in the
	 * manifest during code splitting.  It pushes outer#1, of type tupleType,
	 * and the argument, a natural number, then calls `'_[_]"`.  It later pushes
	 * the same outer and argument, and again calls `"_[_]"`.  That time, it
	 * knows the tag for the outer is the same as the tag for the first push of
	 * the outer, but it hasn't figured out that the two pushes of the outer
	 * should be in the same synonym.
	 */
	@Test
	fun testSemanticRestrictionOfSetCreation_1()
	{
		var extendedWholeNumbers = inclusive(zero, positiveInfinity)
		val rawFunction = helper.rawFunction(booleanType) {
			val elementsType = instanceMeta(oneOrMoreOf(Types.ANY()))

			argumentTypes(naturalNumbers)
			val index = declareName("index")

			// Constants
			val element = createConstant(anyMeta)
			declareName("element")

			// Outers
			val elementsOuter = createOuter(elementsType)
			declareName("elements")

			// This has some simplifications from the original raw function.
			// :: element ::= elements[index]
			L1_doPushOuter(elementsOuter)
			L1_doPushLocal(index)
			call("_[_]", anyMeta)
			L1Ext_doSetLocalSlot(element)
			// :: ... |elements[index]| ...
			L1_doPushOuter(elementsOuter)
			L1_doPushLocal(index)
			call("_[_]", anyMeta)
			call("`|_`|", extendedWholeNumbers)
			// :: ... |elements[index]| = 1 ...
			pushLiteral(one)
			call("_=_", booleanType)
			// :: ... [...elements ... index ...] ...
			L1_doPushLastOuter(elementsOuter)
			L1_doPushLastLocal(index)
			close(
				emptyList(),
				listOf(
					"elements" to elementsType,
					"index" to naturalNumbers),
				TOP())
			// :; [...]
			pushLiteral(
				createFunction(
					helper.createDummyRawFunction(
						emptyList(), emptyList(), TOP()),
					emptyTuple))
			// :: If _ = 1 then [...elements ... index...] else [...]
			call("If_then_else_", TOP())
		}

		helper.testOptimize(rawFunction)
	}

	/**
	 * This was a block inside the semantic restriction for `"_-_"`, for calls
	 * taking a tuple and element to exclude.
	 *
	 * The proximal problem was an attempt to send [extractInt] to
	 * [positiveInfinity].  It was expecting the value to be a tag ordinal,
	 * inside the tag calculations for [TypeTagDecisionStep].  This was traced
	 * down to block#20 (may drift as the optimizer changes), where a merge of
	 * control flow combined two not-bottom restrictions and somehow ended up
	 * with a may-be-bottom restriction (for the tupleType outer).  This led to
	 * exposing a different bug in [TypeTagDecisionStep], where an edge that had
	 * an impossible restriction wasn't being eliminated.
	 *
	 * Resolutions:
	 *   TBD – fix the edge-building loop in [TypeTagDecisionStep].
	 *   TBD - fix the control flow merge code to keep bottom out.
	 */
	@Test
	fun testSemanticRestrictionOfTupleSubtraction_4()
	{
		val rawFunction = helper.rawFunction(tupleMeta) {
			// Constants
			val unionLocal = createConstant(anyMeta)
			declareName("union")

			// Outers
			val tupleTypeOuter = createOuter(tupleMeta)
			declareName("tupleType")

			// :: union ::= ∪ tupleType[1..|tupleType's leading types|+1];
			L1_doPushOuter(tupleTypeOuter)
			pushLiteral(one)
			L1_doPushOuter(tupleTypeOuter)
			call("_'s⁇leading types", zeroOrMoreOf(anyMeta))
			call("`|_`|", wholeNumbers)
			pushLiteral(one)
			call("_+_", naturalNumbers)
			call("∪_[_.._]", anyMeta)
			L1Ext_doSetLocalSlot(unionLocal)

			// :: <union… | 0 max (⌊tupleType⌋-1).. ⌈tupleType⌉>
			L1_doPushLastLocal(unionLocal)
			L1_doMakeTuple(1)
			pushLiteral(zero)
			L1_doPushOuter(tupleTypeOuter)
			call("⌊_⌋", wholeNumbers)
			pushLiteral(one)
			call("_-_",
				integerRangeType(negativeOne, true, positiveInfinity, false))
			L1_doMakeTuple(2)
			call("«_‡max»", wholeNumbers)
			L1_doPushLastOuter(tupleTypeOuter)
			call("⌈_⌉", inclusive(zero, positiveInfinity))
			call("<«_‡,»`…`|_.._>", tupleMeta)
		}

		helper.testOptimize(rawFunction)
	}

	@Test
	fun testSemanticRestrictionOfTupleSubtractionL2Execution()
	{
		// Regression test for Tuples:4429 - ensure the max call result check
		// is not unconditionally failing during L2 translation.
		// The bug was that the passed-check branch would emit an ImpossibleCode
		// instruction due to manifest state corruption at the merge point
		// before the max call's result type check.
		val rawFunction = helper.rawFunction(tupleMeta) {
			// Constants
			val unionLocal = createConstant(anyMeta)
			declareName("union")

			// Outers
			val tupleTypeOuter = createOuter(tupleMeta)
			declareName("tupleType")

			// :: union ::= ∪ tupleType[1..|tupleType's leading types|+1];
			L1_doPushOuter(tupleTypeOuter)
			pushLiteral(one)
			L1_doPushOuter(tupleTypeOuter)
			call("_'s⁇leading types", zeroOrMoreOf(anyMeta))
			call("`|_`|", wholeNumbers)
			pushLiteral(one)
			call("_+_", naturalNumbers)
			call("∪_[_.._]", anyMeta)
			L1Ext_doSetLocalSlot(unionLocal)

			// :: <union… | 0 max (⌊tupleType⌋-1).. ⌈tupleType⌉>
			L1_doPushLastLocal(unionLocal)
			L1_doMakeTuple(1)
			pushLiteral(zero)
			L1_doPushOuter(tupleTypeOuter)
			call("⌊_⌋", wholeNumbers)
			pushLiteral(one)
			call("_-_",
				integerRangeType(negativeOne, true, positiveInfinity, false))
			L1_doMakeTuple(2)
			call("«_‡max»", wholeNumbers)
			L1_doPushLastOuter(tupleTypeOuter)
			call("⌈_⌉", inclusive(zero, positiveInfinity))
			call("<«_‡,»`…`|_.._>", tupleMeta)
		}

		// Force L2 optimization. This should not fail with
		// "return result disagreed with expected type" for the max call.
		// The bug manifested as the passed-check branch becoming unreachable
		// due to an impossible restriction in the manifest at the merge point.
		helper.testOptimize(rawFunction)

		// Verify the compiled chunk contains return instructions.
		// If the passed-check branch became unreachable, the return paths
		// would be eliminated during dead code removal.
		val hasReturnInstructions =
			rawFunction.finalL2Instructions.any { it is L2_RETURN }
		assertTrue(hasReturnInstructions,
			"Compiled chunk should contain return instructions; " +
			"if not, the passed-check branch was likely made unreachable")
	}

	@Test
	fun testImpossibleWithArgument()
	{
		// Uses tupleType as argument #1 (should PASS with L2_RETURN)
		val rawFunction = helper.rawFunction(tupleMeta) {
			argumentTypes(tupleMeta)
			val tupleTypeArg = declareName("tupleType")

			val unionLocal = createConstant(anyMeta)
			declareName("union")

			L1_doPushLocal(tupleTypeArg)
			pushLiteral(one)
			L1_doPushLocal(tupleTypeArg)
			call("_'s⁇leading types", zeroOrMoreOf(anyMeta))
			call("`|_`|", wholeNumbers)
			pushLiteral(one)
			call("_+_", naturalNumbers)
			call("∪_[_.._]", anyMeta)
			L1Ext_doSetLocalSlot(unionLocal)

			L1_doPushLastLocal(unionLocal)
			L1_doMakeTuple(1)
			pushLiteral(zero)
			L1_doPushLocal(tupleTypeArg)
			call("⌊_⌋", wholeNumbers)
			pushLiteral(one)
			call("_-_",
				integerRangeType(negativeOne, true, positiveInfinity, false))
			L1_doMakeTuple(2)
			call("«_‡max»", wholeNumbers)
			L1_doPushLastLocal(tupleTypeArg)
			call("⌈_⌉", inclusive(zero, positiveInfinity))
			call("<«_‡,»`…`|_.._>", tupleMeta)
		}

		helper.testOptimize(rawFunction)

		val hasReturnInstructions =
			rawFunction.finalL2Instructions.any { it is L2_RETURN }
		assertTrue(hasReturnInstructions,
			"Argument version: chunk should contain return instructions")
	}

	@Test
	fun testImpossibleWithOuter()
	{
		// Uses tupleType as outer (should FAIL - no L2_RETURN)
		val rawFunction = helper.rawFunction(tupleMeta) {
			val unionLocal = createConstant(anyMeta)
			declareName("union")

			val tupleTypeOuter = createOuter(tupleMeta)
			declareName("tupleType")

			L1_doPushOuter(tupleTypeOuter)
			pushLiteral(one)
			L1_doPushOuter(tupleTypeOuter)
			call("_'s⁇leading types", zeroOrMoreOf(anyMeta))
			call("`|_`|", wholeNumbers)
			pushLiteral(one)
			call("_+_", naturalNumbers)
			call("∪_[_.._]", anyMeta)
			L1Ext_doSetLocalSlot(unionLocal)

			L1_doPushLastLocal(unionLocal)
			L1_doMakeTuple(1)
			pushLiteral(zero)
			L1_doPushOuter(tupleTypeOuter)
			call("⌊_⌋", wholeNumbers)
			pushLiteral(one)
			call("_-_",
				integerRangeType(negativeOne, true, positiveInfinity, false))
			L1_doMakeTuple(2)
			call("«_‡max»", wholeNumbers)
			L1_doPushLastOuter(tupleTypeOuter)
			call("⌈_⌉", inclusive(zero, positiveInfinity))
			call("<«_‡,»`…`|_.._>", tupleMeta)
		}

		helper.testOptimize(rawFunction)

		val hasReturnInstructions =
			rawFunction.finalL2Instructions.any { it is L2_RETURN }
		assertTrue(hasReturnInstructions,
			"Outer version: chunk should contain return instructions")
	}

	/**
	 * Test optimization of a function with two arguments of equal instance
	 * types.  This triggered an L2 translation failure during initial code
	 * generation due to type restrictions on the first two arguments being
	 * identical.
	 */
	@Test
	fun test_EqualInstanceTypeArguments()
	{
		val singletonType = instanceType(one)
		val resultType = integerRangeType(two, true, positiveInfinity, false)
		val rawFunction = helper.rawFunction(resultType) {
			argumentTypes(singletonType, singletonType, naturalNumbers)
			val x = declareName("x")
			val y = declareName("y")
			val z = declareName("z")

			// :: x + y + z + 1
			L1_doPushLocal(x)
			L1_doPushLocal(y)
			call("_+_", resultType)
			L1_doPushLocal(z)
			call("_+_", resultType)
			pushLiteral(one)
			call("_+_", resultType)
		}

		helper.testOptimize(rawFunction)
	}

	/**
	 * Check that a write to a local that is aliased by a closure happens before
	 * a call that may run the closure.  The function closes over its local,
	 * then assigns it, then invokes the closure, which reads the local through
	 * the variable it captured.  The assignment must not be postponed past the
	 * invocation, or the closure would read the earlier value.
	 */
	@Test
	fun testSetOfAliasedLocalPrecedesInvoke()
	{
		val reader = helper.rawFunction(integers) {
			val variable = createOuter(variableTypeFor(integers))
			// :: ↓variable
			L1_doGetOuter(variable)
		}
		val rawFunction = helper.rawFunction(integers) {
			val x = createLocal(variableTypeFor(integers))
			// :: x := 1;
			pushLiteral(one)
			L1_doSetLocal(x)
			// :: reader ::= [x];   (left on the stack)
			L1_doPushLocal(x)
			L1_doClose(1, addLiteral(reader))
			// :: x := 2;
			pushLiteral(two)
			L1_doSetLocal(x)
			// :: Invoke reader with <>
			pushLiteral(emptyTuple)
			call("Invoke_with tuple_", integers)
		}
		helper.testOptimize(rawFunction)
		val result = helper.executeRawFunction(rawFunction)
		assertEquals(two, result)
	}

	/**
	 * Check that a write to a local that is aliased by a tuple happens before
	 * a read of the variable taken back out of the tuple.  That read reaches
	 * the variable through the tuple rather than through the local, so it does
	 * not depend on the write's output, but it reads the same variable object,
	 * and must see the written value.
	 */
	@Test
	fun testSetOfAliasedLocalPrecedesAliasedRead()
	{
		val rawFunction = helper.rawFunction(integers) {
			val x = createLocal(variableTypeFor(integers))
			// :: x := 1;
			pushLiteral(one)
			L1_doSetLocal(x)
			// :: t ::= <x>;   (left on the stack)
			L1_doPushLocal(x)
			L1_doMakeTuple(1)
			// :: x := 2;
			pushLiteral(two)
			L1_doSetLocal(x)
			// :: ↓t[1]
			pushLiteral(one)
			call("_[_]", variableTypeFor(integers))
			call("↓_", integers)
		}
		helper.testOptimize(rawFunction)
		val result = helper.executeRawFunction(rawFunction)
		assertEquals(two, result)
	}

	/**
	 * Check that a closure's write to a local it captured is seen by the
	 * function that owns the local.  The function closes over its local,
	 * assigns it, then invokes the closure, which assigns the local through the
	 * variable it captured, then reads the local.  The function's own
	 * assignment must not be postponed past the invocation, where it would
	 * overwrite the closure's assignment, nor may the read be answered from
	 * the function's own assignment.
	 */
	@Test
	fun testWriteThroughAliasIsSeenByLocalRead()
	{
		val three = fromInt(3)
		val writer = helper.rawFunction(integers) {
			val variable = createOuter(variableTypeFor(integers))
			// :: variable := 2;
			pushLiteral(two)
			L1_doSetOuter(variable)
			// :: 2
			pushLiteral(two)
		}
		val rawFunction = helper.rawFunction(integers) {
			val x = createLocal(variableTypeFor(integers))
			// :: x := 1;
			pushLiteral(one)
			L1_doSetLocal(x)
			// :: writer ::= [x];   (left on the stack)
			L1_doPushLocal(x)
			L1_doClose(1, addLiteral(writer))
			// :: x := 3;
			pushLiteral(three)
			L1_doSetLocal(x)
			// :: Invoke writer with <>;
			pushLiteral(emptyTuple)
			call("Invoke_with tuple_", integers)
			L1_doPop()
			// :: x
			L1_doGetLocal(x)
		}
		helper.testOptimize(rawFunction)
		val result = helper.executeRawFunction(rawFunction)
		assertEquals(two, result)
	}

	/**
	 * Optimize residue arithmetic reduced from `Write_to_` in File Iterators.
	 * Code splitting separates the paths on which `start + newBufferSize`
	 * fits in an `i64` from those on which it must be boxed, and division
	 * asks to split again on its dividend being in `i63`.  A merge then
	 * forces a constant onto one of the resulting edges, and the constant
	 * must become live there.
	 *
	 * ```
	 * [
	 *     newBufferSize : whole number,
	 *     start : natural number,
	 *     alignment : natural number
	 * |
	 *     dividend ::= start + newBufferSize - 1;
	 *     residue ::= dividend - alignment × (dividend ÷ alignment);
	 *     newBufferSize - residue;
	 * ]
	 * ```
	 */
	@Test
	fun forcedConstantOnBoxedSumEdge()
	{
		val rawFunction = helper.rawFunction(TOP()) {
			argumentTypes(wholeNumbers, naturalNumbers, naturalNumbers)
			val newBufferSize = declareName("newBufferSize")
			val start = declareName("start")
			val alignmentArg = declareName("alignment")
			val dividend = createConstant(wholeNumbers)
			assertEquals(declareName("dividend"), dividend)
			val residue = createConstant(NUMBER())
			assertEquals(declareName("residue"), residue)

			// dividend ::= start + newBufferSize - 1;
			L1_doPushLastLocal(start)
			L1_doPushLocal(newBufferSize)
			call("_+_", naturalNumbers)
			pushLiteral(one)
			call("_-_", wholeNumbers)
			L1Ext_doSetLocalSlot(dividend)

			// residue ::= dividend - alignment × (dividend ÷ alignment);
			L1_doPushLocal(dividend)
			L1_doPushLocal(alignmentArg)
			L1_doPushLastLocal(dividend)
			L1_doPushLastLocal(alignmentArg)
			call("_÷_", NUMBER())
			call("_×_", NUMBER())
			call("_-_", NUMBER())
			L1Ext_doSetLocalSlot(residue)

			// newBufferSize - residue;
			L1_doPushLastLocal(newBufferSize)
			L1_doPushLastLocal(residue)
			call("_-_", NUMBER())
			L1_doPop()
			pushLiteral(nil)
		}
		helper.testOptimize(rawFunction)
	}

	/**
	 * Optimize the size computation of `a counting reader from_to_`, embedded
	 * in a caller that passes constants:
	 *
	 * ```
	 * Method "size from_to_" is
	 * [
	 *     first : integer,
	 *     last : integer
	 * |
	 *     cast last - first + 1 into [n : [0..∞] | n] else [-1]
	 * ];
	 * [size from 1 to 10 = 10]
	 * ```
	 *
	 * Once `last - first` is known to be `9`, every edge that knows it also
	 * knows that `last - first + 1` is `10`.
	 */
	@Test
	fun sizeOfConstantRangeIsConstant()
	{
		val nonnegative = integerRangeType(zero, true, positiveInfinity, true)
		val identity = helper.rawFunction(nonnegative) {
			argumentTypes(nonnegative)
			L1_doPushLocal(1)
		}
		val fallback = helper.rawFunction(inclusive(-1, -1)) {
			pushLiteral(fromInt(-1))
		}
		helper.defineMethod("size from_to_", integers) {
			argumentTypes(integers, integers)
			// :: cast last - first + 1 into [n : [0..∞] | n] else [-1]
			L1_doPushLocal(2)
			L1_doPushLocal(1)
			call("_-_", integers)
			pushLiteral(one)
			call("_+_", integers)
			pushLiteral(createFunction(identity, emptyTuple))
			pushLiteral(createFunction(fallback, emptyTuple))
			call("Cast|cast_into_else_", integers)
		}
		val size = helper.lookupOrCreate("size from_to_").bundleMethod
			.definitionsTuple.single().bodyBlock().code()
		helper.testOptimize(size)
		val rawFunction = helper.rawFunction(booleanType) {
			// :: size from 1 to 10 = 10
			pushLiteral(one)
			pushLiteral(fromInt(10))
			call("size from_to_", integers)
			pushLiteral(fromInt(10))
			call("_=_", booleanType)
		}
		helper.testOptimize(rawFunction)
		assertEquals(trueObject, helper.executeRawFunction(rawFunction))
	}

	/**
	 * Optimize and run the quasi-destructive update of a tuple held in a
	 * local:
	 *
	 * ```
	 * [
	 *     t : <natural number…|> := <1,2,3>;
	 *     <1,5,3> = t[2] → 5
	 * ]
	 * ```
	 *
	 * Once the local is known to hold `<1,2,3>`, the update's guaranteed
	 * type is computed from the tuple's element types, and it must say that
	 * the second element is now `5`.  Otherwise the comparison is proven
	 * false, and the code that answers `true` is wrongly cut away.
	 */
	@Test
	fun quasiDestructiveUpdateOfConstantTuple()
	{
		val naturals = zeroOrMoreOf(naturalNumbers)
		val rawFunction = helper.rawFunction(booleanType) {
			val t = createLocal(variableTypeFor(naturals))
			// :: t := <1,2,3>;
			pushLiteral(tupleFromIntegerList(listOf(1, 2, 3)).makeShared())
			L1_doSetLocal(t)
			// :: <1,5,3> = t[2] → 5
			pushLiteral(tupleFromIntegerList(listOf(1, 5, 3)).makeShared())
			L1_doGetLocal(t)
			pushLiteral(two)
			pushLiteral(fromInt(5))
			call("_[_]→_", naturals)
			call("_=_", booleanType)
		}
		helper.testOptimize(rawFunction)
		assertEquals(trueObject, helper.executeRawFunction(rawFunction))
	}

	/**
	 * Optimize and run the extraction of an instance of a type whose instance
	 * count is already known, as in `_'s⁇instance`:
	 *
	 * ```
	 * [
	 *     t : boolean's type
	 * |
	 *     <|t|, t's instances→tuple[1]>
	 * ]
	 * ```
	 *
	 * Once the instance count is known to be finite, the set of instances is
	 * narrowed by its size and its element type.  Its elements are instances
	 * of `t`, so they are booleans, not types.  Were they said to be types, an
	 * element taken from the set could be proven not to be a boolean, and a
	 * check that it is one would always fail.  The count is part of the
	 * result, so that it is still known when the set of instances is narrowed.
	 */
	@Test
	fun instancesOfKnownCountAreInstancesNotTypes()
	{
		val rawFunction = helper.rawFunction(mostGeneralTupleType) {
			argumentTypes(instanceMeta(booleanType))
			// :: <|t|, t's instances→tuple[1]>
			L1_doPushLocal(1)
			call("`|_`|", wholeNumbers)
			L1_doPushLocal(1)
			call("_'s⁇instances", mostGeneralSetType())
			call("_→tuple", mostGeneralTupleType)
			pushLiteral(one)
			call("_[_]", booleanType)
			L1_doMakeTuple(2)
		}
		helper.testOptimize(rawFunction)
		val instancesRuns = rawFunction.l2Instructions.filter {
			it is L2_RUN_INFALLIBLE_PRIMITIVE
				&& it.primitive.constant === P_Instances
		}
		assertTrue(
			instancesRuns.isNotEmpty(),
			"Expected the instances to be extracted")
		val setOfBooleans =
			setTypeForSizesContentType(wholeNumbers, booleanType)
		instancesRuns.forEach { run ->
			val resultType = (run as L2_RUN_INFALLIBLE_PRIMITIVE)
				.result.restriction().type
			assertTrue(
				resultType.isSubtypeOf(setOfBooleans),
				"Expected a set of booleans, but got $resultType")
		}
		val result = helper.executeRawFunction(
			rawFunction, listOf(booleanType))
		assertTrue(
			result.tupleAt(2).isInstanceOf(booleanType),
			"Expected a boolean, but got $result")
	}

	/**
	 * Optimize and run the intersection of a variable type's read type with
	 * `any`, as in the macro `Atomically update_using_`:
	 *
	 * ```
	 * [
	 *     varType : (read any/write ⊥)'s type
	 * |
	 *     varType's read type ∩ any
	 * ]
	 * ```
	 *
	 * The read type is a subtype of `any`, so the intersection is proven to
	 * be the read type itself, and the two values become synonyms.  Neither
	 * is computed until it is needed.  An instruction that would compute the
	 * intersection reads the read type, which is now the very value it would
	 * produce, so producing the value must instead compute the read type from
	 * the variable type.
	 */
	@Test
	fun intersectionProvenEqualToItsArgumentIsProducedFromTheArgument()
	{
		val rawFunction = helper.rawFunction(anyMeta) {
			argumentTypes(
				instanceMeta(variableReadWriteType(Types.ANY(), bottom)))
			// :: varType's read type ∩ any
			L1_doPushLocal(1)
			call("_'s⁇read type", anyMeta)
			pushLiteral(Types.ANY())
			call("_∩_", anyMeta)
		}
		helper.testOptimize(rawFunction)
		rawFunction.l2Instructions.forEach { instruction ->
			val written = instruction.writeOperands
				.flatMap { it.semanticValues() }
				.toSet()
			instruction.readOperands.forEach { read ->
				assertFalse(
					read.semanticValue() in written,
					"Instruction reads a value it produces: $instruction")
			}
		}
		val readType = variableTypeFor(stringType).readType
		val result = helper.executeRawFunction(
			rawFunction, listOf(variableTypeFor(stringType)))
		assertEquals(readType, result)
	}

	/**
	 * Optimize and run the intersection of an unrestricted variable type's
	 * read type with `any`:
	 *
	 * ```
	 * [
	 *     varType : variable's type
	 * |
	 *     varType's read type ∩ any
	 * ]
	 * ```
	 *
	 * The read type may be `⊤`, and `⊤ ∩ any` is `any`, so the intersection
	 * is not the read type.  That every possible read type is an *instance*
	 * of `any` says nothing about whether it is a *subtype* of `any`.
	 */
	@Test
	fun intersectionOfTopWithAnyIsAny()
	{
		val rawFunction = helper.rawFunction(anyMeta) {
			argumentTypes(instanceMeta(mostGeneralVariableType))
			// :: varType's read type ∩ any
			L1_doPushLocal(1)
			call("_'s⁇read type", topMeta)
			pushLiteral(Types.ANY())
			call("_∩_", anyMeta)
		}
		helper.testOptimize(rawFunction)
		assertEquals(TOP(), mostGeneralVariableType.readType)
		val result = helper.executeRawFunction(
			rawFunction, listOf(mostGeneralVariableType))
		assertEquals(Types.ANY(), result)
	}

	/**
	 * Optimize and run the unions of an unrestricted type with `⊤` and with
	 * `⊥`:
	 *
	 * ```
	 * [
	 *     t : type
	 * |
	 *     <t ∪ ⊤, t ∪ ⊥>
	 * ]
	 * ```
	 *
	 * Every type is a subtype of `⊤`, so `t ∪ ⊤` is `⊤`, and `t ∪ ⊥` is `t`.
	 * Both are known without computing a union.
	 */
	@Test
	fun unionWithTopIsTopAndWithBottomIsItself()
	{
		val rawFunction = helper.rawFunction(mostGeneralTupleType) {
			argumentTypes(topMeta)
			// :: <t ∪ ⊤, t ∪ ⊥>
			L1_doPushLocal(1)
			pushLiteral(TOP())
			call("_∪_", topMeta)
			L1_doPushLocal(1)
			pushLiteral(bottom)
			call("_∪_", topMeta)
			L1_doMakeTuple(2)
		}
		helper.testOptimize(rawFunction)
		assertTrue(
			rawFunction.l2Instructions.none { it is L2_TYPE_UNION },
			"Expected no union to be computed")
		val result =
			helper.executeRawFunction(rawFunction, listOf(integers))
		assertEquals(tuple(TOP(), integers), result)
	}

	/**
	 * Optimize and run the union of an unrestricted type with `any`:
	 *
	 * ```
	 * [
	 *     t : type
	 * |
	 *     t ∪ any
	 * ]
	 * ```
	 *
	 * The type may be `⊤`, which is not a subtype of `any`, so the union is
	 * neither argument in general: `⊤ ∪ any` is `⊤`, but `integer ∪ any` is
	 * `any`.  That every possible type is an *instance* of `any` says
	 * nothing about whether it is a *subtype* of `any`.
	 */
	@Test
	fun unionOfUnrestrictedTypeWithAnyIsComputed()
	{
		val rawFunction = helper.rawFunction(topMeta) {
			argumentTypes(topMeta)
			// :: t ∪ any
			L1_doPushLocal(1)
			pushLiteral(Types.ANY())
			call("_∪_", topMeta)
		}
		helper.testOptimize(rawFunction)
		assertEquals(
			TOP(), helper.executeRawFunction(rawFunction, listOf(TOP())))
		assertEquals(
			Types.ANY(),
			helper.executeRawFunction(rawFunction, listOf(integers)))
	}

	/**
	 * Optimize and run the extraction of the instance of a metatype, as in
	 * `_'s⁇instance` applied to a reader type's element type:
	 *
	 * ```
	 * [
	 *     t : (any's type)'s type
	 * |
	 *     <|t|, t's instances→tuple[1]>
	 * ]
	 * ```
	 *
	 * The argument is the metatype of some type `E`, whose sole instance is
	 * `E` itself.
	 */
	@Test
	fun instanceOfAMetatypeIsItsType()
	{
		val rawFunction = helper.rawFunction(mostGeneralTupleType) {
			argumentTypes(instanceMeta(anyMeta))
			// :: <|t|, t's instances→tuple[1]>
			L1_doPushLocal(1)
			call("`|_`|", wholeNumbers)
			L1_doPushLocal(1)
			call("_'s⁇instances", mostGeneralSetType())
			call("_→tuple", mostGeneralTupleType)
			pushLiteral(one)
			call("_[_]", anyMeta)
			L1_doMakeTuple(2)
		}
		helper.testOptimize(rawFunction)
		val result = helper.executeRawFunction(
			rawFunction, listOf(instanceMeta(integers)))
		assertEquals(tuple(one, integers), result)
	}

	/**
	 * Optimize a tuple subscript whose bounds cannot be proven:
	 *
	 * ```
	 * [
	 *     t : tuple,
	 *     i : integer
	 * |
	 *     t[i]
	 * ]
	 * ```
	 *
	 * Where the bounds check fails, the primitive is known to fail, and since
	 * it is foldable, it fails the same way when the function is invoked
	 * there.  The function's code for a failed primitive cannot return, so
	 * neither can the invocation, which has no result and no return edge.
	 */
	@Test
	fun failedTupleSubscriptDoesNotReturn()
	{
		val rawFunction = helper.rawFunction(Types.ANY()) {
			argumentTypes(mostGeneralTupleType, integers)
			// :: t[i]
			L1_doPushLocal(1)
			L1_doPushLocal(2)
			call("_[_]", Types.ANY())
		}
		helper.testOptimize(rawFunction)
		val instructions = rawFunction.l2Instructions
		val fallbacks = instructions
			.filterIsInstance<L2_INVOKE>()
			.filter { !it.canExpand.constant }
		assertTrue(
			fallbacks.isNotEmpty(),
			"Expected the failed bounds check to invoke the function")
		fallbacks.forEach { invoke ->
			assertFalse(
				invoke.canReturn || invoke.result.elements.isNotEmpty(),
				"Expected no return from $invoke")
		}
		val tuple = tupleFromIntegerList(listOf(10, 20, 30))
		assertEquals(
			fromInt(20),
			helper.executeRawFunction(rawFunction, listOf(tuple, two)))
	}

	/**
	 * A frame embedded from a closure is reified with the closure as its
	 * function, so its reification paths make the closure again from its
	 * outers, and an outer read in the frame is the outer's own value:
	 *
	 * ```
	 * [k : [2..3] |
	 * 	invoke [If k = 2 then [g()] else [h()]] with <>
	 * ]
	 * ```
	 *
	 * The test of `k = 2` makes `k` the constant 2 on one branch and 3 on
	 * the other, so neither branch holds it in a register.  Each branch calls
	 * a function that may reify, and their reification paths merge before
	 * the embedded frame is reified.  At that merge, `k` is no longer a
	 * constant, so it must arrive in a register.  It must not be left to be
	 * produced from the closure as its outer, since the closure is itself
	 * produced from `k`.
	 */
	@Test
	fun outerOfEmbeddedClosureIsNotProducedFromTheClosure()
	{
		val choices = inclusive(2, 3)
		val thenBlock = helper.rawFunction(TOP()) {
			callNewDummy("g", emptyList(), TOP())
		}
		val elseBlock = helper.rawFunction(TOP()) {
			callNewDummy("h", emptyList(), TOP())
		}
		val block = helper.rawFunction(booleanType) {
			val k = createOuter(choices)
			// :: If k = 2 then [g()] else [h()]
			L1_doPushOuter(k)
			pushLiteral(two)
			call("_=_", booleanType)
			L1_doClose(0, addLiteral(thenBlock))
			L1_doClose(0, addLiteral(elseBlock))
			call("If_then_else_", booleanType)
			L1_doPop()
			// :: k = 2
			L1_doPushOuter(k)
			pushLiteral(two)
			call("_=_", booleanType)
		}
		val twoBlock = helper.rawFunction(singleInt(2)) {
			primitive = P_PushConstant
			pushLiteral(two)
		}
		val threeBlock = helper.rawFunction(singleInt(3)) {
			primitive = P_PushConstant
			pushLiteral(fromInt(3))
		}
		val rawFunction = helper.rawFunction(booleanType) {
			val c = createConstant(booleanType)
			val k = createConstant(choices)
			// :: c ::= pick();
			callNewDummy("pick", emptyList(), booleanType)
			L1Ext_doSetLocalSlot(c)
			// :: k ::= If c then [2] else [3];
			L1_doPushLastLocal(c)
			L1_doClose(0, addLiteral(twoBlock))
			L1_doClose(0, addLiteral(threeBlock))
			call("If_then_else_", choices)
			L1Ext_doSetLocalSlot(k)
			// :: invoke [If k = 2 then [g()] else [h()]] with <>
			L1_doPushLastLocal(k)
			L1_doClose(1, addLiteral(block))
			pushLiteral(emptyTuple)
			call("Invoke_with tuple_", booleanType)
		}
		// Optimize the block before its caller, so that it can be embedded.
		// The branches stay invocations within it, which share the
		// reification path of its call of "If_then_else_".
		helper.testOptimize(block)
		helper.testOptimize(rawFunction)
		// The block's frame was embedded, so its closure is made only where
		// that frame is reified.
		val instructions = rawFunction.l2Instructions
		assertTrue(
			instructions.any {
				it is L2_RUN_INFALLIBLE_PRIMITIVE
					&& it.primitive.constant === P_CloseFunction
					&& it.arguments.elements[0].semanticValue().constant
						.notNullAnd { equals(block) }
			},
			"Expected the embedded frame's closure to be made: $instructions")
	}

	/**
	 * An invocation whose primitive is known to fail cannot return, since
	 * the function's code for a failed primitive cannot return.  It may still
	 * reify, as when that code raises an exception, so its frame is still
	 * captured as a continuation.  But nothing can return into that
	 * continuation either, so resuming it leads only to unreachable code,
	 * immediately after the entry point:
	 *
	 * ```
	 * [
	 *     t : tuple,
	 *     i : integer
	 * |
	 *     t[i]
	 * ]
	 * ```
	 */
	@Test
	fun failedTupleSubscriptCannotBeReturnedInto()
	{
		val rawFunction = helper.rawFunction(Types.ANY()) {
			argumentTypes(mostGeneralTupleType, integers)
			// :: t[i]
			L1_doPushLocal(1)
			L1_doPushLocal(2)
			call("_[_]", Types.ANY())
		}
		helper.testOptimize(rawFunction)
		val fallbacks = rawFunction.l2Instructions
			.filterIsInstance<L2_INVOKE>()
			.filter { !it.canExpand.constant }
		assertTrue(
			fallbacks.isNotEmpty(),
			"Expected the failed bounds check to invoke the function")
		fallbacks.forEach { invoke ->
			val reification = invoke.ifReification.targetBlock()
			val save = reification.instructions()
				.filterIsInstance<L2_SAVE_ALL_AND_PC_TO_INT>()
				.single()
			val resume = save.reference.targetBlock().instructions()
			assertTrue(
				resume.size >= 2
					&& resume[0].isEntryPoint
					&& resume[1] is L2_UNREACHABLE_CODE,
				"Expected no return into the reified frame of $invoke, but " +
					"it resumes with $resume")
		}
	}

	/**
	 * Dividing by zero fails only for an integer dividend.  A floating point
	 * dividend divided by zero is infinite, or not a number, so a call of
	 * division with a divisor of zero can return:
	 *
	 * ```
	 * [d : double | d ÷ 0]
	 * ```
	 *
	 * Were division claimed to fail whatever the dividend, the call would be
	 * taken to answer nothing, and generated as unable to return.
	 */
	@Test
	fun doubleDividedByZeroReturns()
	{
		val rawFunction = helper.rawFunction(Types.NUMBER()) {
			argumentTypes(Types.DOUBLE())
			// :: d ÷ 0
			L1_doPushLocal(1)
			pushLiteral(zero)
			call("_÷_", Types.NUMBER())
		}
		helper.testOptimize(rawFunction)
		assertEquals(
			fromDouble(Double.POSITIVE_INFINITY),
			helper.executeRawFunction(rawFunction, listOf(fromDouble(1.0))))
	}

	/**
	 * Adding zero to an extended integer answers it unchanged, even where the
	 * addition as a whole might fail, as `∞ + -∞` does:
	 *
	 * ```
	 * [x : extended integer | x + 0]
	 * ```
	 *
	 * The identity holds whenever the call succeeds, and with zero as an
	 * argument it cannot fail, so the call is replaced by its first argument
	 * outright, with neither an invocation nor a run of the addition left.
	 */
	@Test
	fun extendedIntegerPlusZeroIsItself()
	{
		val rawFunction = helper.rawFunction(extendedIntegers) {
			argumentTypes(extendedIntegers)
			// :: x + 0
			L1_doPushLocal(1)
			pushLiteral(zero)
			call("_+_", extendedIntegers)
		}
		helper.testOptimize(rawFunction)
		val instructions = rawFunction.finalL2Instructions
		assertTrue(
			instructions.none {
				it is L2_INVOKE || it is L2_RUN_INFALLIBLE_PRIMITIVE
			},
			"Expected no addition to remain")
		listOf(positiveInfinity, fromInt(-5)).forEach { x ->
			assertEquals(x, helper.executeRawFunction(rawFunction, listOf(x)))
		}
	}

	/**
	 * The exclusive or of an integer with itself is zero, without computing
	 * it:
	 *
	 * ```
	 * [x : integer | x bit⊕ x]
	 * ```
	 */
	@Test
	fun bitwiseXorWithItselfIsZero()
	{
		val rawFunction = helper.rawFunction(integers) {
			argumentTypes(integers)
			// :: x bit⊕ x
			L1_doPushLocal(1)
			L1_doPushLocal(1)
			call("_bit⊕_", integers)
		}
		helper.testOptimize(rawFunction)
		val instructions = rawFunction.finalL2Instructions
		assertTrue(
			instructions.none {
				it is L2_INVOKE
					|| it is L2_RUN_INFALLIBLE_PRIMITIVE
					|| it.isBitLogicOperation(Xor)
			},
			"Expected no exclusive or to remain")
		assertEquals(
			zero,
			helper.executeRawFunction(rawFunction, listOf(fromLong(1L shl 40))))
	}

	/**
	 * A nonnegative value that fits in a long, masked by a nonnegative
	 * constant too large for one, is masked in unboxed form by the constant's
	 * low 63 bits, which leaves the answer unchanged:
	 *
	 * ```
	 * [x : [0..2^63) | x bit∧ (2^64 + 5)]
	 * ```
	 */
	@Test
	fun bitwiseAndWithHugeMaskIsUnboxed()
	{
		val mask =
			fromBigInteger(BigInteger.TWO.pow(64) + BigInteger.valueOf(5))
		val rawFunction = helper.rawFunction(integers) {
			argumentTypes(i63)
			// :: x bit∧ (2^64 + 5)
			L1_doPushLocal(1)
			pushLiteral(mask)
			call("_bit∧_", integers)
		}
		helper.testOptimize(rawFunction)
		val instructions = rawFunction.finalL2Instructions
		assertTrue(
			instructions.none {
				it is L2_INVOKE || it is L2_RUN_INFALLIBLE_PRIMITIVE
			},
			"Expected no boxed bitwise and to remain")
		assertTrue(
			instructions.any { it.isBitLogicOperation(And) },
			"Expected an unboxed bitwise and")
		listOf(0L, 5L, 7L, Long.MAX_VALUE).forEach { x ->
			assertEquals(
				fromLong(x and 5L),
				helper.executeRawFunction(rawFunction, listOf(fromLong(x))))
		}
	}
}
