/*
 * L1Translator.kt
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
package avail.optimizer

import avail.AvailRuntime
import avail.AvailRuntime.HookType
import avail.AvailRuntimeSupport
import avail.descriptor.bundles.MessageBundleDescriptor
import avail.descriptor.functions.CompiledCodeDescriptor
import avail.descriptor.functions.CompiledCodeDescriptor.L1InstructionDecoder
import avail.descriptor.functions.FunctionDescriptor.Companion.createFunction
import avail.descriptor.representation.A_BasicObject
import avail.descriptor.representation.A_Atom.Companion.atomName
import avail.descriptor.representation.A_Bundle
import avail.descriptor.representation.A_Bundle.Companion.bundleMethod
import avail.descriptor.representation.A_Bundle.Companion.message
import avail.descriptor.representation.A_Continuation
import avail.descriptor.representation.A_Definition
import avail.descriptor.representation.A_Function
import avail.descriptor.representation.A_Method
import avail.descriptor.representation.A_Method.Companion.definitionsAtOrBelow
import avail.descriptor.representation.A_Method.Companion.definitionsTuple
import avail.descriptor.representation.A_Method.Companion.lookupByTypesFromTuple
import avail.descriptor.representation.A_Method.Companion.numArgs
import avail.descriptor.representation.A_Method.Companion.testingTree
import avail.descriptor.representation.A_Module.Companion.shortModuleNameNative
import avail.descriptor.representation.A_Number.Companion.equalsInt
import avail.descriptor.representation.A_Number.Companion.extractInt
import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.A_RawFunction.Companion.codeStartingLineNumber
import avail.descriptor.representation.A_RawFunction.Companion.countdownToReoptimize
import avail.descriptor.representation.A_RawFunction.Companion.declarationNames
import avail.descriptor.representation.A_RawFunction.Companion.literalAt
import avail.descriptor.representation.A_RawFunction.Companion.localTypeAt
import avail.descriptor.representation.A_RawFunction.Companion.methodName
import avail.descriptor.representation.A_RawFunction.Companion.module
import avail.descriptor.representation.A_RawFunction.Companion.numArgs
import avail.descriptor.representation.A_RawFunction.Companion.numConstants
import avail.descriptor.representation.A_RawFunction.Companion.numLocals
import avail.descriptor.representation.A_RawFunction.Companion.numOuters
import avail.descriptor.representation.A_RawFunction.Companion.numSlots
import avail.descriptor.representation.A_RawFunction.Companion.outerTypeAt
import avail.descriptor.representation.A_RawFunction.Companion.returnTypeIfPrimitiveFails
import avail.descriptor.representation.A_RawFunction.Companion.shortMethodName
import avail.descriptor.representation.A_RegisterDump
import avail.descriptor.representation.A_Sendable.Companion.bodyBlock
import avail.descriptor.representation.A_Sendable.Companion.bodySignature
import avail.descriptor.representation.A_Sendable.Companion.isMethodDefinition
import avail.descriptor.representation.A_String.Companion.asNativeString
import avail.descriptor.representation.A_Tuple
import avail.descriptor.representation.A_Tuple.Companion.tupleAt
import avail.descriptor.representation.A_Tuple.Companion.tupleSize
import avail.descriptor.representation.A_Type
import avail.descriptor.representation.A_Type.Companion.argsTupleType
import avail.descriptor.representation.A_Type.Companion.couldEverBeInvokedWith
import avail.descriptor.representation.A_Type.Companion.instance
import avail.descriptor.representation.A_Type.Companion.instanceCount
import avail.descriptor.representation.A_Type.Companion.isSubtypeOf
import avail.descriptor.representation.A_Type.Companion.lowerBound
import avail.descriptor.representation.A_Type.Companion.rangeIncludesLong
import avail.descriptor.representation.A_Type.Companion.readType
import avail.descriptor.representation.A_Type.Companion.returnType
import avail.descriptor.representation.A_Type.Companion.sizeRange
import avail.descriptor.representation.A_Type.Companion.typeAtIndex
import avail.descriptor.representation.A_Type.Companion.typeIntersection
import avail.descriptor.representation.A_Type.Companion.typeUnion
import avail.descriptor.representation.A_Type.Companion.upperBound
import avail.descriptor.representation.A_Variable
import avail.descriptor.representation.A_Variable.Companion.value
import avail.descriptor.representation.A_Variable.Companion.valueWasStablyComputed
import avail.descriptor.representation.AvailObject
import avail.descriptor.representation.NilDescriptor.Companion.nil
import avail.descriptor.sets.SetDescriptor.Companion.setFromCollection
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tupleFromList
import avail.descriptor.types.AbstractEnumerationTypeDescriptor.Companion.enumerationWith
import avail.descriptor.types.BottomTypeDescriptor.Companion.bottom
import avail.descriptor.types.FunctionTypeDescriptor.Companion.mostGeneralFunctionType
import avail.descriptor.types.InstanceMetaDescriptor.Companion.instanceMeta
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.i32
import avail.descriptor.types.LabelTypeDescriptor.Companion.labelTypeForFunctionType
import avail.descriptor.types.PrimitiveTypeDescriptor.Types
import avail.descriptor.types.TupleTypeDescriptor.Companion.tupleTypeForTypes
import avail.descriptor.types.TypeDescriptor
import avail.descriptor.variables.VariableDescriptor.VariableAccessReactor
import avail.dispatch.InternalLookupTree
import avail.dispatch.LeafLookupTree
import avail.exceptions.MethodDefinitionException
import avail.exceptions.unsupported
import avail.interpreter.execution.Interpreter
import avail.interpreter.execution.Interpreter.Companion.assignmentFunction
import avail.interpreter.execution.Interpreter.Companion.log
import avail.interpreter.levelOne.L1Disassembler
import avail.interpreter.levelOne.L1Operation
import avail.interpreter.levelOne.L1OperationDispatcher
import avail.interpreter.levelTwo.L2Chunk
import avail.interpreter.levelTwo.L2Instruction
import avail.interpreter.levelTwo.operand.L2ArbitraryConstantOperand
import avail.interpreter.levelTwo.operand.L2CommentOperand
import avail.interpreter.levelTwo.operand.L2ConstantOperand
import avail.interpreter.levelTwo.operand.L2IntImmediateOperand
import avail.interpreter.levelTwo.operand.L2PcVectorOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedVectorOperand
import avail.interpreter.levelTwo.operand.L2ReadIntOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedVectorOperand
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.anyRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType
import avail.interpreter.levelTwo.operand.TypeRestriction.RestrictionFlagEncoding.IMMUTABLE_FLAG
import avail.interpreter.levelTwo.operation.L2_ADD_UNDER_FROZEN_FRAME
import avail.interpreter.levelTwo.operation.L2_CREATE_CONTINUATION
import avail.interpreter.levelTwo.operation.L2_CREATE_L1_CONTINUATION
import avail.interpreter.levelTwo.operation.L2_DECREMENT_COUNTER_AND_REOPTIMIZE_ON_ZERO
import avail.interpreter.levelTwo.operation.L2_ENTER_L2_CHUNK
import avail.interpreter.levelTwo.operation.L2_ENTER_L2_CHUNK_FOR_CALL
import avail.interpreter.levelTwo.operation.L2_FALL_BACK_TO_L1
import avail.interpreter.levelTwo.operation.L2_GET_CURRENT_CONTINUATION
import avail.interpreter.levelTwo.operation.L2_GET_IMPLICIT_OBSERVE_FUNCTION
import avail.interpreter.levelTwo.operation.L2_GET_LATEST_RETURN_VALUE
import avail.interpreter.levelTwo.operation.L2_GET_RETURNING_FUNCTION
import avail.interpreter.levelTwo.operation.L2_GET_TYPE
import avail.interpreter.levelTwo.operation.L2_INVOKE
import avail.interpreter.levelTwo.operation.L2_INVOKE_CONSTANT_FUNCTION
import avail.interpreter.levelTwo.operation.L2_INVOKE_INVALID_MESSAGE_RESULT_FUNCTION
import avail.interpreter.levelTwo.operation.L2_LOOKUP_BY_TYPES
import avail.interpreter.levelTwo.operation.L2_LOOKUP_BY_VALUES
import avail.interpreter.levelTwo.operation.L2_MOVE_CONSTANT
import avail.interpreter.levelTwo.operation.L2_MOVE_OUTER_VARIABLE
import avail.interpreter.levelTwo.operation.L2_NOP
import avail.interpreter.levelTwo.operation.L2_REIFY_IF_INTERRUPT
import avail.interpreter.levelTwo.operation.L2_RETURN
import avail.interpreter.levelTwo.operation.L2_RETURN_FROM_REIFICATION_HANDLER
import avail.interpreter.levelTwo.operation.L2_RUN_INFALLIBLE_PRIMITIVE
import avail.interpreter.levelTwo.operation.L2_SAVE_ALL_AND_PC_TO_INT
import avail.interpreter.levelTwo.operation.L2_STRIP_MANIFEST
import avail.interpreter.levelTwo.operation.L2_TRY_PRIMITIVE
import avail.interpreter.levelTwo.operation.L2_TYPE_UNION
import avail.interpreter.levelTwo.operation.L2_UNREACHABLE_CODE
import avail.interpreter.levelTwo.operation.L2_VIRTUAL_CREATE_LABEL
import avail.interpreter.levelTwo.operation.tuples.L2_CREATE_TUPLE
import avail.interpreter.levelTwo.operation.variables.GetClearMode
import avail.interpreter.levelTwo.operation.variables.GetClearMode.ClearIfMutable
import avail.interpreter.levelTwo.operation.variables.GetClearMode.NeverClear
import avail.interpreter.levelTwo.operation.variables.L2_CREATE_VARIABLE
import avail.interpreter.levelTwo.operation.variables.L2_GET_ELIDABLE_LOCAL_VARIABLE
import avail.interpreter.levelTwo.operation.variables.L2_GET_VARIABLE
import avail.interpreter.levelTwo.operation.variables.L2_GET_VARIABLE_CLEARING_IF_MUTABLE
import avail.interpreter.levelTwo.operation.variables.L2_SET_ELIDABLE_LOCAL_VARIABLE
import avail.interpreter.levelTwo.operation.variables.L2_SET_VARIABLE
import avail.interpreter.levelTwo.operation.variables.L2_SET_VARIABLE_NO_CHECK
import avail.interpreter.levelTwo.register.L2Register
import avail.interpreter.primitive.Foldable
import avail.interpreter.primitive.Primitive
import avail.interpreter.primitive.Primitive.Fallibility.CallSiteCannotFail
import avail.interpreter.primitive.Primitive.Fallibility.CallSiteMustFail
import avail.interpreter.primitive.Primitive.Flag
import avail.interpreter.primitive.functions.P_CloseFunction
import avail.interpreter.primitive.privatehelpers.P_PushArgument1
import avail.interpreter.primitive.privatehelpers.P_PushArgument2
import avail.interpreter.primitive.privatehelpers.P_PushArgument3
import avail.interpreter.primitive.privatehelpers.P_PushConstant
import avail.interpreter.primitive.privatehelpers.P_PushLastOuter
import avail.optimizer.DefaultL1ExecutableChunk.DefaultEntryPoint
import avail.optimizer.L2ControlFlowGraph.ZoneType
import avail.optimizer.L2ControlFlowGraph.ZoneType.PROPAGATE_REIFICATION_FOR_INVOKE
import avail.optimizer.L2Generator.Companion.edgeTo
import avail.optimizer.L2Generator.Companion.maxPolymorphismToInlineDispatch
import avail.optimizer.L2GeneratorInterface.SpecialBlock.AFTER_OPTIONAL_PRIMITIVE
import avail.optimizer.L2GeneratorInterface.SpecialBlock.RESTART_LOOP_HEAD
import avail.optimizer.L2GeneratorInterface.SpecialBlock.START
import avail.optimizer.L2Optimizer.GenerationMode
import avail.optimizer.manifest.L2ValueManifest
import avail.optimizer.values.Frame
import avail.optimizer.values.L2SemanticConstant
import avail.optimizer.values.L2SemanticLookup
import avail.optimizer.values.L2SemanticValue
import avail.optimizer.values.L2SemanticValue.Companion.constant
import avail.optimizer.values.L2SemanticValue.Companion.primitiveInvocation
import avail.performance.Statistic
import avail.performance.StatisticReport.L2_OPTIMIZATION_TIME
import java.util.IdentityHashMap
import java.util.logging.Level

/**
 * The `L1Translator` transliterates a sequence of
 * [level&#32;one&#32;instructions][L1Operation] into one or more simple
 * [level&#32;two&#32;instructions][L2Instruction], under the assumption that
 * further optimization steps will be able to transform this code into something
 * much more efficient – without altering the level one semantics.
 *
 * The translation is naive.  A send becomes a slow [L2_LOOKUP_BY_VALUES] of
 * the method definition, a single [L2_INVOKE] of the function it finds, and a
 * check of the result's type where the definitions do not guarantee it.
 * Dispatch logic, the code that primitives generate in place of their calls,
 * and the embedding of callees are all rewrites that instructions make of
 * themselves when the graph is regenerated, notably by code splitting, which
 * keeps apart the paths along which each rewrite pays (see
 * [L2Optimizer.doCodeSplitting]).
 *
 * @author Mark van Gulik &lt;mark@availlang.org&gt;
 * @author Todd L Smith &lt;todd@availlang.org&gt;
 *
 * @property generator
 *   The [L2Generator] for which I'm producing an initial translation.
 * @property interpreter
 *   The [Interpreter] that tripped the translation request.
 * @property code
 *   The [raw&#32;function][CompiledCodeDescriptor] to transliterate into level
 *   two code.
 * @constructor
 * Create a new L1 naive translator for the given [L2Generator].
 *
 * @param generator
 *   The [L2Generator] on which I'm producing an initial translation from L1.
 * @param interpreter
 *   The [Interpreter] that tripped the translation request.
 * @param code
 *   The [A_RawFunction] which is the source of the chunk being created.
 */
class L1Translator private constructor(
	val generator: L2Generator,
	private val interpreter: Interpreter,
	val code: A_RawFunction
) : L1OperationDispatcher, L2GeneratorInterface by generator
{
	/**
	 * Capture the number of arguments that is expected by the [A_RawFunction]
	 * being translated.
	 */
	private val numArgs: Int = code.numArgs()

	/**
	 * Capture the number of local variables (not arguments or constants) that
	 * the [A_RawFunction] builds.
	 */
	private val numLocals: Int = code.numLocals

	/**
	 * The one-based slot indices of the local variables that the
	 * [A_RawFunction] *aliases*, by pushing the variable itself rather than its
	 * value, with [L1Operation.L1_doPushLocal] or
	 * [L1Operation.L1_doPushLastLocal].  Such a push hands the variable to
	 * other code, perhaps a closure or a tuple, and any invocation might then
	 * read or write it.  An aliased local is never elided: it is created
	 * eagerly, and every access to it uses the general variable instructions,
	 * which are ordered against invocations and against each other
	 * (doc/Optimization/Level_Two/Variable_elision.md §Aliased locals).
	 */
	private val aliasedLocals: Set<Int> = buildSet {
		val decoder = L1InstructionDecoder()
		code.setUpInstructionDecoder(decoder, 1)
		val localSlots = numArgs + 1 .. numArgs + numLocals
		while (!decoder.atEnd())
		{
			val operation = decoder.getOperation()
			val operands = operation.operandTypes.map { decoder.getOperand() }
			when (operation)
			{
				L1Operation.L1_doPushLocal, L1Operation.L1_doPushLastLocal ->
					operands[0].takeIf { it in localSlots }?.let(::add)
				else -> { }
			}
		}
	}

	/**
	 * Answer whether the local variable in the given slot is subject to
	 * variable elision, which is to say elision is enabled and the local is not
	 * one of the [aliasedLocals].
	 *
	 * @param slotIndex
	 *   The one-based index of a local variable's slot.
	 * @return
	 *   `true` if the local may be elided, otherwise `false`.
	 */
	private fun isElidableLocal(slotIndex: Int): Boolean =
		enableVariableElision && slotIndex !in aliasedLocals

	/**
	 * The number of slots in the virtualized continuation.  This includes the
	 * arguments, the locals (including the optional primitive failure result),
	 * and the stack slots.
	 */
	private val numSlots: Int = code.numSlots

	/**
	 * An array of names of arguments/locals/constants/labels, if available, to
	 * make it easier to follow [L2ControlFlowGraph]s.
	 */
	private val slotNames: Array<String>

	/**
	 * An array of names of outers, if available, to make it easier to follow
	 * [L2ControlFlowGraph]s.
	 */
	private val outerNames: Array<String>

	init
	{
		val allNames = code.declarationNames.map { it.asNativeString() }
		// Omit the label, since it gets its own subclass of L2SemanticValue.
		slotNames = allNames
			.subList(0, numArgs + numLocals + code.numConstants)
			.withIndex()
			.groupBy(IndexedValue<String>::value, IndexedValue<*>::index)
			// Generated phrases can contain duplicate names, so disambiguate
			// them here.
			.flatMap { (name, indices) ->
				when (indices.size)
				{
					1 -> listOf(IndexedValue(indices[0], name))
					else -> indices.map { IndexedValue(it, "$name/${it+1}") }
				}
			}
			.sortedBy(IndexedValue<String>::index)
			.map(IndexedValue<String>::value)
			.toTypedArray()
		outerNames = allNames
			.subList(allNames.size - code.numOuters, allNames.size)
			.toTypedArray()
	}

	/**
	 * The [L2SemanticValue]s corresponding with the slots of the virtual
	 * continuation.  These indices are zero-based, but the slot numbering is
	 * one-based.
	 */
	private val semanticSlots: Array<L2SemanticValue> =
		Array(numSlots) { createSemanticSlot(1 + it, 1) }

	/**
	 * The current level one nybblecode position during naive translation to
	 * level two.
	 */
	val instructionDecoder = L1InstructionDecoder().also { decoder ->
		code.setUpInstructionDecoder(decoder, 1)
	}

	/**
	 * While translating an L1 nybblecode, this holds the pc of that
	 * instruction.
	 */
	var pcOfCurrentInstruction: Int = -1

	/**
	 * The current stack depth during naive translation to level two.
	 */
	var stackp: Int = numSlots + 1

	/** The stack depth at the start of the current instruction. */
	var stackpOfCurrentInstruction: Int = -1

	/**
	 * The exact function that we're translating, if known.  This is only
	 * non-null if the function captures no outers.
	 */
	private val exactFunctionOrNull: A_Function? =
		computeExactFunctionOrNullForCode(code)

	/**
	 * Get the program counter for the next instruction to be decoded.
	 */
	val pc: Int get() = instructionDecoder.pc

	/**
	 * Create a semantic slot for the given one-based [index], representing the
	 * state just before reaching the specified [afterPc].
	 */
	private fun createSemanticSlot(index: Int, afterPc: Int): L2SemanticValue =
		topFrame.semanticSlot(
			index,
			afterPc,
			if (index <= slotNames.size) slotNames[index - 1] else null)

	/**
	 * Answer the [L2SemanticValue] representing the virtual continuation slot
	 * having the given one-based index.
	 *
	 * @param index
	 *   The one-based slot number.
	 * @return
	 *   The [L2SemanticValue] for that slot.
	 */
	private fun semanticSlot(index: Int): L2SemanticValue =
		semanticSlots[index - 1]

	/**
	 * Answer the register holding the latest assigned version of the specified
	 * continuation slot. The slots are the arguments, then the locals, then the
	 * stack entries. The slots are numbered starting at 1.
	 *
	 * @param slotIndex
	 *   The index into the continuation's slots.
	 * @return
	 *   An [L2ReadBoxedOperand] representing that continuation slot.
	 */
	private fun readSlot(slotIndex: Int): L2ReadBoxedOperand =
		readBoxed(semanticSlot(slotIndex))

	/**
	 * Create a new semantic value to overwrite any existing value in the
	 * specified continuation slot.  Answer a write of a synonym containing just
	 * that semantic value.
	 *
	 * The slots are the arguments, the local variables, the local constants,
	 * and finally the stack entries.  Slots are numbered starting at 1.
	 *
	 * @param slotIndex
	 *   The index into the continuation's slots.
	 * @param effectivePc
	 *   The Level One pc at which this write should be considered effective.
	 * @param restriction
	 *   The bounding [TypeRestriction] for the new register.
	 * @return
	 *   A register write representing that continuation slot.
	 */
	private fun writeSlot(
		slotIndex: Int,
		effectivePc: Int,
		restriction: TypeRestriction
	): L2WriteBoxedOperand
	{
		// Create a new semantic slot at the effectivePc, representing this
		// newly written value.
		val semanticValue = createSemanticSlot(slotIndex, effectivePc)
		semanticSlots[slotIndex - 1] = semanticValue
		return boxedWrite(semanticValue, restriction)
	}

	/**
	 * Make the specified slot take its value from the given [semanticValue].
	 *
	 * @param slotIndex
	 *   The slot index to replace.
	 * @param semanticValue
	 *   The [L2SemanticValue] that should be used when subsequently reading
	 *   from this slot.  It must already be available in the current
	 *   [L2ValueManifest].
	 */
	private fun forceSlot(
		slotIndex: Int,
		semanticValue: L2SemanticValue)
	{
		semanticSlots[slotIndex - 1] = semanticValue
	}

	/**
	 * Replace slot [slotIndex] with an [L2SemanticConstant], possibly
	 * generating a constant move into that semantic value.
	 *
	 * @param slotIndex
	 *   The one-based index into the virtual continuation's slots.
	 * @param constant
	 *   The [AvailObject] that will be found as a constant in the slot.
	 */
	private fun forceConstantSlot(slotIndex: Int, constant: AvailObject)
	{
		val semanticConstant = constant(constant)
		if (!currentManifest.hasSemanticValue(semanticConstant))
		{
			currentManifest.introduceSynonym(
				setOf(semanticConstant),
				semanticConstant.defaultRestriction)
		}
		forceSlot(slotIndex, semanticConstant)
	}

	/**
	 * Write [nil] to slot [slotIndex].
	 *
	 * @param slotIndex
	 *   The slot to overwrite with the constant [nil].
	 */
	private fun nilSlot(slotIndex: Int)
	{
		forceConstantSlot(slotIndex, nil)
	}

	/**
	 * Write instructions to extract the current function, and answer an
	 * [L2ReadBoxedOperand] for the register that will hold the function
	 * afterward.
	 */
	private val currentFunction: L2ReadBoxedOperand
		get() = exactFunctionOrNull?.let(::boxedConstant)
			?: readBoxed(topFrame.function())

	/**
	 * Answer a fresh write of the top frame's function, as captured on entry
	 * by [L2_ENTER_L2_CHUNK_FOR_CALL] and carried across restarts by each
	 * [L2_STRIP_MANIFEST].
	 *
	 * @return
	 *   The [L2WriteBoxedOperand] for the function.
	 */
	private fun functionWrite(): L2WriteBoxedOperand = boxedWrite(
		topFrame.function(), restrictionForType(code.functionType()))

	/**
	 * Write instructions to extract a numbered outer from the current function,
	 * and answer an [L2ReadBoxedOperand] for the register that will hold the
	 * outer value afterward.
	 *
	 * @param outerIndex
	 *   The index of the outer to get.
	 * @param outerType
	 *   The type that the outer is known to be.
	 * @return
	 *   The [L2ReadBoxedOperand] where the outer was written.
	 */
	private fun getOuterRegister(
		outerIndex: Int,
		outerType: A_Type): L2ReadBoxedOperand
	{
		val outerName =
			if (outerIndex <= outerNames.size) outerNames[outerIndex - 1]
			else null
		val semanticOuter = topFrame.outer(outerIndex, outerName)
		if (currentManifest.hasSemanticValue(semanticOuter))
		{
			return readBoxed(semanticOuter)
		}
		if (outerType.instanceCount.equalsInt(1)
			&& !outerType.isInstanceMeta)
		{
			// The exact outer is known statically.
			return boxedConstant(outerType.instance)
		}
		val functionRead = currentFunction
		var restriction = restrictionForType(outerType)
		if (functionRead.restriction.isImmutable)
		{
			// An immutable function has immutable captured outers.
			restriction = restriction.withFlag(IMMUTABLE_FLAG)
		}
		val outerWrite = boxedWrite(semanticOuter, restriction)
		+L2_MOVE_OUTER_VARIABLE(
			L2CommentOperand(outerName ?: ""),
			L2IntImmediateOperand(outerIndex),
			functionRead,
			outerWrite)
		return readBoxed(outerWrite)
	}

	/**
	 * Capture the latest value returned by the [L2_RETURN] instruction in
	 * this [Interpreter].
	 *
	 * @param name
	 *   An optional short name that describes the purpose of the temp created
	 *   to hold the latest return value.  It does not need to be unique.
	 * @param guaranteedType
	 *   The type the return value is guaranteed to conform to.
	 * @return
	 *   An [L2ReadBoxedOperand] that now holds the returned value.
	 */
	private fun getLatestReturnValue(
		name: String,
		guaranteedType: A_Type
	): L2ReadBoxedOperand
	{
		val writer = boxedWriteTemp(
			name,
			restrictionForType(guaranteedType))
		+L2_GET_LATEST_RETURN_VALUE(writer)
		return readBoxed(writer)
	}

	/**
	 * Generate instruction(s) to move the given [AvailObject] into a fresh
	 * writable slot [L2Register] with the given slot index.  The slot it
	 * occupies is tagged with the current pc.
	 *
	 * @param value
	 *   The value to move.
	 * @param slotIndex
	 *   The index of the slot in which to write it.
	 */
	private fun moveConstantToSlot(value: A_BasicObject, slotIndex: Int)
	{
		forceSlot(slotIndex, constant(value))
	}

	/**
	 * Generate code to capture live register data in an [A_RegisterDump] inside
	 * a dummy [A_Continuation], return a reifier that accumulates the outer
	 * lambdas to run in the reverse order of popping, and after the interpreter
	 * loop reaches the outermost JVM stack level, resume those dummy
	 * continuations, each of which should create a real continuation (with the
	 * correct caller) and push ito onto the call chain, then
	 * [L2_RETURN_FROM_REIFICATION_HANDLER].
	 *
	 * After reification, the interpreter's next activity depends on the flags
	 * set in the [StackReifier] (which was created via code generated prior to
	 * this clause).  If it was for interrupt processing, the continuation will
	 * be stored in the fiber while an interrupt is processed, then most likely
	 * resumed at a later time.
	 *
	 * If the reification was for handling reification within some called chain
	 * of functions, the chunk will be restarted in a way that it treats as
	 * being "returned into" (see [L2_ENTER_L2_CHUNK]), getting the returned
	 * value from [Interpreter.latestResult], and the rest of the registers'
	 * state from the [A_RegisterDump] in the continuation, which gets popped.
	 *
	 * If the reification was for getting into a state suitable for creating an
	 * L1 label, the top continuation's chunk is resumed immediately, whereupon
	 * the continuation will be popped and exploded back into registers, and the
	 * label will be created with the reified caller of the current method
	 * (which [Interpreter.getReifiedContinuation] now answers).
	 *
	 * @param expectedValueOrNull
	 *   A constant type to replace the top-of-stack in the reified
	 *   continuation.  If `null`, don't replace the top-of-stack.
	 * @param defaultEntryPoint
	 *   The [DefaultEntryPoint] to re-enter at.
	 */
	private fun reify(
		expectedValueOrNull: A_Type?,
		defaultEntryPoint: DefaultEntryPoint)
	{
		// Use the current block's zone for subsequent nodes that are inside
		// this reification handler.
		val zone = currentBlock().zone
		val onReturnIntoReified = createBasicBlock(
			"Return into reified continuation",
			isCold = true)

		// Create readSlots for constructing the continuation.  Also create
		// writeSemanticValues and writeRestrictions for restoring the state
		// from the continuation when it's resumed.
		val readSlotsBefore = (1 .. numSlots).map { i ->
			when
			{
				i == stackp && expectedValueOrNull !== null ->
					boxedConstant(expectedValueOrNull)
				else -> readBoxed(semanticSlot(i))
			}
		}
		// Now generate the reification instructions, ensuring that when
		// returning into the resulting continuation it will enter a block where
		// the slot registers are the new ones we just created.
		val writeOffset = intWriteTemp(
			"resumption offset", restrictionForType(i32))
		val writeRegisterDump = boxedWriteTemp(
			"register dump",
			restrictionForType(Types.OTHER_NONTYPE()))
		val fallThrough = createBasicBlock("Off-ramp", zone)
		+L2_SAVE_ALL_AND_PC_TO_INT(
			ifFallThrough = edgeTo(fallThrough),
			reference = edgeTo(onReturnIntoReified),
			referenceOffset = writeOffset,
			registerDump = writeRegisterDump,
			finalSavedBoxedRegisters = L2ReadBoxedVectorOperand(emptyList()))
		startBlock(fallThrough)
		// We're in a reification handler here, so the caller is guaranteed to
		// contain the reified caller.
		val writeReifiedCaller = boxedWrite(
			topFrame.reifiedCaller(),
			restrictionForType(Types.CONTINUATION()))
		+L2_GET_CURRENT_CONTINUATION(writeReifiedCaller)
		val newContinuationWrite = boxedWriteTemp(
			"new continuation",
			restrictionForType(Types.CONTINUATION()))
		val afterCreation = createBasicBlock("Return reified", zone)
		val create = when (defaultEntryPoint)
		{
			// L1 can never see this continuation, so it can be minimal.
			DefaultEntryPoint.TRANSIENT -> L2_CREATE_CONTINUATION(
				function = currentFunction,
				code = L2ConstantOperand(code),
				caller = readBoxed(writeReifiedCaller),
				levelOnePc = L2IntImmediateOperand(Int.MAX_VALUE),
				levelOneStackp = L2IntImmediateOperand(Int.MAX_VALUE),
				slotValues = L2ReadBoxedVectorOperand(emptyList()),
				destination = newContinuationWrite,
				labelAddress = L2ReadIntOperand(
					writeOffset.onlySemanticValue()),
				registerDump = readBoxed(writeRegisterDump),
				ifFallThrough = edgeTo(afterCreation),
				freeze = L2PcVectorOperand(emptyList()),
				comment = L2CommentOperand(
					"Create a dummy reification continuation."))
			// Make an L1-complete continuation, since an invalidation can cause
			// it to resume in the L2Chunk#unoptimizedChunk, which can only see
			// L1 content.  Its emission adds a freeze subgraph if any variable
			// creation is still postponed.
			else -> L2_CREATE_CONTINUATION(
				function = currentFunction,
				code = L2ConstantOperand(code),
				caller = readBoxed(writeReifiedCaller),
				levelOnePc = L2IntImmediateOperand(pc),
				levelOneStackp = L2IntImmediateOperand(stackp),
				slotValues = L2ReadBoxedVectorOperand(readSlotsBefore.toList()),
				destination = newContinuationWrite,
				labelAddress = L2ReadIntOperand(
					writeOffset.onlySemanticValue()),
				registerDump = readBoxed(writeRegisterDump),
				ifFallThrough = edgeTo(afterCreation),
				freeze = L2PcVectorOperand(emptyList()),
				comment = L2CommentOperand(
					"Create a reification continuation."))
		}
		create.run { emitTransformedInstruction() }
		startBlock(afterCreation)
		+L2_RETURN_FROM_REIFICATION_HANDLER(readBoxed(newContinuationWrite))

		// Here it's returning into the reified continuation.
		startBlock(onReturnIntoReified)
		+L2_ENTER_L2_CHUNK(
			L2IntImmediateOperand(defaultEntryPoint.offset()),
			L2CommentOperand(
				"If invalid, reenter «default» at ${defaultEntryPoint.name}."))
		if (expectedValueOrNull !== null && expectedValueOrNull.isVacuousType)
		{
			addUnreachableCode()
		}
	}

	/**
	 * Generate the naive translation of a send of the given bundle: a slow
	 * lookup of the method definition to invoke, then a single invocation of
	 * the function it finds (see [generateInvocation]).  A failed lookup falls
	 * back to Level One, which redoes the call and reports the failure.  If a
	 * superUnionType other than [bottom] is supplied, the lookup is
	 * super-directed.
	 *
	 * The lookup writes the call site's [L2SemanticLookup], which the
	 * invocation reads.  An ordinary lookup is an [L2_LOOKUP_BY_VALUES], which
	 * the regeneration of the graph expands into dispatch logic where that is
	 * useful.  A super lookup is an [L2_LOOKUP_BY_TYPES], which stays a slow
	 * lookup.
	 *
	 * @param bundle
	 *   The [message bundle][MessageBundleDescriptor] to invoke.
	 * @param expectedType
	 *   The expected return [type][TypeDescriptor].
	 * @param superUnionType
	 *   A tuple type to combine through a type union with the pushed arguments'
	 *   dynamic types, to use during method lookup.  This is [bottom] for
	 *   non-super calls.
	 */
	private fun generateCall(
		bundle: A_Bundle,
		expectedType: A_Type,
		superUnionType: A_Type)
	{
		val method: A_Method = bundle.bundleMethod
		addContingentValue(method)
		val nArgs = method.numArgs
		val semanticArguments =
			(stackp + nArgs - 1 downTo stackp).map(::semanticSlot)
		// Clear and pop the arguments, but push a slot for the expectedType.
		// The reification code explicitly puts the expected type in that slot.
		(stackp until stackp + nArgs).forEach(::nilSlot)
		stackp += nArgs - 1
		val argumentReads = semanticArguments.map(::readBoxed)
		val argumentRestrictions = argumentReads.map { it.restriction }
		// The definitions the lookup could find, by the types it looks up.
		val lookupRestrictions = argumentRestrictions.mapIndexed { i, it ->
			restrictionForType(superUnionType.typeAtIndex(i + 1)).union(it)
		}
		val possibleFunctions = method
			.definitionsAtOrBelow(lookupRestrictions)
			.filter { it.isMethodDefinition() }
			.map { it.bodyBlock() }
		val quotedName = bundle.message.atomName.asNativeString()
		val lookupFailed = createBasicBlock(
			"lookup failed for $quotedName",
			ZoneType.DEAD_END.createZone("lookup failed"),
			isCold = true)
		if (possibleFunctions.isEmpty())
		{
			// No method definition can be found, so the lookup always fails.
			jumpTo(lookupFailed)
			startBlock(lookupFailed)
			fallbackToL1AndRedoCall(argumentReads)
			return
		}
		val lookupSucceeded =
			createBasicBlock("lookup succeeded for $quotedName")
		val functionWrite = boxedWrite(
			topFrame.lookup(pc),
			restrictionForType(
				enumerationWith(setFromCollection(possibleFunctions))))
		if (superUnionType.isBottom)
		{
			// A lookup whose dispatch would be too large to expand does not
			// count its lookups toward reoptimization, since reoptimizing would
			// produce the same code.
			val solutions = L2_LOOKUP_BY_VALUES.reachableSolutions(
				method, argumentRestrictions)
			+L2_LOOKUP_BY_VALUES(
				L2ConstantOperand(bundle),
				L2ReadBoxedVectorOperand(argumentReads),
				L2ArbitraryConstantOperand(
					solutions.size <= maxPolymorphismToInlineDispatch),
				L2ArbitraryConstantOperand(emptyArray()),
				L2ArbitraryConstantOperand(false),
				functionWrite,
				edgeTo(lookupSucceeded),
				edgeTo(lookupFailed))
		}
		else
		{
			generateSuperLookup(
				bundle,
				argumentReads,
				superUnionType,
				functionWrite,
				lookupSucceeded,
				lookupFailed)
		}
		startBlock(lookupFailed)
		fallbackToL1AndRedoCall(argumentReads)

		startBlock(lookupSucceeded)
		val argumentTypes = argumentRestrictions.map(TypeRestriction::type)
		val unionOfResults = possibleFunctions.fold(bottom) { union, function ->
			union.typeUnion(
				L2_INVOKE.guaranteedResultType(function, argumentTypes))
		}
		generateInvocation(
			readBoxed(functionWrite),
			argumentReads,
			expectedType,
			unionOfResults)
	}

	/**
	 * Generate a super-directed lookup.  Extract a tuple type from the runtime
	 * types of the arguments, take its type union with the superUnionType,
	 * and look up the method definition by that tuple type.
	 *
	 * @param bundle
	 *   The [A_Bundle] being invoked.
	 * @param argumentReads
	 *   The reads of the arguments.
	 * @param superUnionType
	 *   The tuple type to combine with the arguments' types.
	 * @param functionWrite
	 *   Where to write the function that is found.
	 * @param lookupSucceeded
	 *   Where to continue if a function is found.
	 * @param lookupFailed
	 *   Where to continue if the lookup fails.
	 */
	private fun generateSuperLookup(
		bundle: A_Bundle,
		argumentReads: List<L2ReadBoxedOperand>,
		superUnionType: A_Type,
		functionWrite: L2WriteBoxedOperand,
		lookupSucceeded: L2BasicBlock,
		lookupFailed: L2BasicBlock)
	{
		val argTypeReads = argumentReads.mapIndexed { zeroIndex, argRead ->
			val argStaticType = argRead.type
			val superUnionElementType =
				superUnionType.typeAtIndex(zeroIndex + 1)
			if (argStaticType.isSubtypeOf(superUnionElementType))
			{
				// The lookup is entirely determined by the super-union.
				return@mapIndexed boxedConstant(superUnionElementType)
			}
			val typeBound = argStaticType.typeUnion(superUnionElementType)
			val argTypeWrite = boxedWriteTemp(
				"lookup arg type",
				restrictionForType(instanceMeta(typeBound)))
			if (superUnionElementType.isBottom)
			{
				// Only this argument's actual type matters.
				+L2_GET_TYPE(argRead, argTypeWrite)
			}
			else
			{
				// The lookup is constrained by the actual argument's type
				// *and* the super-union.  This is possible because this is a
				// top-level argument, but it's the leaf arguments that
				// individually specify supercasts.
				val originalArgTypeWrite = boxedWriteTemp(
					"original arg type",
					restrictionForType(instanceMeta(typeBound)))
				+L2_GET_TYPE(argRead, originalArgTypeWrite)
				+L2_TYPE_UNION(
					readBoxed(originalArgTypeWrite),
					boxedConstant(superUnionElementType),
					argTypeWrite)
			}
			readBoxed(argTypeWrite)
		}
		+L2_LOOKUP_BY_TYPES(
			L2ConstantOperand(bundle),
			L2ReadBoxedVectorOperand(argTypeReads),
			functionWrite,
			edgeTo(lookupSucceeded),
			edgeTo(lookupFailed))
	}

	/**
	 * Generate a single [L2_INVOKE] of the looked-up function, whose result
	 * becomes the new top of stack.
	 *
	 * A result that returns normally goes to the return-type check, which is
	 * generated unless every function that may be invoked guarantees a result
	 * of the expected type.  If the stack is reified during the call, this
	 * frame is reified too, and when its continuation is resumed, the value
	 * returned into it rejoins the normal return just before that check.
	 * Either way the result is in one semantic slot, the top of stack after
	 * the call.
	 *
	 * The regeneration of the graph splits this invoke per function, where
	 * the lookup's dispatch logic determines it, and the split copies whose
	 * results statically pass the check then skip it.
	 *
	 * @param functionRead
	 *   The read of the function to invoke.
	 * @param argumentReads
	 *   The reads of the arguments.
	 * @param expectedType
	 *   The type that the call site expects the call to answer.
	 * @param unionOfResults
	 *   The type union of the results guaranteed by the functions that may be
	 *   invoked (see [L2_INVOKE.guaranteedResultType]).
	 */
	private fun generateInvocation(
		functionRead: L2ReadBoxedOperand,
		argumentReads: List<L2ReadBoxedOperand>,
		expectedType: A_Type,
		unionOfResults: A_Type)
	{
		val skipCheck = unionOfResults.isSubtypeOf(expectedType)
		val canReturn = !unionOfResults.isVacuousType
		val result = createSemanticSlot(stackp, pc)
		val resultRestriction = restrictionForType(
			if (unionOfResults.isBottom) Types.ANY() // unreachable
			else unionOfResults)
		// A result that must be checked needs the function that returned it,
		// to blame if the check fails.
		val returningFunction = newTemp("returning function")
		val functionRestriction = restrictionForType(mostGeneralFunctionType)
		val afterCall = createBasicBlock("after call")
		val unreachable = L2BasicBlock("unreachable", isCold = true)
		val reificationTarget = createBasicBlock(
			"invoke reification target",
			PROPAGATE_REIFICATION_FOR_INVOKE.createZone(
				"Continue reification of call"),
			isCold = true)
		+L2_INVOKE(
			functionRead,
			L2ReadBoxedVectorOperand(argumentReads),
			L2ArbitraryConstantOperand(true),
			boxedWrite(result, resultRestriction),
			L2WriteBoxedVectorOperand(
				when
				{
					skipCheck -> emptyList()
					else -> listOf(
						boxedWrite(returningFunction, functionRestriction))
				}),
			edgeTo(if (canReturn) afterCall else unreachable),
			edgeTo(reificationTarget))
		startBlock(unreachable)
		+L2_UNREACHABLE_CODE()

		startBlock(reificationTarget)
		+L2_ENTER_L2_CHUNK(
			L2IntImmediateOperand(DefaultEntryPoint.TRANSIENT.offset),
			L2CommentOperand("Transient - cannot be invalid."))
		reify(expectedType, DefaultEntryPoint.REENTRY_FROM_REIFIED_CALL)
		if (currentlyReachable())
		{
			if (canReturn)
			{
				// Capture the value being returned into the on-ramp.
				+L2_GET_LATEST_RETURN_VALUE(
					boxedWrite(result, resultRestriction))
				if (!skipCheck)
				{
					+L2_GET_RETURNING_FUNCTION(
						boxedWrite(returningFunction, functionRestriction))
				}
				jumpTo(afterCall)
			}
			else
			{
				addUnreachableCode()
			}
		}

		forceSlot(stackp, result)
		startBlock(afterCall)
		if (!skipCheck && currentlyReachable())
		{
			generateReturnTypeCheck(expectedType, returningFunction)
		}
	}

	/**
	 * Generate code to check the call's result in the top-of-stack slot
	 * against the given expectedType (an [A_Type] that has been strengthened
	 * by semantic restrictions).
	 *
	 * If the check fails, invoke the out-of-line ⊥-valued helper method
	 * [Interpreter.reportWrongReturnType], passing enough information for it
	 * to be able to construct a reified continuation if required.
	 *
	 * If the check passes, the slot's value is strengthened to the
	 * expectedType.
	 *
	 * It's incorrect to call this if the slot's type is already strong enough
	 * to satisfy the expectedType.
	 *
	 * @param expectedType
	 *   The [A_Type] to check the value against.
	 * @param returningFunction
	 *   The [L2SemanticValue] of the function that produced the value, for
	 *   reporting a failed check.
	 */
	private fun generateReturnTypeCheck(
		expectedType: A_Type,
		returningFunction: L2SemanticValue)
	{
		val semanticValue = semanticSlot(stackp)
		val uncheckedValueRead = readBoxed(semanticValue)
		// Check the return value against the expectedType.
		val passedCheck = createBasicBlock("passed return check")
		val failedCheck = createBasicBlock(
			"failed return check",
			ZoneType.DEAD_END.createZone("failed check"),
			isCold = true)
		if (!uncheckedValueRead.restriction.intersectsType(expectedType))
		{
			// It's impossible to return a valid value here, since the value's
			// type bound and the expected type don't intersect.  Always invoke
			// the bad type handler.
			jumpTo(failedCheck)
		}
		else
		{
			assert(!uncheckedValueRead.type.isSubtypeOf(expectedType))
				{ "Attempting to create unnecessary type check" }
			jumpIfKindOfConstant(
				uncheckedValueRead, expectedType, passedCheck, failedCheck)
		}

		// The type check failed, so report it.
		startBlock(failedCheck)
		if (currentlyReachable())
		{
			// Save the semantic slots, since flushing locals writes to them,
			// and we don't want the success path to be affected – because we're
			// emitting a dead end.
			val oldSlots = semanticSlots.clone()
			+L2_INVOKE_INVALID_MESSAGE_RESULT_FUNCTION(
				currentFunction,
				readBoxed(returningFunction),
				uncheckedValueRead,
				L2ConstantOperand(expectedType),
				L2IntImmediateOperand(pc),
				L2IntImmediateOperand(stackp),
				L2ReadBoxedVectorOperand(
					(1..numSlots).map {
						when (it)
						{
							// Make it look like the expectedType has been
							// pushed.
							stackp -> boxedConstant(expectedType)
							else -> readSlot(it)
						}
					}),
				L2PcVectorOperand(emptyList()))
			// Restore the semantic slots so the success path is unaffected.
			System.arraycopy(oldSlots, 0, semanticSlots, 0, oldSlots.size)
		}
		assert(!currentlyReachable())

		// Generate the much more likely passed-check flow.
		startBlock(passedCheck)
		if (currentlyReachable())
		{
			currentManifest.intersectType(semanticValue, expectedType)
		}
	}

	/**
	 * Generate code to report a lookup failure.
	 *
	 * We could handle the failed lookup inline by accessing the
	 * [AvailRuntime.invalidMessageSendFunction] and then invoking it, catching
	 * reification, etc., but this is very, very cold code.  Fall out to L1 and
	 * let it attempt the call again, since nothing has been modified at this
	 * point.
	 *
	 * @param argumentReads
	 *   The source [L2ReadBoxedVectorOperand]s supplying arguments.
	 */
	private fun fallbackToL1AndRedoCall(
		argumentReads: List<L2ReadBoxedOperand>)
	{
		if (!currentlyReachable()) return
		// Recreate the content of the stack with the arguments still present.
		val originalStackp = stackp - argumentReads.size + 1
		assert(originalStackp == stackpOfCurrentInstruction)

		// Watch out for the List zero-based indexing here.
		val restoredSemanticSlots =
			(1..numSlots).mapTo(mutableListOf(), ::semanticSlot)

		restoredSemanticSlots
			.subList(originalStackp - 1, stackp)
			.let { argsArea ->
				argumentReads
					.map(L2ReadBoxedOperand::semanticValue)
					.forEachIndexed(argsArea::set)
			}
		if (argumentReads.isEmpty())
		{
			// There were no arguments, but we still pushed the expected type
			// for the call, into the slot at stackp.  There couldn't have been
			// anything in that slot, so nil it.  Adjust for zero-based index.
			restoredSemanticSlots[stackp - 1] =
				boxedConstant(nil).semanticValue()
		}
		+L2_FALL_BACK_TO_L1(
			currentFunction,
			L2IntImmediateOperand(pcOfCurrentInstruction),
			L2IntImmediateOperand(originalStackp),
			L2ReadBoxedVectorOperand(restoredSemanticSlots.map(::readBoxed)))
	}

	/**
	 * Emit code to check for an interrupt and service it if necessary,
	 * including generation of the subsequently continued on-ramp.  The
	 * generated code should only be reachable at positions that are effectively
	 * between L1 nybblecodes, since during such an interrupt any [L2Chunk]s can
	 * be invalidated.  Not *all* positions between nybblecodes need to check
	 * for interrupts, but there shouldn't be an arbitrarily large amount of
	 * time that passes between when an interrupt is indicated and when it is
	 * serviced.
	 */
	private fun emitInterruptOffRamp()
	{
		// Skip the interrupt check if this is a special primitive that can't
		// cause recursion or reification.
		when (code.codePrimitive())
		{
			null -> { }
			P_PushConstant,
			P_PushArgument1,
			P_PushArgument2,
			P_PushArgument3,
			P_PushLastOuter -> return
		}
		val onReification = createBasicBlock(
			"On reification for interrupt",
			ZoneType.BEGIN_REIFICATION_FOR_INTERRUPT.createZone(
				"Start reification and run interrupt"),
			isCold = true)
		val merge = createBasicBlock("merge after possible interrupt")

		+L2_REIFY_IF_INTERRUPT(
			ifInterrupt = edgeTo(onReification),
			ifNotInterrupt = edgeTo(merge))

		// Process the reification, which will also service the interrupt.
		startBlock(onReification)
		+L2_ENTER_L2_CHUNK(
			L2IntImmediateOperand(DefaultEntryPoint.TRANSIENT.offset),
			L2CommentOperand(
				"Transient, for interrupt - cannot be invalid."))

		// When the lambda below runs, it's generating code at the point where
		// continuationReg will have the new continuation.
		reify(null, DefaultEntryPoint.RESUME)
		jumpTo(merge)
		// Merge the flow (reified and continued, versus not reified).
		startBlock(merge)
		// And now... either we're back or we never left.
	}

	/**
	 * Emit the specified variable-reading instruction, and an off-ramp to deal
	 * with the case that the variable is unassigned.  Leave the value in the
	 * top stack slot if the event that the read was successful, and continue
	 * code generation on the success path.
	 *
	 * @param clearMode
	 *   The [GetClearMode] that controls under what circumstance the variable
	 *   should be cleared and/or the extracted value should be made immutable.
	 * @param variable
	 *   The location of the [variable][A_Variable].
	 * @param type
	 *   The type of value that is to be read.
	 * @param destination
	 *   The optional [L2SemanticValue] into which to write the result.
	 *   If omitted or null, write to the top of stack at the current pc, and
	 *   update the current semantic slot at that stack pointer.
	 */
	fun emitGetVariableOffRamp(
		clearMode: GetClearMode,
		variable: L2ReadBoxedOperand,
		type: A_Type,
		destination: L2SemanticValue? = null)
	{
		val value = destination ?: createSemanticSlot(stackp, pc)
		val write = boxedWrite(value, restrictionForType(type))

		val success = createBasicBlock("successfully read variable")
		val rw = when (clearMode)
		{
			GetClearMode.NeverClear -> "read"
			GetClearMode.AlwaysClear -> "read and clear"
			GetClearMode.ClearIfMutable -> "read and optionally clear"
		}
		val failure = createBasicBlock(
			"failed to $rw variable",
			ZoneType.DEAD_END.createZone("failed $rw"),
			isCold = true)

		// Emit the specified get-variable instruction variant.
		+clearMode.createInstruction(
			variable, write, edgeTo(success), edgeTo(failure))

		startBlock(failure)
		+L2_FALL_BACK_TO_L1(
			currentFunction,
			L2IntImmediateOperand(pcOfCurrentInstruction),
			L2IntImmediateOperand(stackpOfCurrentInstruction),
			L2ReadBoxedVectorOperand(semanticSlots.map(::readBoxed)))
		assert(!currentlyReachable())

		// Continue generation along the success path.
		startBlock(success)
		destination ?: forceSlot(stackp, value)
	}

	/**
	 * Emit a local-variable-reading instruction, and an off-ramp to deal with
	 * the case that the variable is unassigned.  Leave the value in the top
	 * stack slot if the event that the read was successful, and continue code
	 * generation on the success path.  Also update the semantic slot holding
	 * that variable, to ensure causally correct access.  One of the
	 * [aliasedLocals] is read with a general get-variable instruction instead,
	 * since other code may access the same variable.
	 *
	 * @param localSlotIndex
	 *   The slot index of the local to read.
	 * @param clear
	 *   Whether the variale should also be cleared.
	 */
	fun emitGetLocalVariableAndOffRamp(
		localSlotIndex: Int,
		clear: Boolean)
	{
		val extractedValue = createSemanticSlot(stackp, pc)
		val variable = semanticSlot(localSlotIndex)
		val variableRestriction = currentManifest.restrictionFor(variable)
		val isElidable = isElidableLocal(localSlotIndex)

		val success = createBasicBlock("successfully read variable")
		val failure = createBasicBlock(
			"failed to read variable",
			ZoneType.DEAD_END.createZone("failed read"),
			isCold = true)

		// Emit the specified get-variable instruction variant.
		when {
			!isElidable && clear -> {
				+L2_GET_VARIABLE_CLEARING_IF_MUTABLE(
					variable = readBoxed(variable),
					extractedValue = boxedWrite(
						extractedValue,
						restrictionForType(variableRestriction.type.readType)),
					ifReadSucceeded = edgeTo(success),
					ifReadFailed = edgeTo(failure))
			}
			!isElidable -> {
				+L2_GET_VARIABLE(
					variable = readBoxed(variable),
					extractedValue = boxedWrite(
						extractedValue,
						restrictionForType(variableRestriction.type.readType)),
					ifReadSucceeded = edgeTo(success),
					ifReadFailed = edgeTo(failure))
			}
			// Emit an elided local's read through its transformation, which
			// becomes a move if the local's creation or last write is still
			// postponed.
			else -> {
				val variableOut = createSemanticSlot(localSlotIndex, pc)
				forceSlot(localSlotIndex, variableOut)
				val get = L2_GET_ELIDABLE_LOCAL_VARIABLE(
					clearMode = L2ArbitraryConstantOperand(
						if (clear) ClearIfMutable else NeverClear),
					frame = L2ArbitraryConstantOperand(topFrame),
					variable = readBoxed(variable),
					variableOut = boxedWrite(variableOut, variableRestriction),
					extractedValue = boxedWrite(
						extractedValue,
						restrictionForType(variableRestriction.type.readType)),
					ifReadSucceeded = edgeTo(success),
					ifReadFailed = edgeTo(failure))
				get.run { emitTransformedInstruction() }
			}
		}
		startBlock(failure)
		if (currentlyReachable())
		{
			+L2_FALL_BACK_TO_L1(
				currentFunction,
				L2IntImmediateOperand(pcOfCurrentInstruction),
				L2IntImmediateOperand(stackpOfCurrentInstruction),
				L2ReadBoxedVectorOperand(semanticSlots.map(::readBoxed)))
		}
		assert(!currentlyReachable())

		// Continue generation along the success path.
		startBlock(success)
		forceSlot(stackp, extractedValue)
	}

	/**
	 * Emit the specified variable-writing instruction, and an off-ramp to deal
	 * with the case that the variable has
	 * [write-reactors][VariableAccessReactor] but variable write
	 * [tracing][Interpreter.traceVariableWrites] is disabled.
	 *
	 * @param variable
	 *   The location of the [variable][A_Variable].
	 * @param newValue
	 *   The location of the new value.
	 */
	private fun emitSetVariableOffRamp(
		variable: L2ReadBoxedOperand,
		newValue: L2ReadBoxedOperand)
	{
		val success = createBasicBlock("set local success")
		val failure = createBasicBlock(
			"set local failure/observe",
			isCold = true)
		val onReificationDuringFailure = createBasicBlock(
			"reify during set local failure",
			ZoneType.PROPAGATE_REIFICATION_FOR_INVOKE.createZone(
				"Continue reification for set-variable failure handler"),
			isCold = true)
		// Emit the set-variable instruction.
		+L2_SET_VARIABLE_NO_CHECK(
			variable,
			newValue,
			edgeTo(success),
			edgeTo(failure))

		// Emit the failure path.
		startBlock(failure)
		val observeFunction = boxedWriteTemp(
			"observeFun",
			restrictionForType(HookType.IMPLICIT_OBSERVE.functionType))
		+L2_GET_IMPLICIT_OBSERVE_FUNCTION(observeFunction)
		val variableAndValueTupleReg = boxedWriteTemp(
			"var/val pair",
			restrictionForType(
				tupleTypeForTypes(variable.type, newValue.type)))
		+L2_CREATE_TUPLE(
			L2ReadBoxedVectorOperand(listOf(variable, newValue)),
			variableAndValueTupleReg)
		// Note: the handler block's value is discarded; also, since it's not a
		// method definition, it can't have a semantic restriction.
		+L2_INVOKE(
			readBoxed(observeFunction),
			L2ReadBoxedVectorOperand(
				listOf(
					boxedConstant(assignmentFunction()),
					readBoxed(variableAndValueTupleReg))),
			L2ArbitraryConstantOperand(true),
			// Unreachable:
			boxedWriteTemp(
				"unreachable value", anyRestriction),
			L2WriteBoxedVectorOperand(emptyList()),
			edgeTo(success),
			edgeTo(onReificationDuringFailure))
		startBlock(onReificationDuringFailure)
		+L2_ENTER_L2_CHUNK(
			L2IntImmediateOperand(DefaultEntryPoint.TRANSIENT.offset),
			L2CommentOperand(
				"Transient - cannot be invalid."))
		reify(Types.TOP(), DefaultEntryPoint.REENTRY_FROM_REIFIED_CALL)
		jumpTo(success)
		// End with the success block.  Note that the failure path can lead here
		// if the implicit-observe function returns.
		startBlock(success)
	}

	override fun toString(): String =
		"${javaClass.simpleName} ($generator.debugName)"

	/**
	 * For each level one instruction, write a suitable transliteration into
	 * level two instructions.
	 */
	private fun translateL1Instructions()
	{
		// The [L2BasicBlock] which is the entry point for a function that has
		// just been invoked.
		val startBlock = createBasicBlock("START for ${topFrame.codeName}")
		startBlock.isIrremovable = true
		specialBlocks[START] = startBlock
		startBlock(startBlock)
		val primitive = code.codePrimitive()
		if (primitive !== null)
		{
			// Try the primitive, automatically returning if successful.
			+L2_TRY_PRIMITIVE(L2ArbitraryConstantOperand(primitive))
			if (primitive.hasFlag(Flag.CannotFail))
			{
				// Infallible primitives don't need any other L2 code.
				return
			}
		}
		val afterPrimitive = createLoopHeadBlock("After optional primitive")
		afterPrimitive.isIrremovable = true
		specialBlocks[AFTER_OPTIONAL_PRIMITIVE] = afterPrimitive
		jumpTo(afterPrimitive)
		startBlock(afterPrimitive)
		// While it's true that invalidation may only take place when no Avail
		// code is running (even when evicting old chunks), and it's also the
		// case that invalidation causes the chunk to be disconnected from its
		// compiled code, this entry point can still be reached in a chunk that
		// has since become invalid.  Ensure it can fall back gracefully to L1
		// (the default chunk) by reentering it at the beginning.
		// Capture the arguments, but don't consume them, in case the
		// decrement-and-reoptimize has to create and run a different chunk.
		val tupleType = code.functionType().argsTupleType
		// Capture the function as well, as the top frame's function.  Dead
		// code elimination removes the write if nothing reads it.
		+L2_ENTER_L2_CHUNK_FOR_CALL(
			L2CommentOperand(
				"If invalid, reenter «default» at the beginning."),
			L2WriteBoxedVectorOperand(
				(1..numArgs).map { i ->
					boxedWrite(
						semanticSlot(i),
						restrictionForType(tupleType.typeAtIndex(i)))
				}),
			L2WriteBoxedVectorOperand(listOf(functionWrite())))
		// Insulate the jump to the loop head, so that the original registers
		// won't be used.  Note that the same semantic values are being written,
		// but strip-manifest clears the whole manifest before adding them, so
		// they won't interfere with the ones populated above.  The function
		// passes through as well, since it doesn't change across restarts.
		+L2_STRIP_MANIFEST(
			L2ReadBoxedVectorOperand(
				(1..numArgs).map(::readSlot) + readBoxed(topFrame.function())),
			L2WriteBoxedVectorOperand(
				(1..numArgs).map { i ->
					boxedWrite(
						semanticSlot(i),
						restrictionForType(tupleType.typeAtIndex(i)))
				} + functionWrite()))

		// Do any reoptimization before capturing arguments.
		val optimization = optimizationLevel
		val newCountdown = optimization.countdown
		code.countdownToReoptimize(newCountdown)
		// Optimize it again if it's called frequently enough.
		+L2_DECREMENT_COUNTER_AND_REOPTIMIZE_ON_ZERO(
			L2IntImmediateOperand(optimization.ordinal),
			L2IntImmediateOperand(0))
		// If it was reoptimized, it would have jumped to the
		// afterOptionalInitialPrimitiveBlock in the new chunk.

		// Here's where a local P_RestartContinuationWithArguments is optimized
		// to jump to. It's expected to place the replacement arguments into
		// semantic slots n@1.
		val loopHead = createLoopHeadBlock(
			"Loop head for " + code.methodName.asNativeString())
		specialBlocks[RESTART_LOOP_HEAD] = loopHead
		jumpTo(loopHead)
		startBlock(loopHead)

		// Create the local variables.  The creation of an elidable local is
		// postponed, so it migrates through the graph during optimization,
		// allowing it to be elided entirely.  If a continuation is created
		// while its creation is still postponed, as when the interrupt check
		// below reifies, its frame slot holds nil, and the continuation's
		// freeze subgraph creates the variable if the continuation becomes
		// immutable or shared.
		for (localIndex in 1..numLocals)
		{
			val localType = code.localTypeAt(localIndex)
			+L2_CREATE_VARIABLE(
				localIndex = L2IntImmediateOperand(localIndex),
				outerType = L2ConstantOperand(localType),
				variable = writeSlot(
					numArgs + localIndex,
					pc,
					restrictionForType(localType)),
				initialValueOrNil = boxedConstant(nil),
				isElidable = L2ArbitraryConstantOperand(
					isElidableLocal(numArgs + localIndex)))
		}
		var startOfConstantsToClear = numArgs + numLocals + 1
		primitive?.let {
			// Capture the primitive failure value in the first local constant.
			assert(!primitive.hasFlag(Flag.CannotFail))
			val failureType = primitive.failureVariableType
			move(
				getLatestReturnValue(
					"failure code", failureType).semanticValue(),
				writeSlot(
					startOfConstantsToClear++,
					pc,
					restrictionForType(failureType)
				).semanticValues())
		}

		// Clear the rest of the stack slots.
		(startOfConstantsToClear .. numSlots).forEach(::nilSlot)

		// Check for interrupts.  If an interrupt is discovered, then reify and
		// process the interrupt.  If the reified continuation becomes immutable
		// or shared, all missing locals will be created and it will resume in
		// L1, not here.  If it was still mutable, however, all registers will
		// be restored and it will continue this chunk.
		emitInterruptOffRamp()

		val nybblecodeMap = mutableMapOf<Int, String>()
		L1Disassembler(code).printInstructions(
			IdentityHashMap<A_BasicObject, Unit>(10), 0
		) { pc, line, string -> nybblecodeMap[pc] = "$pc. [:$line] $string" }

		// Transliterate each level one nybblecode into L2Instructions.
		while (!instructionDecoder.atEnd() && currentlyReachable())
		{
			pcOfCurrentInstruction = instructionDecoder.pc
			stackpOfCurrentInstruction = stackp
			val operation = instructionDecoder.getOperation()
			+L2_NOP(nybblecodeMap[pcOfCurrentInstruction]!!)
			operation.dispatch(this)
		}

		// Generate the implicit return after the instruction sequence.
		if (currentlyReachable())
		{
			val readResult = readSlot(stackp)
			+L2_RETURN(readResult)
			assert(stackp == numSlots) {
				"Incorrect final stack depth: $stackp != $numSlots"
			}
			stackp = Int.MIN_VALUE
		}
	}

	/**
	 * Translate the supplied [A_RawFunction] into a sequence of
	 * [L2Instruction]s.  The optimization level specifies how hard to try to
	 * optimize this method.  It is roughly equivalent to the level of inlining
	 * to attempt, or the ratio of code expansion that is permitted. An
	 * optimization level of zero is the bare minimum, which produces a naïve
	 * translation to [Level&#32;Two&#32;code][L2Chunk].  The translation may
	 * include code to decrement a counter and reoptimize with greater effort
	 * when the counter reaches zero.
	 *
	 * Install Answer the created [L2Chunk].
	 *
	 * @return
	 *   The created [L2Chunk].
	 */
	private fun translate(): L2Chunk
	{
		val beforeL1Naive = AvailRuntimeSupport.captureNanos()
		translateL1Instructions()
		translateL1Stat.record(
			AvailRuntimeSupport.captureNanos() - beforeL1Naive,
			interpreter.interpreterIndex)
		val optimizer = L2Optimizer(generator, code)
		optimizer.optimize(interpreter)
		val beforeChunkGeneration = AvailRuntimeSupport.captureNanos()
		val chunk = createChunk(code, optimizer.inlinableGraph)
		optimizer.postOptimizationCleanup()  // Remove to debug.

		L2Generator.finalGenerationStat.record(
			AvailRuntimeSupport.captureNanos() - beforeChunkGeneration,
			interpreter.interpreterIndex)
		return chunk
	}

	override fun L1_doCall()
	{
		val bundle = code.literalAt(instructionDecoder.getOperand())
		val expectedType = code.literalAt(instructionDecoder.getOperand())
		generateCall(bundle, expectedType, bottom)
	}

	override fun L1_doPushLiteral()
	{
		val constant = code.literalAt(instructionDecoder.getOperand())
		stackp--
		moveConstantToSlot(constant, stackp)
	}

	override fun L1_doPushLastLocal()
	{
		val slotIndex = instructionDecoder.getOperand()
		stackp--
		forceSlot(stackp, readSlot(slotIndex).semanticValue())
		// Even if this is a local variable, we don't have to worry about slot
		// versioning to maintain causality, because no L1 code after here will
		// access that slot.
		nilSlot(slotIndex)
	}

	override fun L1_doPushLocal()
	{
		val slotIndex = instructionDecoder.getOperand()
		stackp--
		forceSlot(stackp, readSlot(slotIndex).semanticValue())
		if (slotIndex in numArgs + 1 .. numArgs + numLocals)
		{
			// We're pushing a local variable.  Update the slot versioning to
			// ensure the variable continues to be accessed causally.  Any L1
			// instructions after this point will use the new semantic value.
			val newSlot = createSemanticSlot(slotIndex, pc)
			move(semanticSlot(slotIndex), listOf(newSlot))
			forceSlot(slotIndex, newSlot)
		}
	}

	override fun L1_doPushLastOuter()
	{
		val outerIndex = instructionDecoder.getOperand()
		val outerType = code.outerTypeAt(outerIndex)
		stackp--
		// For now, simplify the logic related to L1's nilling of mutable outers
		// upon their final use.  Just make it immutable instead.
		forceSlot(
			stackp,
			getOuterRegister(outerIndex, outerType).semanticValue())
	}

	override fun L1_doClose()
	{
		val count = instructionDecoder.getOperand()
		val codeLiteral: A_RawFunction = code.literalAt(
			instructionDecoder.getOperand())
		val outers = (stackp + count - 1 downTo stackp).map(::readSlot)
		// Pop the outers, but reserve room for the pushed function.
		stackp += count - 1
		// The closure is also named by its closing, so that its raw function
		// and outers are known wherever it is.
		val arguments = listOf(boxedConstant(codeLiteral)) + outers
		val closing = P_CloseFunction.semanticInvocation(
			arguments.map(L2ReadBoxedOperand::semanticValue))
		val slotWrite = writeSlot(
			stackp, pc, restrictionForType(codeLiteral.functionType()))
		+L2_RUN_INFALLIBLE_PRIMITIVE(
			P_CloseFunction,
			L2ReadBoxedVectorOperand(arguments),
			boxedWrite(
				slotWrite.semanticValues() + closing,
				slotWrite.restriction()))

		// Now that the function has been constructed, clear the slots that
		// were used for outer values -- except the destination slot, which
		// is being overwritten with the resulting function anyhow.
		(stackp + 1 - count until stackp).forEach(::nilSlot)
	}

	override fun L1_doSetLocal()
	{
		val slotIndex = instructionDecoder.getOperand()
		// Note that L1 raw functions statically guarantee that the value will
		// always satisfy a local variable's content type.
		if (isElidableLocal(slotIndex))
		{
			// Optimized translation: use the elidable local variant, which can
			// be postponed by optimization passes.
			+L2_SET_ELIDABLE_LOCAL_VARIABLE(
				readSlot(slotIndex),
				readSlot(stackp),
				writeSlot(
					slotIndex,
					pc,
					restrictionForType(
						code.localTypeAt(slotIndex - numArgs))))
		}
		else
		{
			// The local is aliased, or elision is disabled: use the standard
			// set variable instruction, which stays ordered against anything
			// else that might access the variable.
			val success = createBasicBlock("set local success")
			val failure = createBasicBlock(
				"set local failure",
				isCold = true)
			+L2_SET_VARIABLE(
				variable = readSlot(slotIndex),
				valueToWrite = readSlot(stackp),
				ifWriteSucceeded = edgeTo(success),
				ifWriteFailed = edgeTo(failure))
			startBlock(failure)
			if (currentlyReachable())
			{
				+L2_FALL_BACK_TO_L1(
					currentFunction,
					L2IntImmediateOperand(pcOfCurrentInstruction),
					L2IntImmediateOperand(stackpOfCurrentInstruction),
					L2ReadBoxedVectorOperand(semanticSlots.map(::readBoxed)))
			}
			assert(!currentlyReachable())
			startBlock(success)
		}
		nilSlot(stackp)
		stackp++
	}

	override fun L1_doGetLocalClearing()
	{
		val slotIndex = instructionDecoder.getOperand()
		stackp--
		emitGetLocalVariableAndOffRamp(slotIndex, true)
	}

	override fun L1_doPushOuter()
	{
		val outerIndex = instructionDecoder.getOperand()
		val outerType = code.outerTypeAt(outerIndex)
		stackp--
		forceSlot(
			stackp,
			getOuterRegister(outerIndex, outerType).semanticValue())
	}

	override fun L1_doPop()
	{
		nilSlot(stackp)
		stackp++
	}

	override fun L1_doGetLastOuter()
	{
		val outerIndex = instructionDecoder.getOperand()
		stackp--
		val outerType = code.outerTypeAt(outerIndex)
		emitGetVariableOffRamp(
			ClearIfMutable,
			getOuterRegister(outerIndex, outerType),
			outerType.readType)
	}

	override fun L1_doSetOuter()
	{
		val outerIndex = instructionDecoder.getOperand()
		val outerType = code.outerTypeAt(outerIndex)
		val tempVarReg = getOuterRegister(outerIndex, outerType)
		val valueReg = readSlot(stackp)
		// Nil the stack slot that held the value.
		nilSlot(stackp)
		emitSetVariableOffRamp(tempVarReg, valueReg)
		// Nil the top-of-stack slot *again*, which held the value that we
		// assigned.  This same slot potentially captured the expectedType in a
		// continuation if we needed to reify during the failure path.
		nilSlot(stackp)
		// Pop the slot that held the value to assign.
		stackp++
	}

	override fun L1_doGetLocal()
	{
		val slotIndex = instructionDecoder.getOperand()
		stackp--
		emitGetLocalVariableAndOffRamp(slotIndex, false)
	}

	override fun L1_doMakeTuple()
	{
		val count = instructionDecoder.getOperand()
		val elements = (stackp + count - 1 downTo stackp).map(::readSlot)
		(stackp + count - 2 downTo stackp).forEach(::nilSlot)
		stackp += count - 1
		// Fold into a constant tuple if possible.
		val tupleRead = createTuple(elements)
		forceSlot(stackp, tupleRead.semanticValue())
	}

	override fun L1_doGetOuter()
	{
		val outerIndex = instructionDecoder.getOperand()
		stackp--
		val outerType = code.outerTypeAt(outerIndex)
		emitGetVariableOffRamp(
			NeverClear,
			getOuterRegister(outerIndex, outerType),
			outerType.readType)
	}

	override fun L1_doExtension() = unsupported

	override fun L1Ext_doPushLabel()
	{
		// Use L2_VIRTUAL_CREATE_LABEL to simplify code motion in the common
		// case that label creation can be postponed into an off-ramp (which is
		// rarely invoked).  Since a label requires its caller to be reified,
		// creating it in an off-ramp is trivial, since the caller will already
		// have been reified by the StackReifier machinery.
		//
		// After code motion, the L2_VIRTUAL_CREATE_LABEL instruction will be
		// replaced by code to force reification of the caller (or do nothing if
		// it has migrated into an off-ramp), and then create the label using
		// the up-to-date caller.  A label holds only that caller and the
		// frame's function, so the function is the only input the virtual
		// instruction needs.
		assert(code.codePrimitive() == null)
		val semanticLabel = topFrame.label()
		if (currentManifest.hasSemanticValue(semanticLabel))
		{
			// Reuse a label that was computed for an earlier L1 pushLabel.
		}
		else
		{
			val continuationType =
				labelTypeForFunctionType(code.functionType())
			val destinationRegister = boxedWrite(
				semanticLabel, restrictionForType(continuationType))
			+L2_VIRTUAL_CREATE_LABEL(
				L2ConstantOperand(code),
				currentFunction,
				destinationRegister)
		}
		// Now push the label.
		stackp--
		forceSlot(stackp, semanticLabel)
	}

	override fun L1Ext_doGetLiteral()
	{
		val literalVariable: A_Variable = code.literalAt(
			instructionDecoder.getOperand())
		stackp--
		if (literalVariable.isInitializedWriteOnceVariable
			&& literalVariable.valueWasStablyComputed)
		{
			// It's an initialized module constant, so it can never change,
			// *and* the value was computed only via stable steps from other
			// stable values.  Use the variable's eternal value.  If we allowed
			// an unstable constant value to avoid triggering a get, we wouldn't
			// properly detect the access to an unstable value, so a new module
			// constant might not notice that its value was actually computed
			// from unstable values, and accidentally mark itself as stably
			// computed.  That would break the fast-loader optimization.
			forceSlot(stackp, constant(literalVariable.value()))
		}
		else
		{
			emitGetVariableOffRamp(
				NeverClear,
				boxedConstant(literalVariable),
				literalVariable.kind().readType)
		}
	}

	override fun L1Ext_doSetLiteral()
	{
		val literalVariable: A_Variable = code.literalAt(
			instructionDecoder.getOperand())
		emitSetVariableOffRamp(
			boxedConstant(literalVariable),
			readSlot(stackp))
		// Now we have to nil the stack slot which held the value that we
		// assigned.  This same slot potentially captured the expectedType in a
		// continuation if we needed to reify during the failure path.
		nilSlot(stackp)
		stackp++
	}

	override fun L1Ext_doDuplicate()
	{
		val source = readSlot(stackp)
		stackp--
		forceSlot(stackp, source.semanticValue())
	}

	override fun L1Ext_doPermute()
	{
		val permutation: A_Tuple =
			code.literalAt(instructionDecoder.getOperand())
		val size = permutation.tupleSize
		val temps = arrayOfNulls<L2SemanticValue>(size)
		// Read each semantic slot to be permuted.
		permutation.forEachIndexed { i, value ->
			temps[value.extractInt - 1] =
				semanticSlot(stackp + size - i - 1)
		}
		// Replace them with the permuted semantic values that were just read.
		for (i in 1..size)
		{
			forceSlot(
				stackp + size - i,
				readBoxed(temps[i - 1]!!).semanticValue())
		}
	}

	override fun L1Ext_doSuperCall()
	{
		val bundle: A_Bundle =
			code.literalAt(instructionDecoder.getOperand())
		val expectedType: A_Type =
			code.literalAt(instructionDecoder.getOperand())
		val superUnionType: A_Type =
			code.literalAt(instructionDecoder.getOperand())
		generateCall(bundle, expectedType, superUnionType)
	}

	override fun L1Ext_doSetLocalSlot()
	{
		val destinationIndex = instructionDecoder.getOperand()
		val source = readSlot(stackp)
		forceSlot(destinationIndex, source.semanticValue())
		nilSlot(stackp)
		stackp++
	}

	companion object
	{
		/** Feature flag to enable/disable variable elision optimization. */
		const val enableVariableElision = true

		/**
		 * Determine if the given [A_RawFunction]'s instantiations as
		 * [A_Function]s must be mutually equal.
		 *
		 * @param theCode
		 *   The [A_RawFunction].
		 * @return
		 *   Either a canonical [A_Function] or `null`.
		 */
		private fun computeExactFunctionOrNullForCode(
			theCode: A_RawFunction): A_Function?
		{
			val numOuters = theCode.numOuters
			val outerConstants = mutableListOf<AvailObject>()
			for (i in 1 .. numOuters)
			{
				val outerType = theCode.outerTypeAt(i)
				if (!outerType.instanceCount.equalsInt(1)
					|| outerType.isInstanceMeta)
				{
					return null
				}
				outerConstants.add(outerType.instance)
			}
			// This includes the case of there being no outers.
			return createFunction(theCode, tupleFromList(outerConstants))
		}


		/** Statistics about the naive L1 to L2 translation. */
		private val translateL1Stat = Statistic(
			L2_OPTIMIZATION_TIME, "L1 naive translation")

		/**
		 * Translate the provided [A_RawFunction] to produce an optimized
		 * [L2Chunk] that is then written back into the code for subsequent
		 * executions.  Also update the [Interpreter]'s chunk and offset to use
		 * this new chunk right away.  If the code was a primitive, make sure to
		 * adjust the offset to just beyond its [L2_TRY_PRIMITIVE] instruction,
		 * which must have *already* been attempted and failed for us to have
		 * reached the [L2_DECREMENT_COUNTER_AND_REOPTIMIZE_ON_ZERO] that caused
		 * this optimization to happen.
		 *
		 * The "🌼" in the name is an eye catcher.  The line having this flower
		 * is the one that should be restarted in the debugger after fixing a
		 * debugger problem and reloading classes (if possible) in the running
		 * process.
		 *
		 * @param code
		 *   The [A_RawFunction] to optimize.
		 * @param optimizationLevel
		 *   How much optimization to attempt.
		 * @param interpreter
		 *   The [Interpreter] used for folding expressions, and to be updated
		 *   with the new chunk and post-primitive offset.
		 */
		fun `🌼translateToLevelTwo`(
			code: A_RawFunction,
			optimizationLevel: OptimizationLevel,
			interpreter: Interpreter)
		{
			val savedFunction = interpreter.function
			val savedArguments = interpreter.argsBuffer.toList()
			val savedFailureValue = interpreter.latestResultOrNull()
			val codeName = buildString {
				append(code.methodName.asNativeString())
				val module = code.module
				if (module.notNil)
				{
					append("\n")
					append(module.shortModuleNameNative)
					val line = code.codeStartingLineNumber
					if (line != 0)
					{
						append(":$line")
					}
				}
			}
			val generator = L2Generator(
				codeName.replace('\n', ' '),
				optimizationLevel,
				Frame(null, code, -1, codeName),
				GenerationMode.BySemanticValue)
			val translator = L1Translator(generator, interpreter, code)
			// Catch exceptions here before rethrowing them, so that a
			// breakpoint can intercept things like IndexOutOfBoundsException
			// and the user can then debug and retry.
			try
			{
				translator.translate()
			}
			catch (e: Throwable)
			{
				// This is a good place for a breakpoint, as the user debugging
				// the optimizer can repeatedly cut back and retry this method.
				// Catch Throwable rather than Exception, so that the assertions
				// guarding the optimizer's invariants – which are Errors, not
				// Exceptions – stop here too, instead of slipping past the one
				// breakpoint placed to catch them.
				throw e
			}
			interpreter.function = savedFunction
			interpreter.argsBuffer.clear()
			interpreter.argsBuffer.addAll(savedArguments)
			savedFailureValue ?: interpreter.clearLatestResult()
			savedFailureValue?.let(interpreter::setLatestResult)
		}
	}
}
