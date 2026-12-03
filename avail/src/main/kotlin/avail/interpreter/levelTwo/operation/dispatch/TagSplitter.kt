/*
 * TagSplitter.kt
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

import avail.descriptor.representation.A_Number.Companion.extractInt
import avail.descriptor.representation.A_Type.Companion.lowerBound
import avail.descriptor.representation.A_Type.Companion.typeIntersection
import avail.descriptor.representation.A_Type.Companion.upperBound
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.inclusive
import avail.descriptor.types.PrimitiveTypeDescriptor.Types
import avail.descriptor.types.TypeTag
import avail.descriptor.types.TypeTag.Companion.tagFromOrdinal
import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.interpreter.levelTwo.operand.L2ReadIntOperand
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType
import avail.optimizer.PostPhiData
import avail.optimizer.L2SplitCondition
import avail.optimizer.L2SplitCondition.Companion.typeRestrictionConditions

/**
 * Used for splitting control flow based on some value's [TypeTag] ordinal.
 *
 * Each outbound edge learns only the range of ordinals that leads along it
 * (see [AbstractMultiWaySplitter.populateEdgeManifests]), from which the
 * manifest narrows the value whose tag it is.  A span of ordinals already
 * covers a tag and its descendants, so the range says all that the tag would.
 *
 * @constructor
 *   Create a [TagSplitter] with the given split points.
 * @param splitPoints
 *   The ascending tag ordinals at which the dispatch tests "≥".
 */
class TagSplitter(
	splitPoints: List<Int>
) : AbstractMultiWaySplitter(splitPoints)
{
	override fun toString(): String = "tag splits: $splitPoints"

	/**
	 * A tag ordinal stands for a range of descendant tags, so rather than
	 * wishing to know the ordinal exactly, we use the [L2SplitCondition]s
	 * related to preserving which integer values or ranges can or cannot be
	 * taken (see [intRangeConditions]).  We also add conditions that check if
	 * the supremum of the tags or collections of tags apply to the value whose
	 * tag is being branched on.  This allows splitting on the tag to happen
	 * prior to the tag extraction itself, in the event that there are more
	 * specific types upstream for the original value.
	 *
	 * As with the int values, we include splits for both the positive and
	 * negative cases of type membership, giving the opportunity to avoid some
	 * paths if some types can be eliminated.
	 */
	override fun interestingConditions(
		read: L2ReadIntOperand,
		edges: List<L2PcOperand>,
		postPhiData: PostPhiData
	): List<L2SplitCondition?> = buildList {
		addAll(intRangeConditions(read, edges, postPhiData))
		val sourceInstructionOfInt = read.definitionSkippingMoves()
		if (sourceInstructionOfInt is L2_EXTRACT_TAG_ORDINAL)
		{
			val originalSource = sourceInstructionOfInt.value
			val originalSourceRegister = originalSource.register()
			val intSemanticValue = read.semanticValue()
			edges.forEach { edge ->
				val restriction =
					edge.manifest().restrictionFor(intSemanticValue)
				restriction.constantOrNull?.let { tagOrdinal ->
					val tag = tagFromOrdinal(tagOrdinal.extractInt)
					val supremum = tag.supremum
					if (!supremum.equals(Types.TOP()))
					{
						// It would be profitable to know that this tag's
						// supremum is always satisfied somewhere upstream.
						addAll(
							typeRestrictionConditions(
								listOf(originalSourceRegister),
								restrictionForType(supremum)))
						// Allow splitting if there's an upstream point that can
						// guarantee that the supremum is *not* satisfied.
						addAll(
							typeRestrictionConditions(
								listOf(originalSourceRegister),
								restrictionForType(Types.ANY())
									.minusType(supremum)))
					}
				}
			}
		}
	}

	override fun cloneWithSplitPoints(
		newSplitPoints: List<Int>
	): TagSplitter = TagSplitter(newSplitPoints)

	override fun leftAndRightTargetNames(
		restriction: TypeRestriction,
		splitValue: Int
	): Pair<String, String>
	{
		var (leftName, rightName) =
			super.leftAndRightTargetNames(restriction, splitValue)

		// This is a tag dispatch, so be descriptive.
		val range = restriction
			.type
			.typeIntersection(inclusive(0, TypeTag.entries.size - 1))
		val low = range.lowerBound.extractInt
		val high = range.upperBound.extractInt
		leftName += " ${tagFromOrdinal(low).shorterName}"
		if (low < splitValue - 1)
		{
			leftName +=
				"..${tagFromOrdinal(splitValue - 1).shorterName}"
		}
		rightName += " ${tagFromOrdinal(splitValue).shorterName}"
		if (splitValue < high)
		{
			rightName += "..${tagFromOrdinal(high).shorterName}"
		}
		return leftName to rightName
	}
}
