/*
 * L2Inliner.kt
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
import avail.descriptor.representation.A_RawFunction.Companion.startingChunk
import avail.interpreter.levelTwo.HiddenVariable
import avail.interpreter.levelTwo.HiddenVariable.CURRENT_CONTINUATION
import avail.interpreter.levelTwo.HiddenVariable.CURRENT_FUNCTION
import avail.interpreter.levelTwo.HiddenVariable.STACK_REIFIER
import avail.interpreter.levelTwo.L2Instruction
import avail.interpreter.levelTwo.L2JVMChunk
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
import avail.interpreter.levelTwo.operation.L2_CREATE_CONTINUATION
import avail.interpreter.levelTwo.operation.L2_DECREMENT_COUNTER_AND_REOPTIMIZE_ON_ZERO
import avail.interpreter.levelTwo.operation.L2_ENTER_L2_CHUNK_FOR_CALL
import avail.interpreter.levelTwo.operation.L2_EXIT_FREEZE
import avail.interpreter.levelTwo.operation.L2_FALL_BACK_TO_L1
import avail.interpreter.levelTwo.operation.L2_INLINED_FALL_BACK_TO_L1
import avail.interpreter.levelTwo.operation.L2_INVOKE_INVALID_MESSAGE_RESULT_FUNCTION
import avail.interpreter.levelTwo.operation.L2_JUMP_BACK
import avail.interpreter.levelTwo.operation.L2_LOOP_ENTER
import avail.interpreter.levelTwo.operation.L2_LOOP_EXIT
import avail.interpreter.levelTwo.operation.L2_LOOP_HEAD
import avail.interpreter.levelTwo.operation.L2_REIFY_IF_INTERRUPT
import avail.interpreter.levelTwo.operation.L2_RETURN
import avail.interpreter.primitive.functions.P_FunctionOuter
import avail.optimizer.L2BasicBlock
import avail.optimizer.L2ControlFlowGraph
import avail.optimizer.L2Generator
import avail.optimizer.L2Optimizer
import avail.optimizer.L2Optimizer.GenerationMode.BySemanticValue
import avail.optimizer.OptimizationLevel
import avail.optimizer.OptimizationPhase
import avail.optimizer.PostPhiData
import avail.optimizer.reoptimizer.L2Inliner.Companion.inlinableChunkFor
import avail.optimizer.reoptimizer.L2Inliner.Companion.maxInlinedBlocks
import avail.optimizer.values.Frame
import avail.optimizer.values.L2SemanticCaller
import avail.optimizer.values.L2SemanticValue
import avail.utility.cast
import avail.utility.mapToSet
import java.util.IdentityHashMap

/**
 * An [L2Regenerator] that embeds a callee's [L2JVMChunk.inlinableGraph] at a
 * call site of the graph being generated, so that the call costs no
 * invocation, and the caller's knowledge of the arguments flows into the
 * callee's code.
 *
 * A callee is embedded only if [inlinableChunkFor] finds its chunk suitable,
 * at an [OptimizationLevel] that
 * [inlines&#32;callees][OptimizationLevel.inlinesCallees], and while the
 * chunk being generated is not expected to grow past
 * [maxInstructionsForEmbedding] instructions (see [EmbeddableCallSite.embed]).
 * The
 * callee's graph was kept when its own chunk was built, at
 * [OptimizationPhase.CAPTURE_INLINABLE_GRAPH], in SSA form and keyed by
 * semantic value.  Callees are embedded by [L2Optimizer.embedCallees], which
 * rewrites each [EmbeddableCallSite]'s invoke into an embedding.  The call
 * site supplies its invoke's reification target, and generates the
 * [freezeBlock] and the [returnBlock] after [inline] embeds the graph.
 *
 * Every [L2SemanticValue] of the callee's graph belongs to the callee's
 * [Frame]s.  The inliner moves them into [inlinedFrame], a new frame whose
 * outer frame is the caller's frame at the call site, so they stay distinct
 * from the caller's values, and from those of any other embedding of the same
 * callee.  Before regenerating each instruction of the callee's graph, it
 * makes a copy whose operands and edge manifests already use the inlined
 * frame ([L2Instruction.sourceCopyWithOperands]), then regenerates that copy
 * exactly as any regeneration would.  The callee's [PostPhiData] is
 * translated the same way.  The callee's graph itself is only read, so
 * several translations may embed it at once.
 *
 * Each instruction says how it is embedded ([L2Instruction.embedIn]), and
 * whether it can be at all ([L2Instruction.isEmbeddable]).  A few
 * instructions describe the callee's own invocation, and are replaced:
 * * [L2_ENTER_L2_CHUNK_FOR_CALL] binds the arguments of the call site to the
 *   callee's argument slots, and the function being invoked to the callee's
 *   function, if it captures it.  The callee's outers then come from where
 *   the caller made the function (see [P_FunctionOuter]).
 * * [L2_DECREMENT_COUNTER_AND_REOPTIMIZE_ON_ZERO] disappears; the callee is
 *   not being invoked.
 * * [L2_REIFY_IF_INTERRUPT] disappears, along with its reification path,
 *   unless it is inside one of the callee's loops (see
 *   [isInsideCalleeLoop]).  Code outside them runs for a bounded time, and
 *   the caller checks for interrupts at its own entry and loops.
 * * [L2_FALL_BACK_TO_L1] becomes an [L2_INLINED_FALL_BACK_TO_L1], which
 *   continues the callee in L1, then either continues like a return or, if
 *   the L1 code reifies, reifies the caller's frame through the call site's
 *   reification path.
 * * [L2_INVOKE_INVALID_MESSAGE_RESULT_FUNCTION], which always reifies after
 *   stacking the callee's frame, gains an edge to the call site's
 *   reification path, which stacks the caller's frame beneath it.
 * * [L2_RETURN] moves the result into the [inlinedFrame]'s
 *   [result][Frame.result], leaves the callee's loop, if it has one, with an
 *   [L2_LOOP_EXIT], and jumps to the code after the call.
 * * [L2_EXIT_FREEZE] becomes a jump to the call site's [freezeBlock].
 *
 * The callee may make calls of its own, and reify when they do.  A
 * reification builds one continuation for the whole chunk, that of the
 * innermost frame, whose register dump holds every live register, the
 * caller's included.  Its caller is the [rootFrame]'s reified caller, since
 * the callee's outermost reified caller is translated to that.  Every
 * [L2_CREATE_CONTINUATION] of the callee gets a freeze subgraph, and each of
 * those ends at the [freezeBlock], which builds the caller's frame as an L1
 * continuation and slides it beneath the continuation being frozen
 * (doc/Optimization/Level_Two/Variable_elision.md
 * §Freezing.Embedded frames).  A callee that embeds callees of its own was
 * built the same way, so its freeze subgraphs build their callers' frames
 * before reaching its exits, which build this caller's frame in turn.
 *
 * A callee whose own frame loops brings its loop along: an [L2_LOOP_ENTER],
 * the head that begins with an [L2_LOOP_HEAD], and each [L2_JUMP_BACK], are
 * embedded as they are, in the [inlinedFrame], and so are the loops of
 * frames the callee embedded in turn, with their [L2_LOOP_EXIT]s.  The
 * callee's loops nest inside those that enclose the call site (see
 * [L2BasicBlock.enclosingLoopHeads]).  Such a callee's frame had its label
 * optimized away, every restart having become a jump back.  A callee that
 * still creates a label, restarts a reified label, or catches exceptions is
 * not embedded (see [inlinableChunkFor]).
 *
 * @property calleeChunk
 *   The callee's [L2JVMChunk].
 * @property calleeGraph
 *   The callee chunk's [L2JVMChunk.inlinableGraph], which is embedded.
 * @property inlinedFrame
 *   The [Frame] that the callee's values belong to once embedded.
 * @property function
 *   The function being invoked, as read in the caller.
 * @property arguments
 *   The arguments of the call, as read in the caller.
 * @property reificationTarget
 *   The target of the reification edge of the invoke being replaced, where
 *   the caller's frame is reified for this call, as it would be if a real
 *   call of the callee reified.  It begins with the entry point at which
 *   the caller's frame resumes, and regeneration gives each edge to it a
 *   copy of its own.
 *
 * @constructor
 * Create an inliner that embeds the [calleeGraph] at the current position of
 * the [targetGenerator].
 *
 * @param targetGenerator
 *   The [L2Generator] of the caller's graph.
 */
class L2Inliner internal constructor(
	targetGenerator: L2Generator,
	internal val calleeChunk: L2JVMChunk,
	private val calleeGraph: L2ControlFlowGraph,
	internal val inlinedFrame: Frame,
	internal val function: L2ReadBoxedOperand,
	internal val arguments: List<L2ReadBoxedOperand>,
	internal val reificationTarget: L2BasicBlock
) : L2Regenerator(targetGenerator, BySemanticValue)
{
	/**
	 * Each [Frame] of the callee's graph, mapped to the frame that replaces
	 * it.  Frames compare by identity, so each must be translated exactly
	 * once.
	 */
	private val frameMap = IdentityHashMap<Frame, Frame>()

	/** Each [L2SemanticValue] of the callee's graph, translated. */
	private val valueMap = mutableMapOf<L2SemanticValue, L2SemanticValue>()

	/** Each block's translated [PostPhiData], or `null` if it had none. */
	private val postPhiDataMap = IdentityHashMap<L2BasicBlock, PostPhiData?>()

	/**
	 * The block that each of the callee's returns jumps to, with the result
	 * in the [inlinedFrame]'s [result][Frame.result].
	 */
	internal val returnBlock = createBasicBlock(
		"after inlined ${inlinedFrame.codeName}")

	/**
	 * The block that each of the callee's freeze subgraphs jumps to in place
	 * of its [L2_EXIT_FREEZE].  The call site makes it build the caller's
	 * frame, stopped at this call, as an L1 continuation, slide that beneath
	 * the frames built so far, and exit the freeze in turn
	 * (doc/Optimization/Level_Two/Variable_elision.md
	 * §Freezing.Embedded frames).
	 */
	internal val freezeBlock = createBasicBlock(
		"freeze caller of inlined ${inlinedFrame.codeName}",
		L2ControlFlowGraph.Zone(
			L2ControlFlowGraph.ZoneType.FREEZING,
			"Freezing caller of inlined ${inlinedFrame.codeName}"),
		isCold = true)

	/**
	 * The outermost [Frame] of the chunk being generated, whose
	 * [reified&#32;caller][Frame.reifiedCaller] is the continuation that any
	 * reification within the chunk builds upon.
	 */
	private val rootFrame =
		generateSequence(inlinedFrame, Frame::outerFrame).last()

	/**
	 * Every [L2_CREATE_CONTINUATION] of the callee gets a freeze subgraph,
	 * since freezing its continuation must also build the caller's frame.
	 */
	override val freezesBuildEnclosingFrames get() = true

	/**
	 * End a freeze subgraph of the callee by jumping to the [freezeBlock],
	 * which builds the caller's frame.
	 */
	override fun exitFreeze()
	{
		jumpTo(freezeBlock)
	}

	/** Translate a [Frame] of the callee's graph. */
	private fun mapFrame(frame: Frame): Frame =
		frameMap.getOrPut(frame) { frame.transform(inlinedFrame, ::mapFrame) }

	/**
	 * Translate an [L2SemanticValue] of the callee's graph.  The
	 * [reified&#32;caller][Frame.reifiedCaller] of the callee's outermost frame
	 * occurs only where the callee reifies, as the caller of the one
	 * continuation that a reification builds for the whole chunk.  Once
	 * embedded, that is the reified caller of the [rootFrame].
	 */
	private fun mapValue(value: L2SemanticValue): L2SemanticValue =
		valueMap.getOrPut(value) {
			when
			{
				value is L2SemanticCaller && value.frame.outerFrame === null ->
					rootFrame.reifiedCaller()
				else -> value.transform(::mapValue, ::mapFrame)
			}
		}

	/**
	 * A loop head of the callee stays a loop head, of the same loop, whose
	 * frame is translated into the [inlinedFrame].
	 */
	override fun loopingFrameOf(sourceBlock: L2BasicBlock): Frame? =
		sourceBlock.loopingFrame?.let(::mapFrame)

	/**
	 * How many loops enclose the call site, set when the callee is embedded
	 * (see [inline]).  The callee's loops nest inside them.
	 */
	private var callSiteLoopDepth = -1

	/**
	 * Whether the current position is inside one of the callee's loops,
	 * rather than only inside those that enclose the call site.
	 */
	internal val isInsideCalleeLoop: Boolean
		get() = currentBlock().enclosingLoopHeads.size > callSiteLoopDepth

	/**
	 * Leave each of the callee's loops that encloses the current position,
	 * with an [L2_LOOP_EXIT] apiece, innermost first, so that the code after
	 * the call is enclosed only by the loops that enclose the call site.
	 */
	internal fun leaveCalleeLoops()
	{
		while (currentlyReachable() && isInsideCalleeLoop)
		{
			+L2_LOOP_EXIT(this)
		}
	}

	/**
	 * The callee's entry points are not entry points of the chunk it is
	 * embedded in, which reaches the callee's code only through the call site.
	 */
	override fun isIrremovable(sourceBlock: L2BasicBlock): Boolean = false

	override fun postPhiDataOf(sourceBlock: L2BasicBlock): PostPhiData?
	{
		if (sourceBlock !in postPhiDataMap)
		{
			postPhiDataMap[sourceBlock] =
				sourceBlock.postPhiData?.transform(::mapValue)
		}
		return postPhiDataMap[sourceBlock]
	}

	/**
	 * Copy each operand of a callee instruction with its semantic values, and
	 * its edges' manifests, translated into the [inlinedFrame].  An edge
	 * still leads to its block in the callee's graph, which [mapBlock]
	 * translates during regeneration.
	 */
	private val operandMapper = object : L2OperandDispatcher
	{
		/** The operand being translated, replaced by its translation. */
		var operand: L2Operand? = null

		/** Translate any operand. */
		fun <O : L2Operand> map(original: O): O
		{
			operand = original
			original.dispatchOperand(this)
			return operand!!.cast()
		}

		override fun doOperand(operand: L2CommentOperand) = Unit

		override fun doOperand(operand: L2ConstantOperand) = Unit

		override fun doOperand(operand: L2IntImmediateOperand) = Unit

		override fun doOperand(operand: L2FloatImmediateOperand) = Unit

		override fun doOperand(operand: L2ArbitraryConstantOperand<*>) = Unit

		override fun doOperand(operand: L2PcOperand)
		{
			this.operand = L2PcOperand(
				operand.targetBlock(),
				operand.isBackward,
				operand.manifest().transform(::mapValue),
				operand.optionalName)
		}

		override fun doOperand(operand: L2ReadIntOperand)
		{
			this.operand = L2ReadIntOperand(mapValue(operand.semanticValue()))
		}

		override fun doOperand(operand: L2ReadFloatOperand)
		{
			this.operand =
				L2ReadFloatOperand(mapValue(operand.semanticValue()))
		}

		override fun doOperand(operand: L2ReadBoxedOperand)
		{
			this.operand =
				L2ReadBoxedOperand(mapValue(operand.semanticValue()))
		}

		override fun doOperand(operand: L2ReadBoxedVectorOperand)
		{
			this.operand = L2ReadBoxedVectorOperand(
				operand.elements.map { map(it) })
		}

		override fun doOperand(operand: L2ReadIntVectorOperand)
		{
			this.operand = L2ReadIntVectorOperand(
				operand.elements.map { map(it) })
		}

		override fun doOperand(operand: L2ReadFloatVectorOperand)
		{
			this.operand = L2ReadFloatVectorOperand(
				operand.elements.map { map(it) })
		}

		override fun doOperand(operand: L2ReadMixedVectorOperand)
		{
			this.operand = L2ReadMixedVectorOperand(
				operand.elements.map { map<L2ReadOperand<*>>(it) })
		}

		override fun doOperand(operand: L2WriteIntOperand)
		{
			this.operand = L2WriteIntOperand(
				operand.semanticValues().mapToSet { mapValue(it) },
				operand.restriction())
		}

		override fun doOperand(operand: L2WriteFloatOperand)
		{
			this.operand = L2WriteFloatOperand(
				operand.semanticValues().mapToSet { mapValue(it) },
				operand.restriction())
		}

		override fun doOperand(operand: L2WriteBoxedOperand)
		{
			this.operand = L2WriteBoxedOperand(
				operand.semanticValues().mapToSet { mapValue(it) },
				operand.restriction())
		}

		override fun doOperand(operand: L2WriteBoxedVectorOperand)
		{
			this.operand = L2WriteBoxedVectorOperand(
				operand.elements.map { map(it) })
		}

		override fun doOperand(operand: L2PcVectorOperand)
		{
			this.operand = L2PcVectorOperand(operand.edges.map { map(it) })
		}
	}

	/**
	 * Embed an instruction of the callee's graph, as the instruction itself
	 * directs (see [L2Instruction.embedIn]).
	 */
	override fun processInstruction(sourceInstruction: L2Instruction) =
		sourceInstruction.embedIn(this)

	/**
	 * Regenerate an instruction of the callee's graph as it is, with its
	 * semantic values and edge manifests translated into the [inlinedFrame].
	 *
	 * @param sourceInstruction
	 *   The [L2Instruction] of the callee's graph.
	 */
	internal fun embedTranslated(sourceInstruction: L2Instruction)
	{
		val copy = sourceInstruction.sourceCopyWithOperands {
			operandMapper.map(it)
		}
		with(copy) {
			if (populateFromSourceInstructionIfPossible()) return
		}
		basicTransformInstruction(copy)
			.cloneFor(this)
			.run { emitTransformedInstruction() }
	}

	/**
	 * Answer a copy of an instruction of the callee's graph, with its semantic
	 * values and edge manifests translated into the [inlinedFrame], and its
	 * operands then transformed for the current position, as regenerating it
	 * would, but without emitting it.  An instruction that is replaced by
	 * another takes the replacement's operands from this copy.
	 *
	 * @param sourceInstruction
	 *   The [L2Instruction] of the callee's graph.
	 * @return
	 *   The translated copy.
	 */
	internal fun <I : L2Instruction> translated(sourceInstruction: I): I =
		basicTransformInstruction(
			sourceInstruction
				.sourceCopyWithOperands { operandMapper.map(it) }
				.cast())

	/**
	 * Translate a read of the callee's graph into the [inlinedFrame], then
	 * into a read of an equivalent value that is live here, as regenerating
	 * an instruction would.
	 *
	 * @param read
	 *   A read in the callee's graph.
	 * @return
	 *   The corresponding read at the current position.
	 */
	internal fun translateRead(read: L2ReadBoxedOperand): L2ReadBoxedOperand =
		transformOperand(operandMapper.map(read))

	/**
	 * Make the translated semantic values of the callee's [write] synonyms of
	 * the caller's [read], keeping the stronger of their restrictions.  The
	 * callee's restriction holds as well, since its code relies on it and the
	 * call site satisfies it.
	 *
	 * @param read
	 *   The caller's value.
	 * @param write
	 *   The callee's write that the value takes the place of.
	 */
	internal fun bind(read: L2ReadBoxedOperand, write: L2WriteBoxedOperand)
	{
		val targets = write.semanticValues().map(::mapValue)
		move(read.semanticValue(), targets)
		currentManifest.updateRestriction(targets.first()) {
			intersection(write.restriction())
		}
	}

	/**
	 * Embed the [calleeGraph] at the current position.  The block that enters
	 * the embedded code says so in its [debugNote][L2BasicBlock.debugNote],
	 * so a visualized graph shows where each callee was embedded.  The call
	 * site then generates the content of the [freezeBlock] and the
	 * [returnBlock], each if it is reachable.
	 */
	internal fun inline()
	{
		callSiteLoopDepth = currentBlock().enclosingLoopHeads.size
		val entry = createBasicBlock("inlined ${inlinedFrame.codeName}")
		entry.debugNote.appendLine("INLINING: ${inlinedFrame.codeName}")
		jumpTo(entry)
		processSourceGraph(calleeGraph, emptyMap(), entry)
	}

	companion object
	{
		/**
		 * The most basic blocks that an embedded callee's graph may have.
		 */
		private const val maxInlinedBlocks = 100

		/**
		 * The most callees that may be embedded one inside another in a
		 * chunk (see [L2JVMChunk.embeddingDepth]).
		 */
		private const val maxEmbeddingDepth = 20

		/**
		 * The number of instructions the chunk being generated is allowed to
		 * be expected to reach by embedding a callee (see
		 * [EmbeddableCallSite.embed]).  The chunk is still completed, calling
		 * whatever it has not embedded, so this bounds growth without
		 * affecting correctness.  It keeps the chunk's JVM method within the
		 * JVM's limit on the size of a method.
		 */
		internal const val maxInstructionsForEmbedding = 2000

		/**
		 * How many instructions each instruction of an embedded callee is
		 * expected to become in the chunk being generated, after it is
		 * specialized and split for the caller (see
		 * [EmbeddableCallSite.embed]).
		 */
		internal const val embeddedInstructionWeight = 5

		/**
		 * The [HiddenVariable]s that describe the running frame: its
		 * function, its continuation, and the machinery of calls and
		 * reification.  An instruction that touches one of them is tied to
		 * the callee's own invocation, so by default it is not
		 * [embeddable][L2Instruction.isEmbeddable].
		 */
		internal val frameHiddenVariablesMask =
			CURRENT_CONTINUATION.mask or
				CURRENT_FUNCTION.mask or
				STACK_REIFIER.mask

		/**
		 * Answer the graph to embed for a call of the given raw function
		 * from the given frame, or `null` if it should not be embedded.  The
		 * function must not be a primitive, must have a valid
		 * [L2JVMChunk] that kept its [L2JVMChunk.inlinableGraph], and must
		 * not already be running in an enclosing frame.  The callees its
		 * chunk embeds, one inside another, together with the frames that
		 * the call is already embedded in, must be at most
		 * [maxEmbeddingDepth] deep once it is embedded.  Every instruction
		 * reachable along [embedded&#32;edges][L2Instruction.embeddedEdges]
		 * must be [embeddable][L2Instruction.isEmbeddable], a backward edge
		 * may lead only to a loop head (an [L2_JUMP_BACK] of a frame that
		 * loops), and there may be at most [maxInlinedBlocks] blocks holding
		 * them.
		 *
		 * A function with no such chunk is never embedded.  It has run too
		 * rarely to have been optimized, compared to the caller, so
		 * embedding it would not pay.
		 *
		 * @param rawFunction
		 *   The [A_RawFunction] being called.
		 * @param callerFrame
		 *   The [Frame] making the call.
		 * @return
		 *   The chunk and the graph of it to embed, or `null`.  The graph is
		 *   answered alongside the chunk because the chunk holds it only
		 *   softly, so it could otherwise vanish before it is embedded.
		 */
		internal fun inlinableChunkFor(
			rawFunction: A_RawFunction,
			callerFrame: Frame
		): Pair<L2JVMChunk, L2ControlFlowGraph>?
		{
			if (rawFunction.codePrimitive() !== null) return null
			val chunk = rawFunction.startingChunk as? L2JVMChunk ?: return null
			if (!chunk.isValid) return null
			val graph = chunk.inlinableGraph ?: return null
			// The caller's frame is embedded one less than its depth, and the
			// callee one more than that, with its own embeddings inside it.
			if (callerFrame.depth() + chunk.embeddingDepth > maxEmbeddingDepth)
			{
				return null
			}
			var frame: Frame? = callerFrame
			while (frame !== null)
			{
				if (frame.code.equals(rawFunction)) return null
				frame = frame.outerFrame
			}
			val reached = mutableSetOf<L2BasicBlock>()
			val toVisit = mutableListOf(graph.basicBlockOrder[0])
			while (toVisit.isNotEmpty())
			{
				val block = toVisit.removeLast()
				if (!reached.add(block)) continue
				for (instruction in block.instructions())
				{
					if (!instruction.isEmbeddable) return null
					for (edge in instruction.embeddedEdges)
					{
						val target = edge.targetBlock()
						if (edge.isBackward && !target.isLoopHead) return null
						toVisit.add(target)
					}
				}
			}
			if (reached.size > maxInlinedBlocks) return null
			return chunk to graph
		}

		/**
		 * Answer whether a call of the given raw function could not be
		 * embedded only because the raw function has not yet been optimized
		 * enough: it has no primitive, but also no valid [L2JVMChunk] (see
		 * [inlinableChunkFor]).  Such a call may be embedded by a later
		 * optimization of its caller, once the callee has been optimized
		 * itself, so running it adds reoptimization pressure to the caller.
		 *
		 * A valid [L2JVMChunk] whose [L2JVMChunk.inlinableGraph] has been
		 * reclaimed does not await optimization, since reoptimizing the
		 * caller would not bring the graph back.
		 *
		 * @param rawFunction
		 *   The [A_RawFunction] being called.
		 * @return
		 *   Whether the call awaits the callee's optimization.
		 */
		internal fun awaitsOptimization(rawFunction: A_RawFunction): Boolean
		{
			if (rawFunction.codePrimitive() !== null) return false
			val chunk = rawFunction.startingChunk as? L2JVMChunk ?: return true
			return !chunk.isValid
		}
	}
}
