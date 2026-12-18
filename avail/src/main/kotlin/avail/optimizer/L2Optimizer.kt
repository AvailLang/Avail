/*
 * L2Optimizer.kt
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

import avail.AvailRuntimeSupport
import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.A_RegisterDump
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.i64
import avail.interpreter.execution.Interpreter
import avail.interpreter.execution.Interpreter.Companion.debugAvailableSplits
import avail.interpreter.levelTwo.L2Instruction
import avail.interpreter.levelTwo.L2JVMChunk
import avail.interpreter.levelTwo.L2NamedOperandType.Purpose
import avail.interpreter.levelTwo.L2OperandType.Companion.COMMENT
import avail.interpreter.levelTwo.L2OperandType.Companion.PC
import avail.interpreter.levelTwo.L2OperandType.Companion.PC_VECTOR
import avail.interpreter.levelTwo.L2OperandType.Companion.allOperandTypes
import avail.interpreter.levelTwo.operand.L2Operand
import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedVectorOperand
import avail.interpreter.levelTwo.operand.L2ReadOperand
import avail.interpreter.levelTwo.operand.L2ReadVectorOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedOperand
import avail.interpreter.levelTwo.operand.L2WriteOperand
import avail.interpreter.levelTwo.operation.L2ConditionalJump
import avail.interpreter.levelTwo.operation.L2_CREATE_CONTINUATION
import avail.interpreter.levelTwo.operation.L2_IMPOSSIBLE_CODE
import avail.interpreter.levelTwo.operation.L2_JUMP
import avail.interpreter.levelTwo.operation.L2_JUMP_BACK
import avail.interpreter.levelTwo.operation.L2_LOOKUP_BY_VALUES
import avail.interpreter.levelTwo.operation.L2_MAKE_IMMUTABLE
import avail.interpreter.levelTwo.operation.L2_MOVE
import avail.interpreter.levelTwo.operation.L2_MOVE_BOXED
import avail.interpreter.levelTwo.operation.L2_NOP
import avail.interpreter.levelTwo.operation.L2_PHI
import avail.interpreter.levelTwo.operation.L2_SAVE_ALL_AND_PC_TO_INT
import avail.interpreter.levelTwo.operation.L2_STRIP_MANIFEST
import avail.interpreter.levelTwo.operation.L2_UNREACHABLE_CODE
import avail.interpreter.levelTwo.operation.L2_VIRTUAL_CREATE_LABEL
import avail.interpreter.levelTwo.operation.numbers.L2_RECYCLE_IF_MUTABLE
import avail.interpreter.levelTwo.operation.tuples.L2_APPEND_TO_TUPLE
import avail.interpreter.levelTwo.register.BOXED_KIND
import avail.interpreter.levelTwo.register.L2BoxedRegister
import avail.interpreter.levelTwo.register.L2Register
import avail.interpreter.levelTwo.register.RegisterKind
import avail.optimizer.DataCouplingMode.FOLLOW_REGISTERS
import avail.optimizer.L2ControlFlowGraph.StateFlag
import avail.optimizer.L2ControlFlowGraph.StateFlag.IS_SSA
import avail.optimizer.L2Optimizer.GenerationMode.ByRegister
import avail.optimizer.L2Optimizer.GenerationMode.BySemanticValue
import avail.optimizer.L2Optimizer.GenerationMode.WithFixedRegisterMap
import avail.optimizer.jvm.CodeLoggingPathData
import avail.optimizer.jvm.JVMTranslator
import avail.optimizer.manifest.L2ValueManifest
import avail.optimizer.reoptimizer.EmbeddableCallSite
import avail.optimizer.reoptimizer.L2Inliner
import avail.optimizer.reoptimizer.L2Regenerator
import avail.optimizer.values.L2SemanticValue
import avail.performance.Statistic
import avail.performance.StatisticReport.L2_OPTIMIZATION_TIME
import avail.utility.Mutable
import avail.utility.Strings.increaseIndentation
import avail.utility.deepForEach
import avail.utility.intersects
import avail.utility.mapToSet
import avail.utility.notNullAnd
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.ArrayDeque
import java.util.BitSet
import kotlin.reflect.KClass
import kotlin.streams.toList

/**
 * An [L2Optimizer] optimizes its [L2ControlFlowGraph]. This is a control graph.
 * The vertices are [L2BasicBlock]s, which are connected via their successor and
 * predecessor lists.
 *
 * @author Mark van Gulik &lt;mark@availlang.org&gt;
 *
 * @property generator
 *   An [L2Generator] used for splicing short sequences of code as part of
 *   optimization.
 *
 * @constructor
 * Create an optimizer for the given [L2ControlFlowGraph] and its mutable [List]
 * of [L2BasicBlock]s.
 *
 * @param generator
 *   An [L2Generator] used for splicing in short sequences of new code as part
 *   of optimization.
 */
class L2Optimizer internal constructor(
	val generator: L2Generator,
	code: A_RawFunction? = null
): L2Visualizable by generator
{
	/** Naming fields extracted from the code for per-pass output paths. */
	private val perPassPathData = CodeLoggingPathData.from(code)

	/** The [L2ControlFlowGraph] to optimize. */
	private val controlFlowGraph: L2ControlFlowGraph
		get() = generator.controlFlowGraph

	/** The mutable list of blocks taken from the [controlFlowGraph]. */
	val blocks: MutableList<L2BasicBlock>
		get() = controlFlowGraph.basicBlockOrder

	/** The register coloring algorithm. */
	private var colorer: L2RegisterColorer? = null

	/**
	 * The graph as it stood at [OptimizationPhase.CAPTURE_INLINABLE_GRAPH], in
	 * SSA form and keyed by semantic value, or `null` before that phase has
	 * run.  The chunk keeps it as its [L2JVMChunk.inlinableGraph], so that
	 * [L2Inliner] can embed it at a call site in another chunk.
	 */
	var inlinableGraph: L2ControlFlowGraph? = null

	/**
	 * Set each of the specified [StateFlag]s in the [controlFlowGraph].
	 *
	 * @param flags
	 *   The collection of [StateFlag]s to add.
	 */
	fun set(flags: Collection<KClass<out StateFlag>>)
	{
		controlFlowGraph.set(flags)
	}

	/**
	 * Clear each of the specified [StateFlag]s from the [controlFlowGraph].
	 *
	 * @param flags
	 *   The collection of [StateFlag]s to remove.
	 */
	fun clear(flags: Collection<KClass<out StateFlag>>)
	{
		controlFlowGraph.clear(flags)
	}

	/**
	 * Assert that each of the specified [StateFlag]s has been set in the
	 * [controlFlowGraph].
	 *
	 * @param flags
	 *   The collection of [StateFlag]s to check.
	 */
	fun check(flags: Collection<KClass<out StateFlag>>)
	{
		controlFlowGraph.check(flags)
	}

	/**
	 * Assert that each of the specified [StateFlag]s has been cleared in the
	 * [controlFlowGraph].
	 *
	 * @param flags
	 *   The collection of [StateFlag]s to check for absence.
	 */
	fun checkNot(flags: Collection<KClass<out StateFlag>>)
	{
		controlFlowGraph.checkNot(flags)
	}

	/**
	 * Find the [L2BasicBlock] that are actually reachable recursively from the
	 * blocks marked as [L2BasicBlock.isIrremovable].
	 *
	 * @return
	 *   `true` if any blocks were removed, otherwise `false`.
	 */
	fun removeUnreachableBlocks(): Boolean
	{
		val unreachable = blocks.toMutableSet()
		controlFlowGraph.forwardVisit(unreachable::remove)
		for (block in unreachable)
		{
			block.instructions().forEach(L2Instruction::justRemoved)
			block.instructions().clear()
		}
		val changed = blocks.removeAll(unreachable)
		// See if any blocks no longer need to be a loop head.
		if (changed)
		{
			for (block in blocks)
			{
				if (block.isLoopHead
					&& block.predecessorEdges().none(L2PcOperand::isBackward))
				{
					// It's a loop head that has no back-edges pointing to it.
					block.isLoopHead = false
				}
			}
		}
		return changed
	}

	/**
	 * Remove any unnecessary instructions by regenerating the graph by
	 * [semantic value][BySemanticValue], producing [L2_PHI]s at merges.
	 *
	 * @param dataCouplingMode
	 *   The [DataCouplingMode] that chooses how to trace liveness.
	 */
	private fun removeDeadInstructions(
		dataCouplingMode: DataCouplingMode)
	{
		val analyzer = DeadCodeAnalyzer(dataCouplingMode, controlFlowGraph)
		analyzer.analyzeReads()
		val liveInstructions = analyzer.liveInstructions
		// Values that only circulate through phis, moves, and strips are
		// dropped from the instructions that shuffle or capture them.
		val shuffledOnly = when
		{
			dataCouplingMode.considersRegisters ->
				analyzer.shuffledOnlyRegisters()
			else -> emptySet()
		}
		regenerateGraph(
			mode = BySemanticValue,
			isRemovingDeadCode = true,
			collapseUnconditionalJumps = true
		) { sourceInstruction ->
			if (sourceInstruction in liveInstructions)
			{
				sourceInstruction.withoutShuffledOnlyValues(shuffledOnly)
					?.let { addInstruction(basicTransformInstruction(it)) }
			}
			else
			{
				// For diagnostics, write an L2_NOP describing the instruction
				// that is *not* being emitted.  It hasn't been transformed into
				// an instruction suitable for the new graph, so expect it to
				// reference defunct registers from the old graph.
				if (dataCouplingMode.considersSemanticValues
					&& sourceInstruction !is L2_NOP)
				{
					addInstruction(
						L2_NOP(
							buildString {
								append("Omitted: ")
								sourceInstruction.run {
									appendToWithWarnings(
										allOperandTypes -
											listOf(PC, PC_VECTOR, COMMENT),
										true
									) { }
								}
							}))
				}
			}
		}
	}

	/**
	 * Remove the dead instructions from the blocks where they sit, without
	 * regenerating the graph.  This suits a graph that is connected by
	 * register, where removing code can't make room for any postponement, and
	 * it leaves the registers, the edges, and each block's post-phi data
	 * untouched, including any registers already colored.
	 *
	 * @param dataCouplingMode
	 *   The [DataCouplingMode] that chooses how to trace liveness.
	 */
	private fun removeDeadInstructionsInPlace(
		dataCouplingMode: DataCouplingMode)
	{
		val analyzer = DeadCodeAnalyzer(dataCouplingMode, controlFlowGraph)
		analyzer.analyzeReads()
		val liveInstructions = analyzer.liveInstructions
		for (block in blocks)
		{
			// A block's final instruction alters control flow, which counts as
			// a side effect, so it's always live.
			assert(block.finalInstruction() in liveInstructions)
			block.instructions().removeIf { instruction ->
				(instruction !in liveInstructions).also { isDead ->
					if (isDead) instruction.justRemoved()
				}
			}
		}
	}

	/**
	 * Remove all unreachable blocks and all instructions that don't either have
	 * a side-effect or produce a value ultimately used by an instruction that
	 * has a side-effect.  When generating phis, regenerate the graph by
	 * semantic value, which may postpone instructions further.  Otherwise the
	 * graph is connected by register, so remove the dead instructions in
	 * place.
	 *
	 * @param dataCouplingMode
	 *   How to trace data dependencies.
	 * @param generatePhis
	 *   Whether to regenerate the graph by semantic value, producing phis at
	 *   merges, rather than removing the dead instructions in place.
	 */
	fun removeDeadCode(
		dataCouplingMode: DataCouplingMode,
		generatePhis: Boolean = true)
	{
		// Removing instructions won't cause blocks to be inaccessible, so just
		// clean up unreachable blocks once at the start.
		removeUnreachableBlocks()
		when
		{
			generatePhis -> removeDeadInstructions(dataCouplingMode)
			else -> removeDeadInstructionsInPlace(dataCouplingMode)
		}
	}

	/**
	 * Mark as [cold][L2BasicBlock.isCold] each block that leads only to code
	 * we don't expect to be reached often, such as the hooks for failed
	 * dynamic type tests and failed method lookups, or a call that never
	 * returns.  A block whose last instruction is [cold][L2Instruction.isCold]
	 * is cold, as is a block whose forward successors are all cold (or entry
	 * points), while a block whose last instruction is
	 * [warm][L2Instruction.isWarm], such as a loop's back edge, is not.  A
	 * block created cold stays cold.
	 *
	 * This runs wherever the graph's coldness must be current: before code
	 * splitting, whose cold code raises no wishes, and after placeholder
	 * instructions are expanded, since an expansion can split a cold block
	 * and continue its code in a new block, which is not yet known to be
	 * cold.  The final graph's coldness decides, among other things, which
	 * method lookups charge reoptimization (see
	 * [L2_LOOKUP_BY_VALUES.LookupKind]).
	 */
	fun computeColdness()
	{
		controlFlowGraph.backwardVisit { block ->
			val lastInstruction = block.instructions().last()
			if (lastInstruction.isWarm)
			{
				// Such as a loop's back edge, which runs the loop again.
				block.isCold = false
				return@backwardVisit
			}
			if (lastInstruction.isCold)
			{
				block.isCold = true
				return@backwardVisit
			}
			val successors =
				block.successorEdges().filterNot(L2PcOperand::isBackward)
			if (successors.isEmpty())
			{
				// The final instruction wasn't considered cold, and there are
				// no forward-pointing successors.  It's not cold.
				return@backwardVisit
			}
			if (successors.all { edge ->
				edge.targetBlock().isCold
					|| edge.targetBlock().entryPointOrNull() !== null
			})
			{
				// There's at least one successor edge, and all of them are
				// already cold (or an entry point).  This block is therefore
				// also cold.
				block.isCold = true
			}
		}
	}

	/**
	 * Find places where control flow diverges due to a condition that was known
	 * at some point earlier in the chain of phis leading to it.  Find all
	 * vertices from the phi where control flow merged and the knowledge of the
	 * condition was lost, up to the point where the condition is being tested
	 * again.
	 *
	 * Do this for every such control-flow branch point, accumulating the
	 * estimated profitability of each split.
	 *
	 * Then regenerate the instruction graph, but instead of merging and losing
	 * information at the affected phis, produce a duplicate for each reached
	 * profitable combination of conditions, allowing the code regeneration to
	 * take advantage of the stronger condition along that path... at the
	 * expense of producing more code.
	 *
	 * A wish may also be satisfiable where it does not yet hold, by an
	 * instruction that would make it hold along one of its edges if it were
	 * expanded during the regeneration (see
	 * [L2Instruction.conditionsSatisfiableByExpansion]).  A slow method
	 * lookup, for example, can expand into dispatch logic that determines the
	 * looked-up function along each of its paths.  Such a wish is kept, and
	 * the instruction is [expanded][L2Instruction.emitExpandedInstruction] in
	 * the same regeneration that splits for it.
	 *
	 * The graph is regenerated even when there is nothing to split, if some
	 * instruction would be rewritten by regenerating it (see
	 * [L2Instruction.rewritesWhenRegenerated]).
	 *
	 * The graph starts and ends in SSA form.
	 */
	fun doCodeSplitting()
	{
		// Whether some instruction would be rewritten by any regeneration.
		var hasRewrites = false
		val startingRequests =
			mutableMapOf<L2BasicBlock, MutableSet<L2SplitCondition>>()
		val allConditions = mutableSetOf<L2SplitCondition>()
		// Instructions in cold blocks raise no wishes of their own, but a cold
		// block still splits for the wishes of warm code it leads back to,
		// such as the reification path of a call, which resumes after the
		// call.
		computeColdness()
		controlFlowGraph.forwardVisit { block ->
			val postPhiData = block.postPhiData!!
			hasRewrites = hasRewrites || block.instructions().any {
				it.run { postPhiData.rewritesWhenRegenerated() }
			}
			// Cold code raises no wishes.
			if (block.isCold) return@forwardVisit
			val newConditions = block.instructions()
				.flatMap { instruction ->
					instruction.run { postPhiData.interestingConditions() }
				}
				.filterNotNull()
			// Ignore ones that were already true along all incoming edges
			// of the block holding that instruction, and that the edges
			// agree about.  A wish to know a value exactly holds along an
			// edge that knows it is true and along one that knows it is
			// false, but the merge loses both, so it is only already true
			// if every edge knows the same thing (see
			// [L2SplitCondition.specializedFor]).
			val notAlreadyTrue = newConditions.filterNot { condition ->
				val edges = block.predecessorEdges()
				edges.all { edge ->
					condition.excludeIfAlreadyHolds(edge.manifest())
						&& condition.holdsFor(edge.manifest())
				}
					&& edges
						.map { condition.specializedFor(it.manifest()) }
						.distinct()
						.size <= 1
			}
			if (notAlreadyTrue.isNotEmpty())
			{
				assert(block !in startingRequests)
				startingRequests[block] = notAlreadyTrue.toMutableSet()
				allConditions.addAll(notAlreadyTrue)
			}
		}
		// Ask the last instruction of each block which of the wishes it could
		// make true along each of its forward edges, by expanding during the
		// regeneration.
		val claimsByEdge =
			mutableMapOf<L2PcOperand, Set<L2SplitCondition>>()
		if (allConditions.isNotEmpty())
		{
			blocks.forEach { block ->
				val last = block.instructions().last()
				block.successorEdges().forEach { edge ->
					if (!edge.isBackward)
					{
						val claims = last.conditionsSatisfiableByExpansion(
							edge, allConditions)
						if (claims.isNotEmpty()) claimsByEdge[edge] = claims
					}
				}
			}
		}
		// Answer whether the condition holds along the edge, or would after
		// the edge's instruction expands.
		fun satisfiable(condition: L2SplitCondition, edge: L2PcOperand) =
			condition.holdsFor(edge.manifest())
				|| claimsByEdge[edge].notNullAnd { contains(condition) }
		// We now know which blocks wished which conditions were true, with
		// deduplication for multiple instructions that reported equal
		// conditions within the same block.  Figure out which of these
		// conditions are *ever* satisfied, anywhere in the CFG.
		val everSatisfied = allConditions.filterTo(mutableSetOf()) {
				condition ->
			blocks.any { block ->
				block.predecessorEdges().any { edge ->
					!edge.isBackward && satisfiable(condition, edge)
				}
			}
		}
		if (everSatisfied.isEmpty())
		{
			// All wishes are either already fulfilled or impossible.
			if (hasRewrites) regenerateForSplitting(emptyMap(), emptySet())
			return
		}
		// Remove wishes that aren't satisfied anywhere.
		if (everSatisfied.size < allConditions.size)
		{
			startingRequests.entries.retainAll { (_, conditions) ->
				conditions.retainAll(everSatisfied)
				conditions.isNotEmpty()
			}
		}
		// Sweep backward through the CFG (ignoring backward jumps), propagating
		// all wishes that are not yet fulfilled.  If an edge's manifest
		// fulfills a wish, remove it.  At branches (blocks with multiple
		// successors), take the union of the unfulfilled wishes.
		// Note that some wishes may propagate all the way to the start block,
		// unfulfilled.  That's because not every path from the start will
		// necessarily set the desired condition.  We do a separate pass forward
		// through the graph, removing wishes that are not satisfied in any
		// predecessor.
		val edgeWishes = mutableMapOf<L2PcOperand, Set<L2SplitCondition>>()
		startingRequests.forEach { (block, conditions) ->
			block.predecessorEdges().forEach { incomingEdge ->
				edgeWishes[incomingEdge] = conditions
			}
		}
		controlFlowGraph.backwardVisit { block ->
			val successorEdges =
				block.successorEdges().filterNot(L2PcOperand::isBackward)
			val unionOfConditions =
				if (successorEdges.isNotEmpty())
				{
					// Figure out what conditions the successors need that the
					// block doesn't produce locally.
					successorEdges
						.map { edge ->
							// NOTE: *Don't* remove conditions that were granted
							// by the block, since in the previous graph it had
							// to do that redundant work to grant the condition.
							edgeWishes[edge] ?: emptySet()
						}
						.reduce(Set<L2SplitCondition>::union)
				}
				else
				{
					emptySet()
				}
			// Mix in what the instructions of this block wished for.
			val extendedUnion = unionOfConditions.union(
				startingRequests[block] ?: emptySet())
			block.predecessorEdges().forEach { edge ->
				edgeWishes[edge] = extendedUnion
			}
		}
		// Now figure out what conditions are *possible* along each edge, if
		// suitably split, while simultaneously filtering the edgeWishes to the
		// possible ones.
		val edgePossibilities =
			mutableMapOf<L2PcOperand, Set<L2SplitCondition>>()
		controlFlowGraph.forwardVisit { block ->
			val possible = mutableSetOf<L2SplitCondition>()
			block.predecessorEdges().forEach { predecessorEdge ->
				if (!predecessorEdge.isBackward)
				{
					edgePossibilities[predecessorEdge]?.let {
						possible.addAll(it)
					}
				}
			}
			block.successorEdges().forEach { successorEdge ->
				if (!successorEdge.isBackward)
				{
					val wishes = edgeWishes[successorEdge]!!
					val newWishes = wishes.filter { condition ->
						condition in possible ||
							satisfiable(condition, successorEdge)
					}.toSet()
					edgeWishes[successorEdge] = newWishes
					edgePossibilities[successorEdge] = newWishes
				}
			}
		}

		// We now know all the places that code splits can start, which blocks
		// are affected, and where the subgraphs end.
		val splitConditions = blocks.associateWithTo(mutableMapOf()) { block ->
			block.predecessorEdges().flatMapTo(mutableSetOf()) { edge ->
				edgeWishes[edge]!!
			}
		}
		// A cold block keeps its wishes, which can only have come from warm
		// code it leads back to.  Otherwise paths that the wishes would keep
		// apart, such as the reification paths of a dispatch's arms, would
		// converge in cold code, and resume into the warm code knowing nothing.
		splitConditions.values.removeAll { it.isEmpty() }
		// We can't do loop splitting yet (2026.03.17), so make sure any targets
		// of backwards edges have their split conditions removed.
		splitConditions.keys.removeIf { block ->
			block.predecessorEdges().any { edge -> edge.isBackward }
		}
		// The instructions to expand are those whose claims are still wished
		// for along their edges.
		val expansions = claimsByEdge.entries
			.filter { (edge, claims) ->
				edgeWishes[edge]!!.any(claims::contains)
			}
			.mapTo(mutableSetOf()) { (edge, _) -> edge.instruction }
		if (splitConditions.isEmpty() && expansions.isEmpty() && !hasRewrites)
		{
			// Nothing to split, expand, or rewrite.
			return
		}
		if (debugAvailableSplits)
		{
			// Annotate the original graph to make it easier to see what
			// splitting should happen.
			blocks.forEach { block ->
				splitConditions[block]?.let { conditions ->
					block.debugNote.append("Available splits:")
					conditions.forEach { condition ->
						block.debugNote.append("\n\t")
						block.predecessorEdges().forEach { edge ->
							block.debugNote.append(
								when
								{
									condition.holdsFor(edge.manifest()) -> '+'
									else -> '-'
								})
						}
						block.debugNote.append(' ')
						block.debugNote.append(condition)
					}
				}
			}
		}
		// Here's a good place to breakpoint to see the condition-labeled graph
		// prior to regeneration.

		regenerateForSplitting(splitConditions, expansions)
	}

	/**
	 * Regenerate the graph for [doCodeSplitting], splitting the given blocks
	 * for their conditions, expanding the given instructions, and letting
	 * every other instruction transform itself.
	 *
	 * @param splitConditions
	 *   The conditions to preserve through splitting of each original block
	 *   that should be split.
	 * @param expansions
	 *   The original instructions to
	 *   [expand][L2Instruction.emitExpandedInstruction].
	 */
	private fun regenerateForSplitting(
		splitConditions: Map<L2BasicBlock, Set<L2SplitCondition>>,
		expansions: Set<L2Instruction>)
	{
		regenerateGraph(
			mode = BySemanticValue,
			collapseUnconditionalJumps = true,
			interestingConditionsByOldBlock = splitConditions)
		{ sourceInstruction ->
			with(sourceInstruction) {
				if (populateFromSourceInstructionIfPossible())
					return@regenerateGraph
			}
			// Fall back to having the instruction transform itself.  But first
			// ensure all required sources have been emitted.
			basicTransformInstruction(sourceInstruction)
				.cloneFor(generator)
				.run {
					when (sourceInstruction)
					{
						in expansions -> emitExpandedInstruction()
						else -> emitTransformedInstruction()
					}
				}
		}
	}

	/**
	 * Regenerate the graph, letting every instruction transform itself, with
	 * no splitting and no other substitution.  Each instruction sees what the
	 * manifest knows at its position in the new graph, so a lookup whose
	 * arguments' types now determine the function collapses, and a call of a
	 * known primitive function generates code in place of the call.  Those
	 * expansions expose the conditions that a later code splitting pass can
	 * preserve.
	 */
	fun regenerate()
	{
		regenerateGraph(
			mode = BySemanticValue,
			collapseUnconditionalJumps = true)
		{ sourceInstruction ->
			with(sourceInstruction) {
				if (populateFromSourceInstructionIfPossible())
					return@regenerateGraph
			}
			basicTransformInstruction(sourceInstruction)
				.cloneFor(generator)
				.run {
					emitTransformedInstruction()
				}
		}
	}

	/**
	 * Determine which registers are live-in for each block.  We distinguish
	 * between always-live-in, where all future paths from the start of a block
	 * lead to a use of the register, and sometimes-live-in, where at least one
	 * future path from the start of the block leads to a use of the register.
	 *
	 * @param dataCouplingMode
	 *   The [DataCouplingMode] that chooses how to trace liveness.
	 * @param keepsEveryInstruction
	 *   Whether every read counts, even one by a dead instruction.  Without
	 *   it, a register read only by dead instructions is not live.
	 */
	fun computeLivenessAtEachEdge(
		dataCouplingMode: DataCouplingMode,
		keepsEveryInstruction: Boolean = false)
	{
		val analyzer = DeadCodeAnalyzer(
			dataCouplingMode, controlFlowGraph, keepsEveryInstruction)
		analyzer.analyzeReads()
	}

	/**
	 * An [L2ControlFlowGraph] can have different invariants in different phases
	 * of code [generation][L2GeneratorInterface].  [GenerationMode] subclasses
	 * indicate how reads and writes are connected in a particular graph.
	 */
	sealed class GenerationMode
	{
		/** The graph is connected by [L2SemanticValue]. */
		object BySemanticValue : GenerationMode()

		/** The graph is connected by [L2Register]. */
		object ByRegister : GenerationMode()

		/**
		 * The graph is being regenerated with a specific register and semantic
		 * value remapping.
		 *
		 * @property registerMap
		 *   A mutable map from old graph registers to new graph registers.
		 */
		class WithFixedRegisterMap(
			val registerMap: MutableMap<L2Register<*>, L2Register<*>>
		) : GenerationMode()
	}

	/**
	 * Regenerate the [controlFlowGraph], using the given instruction
	 * transformer function.
	 *
	 * In [BySemanticValue] mode, regeneration postpones the emission of
	 * side-effectless instructions until just before they're needed.  The
	 * [L2ValueManifest] records each such instruction, translated from the
	 * original graph but not yet emitted, under the [L2SemanticValue] it
	 * produces.  When an instruction being emitted needs that value, a copy of
	 * the postponed instruction is emitted first to provide it (recursively, as
	 * needed).  This maximally postpones the construction of values, ensuring
	 * they're only constructed along paths where they're actually needed.
	 *
	 * Normally a control flow merge produces phi instructions for any semantic
	 * values common to all incoming edges that aren't from a common register.
	 * When postponing instructions in this way, we want to avoid generating the
	 * same value multiple times along any path.  Therefore, if a semantic value
	 * is available in a register on at least one incoming path, and is either
	 * available in the manifests or available as a postponed instruction in
	 * each of the incoming edges, the postponed instructions are generated in
	 * the predecessor blocks, just prior to their final jump.  This is safe,
	 * because we're at a merge point in an edge-split SSA graph, so none of the
	 * predecessors can have multiple successors.  This effects a complete
	 * redundancy elimination (other than for loops), and the resulting graph
	 * is still in edge-split SSA form.
	 *
	 * @param mode
	 *   A [GenerationMode] that primarily controls whether to produce phi
	 *   instructions automatically based on semantic values that are in common
	 *   among incoming edges at merge points.  In early passes, we expect this
	 *   to be [BySemanticValue], which constructs phis for matching
	 *   [L2SemanticValue]s, but for later passes (after leaving SSA form),
	 *   we'll match by [ByRegister], which only considers [L2Register]s.
	 * @param isRemovingDeadCode
	 *   Whether we're currently removing dead code.
	 * @param collapseUnconditionalJumps
	 *   When true, a jump to a block that doesn't have any other predecessors
	 *   can be elided, continuing regeneration of the instruction of the old
	 *   target block into the new block (that would have ended with a jump).
	 * @param interestingConditionsByOldBlock
	 *   A map that contains information about which conditions should be
	 *   preserved through splitting of which original blocks (because the
	 *   condition may be tested downstream.  If an original block is not
	 *   present, it should not be split.
	 * @param transformer
	 *   What to do with each [L2Instruction] encountered in the old graph.
	 * @return
	 *   The old graph, which regeneration reads but leaves unchanged.
	 */
	private fun regenerateGraph(
		mode: GenerationMode,
		isRemovingDeadCode: Boolean = false,
		collapseUnconditionalJumps: Boolean = true,
		interestingConditionsByOldBlock:
			Map<L2BasicBlock, Set<L2SplitCondition>> = emptyMap(),
		transformer: L2Regenerator.(L2Instruction)->Unit
	): L2ControlFlowGraph
	{
		// Use an L2Regenerator to do the substitution.  First empty the CFG
		// into oldGraph, then scan oldGraph to regenerate (with substitutions)
		// into the emptied CFG.
		val oldGraph = L2ControlFlowGraph()
		controlFlowGraph.evacuateTo(oldGraph)
		generator.mode = mode
		generator.currentManifest.mode = mode
		val inverseSpecialBlockMap =
			generator.specialBlocks.entries.associate { (s, b) -> b to s }
		val regenerator = object : L2Regenerator(generator, mode)
		{
			/**
			 * Collapsing unconditional jumps wouldn't preserve all blocks that
			 * we're generating, which would break some simplifying assumptions.
			 */
			override val canCollapseUnconditionalJumps: Boolean get() =
				collapseUnconditionalJumps

			override fun processInstruction(
				sourceInstruction: L2Instruction)
			{
				if (sourceInstruction is L2_PHI<*>) return
				transformer(sourceInstruction)
				if (!shouldSanityCheck) return
				if (isRemovingDeadCode) return
				if (sourceInstruction.altersControlFlow) return
				if (!currentlyReachable()) return
				// Make sure all the semantic values that were in the old
				// graph have values in the new graph, even if some of them
				// might be latent in the manifest's postponed instructions.
				// A semantic constant is exempt, since it can be produced
				// wherever it is needed without being in the manifest.
				sourceInstruction.writeOperands
					.forEach { write ->
						write.semanticValues().forEach { value ->
							assert(
								value.isConstant
									|| currentManifest.hasSemanticValue(value)
									|| currentManifest
										.postponedInstructionFor(
											value, write.kind
										) != null)
							{
								"Regenerating $sourceInstruction lost " +
									"the value $value"
							}
						}
					}
			}
		}
		regenerator.inverseSpecialBlockMap.clear()
		regenerator.inverseSpecialBlockMap.putAll(inverseSpecialBlockMap)
		generator.specialBlocks.clear()
		regenerator.processSourceGraph(
			oldGraph, interestingConditionsByOldBlock)
		return oldGraph
	}

	/**
	 * Embed callees in place of the calls that invoke them, wherever the
	 * callee is known and can be embedded (see [EmbeddableCallSite]), at an
	 * [OptimizationLevel] that
	 * [inlines&#32;callees][OptimizationLevel.inlinesCallees].  A call in
	 * cold code is not embedded, since it runs too rarely to pay for the
	 * code.  Code splitting before this pass makes the functions known along
	 * the paths that dispatch to them, and code splitting after it
	 * specializes the embedded code for what the caller knows.
	 *
	 * Each pass embeds one level of callees.  A callee's own calls, which
	 * were not embedded when its chunk was built, are calls in the embedded
	 * code, and a later pass can embed them in turn.
	 *
	 * The graph is regenerated only if some call can be embedded.  It starts
	 * and ends in SSA form.
	 */
	fun embedCallees()
	{
		if (!generator.optimizationLevel.inlinesCallees) return
		val callSites = mutableMapOf<L2Instruction, EmbeddableCallSite>()
		blocks.forEach { block ->
			if (block.isCold) return@forEach
			val last = block.instructions().last()
			EmbeddableCallSite.ofOrNull(last)?.let { callSites[last] = it }
		}
		if (callSites.isEmpty()) return
		val previousGraphSize = blocks.sumOf { it.instructions().size }
		regenerateGraph(
			mode = BySemanticValue,
			collapseUnconditionalJumps = true)
		{ sourceInstruction ->
			val callSite = callSites[sourceInstruction]
			if (callSite !== null
				&& callSite.embed(this, generator, previousGraphSize))
			{
				return@regenerateGraph
			}
			with(sourceInstruction) {
				if (populateFromSourceInstructionIfPossible())
					return@regenerateGraph
			}
			basicTransformInstruction(sourceInstruction)
				.cloneFor(generator)
				.run {
					emitTransformedInstruction()
				}
		}
	}

	/**
	 * Keep the current graph as the [inlinableGraph].  Regenerating the graph
	 * moves its blocks into a new graph that nothing else touches, and
	 * rebuilds an equivalent graph for the remaining phases to transform, so
	 * the kept graph stays as it was at this phase.  Callers' optimizations
	 * embed the kept graph concurrently, so every Avail object it holds is
	 * made [shared][L2ControlFlowGraph.makeAllShared].
	 */
	fun captureInlinableGraph()
	{
		inlinableGraph = regenerateGraph(
			mode = BySemanticValue,
			collapseUnconditionalJumps = true)
		{ sourceInstruction ->
			with(sourceInstruction) {
				if (populateFromSourceInstructionIfPossible())
					return@regenerateGraph
			}
			basicTransformInstruction(sourceInstruction)
				.cloneFor(generator)
				.run {
					emitTransformedInstruction()
				}
		}.also(L2ControlFlowGraph::makeAllShared)
	}

	/**
	 * Find any remaining occurrences of [L2_VIRTUAL_CREATE_LABEL], or any other
	 * [L2Instruction] that says it is a
	 * [placeholder][L2Instruction.isPlaceholder]. This happens in a fresh
	 * control flow graph, as part of the injected behavior of an
	 * [L2Regenerator].
	 */
	fun replacePlaceholderInstructions()
	{
		if (blocks.all { it.instructions().all { i -> !i.isPlaceholder } })
		{
			// There were no placeholder instructions.
			return
		}
		// Use an L2Regenerator to do the substitution.
		regenerateGraph(
			BySemanticValue,
			collapseUnconditionalJumps = true
		) { sourceInstruction ->
			with (sourceInstruction) {
				if (populateFromSourceInstructionIfPossible())
					return@regenerateGraph
			}
			// Fall back to having the instruction transform itself.
			basicTransformInstruction(sourceInstruction)
				.cloneFor(this@regenerateGraph)
				.run {
					generateReplacement(sourceInstruction)
				}
		}
	}

	/**
	 * For every phi operation, insert a move along each edge leading to the
	 * block containing the phi.  The moves are associated with edges because we
	 * don't keep the graph in fully edge-split form.  Note that this
	 * transformation does not preserve SSA form, because the formerly phi
	 * variables will have multiple defining instructions (the new moves).
	 *
	 * Also eliminate the phi functions.
	 */
	fun insertPhiMoves()
	{
		// First, collect move instruction to insert before the jumps that lead
		// to phi instructions (we'll split edges only as necessary).
		val inserts = mutableMapOf<L2PcOperand, MutableList<L2_MOVE<*>>>()
		blocks.deepForEach(L2BasicBlock::instructions) { phi ->
			if (phi !is L2_PHI<*>) return@deepForEach
			phi.basicBlock().predecessorEdges().forEachIndexed { i, edge ->
				inserts.computeIfAbsent(edge) { mutableListOf() }
					.add(phi.replacementMoveForIndex(i))
			}
		}
		// Now insert those instructions and remove the phis, while copying the
		// graph.  Count this as removing dead code.
		regenerateGraph(
			mode = ByRegister,
			collapseUnconditionalJumps = true,
			isRemovingDeadCode = true
		) { instruction ->
			assert (instruction !is L2_PHI<*>)
			when
			{
				// The previous instructions of the block produced a dead end.
				!currentlyReachable() -> Unit
				instruction is L2_JUMP ->
				{
					// The edge is from a jump, so we can insert moves just
					// before it, without having to split the edge.
					inserts[instruction.targetEdges.single()]?.let { moves ->
						+L2_NOP("Inserting ${moves.size} phi moves before " +
							"simple jump:")
						moves.forEach { move ->
							addInstruction(basicTransformInstruction(move))
						}
					}
					addInstruction(basicTransformInstruction(instruction))
				}
				instruction is L2_JUMP_BACK ->
				{
					val moves = inserts[instruction.targetEdges.single()]
					if (moves == null)
					{
						addInstruction(basicTransformInstruction(instruction))
					}
					else
					{
						+L2_NOP("Inserting ${moves.size} phi moves before " +
							"backward jump:")
						moves.forEach { move ->
							addInstruction(basicTransformInstruction(move))
						}
						// We have to update which entities are to be kept along
						// the back-edge.
						val reads = moves.map { move ->
							(move as L2_MOVE_BOXED).destination.run {
								BOXED_KIND.readOperand(
									pickSemanticValue(),
									register())
							}
						}
						addInstruction(
							basicTransformInstruction(
								L2_JUMP_BACK(
									instruction.target,
									L2ReadBoxedVectorOperand(reads))))
					}
				}
				instruction.altersControlFlow ->
				{
					val activeBlock = currentBlock()
					val movesByEdgeIndex = instruction.targetEdges.map {
						inserts[it]
					}
					val transformed = basicTransformInstruction(instruction)
					addInstruction(transformed)
					val actualInstruction = activeBlock.instructions().last()
					// Now that the instruction (and alternative edges) have
					// been generated, perform any needed edge splits, inserting
					// the moves in the new blocks.
					actualInstruction.targetEdges.zip(movesByEdgeIndex) {
							writtenEdge, moves ->
						if (moves != null)
						{
							splitEdge(writtenEdge)
							generator.generateRetroactivelyBeforeEdge(
								writtenEdge,
								" – inserting ${moves.size} phi moves on " +
									"split edge"
							) {
								moves.forEach { move ->
									addInstruction(
										basicTransformInstruction(move))
								}
							}
						}
					}
				}
				else -> +basicTransformInstruction(instruction)
			}
		}
	}

	/**
	 * Replace constant-valued registers with fresh registers that have no
	 * definitions.  The JVM code generator will recognize that these are
	 * constants, and produce code to produce them on the JVM stack by reading
	 * the constants pool or via special instructions for int/double constants.
	 *
	 * The graph has already had its phis replaced with moves at this point, and
	 * is therefore not in SSA form.
	 */
	fun replaceConstantRegisters()
	{
		val registerToValueMap =
			mutableMapOf<L2Register<*>, L2SemanticValue>()
		blocks.forEach { block ->
			block.instructions().forEach { instruction ->
				instruction.replaceConstantReads(generator, registerToValueMap)
			}
		}
	}

	/**
	 * Determine which pairs of registers have to be simultaneously live and
	 * potentially holding distinct values.  Every read counts, even one by a
	 * dead instruction, since any instruction still in the graph is emitted,
	 * and its registers must not share a color with a live register.
	 */
	fun computeInterferenceGraph()
	{
		computeLivenessAtEachEdge(
			FOLLOW_REGISTERS, keepsEveryInstruction = true)
		colorer = L2RegisterColorer(controlFlowGraph)
		colorer!!.computeInterferenceGraph()
	}

	/**
	 * For each [L2_MOVE] instruction, if the register groups associated with
	 * the source and destination registers don't have an interference edge
	 * between them then merge the groups together.  The resulting merged group
	 * should have interferences with each group that either the source
	 * register's group or the destination register's group had interferences
	 * with.
	 */
	fun coalesceNoninterferingMoves()
	{
		colorer!!.coalesceNoninterferingMoves()
	}

	/**
	 * Assign final coloring to each register based on the interference graph
	 * and coalescing map.
	 */
	fun computeColors()
	{
		colorer!!.computeColors()
		colorer = null
	}

	/**
	 * Create a new register for every &lt;kind, finalIndex&gt; (i.e., color) of
	 * an existing register, then transform every instruction of this control
	 * flow graph to use the new registers.  The new registers have (fresh)
	 * numbering whose [L2Register.uniqueValue] corresponds to the register's
	 * identity over time, and a [L2Register.finalIndex] that identifies its
	 * storage location.
	 */
	fun replaceRegistersByColor()
	{
		// Create new registers for each <kind, finalIndex> in the existing
		// registers.
		val byKindAndIndex = RegisterKind.associateArray {
			mutableMapOf<Int, L2Register<*>>()
		}
		val remap: MutableMap<L2Register<*>, L2Register<*>> = mutableMapOf()
		var freshNumber = 0
		val action = { reg: L2Register<*> ->
			// Exclude analysis of constant pseudo-registers (which have no
			// definitions).
			if (!reg.isConstant)
			{
				remap[reg] = byKindAndIndex[reg.kind.ordinal]
					.computeIfAbsent(reg.finalIndex) {
						reg.copyAfterColoring(freshNumber++)
					}
			}
		}
		blocks.deepForEach(L2BasicBlock::instructions) { instruction ->
			instruction.sourceRegisters.forEach(action)
			instruction.destinationRegisters.forEach(action)
		}
		val mode = WithFixedRegisterMap(remap)
		generator.currentManifest.mode = mode
		// Rebuild the graph with the new registers.  Also drop any same-color
		// moves.
		regenerateGraph(
			mode = mode,
			isRemovingDeadCode = true
		) { sourceInstruction ->
			basicTransformInstruction(sourceInstruction).run {
				// Drop it if it's a same-color move.
				when
				{
					// Eliminate same-color move.
					this is L2_MOVE<*>
						&& source.register().finalIndex
							== destination.register().finalIndex -> Unit
					else -> +this
				}
			}
		}
	}

	/**
	 * Each block that ends with an unconditional [L2_JUMP] to a block with only
	 * that incoming edge should be merged with that successor block, eliding
	 * the jump.  Additionally, edges leading to a block that contains only an
	 * unconditional jump are redirected to the jump's target, when doing so
	 * loses nothing that the block's post-phi data records, and the block is
	 * removed once no edges lead to it
	 * (doc/Optimization/Level_Two/Post_phi_data.md §Jump-only blocks).
	 * Finally, a branch whose targets all lead to the same block is replaced by
	 * a jump to that block (see [collapsePointlessBranches]).
	 *
	 * Don't do this if the destination block is [L2BasicBlock.isIrremovable].
	 *
	 * @return
	 *   Whether the graph was changed.
	 */
	fun adjustEdgesLeadingToJumps(): Boolean
	{
		var everChanged = false
		do
		{
			var changed = concatenateAcrossJumps()
			while (skipTrampolineBlocks())
			{
				changed = true
			}
			if (collapsePointlessBranches())
			{
				changed = true
			}
			everChanged = everChanged || changed
		} while (changed)
		return everChanged
	}

	/**
	 * Part 1: For every jump from a normal block to a normal block having only
	 * that predecessor, migrate the instructions (dropping the jump) forward
	 * across the edge.  Replace edges leading to the first block with the
	 * second.  A block holding nothing but the jump is left to
	 * [skipTrampolineBlocks], which keeps it if its post-phi data records
	 * something that the edges into it do not.  Answer whether the graph was
	 * changed.
	 */
	private fun concatenateAcrossJumps(): Boolean
	{
		var changed = false
		do
		{
			val blocksToRemove = mutableSetOf<L2BasicBlock>()
			for (block in controlFlowGraph.basicBlockOrder)
			{
				assert(block !in blocksToRemove)
				val jump = block.finalInstruction()
				if (jump !is L2_JUMP) continue
				val edge = jump.target
				val target = edge.targetBlock()
				// Don't remove the block if it's irremovable or a loop head.
				if (block.isIrremovable || block.isLoopHead) continue
				// A block holding nothing but the jump is left to
				// skipTrampolineBlocks, which keeps it if its post-phi data
				// records something that the edges into it do not.
				if (block.instructions().size == 1) continue
				// Don't push the instructions forward into an irremovable
				// block or a loop head, nor into a block that other paths
				// reach.
				if (target.isIrremovable) continue
				if (target.isLoopHead) continue
				if (edge.isBackward) continue
				if (target.predecessorEdges().size > 1) continue
				// Move the instructions other than the jump from the block to
				// the target, since we're the sole predecessor of the target.
				block.instructions().removeLast()  // the jump
				jump.justRemoved()
				while (block.instructions().isNotEmpty())
				{
					val instruction = block.instructions().last()
					instruction.moveToBlock(target, 0)
				}
				block.predecessorEdges().toList().forEach { predecessorEdge ->
					predecessorEdge.switchTargetBlockNonSSA(
						target, predecessorEdge.isBackward || edge.isBackward)
				}
				assert(block.predecessorEdges().isEmpty())
				blocksToRemove.add(block)
				changed = true
			}
			blocks.removeAll(blocksToRemove)
		}
		while (blocksToRemove.isNotEmpty())
		return changed
	}

	/**
	 * Redirect edges that lead to blocks that contain only an unconditional
	 * jump, straight to the jump's target.  Only an edge whose manifest
	 * already knows everything in the block's post-phi data is redirected,
	 * and the block is removed once no edges lead to it
	 * (doc/Optimization/Level_Two/Post_phi_data.md §Jump-only blocks).
	 * Answer whether the graph was changed.
	 */
	private fun skipTrampolineBlocks(): Boolean
	{
		var changed = false
		val blockIterator = blocks.iterator()
		for (block in blockIterator)
		{
			if (block.isLoopHead || block.instructions().size != 1)
			{
				continue
			}
			val soleInstruction = block.finalInstruction()
			val jumpEdge = when (soleInstruction)
			{
				is L2_JUMP -> soleInstruction.target
				is L2_JUMP_BACK -> soleInstruction.target
				else -> continue
			}
			// Redirect predecessors through the jump, but only those that
			// already know everything the block's post-phi data records.  That
			// data is the only lasting record of what the block established,
			// such as the synonyms of a move dropped by register coloring,
			// since an edge's own manifest is rebuilt by each regeneration
			// (doc/Optimization/Level_Two/Post_phi_data.md §Monotonicity).
			// The block stays for the remaining predecessors, and final code
			// generation jumps past it anyhow.
			val jumpTarget = jumpEdge.targetBlock()
			val isBackward = jumpEdge.isBackward
			val postPhiData = block.postPhiData
			// Copy it; the predecessorEdges list will change in the loop.
			for (inEdge in block.predecessorEdges().toList())
			{
				val knowsEverything = postPhiData === null
					|| inEdge.manifestOrNull()
						.notNullAnd { isStrongerThanPostPhiData(postPhiData) }
				if (!knowsEverything) continue
				changed = true
				inEdge.switchTargetBlockNonSSA(jumpTarget, isBackward)
				if (isBackward)
				{
					// The edge now closes a loop in place of the jump's back
					// edge, so it carries what that edge kept, which is what
					// liveness analysis starts from along a back edge.
					inEdge.forcedClampedRegisters =
						jumpEdge.forcedClampedRegisters
					inEdge.forcedClampedSemanticValues =
						jumpEdge.forcedClampedSemanticValues
				}
			}
			if (block.predecessorEdges().isEmpty() && !block.isIrremovable)
			{
				block.instructions().clear()
				soleInstruction.justRemoved()
				blockIterator.remove()
			}
		}
		return changed
	}

	/**
	 * Replace each [L2ConditionalJump] whose target edges all lead to the same
	 * block, directly or through blocks holding only a jump, with a jump to
	 * that block.  Control arrives there whichever way the test goes, so the
	 * test is pointless, and once it's gone, so is the work that computed what
	 * it tested.  The new jump's edge carries the branch's
	 * [L2ConditionalJump.preBranchManifest], since each old edge's manifest
	 * records its own outcome of the test, which no longer holds.  The blocks
	 * that held only a jump become unreachable and are removed, taking with
	 * them their post-phi data, which recorded those outcomes too.  The target
	 * block keeps its own.
	 *
	 * @return
	 *   Whether the graph was changed.
	 */
	private fun collapsePointlessBranches(): Boolean
	{
		var changed = false
		// Iterate over a copy, since collapsing removes blocks.
		for (block in blocks.toList())
		{
			if (block !in blocks) continue
			if (block.isIrremovable || block.isLoopHead) continue
			val branch = block.finalInstruction()
			if (branch !is L2ConditionalJump) continue
			if (branch.targetEdges.any { it.isBackward }) continue
			val target = branch.targetEdges
				.mapToSet { it.targetBlockSkippingBareJumps() }
				.singleOrNull()
				?: continue
			if (target.isIrremovable) continue
			if (target.isLoopHead) continue
			val oldTargets = branch.targetEdges.map(L2PcOperand::targetBlock)
			branch.replaceWith(
				L2_JUMP(
					L2PcOperand(
						target,
						false,
						L2ValueManifest(branch.preBranchManifest!!),
						"collapsed branch")))
			oldTargets.forEach(::removeOrphanedJumpChain)
			changed = true
		}
		return changed
	}

	/**
	 * Starting at the given block, remove each block that no edge leads to
	 * any more and that holds only a jump, then continue with that jump's
	 * target.  Unreachable blocks must be removed outright, since an
	 * unreachable block's jump would still count as an incoming edge of its
	 * target.
	 *
	 * @param start
	 *   The first block to consider removing.
	 */
	private fun removeOrphanedJumpChain(start: L2BasicBlock)
	{
		var block = start
		while (block in blocks
			&& !block.isIrremovable
			&& block.predecessorEdges().isEmpty())
		{
			val jump = block.instructions().single() as L2_JUMP
			val next = jump.target.targetBlock()
			jump.justRemoved()
			block.instructions().clear()
			blocks.remove(block)
			block = next
		}
	}

	/**
	 * Re-order the blocks to minimize the number of pointless jumps.  When we
	 * start generating JVM code, this should also try to make one of the paths
	 * from conditional branches come after the branch, otherwise an extra jump
	 * instruction has to be generated.
	 *
	 * The initial block should always come first.
	 *
	 * For now, use the simple heuristic of only placing a block if all its
	 * predecessors have been placed (or if there are only cycles unplaced, pick
	 * one arbitrarily).
	 *
	 * 2026.03.23 – Now it attempts to place hot blocks first, leaving any cold
	 * blocks to be placed after all hot blocks have been placed, to minimize
	 * the number of jumps between hot blocks.
	 */
	fun orderBlocks()
	{
		val countdowns = mutableMapOf<L2BasicBlock, Mutable<Int>>()
		for (block in blocks)
		{
			countdowns[block] = Mutable(block.predecessorEdges().size)
		}
		val order = mutableListOf<L2BasicBlock>()
		assert(blocks[0].predecessorEdges().isEmpty())
		val zeroed = ArrayDeque<L2BasicBlock>()
		val zeroedCold = ArrayDeque<L2BasicBlock>()
		for (i in blocks.indices.reversed())
		{
			if (blocks[i].predecessorEdges().isEmpty())
			{
				zeroed.add(blocks[i])
			}
		}
		while (countdowns.isNotEmpty())
		{
			if (zeroed.isNotEmpty())
			{
				val block = zeroed.removeLast()
				order.add(block)
				block.successorEdges().forEach { edge ->
					val countdown = countdowns[edge.targetBlock()]
					// Note that the entry may have been removed to break a
					// cycle.  See below.
					if (countdown.notNullAnd { --value == 0 })
					{
						countdowns.remove(edge.targetBlock())
						if (edge.targetBlock().isCold)
							zeroedCold.add(edge.targetBlock())
						else
							zeroed.add(edge.targetBlock())
					}
				}
			}
			else if (zeroedCold.isNotEmpty())
			{
				// There are only cold blocks available, so pick one.
				zeroed.add(zeroedCold.removeLast())
			}
			else
			{
				// Only cycles and blocks reachable from cycles are left.  Pick
				// a node at random, preferring one that has had at least one
				// predecessor placed.
				var victim: L2BasicBlock? = null
				for ((key, count) in countdowns)
				{
					if (count.value < key.predecessorEdges().size)
					{
						victim = key
						break
					}
				}
				// No remaining block has had a predecessor placed.  Pick a
				// block at random.
				if (victim === null)
				{
					victim = countdowns.keys.first()
				}
				countdowns.remove(victim)
				zeroed.add(victim)
			}
		}
		assert(order.size == blocks.size)
		assert(order[0] == blocks[0])
		blocks.clear()
		blocks.addAll(order)
	}

	/**
	 * Insert an [L2_MAKE_IMMUTABLE] instruction just prior to any use of a
	 * register that is not already provably immutable and may be used again
	 * later.
	 *
	 * In particular, walk the graph forwards, using the live-in information on
	 * edges, captured by [computeLivenessAtEachEdge].  When a write to a
	 * register is encountered, discard information about that register and
	 * record whether it's known to start out immutable (e.g., from a constant).
	 * When a read of the register is encountered (treating reads as occurring
	 * before writes within an instruction), and if the register is not known to
	 * be immutable, record where in the basic block it was read.  If we already
	 * have an entry for that register, then we've just encountered exactly the
	 * second read of it within the block, so insert an [L2_MAKE_IMMUTABLE]
	 * instruction just before the first read, and mark the register as being
	 * immutable.
	 *
	 * When we reach the end of the block, use the sometimes-live-in information
	 * on the outbound edges to determine which registers are still potentially
	 * live (the union of the outgoing edges' sometimes-live-in sets).  Each
	 * potentially live, mutable register should have an [L2_MAKE_IMMUTABLE]
	 * emitted just before its first use.
	 *
	 * When starting a block, begin by taking the union of the mutable sets of
	 * the incoming edges (i.e., the registers which have been written with a
	 * potentially mutable value, and have not yet been read).
	 *
	 * There's some trickiness to [L2_SAVE_ALL_AND_PC_TO_INT], since it
	 * first jumps along the "ifFallThrough" edge, ultimately creating a
	 * continuation, and when that continuation later resumes, control flow
	 * continues along the "reference" edge.  In effect, it goes "both ways".
	 * We allow non-side-effect instructions to be replicated along these two
	 * paths, to increase the mobility of these instructions, allowing them to
	 * slip past a call entirely (rejoining and continuing postponement), other
	 * than the cold path of reification, where redundant computation can
	 * happen.  However, these instructions can still destroy their inputs if
	 * they're mutable, leading to a situation where "the same" operation is
	 * performed after the (reified) call completes.  If the operation altered
	 * a mutable input, say the [L2_APPEND_TO_TUPLE], the second occurrence of
	 * the operation, outside the reification zone, could append the value
	 * twice.  This actually happened, rarely, for a quicksort implementation
	 * (2025.03.07).
	 *
	 * To resolve this problem, we treat the [L2_CREATE_CONTINUATION] as
	 * consuming each value provided to it, whether in a slot or in the
	 * [A_RegisterDump] constructed in the prior [L2_SAVE_ALL_AND_PC_TO_INT].
	 * Since an append is considered to consume its input, and that append is
	 * prior to the continuation creation, we know that we must insert an
	 * [L2_MAKE_IMMUTABLE] for the input tuple inserted before the append.
	 *
	 * Also insert an [L2_RECYCLE_IF_MUTABLE] just after the last non-destroying
	 * read of a register holding a boxed int, when that register is still
	 * mutable, is dead after the block, and that read isn't the block's final
	 * instruction.  The recycle offers the object to the interpreter's pool.
	 */
	fun insertMakeImmutable()
	{
		// For each edge, this is the set of registers that are both live and
		// possibly mutable.
		val mutablesByEdge = mutableMapOf<L2PcOperand, Set<L2BoxedRegister>>()
		controlFlowGraph.forwardVisit { block ->
			val insertions = mutableListOf<Pair<Int, L2ReadBoxedOperand>>()
			val firstUses =
				mutableMapOf<L2BoxedRegister, Pair<Int, L2ReadBoxedOperand>>()
			val mutables = mutableSetOf<L2BoxedRegister>()
			// The last non-destroying read, within this block, of each register
			// that may hold a mutable boxed int.  Such a read may be followed by
			// an L2_RECYCLE_IF_MUTABLE if nothing else uses the register.
			val pureLastReads =
				mutableMapOf<L2BoxedRegister, Pair<Int, L2ReadBoxedOperand>>()
			block.predecessorEdges().forEach {
				if (!it.isBackward) mutables.addAll(mutablesByEdge[it]!!)
			}
			val instructions = block.instructions()
			instructions.forEachIndexed { index, instruction ->
				instruction.processForMakeImmutable(
					firstUses, insertions, mutables, generator::nextUnique)
				// A destroying read hands its object to the instruction, so only
				// non-destroying reads may be recycled.  Any destroying read or
				// write of a register ends its pending recycle candidate.
				val destroying = instruction.readsThatMightDestroy
				instruction.readOperands
					.filterIsInstance<L2ReadBoxedOperand>()
					.minus(destroying)
					.forEach { read ->
						val readReg = read.register()
						// The captured restrictions say what the value would be, or
						// will be, at some point in this block or downstream, so
						// the entry for every read's semantic value is present.
						// The recycle pool takes integers of a single long.
						val fitsInOneWord =
							block.postPhiData!![read.semanticValue()]
								.containedByType(i64)
						if (readReg in mutables
							&& fitsInOneWord
							&& !read.isImmutableForEmittedInstruction())
						{
							pureLastReads[readReg] = index to read
						}
					}
				destroying.forEach { pureLastReads.remove(it.register()) }
				instruction.destinationRegisters
					.filterIsInstance<L2BoxedRegister>()
					.forEach { pureLastReads.remove(it) }
			}
			// We've processed the block's instructions.  Now use the live-in
			// information on the outbound edges as additional uses, to
			// determine whether to insert a make-immutable.  We can use the
			// union of the outbound registers, because the colorer treats the
			// outputs of branching instructions as interfering with each other.
			val unionOfLive = block.successorEdges()
				.flatMapTo(mutableSetOf()) { it.liveness!!.registers }
			// Treat these as reads that happen "during" the block's final
			// instruction.
			for (readReg in unionOfLive)
			{
				firstUses[readReg]?.let { (i, read) ->
					// It may be used after this block – make it immutable.
					insertions.add(i to read)
					// It's no longer mutable.
					mutables.remove(readReg)
					firstUses.remove(readReg)
				}
			}
			// A pending recycle candidate is recycled only if its register is
			// still mutable, is dead after this block, and its last read isn't
			// the block's final instruction, which is a branch.  No instruction
			// can be placed after a branch, and the successors' edges are not
			// split this late, so we accept missing those cases.
			val recycles = pureLastReads.values.filter { (index, read) ->
				val readReg = read.register()
				readReg in mutables
					&& readReg !in unionOfLive
					&& index < instructions.lastIndex
			}
			// Now insert the L2_MAKE_IMMUTABLE and L2_RECYCLE_IF_MUTABLE
			// instructions where we indicated, in descending order to bypass
			// problems with indexing.  A recycle goes just after its last use,
			// which is the index before the instruction it's inserted before.
			// A make-immutable and a recycle may land at the same index.  That
			// tie is safe, since they always concern different registers: a
			// register with a pending recycle is never made immutable at a
			// later read, because any such read would have cleared it.
			val newInstructions: List<Pair<Int, L2Instruction>> =
				insertions.map { (i, read) ->
					i to L2_MAKE_IMMUTABLE(
						read,
						L2WriteBoxedOperand(
							setOf(read.semanticValue()),
							block.postPhiData!![read.semanticValue()],
							read.register())
					)
				} + recycles.map { (index, read) ->
					index + 1 to L2_RECYCLE_IF_MUTABLE(read)
				}
			newInstructions
				.sortedByDescending(Pair<Int, *>::first)
				.forEach { (i, instruction) ->
					block.insertInstruction(
						i,
						instruction.cloneFor(generator, block))
				}
			// Add edges for the successor blocks to use.
			block.successorEdges().forEach { edge ->
				mutablesByEdge[edge] = mutables
			}
		}
	}

	/**
	 * Remove information from the [L2ControlFlowGraph] that will no longer be
	 * needed.  Note that during subsequent inlining of this chunk at a call
	 * site, the type information will be reconstructed without too much cost.
	 */
	fun postOptimizationCleanup()
	{
		blocks.deepForEach(
			L2BasicBlock::instructions, L2Instruction::postOptimizationCleanup)
	}

	/**
	 * A helper class used for sanity checking the liveness of registers.
	 */
	private class UsedRegisters
	{
		/**
		 * Which registers are live here, organized by [RegisterKind]'s ordinal.
		 */
		val liveRegistersByKind: Array<BitSet>

		/**
		 * Reduce the collection of registers live here by intersecting it with
		 * the argument.  Answer whether it changed.
		 *
		 * @param another
		 *   The other `UsedRegisters`.
		 * @return
		 *   Whether the intersection made a change.
		 */
		fun restrictTo(another: UsedRegisters): Boolean
		{
			var changed = false
			for (i in liveRegistersByKind.indices)
			{
				val registers = liveRegistersByKind[i]
				val count = registers.cardinality()
				registers.and(another.liveRegistersByKind[i])
				changed = changed or (registers.cardinality() != count)
			}
			return changed
		}

		/**
		 * Record a register being read.
		 *
		 * @param register
		 *   The register being read.
		 * @param registerIdFunction
		 *   How to extract an id from the register.
		 */
		fun readRegister(
			register: L2Register<*>,
			registerIdFunction: (L2Register<*>)->Int)
		{
			assert(
				register.isConstant
					|| liveRegistersByKind[register.kind.ordinal]
						.get(registerIdFunction(register)))
		}

		/**
		 * Process a register being written.
		 *
		 * @param register
		 *   The register being written.
		 * @param registerIdFunction
		 *   How to extract an id from the register.
		 */
		fun writeRegister(
			register: L2Register<*>,
			registerIdFunction: (L2Register<*>)->Int)
		{
			assert(!register.isConstant)
			liveRegistersByKind[register.kind.ordinal]
				.set(registerIdFunction(register))
		}

		/**
		 * Clear usage information about all registers.
		 */
		@Suppress("unused")
		fun clearAll()
		{
			for (i in liveRegistersByKind.indices)
			{
				liveRegistersByKind[i].clear()
			}
		}

		override fun toString() = buildString {
			var any = false
			RegisterKind.forEachKind { kind ->
				val bitSet = liveRegistersByKind[kind.ordinal]
				if (!bitSet.isEmpty)
				{
					if (any) append("+")
					append(kind.prefix)
					bitSet.stream().toList().joinTo(
						this@buildString, ",", "[", "]")
					any = true
				}
			}
			if (!any) append("(no registers)")
		}

		/** Create an instance with no tracking information. */
		constructor()
		{
			liveRegistersByKind = RegisterKind.associateArray { BitSet() }
		}

		/**
		 * Duplicate an existing instance.
		 *
		 * @param original
		 *   The existing instance to duplicate.
		 */
		constructor(original: UsedRegisters)
		{
			liveRegistersByKind = RegisterKind.associateArray {
				original.liveRegistersByKind[it.ordinal].clone() as BitSet
			}
		}
	}

	override fun toString(): String = buildString {
		for (block in blocks)
		{
			append(block.name())
			append(":\n")
			for (instruction in block.instructions())
			{
				append('\t')
				append(
					increaseIndentation(
						instruction.toString(), 1))
				append('\n')
			}
			append('\n')
		}
	}

	/**
	 * Check that each instruction of each block has that block set for its
	 * [L2Instruction.basicBlock] field.  Also check that every instruction's
	 * applicable operands are listed as uses or definitions of the register
	 * that they access, and that there are no other uses or definitions.
	 */
	private fun checkBlocksAndInstructions()
	{
		val uses = mutableMapOf<L2Register<*>, MutableSet<L2ReadOperand<*>>>()
		val definitions =
			mutableMapOf<L2Register<*>, MutableSet<L2WriteOperand<*>>>()
		val allSuccessors = mutableListOf<L2PcOperand>()
		val allPredecessors = mutableListOf<L2PcOperand>()
		blocks.forEach { block ->
			assert(block.instructions().isNotEmpty())
			assert(block.instructions().last().altersControlFlow)
			block.instructions().forEach { instruction ->
				instruction.assertHasBeenEmitted()
				instruction.readOperands.forEach {
					uses.getOrPut(it.register(), ::mutableSetOf).add(it)
				}
				assert(
					instruction.writeOperands.map(L2WriteOperand<*>::register)
						== instruction.destinationRegisters)
				instruction.writeOperands.forEach {
					definitions.getOrPut(it.register(), ::mutableSetOf).add(it)
				}
				if (generator.mode == BySemanticValue
					&& instruction !is L2_PHI<*>
					&& instruction !is L2_STRIP_MANIFEST)
				{
					// An instruction cannot read and write the same semantic
					// value in the same register kind.  Converting between
					// kinds, as boxing and unboxing do, reads and writes one
					// value in two representations.
					val written = instruction.writeOperands.flatMap { write ->
						write.semanticValues().map { it to write.kind }
					}
					val read = instruction.readOperands.map {
						it.semanticValue() to it.kind
					}
					assert(!written.intersects(read)) {
						"$instruction in block ${block.name()} reads and " +
							"writes ${written.intersect(read.toSet())}"
					}
				}
			}
			// Ensure the successorEdges of the block agree with the edges of
			// the last instruction.  Also collect all successor and predecessor
			// edges to check for duplicates.
			val successors = block.instructions().last().targetEdges
			assert(successors == block.successorEdges())
			successors.forEach { successorEdge ->
				assert(successorEdge.sourceBlock() == block)
				val targetBlock = successorEdge.targetBlock()
				assert(successorEdge in targetBlock.predecessorEdges())
			}
			allSuccessors.addAll(successors)
			allPredecessors.addAll(block.predecessorEdges())
		}
		assert(allSuccessors.size == allSuccessors.toSet().size)
		assert(allPredecessors.size == allPredecessors.toSet().size)
		assert(allSuccessors.toSet() == allPredecessors.toSet())
		val mentionedRegs = uses.keys.toMutableSet()
		mentionedRegs.addAll(definitions.keys)
		val myEmptySet = setOf<L2ReadOperand<*>>()
		for (reg in mentionedRegs)
		{
			if (!reg.isConstant)
			{
				assert((uses[reg] ?: myEmptySet) == reg.uses())
				assert((definitions[reg] ?: myEmptySet) == reg.definitions())
			}
		}
	}

	/**
	 * Ensure all instructions' operands occur only once, including within
	 * vector operands.
	 */
	private fun checkUniqueOperands()
	{
		val allOperands = mutableSetOf<L2Operand>()
		blocks.deepForEach({ instructions() }) { instruction: L2Instruction ->
			instruction.operands.forEach { operand ->
				val added = allOperands.add(operand)
				assert(added)
				if (operand is L2ReadVectorOperand<*>)
				{
					operand.elements.forEach {
						val ok = allOperands.add(it)
						assert(ok)
					}
				}
			}
		}
	}

	/**
	 * Check that all edges are correctly connected, and that phi functions have
	 * the right number of inputs.
	 */
	private fun checkEdgesAndPhis()
	{
		for (block in blocks)
		{
			// Keep track of the visible semantic values and regissters as we
			// navigate through edges, reads, writes, and phis.
			val values = mutableSetOf<L2SemanticValue>()
			val registers = mutableSetOf<L2Register<*>>()
			val manifests = block.predecessorEdges().map(L2PcOperand::manifest)
			if (manifests.isNotEmpty())
			{
				val manifestsIterator = manifests.iterator()
				val firstManifest = manifestsIterator.next()
				values.addAll(firstManifest.allSemanticValuesForChecking)
				registers.addAll(firstManifest.allRegistersForChecking)
				manifestsIterator.forEachRemaining { nextManifest ->
					values.retainAll(nextManifest.allSemanticValuesForChecking)
					registers.retainAll(nextManifest.allRegistersForChecking)
				}
			}
			val allEdgesFromBlock = mutableListOf<L2PcOperand>()
			block.instructions().forEach { instruction ->
				if (instruction is L2_PHI<*>)
				{
					assert(
						instruction.sourceRegisters.size
							== block.predecessorEdges().size)
					// Make sure each phi source is present in the corresponding
					// incoming edge.
					instruction.sources.elements.zip(block.predecessorEdges())
						.forEach { (read, edge) ->
							assert(
								edge.manifest().synonymsForRegister(
									read.register()
								).isNotEmpty())
							assert(edge.manifest().hasSemanticValue(
								read.semanticValue()))
						}
					// Special case: If we forced phi creation at the loop head
					// so that we could later insert a backward jump to it, we
					// must treat that 1-way phi as preventing its sole
					// predeccessor edge's semantic value and register from
					// being propagated (otherwise the wrong semantic value and
					// register could be accessed downstream, after a backward
					// jump is inserted).
					if (instruction.sources.elements.size == 1)
					{
						val soleRead = instruction.sources.elements[0]
						values.remove(soleRead.semanticValue())
						registers.remove(soleRead.register())
					}
				}
				else
				{
					// Check that the register required by each read has been
					// populated, and that the value it reads is known here.
					// The value need not be named by the register's write: a
					// name can join a synonym without being written, as when a
					// move is elided or post-phi data is replayed.  So accept
					// it if any member of its synonym in the block's post-phi
					// data is visible.
					instruction.readOperands.forEach { read ->
						if (!read.isConstantRead)
						{
							assert(read.register() in registers) {
								"Read $read in $instruction of block " +
									"${block.name()} uses a register that " +
									"is not populated here"
							}
							if (StateFlag.HAS_ELIMINATED_PHIS::class
								!in controlFlowGraph.state)
							{
								val semanticValue = read.semanticValue()
								val names = block.postPhiData
									?.restrictionsBySynonym
									?.keys
									?.firstOrNull {
										semanticValue in it.semanticValues()
									}
									?.semanticValues()
									?: setOf(semanticValue)
								assert(names.any(values::contains)) {
									"Read $read in $instruction of block " +
										"${block.name()} names a value with " +
										"no visible synonym"
								}
							}
						}
					}
				}
				if (instruction is L2_STRIP_MANIFEST)
				{
					values.clear()
					registers.clear()
				}
				// Record the writes, being careful for the last instruction to
				// populate only the writes that correspond with the edge to be
				// taken (i.e., they have the same Purpose).  Start with writes
				// that don't have a Purpose.
				instruction.writesAndPurposesDo { write, purpose ->
					if (purpose === null)
					{
						registers.add(write.register())
						values.addAll(write.semanticValues())
					}
				}
				assert(instruction.altersControlFlow ==
					(instruction == block.instructions().last()))
				if (instruction.altersControlFlow)
				{
					val valueCopiesByPurpose =
						mutableMapOf<Purpose, MutableSet<L2SemanticValue>>()
					val registerCopiesByPurpose =
						mutableMapOf<Purpose, MutableSet<L2Register<*>>>()
					instruction.writesAndPurposesDo{ write, purpose ->
						if (purpose !== null)
						{
							valueCopiesByPurpose.computeIfAbsent(purpose) {
								values.toMutableSet()
							}.addAll(write.semanticValues())
							registerCopiesByPurpose.computeIfAbsent(purpose) {
								registers.toMutableSet()
							}.add(write.register())
						}
					}
				}
				allEdgesFromBlock.addAll(instruction.targetEdges)
			}
			assert(block.successorEdges() == allEdgesFromBlock)
			assert(allEdgesFromBlock.toSet() == block.successorEdges().toSet())
			block.successorEdges().forEach { edge ->
				assert(edge.sourceBlock() == block)
				val targetBlock = edge.targetBlock()
				assert(!edge.isBackward || targetBlock.isLoopHead)
				assert(blocks.contains(targetBlock))
				assert(targetBlock.predecessorEdges().contains(edge))
				if (edge.isBackward)
				{
					assert(edge.forcedClampedRegisters !== null)
					assert(edge.forcedClampedSemanticValues !== null)
				}
			}
			// Also check incoming edges.
			block.predecessorEdges().forEach { inEdge ->
				assert(inEdge.targetBlock() == block)
				val predecessorBlock = inEdge.sourceBlock()
				assert(blocks.contains(predecessorBlock))
				assert(predecessorBlock.successorEdges().contains(inEdge))
			}
		}
	}

	/**
	 * Perform a basic sanity check on the instruction graph, ensuring that each
	 * use of a register is preceded in all histories by a write to it.  Use the
	 * provided function to indicate what "the same" register means, so that
	 * this can be used for uncolored SSA and colored non-SSA graphs.
	 *
	 * @param registerIdFunction
	 *   A function that transforms a register into the index that should be
	 *   used to identify it.  This allows pre-colored and post-colored register
	 *   uses to be treated differently.
	 */
	private fun checkRegistersAreInitialized(
		registerIdFunction: (L2Register<*>)->Int)
	{
		var edgeSets = mutableMapOf<L2PcOperand, UsedRegisters>()
		generator.controlFlowGraph.forwardVisit { block ->
			val sets = block.predecessorEdges()
				.filterNot(L2PcOperand::isBackward)
				.map { edgeSets[it]!! }
			val workingSet = when
			{
				sets.isEmpty() -> UsedRegisters()
				else -> UsedRegisters(sets[0]).apply {
					sets.subList(1, sets.size).forEach(::restrictTo)
				}
			}
			val workingSetByPurpose = mutableMapOf<Purpose, UsedRegisters>()
			// Check the block.
			for (instruction in block.instructions())
			{
				if (instruction is L2_PHI<*>)
				{
					assert(instruction.sources.elements.size
						== block.predecessorEdges().size)
					instruction.sources.elements.zip(block.predecessorEdges())
						.forEach { (source, edge) ->
							// Just ignore the back-edges for now.
							if (!edge.isBackward)
							{
								edgeSets[edge]!!.readRegister(
									source.register(), registerIdFunction)
							}
						}
					workingSet.writeRegister(
						instruction.destination.register(),
						registerIdFunction)
					continue
				}
				if (instruction is L2_STRIP_MANIFEST)
				{
					for (register in instruction.sourceRegisters)
					{
						workingSet.readRegister(register, registerIdFunction)
					}
					// Clear the working set of visible registers, and add back
					// each one that was in the write vector of the strip
					// manifest.
					workingSet.clearAll()
					for (register in instruction.destinationRegisters)
					{
						workingSet.writeRegister(register, registerIdFunction)
					}
					continue
				}
				// It's an ordinary instruction (possibly the last).
				instruction.sourceRegisters.forEach { register ->
					workingSet.readRegister(register, registerIdFunction)
				}
				if (instruction.altersControlFlow)
				{
					// It's the last instruction of the block.  First apply the
					// writes that don't specify a Purpose...
					instruction.writesAndPurposesDo { write, purpose ->
						if (purpose === null)
						{
							workingSet.writeRegister(
								write.register(), registerIdFunction)
						}
					}
					// Now produce variants for each mentioned purpose, if any.
					instruction.writesAndPurposesDo { write, purpose ->
						if (purpose !== null)
						{
							val purposeWorkingSet =
								workingSetByPurpose.computeIfAbsent(purpose) {
									UsedRegisters(workingSet)
								}
							purposeWorkingSet.writeRegister(
								write.register(), registerIdFunction)
						}
					}
				}
				else
				{
					// It's not the end of the block, so no purposes should be
					// present.
					instruction.destinationRegisters.forEach { register ->
						workingSet.writeRegister(register, registerIdFunction)
					}
				}
				instruction.edgesAndPurposesDo { edge, purpose ->
					assert(edgeSets[edge] === null)
					edgeSets[edge] = workingSetByPurpose[purpose] ?: workingSet
				}
			}
		}
	}

	/**
	 * Ensure that within each [L2ValueManifest], if an [L2Synonym] is
	 * restricted to a constant, no other [L2Synonym] is restricted to the same
	 * constant.
	 */
	private fun checkUniqueConstantSynonyms()
	{
		for (block in blocks)
		{
			for (edge in block.successorEdges())
			{
				edge.manifest().checkUniqueConstantSynonyms()
			}
		}

	}

	/**
	 * Ensure that a block with a single incoming edge never weakens what that
	 * edge knows: each outgoing edge's manifest must be
	 * [at least as strong][L2ValueManifest.isStrongerThanManifest] as the
	 * incoming edge's (doc/Optimization/Level_Two/Post_phi_data.md
	 * §Monotonicity).  A block with several incoming edges is exempt, since its
	 * phis legitimately lose what the predecessors disagree about.  So are
	 * manifests that do not track semantic values.
	 */
	private fun checkSingleInputBlocksDoNotWeaken()
	{
		for (block in blocks)
		{
			val input = block.predecessorEdges().singleOrNull()?.manifest()
				?: continue
			if (!input.caresAboutSemanticValues) continue
			for (edge in block.successorEdges())
			{
				val output = edge.manifest()
				if (!output.caresAboutSemanticValues) continue
				val weakenings = output.weakeningsRelativeTo(input)
				assert(weakenings.isEmpty()) {
					"Block ${block.name()} weakened its input along " +
						"${edge.optionalName ?: "an edge"}:\n" +
						weakenings.joinToString("\n")
				}
			}
		}
	}

	/**
	 * Check that all registers have a unique definition.  This should only be
	 * called if the graph is expected to be in single-static-assignment form
	 * ([IS_SSA]).
	 */
	private fun checkUniqueRegisterDefinitions()
	{
		for (block in blocks)
		{
			for (instruction in block.instructions())
			{
				instruction.sourceRegisters.forEach { r ->
					assert(r.definitions().size == 1)
				}
				instruction.destinationRegisters.forEach { r ->
					assert(r.definitions().size == 1)
				}
			}
		}
	}

	/**
	 * Ensure each instruction that's an
	 * [entry point][L2Instruction.isEntryPoint] occurs at the start of a block.
	 */
	private fun checkEntryPoints()
	{
		blocks.forEach { block ->
			var anyNonPhi = false
			for (instruction in block.instructions())
			{
				if (instruction.isEntryPoint)
				{
					assert(!anyNonPhi) {
						"Entry point must be after phis"
					}
					// Also catch a second entry point.
					anyNonPhi = true
				}
				else if (instruction !is L2_PHI<*>)
				{
					anyNonPhi = true
				}
			}
		}
	}

	/**
	 * Check that the finished graph holds no [L2_IMPOSSIBLE_CODE].  Each one
	 * propagates back until it removes the branch edge or the call that led to
	 * it, or until it reaches a
	 * [reachability barrier][L2BasicBlock.isBehindReachabilityBarrier], where
	 * it becomes an [L2_UNREACHABLE_CODE].  One that remains was never
	 * propagated.
	 */
	private fun checkNoImpossibleCode()
	{
		blocks.forEach { block ->
			assert(block.instructions().none { it is L2_IMPOSSIBLE_CODE }) {
				"Impossible code was not propagated out of block " +
					block.name()
			}
		}
	}

	/**
	 * Perform a basic sanity check on the instruction graph.
	 *
	 * @param interpreter
	 *   The current [Interpreter].
	 */
	private fun sanityCheck(interpreter: Interpreter)
	{
		if (shouldSanityCheck)
		{
			val before = AvailRuntimeSupport.captureNanos()
			checkBlocksAndInstructions()
			checkUniqueOperands()
			checkEdgesAndPhis()
			checkRegistersAreInitialized(L2Register<*>::uniqueValue)
			checkUniqueConstantSynonyms()
			checkSingleInputBlocksDoNotWeaken()
			if (IS_SSA::class in generator.controlFlowGraph.state)
			{
				checkUniqueRegisterDefinitions()
			}
			checkEntryPoints()
			val after = AvailRuntimeSupport.captureNanos()
			sanityCheckStat.record(
				after - before, interpreter.interpreterIndex)
		}
	}

	/**
	 * Dump `.l2` (text) and `.dot` (graph) snapshots of the current CFG into
	 * a `per-pass/<label>/` subdirectory of [perPassDir].  Called when
	 * [perPassL2] is `true`.
	 *
	 * @param label
	 *   The pass label, e.g. `"00_initial"` or `"03_DO_CODE_SPLITTING_1"`.
	 * @param perPassDir
	 *   The base output directory supplied by [JVMTranslator.prepareOutputDirectory].
	 * @param baseFileName
	 *   The base file name used for the output files.
	 */
	private fun dumpPassFiles(label: String, perPassDir: Path, baseFileName: String)
	{
		val passDir = perPassDir.resolve("per-pass").resolve(label)
		runCatching { Files.createDirectories(passDir) }
		// Order blocks and assign blockNumber + offset so that L2PcOperand
		// and the visualizer can emit #block!instr coordinates.
		orderBlocks()
		var nextOffset = 0
		controlFlowGraph.basicBlockOrder.forEachIndexed { blockIndex, block ->
			block.blockNumber = blockIndex
			block.instructions().forEach { it.offset = nextOffset++ }
		}
		runCatching {
			val l2Text = buildString {
				var isFirst = true
				controlFlowGraph.basicBlockOrder.forEach { block ->
					append("// Block #${block.blockNumber}: ")
					if (block.isCold) append("❄ ")
					append(block.name())
					if (isFirst)
					{
						append(" [pass: $label]")
						isFirst = false
					}
					append('\n')
					block.instructions().forEach { instruction ->
						append("#${block.blockNumber}!${instruction.offset} ")
						append(instruction.toString())
						append('\n')
					}
					append('\n')
				}
			}
			val l2Bytes = StandardCharsets.UTF_8.encode(l2Text)
				.let { buf -> ByteArray(buf.limit()).also(buf::get) }
			Files.write(passDir.resolve("$baseFileName.l2"), l2Bytes)
		}
		runCatching {
			val firstBlock = controlFlowGraph.basicBlockOrder.firstOrNull()
			val notePrefix = "[pass: $label]"
			firstBlock?.debugNote?.insert(0, "$notePrefix\n")
			try
			{
				val dotText = buildString {
					L2ControlFlowGraphVisualizer(
						fileName = label,
						name = "$label — ${generator.debugName}",
						charactersPerLine = 80,
						controlFlowGraph = controlFlowGraph,
						visualizeLiveness = true,
						visualizeManifest = true,
						visualizeRegisterDescriptions = true,
						accumulator = this,
						deltaManifestOnly = true
					).visualize()
				}
				val dotBytes = StandardCharsets.UTF_8.encode(dotText)
					.let { buf -> ByteArray(buf.limit()).also(buf::get) }
				Files.write(passDir.resolve("$baseFileName.dot"), dotBytes)
			}
			finally
			{
				firstBlock?.debugNote?.delete(0, notePrefix.length + 1)
			}
		}
	}

	/**
	 * Optimize the graph of instructions.
	 *
	 * @param interpreter
	 *   The current [Interpreter].
	 */
	fun optimize(interpreter: Interpreter)
	{
		sanityCheck(interpreter)
		val perPassInfo =
			if (perPassL2 && JVMTranslator.debugJVM)
				JVMTranslator.prepareOutputDirectory(perPassPathData).also {
					controlFlowGraph.reservedClassInternalName = it.first
				}
			else null
		perPassInfo?.let { (_, dir, base) -> dumpPassFiles("00_initial", dir, base) }

		for (phase in OptimizationPhase.entries)
		{
			val before = AvailRuntimeSupport.captureNanos()
			generator.trace { "phase ${phase.name}" }
			try
			{
				phase.run(this)
			}
			catch (e: Throwable)
			{
				// Here's a good place for a breakpoint, to allow L2 translation
				// to restart, since the outer catch is already too late.
				// Print the whole trace, not just the message: by the time this
				// surfaces in a test it may have been replaced by a derived
				// failure, and the frames here are the only record of where the
				// problem actually arose.
				System.err.println(
					"Unrecoverable problem during optimization of " +
						"${generator.debugName}, in phase ${phase.name}:")
				e.printStackTrace()
				throw e
			}
			val after = AvailRuntimeSupport.captureNanos()
			phase.stat.record(after - before, interpreter.interpreterIndex)
			sanityCheck(interpreter)
			perPassInfo?.let { (_, dir, base) ->
				dumpPassFiles(
					"%02d_%s".format(phase.ordinal + 1, phase.name),
					dir,
					base)
			}
		}
		if (shouldSanityCheck) checkNoImpossibleCode()
	}

	companion object
	{
		/** Whether to sanity-check the graph between optimization steps. */
		var shouldSanityCheck = false

		/**
		 * Whether to dump `.l2` and `.dot` snapshots after each optimization
		 * pass, into `per-pass/<label>/` subdirectories of the function's debug
		 * output directory.  Useful for identifying which pass first introduces
		 * a CFG invariant violation.  Only takes effect when
		 * [JVMTranslator.debugJVM] is also `true`.
		 */
		var perPassL2 = false

		/** Statistic for tracking the cost of sanity checks. */
		private val sanityCheckStat = Statistic(
			L2_OPTIMIZATION_TIME, "(Sanity check)")
	}
}
