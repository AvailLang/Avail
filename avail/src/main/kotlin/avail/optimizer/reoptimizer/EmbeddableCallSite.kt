/*
 * EmbeddableCallSite.kt
 * Copyright © 1993-2026, The Avail Foundation, LLC.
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
package avail.optimizer.reoptimizer

import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.A_RawFunction.Companion.methodName
import avail.descriptor.representation.A_String.Companion.asNativeString
import avail.descriptor.representation.NilDescriptor.Companion.nil
import avail.descriptor.types.PrimitiveTypeDescriptor.Types
import avail.interpreter.levelTwo.L2Instruction
import avail.interpreter.levelTwo.L2JVMChunk
import avail.interpreter.levelTwo.operand.L2IntImmediateOperand
import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedVectorOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedVectorOperand
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType
import avail.interpreter.levelTwo.operation.L2_ADD_UNDER_FROZEN_FRAME
import avail.interpreter.levelTwo.operation.L2_CREATE_CONTINUATION
import avail.interpreter.levelTwo.operation.L2_CREATE_L1_CONTINUATION
import avail.interpreter.levelTwo.operation.L2_ENTER_FREEZE
import avail.interpreter.levelTwo.operation.L2_ENTER_L2_CHUNK
import avail.interpreter.levelTwo.operation.L2_EXIT_FREEZE
import avail.interpreter.levelTwo.operation.L2_GET_CURRENT_CONTINUATION
import avail.interpreter.levelTwo.operation.L2_INVOKE
import avail.interpreter.levelTwo.operation.L2_INVOKE_CONSTANT_FUNCTION
import avail.interpreter.levelTwo.operation.L2_JUMP
import avail.interpreter.levelTwo.operation.L2_PHI
import avail.interpreter.levelTwo.operation.L2_SAVE_ALL_AND_PC_TO_INT
import avail.interpreter.levelTwo.operation.L2_UPDATE_SLOTS
import avail.interpreter.levelTwo.operation.RewrittenCallSite
import avail.interpreter.primitive.functions.P_CloseFunction
import avail.optimizer.L2BasicBlock
import avail.optimizer.L2Generator
import avail.optimizer.L2Optimizer
import avail.optimizer.reoptimizer.L2Inliner.Companion.inlinableChunkFor
import avail.optimizer.reoptimizer.L2Inliner.Companion.maxBlocksForEmbedding
import avail.optimizer.values.Frame
import avail.optimizer.values.L2SemanticSlot
import kotlin.math.max

/**
 * A call of the graph being optimized, an [L2_INVOKE] or
 * [L2_INVOKE_CONSTANT_FUNCTION] in warm code, whose callee [L2Inliner] can
 * embed in place of the call.  [L2Optimizer.embedCallees] finds these in the
 * graph with [ofOrNull], then regenerates the graph, and [embed]s each call
 * site in place of its invoke.
 *
 * The invoke's own edges say where the embedded code continues:
 * * A return of the callee writes the invoke's result, and continues at its
 *   `ifReturn` target, where the check of the result follows, folding away
 *   when the callee's result type suffices.
 * * A fallback of the callee to L1, or a report of a wrong result, stacks
 *   the callee's frame for reification some other way, then continues at
 *   the invoke's `ifReification` target, which reifies the caller's frame
 *   beneath it.
 * * A freeze of any continuation that the callee builds also builds the
 *   caller's frame, stopped at this call, as an L1 continuation, and slides
 *   it beneath the frames built so far
 *   (doc/Optimization/Level_Two/Variable_elision.md
 *   §Freezing.Embedded frames).
 *
 * The caller's frame at the call is described by the [L2_CREATE_CONTINUATION]
 * on the invoke's reification path, which the L1 translation of each call
 * generates.  Its frame slots hold [nil] for variables whose creation is
 * still postponed there, and its freeze subgraph creates them, so the
 * caller's frame is built from both.  If the call is in a frame that was
 * itself embedded, that freeze subgraph ends by building the frames around
 * it, and the freeze built here replays that ending after building the
 * caller's frame.  So embedding a callee in an embedded callee nests their
 * frames, one embedding pass at a time.
 *
 * The invoke's result is written to a slot of the calling frame (see
 * [L2SemanticSlot]), which says which frame makes the call.  A call whose
 * result or reification path does not have this shape is in an inconsistent
 * graph, and is reported rather than embedded.
 *
 * @property invoke
 *   The [L2_INVOKE] or [L2_INVOKE_CONSTANT_FUNCTION] of the source graph.
 * @property rawFunction
 *   The [A_RawFunction] that the invoke is known to run.
 * @property calleeChunk
 *   The callee's [L2JVMChunk], whose [L2JVMChunk.inlinableGraph] is
 *   embedded.
 * @property callerFrame
 *   The [Frame] that makes the call.
 * @property reificationComputations
 *   The computations on the invoke's reification path, before the
 *   [callerContinuation], of what it reads.  A regeneration that forced
 *   them there, since they cannot run in a freeze, may have left them
 *   nowhere else along the call's paths.  The embedding postpones them
 *   where the invoke was, so that each of the callee's own reifications
 *   forces them before reifying, where they can run.
 * @property callerContinuation
 *   The [L2_CREATE_CONTINUATION] on the invoke's reification path, which
 *   reifies the [callerFrame] stopped at this call.
 * @property frozenSlots
 *   The reads of the variables whose creation is postponed past the
 *   [callerContinuation], by the one-based index of the frame slot that
 *   holds each, as its freeze subgraph writes them into the frame.
 * @property frozenSlotCreations
 *   The instructions of the [callerContinuation]'s freeze subgraph before it
 *   writes the [frozenSlots], which create those variables.  This may be the
 *   only place they are created along the call's paths, since a
 *   regeneration that postponed their creation past the continuation left it
 *   only there.
 * @property enclosingFreeze
 *   The instructions of the [callerContinuation]'s freeze subgraph after it
 *   writes the [frozenSlots], through its [L2_EXIT_FREEZE], which build the
 *   frames around the [callerFrame].  It is empty if the continuation has no
 *   freeze subgraph.
 *
 * @constructor
 * Create a call site that [ofOrNull] has found embeddable.
 */
internal class EmbeddableCallSite private constructor(
	private val invoke: L2Instruction,
	private val rawFunction: A_RawFunction,
	private val calleeChunk: L2JVMChunk,
	private val callerFrame: Frame,
	private val reificationComputations: List<L2Instruction>,
	private val callerContinuation: L2_CREATE_CONTINUATION,
	private val frozenSlots: Map<Int, L2ReadBoxedOperand>,
	private val frozenSlotCreations: List<L2Instruction>,
	private val enclosingFreeze: List<L2Instruction>)
{
	/**
	 * The operands of an [L2_INVOKE] or [L2_INVOKE_CONSTANT_FUNCTION], as
	 * transformed for the position at which it is being regenerated.
	 *
	 * @property function
	 *   The function being invoked.
	 * @property arguments
	 *   The arguments of the call.
	 * @property result
	 *   The invoke's write of its result.
	 * @property returningFunction
	 *   The invoke's write of the function that returned its result, if the
	 *   result must be checked.
	 * @property ifReturn
	 *   The invoke's edge for a normal return.
	 * @property ifReification
	 *   The invoke's edge for reification during the call.
	 */
	private class CallOperands(
		val function: L2ReadBoxedOperand,
		val arguments: List<L2ReadBoxedOperand>,
		val result: L2WriteBoxedOperand,
		val returningFunction: L2WriteBoxedVectorOperand,
		val ifReturn: L2PcOperand,
		val ifReification: L2PcOperand)

	/**
	 * Embed the callee in place of the [invoke], which the [regenerator] is
	 * regenerating into the graph of the [generator].  Answer `false`, having
	 * generated nothing, if the graph being generated has already reached
	 * [maxBlocksForEmbedding] blocks.
	 *
	 * @param regenerator
	 *   The [L2Regenerator] regenerating the graph that holds the [invoke].
	 * @param generator
	 *   The [L2Generator] of the graph being generated.
	 * @return
	 *   Whether the callee was embedded.
	 */
	fun embed(regenerator: L2Regenerator, generator: L2Generator): Boolean
	{
		val blockCount = generator.controlFlowGraph.basicBlockOrder.size
		if (blockCount >= maxBlocksForEmbedding) return false
		with(regenerator) {
			val transformed = basicTransformInstruction(invoke)
			val call = when (transformed)
			{
				is L2_INVOKE -> CallOperands(
					transformed.calledFunction,
					transformed.arguments.elements,
					transformed.result,
					transformed.returningFunction,
					transformed.ifReturn,
					transformed.ifReification)
				is L2_INVOKE_CONSTANT_FUNCTION -> CallOperands(
					boxedConstant(transformed.constantFunction.constant),
					transformed.arguments.elements,
					transformed.result,
					transformed.returningFunction,
					transformed.ifReturn,
					transformed.ifReification)
				else -> throw AssertionError("not an invoke: $transformed")
			}
			val inlinedFrame = Frame(
				callerFrame,
				rawFunction,
				callerContinuation.levelOnePc.intValue,
				rawFunction.methodName.asNativeString())
			for (value in calleeChunk.contingentValues)
			{
				addContingentValue(value)
			}
			generator.embeddingDepth = max(
				generator.embeddingDepth,
				callerFrame.depth() + calleeChunk.embeddingDepth)
			val inliner = L2Inliner(
				generator,
				calleeChunk,
				inlinedFrame,
				call.function,
				call.arguments,
				call.ifReification.targetBlock())
			// Pure computations are only postponed here, until the embedded
			// code needs them.
			reificationComputations.forEach { instruction ->
				if (currentlyReachable()) processInstruction(instruction)
			}
			inliner.inline()
			startBlock(inliner.freezeBlock)
			if (currentlyReachable()) generateFreezeOfCaller()
			startBlock(inliner.returnBlock)
			if (currentlyReachable())
			{
				RewrittenCallSite(
					this,
					call.function,
					call.result,
					call.returningFunction,
					call.ifReturn,
					call.ifReification
				).useAnswer(readBoxed(inlinedFrame.result()))
			}
		}
		return true
	}

	/**
	 * Generate the content of the [L2Inliner.freezeBlock], which a freeze of
	 * any continuation built by the embedded callee reaches after building
	 * the callee's own frames.  Create the variables of the [frozenSlots],
	 * build the [callerFrame], stopped at this call, as an L1 continuation,
	 * and slide it beneath the frames built so far.  Then build the frames
	 * around it as the [callerContinuation]'s own freeze would, and exit the
	 * freeze.
	 */
	private fun L2Regenerator.generateFreezeOfCaller()
	{
		frozenSlotCreations.forEach { instruction ->
			if (currentlyReachable()) processInstruction(instruction)
		}
		if (!currentlyReachable()) return
		val create = callerContinuation
		val slots = create.slotValues.elements.mapIndexed { zeroIndex, read ->
			transformOperand(frozenSlots[zeroIndex + 1] ?: read)
		}
		val frameWrite = boxedWriteTemp(
			"frame of ${create.code.constant.methodName.asNativeString()}",
			restrictionForType(Types.CONTINUATION()))
		+L2_CREATE_L1_CONTINUATION(
			transformOperand(create.function),
			L2IntImmediateOperand(create.levelOnePc.intValue),
			L2IntImmediateOperand(create.levelOneStackp.intValue),
			L2ReadBoxedVectorOperand(slots),
			frameWrite)
		+L2_ADD_UNDER_FROZEN_FRAME(readBoxed(frameWrite))
		if (enclosingFreeze.isEmpty())
		{
			exitFreeze()
			return
		}
		enclosingFreeze.forEach { instruction ->
			if (currentlyReachable()) processInstruction(instruction)
		}
	}

	companion object
	{
		/**
		 * Answer the call site of the given instruction of a graph being
		 * optimized, if it is an [L2_INVOKE] or [L2_INVOKE_CONSTANT_FUNCTION]
		 * whose callee is known and can be embedded, or `null` otherwise.
		 * The callee is known if the invoke's function is a constant, or was
		 * closed from a constant raw function, as a block that a primitive
		 * like `If|if_then_else` invokes in place usually was (see
		 * [P_CloseFunction.rawFunctionIn]).  Whether it can be embedded at
		 * all is decided by [inlinableChunkFor].  The caller does not check
		 * whether the instruction's block is cold.
		 *
		 * The invoke's result must be a slot of the frame making the call,
		 * and its reification path must reify that frame (see
		 * [EmbeddableCallSite]).  Otherwise the graph is inconsistent, and
		 * the invoke is reported (see [reportInconsistency]) and not
		 * embedded.
		 *
		 * @param instruction
		 *   An [L2Instruction] of the graph being optimized.
		 * @return
		 *   The [EmbeddableCallSite], or `null`.
		 */
		fun ofOrNull(instruction: L2Instruction): EmbeddableCallSite?
		{
			val rawFunction: A_RawFunction?
			val result: L2WriteBoxedOperand
			val ifReification: L2PcOperand
			when (instruction)
			{
				is L2_INVOKE ->
				{
					rawFunction = P_CloseFunction.rawFunctionIn(
						instruction.ifReturn.manifest(),
						instruction.calledFunction.semanticValue())
					result = instruction.result
					ifReification = instruction.ifReification
				}
				is L2_INVOKE_CONSTANT_FUNCTION ->
				{
					rawFunction = instruction.constantFunction.constant.code()
					result = instruction.result
					ifReification = instruction.ifReification
				}
				else -> return null
			}
			if (rawFunction === null) return null
			val slot = result.semanticValues()
				.filterIsInstance<L2SemanticSlot>()
				.singleOrNull()
				?: return reportInconsistency(
					instruction,
					"its result is not one slot of the calling frame")
			val callerFrame = slot.frame
			// TODO: Whether to embed a callee should also depend on whether
			//  the call is passed, or the callee captures, a closure, label,
			//  or local variable produced in the caller, since embedding lets
			//  variable elision see through them.
			val calleeChunk = inlinableChunkFor(rawFunction, callerFrame)
				?: return null
			val reificationComputations = mutableListOf<L2Instruction>()
			val create = callerContinuationOrNull(
				instruction, ifReification, reificationComputations
			) ?: return null
			val pc = create.levelOnePc.intValue
			if (slot.pcAfter != pc && slot.pcAfter != pc - 1)
			{
				return reportInconsistency(
					instruction,
					"its result is the slot after pc ${slot.pcAfter}, but " +
						"its reification path reifies the caller at pc $pc")
			}
			if (!create.code.constant.equals(callerFrame.code))
			{
				return reportInconsistency(
					instruction,
					"its reification path reifies a frame of other code")
			}
			val frozenSlots = mutableMapOf<Int, L2ReadBoxedOperand>()
			val frozenSlotCreations = mutableListOf<L2Instruction>()
			val enclosingFreeze = mutableListOf<L2Instruction>()
			val freezeEdge = create.freeze.edges.singleOrNull()
			if (freezeEdge !== null)
			{
				val subgraph = freezeSubgraphOrNull(instruction, freezeEdge)
					?: return null
				if (subgraph.firstOrNull() !is L2_ENTER_FREEZE)
				{
					return reportInconsistency(
						instruction,
						"the caller's freeze subgraph does not begin by " +
							"entering the freeze")
				}
				val updates = subgraph.filterIsInstance<L2_UPDATE_SLOTS>()
				if (updates.size > 1)
				{
					return reportInconsistency(
						instruction,
						"the caller's freeze subgraph writes the frame's " +
							"slots more than once")
				}
				val update = updates.singleOrNull()
				update?.run {
					slotIndices.constant.zip(variables.elements)
						.forEach { (index, read) -> frozenSlots[index] = read }
				}
				val updateIndex = subgraph.indexOfFirst { it === update }
				if (updateIndex >= 0)
				{
					frozenSlotCreations.addAll(subgraph.subList(1, updateIndex))
				}
				enclosingFreeze.addAll(
					subgraph.subList(max(updateIndex, 0) + 1, subgraph.size))
			}
			else if (callerFrame.outerFrame !== null)
			{
				return reportInconsistency(
					instruction,
					"the embedded caller's continuation has no freeze " +
						"subgraph to build the frames around it")
			}
			return EmbeddableCallSite(
				instruction,
				rawFunction,
				calleeChunk,
				callerFrame,
				reificationComputations,
				create,
				frozenSlots,
				frozenSlotCreations,
				enclosingFreeze)
		}

		/**
		 * Answer the [L2_CREATE_CONTINUATION] on the given invoke's
		 * reification path, which reifies the frame making the call.  The
		 * path is the entry point that the reified frame resumes at, the
		 * [L2_SAVE_ALL_AND_PC_TO_INT] that saves its registers, the
		 * [L2_GET_CURRENT_CONTINUATION] of the frame's caller, then the
		 * creation of its continuation, possibly after computations of what
		 * the creation reads, which are added to [computations].  If it is
		 * not, report the inconsistency and answer `null`.
		 *
		 * @param invoke
		 *   The invoke.
		 * @param ifReification
		 *   The invoke's edge for reification during the call.
		 * @param computations
		 *   Where to add the computations on the path, in order.
		 * @return
		 *   The [L2_CREATE_CONTINUATION], or `null`.
		 */
		private fun callerContinuationOrNull(
			invoke: L2Instruction,
			ifReification: L2PcOperand,
			computations: MutableList<L2Instruction>
		): L2_CREATE_CONTINUATION?
		{
			var block: L2BasicBlock = ifReification.targetBlock()
			val visited = mutableSetOf<L2BasicBlock>()
			while (visited.add(block))
			{
				val last = block.instructions().last()
				block.instructions().forEach { instruction ->
					when
					{
						instruction is L2_CREATE_CONTINUATION ->
							return instruction
						instruction === last -> Unit
						instruction.altersControlFlow ->
							return reportInconsistency(
								invoke,
								"its reification path has a branch inside " +
									"block '${block.name()}'")
						instruction is L2_ENTER_L2_CHUNK
							|| instruction is L2_GET_CURRENT_CONTINUATION
							|| instruction is L2_PHI<*> -> Unit
						instruction.hasSideEffect ->
							return reportInconsistency(
								invoke,
								"its reification path has a side effect " +
									"before reifying the caller, at " +
									"$instruction")
						else -> computations.add(instruction)
					}
				}
				block = when (last)
				{
					is L2_SAVE_ALL_AND_PC_TO_INT -> last.ifFallThrough
					is L2_JUMP -> last.target
					else -> return reportInconsistency(
						invoke,
						"its reification path leaves block " +
							"'${block.name()}' through $last, without " +
							"reifying the caller")
				}.targetBlock()
			}
			return reportInconsistency(invoke, "its reification path loops")
		}

		/**
		 * Answer the instructions of the freeze subgraph that the given edge
		 * of an [L2_CREATE_CONTINUATION] leads to, in order, through its
		 * [L2_EXIT_FREEZE].  The subgraph runs straight through, possibly
		 * across jumps.  If it does not, report the inconsistency and answer
		 * `null`.
		 *
		 * @param invoke
		 *   The invoke whose reification path holds the continuation.
		 * @param freezeEdge
		 *   The continuation's edge to its freeze subgraph.
		 * @return
		 *   The subgraph's [L2Instruction]s, or `null`.
		 */
		private fun freezeSubgraphOrNull(
			invoke: L2Instruction,
			freezeEdge: L2PcOperand
		): List<L2Instruction>?
		{
			val instructions = mutableListOf<L2Instruction>()
			var block: L2BasicBlock = freezeEdge.targetBlock()
			val visited = mutableSetOf<L2BasicBlock>()
			while (visited.add(block))
			{
				val last = block.instructions().last()
				block.instructions().forEach { instruction ->
					if (instruction is L2_JUMP) return@forEach
					if (instruction.altersControlFlow
						&& instruction !is L2_EXIT_FREEZE)
					{
						return reportInconsistency(
							invoke,
							"the caller's freeze subgraph branches at " +
								"$instruction")
					}
					instructions.add(instruction)
				}
				when (last)
				{
					is L2_EXIT_FREEZE -> return instructions
					is L2_JUMP -> block = last.target.targetBlock()
					else -> return reportInconsistency(
						invoke,
						"the caller's freeze subgraph ends at $last")
				}
			}
			return reportInconsistency(
				invoke, "the caller's freeze subgraph loops")
		}

		/**
		 * Report that the given invoke is not embedded, because the graph
		 * around it is not shaped the way the L1 translation and the
		 * optimizer's passes shape every call.  This is a bug in whatever
		 * produced the graph, and is reported where it is visible, rather
		 * than merely keeping the call.
		 *
		 * @param invoke
		 *   The invoke that is not embedded.
		 * @param problem
		 *   What is wrong with the graph around it.
		 * @return
		 *   `null`, for the caller to answer.
		 */
		private fun reportInconsistency(
			invoke: L2Instruction,
			problem: String
		): Nothing?
		{
			// TODO: Fail instead, once embedding has proved stable.
			System.err.println(
				"Not embedding the callee of an invoke in block " +
					"'${invoke.basicBlock().name()}', since $problem:\n" +
					"$invoke")
			return null
		}
	}
}
