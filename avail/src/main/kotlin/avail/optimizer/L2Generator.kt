/*
 * L2Generator.kt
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

import avail.descriptor.atoms.AtomDescriptor.Companion.trueObject
import avail.descriptor.functions.FunctionDescriptor
import avail.descriptor.numbers.AbstractNumberDescriptor.Companion.numericComparator
import avail.descriptor.numbers.DoubleDescriptor.Companion.fromDouble
import avail.descriptor.numbers.IntegerDescriptor.Companion.fromLong
import avail.descriptor.representation.A_BasicObject
import avail.descriptor.representation.A_Character.Companion.codePoint
import avail.descriptor.representation.A_Character.Companion.isCharacter
import avail.descriptor.representation.A_ChunkDependable
import avail.descriptor.representation.A_Number.Companion.equalsInt
import avail.descriptor.representation.A_Number.Companion.extractDouble
import avail.descriptor.representation.A_Number.Companion.extractInt
import avail.descriptor.representation.A_Number.Companion.extractLong
import avail.descriptor.representation.A_Number.Companion.isDouble
import avail.descriptor.representation.A_Number.Companion.isInt
import avail.descriptor.representation.A_Number.Companion.isLong
import avail.descriptor.representation.A_Number.Companion.lessThan
import avail.descriptor.representation.A_Number.Companion.minusCanDestroy
import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.A_RawFunction.Companion.methodName
import avail.descriptor.representation.A_RawFunction.Companion.setStartingChunkAndReoptimizationCountdown
import avail.descriptor.representation.A_Set.Companion.setSize
import avail.descriptor.representation.A_Set.Companion.setWithElementCanDestroy
import avail.descriptor.representation.A_String.Companion.asNativeString
import avail.descriptor.representation.A_Type
import avail.descriptor.representation.A_Type.Companion.argsTupleType
import avail.descriptor.representation.A_Type.Companion.instances
import avail.descriptor.representation.A_Type.Companion.isSubtypeOf
import avail.descriptor.representation.A_Type.Companion.lowerBound
import avail.descriptor.representation.A_Type.Companion.sizeRange
import avail.descriptor.representation.A_Type.Companion.typeAtIndex
import avail.descriptor.representation.A_Type.Companion.typeIntersection
import avail.descriptor.representation.A_Type.Companion.upperBound
import avail.descriptor.representation.AvailObject
import avail.descriptor.sets.SetDescriptor.Companion.emptySet
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tupleFromList
import avail.descriptor.tuples.TupleDescriptor.Companion.emptyTuple
import avail.descriptor.types.BottomTypeDescriptor.Companion.bottom
import avail.descriptor.types.FunctionTypeDescriptor
import avail.descriptor.types.InstanceMetaDescriptor.Companion.anyMeta
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.i64
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.inclusive
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.integers
import avail.descriptor.types.PrimitiveTypeDescriptor.Types
import avail.interpreter.levelTwo.Chunk
import avail.interpreter.levelTwo.L2Instruction
import avail.interpreter.levelTwo.L2JVMChunk
import avail.interpreter.levelTwo.L2NamedOperandType
import avail.interpreter.levelTwo.L2OperandDispatcher
import avail.interpreter.levelTwo.operand.L2ArbitraryConstantOperand
import avail.interpreter.levelTwo.operand.L2CommentOperand
import avail.interpreter.levelTwo.operand.L2ConstantOperand
import avail.interpreter.levelTwo.operand.L2FloatImmediateOperand
import avail.interpreter.levelTwo.operand.L2IntImmediateOperand
import avail.interpreter.levelTwo.operand.L2Operand
import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.interpreter.levelTwo.operand.L2PcVectorOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedVectorOperand
import avail.interpreter.levelTwo.operand.L2ReadFloatOperand
import avail.interpreter.levelTwo.operand.L2ReadFloatVectorOperand
import avail.interpreter.levelTwo.operand.L2ReadIntOperand
import avail.interpreter.levelTwo.operand.L2ReadIntVectorOperand
import avail.interpreter.levelTwo.operand.L2ReadMixedVectorOperand
import avail.interpreter.levelTwo.operand.L2ReadOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedVectorOperand
import avail.interpreter.levelTwo.operand.L2WriteFloatOperand
import avail.interpreter.levelTwo.operand.L2WriteIntOperand
import avail.interpreter.levelTwo.operand.L2WriteOperand
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.i64Restriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType
import avail.interpreter.levelTwo.operation.L2ConditionalJump
import avail.interpreter.levelTwo.operation.L2ControlFlowInstruction
import avail.interpreter.levelTwo.operation.L2_CODEPOINT_TO_CHARACTER
import avail.interpreter.levelTwo.operation.L2_CREATE_CONTINUATION
import avail.interpreter.levelTwo.operation.L2_FUNCTION_PARAMETER_TYPE
import avail.interpreter.levelTwo.operation.L2_GET_TYPE
import avail.interpreter.levelTwo.operation.L2_JUMP
import avail.interpreter.levelTwo.operation.L2_JUMP_BACK
import avail.interpreter.levelTwo.operation.L2_JUMP_IF_EQUALS_CONSTANT
import avail.interpreter.levelTwo.operation.L2_JUMP_IF_KIND_OF_OBJECT
import avail.interpreter.levelTwo.operation.L2_JUMP_IF_OBJECTS_EQUAL
import avail.interpreter.levelTwo.operation.L2_JUMP_IF_SUBTYPE
import avail.interpreter.levelTwo.operation.L2_MOVE
import avail.interpreter.levelTwo.operation.L2_MOVE_CONSTANT
import avail.interpreter.levelTwo.operation.L2_NOP
import avail.interpreter.levelTwo.operation.L2_PHI
import avail.interpreter.levelTwo.operation.L2_RUN_INFALLIBLE_PRIMITIVE
import avail.interpreter.levelTwo.operation.L2_SAVE_ALL_AND_PC_TO_INT
import avail.interpreter.levelTwo.operation.L2_UNREACHABLE_CODE
import avail.interpreter.levelTwo.operation.NumericComparator
import avail.interpreter.levelTwo.operation.numbers.L2_BOX_FLOAT
import avail.interpreter.levelTwo.operation.numbers.L2_BOX_INT
import avail.interpreter.levelTwo.operation.numbers.L2_UNBOX_FLOAT
import avail.interpreter.levelTwo.operation.numbers.L2_UNBOX_INT
import avail.interpreter.levelTwo.register.BOXED_KIND
import avail.interpreter.levelTwo.register.FLOAT_KIND
import avail.interpreter.levelTwo.register.INTEGER_KIND
import avail.interpreter.levelTwo.register.L2BoxedRegister
import avail.interpreter.levelTwo.register.L2FloatRegister
import avail.interpreter.levelTwo.register.L2IntRegister
import avail.interpreter.levelTwo.register.L2Register
import avail.interpreter.levelTwo.register.RegisterKind
import avail.interpreter.primitive.functions.P_ParamTypeAt
import avail.interpreter.primitive.general.P_Equality
import avail.interpreter.primitive.semanticInvocation
import avail.interpreter.primitive.tuples.P_CreateTuple
import avail.interpreter.primitive.tuples.P_TupleAt
import avail.optimizer.L2GeneratorInterface.Companion.readInt
import avail.optimizer.L2GeneratorInterface.SpecialBlock
import avail.optimizer.L2GeneratorInterface.SpecialBlock.AFTER_OPTIONAL_PRIMITIVE
import avail.optimizer.L2Optimizer.Companion.shouldSanityCheck
import avail.optimizer.L2Optimizer.GenerationMode
import avail.optimizer.L2Optimizer.GenerationMode.BySemanticValue
import avail.optimizer.L2Optimizer.GenerationMode.WithFixedRegisterMap
import avail.optimizer.manifest.L2ValueManifest
import avail.optimizer.reoptimizer.L2Inliner
import avail.optimizer.reoptimizer.L2Regenerator
import avail.optimizer.values.Frame
import avail.optimizer.values.L2SemanticPrimitiveInvocation
import avail.optimizer.values.L2SemanticValue
import avail.optimizer.values.L2SemanticValue.Companion.constant
import avail.performance.Statistic
import avail.performance.StatisticReport.L2_OPTIMIZATION_TIME
import avail.utility.cast
import avail.utility.isNullOr
import avail.utility.mapToSet
import avail.utility.notNullAnd
import avail.utility.structures.EnumMap.Companion.enumMap

/**
 * The `L2Generator` converts a Level One [function][FunctionDescriptor] into a
 * [Level&#32;Two&#32;chunk][Chunk].  It optimizes as it does so, folding and
 * inlining method invocations whenever possible.
 *
 * @author Mark van Gulik &lt;mark@availlang.org&gt;
 *
 * @constructor
 * Construct a new `L2Generator`.
 *
 * @param optimizationLevel
 *   The [OptimizationLevel] for controlling code generation.
 * @param topFrame
 *   The topmost [Frame] for code generation.
 * @param mode
 *   The [GenerationMode] that controls the way in which two values are
 *   considered the same for the current optimization phase.
 */
class L2Generator
constructor(
	val debugName: String,
	override val optimizationLevel: OptimizationLevel,
	override val topFrame: Frame,
	override var mode: GenerationMode
): L2GeneratorInterface
{
	/**
	 * The [SpecialBlock]s and corresponding [L2BasicBlock]s in this generator.
	 */
	override val specialBlocks = enumMap<SpecialBlock, L2BasicBlock>()

	/**
	 * All [contingent&#32;values][A_ChunkDependable] for which changes should
	 * cause the current [Level&#32;Two&#32;chunk][Chunk] to be invalidated.
	 */
	var contingentValues = emptySet

	/**
	 * An `int` used to quickly generate unique integers which serve to
	 * visually distinguish new registers.
	 */
	private var uniqueCounter = 0

	override fun nextUnique(): Int = uniqueCounter++

	/**
	 * The [Level&#32;Two&#32;chunk][Chunk] generated and installed by
	 * [createChunk].
	 */
	private var chunk: Chunk? = null

	/** The [L2BasicBlock] that code is currently being generated into. */
	private var currentBlock: L2BasicBlock? = null

	override var currentManifest = L2ValueManifest(BySemanticValue)

	override var isGeneratingRetroactively: Boolean = false

	override fun restrictionFor(
		semanticValue: L2SemanticValue
	): TypeRestriction =
		currentManifest.restrictionFor(semanticValue)

	/** The control flow graph being generated. */
	val controlFlowGraph = L2ControlFlowGraph()

	/**
	 * How deeply callees are embedded one inside another in the chunk being
	 * generated, which becomes its [L2JVMChunk.embeddingDepth].  [L2Inliner]
	 * raises it as it embeds each callee.
	 */
	var embeddingDepth = 0

	/**
	 * Whether to print diagnostic traces while generating this graph, which is
	 * when the name of the [topFrame]'s code matches [traceCodeNames].
	 */
	val isTracing: Boolean = traceCodeNames.notNullAnd {
		matches(topFrame.code.methodName.asNativeString())
	}

	override fun trace(message: () -> String)
	{
		if (isTracing)
		{
			println(
				"[trace ${Thread.currentThread().name} $debugName] " +
					message())
		}
	}

	override fun toString(): String = "${javaClass.simpleName} ($debugName)"

	override fun addUnreachableCode(): Unit = +L2_UNREACHABLE_CODE()

	override fun newTemp(name: String?) = topFrame.temp(name, nextUnique())

	override fun boxedWriteTemp(
		name: String?,
		restriction: TypeRestriction
	): L2WriteBoxedOperand =
		boxedWrite(newTemp(name), restriction)

	override fun boxedWrite(
		semanticValues: Set<L2SemanticValue>,
		restriction: TypeRestriction
	): L2WriteBoxedOperand
	{
		return L2WriteBoxedOperand(semanticValues, restriction)
	}

	override fun boxedWrite(
		semanticValue: L2SemanticValue,
		restriction: TypeRestriction
	): L2WriteBoxedOperand = boxedWrite(setOf(semanticValue), restriction)

	override fun intWriteTemp(
		name: String?,
		restriction: TypeRestriction
	): L2WriteIntOperand =
		intWrite(
			setOf(newTemp(name)),
			restriction)

	override fun intWrite(
		semanticValues: Set<L2SemanticValue>,
		restriction: TypeRestriction,
		forceRegister: L2Register<INTEGER_KIND>?
	): L2WriteIntOperand
	{
		return L2WriteIntOperand(
			semanticValues,
			restriction,
			forceRegister ?: L2IntRegister(nextUnique()))
	}

	/**
	 * Allocate a new [L2FloatRegister].  Answer an [L2WriteFloatOperand] that
	 * writes to it as the given [L2SemanticValue], restricting it with the
	 * given [TypeRestriction].
	 *
	 * @param semanticValues
	 *   The [L2SemanticValue]s to write.
	 * @param restriction
	 *   The initial [TypeRestriction] for the new write.
	 * @return
	 *   The new unboxed float write operand.
	 */
	fun floatWrite(
		semanticValues: Set<L2SemanticValue>,
		restriction: TypeRestriction,
		forceRegister: L2Register<FLOAT_KIND>? = null
	): L2WriteFloatOperand
	{
		return L2WriteFloatOperand(
			semanticValues,
			restriction,
			forceRegister ?: L2FloatRegister(nextUnique()))
	}

	override fun boxedConstant(value: A_BasicObject): L2ReadBoxedOperand
	{
		val constant = constant(value)
		val restriction = constant.defaultRestriction
		currentManifest.agglomerateSynonym(setOf(constant), restriction)
		return L2ReadBoxedOperand(constant)
	}

	override fun unboxedIntConstant(value: Long): L2ReadIntOperand
	{
		val constant = constant(fromLong(value))
		val restriction = constant.defaultRestriction
		currentManifest.agglomerateSynonym(setOf(constant), restriction)
		return L2ReadIntOperand(constant)
	}

	override fun unboxedFloatConstant(value: Double): L2ReadFloatOperand
	{
		val constant = constant(fromDouble(value))
		val restriction = constant.defaultRestriction
		currentManifest.agglomerateSynonym(setOf(constant), restriction)
		return L2ReadFloatOperand(constant)
	}

	override fun <K: RegisterKind<K>> ensureDefinedOrEmitMove(
		semanticValue: L2SemanticValue,
		kind: K
	): Unit
	{
		val state = currentManifest.stateOrNull(semanticValue) ?: run {
			assert(semanticValue.isConstant)
			addInstruction(
				kind.moveConstant(
					semanticValue.constant!!,
					setOf(semanticValue)))
			return
		}
		if (kind.representationIn(state).definitions.isNotEmpty())
		{
			// Happy path – there's already a definition/register backing it.
			return
		}

		// Create the value in some way.
		kind.defineOrEmitMove(semanticValue, this)
	}

	/**
	 * Answer the constant to produce for a [semanticValue] that has no
	 * register and no postponed instruction in any kind, and whose restriction
	 * is not a constant.  Only a semantic constant can be produced that way.
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to produce.
	 * @return
	 *   The constant it names.
	 * @throws IllegalStateException
	 *   If it is not a semantic constant, so nothing here can produce it.
	 */
	private fun constantToProduce(
		semanticValue: L2SemanticValue
	): A_BasicObject = checkNotNull(semanticValue.constant) {
		// TODO: Produce a value whose postponement was elided, such as a
		//  primitive invocation, from what its synonym says about it.
		val synonym = currentManifest.semanticValueToSynonym(semanticValue)
		val unproducibleArguments = synonym.semanticValues()
			.filterIsInstance<L2SemanticPrimitiveInvocation>()
			.flatMap { it.argumentSemanticValues }
			.filterNot(currentManifest::isProducible)
			.map { argument ->
				when (currentManifest.hasSemanticValue(argument))
				{
					true -> "$argument (known as " +
						"${currentManifest.semanticValueToSynonym(argument)})"
					false -> "$argument (unknown)"
				}
			}
		"cannot produce '$semanticValue': its synonym $synonym has no " +
			"register, postponed instruction, or constant" +
			when (unproducibleArguments.isEmpty())
			{
				true -> ""
				false -> ", and these invocation arguments cannot be " +
					"produced: $unproducibleArguments"
			}
	}

	/**
	 * Given that there is no register yet holding the boxed [semanticValue],
	 * emit code that populates it.
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] that should have an [L2BoxedRegister] populated
	 *   for it.
	 */
	fun ensureDefinedOrEmitMoveBoxed(
		semanticValue: L2SemanticValue
	): Unit = currentManifest.run {
		assert(currentlyReachable())
		val state = stateOrNull(semanticValue)!!
		assert(state.boxedRepresentation.definitions.isEmpty())
		val restriction = state.restriction
		val single = setOf(semanticValue)
		val invocation = producibleInvocationFor(semanticValue)
		val newInstruction: L2Instruction = when
		{
			// Use a boxed constant.
			state.restriction.isConstant ->
				BOXED_KIND.moveConstant(
					state.restriction.constantOrNull!!,
					single)
			// Box an int.
			state.intRepresentation.definitions.isNotEmpty() ->
				L2_BOX_INT(
					L2ReadIntOperand(semanticValue),
					L2WriteBoxedOperand(single, restriction))
			// Box a float.
			state.floatRepresentation.definitions.isNotEmpty() ->
				L2_BOX_FLOAT(
					L2ReadFloatOperand(semanticValue),
					L2WriteBoxedOperand(single, restriction))
			// Compute it.
			state.boxedRepresentation.postponedInstruction != null ->
				adjustedPostponedInstruction(
					removePostponedInstructionFor(
						semanticValue, BOXED_KIND)!!,
					single)
			// Compute int and box it.
			state.intRepresentation.postponedInstruction != null ->
			{
				ensureDefinedOrEmitMoveInt(semanticValue)
				L2_BOX_INT(
					L2ReadIntOperand(semanticValue),
					L2WriteBoxedOperand(single, restriction))
			}
			// Compute float and box it.
			state.floatRepresentation.postponedInstruction != null ->
			{
				ensureDefinedOrEmitMoveFloat(semanticValue)
				L2_BOX_FLOAT(
					L2ReadFloatOperand(semanticValue),
					L2WriteBoxedOperand(single, restriction))
			}
			// Run a primitive invocation that names it.  Its arguments are
			// produced in turn as the instruction is added.
			invocation !== null -> L2_RUN_INFALLIBLE_PRIMITIVE(
				invocation.primitive,
				L2ReadBoxedVectorOperand(
					invocation.argumentSemanticValues.map {
						L2ReadBoxedOperand(it)
					}),
				L2WriteBoxedOperand(single, restriction))
			// It's present, but not defined or postponed.  It must be constant.
			else -> BOXED_KIND.moveConstant(
				constantToProduce(semanticValue), single)
		}
		// Ensure all reads are already available before adding instruction.
		// Skip reads in a different synonym, as those cascade through
		// predecessors.
		val mySynonym = semanticValueToSynonymOrNull(semanticValue)
		newInstruction.readOperands.forEach { read ->
			val readSv = read.semanticValue()
			val readSynonym = semanticValueToSynonymOrNull(readSv)
			if (readSynonym != mySynonym) return@forEach
			assert(hasLiveSemanticValue(readSv, read.kind) ||
				constantOrNullFor(readSv) != null) {
				"Attempting to add boxed instruction reading $readSv " +
					"(${read.kind}) which is not live, to produce " +
					"$semanticValue in $mySynonym, in " +
					"'${currentBlock?.name()}' of $debugName: $newInstruction"
			}
		}
		addInstruction(newInstruction)
	}

	/**
	 * Given that there is no register yet holding the int [semanticValue],
	 * emit code that populates it.
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] that should have an [L2IntRegister] populated
	 *   for it.
	 */
	fun ensureDefinedOrEmitMoveInt(
		semanticValue: L2SemanticValue
	): Unit = currentManifest.run {
		assert(currentlyReachable())
		val state = stateOrNull(semanticValue)!!
		assert(state.intRepresentation.definitions.isEmpty())
		val restriction = state.restriction
		val single = setOf(semanticValue)
		val newInstruction: L2Instruction = when
		{
			// Use an int constant.
			state.restriction.isConstant ->
				INTEGER_KIND.moveConstant(
					state.restriction.constantOrNull!!,
					single)
			// Unbox an int.
			state.boxedRepresentation.definitions.isNotEmpty() ->
				L2_UNBOX_INT(
					L2ReadBoxedOperand(semanticValue),
					L2WriteIntOperand(single, restriction))
			// Compute it as an int.
			state.intRepresentation.postponedInstruction != null ->
				adjustedPostponedInstruction(
					removePostponedInstructionFor(
						semanticValue, INTEGER_KIND)!!,
					single)
			// Compute boxed value, from a postponed instruction or a primitive
			// invocation that names it, and unbox it.
			state.boxedRepresentation.postponedInstruction != null
				|| producibleInvocationFor(semanticValue) !== null ->
			{
				ensureDefinedOrEmitMoveBoxed(semanticValue)
				L2_UNBOX_INT(
					L2ReadBoxedOperand(semanticValue),
					L2WriteIntOperand(single, restriction))
			}
			// It's present, but not defined or postponed.  It must be constant.
			else -> INTEGER_KIND.moveConstant(
				constantToProduce(semanticValue), single)
		}
		// Ensure all reads are already available before adding instruction.
		// Skip reads in a different synonym, as those cascade through
		// predecessors.
		val mySynonym = semanticValueToSynonymOrNull(semanticValue)
		newInstruction.readOperands.forEach { read ->
			val readSv = read.semanticValue()
			val readSynonym = semanticValueToSynonymOrNull(readSv)
			if (readSynonym != mySynonym) return@forEach
			assert(hasLiveSemanticValue(readSv, read.kind) ||
				constantOrNullFor(readSv) != null) {
				"Attempting to add int instruction reading $readSv " +
					"(${read.kind}) which is not live"
			}
		}
		addInstruction(newInstruction)
	}

	/**
	 * Given that there is no register yet holding the float [semanticValue],
	 * emit code that populates it.
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] that should have an [L2FloatRegister] populated
	 *   for it.
	 */
	fun ensureDefinedOrEmitMoveFloat(
		semanticValue: L2SemanticValue
	): Unit = currentManifest.run {
		assert(currentlyReachable())
		val state = stateOrNull(semanticValue)!!
		assert(state.floatRepresentation.definitions.isEmpty())
		val restriction = state.restriction
		val single = setOf(semanticValue)
		val newInstruction: L2Instruction = when
		{
			// Use a float constant.
			state.restriction.isConstant ->
				FLOAT_KIND.moveConstant(
					state.restriction.constantOrNull!!,
					single)
			// Unbox a float.
			state.boxedRepresentation.definitions.isNotEmpty() ->
				L2_UNBOX_FLOAT(
					L2ReadBoxedOperand(semanticValue),
					L2WriteFloatOperand(single, restriction))
			// Compute it as a float.
			state.floatRepresentation.postponedInstruction != null ->
				adjustedPostponedInstruction(
					removePostponedInstructionFor(
						semanticValue, FLOAT_KIND)!!,
					single)
			// Compute boxed value, from a postponed instruction or a primitive
			// invocation that names it, and unbox it to a float.
			state.boxedRepresentation.postponedInstruction != null
				|| producibleInvocationFor(semanticValue) !== null ->
			{
				ensureDefinedOrEmitMoveBoxed(semanticValue)
				L2_UNBOX_FLOAT(
					L2ReadBoxedOperand(semanticValue),
					L2WriteFloatOperand(single, restriction))
			}
			// It's present, but not defined or postponed.  It must be constant.
			else -> FLOAT_KIND.moveConstant(
				constantToProduce(semanticValue), single)
		}
		// Ensure all reads are already available before adding instruction.
		// Skip reads in a different synonym, as those cascade through
		// predecessors.
		val mySynonym = semanticValueToSynonymOrNull(semanticValue)
		newInstruction.readOperands.forEach { read ->
			val readSv = read.semanticValue()
			val readSynonym = semanticValueToSynonymOrNull(readSv)
			if (readSynonym != mySynonym) return@forEach
			assert(hasLiveSemanticValue(readSv, read.kind) ||
				constantOrNullFor(readSv) != null) {
				"Attempting to add float instruction reading $readSv " +
					"(${read.kind}) which is not live"
			}
		}
		addInstruction(newInstruction)
	}

	/**
	 * Given an [L2Instruction] that was directly stored as a postponed
	 * instruction in the manifest, create an adjusted clone that takes into
	 * account the current manifest's narrowing of values it reads, and updating
	 * the set of [L2SemanticValue]s (and restriction) ]that it writes.
	 *
	 * @param postponed
	 *   The previously postponed [L2Instruction] to create an adjust version
	 *   of.
	 * @param writeTargets
	 *   The [L2SemanticValue]s to be written by the adjusted instruction.
	 * @return
	 *   An [L2Instruction], suitably adjusted, ready to be emitted.
	 */
	private fun adjustedPostponedInstruction(
		postponed: L2Instruction,
		writeTargets: Set<L2SemanticValue>
	): L2Instruction =
		postponed.clone().apply {
			val write = writeOperands.single()
			write.retroactivelySetSemanticValues(writeTargets)
			refreshRestrictionsFrom(currentManifest)
			write.restrict {
				impliedWriteRestriction(readOperands.map { it.restriction })
			}
		}

	override fun readBoxed(
		write: L2WriteOperand<BOXED_KIND>
	): L2ReadBoxedOperand =
		readBoxed(write.pickSemanticValue()).also { read ->
			write.registerIfKnown()?.let(read::setRegister)
		}

	override fun readBoxed(
		semanticValue: L2SemanticValue
	): L2ReadBoxedOperand = currentManifest.readBoxed(semanticValue)

	override fun readIntInternal(
		semanticValue: L2SemanticValue
	): L2ReadOperand<INTEGER_KIND>
	{
		assert(currentlyReachable())
		val restriction = currentManifest.restrictionFor(semanticValue)
		// The caller ensures this value fits in the range it requested, at
		// most an i64, performing explicit tests if necessary.  Don't narrow
		// the value any further here.
		assert(restriction.containedByType(i64)) {
			"Value should have been constrained to an i64"
		}
		return currentManifest.readInt(semanticValue, i64Restriction)
	}

	/**
	 * Produce the [L2SemanticValue]'s value into an [L2ReadIntOperand],
	 * under the assumption that it cannot fail.  Instructions may be generated
	 * by this request.
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to look up.
	 * @return
	 *   An [L2ReadIntOperand] that produces the looked up value as an int.
	 */
	override fun readIntNoFail(
		semanticValue: L2SemanticValue,
		optionalRestriction: TypeRestriction
	): L2ReadIntOperand
	{
		val restriction = currentManifest.restrictionFor(semanticValue)
		// Int registers hold up to an i64.  Consumers that need an i32 assert
		// it themselves.  Don't narrow the value any further here.
		assert(restriction.containedByType(i64))
		if (currentManifest.hasLiveSemanticValue(semanticValue, INTEGER_KIND))
		{
			// It already exists in an unboxed int register.
			return currentManifest.readInt(semanticValue, i64Restriction)
		}
		// Check for constant.  It can be infallibly converted.
		restriction.constantOrNull?.let { constant ->
			// Make it available as a constant in an int register.
			return unboxedIntConstant(constant.extractLong)
		}
		currentManifest.removePostponedInstructionFor(
			semanticValue, INTEGER_KIND
		)?.let { postponedInt ->
			addInstruction(
				adjustedPostponedInstruction(
					postponedInt,
					currentManifest.semanticValueToSynonym(semanticValue)
					.semanticValues()))
			assert(currentManifest
				.hasLiveSemanticValue(semanticValue, INTEGER_KIND))
		}
		return currentManifest.readInt(semanticValue, i64Restriction)
	}

	/**
	 * Return an [L2ReadFloatOperand] for the given [L2SemanticValue].
	 * The [TypeRestriction] must have been proven by the VM.  If the semantic
	 * value only has a boxed form, generate code to unbox it.
	 *
	 * In the case that unboxing may fail, a branch to the supplied onFailure
	 * [L2BasicBlock] will be generated. If the unboxing cannot fail (or if a
	 * corresponding [L2FloatRegister] already exists), no branch will lead to
	 * onFailure, which can be determined by the client by testing
	 * [L2BasicBlock.currentlyReachable].
	 *
	 * In any case, the generation position after this call is along the
	 * success path.  This may itself be unreachable in the event that the
	 * unboxing will *always* fail.
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to be read as an unboxed float.
	 * @param onFailure
	 *   Where to jump in the event that an [isDouble] fails. The manifest at
	 *   this location will not contain bindings for the unboxed `float` (since
	 *   unboxing was not possible).
	 * @return
	 *   The unboxed [L2ReadFloatOperand].
	 */
	fun readFloat(
		semanticValue: L2SemanticValue,
		onFailure: L2BasicBlock
	): L2ReadFloatOperand
	{
		if (currentManifest.hasSemanticValue(semanticValue))
		{
			// It already exists in an unboxed float register.
			return currentManifest.readFloat(semanticValue)
		}
		// It's not available as an unboxed float, so generate code to unbox it.
		val restriction = currentManifest.restrictionFor(semanticValue)
		if (!restriction.intersectsType(Types.DOUBLE()))
		{
			// It's not an unboxed float, and the boxed form can never be a
			// double, so it must always fail.
			jumpTo(onFailure)
			// Return a dummy, which should get suppressed or optimized away.
			return unboxedFloatConstant(-999.999)
		}
		// Check for constant.  It can be infallibly converted.
		restriction.constantOrNull?.let { constant ->
			// Make it available as a constant in a float register.
			return unboxedFloatConstant(constant.extractDouble)
		}
		// Extract it to a new float register.
		val floatWrite = L2WriteFloatOperand(
			buildSet {
				add(semanticValue)
				currentManifest.semanticValueToSynonymOrNull(semanticValue)
					?.let { addAll(it.semanticValues()) }
			},
			restriction,
			L2FloatRegister(nextUnique()))
		val readBoxed = currentManifest.readBoxed(semanticValue)
		if (!restriction.containedByType(Types.DOUBLE()))
		{
			// Conversion may succeed or fail at runtime.
			val onSuccess = createBasicBlock("isDouble $semanticValue")
			jumpIfKindOfConstant(
				readBoxed.cast(),
				Types.DOUBLE(),
				onSuccess,
				onFailure)
			startBlock(onSuccess)
			if (!currentlyReachable())
			{
				// The success path might have ended up being impossible. Return
				// a dummy, which should get suppressed or optimized away.
				return unboxedFloatConstant(-999.999)
			}
		}
		+L2_UNBOX_FLOAT(readBoxed, floatWrite)
		return currentManifest.readFloat(semanticValue)
	}

	override fun readFloatNoFail(
		semanticValue: L2SemanticValue
	): L2ReadFloatOperand
	{
		val ifNotFloat = createBasicBlock("not a double")
		val result = readFloat(semanticValue, ifNotFloat)
		assert(ifNotFloat.predecessorEdges().isEmpty())
		return result
	}

	override fun <K: RegisterKind<K>> readIfAvailable(
		semanticValue: L2SemanticValue,
		kind: K
	): L2ReadOperand<K>?
	{
		if (currentManifest.hasSemanticValue(semanticValue)
			&& currentManifest.getDefinitions(semanticValue, kind).isNotEmpty())
		{
			return currentManifest.read(semanticValue, kind)
		}
		val equivalent =
			currentManifest.equivalentSemanticValue(semanticValue)
		equivalent?.let {
			move(equivalent, listOf(semanticValue))
			return currentManifest.read(semanticValue, kind)
		}
		return null
	}

	override fun move(
		sourceSemanticValue: L2SemanticValue,
		targetSemanticValues: Iterable<L2SemanticValue>)
	{
		currentManifest.agglomerateSynonym(
			targetSemanticValues + sourceSemanticValue,
			currentManifest.restrictionFor(sourceSemanticValue))
	}

	override fun moveConstant(
		constant: A_BasicObject,
		targetSemanticValues: Iterable<L2SemanticValue>)
	{
		move(
			constant(constant),
			targetSemanticValues)
	}

	override fun moveConstant(
		integer: Int,
		targetSemanticValues: Iterable<L2SemanticValue>)
	{
		move(
			constant(integer),
			targetSemanticValues)
	}

	override fun createTuple(
		elements: List<L2ReadBoxedOperand>
	): L2ReadBoxedOperand
	{
		if (elements.isEmpty()) return boxedConstant(emptyTuple())
		// A tuple of constants is itself a constant.
		val constants = elements.mapNotNull { it.constantOrNull }
		if (constants.size == elements.size)
		{
			return boxedConstant(tupleFromList(constants).makeShared())
		}
		val assembly = P_CreateTuple.semanticInvocation(
			elements.map(L2ReadBoxedOperand::semanticValue))
		+L2_RUN_INFALLIBLE_PRIMITIVE(
			P_CreateTuple,
			L2ReadBoxedVectorOperand(elements),
			boxedWrite(
				setOf(assembly),
				P_CreateTuple.guaranteedRestrictionFromArguments(
					null, elements.map { it.restriction })))
		return readBoxed(assembly)
	}

	override fun extractTupleElement(
		tupleRead: L2ReadBoxedOperand,
		index: Int,
		destinationSemanticValues: Set<L2SemanticValue>)
	{
		assert(currentManifest.caresAboutSemanticValues)
		// An element of an assembled tuple is the value that supplied it, if
		// that value can still be produced here.
		P_CreateTuple.elementIn(
			currentManifest, tupleRead.semanticValue(), index
		)?.let { element ->
			if (currentManifest.isProducible(element))
			{
				move(element, destinationSemanticValues)
				return
			}
		}
		val tupleInstruction =
			tupleRead.definitionSkippingMoves(currentManifest)
		val tupleSynonym =
			currentManifest.semanticValueToSynonym(tupleRead.semanticValue())
		tupleInstruction.run {
			extractTupleElement(tupleSynonym, index, destinationSemanticValues)
		}
	}

	override fun explodeTupleIfPossible(
		tupleRead: L2ReadBoxedOperand,
		requiredTypes: List<A_Type>
	): List<L2ReadBoxedOperand>?
	{
		// First see if there's enough type information available about the
		// tuple.
		val tupleType = tupleRead.type
		val tupleTypeSizes = tupleType.sizeRange
		if (!tupleTypeSizes.upperBound.isInt
			|| !tupleTypeSizes.lowerBound.equals(tupleTypeSizes.upperBound))
		{
			// The exact tuple size is not known.  Give up.
			return null
		}
		val tupleSize = tupleTypeSizes.upperBound.extractInt
		if (tupleSize != requiredTypes.size)
		{
			// The tuple is the wrong size.
			return null
		}

		// Check the tuple element types against the required types.
		for (i in 1 .. tupleSize)
		{
			if (!tupleType.typeAtIndex(i).isSubtypeOf(requiredTypes[i - 1]))
			{
				// This tuple element's type isn't strong enough.
				return null
			}
		}

		// At this point we know the tuple has the right type.  Extract each
		// element, using registers originally provided to the tuple's creation
		// if possible.
		return (1 .. tupleSize).map { i ->
			val writeValue = P_TupleAt.semanticInvocation(
				tupleRead.semanticValue(),
				constant(i))
			val elementRestriction =
				restrictionForType(tupleType.typeAtIndex(i))
			currentManifest.agglomerateSynonym(
				setOfNotNull(writeValue),
				elementRestriction)
			val write = boxedWrite(writeValue, elementRestriction)
			extractTupleElement(tupleRead, i, write.semanticValues())
			readBoxed(write)
		}
	}

	/**
	 * If we can determine where the function in this register came from, and
	 * unambiguously determine the function's exact
	 * [signature][FunctionTypeDescriptor], answer it.
	 *
	 * @param functionReg
	 *   The register that contains the function to investigate.
	 * @return
	 *   Either the exact signature that this function will always have (a
	 *   function type), or `null`.
	 */
	private fun exactFunctionSignatureFor(
		functionReg: L2ReadBoxedOperand
	): A_Type? = functionReg.exactFunctionType(currentManifest)

	override fun extractParameterTypeFromFunction(
		functionRead: L2ReadBoxedOperand,
		parameterIndex: Int
	): L2ReadBoxedOperand
	{
		// First, see if the function type is exactly known.
		val exactFunctionType = exactFunctionSignatureFor(functionRead)
		if (exactFunctionType !== null)
		{
			return boxedConstant(
				exactFunctionType.argsTupleType.typeAtIndex(parameterIndex))
		}
		// Extract it at runtime instead.  Note that an actual function's
		// argument type can't be bottom, so we specifically exclude it.
		val semanticParameterType = L2SemanticPrimitiveInvocation(
			P_ParamTypeAt,
			listOf(
				functionRead.semanticValue(),
				constant(parameterIndex)))
		currentManifest.equivalentSemanticValue(semanticParameterType)?.let {
			// Use the already extracted parameter type.
			move(it, listOf(semanticParameterType))
			return readBoxed(semanticParameterType)
		}
		val parameterTypeWrite = boxedWrite(
			semanticParameterType,
			restrictionForType(anyMeta).minusValue(bottom))
		+L2_FUNCTION_PARAMETER_TYPE(
			functionRead,
			L2IntImmediateOperand(parameterIndex),
			parameterTypeWrite)
		return readBoxed(parameterTypeWrite)
	}

	override fun createLoopHeadBlock(
		name: String,
		loopingFrame: Frame
	): L2BasicBlock = L2BasicBlock(name, null, loopingFrame = loopingFrame)

	override fun createBasicBlock(
		name: String,
		zone: L2ControlFlowGraph.Zone?,
		isCold: Boolean
	): L2BasicBlock = L2BasicBlock(
		name = name,
		zone = zone,
		isCold = isCold)

	/**
	 * Start code generation for the given [L2BasicBlock].  Unless this is a
	 * loop head, ensure all predecessor blocks have already finished
	 * generation.
	 *
	 * If [mode] is [L2SemanticValue] (the default), reconcile the live
	 * [L2SemanticValue]s and how they're grouped into [L2Synonym]s in each
	 * predecessor edge, creating [L2_PHI]s as needed.
	 *
	 * @param block
	 *   The [L2BasicBlock] beginning code generation.
	 * @param regenerator
	 *   The optional [L2Regenerator] to use.
	 */
	override fun startBlock(
		block: L2BasicBlock,
		regenerator: L2Regenerator?)
	{
		currentBlock?.instructions()?.run {
			assert(isNotEmpty())
			assert(last().altersControlFlow) {
				"Previous block was not finished: ${currentBlock!!.name()}"
			}
		}
		// Verify that all predecessor blocks have been finished.
		assert(block.predecessorEdges().all { it.instructionHasBeenEmitted })
		if (!block.isIrremovable)
		{
			val predecessorCount = block.predecessorEdges().size
			if (predecessorCount == 0)
			{
				currentBlock = null
				return
			}
			if (!block.isLoopHead && predecessorCount == 1)
			{
				val predecessorEdge = block.predecessorEdges()[0]
				val predecessorBlock = predecessorEdge.sourceBlock()
				val jump = predecessorBlock.finalInstruction()
				if (jump is L2_JUMP
					&& regenerator.isNullOr { canCollapseUnconditionalJumps }
					&& predecessorBlock.zone == block.zone)
				{
					// The new block has only one predecessor, which
					// unconditionally jumps to it.  Remove the jump and
					// continue generation in the predecessor block.  Restore
					// the manifest from the jump edge.
					predecessorBlock.debugNote.appendLine(
						"Eliding jump to ${block.name()}")
					// Keep what was noted about the elided block.
					predecessorBlock.debugNote.append(block.debugNote)
					currentManifest =
						L2ValueManifest(predecessorEdge.manifest())
					predecessorBlock.instructions().removeAt(
						predecessorBlock.instructions().size - 1)
					jump.justRemoved()
					assert(predecessorBlock.successorEdges().isEmpty())
					assert(!predecessorBlock.hasControlFlowAtEnd)
					predecessorBlock.postPhiData = null
					currentBlock = predecessorBlock
					return
				}
			}
		}
		currentBlock = block
		// Start with the loops that enclose every forward predecessor.  A
		// loop head's back edges come from inside its loop.
		block.enclosingLoopHeads = block.predecessorEdges()
			.filterNot(L2PcOperand::isBackward)
			.map { it.sourceBlock().enclosingLoopHeads }
			.reduceOrNull { common, stack ->
				common.zip(stack)
					.takeWhile { (a, b) -> a === b }
					.map { it.first }
			}
			?: emptyList()
		controlFlowGraph.startBlock(block)
		block.startIn(regenerator ?: this)
	}

	override fun currentBlockOrNull(): L2BasicBlock? = currentBlock

	override fun abandonCurrentBlock()
	{
		assert(currentBlock!!.predecessorEdges().isEmpty())
		currentBlock = null
	}

	override fun currentlyReachable(): Boolean =
		currentBlock.notNullAnd(L2BasicBlock::currentlyReachable)

	override fun addInstruction(instruction: L2Instruction)
	{
		if (currentBlock.isNullOr { hasControlFlowAtEnd }) return
		// A contradiction already in the manifest means this position can't
		// be reached, so end the block instead of adding the instruction.
		if (currentManifest.hasImpossibleRestriction
			&& mode !is WithFixedRegisterMap)
		{
			addToCurrentBlock(impossibleCodeInstruction())
			return
		}

		// Actually emit the instruction.
		addToCurrentBlock(instruction)
		// The instruction may have uncovered a contradiction, showing that
		// the position after it can't be reached.  End the block at once, so
		// that nothing more is generated there, including, while generating
		// retroactively before an edge, the rest of whatever is being forced.
		if (currentManifest.hasImpossibleRestriction
			&& mode !is WithFixedRegisterMap
			&& !currentBlock!!.hasControlFlowAtEnd)
		{
			addToCurrentBlock(impossibleCodeInstruction())
		}
	}

	/**
	 * Clone the given instruction for this generator, give it a chance to force
	 * needed postponed instructions or do other setup, then write the clone to
	 * the current block.
	 *
	 * Adding an instruction that alters control flow gives each of its edges
	 * its own manifest, which can turn out to be impossible, showing that the
	 * edge can never be taken.  Such an edge must not reach a merge, where
	 * values would have to be produced along it.  So when generating by
	 * [semantic&#32;value][BySemanticValue], if every edge that decides the
	 * instruction's reachability is impossible, the instruction is replaced
	 * by impossible code.  Otherwise the instruction is retracted, and emits
	 * in its place a form without its impossible edges (see
	 * [L2ControlFlowInstruction.emitWithoutImpossibleEdges]).
	 *
	 * An edge is also impossible if it leads to one of the
	 * [knownImpossibleBlocks], which an [L2Regenerator] found impossible in
	 * the graph it regenerates.
	 *
	 * @param instruction
	 *   The [L2Instruction] to add.
	 */
	private fun addToCurrentBlock(instruction: L2Instruction)
	{
		val clone = instruction.cloneFor(this)
		val keep = clone.aboutToAdd(this)
		// Producing the instruction's inputs may have uncovered a
		// contradiction, ending the block with impossible code.
		if (!keep || currentBlock!!.hasControlFlowAtEnd) return
		val block = currentBlock!!
		val manifestBefore = when
		{
			mode == BySemanticValue
				&& !isGeneratingRetroactively
				&& clone.altersControlFlow
				&& clone.targetEdges.isNotEmpty()
				&& clone.targetEdges.none(L2PcOperand::isBackward) ->
				L2ValueManifest(currentManifest)
			else -> null
		}
		block.addInstruction(clone, currentManifest)
		manifestBefore ?: return
		val edges = clone.targetEdges
		val impossible = edges.filter { edge -> isImpossibleEdge(clone, edge) }
		if (impossible.isEmpty()) return
		// Retract the instruction, and add something else in its place.
		block.instructions().removeLast()
		clone.justRemoved()
		currentManifest = manifestBefore
		val deciding = clone.reachabilityDecidingEdges
		if (deciding.isNotEmpty() && deciding.all { it in impossible })
		{
			addInstruction(impossibleCodeInstruction())
			return
		}
		val possible = edges.filter { it !in impossible }
		if (clone is L2ConditionalJump && possible.size == 1)
		{
			// The other edges can never be taken, and the test writes nothing,
			// so what the remaining edge knows holds before the test too.
			assert(clone.writeOperands.isEmpty())
			currentManifest = L2ValueManifest(possible.single().manifest())
		}
		(clone as L2ControlFlowInstruction).run {
			emitWithoutImpossibleEdges(impossible)
		}
		// The replacement must end the block, and must not lead where only
		// an impossible edge led.
		assert(currentBlock.isNullOr { hasControlFlowAtEnd })
		currentBlock?.let { lastBlock ->
			val excludedTargets = impossible.mapToSet { it.targetBlock() } -
				possible.mapToSet { it.targetBlock() }
			assert(lastBlock.instructions().last().targetEdges.none {
				it.targetBlock() in excludedTargets
			})
		}
	}

	/**
	 * The blocks of the graph being generated that can't be reached, because
	 * the blocks of the graph being regenerated that they stand for can't be.
	 * An [L2Regenerator] records them before generating code, so that an edge
	 * leading to one is treated as impossible when its instruction is added
	 * (see [addToCurrentBlock]).
	 */
	val knownImpossibleBlocks = mutableSetOf<L2BasicBlock>()

	/**
	 * Answer whether the given [edge] of the given newly added [instruction]
	 * can never be taken, either because its manifest is contradictory, or
	 * because it leads to one of the [knownImpossibleBlocks].  An edge that
	 * leads to an [unreachable&#32;target][L2BasicBlock.isUnreachableTarget]
	 * is already known never to be taken, and kept anyway, so it is not
	 * considered.
	 *
	 * A known impossible block does not make an edge of an
	 * [L2_SAVE_ALL_AND_PC_TO_INT] or an [L2_CREATE_CONTINUATION] impossible.
	 * Their edges lead to code that runs only once a continuation has been
	 * built or resumed, so a contradiction found there says nothing about the
	 * instruction itself.
	 *
	 * @param instruction
	 *   The instruction that was just added.
	 * @param edge
	 *   One of its [targetEdges][L2Instruction.targetEdges].
	 * @return
	 *   Whether the edge can never be taken.
	 */
	private fun isImpossibleEdge(
		instruction: L2Instruction,
		edge: L2PcOperand
	): Boolean = !edge.targetBlock().isUnreachableTarget
		&& (edge.manifest().hasImpossibleRestriction
			|| (edge.targetBlock() in knownImpossibleBlocks
				&& instruction !is L2_SAVE_ALL_AND_PC_TO_INT
				&& instruction !is L2_CREATE_CONTINUATION))

	override fun <K : RegisterKind<K>> populateForRead(read: L2ReadOperand<K>)
	{
		val value = read.semanticValue()
		// Producing an earlier input may have uncovered a contradiction,
		// ending the block with impossible code.  Nothing more is produced.
		if (!currentlyReachable()) return
		if (!currentManifest.hasLiveSemanticValue(value, read.kind))
		{
			// The requested semantic value isn't defined yet.  Create a
			// suitable clone of the postponed instruction with all
			// not-yet-defined semantic values plugged into the write operand,
			// remove the original, and emit the clone.
			ensureDefinedOrEmitMove(value, read.kind)
			// Where producing it uncovered a contradiction, the block was
			// ended by impossible code instead.
			assert(currentManifest.hasLiveSemanticValue(value, read.kind)
				|| !currentlyReachable())
			{
				"$value (${read.kind}) is still not live after producing it " +
					"in '${currentBlock?.name()}' of $debugName; its " +
					"synonym is " +
					"${currentManifest.semanticValueToSynonymOrNull(value)}" +
					"; impossible: " +
					currentManifest.synonymsArray().filter {
						currentManifest.restrictionFor(it.pickSemanticValue())
							.isImpossible
					}
			}
		}
	}

	override fun jumpTo(
		targetBlock: L2BasicBlock,
		optionalName: String?)
	{
		+L2_JUMP(edgeTo(targetBlock, optionalName))
	}

	override fun compareAndBranchInt(
		comparator: NumericComparator,
		int1Reg: L2ReadIntOperand,
		int2Reg: L2ReadIntOperand,
		ifTrue: L2PcOperand,
		ifFalse: L2PcOperand
	): Unit = comparator.run {
		generateCompareAndBranchInt(int1Reg, int2Reg, ifTrue, ifFalse)
	}

	override fun compareAndBranchBoxed(
		comparator: NumericComparator,
		number1Reg: L2ReadBoxedOperand,
		number2Reg: L2ReadBoxedOperand,
		ifTrue: L2PcOperand,
		ifFalse: L2PcOperand
	): Unit = comparator.run {
		generateCompareAndBranchBoxed(number1Reg, number2Reg, ifTrue, ifFalse)
	}

	override fun jumpIfEqualsObjects(
		firstValue: L2ReadBoxedOperand,
		secondValue: L2ReadBoxedOperand,
		equalBlock: L2BasicBlock,
		unequalBlock: L2BasicBlock)
	{
		firstValue.constantOrNull?.let { constant ->
			jumpIfEqualsConstant(
				secondValue,
				constant,
				equalBlock,
				unequalBlock)
			return
		}
		secondValue.constantOrNull?.let { constant ->
			jumpIfEqualsConstant(
				firstValue,
				constant,
				equalBlock,
				unequalBlock)
			return
		}
		if (firstValue.restriction.intersection(secondValue.restriction)
				.isImpossible)
		{
			jumpTo(unequalBlock)
			return
		}
		if (currentManifest.semanticValueToSynonym(firstValue.semanticValue())
			== currentManifest.semanticValueToSynonym(
				secondValue.semanticValue()))
		{
			jumpTo(equalBlock)
			return
		}
		+L2_JUMP_IF_OBJECTS_EQUAL(
			firstValue, secondValue, edgeTo(equalBlock), edgeTo(unequalBlock))
	}

	override fun jumpIfEqualsConstant(
		readToTest: L2ReadBoxedOperand,
		constantValue: A_BasicObject,
		passBlock: L2BasicBlock,
		failBlock: L2BasicBlock)
	{
		val restriction = readToTest.restriction
		restriction.constantOrNull?.let { constant ->
			// The value is constant.  Always succeed or always fail.
			jumpTo(
				if (constant.equals(constantValue)) passBlock
				else failBlock)
			return
		}
		val valueSource = readToTest.definitionSkippingMoves(currentManifest)
		if (constantValue.isBoolean)
		{
			val constantBool = constantValue.equals(trueObject)
			when (valueSource)
			{
				is L2_RUN_INFALLIBLE_PRIMITIVE
					if valueSource.primitive.constant === P_Equality ->
				{
					val (read1, read2) = valueSource.arguments.elements
					// If either operand of P_Equality is a constant, recurse to
					// allow deeper replacement.
					var previousConstant = read1.constantOrNull
					var previousRegister = read2
					if (previousConstant === null)
					{
						previousConstant = read2.constantOrNull
						previousRegister = read1
					}
					if (previousConstant !== null)
					{
						// It's a comparison against a constant.  Recurse to
						// deal with comparing the result of a prior comparison
						// to some boolean.
						jumpIfEqualsConstant(
							previousRegister,
							previousConstant,
							if (constantBool) passBlock else failBlock,
							if (constantBool) failBlock else passBlock)
						return
					}
					// Neither value is a constant, but we can still do the
					// compare-and-branch without involving Avail booleans.
					jumpIfEqualsObjects(
						read1,
						read2,
						if (constantBool) passBlock else failBlock,
						if (constantBool) failBlock else passBlock)
					return
				}

				is L2_JUMP_IF_SUBTYPE ->
				{
					// Instance-of testing is done by extracting the type and
					// testing if it's a subtype.  See if the operand to the
					// is-subtype test is a get-type instruction.
					val firstTypeOperand = valueSource.firstType
					val secondTypeOperand = valueSource.seccondType
					val firstTypeSource = firstTypeOperand
						.definitionSkippingMoves(currentManifest)
					if (firstTypeSource is L2_GET_TYPE)
					{
						// There's a get-type followed by an is-subtype followed
						// by a compare-and-branch of the result against a
						// constant boolean.  Replace with a branch-if-kind.
						+L2_JUMP_IF_KIND_OF_OBJECT(
							firstTypeSource.value,
							secondTypeOperand,
							edgeTo(
								if (constantBool) passBlock
								else failBlock),
							edgeTo(
								if (constantBool) failBlock
								else passBlock))
						return
					}
					// Perform a branch-if-is-subtype-of instead of checking
					// whether the Avail boolean is true or false.
					+L2_JUMP_IF_SUBTYPE(
						firstTypeOperand,
						secondTypeOperand,
						edgeTo(if (constantBool) passBlock else failBlock),
						edgeTo(if (constantBool) failBlock else passBlock))
					return
				}
				// TODO MvG - We could check for other special cases here, like
				// numeric less-than.  For now, fall through to compare the
				// value against the constant.
			}
		}
		// Generate the general case.  In the pass case, flow through an
		// intermediate block that uses a move to a temp to F the constant
		// value to be visible in a register.
		val innerPass = L2BasicBlock("strengthen to constant")
		val constantValueStrong = constantValue as AvailObject
		if (constantValueStrong.isLong
			&& readToTest.restriction.containedByType(i64))
		{
			// The constant and the value both fit in a long.  Use the quicker
			// int register test, unboxing the value if needed.
			compareAndBranchInt(
				NumericComparator.Equal,
				readInt(readToTest.semanticValue(), failBlock, i64) {
					// It wasn't really a long, so it can't equal the constant.
					// We've already jumped to failBlock in that case, so we're
					// done rewriting the branch.
					return
				},
				unboxedIntConstant(constantValueStrong.extractLong),
				edgeTo(innerPass),
				edgeTo(failBlock))
		}
		else if (constantValueStrong.isCharacter
			&& readToTest.restriction.containedByType(Types.CHARACTER())
			&& valueSource is L2_CODEPOINT_TO_CHARACTER)
		{
			// Rather than compare characters, we have access to the codepoint
			// i32 that we can compare to the constant's codepoint instead.
			compareAndBranchInt(
				NumericComparator.Equal,
				valueSource.source,
				unboxedIntConstant(constantValueStrong.codePoint),
				edgeTo(innerPass),
				edgeTo(failBlock))
		}
		else
		{
			+L2_JUMP_IF_EQUALS_CONSTANT(
				readToTest,
				L2ConstantOperand(constantValue),
				edgeTo(innerPass),
				edgeTo(failBlock))
		}
		startBlock(innerPass)
		if (currentlyReachable())
		{
			val semanticConstant = constant(constantValue)
			if (!currentManifest.hasSemanticValue(semanticConstant))
			{
				move(readToTest.semanticValue(), setOf(semanticConstant))
			}
			jumpTo(passBlock)
		}
	}

	override fun jumpIfKindOfConstant(
		valueRead: L2ReadBoxedOperand,
		expectedType: A_Type,
		passedCheck: L2BasicBlock,
		failedCheck: L2BasicBlock)
	{
		// Check for special cases.
		val semanticValue = valueRead.semanticValue()
		val restriction = currentManifest.restrictionFor(semanticValue)
		if (restriction.containedByType(expectedType))
		{
			jumpTo(passedCheck)
			return
		}
		if (!restriction.intersectsType(expectedType))
		{
			jumpTo(failedCheck)
			return
		}
		// We can also know the value is in, say [1..4], but are being asked to
		// verify that it's in {1, 2, 3, 4}ᵀ, which has the same membership but
		// is strictly stronger.  Deal with contiguous integer ranges here.
		if (expectedType.isEnumeration && expectedType.isSubtypeOf(integers))
		{
			val values = expectedType.instances
			val low = values.minWithOrNull(numericComparator)!!
			val high = values.maxWithOrNull(numericComparator)!!
			if (high.minusCanDestroy(low, false).equalsInt(values.setSize - 1))
			{
				// There are N integer values in the set, and they range from
				// low to low + N - 1.  So they cover a contiguous range.
				if (restriction.type.isIntegerRangeType &&
					restriction.containedByType(inclusive(low, high)))
				{
					// The value is already known to be in range, so we can
					// strengthen it by the enumeration.
					currentManifest.intersectType(semanticValue, expectedType)
					jumpTo(passedCheck)
					return
				}
			}
		}
		// Trace back to the definition of the read's register, to see if it's a
		// function that's created in the current chunk.
		val rawFunction = determineRawFunction(valueRead)
		if (rawFunction !== null)
		{
			val exactKind = rawFunction.functionType()
			if (exactKind.isSubtypeOf(expectedType))
			{
				jumpTo(passedCheck)
				return
			}
			if (!expectedType.isEnumeration)
			{
				// Don't check for vacuous type intersection here.  We know the
				// exact kind, and it's specifically *not* a subtype of the
				// expectedType, which is also a kind (i.e., not an
				// enumeration).
				jumpTo(failedCheck)
				return
			}
		}
		if (restriction.containedByType(i64)
			&& jumpIfKindOfConstantByIntBounds(
				semanticValue, expectedType, passedCheck, failedCheck))
		{
			return
		}
		// We can't pin it down statically, so do the dynamic check.
		+L2_JUMP_IF_KIND_OF_OBJECT(
			valueRead,
			boxedConstant(expectedType),
			edgeTo(passedCheck),
			edgeTo(failedCheck))
	}

	/**
	 * The value of the given [L2SemanticValue] is known to be an [i64].  If
	 * its membership in the [expectedType] can be decided by comparing it
	 * with the bounds of an integer range, generate at most two such
	 * comparisons of its unboxed form, which are far cheaper than a type test
	 * of the boxed value, and answer `true`.  Otherwise generate nothing and
	 * answer `false`.
	 *
	 * The range is the span of the values that pass, which is the intersection
	 * of the [expectedType] with the value's restriction.  Comparing with its
	 * bounds decides membership exactly when every value within them that
	 * the restriction allows passes.  That holds when the passing values are
	 * contiguous, but also when the restriction is an enumeration whose
	 * passing values are not, so long as no failing value lies between them.
	 * A bound that the restriction already guarantees is not compared.
	 *
	 * Along the passing path, the value is narrowed to the [expectedType]
	 * itself, which may be stronger than the range: an enumeration of
	 * contiguous integers has the same instances as their range, but is a
	 * different, narrower type.
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] being tested, known to be an [i64].
	 * @param expectedType
	 *   The [A_Type] it is being tested against.
	 * @param passedCheck
	 *   Where to jump if the value is an instance of the [expectedType].
	 * @param failedCheck
	 *   Where to jump if it is not.
	 * @return
	 *   Whether the comparisons were generated, leaving the generator
	 *   unreachable.
	 */
	private fun jumpIfKindOfConstantByIntBounds(
		semanticValue: L2SemanticValue,
		expectedType: A_Type,
		passedCheck: L2BasicBlock,
		failedCheck: L2BasicBlock
	): Boolean
	{
		val knownType = currentManifest.restrictionFor(semanticValue).type
		val passingType = expectedType.typeIntersection(knownType)
		if (passingType.isBottom) return false
		val low = passingType.lowerBound
		val high = passingType.upperBound
		val span = inclusive(low, high)
		if (!knownType.typeIntersection(span).isSubtypeOf(passingType))
		{
			// Some value between the bounds would fail the test.
			return false
		}
		val passedBounds = L2BasicBlock("passed kind check by bounds")
		val needsLowCheck = knownType.lowerBound.lessThan(low)
		val needsHighCheck = high.lessThan(knownType.upperBound)
		if (needsLowCheck)
		{
			val lowBoundPassed =
				if (needsHighCheck) L2BasicBlock("low bound passed")
				else passedBounds
			compareAndBranchInt(
				NumericComparator.GreaterOrEqual,
				readIntNoFail(semanticValue),
				unboxedIntConstant(low.extractLong),
				edgeTo(lowBoundPassed),
				edgeTo(failedCheck))
			if (needsHighCheck) startBlock(lowBoundPassed)
		}
		if (needsHighCheck)
		{
			compareAndBranchInt(
				NumericComparator.LessOrEqual,
				readIntNoFail(semanticValue),
				unboxedIntConstant(high.extractLong),
				edgeTo(passedBounds),
				edgeTo(failedCheck))
		}
		if (!needsLowCheck && !needsHighCheck)
		{
			// The restriction is within the bounds, so every value passes.
			jumpTo(passedBounds)
		}
		startBlock(passedBounds)
		if (currentlyReachable())
		{
			currentManifest.intersectType(semanticValue, expectedType)
			jumpTo(passedCheck)
		}
		return true
	}

	/**
	 * Temporarily switch my state to generate code just prior to the control
	 * flow altering instruction leading to this edge.  Update the edge's
	 * manifest, under the assumption that the newly generated code and the
	 * (existing) final instruction of the block do not interfere in terms of
	 * the semantic values they populate and consume.
	 *
	 * The new code can uncover a contradiction latent in the edge's manifest,
	 * leaving it with an impossible restriction.  The block is then ended at
	 * once by the [impossibleCodeInstruction] (see [addInstruction]), and
	 * whatever the [body] still tries to add is ignored, so the body need not
	 * anticipate it.  Afterward, the edge is known never to be taken, and
	 * since it is the block's only successor, neither is any path through the
	 * block.  The instruction that led along the edge is removed, which
	 * removes the edge from its target's predecessors.  Unless the block is
	 * an entry point or a loop head, whose instructions other paths may rely
	 * on, its other instructions are all removed as well, except for a
	 * leading [entry point][L2Instruction.isEntryPoint], and the block is
	 * ended again by the [impossibleCodeInstruction].
	 *
	 * @param edge
	 *   The [L2PcOperand], the sole successor edge of its source block, before
	 *   which to generate code.
	 * @param comment
	 *   The optional text describing the generated code, or `null` to omit
	 *   the [L2_NOP]s that bracket it.
	 * @param body
	 *   What generates the code.
	 * @return
	 *   `true` if the edge survived, or `false` if it was removed because it
	 *   can never be taken.
	 */
	fun generateRetroactivelyBeforeEdge(
		edge: L2PcOperand,
		comment: String?,
		body: L2Generator.()->Unit
	): Boolean
	{
		assert(!isGeneratingRetroactively)
		assert(edge.sourceBlock().successorEdges().size == 1) {
			"Can't generate retroactively before an unsplit edge: " +
				edge.sourceBlock().successorEdges()
		}
		val sourceBlock = edge.sourceBlock()

		val savedManifest = currentManifest
		val savedBlock = currentBlock
		val savedFinalInstruction = sourceBlock.instructions().removeLast()
		currentManifest = edge.manifest()
		currentBlock = sourceBlock
		// Until the final instruction is put back or removed, the invariant
		// tying the blocks' successors to their predecessors is broken: the
		// edge is still among its target's predecessors, but the source block,
		// whose last instruction is no longer the one holding the edge, has no
		// successors.  Nothing consults the source block's successors during
		// that time.
		isGeneratingRetroactively = true

		currentManifest.check()
		comment?.let {
			addInstruction(L2_NOP("Start retroactive generation$it"))
		}
		try
		{
			body()
			assert(!currentBlock!!.hasControlFlowAtEnd
				|| currentManifest.hasImpossibleRestriction)
			comment?.let {
				addInstruction(L2_NOP("...End retroactive generation"))
			}
		}
		finally
		{
			isGeneratingRetroactively = false
		}
		currentManifest.check()
		val survived = !currentManifest.hasImpossibleRestriction
		if (survived)
		{
			// Put back the final instruction.
			sourceBlock.instructions().add(savedFinalInstruction)
		}
		else
		{
			// The edge can never be taken.  Removing the instruction that
			// led along it also removes the edge from its target.
			savedFinalInstruction.justRemoved()
			if (!sourceBlock.isIrremovable && !sourceBlock.isLoopHead)
			{
				// An entry point stays, since the edge that resumes a reified
				// continuation must still find one there.
				val instructions = sourceBlock.instructions()
				val kept =
					if (instructions.firstOrNull().notNullAnd { isEntryPoint })
						1
					else 0
				while (instructions.size > kept)
				{
					instructions.removeLast().justRemoved()
				}
			}
			sourceBlock.debugNote.appendLine(
				"Contradiction found before edge to " +
					"${edge.targetBlock().name()}; made impossible")
			addInstruction(impossibleCodeInstruction())
			assert(sourceBlock.hasControlFlowAtEnd)
		}
		currentManifest = savedManifest
		currentBlock = savedBlock
		return survived
	}

	override fun addContingentValue(contingentValue: A_ChunkDependable)
	{
		contingentValues =
			contingentValues.setWithElementCanDestroy(contingentValue, true)
	}

	override fun createChunk(
		code: A_RawFunction,
		inlinableGraph: L2ControlFlowGraph?
	): Chunk
	{
		assert(chunk === null)
		val instructions = mutableListOf<L2Instruction>()
		controlFlowGraph.generateOn(instructions)
		val registerCounter = RegisterCounter()
		instructions.forEach { instruction ->
			instruction.operands.forEach {
				it.dispatchOperand(registerCounter)
			}
		}
		val afterPrimitiveOffset =
			specialBlocks[AFTER_OPTIONAL_PRIMITIVE]!!.offset()
		assert(afterPrimitiveOffset >= 0)
		chunk = L2JVMChunk.allocate(
			code,
			afterPrimitiveOffset,
			instructions,
			controlFlowGraph,
			inlinableGraph,
			optimizationLevel,
			embeddingDepth,
			optimizationLevel.countdown < Long.MAX_VALUE,
			contingentValues)
		code.setStartingChunkAndReoptimizationCountdown(
			chunk!!, optimizationLevel.countdown)
		return chunk!!
	}

	override fun <K: RegisterKind<K>> forceTranslationForRead(
		semanticValue: L2SemanticValue,
		kind: K)
	{
		ensureDefinedOrEmitMove(semanticValue, kind)
	}

	override fun forceAllPostponedTranslationsExceptConstantMoves(
		omitConstantMoves: Boolean)
	{
		// Copy the collection of postponed instructions to visit.
		val initialInstructions =
			currentManifest.allPostponedInstructions().toList()
		initialInstructions.forEach { instructionEquivalence ->
			val synonym = instructionEquivalence.synonym
			val value = synonym.pickSemanticValue()
			// We're modifying postponedInstructions, so check if it's still
			// present.
			val kind = instructionEquivalence.kind
			currentManifest
				.postponedInstructionFor(value, kind.cast())
				?.let { postponed ->
					if (!omitConstantMoves
						|| postponed !is L2_MOVE_CONSTANT<*, *>)
					{
						forceTranslationForRead(value, kind.cast())
					}
			}
		}
		if (shouldSanityCheck)
		{
			currentManifest.allPostponedInstructions()
				.forEach { instructionEquivalence ->
					val instruction = instructionEquivalence.instruction
					assert(
						instruction is L2_MOVE<*> ||
							instruction is L2_MOVE_CONSTANT<*, *>)
			}
		}
	}

	override fun forcePostponedTranslationsBeforeEdge(
		edge: L2PcOperand,
		semanticValuesAndKinds:
			Iterable<Pair<L2SemanticValue, RegisterKind<*>>>
	): Boolean
	{
		assert(!isGeneratingRetroactively)
		assert(currentManifest.caresAboutSemanticValues)
		// Skip if we already have the value live.
		val filtered = semanticValuesAndKinds.filterNot { (sv, kind) ->
			edge.manifest().hasLiveSemanticValue(sv, kind.cast())
		}
		if (filtered.isEmpty()) return true
		val grouped = filtered
			.groupBy { (sv, _) -> edge.manifest().semanticValueToSynonym(sv) }
			.values
		val groupedFormatted = grouped.joinToString(",\n\t", ":\n\t") {
			group -> group.joinToString()
		}
		return generateRetroactivelyBeforeEdge(
			edge, groupedFormatted
		) {
			for ((sv, kind) in filtered)
			{
				// If an impossible restriction was uncovered while generating
				// in the predecessor block, the block has been ended, and the
				// edge can never be taken.  Stop forcing.  The edge is
				// removed, and the merge starts over with the edges that
				// remain, and with whatever has already been generated in
				// their predecessors.
				if (!currentlyReachable()) break
				// Recheck, in case a previous generated instruction populated
				// the semantic value.  Note that the edge's manifest is current
				// here.
				if (!currentManifest.hasLiveSemanticValue(sv, kind.cast()))
					forceTranslationForRead(sv, kind.cast())
			}
		}
	}

	override fun splitEdge(edge: L2PcOperand)
	{
		assert(edge.instructionHasBeenEmitted)
		// Don't split if the edge is just a jump target.
		when (edge.sourceBlock().instructions().last())
		{
			is L2_JUMP -> return
			is L2_JUMP_BACK -> return
		}

		currentManifest.check()
		edge.manifest().check()

		// Capture where this edge originated.
		val originalSourceInstruction = edge.instruction
		val originalSourceBlock = originalSourceInstruction.basicBlock()
		val originalTargetBlock = edge.targetBlock()

		// Create a new intermediary block that initially just contains a jump
		// to itself.
		val newBlock = L2BasicBlock(
			"edge-split ${nextUnique()} to ${originalTargetBlock.name()}",
			originalTargetBlock.zone,
			isCold = originalTargetBlock.isCold)
		newBlock.postPhiData = edge.manifest().extractPostPhiData()
		newBlock.enclosingLoopHeads = originalSourceBlock.enclosingLoopHeads
		var prototypeJump = L2_JUMP(
			L2PcOperand(newBlock, false, null, edge.optionalName)
		).cloneFor(this, newBlock) as L2_JUMP
		prototypeJump.target.setManifestToCloneOf(edge.manifest())
		newBlock.insertInstruction(0, prototypeJump)
		val jump = newBlock.instructions()[0] as L2_JUMP
		val jumpEdge = jump.target

		// Add the newBlock somewhere that looks sensible for debugging,
		// although we'll order the blocks later.
		val blocks = controlFlowGraph.basicBlockOrder
		blocks.add(blocks.indexOf(originalSourceBlock) + 1, newBlock)

		// At this point, nothing previously in the graph has been modified:
		//
		// ```A --e1-> C```
		//
		// plus block B, not yet in the graph, containing a jump to itself with
		// a copy of e1's manifest.
		//
		// ```B --e2-> B (a loop)```
		//
		// Now swap edge's target field with jumpEdge's target field, to get:
		//
		// ```A --e2-> B --e1-> C```
		//
		// Note how e1->C and e2->B are unaffected.  We just have to switch
		// the operands in the two instructions (the one ending A,
		// originalSourceInstruction, and the one ending B, jump).  This also
		// adjusts the L2PcOperands' instruction backpointers.
		jump.replaceEdgeWith(jumpEdge, edge)
		originalSourceInstruction.replaceEdgeWith(edge, jumpEdge)

		// Now make sure we did it all correctly.  Start with the new edge.
		assert(jumpEdge.sourceBlock() === originalSourceBlock)
		assert(jumpEdge.targetBlock() === newBlock)
		assert(jumpEdge in originalSourceBlock.successorEdges())
		assert(jumpEdge in newBlock.predecessorEdges())
		assert(jumpEdge.instruction.basicBlock() === originalSourceBlock)
		assert(jumpEdge in
			originalSourceBlock.instructions().last().targetEdges)
		// Now check the original edge, which should lead from the newBlock to
		// the originalTargetBlock.
		assert(edge.sourceBlock() === newBlock)
		assert(edge.targetBlock() === originalTargetBlock)
		assert(edge in newBlock.successorEdges())
		assert(edge in originalTargetBlock.predecessorEdges())
		assert(edge.instruction.basicBlock() === newBlock)
		assert(edge in newBlock.instructions().last().targetEdges)
		//
		jumpEdge.manifest().check()
		edge.manifest().check()
	}

	override fun visualize(
		generator: L2Generator?,
		focusValue: L2SemanticValue?)
	{
		controlFlowGraph.visualize(generator ?: this, focusValue)
	}

	override fun simplyVisualize(
		generator: L2Generator?,
		focusValue: L2SemanticValue?)
	{
		controlFlowGraph.simplyVisualize(generator ?: this, focusValue)
	}

	/**
	 * A class for finding the highest numbered register of each time.
	 */
	class RegisterCounter : L2OperandDispatcher
	{
		/** The highest numbered boxed register encountered so far. */
		private var objectMax = -1

		/** The highest numbered int register encountered so far. */
		private var intMax = -1

		/** The highest numbered float register encountered so far. */
		private var floatMax = -1

		override fun doOperand(operand: L2CommentOperand) = Unit

		override fun doOperand(operand: L2ConstantOperand) = Unit

		override fun doOperand(operand: L2IntImmediateOperand) = Unit

		override fun doOperand(operand: L2FloatImmediateOperand) = Unit

		override fun doOperand(operand: L2ArbitraryConstantOperand<*>) = Unit

		override fun doOperand(operand: L2PcOperand) = Unit

		override fun doOperand(operand: L2ReadIntOperand)
		{
			intMax = intMax.coerceAtLeast(operand.finalIndex())
		}

		override fun doOperand(operand: L2ReadFloatOperand)
		{
			floatMax = floatMax.coerceAtLeast(operand.finalIndex())
		}

		override fun doOperand(operand: L2ReadBoxedOperand)
		{
			objectMax = objectMax.coerceAtLeast(operand.finalIndex())
		}

		override fun doOperand(operand: L2ReadBoxedVectorOperand)
		{
			operand.elements.forEach(::doOperand)
		}

		override fun doOperand(operand: L2ReadIntVectorOperand)
		{
			operand.elements.forEach(::doOperand)
		}

		override fun doOperand(operand: L2ReadFloatVectorOperand)
		{
			operand.elements.forEach(::doOperand)
		}

		override fun doOperand(operand: L2ReadMixedVectorOperand)
		{
			operand.elements.forEach { it.dispatchOperand(this) }
		}

		override fun doOperand(operand: L2WriteIntOperand)
		{
			intMax = intMax.coerceAtLeast(operand.finalIndex())
		}

		override fun doOperand(operand: L2WriteFloatOperand)
		{
			floatMax = floatMax.coerceAtLeast(operand.finalIndex())
		}

		override fun doOperand(operand: L2WriteBoxedOperand)
		{
			objectMax = objectMax.coerceAtLeast(operand.finalIndex())
		}

		override fun doOperand(operand: L2WriteBoxedVectorOperand)
		{
			operand.elements.forEach(::doOperand)
		}

		override fun doOperand(operand: L2PcVectorOperand) = Unit
	}

	companion object
	{
		/**
		 * The names of the raw functions whose generators [trace], or `null`
		 * if none do.
		 */
		@Volatile
		var traceCodeNames: Regex? = null

		/**
		 * Don't inline dispatch logic if there are more than this many possible
		 * implementations at a call site.  This may seem so small that it
		 * precludes many fruitful opportunities, but code splitting should help
		 * eliminate all but a few possibilities at many call sites.
		 *
		 * TODO - Once we start tracking actual lookup results per call site,
		 *  we can decrease this.
		 */
		const val maxPolymorphismToInlineDispatch = 50

		/**
		 * Use a series of instance equality checks if we're doing type testing
		 * for method dispatch code and the type is a non-meta enumeration with
		 * at most this number of instances.  Otherwise do a type test.
		 */
		const val maxExpandedEqualityChecks = 3

		/**
		 * Whether variable elision is enabled, which lets a local variable
		 * that nothing else can access live in its frame slot rather than in
		 * a variable, so that the variable's creation can be postponed and
		 * frozen (see `doc/Optimization/Level_Two/Variable_elision.md`).
		 */
		const val enableVariableElision = true

		/**
		 * Create an [L2PcOperand] leading to the given [L2BasicBlock].
		 *
		 * @param targetBlock
		 *   The target [L2BasicBlock].
		 * @param optionalName
		 *   An optional name for this edge.  If omitted or null, the name that
		 *   will be presented for this edge will depend on the
		 *   [L2Instruction]'s list of [L2NamedOperandType]s, generated from
		 *   that subclass's var field declarations that use a subtype of
		 *   [L2Operand].
		 * @return
		 *   The new [L2PcOperand].
		 */
		fun edgeTo(
			targetBlock: L2BasicBlock,
			optionalName: String? = null
		): L2PcOperand
		{
			// Only back-edges may reach a block that has already been
			// generated.
			assert(targetBlock.instructions().isEmpty())
			return L2PcOperand(targetBlock, false, optionalName = optionalName)
		}

		/**
		 * Create an [L2PcOperand] leading to the given [L2BasicBlock], which
		 * must be [L2BasicBlock.isLoopHead].  The [L2_JUMP_BACK] that uses it
		 * decides what information propagates across it.
		 *
		 * @param targetBlock
		 *   The target [L2BasicBlock].
		 * @return
		 *   The new [L2PcOperand].
		 */
		fun backEdgeTo(targetBlock: L2BasicBlock): L2PcOperand
		{
			assert(targetBlock.isLoopHead)
			return L2PcOperand(targetBlock, true)
		}

		/**
		 * Statistics about final chunk generation from the optimized
		 * [L2ControlFlowGraph].
		 */
		val finalGenerationStat = Statistic(
			L2_OPTIMIZATION_TIME, "Final chunk generation")
	}
}
