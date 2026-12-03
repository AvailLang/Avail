/*
 * VariantSplitter.kt
 * Copyright © 1993-2026, The Avail Foundation, LLC.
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
import avail.interpreter.primitive.general.P_ExtractObjectTypeVariantId
import avail.interpreter.primitive.general.P_ExtractObjectVariantId

/**
 * Used for splitting control flow based on the [ObjectLayoutVariant] of some
 * object or object type, dispatching on its variant id.
 *
 * Each outbound edge learns only the range of variant ids that leads along
 * it (see [AbstractMultiWaySplitter.populateEdgeManifests]).  An edge whose
 * ids narrow to a single one thereby knows the variant exactly, and the
 * manifest narrows the object or object type that the id was extracted from
 * (see [P_ExtractObjectVariantId.propagateManifestRestrictions] and
 * [P_ExtractObjectTypeVariantId.propagateManifestRestrictions]).
 *
 * @constructor
 *   Create a [VariantSplitter] with the given split points.
 * @param splitPoints
 *   The ascending variant ids at which the dispatch tests "≥".
 */
class VariantSplitter(
	splitPoints: List<Int>
) : AbstractMultiWaySplitter(splitPoints)
{
	override fun toString(): String = "variant splits: $splitPoints"

	override fun cloneWithSplitPoints(
		newSplitPoints: List<Int>
	): VariantSplitter = VariantSplitter(newSplitPoints)
}
