/*
 * AbstractMultiWaySplitter.kt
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

package avail.interpreter.levelTwo.operation.dispatch

import avail.descriptor.objects.ObjectLayoutVariant
import avail.descriptor.representation.A_Number.Companion.extractInt
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.inclusive
import avail.descriptor.types.TypeTag
import avail.interpreter.levelTwo.L2Instruction
import avail.interpreter.levelTwo.operand.L2ArbitraryConstantOperand
import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.interpreter.levelTwo.operand.L2PcVectorOperand
import avail.interpreter.levelTwo.operand.L2ReadIntOperand
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForConstant
import avail.interpreter.levelTwo.operation.L2_JUMP
import avail.interpreter.levelTwo.operation.NumericComparator.Equal
import avail.interpreter.levelTwo.operation.NumericComparator.GreaterOrEqual
import avail.interpreter.levelTwo.operation.numbers.L2_JUMP_IF_COMPARE_INT
import avail.optimizer.PostPhiData
import avail.optimizer.L2Generator.Companion.edgeTo
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.L2SplitCondition
import avail.optimizer.L2SplitCondition.Companion.knownExactlyConditions
import avail.optimizer.L2SplitCondition.Companion.typeRestrictionConditions
import avail.optimizer.manifest.L2ValueManifest
import avail.optimizer.values.L2SemanticPrimitiveInvocation
import avail.optimizer.values.L2SemanticValue

/**
 * An abstraction for factoring out the maintenance of multi-way dispatch logic
 * without polluting code with logic for special uses (dispatching by [TypeTag]
 * or [ObjectLayoutVariant]).
 */
abstract class AbstractMultiWaySplitter
constructor(
	val splitPoints: List<Int>)
{
	/**
	 * Determine conditions that would be nice to know statically, and that it
	 * might be profitable to avoid losing due to a control flow merge.  By
	 * default, that is knowing the input int exactly, which decides the
	 * dispatch statically.  The wish is traced back through the int's
	 * ancestors, becoming a wish to know an object's variant where the int is
	 * that object's variant id (see [knownExactlyConditions]).
	 *
	 * @param read
	 *   The [L2ReadIntOperand] on which this splitter dispatches.
	 * @param edges
	 *   The outbound [L2PcOperand]s, separated by the [splitPoints].
	 * @param postPhiData
	 *   The [PostPhiData] of the block holding the dispatch.
	 * @return
	 *   The conditions, any of which may be `null`.
	 */
	open fun interestingConditions(
		read: L2ReadIntOperand,
		edges: List<L2PcOperand>,
		postPhiData: PostPhiData
	): List<L2SplitCondition?> =
		knownExactlyConditions(listOf(read.register())).toList()

	/**
	 * Determine conditions that the input int register has some proper subset
	 * of the range of int ranges or values required along these edges.  This
	 * would allow at least one impossible case to be omitted, along with the
	 * corresponding check in a generated decision tree.  We encode this as a
	 * set of conditions where the exact value (or range) is known to hold,
	 * plus a set of conditions where an exact value or range is known *not* to
	 * hold.
	 *
	 * This suits a dispatch whose cases cover ranges of ints, where knowing
	 * only which cases are excluded already pays.
	 *
	 * @param read
	 *   The [L2ReadIntOperand] on which this splitter dispatches.
	 * @param edges
	 *   The outbound [L2PcOperand]s, separated by the [splitPoints].
	 * @param postPhiData
	 *   The [PostPhiData] of the block holding the dispatch.
	 * @return
	 *   The conditions, any of which may be `null`.
	 */
	protected fun intRangeConditions(
		read: L2ReadIntOperand,
		edges: List<L2PcOperand>,
		postPhiData: PostPhiData
	): List<L2SplitCondition?> = postPhiData.run {
		val register = read.register()
		val semanticValue = read.semanticValue()
		val allConstantInts =
			edges.mapNotNull {
				it.manifest().restrictionFor(semanticValue).constantOrNull
			}
		val warmConstantInts = edges
			.filterNot { it.targetBlock().isCold }
			.mapNotNull {
				it.manifest().restrictionFor(semanticValue).constantOrNull
			}
		val conditions = mutableListOf<L2SplitCondition?>()
		allConstantInts.forEach { constant ->
			val exclude = read.restriction.minusValue(constant)
			conditions.addAll(
				typeRestrictionConditions(
					setOf(register),
					exclude))
		}
		warmConstantInts.forEach { constant ->
			val include =
				restrictionForConstant(constant.extractInt)
			conditions.addAll(
				typeRestrictionConditions(
					setOf(register),
					include))
		}
		return conditions
	}

	/**
	 * Produce an [L2_MULTIWAY_JUMP] instruction, or an equivalent, using the
	 * given [readValue] to produce an unboxed int value, with edges suitable
	 * for this [AbstractMultiWaySplitter].  Remove unreachable edges, and
	 * strengthen the manifests on the remaining edges to take into account the
	 * consequences of having matched the int value or range along that edge.
	 *
	 * The receiver can be destroyed by this operation, and must not be an
	 * instruction that has been emitted.
	 *
	 * @param readValue
	 *   The [L2ReadIntOperand] supplying the integer on which to dispatch.
	 * @param edges
	 *   The [List] of [L2PcOperand]s separated by the [splitPoints].
	 * @param manifest
	 *   The [L2ValueManifest] currently in effect.
	 * @return
	 *   An [L2Instruction] that can be emitted, or perhaps further processed if
	 *   it's an [L2_MULTIWAY_JUMP].
	 */
	fun L2GeneratorInterface.reducedSplitterInstruction(
		readValue: L2ReadIntOperand,
		edges: List<L2PcOperand>,
		manifest: L2ValueManifest
	): L2Instruction
	{
		edges.forEach { edge -> edge.setManifestToCloneOf(manifest) }
		populateEdgeManifests(readValue, edges)
		val possibleEdges = edges.filterNot { edge ->
			edge.manifest().hasImpossibleRestriction
				|| edge.manifest().restrictionFor(readValue.semanticValue())
					.intersection(readValue.restriction)
					.isImpossible
		}.toSet()

		when
		{
			// Shouldn't happen, but play nice.
			possibleEdges.isEmpty() -> return impossibleCodeInstruction()
			possibleEdges.size == 1 -> return L2_JUMP(possibleEdges.single())
			edges.size == 2 -> return L2_JUMP_IF_COMPARE_INT(
				numericComparator = L2ArbitraryConstantOperand(GreaterOrEqual),
				int1 = readValue,
				int2 = unboxedIntConstant(splitPoints[0]),
				ifTrue = edges[1],
				ifFalse = edges[0])
			edges.size == 3
				&& splitPoints[0] == splitPoints[1] - 1
				&& edges[0].targetBlock() == edges[2].targetBlock() ->
			{
				// It's testing for one specific value.  Convert it to an
				// equality check, and somehow(?) do a union merge of the
				return L2_JUMP_IF_COMPARE_INT(
					numericComparator = L2ArbitraryConstantOperand(Equal),
					int1 = readValue,
					int2 = unboxedIntConstant(splitPoints[0]),
					ifTrue = edges[1],
					ifFalse = edgeTo(edges[0].targetBlock()))
			}
		}
		val (newEdges, newSplits) = reducedEdgesAndSplits(edges, possibleEdges)
		// Adding the jump gives each kept edge a fresh copy of the current
		// manifest, which the new splitter narrows, when generating by
		// semantic value, for the range the edge now covers (see
		// [L2_MULTIWAY_JUMP.instructionWasAdded]).
		val newSplitter = cloneWithSplitPoints(newSplits)
		return L2_MULTIWAY_JUMP(
			readValue,
			L2ArbitraryConstantOperand(newSplitter),
			L2PcVectorOperand(newEdges))
	}

	/**
	 * Answer the edges that remain when each impossible edge, and each edge
	 * leading where the previous remaining edge leads, is merged into a
	 * neighbor, along with the split points that separate the remaining
	 * edges.
	 *
	 * A merged edge's range widens the previous remaining edge's range, so
	 * every int still leads where it led before, unless it was impossible.  The
	 * values of an impossible edge's range cannot occur, so either neighbor may
	 * take them; an impossible edge before every remaining edge is taken by the
	 * first remaining edge, whose range starts at zero.
	 *
	 * @param edges
	 *   The [L2PcOperand]s separated by the [splitPoints].
	 * @param possibleEdges
	 *   The edges that can be taken.  There must be at least one.
	 * @return
	 *   The remaining edges, and the ascending split points between them.
	 */
	internal fun reducedEdgesAndSplits(
		edges: List<L2PcOperand>,
		possibleEdges: Set<L2PcOperand>
	): Pair<List<L2PcOperand>, List<Int>>
	{
		assert(edges.size == splitPoints.size + 1)
		val newEdges = mutableListOf<L2PcOperand>()
		// Each remaining edge's upper bound, with a placeholder for the last
		// edge, which has none.
		val upperBounds = mutableListOf<Int>()
		edges.forEachIndexed { i, edge ->
			val upper =
				if (i < splitPoints.size) splitPoints[i] else Int.MIN_VALUE
			val merges = edge !in possibleEdges
				|| (newEdges.isNotEmpty()
					&& edge.targetBlockSkippingBareJumps() ==
						newEdges.last().targetBlockSkippingBareJumps())
			when
			{
				!merges ->
				{
					newEdges.add(edge)
					upperBounds.add(upper)
				}
				newEdges.isNotEmpty() ->
					upperBounds[upperBounds.lastIndex] = upper
			}
		}
		upperBounds.removeLast()
		assert(upperBounds.size == newEdges.size - 1)
		return newEdges to upperBounds
	}

	/**
	 * Emit an [L2_MULTIWAY_JUMP] instruction, or an equivalent, using the given
	 * [readValue] to produce an unboxed int value, with edges suitable for this
	 * [AbstractMultiWaySplitter].  Remove unreachable edges, and strengthen the
	 * manifests on the remaining edges to take into account the consequences of
	 * having matched the int value or range along that edge.
	 *
	 * @receiver
	 *   The [L2GeneratorInterface] on which to write the instruction.
	 * @param readValue
	 *   The [L2ReadIntOperand] supplying the integer on which to dispatch.
	 * @param edges
	 *   The [List] of [L2PcOperand]s separated by the [splitPoints].
	 */
	fun L2GeneratorInterface.emitSplitterInstruction(
		readValue: L2ReadIntOperand,
		edges: List<L2PcOperand>)
	{
		+reducedSplitterInstruction(readValue, edges, currentManifest)
	}

	/**
	 * Create a new instance like the receiver, but with the given split points,
	 * which separate a possibly reduced list of edges.
	 *
	 * @param newSplitPoints
	 *   The ascending [Int]s at which to test "≥".
	 * @return
	 *   The new [AbstractMultiWaySplitter].
	 */
	abstract fun cloneWithSplitPoints(
		newSplitPoints: List<Int>
	): AbstractMultiWaySplitter

	/**
	 * Restrict the dispatched int along each of the given edges to the range
	 * of ints that leads along it, as delineated by the [splitPoints].  The
	 * edges at this point have all gotten manifests that are a clone of the
	 * generator's current manifest, so an edge learns which of the ints that
	 * could reach the dispatch lead along it, and nothing more.  The manifest
	 * propagates that to the value the int was computed from, such as the
	 * object whose variant id it is, or the value whose tag ordinal it is.
	 *
	 * Nothing else is carried from one generation of the dispatch to the next.
	 * An edge's range may have widened when its neighbors merged into it (see
	 * [reducedEdgesAndSplits]), and the values that can reach the dispatch may
	 * differ by then, so only the range is still true.
	 *
	 * @param readInt
	 *   The [L2ReadIntOperand] on which the dispatch is made.
	 * @param edges
	 *   The [L2PcOperand]s separated by the [splitPoints].
	 */
	fun populateEdgeManifests(
		readInt: L2ReadIntOperand,
		edges: List<L2PcOperand>)
	{
		assert(edges.size == splitPoints.size + 1)
		val intValue = readInt.semanticValue()
		edges.forEachIndexed { i, edge ->
			val low = if (i > 0) splitPoints[i - 1] else Int.MIN_VALUE
			val high =
				if (i < splitPoints.size) splitPoints[i] - 1
				else Int.MAX_VALUE
			edge.manifest().updateRestriction(intValue) {
				intersectionWithType(inclusive(low, high))
			}
		}
	}

	fun originalValueSource(
		readInt: L2ReadIntOperand
	): L2SemanticValue?
	{
		val tagValue = readInt.semanticValue()
		if (!tagValue.isExtractTag) return null
		return (tagValue as L2SemanticPrimitiveInvocation)
			.argumentSemanticValues[0]
	}

	/** Provide meaningful names for the target blocks of a branch. */
	open fun leftAndRightTargetNames(
		restriction: TypeRestriction,
		splitValue: Int
	): Pair<String, String> = "< $splitValue" to "≥ $splitValue"
}
