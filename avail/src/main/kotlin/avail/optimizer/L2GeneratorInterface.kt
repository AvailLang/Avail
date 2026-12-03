/*
 * L2GeneratorInterface.kt
 * Copyright © 1993-2024, The Avail Foundation, LLC.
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

package avail.optimizer

import avail.descriptor.representation.A_BasicObject
import avail.descriptor.representation.A_ChunkDependable
import avail.descriptor.representation.A_Function
import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.A_RawFunction.Companion.declarationNames
import avail.descriptor.representation.A_RawFunction.Companion.numArgs
import avail.descriptor.representation.A_RawFunction.Companion.numOuters
import avail.descriptor.representation.A_RawFunction.Companion.outerTypeAt
import avail.descriptor.representation.A_String.Companion.asNativeString
import avail.descriptor.representation.A_Tuple.Companion.tupleAt
import avail.descriptor.representation.A_Tuple.Companion.tupleSize
import avail.descriptor.representation.A_Type
import avail.descriptor.representation.A_Type.Companion.argsTupleType
import avail.descriptor.representation.A_Type.Companion.typeAtIndex
import avail.descriptor.representation.AvailObject
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.i32
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.i64
import avail.interpreter.execution.Interpreter
import avail.interpreter.levelTwo.L2Chunk
import avail.interpreter.levelTwo.L2Instruction
import avail.interpreter.levelTwo.operand.L2CommentOperand
import avail.interpreter.levelTwo.operand.L2IntImmediateOperand
import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedVectorOperand
import avail.interpreter.levelTwo.operand.L2ReadFloatOperand
import avail.interpreter.levelTwo.operand.L2ReadIntOperand
import avail.interpreter.levelTwo.operand.L2ReadOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedVectorOperand
import avail.interpreter.levelTwo.operand.L2WriteIntOperand
import avail.interpreter.levelTwo.operand.L2WriteOperand
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.i32Restriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType
import avail.interpreter.levelTwo.operand.TypeRestriction.RestrictionFlagEncoding.IMMUTABLE_FLAG
import avail.interpreter.levelTwo.operation.L2_CREATE_CONTINUATION
import avail.interpreter.levelTwo.operation.L2_EXIT_FREEZE
import avail.interpreter.levelTwo.operation.L2_IMPOSSIBLE_CODE
import avail.interpreter.levelTwo.operation.L2_IMPOSSIBLE_CODE_CONTINUING_FOR_NOW
import avail.interpreter.levelTwo.operation.L2_INVOKE
import avail.interpreter.levelTwo.operation.L2_JUMP
import avail.interpreter.levelTwo.operation.L2_JUMP_BACK
import avail.interpreter.levelTwo.operation.L2_JUMP_IF_KIND_OF_OBJECT
import avail.interpreter.levelTwo.operation.L2_MOVE
import avail.interpreter.levelTwo.operation.L2_MOVE_CONSTANT
import avail.interpreter.levelTwo.operation.L2_MOVE_OUTER_VARIABLE
import avail.interpreter.levelTwo.operation.L2_PHI
import avail.interpreter.levelTwo.operation.L2_STRIP_MANIFEST
import avail.interpreter.levelTwo.operation.L2_UNREACHABLE_CODE
import avail.interpreter.levelTwo.operation.NumericComparator
import avail.interpreter.levelTwo.operation.tuples.L2_TUPLE_AT_CONSTANT
import avail.interpreter.levelTwo.register.BOXED_KIND
import avail.interpreter.levelTwo.register.FLOAT_KIND
import avail.interpreter.levelTwo.register.INTEGER_KIND
import avail.interpreter.levelTwo.register.L2BoxedRegister
import avail.interpreter.levelTwo.register.L2FloatRegister
import avail.interpreter.levelTwo.register.L2IntRegister
import avail.interpreter.levelTwo.register.L2Register
import avail.interpreter.levelTwo.register.RegisterKind
import avail.interpreter.primitive.Foldable
import avail.interpreter.primitive.Primitive
import avail.interpreter.primitive.controlflow.P_RestartContinuationWithArguments
import avail.interpreter.primitive.functions.P_CloseFunction
import avail.interpreter.primitive.tuples.P_CreateTuple
import avail.optimizer.L2ControlFlowGraph.Zone
import avail.optimizer.L2Generator.Companion.backEdgeTo
import avail.optimizer.L2Generator.Companion.edgeTo
import avail.optimizer.L2GeneratorInterface.SpecialBlock.RESTART_LOOP_HEAD
import avail.optimizer.L2Optimizer.GenerationMode
import avail.optimizer.L2Optimizer.GenerationMode.ByRegister
import avail.optimizer.L2Optimizer.GenerationMode.BySemanticValue
import avail.optimizer.manifest.L2ValueManifest
import avail.optimizer.reoptimizer.L2Inliner
import avail.optimizer.reoptimizer.L2Regenerator
import avail.optimizer.values.Frame
import avail.optimizer.values.L2SemanticValue
import avail.utility.cast
import avail.utility.notNullAnd
import avail.utility.structures.EnumMap

/**
 * The interface for objects that can act as the target of L2 code generation.
 */
interface L2GeneratorInterface : L2Visualizable
{
	/**
	 * The amount of [effort][OptimizationLevel] to apply to the current
	 * optimization attempt.
	 */
	val optimizationLevel: OptimizationLevel

	/**
	 * Declare [toString] in this interface so implementers will redirect to the
	 * version in [L2Generator].
	 */
	override fun toString(): String

	/**
	 * By default we automatically generate phi instructions.  In later
	 * optimization passes, the [L2ControlFlowGraph] is held together by
	 * [L2Register]s instead of [L2SemanticValue]s, so at some phase we switch
	 * this from [BySemanticValue] to [ByRegister] in the [L2Regenerator]
	 * subclass.
	 */
	val mode: GenerationMode

	/** The topmost [Frame] for translation. */
	val topFrame: Frame

	/**
	 * An enumeration of symbolic names of key blocks of the
	 * [L2ControlFlowGraph]. These are associated with optional [L2BasicBlock]s
	 * within the generator's [specialBlocks].
	 */
	enum class SpecialBlock
	{
		/**
		 * The initial block of the control flow graph, which is where the
		 * control flow implicitly starts when the [A_Function] underlying the
		 * [L2Chunk] is ultimately invoked.
		 */
		START,

		/** The block at which to resume execution after a failed primitive. */
		AFTER_OPTIONAL_PRIMITIVE,

		/**
		 * The head of the loop formed when a
		 * [P_RestartContinuationWithArguments] is invoked on a label created
		 * for the current frame.
		 */
		RESTART_LOOP_HEAD
	}

	/**
	 * An [EnumMap] from symbolic [SpecialBlock] to optional [L2BasicBlock].
	 */
	val specialBlocks: EnumMap<SpecialBlock, L2BasicBlock>

	/**
	 * Answer the next value from the unique counter.  This is only used to
	 * distinguish registers for visual debugging.
	 *
	 * @return
	 *   An [Int].
	 */
	fun nextUnique(): Int

	/**
	 * Use this [L2ValueManifest] to track which [L2Register] holds which
	 * [L2SemanticValue] at the current code generation point.
	 */
	val currentManifest: L2ValueManifest

	/**
	 * An indicator that retroactive generation (prior to a generated edge) is
	 * currently taking place.
	 */
	var isGeneratingRetroactively: Boolean

	/**
	 * Create an [L2BasicBlock], and mark it as used for reification.
	 *
	 * @param name
	 *   The name of the new block.
	 * @param zone
	 *   The [L2ControlFlowGraph.Zone] (or `null`) into which to group this
	 *   block in the [L2ControlFlowGraphVisualizer].
	 * @param isCold
	 *   Whether the block should be considered part of a "cold" path, and not
	 *   worth performing code splitting to optimize paths that lead only to it
	 *   and other cold blocks.
	 * @return
	 *   The new block.
	 */
	fun createBasicBlock(
		name: String,
		zone: Zone? = null,
		isCold: Boolean = false
	): L2BasicBlock

	/**
	 * Answer the restriction for the given [L2SemanticValue] at the current
	 * code generation position.
	 */
	fun restrictionFor(semanticValue: L2SemanticValue): TypeRestriction

	/**
	 * Answer this read's restriction in the current manifest.
	 *
	 * @return
	 *   The [TypeRestriction] of the [L2ReadOperand] in this manifest.
	 */
	val L2ReadOperand<*>.restriction: TypeRestriction
		get() = currentManifest.restrictionFor(this)

	/**
	 * Answer this read's restriction's bounding type in the current manifest.
	 *
	 * @return
	 *   The [A_Type] that constrains this read.
	 */
	val L2ReadOperand<*>.type: A_Type
		get() = currentManifest.restrictionFor(this).type

	/**
	 * Answer this read's restriction's constant value (i.e., the exact value
	 * that this read is guaranteed to produce), within this manifest, or `null`
	 * if such a constraint is not available.
	 *
	 * @return
	 *   The exact [AvailObject] that's known to be in this register, or else
	 *   `null`.
	 */
	val L2ReadOperand<*>.constantOrNull: AvailObject?
		get() = semanticValue().constant ?: restriction.constantOrNull

	/**
	 * Add an [L2Instruction].
	 *
	 * @param instruction
	 *   The instruction to add.
	 */
	fun addInstruction(instruction: L2Instruction)

	/**
	 * A convenience operation.  When an [L2GeneratorInterface] is in scope as a
	 * receiver, the unary "+" will add a provided instruction, perhaps
	 * postponing it, but still updating the manifest.
	 */
	operator fun L2Instruction.unaryPlus()
	{
		assert(this !is L2_PHI<*>)
		if (!canBePostponed(currentManifest) || mode != BySemanticValue)
		{
			addInstruction(this)
			return
		}
		postponeInstruction(this@L2GeneratorInterface)
	}

	/** Add an instruction that should not be reachable at runtime. */
	fun addUnreachableCode()

	/**
	 * Create a new [L2SemanticValue] to use as a temporary value.
	 *
	 * @param name
	 *   The optional name to describe the purpose of the temp.
	 */
	fun newTemp(name: String?): L2SemanticValue

	/**
	 * Place the source and targets in the same synonym if they're not already.
	 *
	 * @param sourceSemanticValue
	 *   Which [L2SemanticValue] to read.
	 * @param targetSemanticValues
	 *   Which [L2SemanticValue]s will have the same value as the source
	 *   semantic value.
	 */
	fun move(
		sourceSemanticValue: L2SemanticValue,
		targetSemanticValues: Iterable<L2SemanticValue>)


	/**
	 * Ensure the [targetSemanticValues] will get the specified constant value
	 * moved to them.
	 *
	 * @param constant
	 *   The [A_BasicObject] to move as a constant.
	 * @param targetSemanticValues
	 *   Which [L2SemanticValue]s will be assigned the constant.
	 */
	fun moveConstant(
		constant: A_BasicObject,
		targetSemanticValues: Iterable<L2SemanticValue>)

	/**
	 * Ensure the [targetSemanticValues] will get the specified constant integer
	 * moved to them.
	 *
	 * @param integer
	 *   The [Int] to move as a constant.
	 * @param targetSemanticValues
	 *   Which [L2SemanticValue]s will be assigned the constant.
	 */
	fun moveConstant(
		integer: Int,
		targetSemanticValues: Iterable<L2SemanticValue>)

	/**
	 * Cause a tuple to be constructed from the given [L2ReadBoxedOperand]s.
	 * A tuple of constants is a constant.  Any other tuple is named by its
	 * assembly from the elements' values, an invocation of [P_CreateTuple],
	 * which is built only where something reads the tuple.
	 *
	 * @param elements
	 *   The [L2ReadBoxedOperand] that supply the elements of the tuple.
	 * @return
	 *   An [L2ReadBoxedOperand] that will contain the tuple.
	 */
	fun createTuple(elements: List<L2ReadBoxedOperand>): L2ReadBoxedOperand

	/**
	 * Allocate a new [L2IntRegister].  Answer an [L2WriteIntOperand] that
	 * writes to it as the given [L2SemanticValue]s, restricted with the given
	 * [TypeRestriction].
	 *
	 * @param semanticValues
	 *   The [L2SemanticValue]s to write.
	 * @param restriction
	 *   The initial [TypeRestriction] for the new write.
	 * @return
	 *   The new unboxed int write operand.
	 */
	fun intWrite(
		semanticValues: Set<L2SemanticValue>,
		restriction: TypeRestriction,
		forceRegister: L2Register<INTEGER_KIND>? = null
	): L2WriteIntOperand

	/**
	 * Allocate a new [L2IntRegister].  Answer an [L2WriteIntOperand] that
	 * writes to it as a new temporary [L2SemanticValue], restricting it with
	 * the given [TypeRestriction].
	 *
	 * @param name
	 *   An optional short name that describes the purpose of this temp.  It
	 *   does not need to be unique.
	 * @param restriction
	 *   The initial [TypeRestriction] for the new operand.
	 * @return
	 *   The new unboxed int write operand.
	 */
	fun intWriteTemp(
		name: String?,
		restriction: TypeRestriction
	): L2WriteIntOperand

	/**
	 * An instruction is being forced, and this is one of its reads.  Ensure any
	 * postponed instructions needed to populate it (recursively) are also
	 * forced.
	 *
	 * @param read
	 *   The [L2ReadOperand] whose [L2SemanticValue] needs to be populaated by
	 *   forcing a postponed instruction.
	 */
	fun <K : RegisterKind<K>> populateForRead(read: L2ReadOperand<K>)

	/**
	 * Emit an instruction to jump to the specified [L2BasicBlock].
	 *
	 * @param targetBlock
	 *   The target [L2BasicBlock].
	 * @param optionalName
	 *   An optional name to display for the edge for presenting in graphs, if
	 *   the branching operation's name for that edge isn't informative.
	 */
	fun jumpTo(
		targetBlock: L2BasicBlock,
		optionalName: String? = null
	)

	/**
	 * Whether every [L2_CREATE_CONTINUATION] generated here must have a freeze
	 * subgraph, even when no variable creation is postponed past it.  It
	 * must while a callee's graph is being embedded, since freezing any of
	 * the callee's continuations must also build the frames of the calls
	 * inlined around it (doc/Optimization/Level_Two/Variable_elision.md
	 * §Freezing).
	 */
	val freezesBuildEnclosingFrames: Boolean get() = false

	/**
	 * Generate the end of a freeze subgraph.  Ordinarily this is an
	 * [L2_EXIT_FREEZE], but while a callee's graph is being embedded, it is a
	 * jump to the call site's freeze block, which builds the caller's frame,
	 * slides it beneath the frames built so far, and ends the same way.
	 */
	fun exitFreeze()
	{
		addInstruction(L2_EXIT_FREEZE())
	}

	/**
	 * Generate code to move the given constant into a boxed register, if it's
	 * not already known to be in a boxed register.  Answer an
	 * [L2ReadBoxedOperand] to retrieve this value.
	 *
	 * @param value
	 *   The constant value to write to a register.
	 * @return
	 *   The [L2ReadBoxedOperand] that retrieves the value.
	 */
	fun boxedConstant(value: A_BasicObject): L2ReadBoxedOperand

	/**
	 * Generate code to move the given [Long] constant into an
	 * [L2IntRegister], if it's not already known to be in such a register.
	 * Answer an [L2ReadIntOperand] to retrieve this value.
	 *
	 * @param value
	 *   The constant [Long] to write to an [L2IntRegister].
	 * @return
	 *   The [L2ReadIntOperand] that retrieves the value.
	 */
	fun unboxedIntConstant(value: Long): L2ReadIntOperand

	/**
	 * Generate code to move the given [Int] constant into an [L2IntRegister].
	 * See the [Long] variant.
	 *
	 * @param value
	 *   The constant [Int] to write to an [L2IntRegister].
	 * @return
	 *   The [L2ReadIntOperand] that retrieves the value.
	 */
	fun unboxedIntConstant(value: Int): L2ReadIntOperand =
		unboxedIntConstant(value.toLong())

	/**
	 * Generate code to move the given [Double] constant into an
	 * [L2FloatRegister], if it's not already known to be in such a register.
	 * Answer an [L2ReadFloatOperand] to retrieve this value.
	 *
	 * @param value
	 *   The constant [Double] to write to an [L2FloatRegister].
	 * @return
	 *   The [L2ReadFloatOperand] that retrieves the value.
	 */
	fun unboxedFloatConstant(value: Double): L2ReadFloatOperand

	/**
	 * Populate the [L2SemanticValue] if it isn't already.  Handle it already
	 * being populated, being a postponed value in a synonym that has at least
	 * one value with a definition, being a constant, being output from a
	 * postponed instruction, or being a [BOXED_KIND] where an [INTEGER_KIND] or
	 * [FLOAT_KIND] is available.
	 *
	 * This method *must* populate the semantic value into a register (if it's
	 * not already available in one) before returning.
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to ensure is populated.
	 */
	fun <K: RegisterKind<K>> ensureDefinedOrEmitMove(
		semanticValue: L2SemanticValue,
		kind: K
	): Unit

	/**
	 * Answer an [L2ReadBoxedOperand] for the given [L2SemanticValue],
	 * generating code to transform it as necessary.
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to read.
	 * @return
	 *   A suitable [L2ReadBoxedOperand] that captures the current
	 *   [TypeRestriction] for the semantic value.
	 */
	fun readBoxed(
		semanticValue: L2SemanticValue
	): L2ReadBoxedOperand

	/**
	 * Return an [L2ReadIntOperand] for the given [L2SemanticValue]. The
	 * [TypeRestriction] to the range that the caller requires, at most an
	 * [i64], must have been proven by the VM.  If the semantic value only has
	 * a boxed form, generate code to unbox it.
	 *
	 * In any case, the generation position after this call is along the
	 * success path.  This may itself be unreachable in the event that the
	 * unboxing will *always* fail.
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to read as an unboxed int.
	 * @return
	 *   The unboxed [L2ReadIntOperand], with this generator set to the success
	 *   path.
	 */
	fun readIntInternal(
		semanticValue: L2SemanticValue
	): L2ReadOperand<INTEGER_KIND>

	/**
	 * Return an [L2ReadIntOperand] for the given [L2SemanticValue]. The
	 * [TypeRestriction] must have been proven by the VM.  If the semantic value
	 * only has a boxed form, generate code to unbox it.
	 *
	 * If the unboxing could fail due to the [TypeRestriction] not guaranteeing
	 * an [i32], please use the [readInt] generation method instead.
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to read as an unboxed int.
	 * @param optionalRestriction
	 *   A [TypeRestriction] which is guaranteed for this read.
	 * @return
	 *   The unboxed [L2ReadIntOperand].
	 */
	fun readIntNoFail(
		semanticValue: L2SemanticValue,
		optionalRestriction: TypeRestriction = i32Restriction
	): L2ReadIntOperand

	/**
	 * Allocate a new [L2BoxedRegister].  Answer an [L2WriteBoxedOperand] that
	 * writes to it as the given [L2SemanticValue]s, restricting it with the
	 * given [TypeRestriction].
	 *
	 * @param semanticValues
	 *   The [L2SemanticValue]s to write.
	 * @param restriction
	 *   The initial [TypeRestriction] for the new write.
	 * @return
	 *   The new boxed write operand.
	 */
	fun boxedWrite(
		semanticValues: Set<L2SemanticValue>,
		restriction: TypeRestriction
	): L2WriteBoxedOperand

	/**
	 * Allocate a new [L2BoxedRegister].  Answer an [L2WriteBoxedOperand] that
	 * writes to it as the given [L2SemanticValue], restricting it with the
	 * given [TypeRestriction].
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to write.
	 * @param restriction
	 *   The initial [TypeRestriction] for the new write.
	 * @return
	 *   The new boxed write operand.
	 */
	fun boxedWrite(
		semanticValue: L2SemanticValue,
		restriction: TypeRestriction
	): L2WriteBoxedOperand

	/**
	 * Given an [L2WriteBoxedOperand], produce an [L2ReadBoxedOperand] of the
	 * same value, but with the current manifest's [TypeRestriction] applied.
	 *
	 * @param write
	 *   The [L2WriteBoxedOperand] for which to generate a read.
	 * @return
	 *   The [L2ReadBoxedOperand] that reads the value.
	 */
	fun readBoxed(write: L2WriteOperand<BOXED_KIND>): L2ReadBoxedOperand =
		readBoxed(write.pickSemanticValue()).also { read ->
			write.registerIfKnown()?.let(read::setRegister)
		}

	/**
	 * Allocate a new [L2BoxedRegister].  Answer an [L2WriteBoxedOperand] that
	 * writes to it as a new temporary [L2SemanticValue], restricting it with
	 * the given [TypeRestriction].
	 *
	 * @param name
	 *   An optional short name that describes the purpose of this temp.  It
	 *   does not need to be unique.
	 * @param restriction
	 *   The initial [TypeRestriction] for the new operand.
	 * @return
	 *   The new boxed write operand.
	 */
	fun boxedWriteTemp(
		name: String?,
		restriction: TypeRestriction
	): L2WriteBoxedOperand

	/**
	 * Return an [L2ReadFloatOperand] for the given [L2SemanticValue].
	 * The [TypeRestriction] *must* have been proven by the VM.  If the semantic
	 * value only has a boxed form, generate code to unbox it.
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to read as an unboxed double.
	 * @return
	 *   The unboxed [L2ReadFloatOperand].
	 */
	fun readFloatNoFail(
		semanticValue: L2SemanticValue
	): L2ReadFloatOperand

	/**
	 * Attempt to read the given [L2SemanticValue], answering a suitable
	 * [L2ReadOperand] with the given [RegisterKind].  If the requested
	 * [semanticValue] is not present in the [currentManifest] for that kind,
	 * but an equivalent semantic value is present, [L2_MOVE] it into the
	 * specified [semanticValue].  If no equivalent semantic value is present,
	 * answer `null`.
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to ensure is populated, if possible.
	 * @param kind
	 *   The [RegisterKind] for the value to be read.
	 * @return
	 *   An [L2ReadOperand] that reads the request [semanticValue], or `null` if
	 *   it cannot be arronged to be present with only a move.
	 */
	fun <K: RegisterKind<K>> readIfAvailable(
		semanticValue: L2SemanticValue,
		kind: K
	): L2ReadOperand<K>?

	/**
	 * Answer the current [L2BasicBlock] being generated, or `null` if none.
	 *
	 * @return
	 *   The current [L2BasicBlock] or `null`.
	 */
	fun currentBlockOrNull(): L2BasicBlock?

	/**
	 * Answer the current [L2BasicBlock] being generated.
	 *
	 * @return
	 *   The current [L2BasicBlock].
	 */
	fun currentBlock(): L2BasicBlock = currentBlockOrNull()!!

	/**
	 * Stop generating code in the current [L2BasicBlock], which lost every
	 * predecessor while it was being started, because each was found never to
	 * be taken (see [L2ValueManifest.populateForMerge]).  Afterward there is
	 * no current block, so nothing is generated until the next block is
	 * started.  The abandoned block is unreachable, and is removed as dead
	 * code.
	 */
	fun abandonCurrentBlock()

	/**
	 * Start code regeneration for the given [L2BasicBlock].  This is not a loop
	 * head, so ensure all predecessor blocks have already finished generation.
	 *
	 * If [mode] is [BySemanticValue] (the default), reconcile the live
	 * [L2SemanticValue]s and how they're grouped into [L2Synonym]s in each
	 * predecessor edge, creating [L2_PHI]s as needed.
	 *
	 * @param block
	 *   The [L2BasicBlock] beginning its code generation.
	 * @param regenerator
	 *   The optional [L2Regenerator] being written to, if available.
	 */
	fun startBlock(
		block: L2BasicBlock,
		regenerator: L2Regenerator? = null
	): Unit

	/**
	 * Given a register containing a function and a parameter index, emit code
	 * to extract the parameter type at runtime from the actual function.
	 *
	 * @param functionRead
	 *   The register that will hold the function at runtime.
	 * @param parameterIndex
	 *   Which function parameter should have its type extracted.
	 * @return
	 *   The register containing the parameter type.
	 */
	fun extractParameterTypeFromFunction(
		functionRead: L2ReadBoxedOperand,
		parameterIndex: Int
	): L2ReadBoxedOperand

	/**
	 * Create an [L2BasicBlock], and mark it as a loop head.
	 *
	 * @param name
	 *   The name of the new loop head block.
	 * @return
	 *   The loop head block.
	 */
	fun createLoopHeadBlock(name: String): L2BasicBlock

	/**
	 * Determine whether the current block is probably reachable.  If it has no
	 * predecessors and is removable, it's unreachable, but otherwise we assume
	 * it's reachable, at least until dead code elimination.
	 *
	 * @return
	 *   Whether the current block is probably reachable.
	 */
	fun currentlyReachable(): Boolean

	/**
	 * Compare the two ints with the [comparator], branching to one of the
	 * target edges.
	 *
	 * @param comparator
	 *   The numeric comparator to use for comparison.
	 * @param int1Reg
	 *   The first integer register operand.
	 * @param int2Reg
	 *   The second integer register operand.
	 * @param ifTrue
	 *   The target program counter operand if the comparison is true.
	 * @param ifFalse
	 *   The target program counter operand if the comparison is false.
	 */
	fun compareAndBranchInt(
		comparator: NumericComparator,
		int1Reg: L2ReadIntOperand,
		int2Reg: L2ReadIntOperand,
		ifTrue: L2PcOperand,
		ifFalse: L2PcOperand
	): Unit

	/**
	 * Compare the two boxed numeric values with the [comparator], branching to
	 * one of the target edges.
	 *
	 * @param comparator
	 *   The numeric comparator to use for comparison.
	 * @param number1Reg
	 *   The first boxed numeric value.
	 * @param number2Reg
	 *   The second boxed numeric value.
	 * @param ifTrue
	 *   The target program counter operand if the comparison is true.
	 * @param ifFalse
	 *   The target program counter operand if the comparison is false.
	 */
	fun compareAndBranchBoxed(
		comparator: NumericComparator,
		number1Reg: L2ReadBoxedOperand,
		number2Reg: L2ReadBoxedOperand,
		ifTrue: L2PcOperand,
		ifFalse: L2PcOperand
	): Unit

	/**
	 * Generate a conditional branch to either [equalBlock] or [unequalBlock],
	 * depending on whether [firstValue] is equal to [secondValue].
	 *
	 * @param firstValue
	 *   The source of the first value to compare.
	 * @param secondValue
	 *   The source of the second value of the comparison
	 * @param equalBlock
	 *   Where to go if the values are equal.
	 * @param unequalBlock
	 *   Where to go if the values are unequal.
	 */
	fun jumpIfEqualsObjects(
		firstValue: L2ReadBoxedOperand,
		secondValue: L2ReadBoxedOperand,
		equalBlock: L2BasicBlock,
		unequalBlock: L2BasicBlock)

	/**
	 * Generate a conditional branch to either `passBlock` or `failBlock`, based
	 * on whether the given register equals the given constant value.
	 *
	 * If the constant to compare against is a boolean, check the provenance
	 * of the register.  If it's the result of a suitable comparison primitive,
	 * generate a more efficient compare-and-branch instruction instead of
	 * creating the boolean only to have it compared to a boolean constant.
	 *
	 * If the value of the boolean-producing instruction is not used, it will
	 * eventually be removed as dead code.
	 *
	 * @param readToTest
	 *   The [L2ReadBoxedOperand] whose content should be compared.
	 * @param constantValue
	 *   The [A_BasicObject] to compare against.
	 * @param passBlock
	 *   Where to go if the register's value equals the constant.
	 * @param failBlock
	 *   Where to go if the register's value does not equal the constant.
	 */
	fun jumpIfEqualsConstant(
		readToTest: L2ReadBoxedOperand,
		constantValue: A_BasicObject,
		passBlock: L2BasicBlock,
		failBlock: L2BasicBlock)

	/**
	 * Generate code to test the value in `valueRead` against the constant
	 * `expectedType`, jumping to `passedCheck` if it conforms, or `failedCheck`
	 * otherwise.
	 *
	 * @param valueRead
	 *   The [L2ReadBoxedOperand] that provides the value to check.
	 * @param expectedType
	 *   The exact [A_Type] to check the value against.
	 * @param passedCheck
	 *   Where to jump if the value's type is of the expected type.
	 * @param failedCheck
	 *   Where to jump if the value's type is not of the expected type.
	 */
	fun jumpIfKindOfConstant(
		valueRead: L2ReadBoxedOperand,
		expectedType: A_Type,
		passedCheck: L2BasicBlock,
		failedCheck: L2BasicBlock)

	/**
	 * Try to generate code in place of a call of a function whose
	 * [primitive] is known, ending each path that completes the call through
	 * the [callSite].  Answer whether anything was generated; if not, the
	 * caller generates the invocation.
	 *
	 * The arguments are first narrowed to the types the raw function accepts,
	 * since the primitive only runs if they satisfy them.  Then, in order:
	 *  * a [Foldable] primitive whose invocation is already known reuses it,
	 *  * a foldable primitive with constant arguments is folded,
	 *  * the primitive generates its own code in place of the call (see
	 *    [Primitive.tryToGenerateSpecialPrimitiveInvocation]), if
	 *    [canExpand], or
	 *  * it is run directly where it cannot fail (see
	 *    [Primitive.tryToGenerateGeneralPrimitiveInvocation]), and the run
	 *    may generate code in place of itself later only if [canExpand].
	 *
	 * @param functionToCall
	 *   The register holding the function.
	 * @param rawFunction
	 *   The function's [A_RawFunction], whose primitive is [primitive].
	 * @param primitive
	 *   The [Primitive] to generate.
	 * @param arguments
	 *   The registers supplying the arguments.
	 * @param callSite
	 *   The [L2CallSite] through which each completing path ends.
	 * @param canExpand
	 *   Whether the primitive may generate its own code in place of the call.
	 *   It is `false` for a call that is a primitive's fallback to itself (see
	 *   [L2_INVOKE.canExpand]), which may still be folded or run directly.
	 * @return
	 *   Whether code was generated, leaving the generator unreachable.
	 */
	fun tryToGeneratePrimitiveInPlace(
		functionToCall: L2ReadBoxedOperand,
		rawFunction: A_RawFunction,
		primitive: Primitive,
		arguments: List<L2ReadBoxedOperand>,
		callSite: L2CallSite,
		canExpand: Boolean
	): Boolean
	{
		val argsTupleType = rawFunction.functionType().argsTupleType
		val manifest = currentManifest
		val narrowedArguments = arguments.mapIndexed { i, argument ->
			val semanticValue = argument.semanticValue()
			manifest.setRestriction(
				semanticValue,
				argument.restriction
					.intersection(manifest.restrictionFor(semanticValue))
					.intersectionWithType(argsTupleType.typeAtIndex(i + 1)))
			readBoxed(semanticValue)
		}
		val narrowedTypes = narrowedArguments.map { it.type }
		if (primitive is Foldable)
		{
			// Reuse an equivalent invocation that is already known.
			val invocation = primitive.semanticInvocation(
				narrowedArguments.map(L2ReadBoxedOperand::semanticValue))
			manifest.equivalentSemanticValue(invocation)?.let { equivalent ->
				move(equivalent, listOf(invocation))
				callSite.useAnswer(readBoxed(invocation))
				return true
			}
			// Fold it, if every argument is a constant.
			val constants = narrowedArguments.mapNotNull { it.constantOrNull }
			val interpreter = Interpreter.currentOrNull()
			if (constants.size == narrowedArguments.size
				&& interpreter !== null)
			{
				primitive.foldedResultOrNull(interpreter, constants)?.let {
					callSite.useAnswer(boxedConstant(it))
					return true
				}
			}
		}
		val generated = primitive.run {
			(canExpand
				&& tryToGenerateSpecialPrimitiveInvocation(
					functionToCall,
					rawFunction,
					narrowedArguments,
					narrowedTypes,
					callSite))
			|| tryToGenerateGeneralPrimitiveInvocation(
				rawFunction,
				narrowedArguments,
				narrowedTypes,
				callSite,
				canExpand)
		}
		// A primitive that generated code must have ended every path through
		// the call site.
		assert(!generated || !currentlyReachable())
		return generated
	}

	/**
	 * Generate a restart of the [topFrame] with the given arguments: strip the
	 * manifest down to the arguments and the frame's function, then jump back
	 * to the [RESTART_LOOP_HEAD], where only the argument slots after the
	 * first instruction and the function are live.
	 *
	 * @param restartArguments
	 *   The [L2ReadBoxedOperand]s providing values with which to restart the
	 *   frame.
	 */
	fun generateRestartOfTopFrame(
		restartArguments: List<L2ReadBoxedOperand>)
	{
		val code = topFrame.code
		val indices = 0 ..< code.numArgs()
		val restrictions = restartArguments.map { it.restriction }
		val temps = restartArguments.indices.map { i ->
			newTemp("arg #${i+1} for restart")
		}
		val tempWrites = indices.map { i ->
			boxedWrite(temps[i], restrictions[i])
		}
		// A fresh write of the function, which passes through both strips
		// unchanged, since a restart keeps it.
		val function = topFrame.function()
		val functionWrite = {
			boxedWrite(function, restrictionForType(code.functionType()))
		}
		// For safety, first copy the arguments into temps.
		+L2_STRIP_MANIFEST(
			L2ReadBoxedVectorOperand(restartArguments + readBoxed(function)),
			L2WriteBoxedVectorOperand(tempWrites + functionWrite()))
		// Now copy from the temps into the arguments.
		val names = code.declarationNames
		val finalSlots = indices.map { i ->
			topFrame.semanticSlot(
				i + 1, 1, names.tupleAt(i + 1).asNativeString())
		}
		val finalWrites = indices.map { i ->
			L2WriteBoxedOperand(setOf(finalSlots[i]), restrictions[i])
		}
		+L2_STRIP_MANIFEST(
			L2ReadBoxedVectorOperand(
				tempWrites.map(::readBoxed) + readBoxed(function)),
			L2WriteBoxedVectorOperand(finalWrites + functionWrite()))
		// Jump back to the RESTART_LOOP_HEAD, where only the argument slots
		// and the function, and their registers, will be live and added to
		// the phis.
		+L2_JUMP_BACK(
			backEdgeTo(
				specialBlocks[RESTART_LOOP_HEAD]!!,
				// Registers will be (re)generated from finalSlots reads.
				emptySet(),
				(finalSlots + function).toSet()),
			L2ReadBoxedVectorOperand(
				(finalSlots + function).map(::readBoxed)))
	}

	/**
	 * Given a register that holds the function to invoke, answer either the
	 * [A_RawFunction] it will be known to run, or `null`.  It is known if the
	 * function is a constant, or was closed from a constant raw function (see
	 * [P_CloseFunction.rawFunctionIn]).
	 *
	 * @param functionToCallRead
	 *   The [L2ReadBoxedOperand] containing the function to invoke.
	 * @return
	 *   Either `null` or the function's [A_RawFunction].
	 */
	fun determineRawFunction(
		functionToCallRead: L2ReadBoxedOperand
	): A_RawFunction? = P_CloseFunction.rawFunctionIn(
		currentManifest, functionToCallRead.semanticValue())

	/**
	 * Answer a read of the outer value at the given index of the function in
	 * the given register, generating whatever it takes to produce it.  If the
	 * function is a constant, so is the outer.  If it was closed here (see
	 * [P_CloseFunction.closingIn]) and the value it captured is still live or
	 * constant, that value is read, and the function might never have to be
	 * created at all.  This is what lets a callee embedded by [L2Inliner]
	 * read its outers straight from the caller's values.  Otherwise the outer
	 * is extracted from the function at runtime.
	 *
	 * @param functionRead
	 *   The register holding the function.
	 * @param outerIndex
	 *   The one-based index of the outer to read.
	 * @param outerType
	 *   The type of value that must be in that outer.
	 * @return
	 *   The [L2ReadBoxedOperand] holding the outer value.
	 */
	fun extractFunctionOuter(
		functionRead: L2ReadBoxedOperand,
		outerIndex: Int,
		outerType: A_Type
	): L2ReadBoxedOperand
	{
		val function = functionRead.semanticValue()
		currentManifest.constantOrNullFor(function)?.let { constant ->
			return boxedConstant(constant.outerVarAt(outerIndex))
		}
		capturedOuterOrNull(function, outerIndex)?.let { return it }
		// Extract the value from the actual function, which is guaranteed to
		// have the strengthened type.
		var restriction = restrictionForType(outerType)
		val rawFunction = determineRawFunction(functionRead)
		if (rawFunction !== null)
		{
			restriction = restriction.intersectionWithType(
				rawFunction.outerTypeAt(outerIndex))
		}
		if (functionRead.restriction.isImmutable)
		{
			// An immutable function has immutable captured outers.
			restriction = restriction.withFlag(IMMUTABLE_FLAG)
		}
		val tempWrite = boxedWriteTemp("outer #$outerIndex", restriction)
		+L2_MOVE_OUTER_VARIABLE(
			L2CommentOperand(outerName(rawFunction, outerIndex)),
			L2IntImmediateOperand(outerIndex),
			functionRead,
			tempWrite)
		return readBoxed(tempWrite)
	}

	/**
	 * Answer a read of the value that the function with the given
	 * [L2SemanticValue] captured as the outer at the given index, if the
	 * function was closed here (see [P_CloseFunction.closingIn]) and that
	 * value is still live or constant.  Otherwise answer `null`.
	 *
	 * @param function
	 *   The [L2SemanticValue] of the function.
	 * @param outerIndex
	 *   The one-based index of the outer.
	 * @return
	 *   A read of the captured value, or `null`.
	 */
	fun capturedOuterOrNull(
		function: L2SemanticValue,
		outerIndex: Int
	): L2ReadBoxedOperand?
	{
		val closing = P_CloseFunction.closingIn(currentManifest, function)
			?: return null
		val outer = closing.argumentSemanticValues[outerIndex]
		return when
		{
			currentManifest.hasLiveSemanticValue(outer, BOXED_KIND) ->
				readBoxed(outer)
			else -> currentManifest.constantOrNullFor(outer)
				?.let(::boxedConstant)
		}
	}

	/**
	 * Answer the name that the given raw function declares for the outer at
	 * the given index, for annotating an extraction of it, or an empty string
	 * if the raw function is not known or declares no name for it.
	 *
	 * @param rawFunction
	 *   The [A_RawFunction] that declares the outer, or `null`.
	 * @param outerIndex
	 *   The one-based index of the outer.
	 * @return
	 *   The outer's name, or an empty string.
	 */
	private fun outerName(rawFunction: A_RawFunction?, outerIndex: Int): String
	{
		rawFunction ?: return ""
		val allNames = rawFunction.declarationNames
		val nameIndex = allNames.tupleSize - rawFunction.numOuters + outerIndex
		return when (nameIndex <= allNames.tupleSize)
		{
			true -> allNames.tupleAt(nameIndex).asNativeString()
			else -> ""
		}
	}

	/**
	 * Record the fact that the chunk being created depends on the given
	 * [A_ChunkDependable].  If that `A_ChunkDependable` changes, the chunk will
	 * be invalidated.
	 *
	 * @param contingentValue
	 *   The [AvailObject] that the chunk will be contingent on.
	 */
	fun addContingentValue(contingentValue: A_ChunkDependable)

	/**
	 * Generate a [Level&#32;Two&#32;chunk][L2Chunk] from the control flow
	 * graph, install it, and return it.
	 *
	 * @param code
	 *   The [A_RawFunction] which is the source of chunk creation.
	 * @param inlinableGraph
	 *   The [L2Optimizer.inlinableGraph] for the chunk to keep, or `null`.
	 * @return
	 *   The [L2Chunk] that was created and installed.
	 */
	fun createChunk(
		code: A_RawFunction,
		inlinableGraph: L2ControlFlowGraph?
	): L2Chunk

	/**
	 * Given an [L2ReadBoxedOperand] that will hold a tuple and a fixed index
	 * that is known to be in range, generate code to populate the given
	 * [L2SemanticValue]s with that element.
	 *
	 * Depending on the source of the tuple, this may cause the creation of the
	 * tuple to be entirely elided.  If the tuple is known to have been
	 * assembled by [P_CreateTuple] (see [P_CreateTuple.elementIn]), the
	 * element is the value that supplied it.  Otherwise the instruction that
	 * defined the tuple decides, which is only effective if the control flow
	 * graph is still in SSA form, or if the register providing the tuple
	 * happened to have a single defining write; failing that, a simple
	 * [L2_TUPLE_AT_CONSTANT] instruction will be emitted.
	 *
	 * @param tupleRead
	 *   The [L2BoxedRegister] containing the tuple.
	 * @param index
	 *   The one-based subscript into the tuple.
	 * @param destinationSemanticValues
	 *   The [L2SemanticValue]s that will containing the element.
	 */
	fun extractTupleElement(
		tupleRead: L2ReadBoxedOperand,
		index: Int,
		destinationSemanticValues: Set<L2SemanticValue>)

	/**
	 * Given a register that will hold a tuple, check that the tuple has the
	 * number of elements and statically satisfies the corresponding provided
	 * type constraints.  If so, generate code and answer a list of register
	 * reads corresponding to the elements of the tuple; otherwise, generate no
	 * code and answer null.
	 *
	 * Depending on the source of the tuple, this may cause the creation of
	 * the tuple to be entirely elided.
	 *
	 * @param tupleRead
	 *   The [L2ReadBoxedOperand] providing the tuple.
	 * @param requiredTypes
	 *   The required [types][A_Type] against which to check the tuple's own
	 *   type.
	 * @return
	 *   A [List] of [L2ReadBoxedOperand]s corresponding to the tuple's
	 *   elements, or `null` if the tuple could not be proven to have the
	 *   required shape and type.
	 */
	fun explodeTupleIfPossible(
		tupleRead: L2ReadBoxedOperand,
		requiredTypes: List<A_Type>
	): List<L2ReadBoxedOperand>?

	/**
	 * Force all postponed instructions for any semantic value synonymous with
	 * the given [semanticValue], and having the specified [kind].
	 */
	fun <K: RegisterKind<K>> forceTranslationForRead(
		semanticValue: L2SemanticValue,
		kind: K)

	/**
	 * Force all postponed instructions to be generated now.  Some of these may
	 * end up being considered dead code, and will be removed by a later pass.
	 *
	 * If [omitConstantMoves] is true, don't translate [L2_MOVE_CONSTANT]
	 * instructions unless the value is needed by some other instruction being
	 * translated here.
	 */
	fun forceAllPostponedTranslationsExceptConstantMoves(
		omitConstantMoves: Boolean)

	/**
	 * During a control flow merge, the phi creation mechanism detected that the
	 * incoming edges all provided a particular [L2SemanticValue] for a
	 * [RegisterKind], at least one source was a postponed instruction, and *not
	 * all* of the incoming edges had their values postponed by the same
	 * instruction.
	 *
	 * Go back to just before the edge (the caller must call [splitEdge] if
	 * necessary, to ensure it's in edge-split SSA form locally, so the new
	 * instruction won't appear on irrelevant paths), and generate the postponed
	 * instruction responsible for the given semantic value.  Due to edge-split
	 * form (locally), the predecessor block always ends with an unconditional
	 * jump, so we ensure the instruction plays its effect against that jump's
	 * sole edge's manifest.
	 *
	 * Do this for each (semantic value, kind) pair in the iterable.
	 *
	 * Generating the values can uncover a contradiction latent in the edge's
	 * manifest, showing that the edge can never be taken.  The predecessor
	 * block is then reduced to a lone [L2_IMPOSSIBLE_CODE], which removes the
	 * edge from its target's predecessors, and the answer is `false`.  A
	 * control flow merge that loses a predecessor this way starts over with
	 * the predecessors that remain.
	 *
	 * @param edge
	 *   The [L2PcOperand] before which to generate the values.
	 * @param semanticValuesAndKinds
	 *   The [L2SemanticValue]s to make live along the edge, each with the
	 *   [RegisterKind] in which to make it live.
	 * @return
	 *   `true` if the edge survived, or `false` if it was removed because it
	 *   can never be taken.
	 */
	fun forcePostponedTranslationsBeforeEdge(
		edge: L2PcOperand,
		semanticValuesAndKinds:
			Iterable<Pair<L2SemanticValue, RegisterKind<*>>>
	): Boolean

	/**
	 * Split the given edge into two, with a new block in the middle.  Given the
	 * edge
	 *
	 * ```A --e1-> C```
	 *
	 * between blocks A and C, the end state should be
	 *
	 * ```A --e2-> B --e1-> C```
	 *
	 * Note that the orignal edge stays connected to the final target block C,
	 * and e2 is added between A and the new block B. e2's initial manifest is a
	 * copy of e1's manifest.  B contains only an unconditional [L2_JUMP], whose
	 * sole [L2PcOperand] is the edge e1.
	 *
	 * * Be careful to maintain predecessor order at the target block C.
	 * * Block B is inserted into the list of blocks immediately after A.
	 * * Block B will be in the same [Zone] as block A.
	 * * Block B will be considered [L2BasicBlock.isCold] if C is cold.
	 *
	 * @param edge
	 *   The [L2PcOperand] to split within this generator's graph.
	 */
	fun splitEdge(edge: L2PcOperand)

	/**
	 * Answer a suitable instruction to add to indicate the code at the current
	 * position should not be reachable due to an impossible constraint.  Note
	 * that we normally use an [L2_IMPOSSIBLE_CODE], but if we're in the middle
	 * of generating code retroactively before an existing edge, we must not
	 * destroy that edge, so use an [L2_IMPOSSIBLE_CODE_CONTINUING_FOR_NOW]
	 * which doesn't itself alter control flow.
	 *
	 * If the current block is behind a
	 * [reachability barrier][L2BasicBlock.isBehindReachabilityBarrier], such
	 * as on the return path of a call, the contradiction can't remove anything
	 * before the barrier, so the position is simply a dead end, and we use an
	 * [L2_UNREACHABLE_CODE].
	 */
	fun impossibleCodeInstruction(): L2Instruction = when
	{
		isGeneratingRetroactively -> L2_IMPOSSIBLE_CODE_CONTINUING_FOR_NOW()
		currentBlockOrNull().notNullAnd { isBehindReachabilityBarrier } ->
			L2_UNREACHABLE_CODE()
		else -> L2_IMPOSSIBLE_CODE()
	}

	/**
	 * Pass-through to [L2ControlFlowGraph].  This can be used in the debugger
	 * to open a view of the graph in an external program associated with the
	 * ".dot" file type.
	 */
	abstract override fun visualize(
		generator: L2Generator?,
		focusValue: L2SemanticValue?)

	/**
	 * Pass-through to [L2ControlFlowGraph].  This can be used in the debugger
	 * to open a view of the graph in an external program associated with the
	 * ".dot" file type.
	 */
	abstract override fun simplyVisualize(
		generator: L2Generator?,
		focusValue: L2SemanticValue?)

	companion object
	{
		/**
		 * Return an [L2ReadIntOperand] for the given [L2SemanticValue].
		 * The [TypeRestriction] must have been proven by the VM.  If the
		 * semantic value only has a boxed form, generate code to unbox it.
		 *
		 * In the case that unboxing may fail, a branch to the supplied
		 * onFailure [L2BasicBlock] will be generated.  If the unboxing cannot
		 * fail (or if a corresponding [L2IntRegister] already exists), no
		 * branch will lead to onFailure, which can be determined by the client
		 * by testing [L2BasicBlock.currentlyReachable].
		 *
		 * In any case, if success is possible, the generation position after
		 * this call is along the success path.
		 *
		 * If unboxing will *always* fail, invoke [ifCannotSucceed], which
		 * yields [Nothing] (does not return), allowing an enforced escape
		 * without having to construct a dummy [L2ReadIntOperand].
		 *
		 * @param semanticValue
		 *   The [L2SemanticValue] to read as an unboxed int.
		 * @param onFailure
		 *   Where to jump in the event that a dynamic type test against the
		 *   [range] fails. The manifest at this location will not contain
		 *   bindings for the unboxed `int` (since unboxing was not possible).
		 * @param range
		 *   The integer range that the unboxed value must lie within.  This is
		 *   [i32] unless the consumer reads the int register as a `long`, in
		 *   which case it may be as wide as [i64].
		 * @param ifCannotSucceed
		 *   What to execute if the unboxing will always fail.  This is
		 *   evaluated without having affected the initial current block.
		 * @return
		 *   The unboxed [L2ReadIntOperand], with this generator set to the
		 *   success path.
		 */
		inline fun L2GeneratorInterface.readInt(
			semanticValue: L2SemanticValue,
			onFailure: L2BasicBlock,
			range: A_Type = i32,
			ifCannotSucceed: ()->Nothing
		): L2ReadIntOperand
		{
			if (!currentlyReachable()) ifCannotSucceed()
			val restriction = currentManifest.restrictionFor(semanticValue)
			if (!restriction.intersectsType(range))
			{
				ifCannotSucceed()
			}
			if (!restriction.containedByType(range))
			{
				// It interects the range, but isn't a subtype.  Use a dynamic
				// test.
				val inRange = createBasicBlock("Is in $range")
				+L2_JUMP_IF_KIND_OF_OBJECT(
					readBoxed(semanticValue),
					boxedConstant(range),
					ifKind = edgeTo(inRange),
					ifNotKind = edgeTo(onFailure))
				startBlock(inRange)
			}
			return readIntInternal(semanticValue).cast()
		}

		/**
		 * Generate code to extract two boxed values into int registers.  If
		 * there's a path where they both succeed, return the [Pair] of
		 * [L2ReadIntOperand]s, with the generator positioned at the success
		 * path.  If there was a way for one or the other extraction to fail,
		 * there will be a path to the supplied onFailure [L2BasicBlock].  If
		 * one of the extractions *cannot* succeed, return `null`.
		 *
		 * @param semanticValue1
		 *   The first [L2SemanticValue] to read as an unboxed int.
		 * @param semanticValue2
		 *   The second [L2SemanticValue] to read as an unboxed int.
		 * @param onFailure
		 *   Where to jump in the event that a dynamic type test against the
		 *   [range] fails. The manifest at this location will not contain
		 *   bindings for the unboxed `int` (since unboxing was not possible).
		 * @param range
		 *   The integer range that each unboxed value must lie within, at most
		 *   [i64].  See [readInt].
		 * @return
		 *   If the two unboxings are both possible, the [Pair] of unboxed
		 *   [L2ReadIntOperand]s, with this generator set to the success path,
		 *   otherwise `null`.
		 */
		fun L2GeneratorInterface.readTwoInts(
			semanticValue1: L2SemanticValue,
			semanticValue2: L2SemanticValue,
			onFailure: L2BasicBlock,
			range: A_Type = i32
		): Pair<L2ReadIntOperand, L2ReadIntOperand>?
		{
			if (!currentManifest.canUnboxInt(semanticValue1, range)
				|| !currentManifest.canUnboxInt(semanticValue2, range))
			{
				return null
			}
			val firstInt = readInt(semanticValue1, onFailure, range) {
				error("First unboxing should have been possible")
			}
			val secondInt = readInt(semanticValue2, onFailure, range) {
				error("Second unboxing should have been possible")
			}
			return Pair(firstInt, secondInt)
		}
	}

	/**
	 * Using the manifest in the implied receiver, answer whether it's possible
	 * to extract an integer in the given [range] from the given semantic
	 * value.
	 *
	 * @receiver
	 *   The [L2ValueManifest] to use for checking unboxing possibility.
	 * @param semanticValue
	 *   The target [L2SemanticValue] to check for unboxability.
	 * @param range
	 *   The integer range to unbox into, at most [i64].  See
	 *   [Companion.readInt].
	 * @return
	 *   Whether unboxing the given semantic value is possible.
	 */
	fun L2ValueManifest.canUnboxInt(
		semanticValue: L2SemanticValue,
		range: A_Type = i32
	): Boolean
	{
		if (hasSemanticValue(semanticValue))
			return restrictionFor(semanticValue).intersectsType(range)
		equivalentSemanticValue(semanticValue)?.let {
			return restrictionFor(it).intersectsType(range)
		}
		return false
	}
}
