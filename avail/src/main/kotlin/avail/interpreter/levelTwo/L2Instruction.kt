/*
 * L2Instruction.kt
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

package avail.interpreter.levelTwo

import avail.descriptor.representation.A_Type.Companion.typeAtIndex
import avail.descriptor.representation.AvailObject
import avail.descriptor.representation.AvailObject.Companion.combine3
import avail.descriptor.types.TypeTag
import avail.interpreter.execution.Interpreter
import avail.interpreter.levelTwo.L2NamedOperandType.Purpose
import avail.interpreter.levelTwo.operand.L2IntImmediateOperand
import avail.interpreter.levelTwo.operand.L2Operand
import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.interpreter.levelTwo.operand.L2PcVectorOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.L2ReadOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedVectorOperand
import avail.interpreter.levelTwo.operand.L2WriteOperand
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType
import avail.interpreter.levelTwo.operation.L2_CREATE_CONTINUATION
import avail.interpreter.levelTwo.operation.L2_ENTER_L2_CHUNK
import avail.interpreter.levelTwo.operation.L2_IMPOSSIBLE_CODE
import avail.interpreter.levelTwo.operation.L2_INVOKE
import avail.interpreter.levelTwo.operation.L2_LOOKUP_BY_VALUES
import avail.interpreter.levelTwo.operation.L2_MAKE_IMMUTABLE
import avail.interpreter.levelTwo.operation.L2_MOVE
import avail.interpreter.levelTwo.operation.L2_MOVE_CONSTANT
import avail.interpreter.levelTwo.operation.L2_PHI
import avail.interpreter.levelTwo.operation.L2_SAVE_ALL_AND_PC_TO_INT
import avail.interpreter.levelTwo.operation.numbers.L2_BIT_LOGIC_OP.BitOperation
import avail.interpreter.levelTwo.operation.tuples.L2_TUPLE_AT_CONSTANT
import avail.interpreter.levelTwo.operation.variables.L2_CREATE_VARIABLE
import avail.interpreter.levelTwo.operation.variables.L2_GET_VARIABLE
import avail.interpreter.levelTwo.register.L2BoxedRegister
import avail.interpreter.levelTwo.register.L2Register
import avail.interpreter.levelTwo.register.RegisterKind
import avail.optimizer.DeadCodeAnalyzer
import avail.optimizer.L2BasicBlock
import avail.optimizer.L2ControlFlowGraph
import avail.optimizer.L2Generator
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.L2Optimizer.GenerationMode.BySemanticValue
import avail.optimizer.L2Optimizer.GenerationMode.WithFixedRegisterMap
import avail.optimizer.L2RegisterColorer
import avail.optimizer.L2SplitCondition
import avail.optimizer.L2SplitCondition.KnownExactly
import avail.optimizer.L2SplitCondition.KnownExactlyTracer
import avail.optimizer.L2SplitCondition.RestrictionTracer
import avail.optimizer.L2Synonym
import avail.optimizer.PostPhiData
import avail.optimizer.jvm.JVMTranslator
import avail.optimizer.manifest.L2ValueManifest
import avail.optimizer.reoptimizer.L2Inliner
import avail.optimizer.reoptimizer.L2Inliner.Companion.frameHiddenVariablesMask
import avail.optimizer.reoptimizer.L2Regenerator
import avail.optimizer.values.L2SemanticValue
import avail.utility.PublicCloneable
import avail.utility.Strings.increaseIndentation
import avail.utility.cast
import avail.utility.intersects
import avail.utility.mapToSet
import javax.annotation.CheckReturnValue
import kotlin.reflect.KMutableProperty0
import kotlin.reflect.KProperty
import kotlin.reflect.jvm.internal.impl.metadata.jvm.deserialization.JvmMemberSignature.Field

/**
 * An instruction to be placed in an [L2BasicBlock] within an
 * [L2ControlFlowGraph].  It will not be interpreted, but instead converted into
 * JVM byteccodes and executed by the JVM.
 *
 * Subclasses can add fields that are typed with subtypes of [L2Operand], and
 * the [InstructionLayout] will use reflection to make those available for
 * systematic things like finding every [L2ReadBoxedOperand], say, and to
 * extract these operands from the instruction.
 */
abstract class L2Instruction
@CheckReturnValue
constructor() :
	L2AbstractInstruction,
	PublicCloneable<L2Instruction>()
{
	/**
	 * An [InstructionLayout] object, set during construction, which captures
	 * the reflection information necessary for accessing the operands of the
	 * instruction in a generic way.  The layouts are placed in a cache as they
	 * are created, to minimize the reflection cost.
	 */
	val layout: InstructionLayout<*> =
		InstructionLayout.layoutForClass(this::class.cast())!!

	/**
	 * The [L2BasicBlock] to which the instruction belongs.  This only gets set
	 * by [cloneFor] and special cases like [moveToBlock].  It gets cleared in
	 * the new instruction by [clone].
	 */
	private var basicBlock: L2BasicBlock? = null

	/**
	 * The position of this instruction within its array of instructions.
	 * Only valid near the end of translation.
	 */
	var offset = -1

	/**
	 * Use the cached [layout] to extract all the operands.
	 */
	open val operands: List<L2Operand> get() = layout.operands(this)

	/**
	 * Make every [AvailObject] that this instruction holds
	 * [shared][AvailObject.makeShared], by asking each of its [operands] to
	 * [share][L2Operand.makeOperandShared] what it holds.  A subclass that
	 * holds Avail objects outside its operands shares those as well.
	 */
	open fun makeOperandsShared()
	{
		operands.forEach(L2Operand::makeOperandShared)
	}

	/**
	 * The source [L2Register]s.
	 */
	var sourceRegisters = mutableListOf<L2Register<*>>()
		private set

	/**
	 * The destination [L2Register]s.
	 */
	var destinationRegisters = mutableListOf<L2Register<*>>()
		private set

	/** Strengthen [clone]'s type as a convenience. */
	override fun clone(): L2Instruction =
		super.clone().apply {
			basicBlock = null
			sourceRegisters = mutableListOf()
			destinationRegisters = mutableListOf()
			layout.updateOperands(this, L2Operand::clone)
		}

	/**
	 * Copy this instruction, but setting the [basicBlock] in the copy.
	 * Answer the copy.
	 *
	 * @param generator
	 *   The [L2GeneratorInterface] that this instruction's clone will soon be
	 *   written to.
	 * @param forceBlock
	 *   An optional [L2BasicBlock] indicating where this instruction will be
	 *   inserted.  If omitted or null, the [generator]'s
	 *   [current][L2GeneratorInterface.currentBlock] block will be used.
	 * @return
	 *   The cloned [L2Instruction].
	 */
	open fun cloneFor(
		generator: L2GeneratorInterface,
		forceBlock: L2BasicBlock? = null
	): L2Instruction = clone().apply {
		basicBlock = forceBlock ?: generator.currentBlock()
		operands.forEach { operand ->
			operand.adjustCloneForInstruction(this@apply, generator)
			operand.addSourceRegistersTo(sourceRegisters)
			operand.addDestinationRegistersTo(destinationRegisters)
		}
	}

	/**
	 * Answer a copy of this instruction with each operand replaced through
	 * the given transformation.  The copy claims this instruction's
	 * [basicBlock] without being added to it, so an [L2Regenerator] can
	 * process the copy as though it were this instruction in the source graph.
	 * [L2Inliner] uses this to give a callee's instructions the semantic
	 * values of the inlined frame before regenerating them.
	 *
	 * @param transform
	 *   How to replace each (already cloned) [L2Operand].
	 * @return
	 *   The copy, standing in for this instruction.
	 */
	fun sourceCopyWithOperands(
		transform: (L2Operand) -> L2Operand
	): L2Instruction = clone().also { copy ->
		copy.layout.updateOperands(copy, transform)
		adoptAsSource(copy)
	}

	/**
	 * Make the given new instruction, built from clones of this instruction's
	 * operands, stand in for this instruction as a source instruction of an
	 * [L2Regenerator]: it claims this instruction's [basicBlock] without being
	 * added to it, and its operands refer to it.
	 *
	 * @param copy
	 *   The new, unemitted [L2Instruction].
	 * @return
	 *   The same [copy].
	 */
	protected fun adoptAsSource(copy: L2Instruction): L2Instruction
	{
		copy.basicBlock = basicBlock
		copy.operands.forEach { it.setInstruction(copy) }
		return copy
	}

	/**
	 * Answer this instruction, or a copy standing in for it as a source
	 * instruction (see [adoptAsSource]), with every operand for the given
	 * registers removed, or `null` if nothing of the instruction remains.
	 * Those registers' values only pass through phis, moves, and a loop's
	 * argument vectors without ever being used (see
	 * [DeadCodeAnalyzer.shuffledOnlyRegisters]), so the regeneration that
	 * removes dead code drops them.  Only instructions that shuffle values,
	 * or capture one that might be shuffled, have such operands.
	 *
	 * @param shuffledOnly
	 *   The registers whose operands to remove.
	 * @return
	 *   The instruction to regenerate in place of this one, or `null`.
	 */
	open fun withoutShuffledOnlyValues(
		shuffledOnly: Set<L2Register<*>>
	): L2Instruction? = this

	/**
	 * Replace the receiver in its [basicBlock] with the given [newInstruction].
	 *
	 * @param newInstruction
	 *   The [L2Instruction] to replace the receiver in its block.
	 */
	fun replaceWith(
		newInstruction: L2Instruction)
	{
		val block = basicBlock!!
		val index = block.instructions().indexOf(this)
		assert(index >= 0)
		justRemoved()
		newInstruction.basicBlock = block
		block.instructions()[index] = newInstruction
		newInstruction.justInserted()
	}


	/** A short name indicating the kind of operation this is. */
	open val name: String get() = layout.name

	/**
	 * Evaluate the given function with each [L2Operand] and the
	 * [L2NamedOperandType] that it occupies.
	 *
	 * @param consumer
	 *   The lambda to evaluate.
	 */
	fun operandsWithNamedTypesDo(
		consumer: (L2Operand, L2NamedOperandType) -> Unit
	) = layout.operandsWithNamedTypesDo(this, consumer)

	/**
	 * Evaluate the given function with each [edge][L2PcOperand] and its
	 * corresponding [L2NamedOperandType.Purpose].  An [L2WriteOperand] is only
	 * considered to take place if its [L2NamedOperandType.Purpose] is null, or
	 * if it is the same as the [edge][L2PcOperand] that is taken by this
	 * `L2Instruction`.
	 *
	 * This is only applicable to an instruction which [altersControlFlow]
	 *
	 * @param consumer
	 *  The lambda to evaluate.
	 */
	fun edgesAndPurposesDo(
		consumer: (L2PcOperand, Purpose?) -> Unit)
	{
		operandsWithNamedTypesDo { operand, namedOperandType ->
			when (operand)
			{
				is L2PcOperand -> consumer(operand, namedOperandType.purpose)
				is L2PcVectorOperand ->
					operand.edges.forEach { edge ->
						consumer(edge, namedOperandType.purpose)
					}
			}
		}
	}

	/**
	 * Evaluate the given function with each [L2WriteOperand] and its
	 * corresponding [Purpose], which correlates with the `Purpose` along each
	 * outbound [edge][L2PcOperand] to indicate which writes take effect along
	 * which outbound edges.  Note that any [L2WriteBoxedVectorOperand] will
	 * cause the [consumer] to be invoked for each constituent [L2WriteOperand].
	 *
	 * While applicable to all instructions, only those with [altersControlFlow]
	 * can supply a non-null [Purpose].
	 *
	 * @param consumer
	 *   The lambda to evaluate with each [L2WriteOperand] and [Purpose].
	 */
	fun writesAndPurposesDo(
		consumer: (L2WriteOperand<*>, Purpose?) -> Unit)
	{
		if (altersControlFlow)
		{
			operandsWithNamedTypesDo { operand, namedOperandType ->
				when (operand)
				{
					is L2WriteOperand<*> ->
						consumer(operand, namedOperandType.purpose)
					is L2WriteBoxedVectorOperand ->
						operand.elements.forEach { write ->
							consumer(write, namedOperandType.purpose)
						}
				}
			}
		}
		else
		{
			// Quicker than visiting all operands.
			writeOperands.forEach { consumer(it, null) }
		}
	}

	/**
	 * Answer the Nth [L2Operand] to supply to the operation.
	 *
	 * @param index
	 *   The zero-based operand index.
	 * @param O
	 *   The specialization of [L2Operand] to return.
	 * @return
	 *   The specified operand.
	 */
	fun <O : L2Operand> operand(index: Int): O = operands[index].cast()

	/**
	 * Check that this instruction's [basicBlock] has been set, and that each
	 * operand's instruction field has also been set.
	 */
	fun assertHasBeenEmitted()
	{
		assert(basicBlock !== null)
		operands.forEach(L2Operand::assertHasBeenEmitted)
	}

	/**
	 * Answer a [List] of this instruction's [L2ReadOperand]s.
	 *
	 * @return
	 *  The list of read operands.
	 */
	open val readOperands: List<L2ReadOperand<*>>
		get() = layout.readOperands(this)

	/**
	 * Answer a [List] of this instruction's [L2WriteOperand]s.
	 *
	 * @return
	 *   The list of write operands.
	 */
	open val writeOperands: List<L2WriteOperand<*>>
		get() = layout.writeOperands(this)

	/**
	 * Answer all possible [L2PcOperand]s within this instruction.  These edges
	 * lead to other [L2BasicBlock]s, and carry a [L2ValueManifest].
	 *
	 * This is empty for instructions that don't alter control flow and just
	 * fall through to the next instruction of the same basic block.
	 *
	 * @return
	 *   A [List] of [L2PcOperand]s leading to the successor [L2BasicBlock]s.
	 */
	open val targetEdges: List<L2PcOperand> get() = emptyList()

	/**
	 * Answer whether this instruction can alter control flow.  That's true for
	 * any kind of instruction that has more than one successor (e.g., a branch)
	 * or no successors at all (e.g., a return).
	 *
	 * An instruction for which this is true must occur at the end of each
	 * [L2BasicBlock], but never before the end.
	 *
	 * @return
	 *   Whether this instruction can do something other than fall through to
	 *   the next instruction of its basic block.
	 */
	open val altersControlFlow get() = false

	/**
	 * Answer whether this instruction has any observable effect besides
	 * writing to its destination registers.
	 *
	 * @return
	 *   s\Whether this instruction has side effects.
	 */
	open val hasSideEffect get() = false

	/**
	 * Answer whether generating this instruction may be postponed until its
	 * value is needed, rather than emitting it immediately.  By default, an
	 * instruction without side effects that writes a single value may be.
	 *
	 * @param manifest
	 *   The [L2ValueManifest] in effect where the instruction would be
	 *   generated.
	 * @return
	 *   Whether the instruction may be postponed.
	 */
	open fun canBePostponed(manifest: L2ValueManifest): Boolean =
		!hasSideEffect && layout.hasSingleWriteOperand

	/**
	 * Whether this instruction can run in a chunk's
	 * [freeze][Chunk.freeze] method, which has no [Interpreter].  A
	 * postponed instruction that cannot is forced before an
	 * [L2_CREATE_CONTINUATION]'s freeze edge, so that it never reaches a
	 * freeze subgraph.
	 */
	open val canRunInFreeze: Boolean get() = true

	/**
	 * Answer whether a postponable instruction need not be recorded as a
	 * postponed instruction at all, because the existence and synonymy of the
	 * value it writes are enough to produce that value again when it is
	 * needed: a move, which merges its destination into its source's synonym;
	 * a constant move; boxing or unboxing, which can be redone from any form
	 * of the value; or an infallible primitive whose result names its own
	 * invocation (see [L2ValueManifest.isProducible])
	 * (doc/Optimization/Level_Two/Value_manifest.md §Postponed
	 * instructions.Elided postponement).
	 *
	 * @param manifest
	 *   The [L2ValueManifest] in effect where the instruction would be
	 *   postponed.
	 * @return
	 *   Whether recording a postponed instruction can be skipped.
	 */
	open fun canBeElidedFromPostponement(manifest: L2ValueManifest): Boolean =
		false

	/**
	 * Answer whether this instruction, postponed along an incoming edge of a
	 * control flow merge, may be left behind there when the merge carries the
	 * value it writes past the merge as an implicit value, to be produced
	 * afterward by running the primitive invocation that names it
	 * (doc/Optimization/Level_Two/Value_manifest.md §Control flow
	 * merges.Implicit values).
	 *
	 * Only an instruction that merely runs that same invocation may be left
	 * behind, since producing it after the merge does the same thing.  Any
	 * other instruction, such as the unboxed arithmetic that a primitive
	 * generates in place of its invocation, is better than the invocation,
	 * and leaving it behind would silently replace it with the general
	 * invocation.  The default is therefore `false`.
	 *
	 * @param manifest
	 *   The [L2ValueManifest] of the edge along which the instruction is
	 *   postponed, which says which values are synonyms there.
	 * @return
	 *   Whether the instruction may be left behind.
	 */
	open fun canBeLeftBehindAtMerge(manifest: L2ValueManifest): Boolean =
		false

	/**
	 * Answer the [targetEdges] whose impossibility makes this instruction
	 * impossible.  Ordinarily that is all of them: when every path out of the
	 * instruction leads only to an [L2_IMPOSSIBLE_CODE], the instruction can't
	 * be reached either.
	 *
	 * The [reference][Purpose.REFERENCED_AS_INT] edge of an
	 * [L2_SAVE_ALL_AND_PC_TO_INT] never decides.  It leads to the code that
	 * resumes the reified continuation, which runs only after the continuation
	 * has been built and resumed, so a contradiction there says nothing about
	 * whether the continuation could be built.
	 *
	 * A call overrides this to answer just its reification edge.  The call
	 * must either return or reify, and its reification path builds a
	 * continuation only from the state that held before the call.  If that
	 * continuation can't be built, the contradiction predates the call, which
	 * therefore can't be made.  A contradiction along the return edge may
	 * instead stem from the value the call produced, so it doesn't decide.
	 *
	 * The edges that don't decide are
	 * [reachability barriers][L2PcOperand.isReachabilityBarrier].
	 */
	open val reachabilityDecidingEdges: List<L2PcOperand>
		get() = buildList {
			edgesAndPurposesDo { edge, purpose ->
				if (purpose != Purpose.REFERENCED_AS_INT) add(edge)
			}
		}

	/**
	 * Answer whether the given [L2ValueManifest] makes this instruction
	 * impossible through what it writes.  A write with no [Purpose] happens
	 * along every edge, so if its restriction is impossible, so is the
	 * instruction.  A write with a `Purpose` happens only along the edges of
	 * that `Purpose`, so its impossibility rules out just those edges, and the
	 * instruction is impossible only if every one of its
	 * [reachabilityDecidingEdges] is ruled out.  For example, an impossible
	 * result of a call rules out its return edge, but not the call itself.
	 *
	 * @param manifest
	 *   The [L2ValueManifest] in effect where the instruction would be
	 *   emitted.
	 * @return
	 *   Whether the instruction's writes show it can't be reached.
	 */
	private fun hasImpossibleWritesAlongDecidingEdges(
		manifest: L2ValueManifest
	): Boolean
	{
		val impossiblePurposes = mutableSetOf<Purpose?>()
		writesAndPurposesDo { write, purpose ->
			if (manifest.restrictionFor(write).isImpossible)
			{
				impossiblePurposes.add(purpose)
			}
		}
		if (impossiblePurposes.isEmpty()) return false
		if (null in impossiblePurposes) return true
		val decidingEdges = reachabilityDecidingEdges
		if (decidingEdges.isEmpty()) return false
		var allRuledOut = true
		edgesAndPurposesDo { edge, purpose ->
			if (decidingEdges.any { it === edge }
				&& purpose !in impossiblePurposes)
			{
				allRuledOut = false
			}
		}
		return allRuledOut
	}

	/**
	 * Answer whether this instruction produces any JVM code.  Examples of
	 * instructions that produce no JVM code include unconditional jumps that
	 * fall through to the next instruction, and moves between registers that
	 * have the same color.
	 */
	open val producesAnyJvmCode get() = true

	/**
	 * Answer whether this instruction is an entry point, which uses the
	 * operation [L2_ENTER_L2_CHUNK].
	 *
	 * @return
	 *   Whether the instruction is an entry point.
	 */
	open val isEntryPoint get() = false

	/**
	 * Answer whether this instruction performs the given infallible bit-logic
	 * operation.
	 */
	open fun isBitLogicOperation(op: BitOperation) = false

	/**
	 * Produce code to extract the specified [index] of the tuple constructed by
	 * this instruction, writing it to the [destinationSemanticValues].
	 *
	 * @receiver
	 *   The [L2GeneratorInterface] on which to write code to extract the tuple
	 *   element, if necessary.
	 * @param synonym
	 *   The [L2Synonym] that either will be or has been (perhaps partially)
	 *   populated by this instruction.
	 * @param index
	 *   The one-based index of the tuple element to extract.
	 * @param destinationSemanticValues
	 *   The [L2SemanticValue]s that will containing the element.
	 */
	open fun L2GeneratorInterface.extractTupleElement(
		synonym: L2Synonym,
		index: Int,
		destinationSemanticValues: Set<L2SemanticValue>
	): Unit =
		+L2_TUPLE_AT_CONSTANT(
			readBoxed(synonym.pickSemanticValue()),
			L2IntImmediateOperand(index),
			boxedWrite(
				destinationSemanticValues,
				restrictionForType(
					currentManifest.restrictionFor(synonym.pickSemanticValue())
						.type
						.typeAtIndex(index))))

	/**
	 * Answer whether this instruction, which occurs at the end of a basic
	 * block, should cause the block to be treated as cold.  Non-terminal blocks
	 * whose successors are all cold are also treated as cold, recursively.  Any
	 * [L2SplitCondition]s that would otherwise be requested by the instructions
	 * in a cold block are ignored.  That's to reduce the amount of fruitless
	 * code splitting that happens along paths that aren't expected to be
	 * reached very often (i.e., they're "cold").  Reification and error paths
	 * are considered cold, among other circumstances.
	 */
	open val isCold get() = false

	/**
	 * Answer whether this instruction, which occurs at the end of a basic
	 * block, should cause the block to be treated as warm, whatever its
	 * successors are.  A loop's jump back to its head is warm, since the loop
	 * runs again, and so is a call that never returns but continues the loop
	 * by restarting a continuation, before it becomes that jump.  Without
	 * this, such a block would be cold for having only cold successors, or
	 * none, and so would everything that leads only to it.
	 */
	open val isWarm get() = false

	/**
	 * An [Int] with bit positions corresponding to entries from
	 * [HiddenVariable], indicating what hidden state is written by this
	 * instruction.
	 */
	open val writesHiddenVariablesMask: Int
		get() = layout.writesHiddenVariablesMask

	/**
	 * An [Int] with bit positions corresponding to entries from
	 * [HiddenVariable], indicating what hidden state is read by this
	 * instruction.
	 */
	open val readsHiddenVariablesMask: Int
		get() = layout.readsHiddenVariablesMask

	/**
	 * Generate code to replace this [L2Instruction].  Leave the generator in a
	 * state that ensures any [L2SemanticValue]s that would have been written by
	 * the old instruction are instead written by the new code.  Leave the code
	 * regenerator at the point where subsequent instructions of the rebuilt
	 * block will be re-emitted, whether that's in the same block or not.
	 *
	 * Note that the receiver, the instruction, has already undergone a basic
	 * transformation from registers and blocks of the old graph into registers
	 * and blocks in the new graph, so the operands can be directly used in
	 * alternative instructions.
	 *
	 * @receiver
	 *   An [L2Regenerator] that has been configured for writing
	 *   arbitrary replacement code for this instruction, which has already had
	 *   its operands transformed for the new graph.
	 */
	open fun L2Regenerator.generateReplacement(
		originalInstruction: L2Instruction
	) = cloneFor(this).run {
		emitTransformedInstruction()
	}

	/**
	 * Whether this instruction, in a callee's graph, can be embedded in a
	 * caller by an [L2Inliner] (see [L2Inliner.inlinableChunkFor]).  By
	 * default, an instruction can be embedded unless it touches one of the
	 * [HiddenVariable]s that describe the running frame, which ties it to the
	 * callee's own invocation (see [L2Inliner.frameHiddenVariablesMask]).
	 * An instruction that touches them anyway, but which the inliner replaces
	 * or can embed as it is, says so, as does one that reifies or refers to
	 * the running frame some other way, such as a label's creation, a
	 * restart, or the callee's own primitive, which disqualifies the callee.
	 */
	open val isEmbeddable: Boolean
		get() = ((readsHiddenVariablesMask or writesHiddenVariablesMask)
			and frameHiddenVariablesMask) == 0

	/**
	 * The edges along which an embedded copy of this instruction may lead,
	 * which [L2Inliner.inlinableChunkFor] follows to find every instruction
	 * that would be embedded.  By default, these are all of its
	 * [targetEdges].
	 */
	open val embeddedEdges: List<L2PcOperand> get() = targetEdges

	/**
	 * Embed this instruction of a callee's graph at the current position of
	 * the given [L2Inliner].  By default, it is regenerated as it is, once
	 * its semantic values and edge manifests are translated into the
	 * inliner's frame ([L2Inliner.embedTranslated]).  An instruction that
	 * describes the callee's own invocation is replaced instead.  This is
	 * only called for an instruction that [isEmbeddable].
	 *
	 * @param inliner
	 *   The [L2Inliner] embedding the callee's graph.
	 */
	open fun embedIn(inliner: L2Inliner)
	{
		inliner.embedTranslated(this)
	}

	/**
	 * Determine whether this instruction can commute with [another] instruction
	 * which follows it.  Here are the scenarios that prevent the commutation:
	 *  1. *Both* instructions have side effects.
	 *  2. The second instruction reads a register written by the first.
	 *  3. The later instruction is an [L2_SAVE_ALL_AND_PC_TO_INT], and the
	 *   earlier instruction is not an [L2_MOVE_CONSTANT].
	 *  4. One is annotated as [WritesHiddenVariable], and the other is marked
	 *   as either [WritesHiddenVariable] or [ReadsHiddenVariable] for the same
	 *   [HiddenVariable].
	 * In all other circumstances, it's acceptable to change the order in which
	 * the instructions execute.
	 *
	 * Note: As of 2024.03.13, this mechanism is not used.  Instead, the
	 * instruction postponement pass allows entirely side-effect-free
	 * instructions to be postponed until their values are needed, or until they
	 * hit an [L2_SAVE_ALL_AND_PC_TO_INT], but allowing constant moves through.
	 *
	 * Eventually, the postponement phase will record in each edge a *directed
	 * graph* of instructions, where an edge indicates the source instruction
	 * must execute before the destination instruction.  This will have value in
	 * determining instruction scheduling to produce values at the most
	 * convenient time when making function calls, as well as "sucking down"
	 * phi-equivalent instructions at control flow merges, rather than requiring
	 * only *identical* instructions to be eligible for motion across a merge.
	 *
	 * @param another
	 *   The [L2Instruction] that follows this one.
	 * @param manifest
	 *   The [L2ValueManifest] in effect where the instructions would run.
	 * @return
	 *   Whether the two instructions may run in either order.
	 */
	fun canCommuteWith(
		another: L2Instruction,
		manifest: L2ValueManifest
	): Boolean = when
	{
		!canBePostponed(manifest) && !another.canBePostponed(manifest) -> false
		destinationRegisters.intersects(another.sourceRegisters) -> false
		another is L2_SAVE_ALL_AND_PC_TO_INT
			&& this !is L2_MOVE_CONSTANT<*, *>
			-> false
		else ->
		{
			val writes1 = writesHiddenVariablesMask
			val reads1 = readsHiddenVariablesMask
			val writes2 = another.writesHiddenVariablesMask
			val reads2 = another.readsHiddenVariablesMask
			(writes1 and (writes2 or reads2)) or (reads1 and writes2) == 0
		}
	}

	/**
	 * This instruction is about to be passed to cloneFor(), and the result
	 * added at the current position in the [generator].  Force any postponed
	 * instructions to be written if they produce values consumed by this
	 * instruction's reads.
	 *
	 * If the instruction's single write is already available, the instruction
	 * is redundant, and nothing is emitted for it except perhaps a move.  Its
	 * semantic values name the same computation, already performed along this
	 * path.  If the instruction
	 * [alters&#32;control&#32;flow][altersControlFlow], that computation took
	 * the edge along which the write takes place (see [edgeOfSingleWrite]), so
	 * a jump along that edge is emitted in its place.  Such an instruction
	 * whose write is not along a single edge is always emitted.
	 *
	 * @return
	 *   Whether the instruction should actually be emitted.
	 */
	open fun aboutToAdd(generator: L2GeneratorInterface): Boolean
	{
		if (!generator.currentManifest.caresAboutSemanticValues)
		{
			return true
		}

		// We're going to emit the instructioon, so ensure that all values it
		// consumes have been made available.
		readOperands.forEach { generator.populateForRead(it) }

		writeOperands.singleOrNull()?.let { write ->
			// A redundant instruction that alters control flow is replaced by
			// a jump along the edge of its write.
			val edgeToTake = when
			{
				altersControlFlow ->
					edgeOfSingleWrite(write) ?: return true
				else -> null
			}
			// Intercept instruction emission to see if we can replace it with a
			// move from a populated equivalent semantic value.
			val manifest = generator.currentManifest
			val targets = write.semanticValues()
			val (sources, allTargets) = targets
				.mapNotNull {
					manifest.equivalentLiveSemanticValue(it, write.kind)
				}
				.plus(targets)
				.partition { manifest.hasLiveSemanticValue(it, write.kind) }
			if (allTargets.isEmpty())
			{
				// All targets are already populated.  Emit nothing, other than
				// the jump that replaces a control flow instruction.
				edgeToTake?.let { generator.jumpTo(it.targetBlock()) }
				return false
			}
			if (sources.isNotEmpty()
				&& (this !is L2_MOVE<*> || allTargets.size > targets.size))
			{
				// We have a defined source and at least one notDefined target.
				// Emit a move.
				val source = sources.first()
				val restriction = manifest.restrictionFor(source)
					.intersection(write.restriction())
				val move = write.kind.dynamicMove(
					source,
					allTargets.toSet(),
					manifest,
					restriction)
				generator.addInstruction(move)
				edgeToTake?.let { generator.jumpTo(it.targetBlock()) }
				return false
			}
		}
		return true
	}

	/**
	 * Answer the only outgoing edge along which the given write of this
	 * control flow instruction takes place, or `null` if the write takes place
	 * along every edge or along several (see [writesAndPurposesDo]).
	 *
	 * @param write
	 *   One of this instruction's [writeOperands].
	 * @return
	 *   The [L2PcOperand] of the write, or `null`.
	 */
	private fun edgeOfSingleWrite(write: L2WriteOperand<*>): L2PcOperand?
	{
		var writePurpose: Purpose? = null
		writesAndPurposesDo { each, purpose ->
			if (each === write) writePurpose = purpose
		}
		val purpose = writePurpose ?: return null
		val edges = mutableListOf<L2PcOperand>()
		edgesAndPurposesDo { edge, edgePurpose ->
			if (edgePurpose == purpose) edges.add(edge)
		}
		return edges.singleOrNull()
	}

	/**
	 * This instruction was just added to its [L2BasicBlock].
	 *
	 * @param manifest
	 *   The [L2ValueManifest] that is active where this instruction was just
	 *   added to its [L2BasicBlock].
	 */
	open fun justAdded(
		manifest: L2ValueManifest
	) = manifest.run {
		// This should be overridden in L2ControlFlowInstruction.
		assert(!altersControlFlow)
		if (isEntryPoint)
		{
			assert(basicBlock().instructions().single() == this@L2Instruction)
		}
		operands.forEach { it.setInstruction(this@L2Instruction) }
		if (manifest.hasEliminatedPhis)
		{
			// Remove register definitions for any registers that are about to
			// be overwritten by this instruction.
			val registersToBeOverwritten =
				writeOperands.mapToSet { it.register() }
			manifest.removeRegisters(registersToBeOverwritten)
		}
		instructionWasAdded(manifest)
		readOperands.forEach { read ->
			// Phi instructions shouldn't attempt to strengthen restrictions in the
			// manifest for reads, since those reads are actually in the context of
			// the corresponding incoming edge's manifest.
			if (this@L2Instruction !is L2_PHI<*>)
			{
				// It's not a phi, so narrow the restriction in the read if
				// necessary.  Phis mustn't do this, since their reads are in
				// the context of an incoming edge's manifest.
				manifest.updateRestriction(read.semanticValue()) {
					read.restriction
				}
			}
			read.restrict { manifest.restrictionFor(read) }
		}
		writeOperands.forEach { write ->
			manifest.updateRestriction(write.pickSemanticValue()) {
				write.restriction()
			}
			// Narrow the restriction in the write if necessary.
			write.restrict { manifest.restrictionFor(write) }
		}
	}

	/**
	 * This is the operation for the given instruction, which was just added to
	 * its basic block.  Do any post-processing appropriate for having added
	 * the instruction.  Its operands have already had their instruction fields
	 * set to the given instruction.
	 *
	 * Automatically handle [L2WriteOperand]s that list a
	 * [L2NamedOperandType.Purpose] in their corresponding [L2NamedOperandType],
	 * ensuring the write is only considered to happen along the edge
	 * ([L2PcOperand]) having the same purpose.  Subclasses may want to do
	 * additional postprocessing.
	 *
	 * @param manifest
	 *   The [L2ValueManifest] that is active at this instruction.
	 */
	open fun instructionWasAdded(
		manifest: L2ValueManifest)
	{
		// Process all operands without a purpose first.
		operandsWithNamedTypesDo { operand, namedOperandType ->
			namedOperandType.purpose ?: run {
				operand.instructionWasAdded(manifest)
			}
		}
		// Track a copy of the manifest for each purpose that occurs in a
		// non-edge operand, applying their effects.
		val manifestByPurposeOrdinal =
			arrayOfNulls<L2ValueManifest>(Purpose.entries.size)
		operandsWithNamedTypesDo { operand, namedOperandType ->
			val purpose = namedOperandType.purpose
			if (purpose != null
				&& operand !is L2PcOperand
				&& operand !is L2PcVectorOperand)
			{
				var manifestCopy = manifestByPurposeOrdinal[purpose.ordinal]
				if (manifestCopy === null)
				{
					manifestCopy = L2ValueManifest(manifest)
					manifestByPurposeOrdinal[purpose.ordinal] = manifestCopy
				}
				operand.instructionWasAdded(manifestCopy)
			}
		}
		// Now plug the suitably-purposed manifest copies into each edge.
		operandsWithNamedTypesDo { operand, namedOperandType ->
			val purpose = namedOperandType.purpose
			when
			{
				purpose == null -> { }
				operand is L2PcOperand ->
				{
					operand.instructionWasAdded(
						manifestByPurposeOrdinal[purpose.ordinal] ?: manifest)
				}
				operand is L2PcVectorOperand ->
				{
					val manifestCopy =
						manifestByPurposeOrdinal[purpose.ordinal] ?: manifest
					operand.edges.forEach { edge ->
						edge.instructionWasAdded(manifestCopy)
					}
				}
			}
		}
	}

	/**
	 * This instruction was just added to its [L2BasicBlock] as part of an
	 * optimization pass.
	 */
	fun justInserted()
	{
		assert(basicBlock != null)
		operands.forEach { it.setInstruction(this) }
		if (isEntryPoint)
		{
			assert(
				basicBlock().instructions().all {
					it is L2_PHI<*> || it == this
				}
			) {
				"Entry point instruction must be after phis"
			}
		}
		operands.forEach {
			it.instructionWasInserted(this)
		}
	}

	/**
	 * This instruction was just removed from its [L2BasicBlock]'s list of
	 * instructions, and needs to finish its removal by breaking back-pointers,
	 * plus whatever else specific operands need to do when they're no longer
	 * considered part of the code.
	 */
	fun justRemoved()
	{
		operands.forEach(L2Operand::instructionWasRemoved)
		operands.forEach { it.setInstruction(null) }
		basicBlock = null
	}

	/**
	 * Remove this instruction from its current [L2BasicBlock], and insert it at
	 * the specified index in the [newBlock]'s instructions.
	 */
	fun moveToBlock(newBlock: L2BasicBlock, index: Int)
	{
		val oldBlock = basicBlock!!
		oldBlock.instructions().remove(this)
		basicBlock = newBlock
		newBlock.instructions().add(index, this)
		// A control flow instruction must end its new block.  The blocks'
		// successor edges follow from their final instructions.
		assert(!altersControlFlow
			|| index == newBlock.instructions().size - 1)
	}

	/**
	 * Answer whether this instruction should be emitted during final code
	 * generation (from the non-SSA [L2ControlFlowGraph] into a flat
	 * sequence of `L2Instruction`s.  Allow the operation to decide.
	 *
	 * @return
	 *   Whether to preserve this instruction during final code generation.
	 */
	open val shouldEmit get() = true

	/**
	 * Answer a collection of [L2ReadBoxedOperand]s that this instruction reads.
	 * Reads that can't destroy the value, or modify it in any detectable way,
	 * can be omitted.
	 */
	open val readsThatMightDestroy: List<L2ReadBoxedOperand>
		get() = readOperands.filterIsInstance<L2ReadBoxedOperand>()

	/**
	 * Print the instruction, using the layout's operandFields for the operand
	 * names and other information shared by instances of the same instruction
	 * subclass.
	 */
	override fun toString() = toString(false, false)

	/**
	 * Print the instruction, using the layout's operandFields for the operand
	 * names and other information shared by instances of the same instruction
	 * subclass.
	 *
	 * @param ignoreMisconnections
	 *   If true, don't bring attention to the lack of backlink to the
	 *   instruction, as that's normal for a postponed instruction.
	 * @param omitEmptyWrite
	 *   If true, *omit* writes to an empty set of semantic values, which is
	 *   normal for a postponed instruction.
	 */
	fun toString(
		ignoreMisconnections: Boolean,
		omitEmptyWrite: Boolean
	) = buildString {
		val instruction = this@L2Instruction
		var pairs = mutableListOf<Pair<String, L2Operand>>()
		operandsWithNamedTypesDo { operand, namedOperandType ->
			if (!namedOperandType.hideInAllVisualizations
				&& (operand !is L2WriteOperand<*>
					|| !omitEmptyWrite
					|| operand.semanticValues().isNotEmpty()))
			{
				pairs.add(namedOperandType.name to operand)
			}
		}
		if (pairs.size == 1)
		{
			val (name, operand) = pairs.single()
			val operandString =
				increaseIndentation(operand.toString(ignoreMisconnections), 2)
			append("${instruction.name}: $name = $operandString")
		}
		else
		{
			append("${instruction.name}")
			if (pairs.isNotEmpty()) append(":\n\t")
			pairs.joinTo(this, "\n\t") { (name, operand) ->
				val operandString =
					increaseIndentation(operand.toString(ignoreMisconnections), 2)
				"$name = $operandString"
			}
		}
	}

	/**
	 * Output this instruction to the given builder, invoking the given lambda
	 * with a boolean to turn warning style on or off, if tracked by the caller.
	 *
	 * @receiver
	 *   Where to write the description of this instruction.
	 * @param desiredOperandTypes
	 *   Which [L2OperandType]s to include.
	 * @param ignoreMisconnections
	 *   If true, suppress presenting warnings for misconnected operands.
	 * @param warningStyleChange
	 *   A lambda that takes `true` to start the warning style at the
	 *   current builder position, and `false` to end it.  It must be invoked in
	 *   (true, false) pairs.
	 */
	open fun StringBuilder.appendToWithWarnings(
		desiredOperandTypes: Set<L2OperandType>,
		ignoreMisconnections: Boolean,
		warningStyleChange: (Boolean)->Unit)
	{
		renderPreamble()
		operandsWithNamedTypesDo { operand, namedOperandType ->
			if (!namedOperandType.hideInAllVisualizations)
			{
				if (namedOperandType.operandType() in desiredOperandTypes)
				{
					append("\n\t")
					append(namedOperandType.name())
					append(" = ")
					operand.run {
						appendWithWarningsTo(
							1, ignoreMisconnections, warningStyleChange)
					}
				}
			}
		}
	}

	/**
	 * Produce a sensible preamble for the textual rendition of the specified
	 * [L2Instruction] that includes the [offset][L2Instruction.offset] and
	 * [name][toString] of the instruction.
	 *
	 * @receiver
	 *   The [StringBuilder] to which the preamble should be written.
	 */
	fun StringBuilder.renderPreamble()
	{
		if (offset != -1)
		{
			append(offset)
			append(". ")
		}
		append(name)
	}

	/**
	 * If this instruction includes a move from a source register to this
	 * [destinationRegister], return that source.  Otherwise return null.
	 * This should only be called if this instruction contains a write to that
	 * register.
	 */
	open fun sourceOfMoveToRegister(
		destinationRegister: L2Register<*>
	): L2Register<*>? = null

	/**
	 * The priority with which [L2RegisterColorer] considers coalescing each
	 * register this instruction moves (see [sourceOfMoveToRegister]).
	 * Coalescing one pair of registers can rule out coalescing another, so
	 * the moves whose elision saves the most are considered first, those of
	 * higher priority before those of lower, such as a move that happens on
	 * every iteration of a loop before one that happens only once.
	 */
	open val moveCoalescingPriority: Int get() = 0

	/**
	 * Create an equivalent of this instruction, transforming each [L2Operand]
	 * through the given [L2Regenerator].  Don't do deeper processing than just
	 * transforming each operand in the copy.
	 *
	 * @param regenerator
	 *   The [L2Regenerator] by which to transform the given instruction.
	 * @return
	 *   A new instruction like the given one.
	 */
	open fun transformedByRegenerator(
		regenerator: L2Regenerator
	): L2Instruction
	{
		val manifest = regenerator.currentManifest
		if (readOperands.any { manifest.restrictionFor(it).isImpossible }
			|| hasImpossibleWritesAlongDecidingEdges(manifest))
		{
			return regenerator.impossibleCodeInstruction()
		}
		if (regenerator.mode is WithFixedRegisterMap
			|| !altersControlFlow
			|| this is L2_SAVE_ALL_AND_PC_TO_INT
			|| this is L2_CREATE_CONTINUATION)
		{
			return clone().also { clone ->
				layout.updateOperands(clone, regenerator::transformOperand)
			}
		}
		// See if some paths were found to be impossible in a previous pass.
		// If every path that decides reachability is impossible, this
		// instruction can't be reached, so rewrite it as impossible.  If only
		// some are, the generator drops them when it adds the instruction
		// (see L2Generator.knownImpossibleBlocks).
		val impossible = targetEdges.filter { originalEdge ->
			originalEdge.targetBlock().instructions().last() is
				L2_IMPOSSIBLE_CODE
		}
		if (impossible.isNotEmpty()
			&& reachabilityDecidingEdges.all { edge ->
				impossible.any { it === edge }
			})
		{
			return regenerator.impossibleCodeInstruction()
		}
		readOperands.forEach { read ->
			if (manifest.restrictionFor(read).isImpossible)
			{
				// Even though we're attempting to generate this instruction, a
				// condition exists in the ancestry that makes the instruction
				// unreachable, even though branches leading to the current
				// block didn't detect it.  Just write an L2_IMPOSSIBLE_CODE
				// instruction instead, and hope it really isn't hiding a bug,
				// since it shouldn't be executed at runtime.  This instruction
				// will propagate backward in a later pass, eventually
				// eliminating the arm of the branch instruction that led to it.
				return regenerator.impossibleCodeInstruction()
			}
		}
		return clone().also { clone ->
			layout.updateOperands(clone, regenerator::transformOperand)
		}
	}

	/**
	 * Create an equivalent of this instruction, transforming each
	 * [L2ReadOperand] through the given [transformer].  Don't do deeper
	 * processing than just transforming the operands in the copy.
	 *
	 * @param transformer
	 *   A function mapping each [L2ReadOperand] to itself or a new one of the
	 *   same type.
	 * @return
	 *   A new instruction like the given one.
	 */
	open fun transformEachRead(
		transformer: (L2ReadOperand<*>)->L2ReadOperand<*>
	): L2Instruction
	{
		val clone = clone()
		layout.updateOperands(clone) { it.transformEachRead(transformer) }
		return clone
	}

	/**
	 * Create an equivalent of this instruction, transforming each
	 * [L2WriteOperand] through the given [transformer].  Don't do deeper
	 * processing than just transforming the operands in the copy.
	 *
	 * @param transformer
	 *   A function mapping each [L2WriteOperand] to itself or a new one of the
	 *   same type.
	 * @return
	 *   A new instruction like the given one.
	 */
	open fun transformEachWrite(
		transformer: (L2WriteOperand<*>)->L2WriteOperand<*>
	): L2Instruction
	{
		val clone = clone()
		layout.updateOperands(clone) { it.transformEachWrite(transformer) }
		return clone
	}

	/**
	 * This instruction has no side-effect.  Ensure this instruction or an
	 * equivalent effect is added as a postponed instruction in the generator's
	 * current manifest.
	 */
	open fun postponeInstruction(generator: L2GeneratorInterface)
	{
		assert(canBePostponed(generator.currentManifest))
		val originalWrite = writeOperands.single()
		assert(originalWrite.semanticValues().isNotEmpty())
		val kind = originalWrite.kind
		val manifest = generator.currentManifest
		// See if there's already an existing equivalent value.
		val existing = originalWrite.semanticValues()
			.firstNotNullOfOrNull {
				manifest.equivalentLiveSemanticValue(it, kind.cast())
			}
		if (existing != null)
		{
			// Just augment the existing synonym.
			val newRestriction = manifest.restrictionFor(existing)
				.intersection(originalWrite.restriction())
			if (newRestriction.isImpossible)
			{
				// Emit an instruction that notes the impossibility of this
				// path.
				generator.addInstruction(generator.impossibleCodeInstruction())
			}
			manifest.agglomerateSynonym(
				originalWrite.semanticValues() + existing,
				newRestriction)
			return
		}
		manifest.agglomerateSynonym(
			originalWrite.semanticValues(),
			originalWrite.restriction())
		// The value's existence and synonymy may be enough to produce it again
		// when it is needed, in which case nothing is recorded.
		if (canBeElidedFromPostponement(manifest)) return
		manifest.recordPostponedInstruction(
			originalWrite.pickSemanticValue(),
			clone().apply {
				writeOperands[0].retroactivelySetSemanticValues(emptySet())
			})
	}

	/**
	 * After transformation, analyze and optionally rewrite this instruction.
	 *
	 * The typical pattern:
	 * 1. Strengthen write restrictions based on read restrictions,
	 * 2. Check for constant folding opportunities,
	 * 3. Return replacement instruction or this.
	 *
	 * @return
	 *   The instruction to emit, or null if it already handled emission.
	 */
	open fun L2GeneratorInterface.analyzeAndOptionallyRewrite(): L2Instruction?
	{
		return this@L2Instruction
	}

	/**
	 * Given this instruction, which is already a transformation of the same
	 * kind of instruction from an earlier graph, write to the regenerator an
	 * equivalent instruction or series of replacement instructions.  An
	 * instruction that can be postponed is postponed, through
	 * [unaryPlus][L2GeneratorInterface.unaryPlus], so a regeneration in
	 * [BySemanticValue] mode moves it toward its uses; to emit it at this
	 * point instead, use [forceTransformedInstruction].
	 *
	 * @receiver
	 *   The [L2GeneratorInterface] on which to emit the transformed
	 *   instruction.
	 */
	open fun L2GeneratorInterface.emitTransformedInstruction(): Unit
	{
		analyzeAndOptionallyRewrite()?.let { +it }
	}

	/**
	 * Like [emitTransformedInstruction], but emit the instruction at this
	 * point even if it could be postponed, as when it has been decided not to
	 * postpone it.  An instruction that cannot be postponed is emitted at once
	 * by [emitTransformedInstruction] anyway, so its own specialization of that
	 * operation still applies.
	 *
	 * @receiver
	 *   The [L2GeneratorInterface] on which to emit the transformed
	 *   instruction.
	 */
	fun L2GeneratorInterface.forceTransformedInstruction()
	{
		if (!canBePostponed(currentManifest))
		{
			emitTransformedInstruction()
			return
		}
		analyzeAndOptionallyRewrite()?.let(::addInstruction)
	}

	/**
	 * Try to produce the value written by this instruction, from a previous
	 * graph, without regenerating the instruction itself.  This applies only
	 * to an instruction that [canBePostponed], which has no side effects and
	 * a single write.  If the write names a constant, or its restriction is
	 * one, emit a constant move into those of its semantic values that are
	 * not yet live.  Otherwise, if some semantic value of the write has an
	 * equivalent that is live in the current manifest, emit a move from it
	 * into those that are not yet live, or, if all of them are live already,
	 * merge their synonyms.  In each of these cases answer `true`.
	 * Otherwise generate nothing, and answer `false`, so that the caller
	 * regenerates the instruction.
	 *
	 * @receiver
	 *   The [L2GeneratorInterface] on which emission should occur if possible.
	 * @return
	 *   Whether the value this instruction writes was produced without
	 *   regenerating the instruction.
	 */
	open fun L2GeneratorInterface.populateFromSourceInstructionIfPossible(
	): Boolean
	{
		// If it has side effect, do the default processing.
		if (!canBePostponed(currentManifest)) return false
		return populateForMoveTo(writeOperands.single())
	}

	private fun <K: RegisterKind<K>> L2GeneratorInterface.populateForMoveTo(
		write: L2WriteOperand<K>
	): Boolean
	{
		// See if there's an equivalent value alredy computed, and if so, just
		// move it to that write's destinations, eliding the sourceInstruction.
		val semanticValues = write.semanticValues()
		val unpopulated = semanticValues
			.filterNotTo(mutableSetOf()) {
				currentManifest.hasLiveSemanticValue(it, write.kind)
			}
		val constantSource = semanticValues.find(L2SemanticValue::isConstant)
		val constant =
			constantSource?.constant ?: write.restriction().constantOrNull
		if (constant != null)
		{
			// The value is known, so do a constant move if any destinations are
			// not yet populated.
			if (unpopulated.isNotEmpty())
			{
				write.moveConstantForWrite(constant, this)
			}
			return true
		}
		val possibleSources = semanticValues.mapNotNull {
			currentManifest.equivalentLiveSemanticValue(it, write.kind)
		}
		if (possibleSources.isEmpty()) return false
		if (unpopulated.isEmpty())
		{
			// All destination semantic values are already populated, so
			// there's no need to do anything else.  However, since we
			// know they're supposed to be equivalent to each other, we
			// merge their synonyms.  Note that since there won't be an
			// instruction to repeat this in subsequent passes, we'll
			// lose out on the values being synonymous, but at least we
			// can cause them now to all to have the intersection of the
			// restrictions.
			val synonymRepresentatives = possibleSources.mapToSet {
				currentManifest.semanticValueToSynonym(it)
					.pickSemanticValue()
			}.toList()
			for (i in 1 ..< synonymRepresentatives.size)
			{
				currentManifest.mergeExistingSemanticValues(
					synonymRepresentatives[0],
					synonymRepresentatives[i])
			}
			return true
		}
		// Not all destinations have been filled, so populate them with
		// a move.
		when (constantSource)
		{
			null ->
				+write.kind.dynamicMove(
					possibleSources.first(),
					unpopulated,
					currentManifest,
					write.restriction())

			else -> +write.kind.moveConstant(
				constantSource.constant!!,
				currentManifest.getDefinitionOrNull(constantSource, write.kind)
					?.let { unpopulated }
					?: (unpopulated + constantSource))
		}
		return true
	}

	/**
	 * Find the [currentEdge] within this [L2Instruction] and replace it with
	 * [newEdge].  Also set the operand's reference to the instruction.  Don't
	 * do any other adjustments.
	 */
	fun replaceEdgeWith(
		currentEdge: L2PcOperand,
		newEdge: L2PcOperand)
	{
		var found = 0
		layout.updateOperands(this) { operand ->
			when (operand)
			{
				currentEdge ->
				{
					found++
					newEdge.setInstruction(this)
					newEdge
				}
				is L2PcVectorOperand ->
				{
					var replacedCount = 0
					val newVector = operand.edges.map { edge ->
						if (edge == currentEdge)
						{
							++replacedCount
							newEdge.setInstruction(this)
							newEdge
						}
						else edge
					}
					if (replacedCount == 0) operand
					else
					{
						found += replacedCount
						val replacement = L2PcVectorOperand(newVector)
						replacement.setInstruction(this)
						replacement
					}
				}
				else -> operand
			}
		}
		assert(found == 1)
	}

	/**
	 * Examine each [L2ReadOperand], and if it's restricted to a constant,
	 * replace its register with a fresh one that has no definition. Do not do
	 * the additional step of removing [L2_MOVE_CONSTANT] instructions, as some
	 * could provide values through a phi (or its replacement non-SSA moves),
	 * and can't be removed. A separate pass will remove them if they're truly
	 * dead code.
	 *
	 * @param generator
	 *   The [L2GeneratorInterface] that's used to generate unique ids.
	 * @param registerToValueMap
	 *   A mutable map from the old graph's [L2Register] to the new graph's
	 *   [L2SemanticValue].
	 */
	open fun replaceConstantReads(
		generator: L2GeneratorInterface,
		registerToValueMap: MutableMap<L2Register<*>, L2SemanticValue>
	): Unit = generator.run {
		// Note: We have to run this against all readOperands, so don't replace
		// the count{} with any{}, which short-circuits.
		if (readOperands
			.count { it.replaceIfConstantRead() } > 0)
		{
			// Rebuild the sourceRegisters list if anything changed.
			sourceRegisters.clear()
			operands.forEach { operand ->
				operand.addSourceRegistersTo(sourceRegisters)
			}
		}
	}

	/**
	 * Answer the [TypeRestriction] that this instruction's sole write operand
	 * is guaranteed to satisfy, given the [TypeRestriction]s that its read
	 * operands are now known to satisfy.  The default is to claim nothing
	 * beyond what the write operand already says.
	 *
	 * Operations whose output type is a function of their input types should
	 * override this, and should compute the answer with the *same* helper that
	 * their [emitTransformedInstruction] uses, so that the eager narrowing
	 * performed by [narrowedForManifest] cannot drift from what is ultimately
	 * emitted.
	 *
	 * @param readRestrictions
	 *   The [TypeRestriction]s of this instruction's [readOperands], in order.
	 * @return
	 *   The implied [TypeRestriction] for the sole write operand.
	 */
	open fun impliedWriteRestriction(
		readRestrictions: List<TypeRestriction>
	): TypeRestriction = writeOperands.single().restriction()

	/**
	 * This instruction's [writeOperands] is singular.  Narrow its restriction
	 * to conform with the manifest's entry for the write, which must be
	 * present.  This instruction must not be postponed, and therefore must have
	 * semantic values present in its write.
	 *
	 * This **mutates the receiver**, so it must only ever be sent to an
	 * instruction that is not shared.  In particular, a postponed instruction
	 * held in a [L2ValueManifest] is reachable from every manifest descended
	 * from the one that recorded it – including both outbound edges of a
	 * branch, where the narrowings are contradictory – so a postponed
	 * instruction must be cloned before being refreshed.
	 *
	 * @param manifest
	 *   The [L2ValueManifest] supplying the current restrictions.
	 */
	fun refreshRestrictionsFrom(manifest: L2ValueManifest)
	{
		if (!manifest.caresAboutSemanticValues) return
		if (altersControlFlow) return
		if (writeOperands.size != 1) return
		val write = writeOperands.single()
		assert(write.semanticValues().isNotEmpty())
		write.restrict {
			manifest.restrictionFor(write.pickSemanticValue())
		}
	}

	/**
	 * This instruction is currently postponed in the given [L2ValueManifest],
	 * and something it reads may since have been narrowed.  If any of its write
	 * operands can be strengthened, answer a clone with the tighter restriction
	 * for those writes, otherwise answer `null` to indicate that nothing
	 * changed.
	 *
	 * The receiver is never modified, since postponed instructions are shared
	 * between manifests – see [refreshRestrictionsFrom].
	 *
	 * @param manifest
	 *   The [L2ValueManifest] in which this instruction is postponed.
	 * @return
	 *   A narrowed clone, or `null` if no read was narrowed.
	 */
	open fun narrowedForManifest(
		manifest: L2ValueManifest,
		synonym: L2Synonym
	): L2Instruction? = manifest.run {
		val write = writeOperands.single()
		// It's a postponed instruction.
		assert(write.semanticValues().isEmpty())
		if (!manifest.caresAboutSemanticValues) return null

		// Check if any read has been narrowed to a constant. If so, or if any
		// read's restriction is strictly stronger than what we'd expect for a
		// non-specialized read, return a clone for re-emission and specialization.
		// If a read's semantic value doesn't exist in this manifest, it hasn't been
		// generated in this control path yet, so check only its own constant.
		val anyConstantRead = readOperands.any { read ->
			val sv = read.semanticValue()
			if (sv.isConstant) return@any true
			val equivalent = equivalentSemanticValue(sv)
			equivalent != null && stateOrNull(equivalent)?.restriction?.isConstant == true
		}
		if (!anyConstantRead) return null

		return clone()
	}

	/**
	 * We're generating in [BySemanticValue] mode, and we have decided that this
	 * postponed instruction (cloned from the original graph) needs to be
	 * cloned and emitted in the new graph.  If the instruction uses
	 * values that are not yet available in registers due to postponement, first
	 * translate the instructions that produce those values.
	 *
	 * This instruction must not currently be in the current
	 * `postponedInstructions` map.
	 *
	 * Subclasses may choose to look up any still-postponed predecessor
	 * instructions, and perform instruction-specific special transformations as
	 * they slip past this instruction.  Variable elision uses this technique,
	 * allowing an [L2_CREATE_VARIABLE] to slip past an [L2_GET_VARIABLE], by
	 * emitting a move (of the initialization value of the create-variable) in
	 * place of the get.
	 *
	 * @receiver
	 *   The [L2GeneratorInterface] on which to generate.
	 */
	open fun L2GeneratorInterface.forcePostponedTranslationNow()
	{
		basicForcePostponedTranslationNow()
	}

	/**
	 * The default implementation of [forcePostponedTranslationNow], since super
	 * is not supported in Kotlin for methods with an extra receiver.
	 */
	fun L2GeneratorInterface.basicForcePostponedTranslationNow()
	{
		if (canBePostponed(currentManifest))
		{
			// If we already have a live value for each of the *writes* of this
			// instruction, we can elide the instruction and write extending
			// moves instead.
			writeOperands.forEach { write ->
				currentManifest.agglomerateSynonym(
					write.semanticValues(), write.restriction())
			}
		}
		// At least one write didn't have a semantic value already populated (or
		// the instruction has a side-effect), so we have to emit the postponed
		// instruction.  Emit any necessary predecessors first.
		readOperands.forEach { read ->
			currentManifest.check() //TODO Remove
			forceTranslationForRead(read.semanticValue(), read.kind)
			currentManifest.check() //TODO Remove
		}
		cloneFor(this).run {
			// The operands were captured when this instruction was postponed,
			// possibly above branches that have since narrowed what it reads.
			// Refresh before emitting, so that the operation gets its chance to
			// specialize or fold against what is known here.  Safe to mutate,
			// since this is a clone.
			refreshRestrictionsFrom(currentManifest)
			forceTransformedInstruction()
		}
	}

	/**
	 * We're doing mutability analysis to determine where to insert
	 * [L2_MAKE_IMMUTABLE] instructions in an [L2ControlFlowGraph].  This call
	 * happens for instructions in program order (neglecting loops). The caller
	 * is tracking when a register's value is used for the first time, and if
	 * it's used later in the same block or is live along an outbound edge.
	 * Essentially, make the value immutable at its first use if it will be used
	 * more than once in a way that could destroy it.
	 *
	 * The control flow graph containing this instruction is assumed no longer
	 * to be in SSA form, and only the register information is considered, not
	 * the semantic values.
	 *
	 * @param firstUses
	 *   The map from [L2BoxedRegister] to its block's index of the instruction
	 *   that first uses it, and the [L2ReadBoxedOperand] that does the read.
	 * @param mutables
	 *   The set of registers that might still be mutable when this instruction
	 *   is reached in the analysis.
	 */
	open fun propagateMutability(
		firstUses: MutableMap<L2BoxedRegister, Pair<Int, L2ReadBoxedOperand>>,
		mutables: MutableSet<L2BoxedRegister>)
	{
		destinationRegisters
			.filterIsInstance<L2BoxedRegister>()
			.forEach { writeReg ->
				firstUses.remove(writeReg)
				mutables.remove(writeReg)
				mutables.add(writeReg)
			}
	}

	/**
	 * Translate the [L2Instruction] into corresponding JVM instructions.
	 *
	 * @receiver
	 *   The [JVMTranslator] responsible for the translation.
	 */
	abstract fun JVMTranslator.translateToJVM()

	/**
	 * Answer the [L2BasicBlock] to which this instruction belongs.  Fail if it
	 * has not yet been added to a basic block.
	 *
	 * @return
	 *   This instruction's [L2BasicBlock].
	 */
	fun basicBlock(): L2BasicBlock = basicBlock!!

	/**
	 * Answer true iff this instruction is in an [L2BasicBlock].
	 */
	val hasBeenEmitted: Boolean get() = basicBlock !== null

	/**
	 * Determine if this instruction is a place-holding instruction that will be
	 * re-emitted as an arbitrary graph of instructions at some point, via
	 * [generateReplacement].
	 */
	open val isPlaceholder: Boolean get() = false

	/**
	 * Now that chunk optimization has completed, remove information from this
	 * instruction that will no longer be needed in the finished chunk.  Note
	 * that during subsequent inlining of this chunk at a call site, the type
	 * and synonym information will be reconstructed without too much cost.
	 */
	fun postOptimizationCleanup()
	{
		sourceRegisters.clear()
		destinationRegisters.clear()
		for (operand in operands)
		{
			// Note that this includes L2PcOperands, all edges.
			operand.postOptimizationCleanup()
		}
	}

	/**
	 * Returns a list of [L2SplitCondition]s which, if they were satisfied at
	 * this instruction, would be likely to lead to a useful optimization.  If
	 * this condition is determined to be true at some upstream edge, but will
	 * be destroyed after merging control flow, the graph between that edge and
	 * this instruction will be "split" into a duplicate subgraph, allowing that
	 * condition to be preserved.  This eliminates extra type tests, unboxing to
	 * int registers, recomputing stable primitives, etc.
	 *
	 * @receiver
	 *   The [PostPhiData] that's present in the block where this instruction
	 *   occurs.
	 * @return A [List] of [L2SplitCondition] to watch for upstream.
	 */
	open fun PostPhiData.interestingConditions(
	): List<L2SplitCondition?> = emptyList()

	/**
	 * Given a [writeOperand] from this instruction, and a [restriction] that is
	 * an interesting condition for it to satisfy, update the
	 * [RestrictionTracer] to ensure any ancestor values will be traced, but
	 * perhaps with a transformed restriction.  The transformation can be
	 * boxing/unboxing, mapping from a [TypeTag]'s numerical restriction to a
	 * restriction on the underlying value's suprema, etc.
	 */
	open fun RestrictionTracer.traceCandidateSplitConditions(
		writeOperand: L2WriteOperand<*>,
		restriction: TypeRestriction)
	{
		// Do nothing by default.
	}

	/**
	 * Given a [writeOperand] from this instruction, whose value it would be
	 * profitable to know exactly, as the given [knowledge] says, pass that
	 * wish back to whichever of this instruction's inputs would determine it
	 * exactly, through the [KnownExactlyTracer].  An instruction whose output
	 * is its input, perhaps in another form, passes the same wish back; one
	 * that extracts an object's variant id turns a wish for a constant id into
	 * a wish for the object's variant.  By default the wish goes no further.
	 *
	 * @param writeOperand
	 *   The [L2WriteOperand] of this instruction whose value is wished to be
	 *   known exactly.
	 * @param knowledge
	 *   What it would be profitable to know exactly about that value.
	 */
	open fun KnownExactlyTracer.traceKnownExactly(
		writeOperand: L2WriteOperand<*>,
		knowledge: KnownExactly)
	{
		// Do nothing by default.
	}

	/**
	 * Answer which of the given [L2SplitCondition]s, wished for downstream,
	 * this instruction could make true along the given outgoing edge when the
	 * graph is regenerated, although they do not hold there now.  Code
	 * splitting treats such a condition as possible along that edge, so the
	 * wish survives to split the graph below it, and has the instruction
	 * [emitExpandedInstruction] during the regeneration.
	 *
	 * An [L2_LOOKUP_BY_VALUES], for example, can determine the function it
	 * looks up along each path of the dispatch logic it expands into, and an
	 * [L2_INVOKE] can produce a result of a narrower type along the paths on
	 * which its function becomes known.
	 *
	 * @param edge
	 *   One of this instruction's outgoing [L2PcOperand]s.
	 * @param conditions
	 *   The conditions that might be wished for along that edge.
	 * @return
	 *   The subset of the conditions that this instruction can make true
	 *   along the edge.
	 */
	open fun conditionsSatisfiableByExpansion(
		edge: L2PcOperand,
		conditions: Set<L2SplitCondition>
	): Set<L2SplitCondition> = emptySet()

	/**
	 * Given this instruction, which is already a transformation of the same
	 * kind of instruction from an earlier graph, write to the regenerator the
	 * code that makes true the conditions it said it could along its edges
	 * (see [conditionsSatisfiableByExpansion]), because something downstream
	 * wishes for them.  By default, emit it as [emitTransformedInstruction]
	 * would.
	 *
	 * @receiver
	 *   The [L2GeneratorInterface] on which to emit the expansion.
	 */
	open fun L2GeneratorInterface.emitExpandedInstruction()
	{
		emitTransformedInstruction()
	}

	/**
	 * Answer whether [emitTransformedInstruction] would rewrite this
	 * instruction into something better whenever the graph is regenerated,
	 * whatever is wished for, so that code splitting regenerates the graph
	 * even when it has nothing to split.
	 *
	 * @receiver
	 *   The [PostPhiData] of the block in which this instruction occurs.
	 * @return
	 *   Whether a regeneration would rewrite this instruction.
	 */
	open fun PostPhiData.rewritesWhenRegenerated(): Boolean = false

	/**
	 * Output this [L2Instruction] compactly to the builder.
	 *
	 * @param builder
	 *   The [StringBuilder] on which to write this instruction compactly.
	 */
	open fun simpleAppendTo(builder: StringBuilder)
	{
		builder.renderPreamble()
		val targets = mutableListOf<String>()
		val sources = mutableListOf<String>()
		val commands = mutableListOf<String>()
		operandsWithNamedTypesDo { operand, namedOperandType ->
			if (!namedOperandType.hideInSimpleVisualization
				&& !namedOperandType.hideInAllVisualizations)
			{
				operand.simpleAppendOperand(commands, sources, targets)
			}
		}
		val hasTargets = targets.isNotEmpty()
		val hasSources = sources.isNotEmpty() || commands.isNotEmpty()
		when
		{
			hasTargets && hasSources ->
			{
				builder.append(": ")
				targets.joinTo(builder)
				builder.append(" ⇦ ")
				commands.joinTo(builder, "/")
				sources.joinTo(builder, ", ")
			}
			hasTargets ->
			{
				builder.append(": → ")
				targets.joinTo(builder)
			}
			hasSources ->
			{
				builder.append(": ")
				commands.joinTo(builder, "/")
				sources.joinTo(builder, ", ")
			}
		}
	}

	/**
	 * Compare this [L2Instruction] to an [other] one, to detirmine whether the
	 * two postponed instructions can be combined into one at a control flow
	 * merge point.
	 */
	open fun equivalentTo(other: L2Instruction): Boolean
	{
		if (javaClass != other.javaClass) return false
		return operands.zip(other.operands).all { (a, b) -> a.equivalentTo(b) }
	}

	/**
	 * Compute a hash value that's stable for this instruction, such that two
	 * instructions
	 */
	open val equivalentHash: Int
		get() = combine3(
			javaClass.hashCode(),
			operands.sumOf(L2Operand::equivalentHash),
			0x59547A47)

	/**
	 * Generically render all [operands][L2Operand] of this [L2Instruction],
	 * except for those linked to the given [Field]s.
	 *
	 * @receiver
	 *   The [StringBuilder] to which the rendition should be written.
	 * @param excludedFields
	 *   The vararg array of [fields][KProperty] whose corresponding
	 *   [L2Operand]s should be excluded.
	 * @param desiredOperandTypes
	 *   The [L2OperandType]s of [L2Operand]s to be included in generic
	 *   renditions. Customized renditions may not honor these types.
	 */
	fun StringBuilder.renderOperandsExcludingFields(
		desiredOperandTypes: Set<L2OperandType>,
		vararg excludedFields: KMutableProperty0<out L2Operand>)
	{
		val excludedNames = excludedFields.mapTo(mutableSetOf()) { it.name }
		operandsWithNamedTypesDo { operand, namedOperandType ->
			if (namedOperandType.operandType in desiredOperandTypes
				&& namedOperandType.name !in excludedNames)
			{
				append("\n\t")
				append(namedOperandType.name())
				append(" = ")
				append(increaseIndentation(operand.toString(), 2))
			}
		}
	}

	/**
	 * Produce a map from my edges to suitable short names for them for labeling
	 * a visualized graph.
	 */
	open fun suggestVisualPortNames(): Map<L2PcOperand, String> = buildMap {
		operandsWithNamedTypesDo { operand, namedOperandType ->
			when (operand)
			{
				is L2PcOperand -> put(operand, namedOperandType.name)
				is L2PcVectorOperand ->
				{
					operand.edges.forEachIndexed { i, edge ->
						put(edge, "${namedOperandType.name} #${i+1}")
					}
				}
			}
		}
	}

	/**
	 * Given a [List] of [L2Instruction]s that represent the same effective
	 * instruction, produce a new instruction that has a suitable broadening of
	 * [TypeRestriction]s for [L2ReadOperand]s and [L2WriteOperand]s, and a
	 * narrowing of [L2SemanticValue]s in the [L2WriteOperand].  The first
	 * element of the list is the receiver.
	 *
	 * @param instructionsToMerge
	 *   The [List] of instructions to combine into one.  The first item of the
	 *   list is the receiver.
	 */
	open fun mergeInstructions(
		instructionsToMerge: List<L2Instruction>
	): L2Instruction
	{
		assert(this == instructionsToMerge[0])
		val operandsByInstruction = instructionsToMerge.map { instruction ->
			assert(instruction.javaClass == javaClass)
			instruction.operands
		}
		val newInstruction = clone()
		var i = 0
		newInstruction.layout.updateOperands(newInstruction) { operand ->
			val originalOperands = operandsByInstruction.map { it[i] }
			assert(originalOperands.mapToSet { it.javaClass }.size == 1)
			i++
			val clone = originalOperands[0].clone()
			clone.mergeFromOperands(originalOperands)
			clone
		}
		return newInstruction
	}

	/**
	 * Update the given data structures to accomodate this instruction's effect.
	 *
	 * @param firstUses
	 *   The positions within this instruction's block where a register is used
	 *   for the first time.
	 * @param insertions
	 *   The positions at which to insert an [L2_MAKE_IMMUTABLE] for a register.
	 * @param mutables
	 *   The registers that might still be mutable at this instruction.
	 * @param uniqueGenerator
	 *   A nullary function to produce an [Int] unique to the current
	 *   [L2Generator].
	 */
	open fun processForMakeImmutable(
		firstUses: MutableMap<L2BoxedRegister, Pair<Int, L2ReadBoxedOperand>>,
		insertions: MutableList<Pair<Int, L2ReadBoxedOperand>>,
		mutables: MutableSet<L2BoxedRegister>,
		uniqueGenerator: ()->Int)
	{
		val instruction = this
		instruction.readsThatMightDestroy.forEach { read ->
			if (read.isImmutableForEmittedInstruction()) return@forEach
			val readReg = read.register()
			val pair = firstUses[readReg]
			when
			{
				pair !== null ->
				{
					// We just hit the second use within the block.
					insertions.add(pair)
					// It's no longer mutable.
					mutables.remove(readReg)
					firstUses.remove(readReg)
				}

				readReg in mutables ->
				{
					// Record this first use of a mutable.
					firstUses[readReg] =
						basicBlock!!.instructions().indexOf(instruction) to
							read
				}
			}
		}
		// Deal with the register writes.
		instruction.propagateMutability(firstUses, mutables)
	}

	/**
	 * This class is a wrapper to facilitate matching postponed [L2Instruction]s
	 * from different incoming edges at a contral flow merge. Its equality and
	 * hash semantics defer to the wrapped instruction's [equivalentTo] and
	 * [equivalentHash].
	 *
	 * An [L2Synonym] is also captured.  This is the synonym that would be
	 * populated by the postponed instruction.
	 */
	data class InstructionEquivalence(
		val instruction: L2Instruction,
		val synonym: L2Synonym)
	{
		/** Cache the instruction's [equivalentHash] upon creation. */
		private val cachedHash =
			instruction.equivalentHash xor synonym.hashCode()

		override fun equals(other: Any?): Boolean =
			other is InstructionEquivalence
				&& cachedHash == other.cachedHash
				&& instruction.equivalentTo(other.instruction)
				&& synonym == other.synonym

		override fun hashCode(): Int = cachedHash

		override fun toString(): String = "EQ($instruction for $synonym)"

		/**
		 * The instruction must write only one value, so we can ask its write
		 * operand to tell us the kind of value it produces.
		 */
		val kind: RegisterKind<*> get() =
			instruction.writeOperands.single().kind
	}
}
