/*
 * MultiWaySplitterTest.kt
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

package avail.test.optimizer

import avail.AvailRuntime.HookType.BASE_FRAME
import avail.descriptor.atoms.AtomDescriptor.Companion.createAtom
import avail.descriptor.atoms.AtomDescriptor.SpecialAtom.OBJECT_FIELD_RESTRICTION_KEY
import avail.descriptor.objects.ObjectLayoutVariant
import avail.descriptor.objects.ObjectLayoutVariant.Companion.variantForFields
import avail.descriptor.representation.A_Atom.Companion.setAtomProperty
import avail.descriptor.representation.A_Number.Companion.extractInt
import avail.descriptor.representation.NilDescriptor.Companion.nil
import avail.descriptor.sets.SetDescriptor.Companion.set
import avail.descriptor.tuples.StringDescriptor.Companion.stringFrom
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.inclusive
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.wholeNumbers
import avail.descriptor.types.PrimitiveTypeDescriptor.Types
import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.interpreter.levelTwo.operand.L2ReadIntOperand
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType
import avail.interpreter.levelTwo.operation.dispatch.AbstractMultiWaySplitter
import avail.interpreter.levelTwo.operation.dispatch.ShiftedHashSplitter
import avail.interpreter.levelTwo.operation.dispatch.VariantSplitter
import avail.interpreter.primitive.general.P_ExtractObjectVariantId
import avail.optimizer.L2BasicBlock
import avail.optimizer.L2Optimizer.GenerationMode.BySemanticValue
import avail.optimizer.manifest.L2ValueManifest
import avail.optimizer.values.Frame
import avail.optimizer.values.L2SemanticPrimitiveInvocation
import avail.optimizer.values.L2SemanticSlot
import avail.optimizer.values.L2SemanticValue
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

/**
 * Tests of how an [AbstractMultiWaySplitter] reduces a dispatch whose edges
 * cannot all be taken, or lead to the same place, and what it tells each
 * remaining edge.  Each edge must still receive exactly the ints that it
 * received before, and know only the range of ints leading along it.
 */
class MultiWaySplitterTest
{
	/** The [Frame] that the test's semantic values belong to. */
	private val frame = Frame(
		null,
		BASE_FRAME.functionSupplier().code(),
		-1,
		"top")

	/** An object, `x`, whose variant is dispatched on. */
	private val x: L2SemanticValue = L2SemanticSlot(frame, 1, 1, "x")

	/** The layout variant id of `x`. */
	private val variantOfX = L2SemanticPrimitiveInvocation(
		P_ExtractObjectVariantId, listOf(x))

	/** A masked, shifted hash, `h`, which is dispatched on. */
	private val h: L2SemanticValue = L2SemanticSlot(frame, 2, 2, "h")

	/** The block reached by every int with no case of its own. */
	private val slowLookup = L2BasicBlock("slow lookup")

	/**
	 * Answer an edge to the given block, with no manifest yet.
	 *
	 * @param block
	 *   The [L2BasicBlock] that the edge leads to.
	 * @return
	 *   The new [L2PcOperand].
	 */
	private fun edgeTo(block: L2BasicBlock) = L2PcOperand(block, false)

	/**
	 * Answer a manifest that knows `x` and its variant id, in distinct
	 * classes, with nothing known about either, and that knows `h` is a
	 * two-bit hash.
	 *
	 * @return
	 *   The new [L2ValueManifest].
	 */
	private fun baseManifest(): L2ValueManifest =
		L2ValueManifest(BySemanticValue).apply {
			agglomerateSynonym(listOf(x), restrictionForType(Types.ANY()))
			agglomerateSynonym(
				listOf(variantOfX), restrictionForType(wholeNumbers))
			agglomerateSynonym(listOf(h), restrictionForType(inclusive(0, 3)))
		}

	/**
	 * Answer a fresh [ObjectLayoutVariant], for objects having just one field,
	 * named by a new atom that may hold anything.
	 *
	 * @return
	 *   The variant.
	 */
	private fun freshVariant(): ObjectLayoutVariant
	{
		val field = createAtom(stringFrom("field"), nil).apply {
			setAtomProperty(OBJECT_FIELD_RESTRICTION_KEY.atom, Types.ANY())
		}.makeShared()
		return variantForFields(set(field))
	}

	/**
	 * When the case for one variant becomes impossible, the slow lookup's
	 * ranges on either side of it join, and the next variant's case keeps
	 * just its own id.  Ids 147 through 149 must still reach the slow lookup,
	 * not the case for 150, which once received them because the merged
	 * ranges were not widened.
	 */
	@Test
	fun impossibleCaseWidensTheSlowLookupBeforeIt()
	{
		val splitter = VariantSplitter(listOf(147, 148, 150, 151))
		val below147 = edgeTo(slowLookup)
		val case147 = edgeTo(L2BasicBlock("variant 147"))
		val from148To149 = edgeTo(slowLookup)
		val case150 = edgeTo(L2BasicBlock("variant 150"))
		val from151 = edgeTo(slowLookup)
		val edges = listOf(below147, case147, from148To149, case150, from151)
		assertEquals(splitter.splitPoints.size + 1, edges.size)
		assertSame(
			below147.targetBlockSkippingBareJumps(),
			from148To149.targetBlockSkippingBareJumps())

		val (newEdges, newSplits) = splitter.reducedEdgesAndSplits(
			edges, (edges - case147).toSet())

		assertEquals(listOf(below147, case150, from151), newEdges)
		assertEquals(listOf(150, 151), newSplits)
	}

	/**
	 * An impossible first edge has no earlier edge to widen, so its ids fall
	 * to the first remaining edge, whose range starts at zero.
	 */
	@Test
	fun impossibleFirstEdgeFallsToTheNextEdge()
	{
		val splitter = VariantSplitter(listOf(147, 148))
		val below147 = edgeTo(slowLookup)
		val case147 = edgeTo(L2BasicBlock("variant 147"))
		val from148 = edgeTo(L2BasicBlock("other lookup"))
		val edges = listOf(below147, case147, from148)
		assertNotSame(
			case147.targetBlockSkippingBareJumps(),
			from148.targetBlockSkippingBareJumps())

		val (newEdges, newSplits) = splitter.reducedEdgesAndSplits(
			edges, (edges - below147).toSet())

		assertEquals(listOf(case147, from148), newEdges)
		assertEquals(listOf(148), newSplits)
	}

	/**
	 * Each edge of a variant dispatch learns only the range of variant ids
	 * leading along it.  The edge for a single id thereby knows the variant
	 * exactly, and the manifest narrows the object to that variant.  An edge
	 * for a range of ids says nothing about the object.
	 */
	@Test
	fun variantEdgesLearnOnlyTheirRangeOfIds()
	{
		val variant = freshVariant()
		val id = variant.variantId
		val splitter = VariantSplitter(listOf(id, id + 1))
		val manifest = baseManifest()
		val below = edgeTo(slowLookup)
		val case = edgeTo(L2BasicBlock("variant $id"))
		val above = edgeTo(slowLookup)
		val edges = listOf(below, case, above)
		edges.forEach { it.setManifestToCloneOf(manifest) }
		assertNull(manifest.restrictionFor(x).positiveGroup.objectVariants)

		splitter.populateEdgeManifests(L2ReadIntOperand(variantOfX), edges)

		assertEquals(
			inclusive(0, id - 1),
			below.manifest().restrictionFor(variantOfX).type)
		assertNull(
			below.manifest().restrictionFor(x).positiveGroup.objectVariants)
		assertEquals(
			id,
			case.manifest().restrictionFor(variantOfX)
				.constantOrNull!!.extractInt)
		assertEquals(
			setOf(variant),
			case.manifest().restrictionFor(x).positiveGroup.objectVariants)
		assertNull(
			above.manifest().restrictionFor(x).positiveGroup.objectVariants)
	}

	/**
	 * Adjacent hashes that both lead to the fallback share one edge, which
	 * must know it may carry either hash.  It once kept only the first hash
	 * of the two, claiming the other could not arrive along it.
	 */
	@Test
	fun mergedHashEdgeCoversEveryHashItReceives()
	{
		val splitter = ShiftedHashSplitter(0, 3, listOf(1, 2, 3))
		val noMatch = L2BasicBlock("no match")
		val hash0 = edgeTo(L2BasicBlock("hash 0"))
		val hash1 = edgeTo(noMatch)
		val hash2 = edgeTo(noMatch)
		val hash3 = edgeTo(L2BasicBlock("hash 3"))
		val edges = listOf(hash0, hash1, hash2, hash3)
		assertSame(
			hash1.targetBlockSkippingBareJumps(),
			hash2.targetBlockSkippingBareJumps())

		val (newEdges, newSplits) =
			splitter.reducedEdgesAndSplits(edges, edges.toSet())
		assertEquals(listOf(hash0, hash1, hash3), newEdges)
		assertEquals(listOf(1, 3), newSplits)

		val manifest = baseManifest()
		newEdges.forEach { it.setManifestToCloneOf(manifest) }
		splitter.cloneWithSplitPoints(newSplits)
			.populateEdgeManifests(L2ReadIntOperand(h), newEdges)

		assertEquals(
			0,
			hash0.manifest().restrictionFor(h).constantOrNull!!.extractInt)
		assertEquals(
			inclusive(1, 2), hash1.manifest().restrictionFor(h).type)
		assertEquals(
			3,
			hash3.manifest().restrictionFor(h).constantOrNull!!.extractInt)
	}
}
