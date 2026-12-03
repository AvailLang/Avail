/*
 * L2BasicBlock.kt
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
import avail.interpreter.levelTwo.operation.L2ControlFlowInstruction
import avail.interpreter.levelTwo.operation.L2_IMPOSSIBLE_CODE
import avail.interpreter.levelTwo.operation.L2_JUMP
import avail.interpreter.levelTwo.operation.L2_PHI
import avail.interpreter.levelTwo.operation.L2_UNREACHABLE_CODE
import avail.optimizer.L2BasicBlock.BlockFlag
import avail.optimizer.L2BasicBlock.BlockFlag.Cold
import avail.optimizer.L2BasicBlock.BlockFlag.LoopHead
import avail.optimizer.manifest.L2ValueManifest
import avail.utility.bitfield.BitFlag
import avail.utility.bitfield.PackedBits
import java.lang.Integer.toHexString

/**
 * This is a traditional basic block, consisting of a sequence of
 * [L2Instruction]s.  It has no incoming jumps except to the start, and has no
 * outgoing jumps or branches except from the last instruction.
 *
 * @author Mark van Gulik &lt;mark@availlang.org&gt;
 *
 * @property name
 *   A descriptive name for the block.
 * @property isLoopHead
 *   Whether this block is the head of a loop. Default is `false`.
 * @property zone
 *   The block's optional [L2ControlFlowGraph.Zone], a mechanism to visually
 *   group blocks in the [L2ControlFlowGraphVisualizer].
 *
 * @constructor
 * Create a new basic block, marking it as a loop head if requested.
 *
 * @param name
 *   A descriptive name for the block.
 * @param zone
 *   A mechanism to visually group blocks in the [L2ControlFlowGraphVisualizer],
 *   indicating the purpose of that group.
 * @param isLoopHead
 *   Whether this block is the head of a loop. Default is `false`.
 * @param isCold
 *   A flag indiccating that this reaching this block at runtime is relatively
 *   rare and not worth optimizing with code splitting.
 */
class L2BasicBlock
constructor(
	private val name: String,
	var zone: L2ControlFlowGraph.Zone? = null,
	isLoopHead: Boolean = false,
	isCold: Boolean = false
): PackedBits<BlockFlag>(
	{
		LoopHead(isLoopHead)
		Cold(isCold)
	}
)
{
	enum class BlockFlag: BitFlag<BlockFlag>
	{
		LoopHead,
		Cold,
		Irremovable,
		StartedGeneration,
		ControlFlowAtEnd
	}

	/** Whether this block is the head of a loop. */
	var isLoopHead by LoopHead

	/**
	 * A flag indiccating that this reaching this block at runtime is relatively
	 * rare and not worth optimizing with code splitting.
	 *
	 * Any block that only leads to cold blocks (and doesn't itself return)
	 * should be considered cold as well, since it can't be reached more often
	 * than its successors, and is equally unworthy of code splitting effort.
	 *
	 * Also, a branching instruction (at the end of this block) that leads to a
	 * mix of hot and cold targets should not propose split conditions whose
	 * only purpose is to allow a cold target block to be reached
	 * unconditionally in a split version of this block.  Split conditions that
	 * allow an unconditional jump to a *hot* target should still be proposed.
	 */
	var isCold by Cold

	/**
	 * Whether this block must be tracked until final code generation. Set for
	 * blocks that must not be removed. Such a block may be referenced for
	 * tracking entry points, and must therefore exist through final code
	 * generation.
	 */
	var isIrremovable by BlockFlag.Irremovable

	/** Whether we've started adding instructions to this basic block. */
	var hasStartedCodeGeneration by BlockFlag.StartedGeneration
		private set

	/**
	 * Keeps track whether a control-flow altering instruction has been added
	 * yet.  There must be one, and it must be the last instruction in the
	 * block.
	 */
	var hasControlFlowAtEnd by BlockFlag.ControlFlowAtEnd

	/** A place to write notes for marking up a graph. */
	val debugNote = StringBuilder()

	/**
	 * The zero-based index of this block within the current
	 * [basicBlockOrder][L2ControlFlowGraph.basicBlockOrder], or `-1` if not yet
	 * assigned.  Set just before a debug dump by [L2Optimizer.dumpPassFiles].
	 */
	var blockNumber: Int = -1

	/** The sequence of instructions within this basic block. */
	private val instructions = mutableListOf<L2Instruction>()

	/**
	 * The [L2PcOperand]s that point to basic blocks that follow this one, taken
	 * in order from the last instruction.  This is kept synchronized with the
	 * predecessor lists of the successor blocks.
	 */
	private val successorEdges = mutableListOf<L2PcOperand>()

	/**
	 * The [L2PcOperand]s that point to this basic block.  They capture their
	 * containing [L2Instruction], which knows its own basic block, so we can
	 * easily get to the originating basic block.
	 */
	private val predecessorEdges = mutableListOf<L2PcOperand>()

	/**
	 * During code generation, this field holds the synonym and restriction
	 * state as it stood just before the final [L2ControlFlowInstruction]
	 * (doc/Optimization/Level_Two/Post_phi_data.md §Capture).  When this block
	 * is used as a source of instructions during regeneration, right after any
	 * [L2_PHI]s are generated in the new block, the original block's
	 * [postPhiData] synonym and restriction information is merged into the
	 * current manifest, which may force synonyms to be extended or merged, and
	 * restrictions to be narrowed.
	 *
	 * These are effects that would be lost when a postponed instruction travels
	 * downstream and the graph is regenerated only from previously emitted
	 * instructions.  This feature instead keeps the information alive between
	 * regeneration passes, like an eddy of information.
	 *
	 * Having synonym and restriction information known *earlier* than the
	 * instruction that would produce it is safe.  Instruction postponement
	 * already captures synonym and output restriction information prior to
	 * the eventual emission point of the instruction.  See
	 * doc/Optimization/Level_Two/Post_phi_data.md §Replay.
	 */
	var postPhiData: PostPhiData? = null

	/**
	 * Answer the descriptive name of this basic block.
	 *
	 * @return
	 *   The basic block's name.
	 */
	fun name(): String = name

	/**
	 * Answer the L2 offset at which the block starts.  Only populated after
	 * code generation has completed.
	 *
	 * @return
	 *   The offset of the start of the block.
	 */
	fun offset(): Int = instructions.firstOrNull()?.offset ?: -1

	/**
	 * Answer this block's [List] of [L2Instruction]. They consist of a sequence
	 * of non-branching instructions, ending in an instruction that branches to
	 * zero or more targets via its [L2PcOperand]s.
	 *
	 * @return
	 *   The block's [List] of [L2Instruction]s.
	 */
	fun instructions(): MutableList<L2Instruction> = instructions

	/**
	 * Answer this block's last [L2Instruction]. This instruction must be a
	 * branching instruction of some sort, having zero or more target edges, but
	 * not falling through to the next instruction (which doesn't exist).
	 *
	 * @return
	 *   The last [L2Instruction] of this block.
	 */
	fun finalInstruction(): L2Instruction = instructions[instructions.size - 1]

	/**
	 * Answer a read-only [List] of predecessor edges of this block.
	 *
	 * @return
	 *   The predecessors.
	 */
	fun predecessorEdges(): List<L2PcOperand> = predecessorEdges

	/**
	 * Add a predecessor, due to an earlier basic block adding an instruction
	 * that reaches this basic block.  Also allow backward edges to attach to
	 * a loop head after code generation has already taken place in the target.
	 *
	 * @param predecessorEdge
	 *   The [L2PcOperand] that leads here.
	 */
	fun addPredecessorEdge(
		predecessorEdge: L2PcOperand)
	{
		predecessorEdges.add(predecessorEdge)
		if (hasStartedCodeGeneration)
		{
			val predecessorManifest = predecessorEdge.manifest()
			for (i in instructions.indices)
			{
				val instruction = instructions[i]
				if (instruction !is L2_PHI<*>)
				{
					// All the phi instructions are at the start, so we've
					// exhausted them.
					break
				}
				// The body of the loop is required to still have available
				// every semantic value mentioned in the original phis.
				instruction.updateLoopHeadPhi(predecessorManifest)
			}
		}
	}

	/**
	 * Remove a predecessor, perhaps due to a branch to it becoming unreachable.
	 *
	 * @param predecessorEdge
	 *   The [L2PcOperand] that no longer leads here.
	 */
	fun removePredecessorEdge(
		predecessorEdge: L2PcOperand)
	{
		if (hasStartedCodeGeneration)
		{
			val index = predecessorEdges.indexOf(predecessorEdge)
			predecessorEdges.removeAt(index)
			for (i in instructions.indices)
			{
				val instruction = instructions[i]
				if (instruction !is L2_PHI<*>)
				{
					// Phi functions are always at the start of a block.
					break
				}
				instruction.replaceWith(instruction.phiWithoutIndex(index))
			}
		}
		predecessorEdges.remove(predecessorEdge)
	}

	/**
	 * Answer the non-modifiable [List] of successor edges that this block has.
	 * The underlying [MutableList] might be changed by other operations, so be
	 * aware that it's not truly immutable, just an immutable view.
	 *
	 * @return
	 *   The successors, as a non-modifiable list.
	 */
	fun successorEdges(): List<L2PcOperand> = successorEdges

	/**
	 * Whether every path into this block crosses a
	 * [reachability barrier][L2PcOperand.isReachabilityBarrier].  A
	 * contradiction found here can't be propagated back past those edges to
	 * remove anything, so the block ends in an [L2_UNREACHABLE_CODE] instead
	 * of an [L2_IMPOSSIBLE_CODE].
	 */
	val isBehindReachabilityBarrier: Boolean
		get() = predecessorEdges.run {
			isNotEmpty() && all(L2PcOperand::isReachabilityBarrier)
		}

	/**
	 * Add a successor edge.
	 *
	 * @param successorEdge
	 *   The [L2PcOperand] leaving this block.
	 */
	fun addSuccessorEdge(successorEdge: L2PcOperand)
	{
		successorEdges.add(successorEdge)
	}

	/**
	 * Remove a successor edge.
	 *
	 * @param successorEdge
	 *   The [L2PcOperand] that no longer leaves this block.
	 */
	fun removeSuccessorEdge(successorEdge: L2PcOperand)
	{
		val success = successorEdges.remove(successorEdge)
		assert(success)
	}

	/**
	 * Having completed code generation in each of its predecessors, prepare
	 * this block for its own code generation.
	 *
	 * Clear the generator's manifest.  Unless this block is an entry point,
	 * populate it with what is common to the manifests of the
	 * [predecessorEdges], creating phi operations where they hold a semantic
	 * value in different registers (see [L2ValueManifest.populateForMerge]).
	 * These will eventually turn into move instructions along the incoming
	 * edges, which will usually end up with the same register color on both
	 * ends of the move, allowing it to be eliminated.
	 *
	 * @param generator
	 *   The [L2GeneratorInterface] generating instructions.
	 */
	fun startIn(
		generator: L2GeneratorInterface)
	{
		generator.currentManifest.clear()
		if (isIrremovable)
		{
			// Irremovable blocks are entry points, and don't require any
			// registers to be defined yet, so ignore any registers that appear
			// to be defined (they're really not).
			return
		}
		// Keep semantic values that are common to all incoming paths.  Create
		// phi functions if the registers disagree.
		generator.currentManifest.populateForMerge(generator, isLoopHead)
	}

	/**
	 * Append an instruction to this basic block, notifying the operands that
	 * the instruction was just added.  Adding a phi instruction automatically
	 * places it at the start.
	 *
	 * @param instruction
	 *   The [L2Instruction] to append.
	 * @param manifest
	 *   The [L2ValueManifest] that is active where this instruction was just
	 *   added to its `L2BasicBlock`.
	 */
	fun addInstruction(
		instruction: L2Instruction,
		manifest: L2ValueManifest)
	{
		assert(isIrremovable || predecessorEdges().isNotEmpty())
		justAddInstruction(instruction)
		instruction.justAdded(manifest)
		manifest.check()
	}

	/**
	 * Append an instruction to this basic block, without telling the operands
	 * that the instruction was just added.  Adding a phi instruction
	 * automatically places it at the start.
	 *
	 * @param instruction
	 *   The [L2Instruction] to append.
	 */
	private fun justAddInstruction(instruction: L2Instruction)
	{
		assert(!hasControlFlowAtEnd)
		assert(instruction.basicBlock() == this)

		if (instruction is L2_PHI<*>)
		{
			// For simplicity, phi functions are routed to the *start* of the
			// block.
			instructions.add(0, instruction)
		}
		else
		{
			instructions.add(instruction)
		}
		hasStartedCodeGeneration = true
		hasControlFlowAtEnd = instruction.altersControlFlow
	}

	/**
	 * Returns the first instruction in the list of instructions that is an
	 * entry point, or null if no such instruction exists.  Note that if
	 * present, an entry point instruction must occur immediately after the phi
	 * instructions, if any.
	 *
	 * @return The entry point instruction, or null if absent.
	 */
	fun entryPointOrNull(): L2Instruction?
	{
		for (instruction in instructions)
		{
			if (instruction.isEntryPoint) return instruction
			if (instruction !is L2_PHI<*>) return null
		}
		return null
	}

	/**
	 * Insert an instruction in this basic block at the specified instruction
	 * index, notifying the operands that the instruction was just added.
	 *
	 * @param index
	 *   The index at which to insert the instruction.
	 * @param instruction
	 *   The [L2Instruction] to insert.
	 */
	fun insertInstruction(index: Int, instruction: L2Instruction)
	{
		assert(instruction.basicBlock() == this)
		instructions.add(index, instruction)
		hasStartedCodeGeneration = true
		instruction.justInserted()
	}

	/**
	 * One of my successors has been replaced.  Update my list of successors
	 * to account for this change.
	 *
	 * @param oldSuccessorEdge
	 *   The [L2PcOperand] that used to be a successor edge.
	 * @param newSuccessorEdge
	 *   The [L2PcOperand] that is a replacement successor edge.
	 */
	fun replaceSuccessorEdge(
		oldSuccessorEdge: L2PcOperand,
		newSuccessorEdge: L2PcOperand)
	{
		successorEdges[successorEdges.indexOf(oldSuccessorEdge)] =
			newSuccessorEdge
	}

	/**
	 * The final instruction of the block altered control flow, and it has just
	 * been removed.  Subsequent code generation may take place in this block.
	 */
	fun removedControlFlowInstruction()
	{
		hasControlFlowAtEnd = false
	}

	/**
	 * The final instruction of the block altered control flow, it was removed
	 * and later re-added to the instructions list directly.
	 */
	fun readdedControlFlowInstruction()
	{
		hasControlFlowAtEnd = true
	}

	/**
	 * Determine whether code added after the last instruction of this block
	 * would be reachable.  Take into account whether the block itself seems
	 * reachable.
	 *
	 * @return
	 *   Whether it would be possible to reach a new instruction added to this
	 *   block.
	 */
	fun currentlyReachable(): Boolean =
		((isIrremovable || predecessorEdges.isNotEmpty())
			&& !hasControlFlowAtEnd)

	/**
	 * Add this block's instructions to the given instruction list.  Also do a
	 * special peephole optimization by removing any preceding [L2_JUMP] if its
	 * target is this block, *unless* this block is a loop head.
	 *
	 * @param output
	 *   The [List] of [L2Instruction]s in which to append this basic block's
	 *   instructions.
	 */
	fun generateOn(output: MutableList<L2Instruction>)
	{
		// If the preceding instruction was a jump to here, remove it.  In
		// fact, a null-jump might be on the end of the list, hiding another
		// jump just behind it that leads here, making that one also be a
		// null-jump.
		var changed: Boolean
		do
		{
			changed = false
			if (output.isNotEmpty())
			{
				val previousInstruction = output.last()
				if (previousInstruction is L2_JUMP)
				{
					if (previousInstruction.target.targetBlock() == this)
					{
						output.removeLast()
						changed = true
					}
				}
			}
		}
		while (changed)
		for (instruction in instructions)
		{
			if (instruction.shouldEmit)
			{
				output.add(instruction)
			}
		}
	}

	override fun toString(): String
	{
		var suffix = ""
		if (instructions.isNotEmpty())
		{
			val firstOffset = instructions[0].offset
			val lastOffset = instructions.last().offset
			if (firstOffset != -1 && lastOffset != -1)
			{
				suffix = " [$firstOffset..$lastOffset]"
			}
		}
		val hex = toHexString(hashCode())
		return "BasicBlock($name)$suffix [$hex]"
	}
}
