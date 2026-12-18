/*
 * OptimizationPhase.kt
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

import avail.interpreter.levelTwo.Chunk
import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.interpreter.levelTwo.operation.L2_ENTER_L2_CHUNK
import avail.interpreter.levelTwo.operation.L2_JUMP
import avail.interpreter.levelTwo.operation.L2_MAKE_IMMUTABLE
import avail.interpreter.levelTwo.operation.L2_SAVE_ALL_AND_PC_TO_INT
import avail.interpreter.levelTwo.operation.L2_VIRTUAL_CREATE_LABEL
import avail.interpreter.levelTwo.operation.numbers.L2_RECYCLE_IF_MUTABLE
import avail.optimizer.DataCouplingMode.FOLLOW_REGISTERS
import avail.optimizer.DataCouplingMode.FOLLOW_SEMANTIC_VALUES_AND_REGISTERS
import avail.optimizer.L2ControlFlowGraph.StateFlag
import avail.optimizer.L2ControlFlowGraph.StateFlag.HAS_ELIMINATED_PHIS
import avail.optimizer.L2ControlFlowGraph.StateFlag.IS_SSA
import avail.optimizer.L2Optimizer.GenerationMode.BySemanticValue
import avail.optimizer.annotations.Clears
import avail.optimizer.annotations.Requires
import avail.optimizer.annotations.RequiresNot
import avail.optimizer.annotations.Sets
import avail.optimizer.jvm.JVMTranslator
import avail.performance.Statistic
import avail.performance.StatisticReport.L2_OPTIMIZATION_TIME
import java.lang.reflect.Field
import java.util.Collections.addAll
import kotlin.reflect.KClass

/**
 * The collection of phases of L2 optimization, in sequence.
 *
 * @property action
 *   The optimization action to perform for this pass.
 *
 * @constructor
 * Create the enumeration value.
 *
 * @param action
 *   The action to perform for this pass.
 */
internal enum class OptimizationPhase constructor(
	internal val action: L2Optimizer.() -> Unit)
{
	/**
	 * Regenerate the naive translation of the L1 code, so that each lookup
	 * and call sees what is known where it occurs, and expands accordingly
	 * (see [L2Optimizer.regenerate]).  The expanded code has the branches
	 * whose conditions the first code splitting can then preserve.
	 */
	@Requires(IS_SSA::class)
	REGENERATE_FOR_LOOKUPS(L2Optimizer::regenerate),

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
	 */
	@Requires(IS_SSA::class)
	DO_CODE_SPLITTING_1(L2Optimizer::doCodeSplitting),

	/**
	 * Code splitting regenerates the graph, postponing side-effect-free
	 * instructions toward the paths that use their values, which can leave
	 * idempotent redundancies as dead code.  Remove them before splitting
	 * again.
	 */
	REMOVE_DEAD_CODE_AFTER_SPLITTING_1(
		{ removeDeadCode(FOLLOW_SEMANTIC_VALUES_AND_REGISTERS) }),

	/**
	 * Embed the callees that the first splitting made known, along the paths
	 * that dispatch to them, in place of the calls that invoke them (see
	 * [L2Optimizer.embedCallees]).
	 */
	@Requires(IS_SSA::class)
	EMBED_CALLEES_1(L2Optimizer::embedCallees),

	/**
	 * The first splitting, and the callees embedded since, may have exposed
	 * new opportunities for useful splitting.  For example, variable elision
	 * can allow i32 values to stay in int registers longer without needing to
	 * be boxed as often, and an embedded callee's code can be specialized for
	 * what its caller knows, such as which closure the caller passed it.
	 */
	@Requires(IS_SSA::class)
	DO_CODE_SPLITTING_2(L2Optimizer::doCodeSplitting),

	/**
	 * Remove what the second splitting left dead, as after the first.
	 */
	REMOVE_DEAD_CODE_AFTER_SPLITTING_2(
		{ removeDeadCode(FOLLOW_SEMANTIC_VALUES_AND_REGISTERS) }),

	/**
	 * Embed the callees made known since the first embedding, including the
	 * callees of callees embedded then, whose calls are now in this graph.
	 */
	@Requires(IS_SSA::class)
	EMBED_CALLEES_2(L2Optimizer::embedCallees),

	/**
	 * Embedding regenerates the graph, which can leave the caller's code that
	 * only fed the replaced calls dead.  Remove it before keeping the graph.
	 */
	REMOVE_DEAD_CODE_AFTER_EMBEDDING(
		{ removeDeadCode(FOLLOW_SEMANTIC_VALUES_AND_REGISTERS) }),

	/**
	 * Keep the graph as it stands here, in SSA form and keyed by semantic
	 * value, as the [L2Optimizer.inlinableGraph] that a caller's chunk can
	 * later embed at a call site.  Any [L2_VIRTUAL_CREATE_LABEL] is still
	 * unexpanded.  This phase does nothing else, so the capture point can move
	 * by moving this phase.
	 */
	@Requires(IS_SSA::class)
	CAPTURE_INLINABLE_GRAPH(L2Optimizer::captureInlinableGraph),

	/**
	 * If there are any [L2_VIRTUAL_CREATE_LABEL] instructions still extant,
	 * replace them with the rather complex code that will reify the caller if
	 * necessary, and create the label.  By now each placeholder has
	 * been postponed toward its uses by the initial translation and by any
	 * code splitting, both of which regenerate in [BySemanticValue] mode.
	 */
	REPLACE_PLACEHOLDER_INSTRUCTIONS(
		L2Optimizer::replacePlaceholderInstructions),

	/**
	 * Placeholder instructions may have been replaced with new subgraphs of
	 * generated code.  Some of that might be dead, so clean it up.
	 */
	REMOVE_DEAD_CODE_AFTER_REPLACEMENTS(
		{ removeDeadCode(FOLLOW_SEMANTIC_VALUES_AND_REGISTERS) }),

	/**
	 * A placeholder's replacement may have split a cold block, continuing its
	 * code in new blocks that are not yet known to be cold, so compute the
	 * graph's coldness again.  Later phases, and the translation of the final
	 * graph, rely on it.
	 */
	COMPUTE_COLDNESS_AFTER_REPLACEMENTS(L2Optimizer::computeColdness),

	/**
	 * Insert phi moves along preceding edges.  This requires the CFG to be in
	 * edge-split form, although strict SSA isn't required.
	 */
	@Requires(IS_SSA::class)
	@Clears(IS_SSA::class)
	@Sets(HAS_ELIMINATED_PHIS::class)
	INSERT_PHI_MOVES(L2Optimizer::insertPhiMoves),

	/**
	 * Remove constant moves made unnecessary by the introduction of new
	 * constant moves after phis (the ones that are constant-valued).
	 */
	REMOVE_DEAD_CODE_AFTER_PHI_MOVES(
		{ removeDeadCode(FOLLOW_REGISTERS, false) }),

	/**
	 * Replace every use of a constant register with a fresh register with no
	 * defining write.  The code generator will notice these are constants, and
	 * will fetch the constant itself at each place it is read.
	 */
	@RequiresNot(IS_SSA::class)
	REPLACE_CONSTANT_REGISTERS(L2Optimizer::replaceConstantRegisters),

	/**
	 * Remove constant moves made unnecessary by the introduction of new
	 * constant reads.
	 */
	REMOVE_DEAD_CODE_AFTER_REPLACE_CONSTANT_REGISTERS(
		{ removeDeadCode(FOLLOW_REGISTERS, false) }),

	/**
	 * Compute the register-coloring interference graph while we're just out of
	 * SSA form – phis have been replaced by moves on incoming edges.
	 */
	COMPUTE_INTERFERENCE_GRAPH(L2Optimizer::computeInterferenceGraph),

	/**
	 * Color all registers, using the previously computed interference graph.
	 * This creates a dense finalIndex numbering for the registers in such a way
	 * that no two registers that have to maintain distinct values at the same
	 * time will have the same number.
	 */
	COALESCE_REGISTERS_IN_NONINTERFERING_MOVES(
		L2Optimizer::coalesceNoninterferingMoves),

	/** Compute and assign final register colors. */
	ASSIGN_REGISTER_COLORS(L2Optimizer::computeColors),

	/**
	 * Create a replacement register for each used color (of each kind).
	 * Transform each reference to an old register into a reference to the
	 * replacement, updating structures as needed.
	 *
	 * Also remove any moves between the same register.
	 */
	REPLACE_REGISTERS_BY_COLOR(L2Optimizer::replaceRegistersByColor),

	/**
	 * Every [L2PcOperand] that leads to an [L2_JUMP] should now be redirected
	 * to the target of the jump (transitively, if the jump leads to another
	 * jump).  We specifically do this after inserting phi moves to ensure
	 * we don't jump past irremovable phi moves.
	 *
	 * Each round of adjustment can leave blocks unreachable, and can leave a
	 * branch whose targets have become the same block, which collapses to a
	 * jump, killing the code that computed its condition.  Removing that code
	 * can leave its block as nothing but a jump, so alternate the adjustment
	 * with dead code removal until the adjustment changes nothing.
	 */
	ADJUST_EDGES_AND_REMOVE_DEAD_CODE(
		{
			while (adjustEdgesLeadingToJumps())
			{
				removeDeadCode(FOLLOW_REGISTERS, false)
			}
		}),

	/**
	 * Recompute liveness information about all registers on each edge.  This
	 * information is only needed by the [JVMTranslator], to determine which
	 * registers need to be saved and restored around pairs of
	 * [L2_SAVE_ALL_AND_PC_TO_INT] and [L2_ENTER_L2_CHUNK] instructions.  Make
	 * sure this phase happens after any phases that might regenerate the
	 * [L2ControlFlowGraph], since this information is not preserved across such
	 * a regeneration.
	 *
	 * Every read counts here, even one by a dead instruction, since the
	 * [JVMTranslator] emits every instruction, and the JVM verifier rejects a
	 * read of a local that isn't written along every path to it.
	 */
	COMPUTE_LIVENESS_AT_EDGES_2(
		{
			computeLivenessAtEachEdge(
				FOLLOW_REGISTERS, keepsEveryInstruction = true)
		}),

	/**
	 * Insert an [L2_MAKE_IMMUTABLE] instruction just prior to any use of a
	 * register that is not already provably immutable and may be used again
	 * later.  Also insert an [L2_RECYCLE_IF_MUTABLE] after a last use of a
	 * mutable boxed int, so its object can be reused.
	 */
	INSERT_MAKE_IMMUTABLES(L2Optimizer::insertMakeImmutable),

	/**
	 * Choose an order for the blocks.  This isn't important while we're
	 * interpreting [Chunk]s, but it will ultimately affect the quality of
	 * JVM translation.  Prefer to have the target block of an unconditional
	 * jump to follow the jump, since final code generation elides the jump.
	 */
	ORDER_BLOCKS(L2Optimizer::orderBlocks)

	;


	/** The [Statistic] for tracking this pass's cost. */
	val stat: Statistic = Statistic(L2_OPTIMIZATION_TIME, name)

	/** The [StateFlag]s to require to already be set as preconditions. */
	private val requiresFlags = mutableListOf<KClass<out StateFlag>>()

	/** The [StateFlag]s that should already be clear as preconditions. */
	private val requiresNotFlags = mutableListOf<KClass<out StateFlag>>()

	/** The [StateFlag]s to set after this phase. */
	private val setsFlags = mutableListOf<KClass<out StateFlag>>()

	/** The [StateFlag]s to clear after this phase. */
	private val clearsFlags = mutableListOf<KClass<out StateFlag>>()

	/**
	 * Perform this phase's action.  Also check precondition [StateFlag]s and
	 * set or clear them as indicated by this phase's annotations.
	 *
	 * @param optimizer
	 *   The optimizer for which to run this phase.
	 */
	fun run(optimizer: L2Optimizer)
	{
		optimizer.check(requiresFlags)
		optimizer.checkNot(requiresNotFlags)
		optimizer.action()
		optimizer.set(setsFlags)
		optimizer.clear(clearsFlags)
	}

	init
	{
		val enumMirror: Field =
			try
			{
				javaClass.getField(name)
			}
			catch (e: NoSuchFieldException)
			{
				throw RuntimeException(
					"Enum class didn't recognize its own instance",
					e)
			}
		enumMirror.getAnnotation(Requires::class.java)?.let {
			addAll(requiresFlags, *it.value)
		}
		enumMirror.getAnnotation(RequiresNot::class.java)?.let {
			addAll(requiresNotFlags, *it.value)
		}
		enumMirror.getAnnotation(Sets::class.java)?.let {
			addAll(setsFlags, *it.value)
		}
		enumMirror.getAnnotation(Clears::class.java)?.let {
			addAll(clearsFlags, *it.value)
		}
	}
}
