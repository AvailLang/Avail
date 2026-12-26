/*
 * DeadCodeAnalyzer.kt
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

import avail.interpreter.levelTwo.L2Instruction
import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.interpreter.levelTwo.operation.L2LoopJump
import avail.interpreter.levelTwo.operation.L2_JUMP_BACK
import avail.interpreter.levelTwo.operation.L2_LOOP_ENTER
import avail.interpreter.levelTwo.operation.L2_LOOP_HEAD
import avail.interpreter.levelTwo.operation.L2_MOVE
import avail.interpreter.levelTwo.operation.L2_PHI
import avail.interpreter.levelTwo.register.L2Register
import avail.optimizer.manifest.L2Liveness
import avail.optimizer.values.L2SemanticValue
import avail.utility.deepForEach

/**
 * A mechanism for determining which instructions are dead versus live.
 *
 * @property dataCouplingMode
 *   The policy about which kinds of entity to consider for liveness.
 * @property controlFlowGraph
 *   The [L2ControlFlowGraph] to analyze.
 * @property keepsEveryInstruction
 *   Whether to treat every instruction as live, so that every read counts
 *   toward liveness.  That's plain liveness, which is what code that emits
 *   every instruction must respect, rather than the liveness that ignores
 *   reads by dead instructions, which is what decides which code is dead.
 *
 * @constructor
 * Construct a `DeadCodeAnalyzer`.
 *
 * @param dataCouplingMode
 *   The policy about whether [L2Register]s, [L2SemanticValue]s, or both, should
 *   be the basis for liveness.
 * @param controlFlowGraph
 *   The [L2ControlFlowGraph] being analyzed.
 * @param keepsEveryInstruction
 *   Whether to treat every instruction as live.
 */
internal class DeadCodeAnalyzer constructor(
	private val dataCouplingMode: DataCouplingMode,
	private val controlFlowGraph: L2ControlFlowGraph,
	private val keepsEveryInstruction: Boolean = false)
{
	/** The [L2Instruction]s that have been marked as live so far. */
	val liveInstructions: Set<L2Instruction>
		field = mutableSetOf<L2Instruction>()

	/**
	 * Calculate which operations are live, either because they have a side
	 * effect, or they produce a value consumed (recursively) by a live
	 * instruction, and record the liveness along each edge.
	 *
	 * Liveness around a loop is the least fixed point.  Each back edge starts
	 * with nothing live, and the blocks are visited again, each back edge
	 * taking the liveness at the start of its loop's head from the previous
	 * visit, until no back edge's liveness changes.  So a register is live
	 * along a back edge only if some use after the head, reached without
	 * passing a write of it, really reads it, which is the same lifetime that
	 * [L2RegisterColorer] traces from the register's uses.  Liveness only
	 * grows from one visit to the next, and the registers are finite, so the
	 * iteration ends.
	 */
	fun analyzeReads()
	{
		assert(liveInstructions.isEmpty())
		val backEdges = mutableListOf<L2PcOperand>()
		controlFlowGraph.basicBlockOrder.deepForEach(
			L2BasicBlock::predecessorEdges
		) { edge ->
			edge.liveness = when
			{
				edge.isBackward -> L2Liveness().also { backEdges.add(edge) }
				else -> null
			}
		}
		do
		{
			val previous = backEdges.map(::livenessSnapshot)
			visitBlocksBackward()
		}
		while (backEdges.map(::livenessSnapshot) != previous)
	}

	/**
	 * Answer the registers that are always live and those that are sometimes
	 * live along the given edge, for comparing an edge's liveness from one
	 * visit of the blocks to the next.
	 *
	 * @param edge
	 *   The [L2PcOperand] whose [L2PcOperand.liveness] has been computed.
	 * @return
	 *   The always-live and sometimes-live registers.
	 */
	private fun livenessSnapshot(
		edge: L2PcOperand
	): Pair<Set<L2Register<*>>, Set<L2Register<*>>> =
		edge.liveness!!.run {
			alwaysLiveInRegisters.toSet() to sometimesLiveInRegisters.toSet()
		}

	/**
	 * Visit the blocks in reverse dependency order, ignoring back edges, and
	 * record the liveness along each edge.  Collect all instructions that have
	 * side effects or produce values consumed by a later non-dead instruction.
	 * The liveness along each back edge is taken as it stands, and the visit
	 * of its loop's head replaces it.
	 */
	private fun visitBlocksBackward()
	{
		controlFlowGraph.backwardVisit { block ->
			// All of its successors have already been processed, either
			// because it's a back edge, whose liveness is from the previous
			// visit, or because it was a forward edge that was visited before
			// this block.
			val liveness = L2Liveness(
				block.successorEdges().map { it.liveness!! })
			var livenessByPredecessor: List<L2Liveness>? = null
			val predecessorCount = block.predecessorEdges().size
			for (instruction in block.instructions().asReversed())
			{
				if (instruction is L2_PHI<*>)
				{
					if (livenessByPredecessor == null)
					{
						// Copy per predecessor (reusing the original for #0).
						livenessByPredecessor =
							block.predecessorEdges().indices.map {
								if (it == 0) liveness
								else L2Liveness(listOf(liveness))
							}
					}
					dataCouplingMode.visitPhi(
						instruction,
						livenessByPredecessor)
				}
				else
				{
					assert(livenessByPredecessor == null) {
						"Encountered a non-phi before a phi"
					}
					var keep =
						dataCouplingMode.visitInstruction(
							instruction, liveness, keepsEveryInstruction)
					if (keep) liveInstructions.add(instruction)
				}
			}
			assert(predecessorCount > 0 || liveness.isEmpty())
			{
				"Instructions consume ${liveness.shortSummary()} but " +
					"preceding definitions were not found"
			}
			// Now write the liveness information to the predecessor edges.
			block.predecessorEdges().forEachIndexed { index, edge ->
				edge.liveness = when (livenessByPredecessor)
				{
					null -> L2Liveness(listOf(liveness))  // safety
					else -> livenessByPredecessor[index]
				}
			}
		}
	}

	/**
	 * Answer the registers whose values only ever pass through [L2_PHI]s,
	 * [L2_MOVE]s, and a loop's argument vectors, without being used by
	 * anything else.  Liveness alone keeps such a value, since an
	 * [L2_LOOP_ENTER] and an [L2_JUMP_BACK] each have a side effect and read
	 * all of their arguments; the arguments of a looping frame circulate
	 * around its loop this way even when nothing reads them.  The registers
	 * are found by following uses backward from every read of a
	 * [live][liveInstructions] instruction that is not one of these shuffles,
	 * through the shuffles, around loops as well.  The arguments supplied to
	 * a loop's head are shuffled into the head's registers (see
	 * [loopArguments]).
	 *
	 * This must follow [analyzeReads], and only makes sense when registers
	 * are considered.
	 *
	 * @return
	 *   The [Set] of registers that are written but never really used.
	 */
	fun shuffledOnlyRegisters(): Set<L2Register<*>>
	{
		assert(dataCouplingMode.considersRegisters)
		val written = mutableSetOf<L2Register<*>>()
		val sourcesByDestination =
			mutableMapOf<L2Register<*>, MutableList<L2Register<*>>>()
		val used = mutableSetOf<L2Register<*>>()
		val toVisit = mutableListOf<L2Register<*>>()
		fun use(register: L2Register<*>)
		{
			if (!register.isConstant && used.add(register))
			{
				toVisit.add(register)
			}
		}
		fun shuffle(source: L2Register<*>, destination: L2Register<*>)
		{
			sourcesByDestination.getOrPut(destination, ::mutableListOf)
				.add(source)
		}
		controlFlowGraph.basicBlockOrder.forEach { block ->
			block.instructions().forEach { instruction ->
				instruction.writeOperands.forEach { written.add(it.register()) }
				when (instruction)
				{
					is L2_PHI<*> ->
						instruction.sources.elements.forEach {
							shuffle(
								it.register(),
								instruction.destination.register())
						}
					is L2_MOVE<*> -> shuffle(
						instruction.source.register(),
						instruction.destination.register())
					is L2LoopJump -> loopArguments(instruction, ::shuffle)
					else -> if (instruction in liveInstructions)
					{
						instruction.readOperands.forEach { use(it.register()) }
					}
				}
			}
		}
		while (toVisit.isNotEmpty())
		{
			sourcesByDestination[toVisit.removeLast()]?.forEach(::use)
		}
		return written - used
	}

	/**
	 * Treat each argument that an [L2_LOOP_ENTER] or [L2_JUMP_BACK] supplies
	 * to its loop's head as shuffled into the head's register in the same
	 * position.  While the graph is in SSA form, the head's [L2_LOOP_HEAD]
	 * writes that register.  Once phi moves have been inserted, the jump
	 * writes it instead, as one of its
	 * [headArguments][L2LoopJump.headArguments], and the [L2_LOOP_HEAD]
	 * reads it.
	 *
	 * @param jump
	 *   The [L2LoopJump] supplying the arguments.
	 * @param shuffle
	 *   What to do with each source register and the head's corresponding
	 *   destination register.
	 */
	private fun loopArguments(
		jump: L2LoopJump,
		shuffle: (L2Register<*>, L2Register<*>)->Unit)
	{
		val destinations = when
		{
			jump.headArguments.elements.isEmpty() ->
				L2_LOOP_HEAD.of(jump.target).arguments.elements
			else -> jump.headArguments.elements
		}
		destinations.zip(jump.arguments.elements) { write, read ->
			shuffle(read.register(), write.register())
		}
	}
}
