/*
 * GuaranteedRestrictionTest.kt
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

import avail.AvailThread
import avail.descriptor.numbers.DoubleDescriptor.Companion.fromDouble
import avail.descriptor.numbers.InfinityDescriptor.Companion.negativeInfinity
import avail.descriptor.numbers.InfinityDescriptor.Companion.positiveInfinity
import avail.descriptor.numbers.IntegerDescriptor.Companion.fromInt
import avail.descriptor.numbers.IntegerDescriptor.Companion.fromLong
import avail.descriptor.numbers.IntegerDescriptor.Companion.one
import avail.descriptor.representation.A_Number
import avail.descriptor.representation.A_Number.Companion.extractInt
import avail.descriptor.representation.A_Number.Companion.lessThan
import avail.descriptor.representation.A_Number.Companion.plusCanDestroy
import avail.descriptor.representation.A_Type
import avail.descriptor.representation.A_Type.Companion.instanceCount
import avail.descriptor.representation.A_Type.Companion.isSubtypeOf
import avail.descriptor.representation.A_Type.Companion.lowerBound
import avail.descriptor.representation.A_Type.Companion.objectTypeVariant
import avail.descriptor.representation.A_Type.Companion.typeUnion
import avail.descriptor.representation.A_Type.Companion.upperBound
import avail.descriptor.sets.SetDescriptor.Companion.set
import avail.descriptor.sets.SetDescriptor.Companion.setFromCollection
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tuple
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tupleFromList
import avail.descriptor.tuples.StringDescriptor.Companion.stringFrom
import avail.descriptor.tuples.TupleDescriptor.Companion.emptyTuple
import avail.descriptor.tuples.TupleDescriptor.Companion.tupleFromIntegerList
import avail.descriptor.types.AbstractEnumerationTypeDescriptor.Companion.enumerationWith
import avail.descriptor.types.BottomTypeDescriptor.Companion.bottom
import avail.descriptor.types.FunctionTypeDescriptor.Companion.functionType
import avail.descriptor.types.InstanceMetaDescriptor.Companion.instanceMeta
import avail.descriptor.types.InstanceTypeDescriptor.Companion.instanceType
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.i64
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.integerRangeType
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.integers
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.naturalNumbers
import avail.descriptor.types.PrimitiveTypeDescriptor.Types.ANY
import avail.descriptor.types.PrimitiveTypeDescriptor.Types.TOP
import avail.descriptor.types.TupleTypeDescriptor.Companion.tupleTypeForSizesTypesDefaultType
import avail.descriptor.types.TupleTypeDescriptor.Companion.tupleTypeForTypes
import avail.descriptor.types.TypeTag.BOTTOM_TYPE_TAG
import avail.interpreter.execution.Interpreter
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForConstant
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType
import avail.interpreter.primitive.Primitive
import avail.interpreter.primitive.doubles.P_DoubleToLongBits
import avail.interpreter.primitive.functions.P_ParamsType
import avail.interpreter.primitive.general.P_ExtractObjectTypeVariantId
import avail.interpreter.primitive.general.P_ExtractTagOrdinal
import avail.interpreter.primitive.integers.P_BitShiftLeft
import avail.interpreter.primitive.integers.P_BitShiftRight
import avail.interpreter.primitive.integers.P_BitShiftWithTruncation
import avail.interpreter.primitive.numbers.P_Addition
import avail.interpreter.primitive.numbers.P_Division
import avail.interpreter.primitive.numbers.P_Subtraction
import avail.interpreter.primitive.tuples.P_RepeatedElementTuple
import avail.interpreter.primitive.tuples.P_TupleReplaceAt
import avail.interpreter.primitive.types.P_Satisfactions
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInfo

/**
 * Tests of [Primitive.guaranteedRestriction], which narrows a foldable
 * primitive's guaranteed result to the enumeration of its results when every
 * argument type is a small enumeration, and of restrictions that a type alone
 * could not express.
 *
 * Folding runs the primitive, which needs the current [Interpreter], so each
 * test that expects narrowing runs its computation on an [AvailThread].
 */
class GuaranteedRestrictionTest
{
	/** The helper that supplies the runtime whose threads fold primitives. */
	private lateinit var helper: OptimizerTestHelper

	/**
	 * Create the runtime for a test.
	 *
	 * @param testInfo
	 *   The test about to run, which names the helper.
	 */
	@BeforeEach
	fun setUp(testInfo: TestInfo)
	{
		helper = OptimizerTestHelper(testInfo.displayName)
	}

	/** Destroy the runtime after a test. */
	@AfterEach
	fun tearDown()
	{
		helper.runtime.destroy()
	}

	/**
	 * Answer the result of running [body] on one of the runtime's
	 * [AvailThread]s, rethrowing whatever it throws.
	 *
	 * @param body
	 *   The computation to run.
	 * @return
	 *   The computation's result.
	 */
	private fun <T> onAvailThread(body: () -> T): T
	{
		val future = CompletableFuture<T>()
		helper.runtime.execute(0) {
			try
			{
				future.complete(body())
			}
			catch (e: Throwable)
			{
				future.completeExceptionally(e)
			}
		}
		return try
		{
			future.get()
		}
		catch (e: ExecutionException)
		{
			throw e.cause ?: e
		}
	}

	/**
	 * Answer the enumeration of the given [Int]s.
	 *
	 * @param values
	 *   The integers.
	 * @return
	 *   Their enumeration type.
	 */
	private fun intEnumeration(values: Iterable<Int>): A_Type =
		enumerationWith(setFromCollection(values.map(::fromInt)))

	/**
	 * Reinterpreting an enumeration of doubles as their bits is guaranteed to
	 * answer the enumeration of those bit patterns, not the whole [i64] range
	 * that the primitive alone promises.
	 */
	@Test
	fun foldableResultNarrowsToEnumeration()
	{
		val doubles = enumerationWith(set(fromDouble(1.0), fromDouble(-0.5)))
		val guaranteed = onAvailThread {
			P_DoubleToLongBits.guaranteedRestriction(null, listOf(doubles))
		}
		assertEquals(
			enumerationWith(
				set(
					fromLong(1.0.toRawBits()),
					fromLong((-0.5).toRawBits()))),
			guaranteed.type)
	}

	/**
	 * Without a current [Interpreter], nothing can be folded, so the
	 * guarantee is the primitive's own, unnarrowed.
	 */
	@Test
	fun noInterpreterMeansNoNarrowing()
	{
		assertNull(Interpreter.currentOrNull())
		val doubles = enumerationWith(set(fromDouble(1.0), fromDouble(-0.5)))
		val guaranteed =
			P_DoubleToLongBits.guaranteedRestriction(null, listOf(doubles))
		assertEquals(i64, guaranteed.type)
	}

	/**
	 * A combination on which a fallible primitive fails contributes nothing,
	 * since the guarantee describes only successful calls: dividing 6 by 0,
	 * 2, or 4 is guaranteed to answer 3 or 1, and not the 2 that the range of
	 * quotients would include.
	 */
	@Test
	fun failingCombinationsAreExcluded()
	{
		val guaranteed = onAvailThread {
			P_Division.guaranteedRestriction(
				null,
				listOf(
					intEnumeration(listOf(6)),
					intEnumeration(listOf(0, 2, 4))))
		}
		assertEquals(intEnumeration(listOf(1, 3)), guaranteed.type)
	}

	/**
	 * A metatype is not narrowed on, since metatypes are covariant: the
	 * metatype of `[i64]→⊤` also admits `[any]→⊤`, whose parameters `<any>`
	 * are not among the parameters of `[i64]→⊤`.
	 */
	@Test
	fun metatypesAreNotNarrowed()
	{
		val functionMeta = instanceMeta(functionType(tuple(i64), TOP()))
		val wider = functionType(tuple(ANY()), TOP())
		assertTrue(functionMeta.isEnumeration && functionMeta.isInstanceMeta)
		assertTrue(wider.isInstanceOf(functionMeta))
		val guaranteed = onAvailThread {
			P_ParamsType.guaranteedRestriction(null, listOf(functionMeta))
		}
		assertTrue(tupleTypeForTypes(ANY()).isInstanceOf(guaranteed.type))
	}

	/**
	 * Narrowing happens only up to the limit of 256 combinations: 16 × 16
	 * distinct sums narrow to the enumeration of all 256, while 16 × 17 sums
	 * are left to the primitive's own, wider answer.
	 */
	@Test
	fun narrowingStopsAtTheCombinationLimit()
	{
		val units = intEnumeration(0 .. 15)
		val sixteens = intEnumeration((0 .. 15).map { it * 16 })
		val moreSixteens = intEnumeration((0 .. 16).map { it * 16 })
		assertTrue(units.instanceCount.equals(fromInt(16)))
		assertTrue(sixteens.instanceCount.equals(fromInt(16)))
		assertTrue(moreSixteens.instanceCount.equals(fromInt(17)))
		val (atLimit, aboveLimit) = onAvailThread {
			P_Addition.binaryBound(units, sixteens) to
				P_Addition.binaryBound(units, moreSixteens)
		}
		assertEquals(intEnumeration(0 .. 255), atLimit)
		assertFalse(aboveLimit.isEnumeration)
	}

	/**
	 * A three-argument primitive narrows the same way: shifting 1 or 3 left
	 * by 0 or 4 bits and keeping the low 3 bits is guaranteed to answer 0, 1,
	 * or 3.
	 */
	@Test
	fun threeArgumentFoldNarrows()
	{
		val guaranteed = onAvailThread {
			P_BitShiftWithTruncation.guaranteedRestriction(
				null,
				listOf(
					intEnumeration(listOf(1, 3)),
					intEnumeration(listOf(0, 4)),
					intEnumeration(listOf(3))))
		}
		assertEquals(intEnumeration(listOf(0, 1, 3)), guaranteed.type)
	}

	/**
	 * The tag of a value whose type is a metatype may be ⊥'s tag, since ⊥ is
	 * an instance of every metatype, even though ⊥'s tag lies outside the
	 * range of the metatype's instance tag.  The guarantee adds just ⊥'s tag,
	 * not the tags between, which only a restriction can express.  A value
	 * that can't be a type can't be ⊥, so its tags exclude ⊥'s.
	 */
	@Test
	fun metatypeTagIncludesBottom()
	{
		val tupleType = tupleTypeForTypes(ANY())
		val metaTags = P_ExtractTagOrdinal.guaranteedRestriction(
			null, listOf(instanceMeta(tupleType)))
		val bottomTag = BOTTOM_TYPE_TAG.ordinalInteger
		val tupleTypeTag = fromInt(tupleType.typeTag.ordinal)
		assertTrue(tupleTypeTag.lessThan(bottomTag))
		assertTrue(metaTags.containsValue(tupleTypeTag))
		assertTrue(metaTags.containsValue(bottomTag))
		assertFalse(
			metaTags.containsValue(tupleTypeTag.plusCanDestroy(one, false)))
		val nonTypeTags = P_ExtractTagOrdinal.guaranteedRestriction(
			null, listOf(i64))
		assertFalse(nonTypeTags.containsValue(bottomTag))
	}

	/**
	 * The count of values satisfying their types (see [P_Satisfactions]) is
	 * the range of the sum of each value's contribution: one for a value
	 * contained in its type, zero for one that cannot intersect it, by its
	 * type or by an exclusion, and zero or one otherwise.  The union of the
	 * counts of paths that each fail a test never reaches the number of
	 * values, which is what lets a merge of failing paths know that not all
	 * of them satisfy their types.
	 */
	@Test
	fun satisfactionsCountWhatTheRestrictionsSay()
	{
		val types = restrictionForConstant(
			tupleFromList(listOf(i64, i64)).makeShared())
		val unknown = restrictionForType(integers)
		val inI64 = restrictionForType(i64)
		val notI64 = unknown.minusType(i64)
		val beyondI64 = restrictionForType(
			integerRangeType(
				i64.upperBound.plusCanDestroy(one, false),
				true,
				positiveInfinity,
				false))
		fun count(a: TypeRestriction, b: TypeRestriction) =
			P_Satisfactions.guaranteedRestrictionFromArguments(
				null, listOf(types, a, b))
		fun assertCount(least: Int, most: Int, count: TypeRestriction) =
			assertEquals(
				least to most,
				count.type.lowerBound.extractInt
					to count.type.upperBound.extractInt)
		assertCount(2, 2, count(inI64, inI64))
		assertCount(0, 2, count(unknown, unknown))
		assertCount(0, 1, count(notI64, unknown))
		assertCount(1, 1, count(inI64, beyondI64))
		assertCount(
			0, 1, count(notI64, unknown).union(count(inI64, beyondI64)))
	}

	/**
	 * Answer the type that [primitive] guarantees for its result, given the
	 * types of its two arguments.  This runs on the test's thread, which has
	 * no [Interpreter], so the answer is what the VM guarantees, unnarrowed by
	 * folding.
	 *
	 * @param primitive
	 *   The [Primitive] whose restriction to compute.
	 * @param a
	 *   The type of the first argument.
	 * @param b
	 *   The type of the second argument.
	 * @return
	 *   The guaranteed type of the result.
	 */
	private fun guaranteed(primitive: Primitive, a: A_Type, b: A_Type) =
		primitive.guaranteedRestriction(null, listOf(a, b)).type

	/** The type whose only instance is positive infinity. */
	private val onlyInfinity =
		integerRangeType(positiveInfinity, true, positiveInfinity, true)

	/** The type whose only instance is negative infinity. */
	private val onlyNegativeInfinity =
		integerRangeType(negativeInfinity, true, negativeInfinity, true)

	/** The type whose only instance is one. */
	private val onlyOne = integerRangeType(one, true, one, true)

	/**
	 * Adding or subtracting a finite value leaves an infinity unchanged, so
	 * the result of such an operation on an infinity is that infinity.  Each
	 * once answered ⊥, because the infinite bound, offset by one to make it
	 * exclusive, was excluded, as though it were finite.
	 */
	@Test
	fun infinityPlusOrMinusFiniteIsThatInfinity()
	{
		assertTrue(positiveInfinity.isInstanceOf(onlyInfinity))
		assertTrue(negativeInfinity.isInstanceOf(onlyNegativeInfinity))
		assertOnly(
			positiveInfinity, guaranteed(P_Addition, onlyInfinity, onlyOne))
		assertOnly(
			positiveInfinity, guaranteed(P_Subtraction, onlyInfinity, onlyOne))
		assertOnly(
			negativeInfinity,
			guaranteed(P_Addition, onlyNegativeInfinity, onlyOne))
		assertOnly(
			negativeInfinity,
			guaranteed(P_Subtraction, onlyNegativeInfinity, onlyOne))
		assertOnly(
			negativeInfinity, guaranteed(P_Subtraction, onlyOne, onlyInfinity))
	}

	/**
	 * Assert that [type]'s only instance is [value].  The type may be a range
	 * or an enumeration, which [assertEquals] would distinguish.
	 *
	 * @param value
	 *   The expected sole instance.
	 * @param type
	 *   The [A_Type] to check.
	 */
	private fun assertOnly(value: A_Number, type: A_Type)
	{
		assertTrue(value.isInstanceOf(type), "$value is not in $type")
		assertTrue(
			type.isSubtypeOf(integerRangeType(value, true, value, true)),
			"$type has instances other than $value")
	}

	/**
	 * An infinite bound that an argument's range excludes stays excluded from
	 * the result, while the finite bounds shift by the other argument.
	 */
	@Test
	fun excludedInfinitiesStayExcluded()
	{
		val upToFive = integerRangeType(
			negativeInfinity, false, fromInt(5), true)
		val fromFive = integerRangeType(
			fromInt(5), true, positiveInfinity, false)
		assertFalse(negativeInfinity.isInstanceOf(upToFive))
		assertFalse(positiveInfinity.isInstanceOf(fromFive))
		assertEquals(
			integerRangeType(negativeInfinity, false, fromInt(6), true),
			guaranteed(P_Addition, upToFive, onlyOne))
		assertEquals(
			integerRangeType(fromInt(4), true, positiveInfinity, false),
			guaranteed(P_Subtraction, fromFive, onlyOne))
	}

	/**
	 * Finite ranges add and subtract bound by bound, with every bound
	 * included.
	 */
	@Test
	fun finiteRangesCombineInclusively()
	{
		val oneToThree = integerRangeType(one, true, fromInt(3), true)
		val oneToTwo = integerRangeType(one, true, fromInt(2), true)
		assertEquals(
			integerRangeType(fromInt(2), true, fromInt(5), true),
			guaranteed(P_Addition, oneToThree, oneToTwo))
		assertEquals(
			integerRangeType(fromInt(-1), true, fromInt(2), true),
			guaranteed(P_Subtraction, oneToThree, oneToTwo))
	}

	/**
	 * Shifting left by amounts too large to compute exactly bounds the
	 * result by the unshifted bases, without computing any of the huge
	 * results: a left shift only increases the magnitude.  This holds for
	 * positive and negative bases alike.
	 */
	@Test
	fun hugeLeftShiftsAreBoundedWithoutComputing()
	{
		val hugeShifts = integerRangeType(
			fromInt(100_000), true, fromInt(100_001), true)
		assertEquals(
			integerRangeType(one, true, positiveInfinity, false),
			guaranteed(
				P_BitShiftLeft,
				integerRangeType(one, true, fromInt(5), true),
				hugeShifts))
		assertEquals(
			integerRangeType(negativeInfinity, false, fromInt(-2), true),
			guaranteed(
				P_BitShiftLeft,
				integerRangeType(fromInt(-5), true, fromInt(-2), true),
				hugeShifts))
	}

	/**
	 * Shifting right by huge negative amounts is a huge left shift, and is
	 * bounded the same way as one.
	 */
	@Test
	fun hugeNegativeRightShiftsAreBoundedWithoutComputing()
	{
		assertEquals(
			integerRangeType(one, true, positiveInfinity, false),
			guaranteed(
				P_BitShiftRight,
				integerRangeType(one, true, fromInt(5), true),
				integerRangeType(
					fromInt(-100_001), true, fromInt(-100_000), true)))
	}

	/**
	 * Even a single combination of constants is not computed exactly if its
	 * shift is too large, since the result could be too large to represent.
	 * The guarantee is estimated from the range of results instead.
	 */
	@Test
	fun hugeConstantShiftsAreNotComputedExactly()
	{
		val three = intEnumeration(listOf(3))
		assertEquals(
			integerRangeType(fromInt(3), true, positiveInfinity, false),
			guaranteed(P_BitShiftLeft, three, intEnumeration(listOf(100_000))))
		assertEquals(
			integerRangeType(fromInt(3), true, positiveInfinity, false),
			guaranteed(
				P_BitShiftRight, three, intEnumeration(listOf(-100_000))))
	}

	/**
	 * Creating a repeated-element tuple fails for a size beyond the `Int`
	 * range, so the guarantee, which describes only successful calls, counts
	 * only sizes within it.  A size that can only be beyond it guarantees
	 * nothing can be answered.
	 */
	@Test
	fun repeatedElementTupleSizesBeyondIntRangeFail()
	{
		val huge = fromLong(1L shl 40)
		val element = intEnumeration(listOf(5))
		assertEquals(
			bottom,
			guaranteed(P_RepeatedElementTuple, instanceType(huge), element))
		assertEquals(
			tupleTypeForSizesTypesDefaultType(
				integerRangeType(
					fromInt(0), true, fromInt(Int.MAX_VALUE), true),
				emptyTuple,
				element),
			guaranteed(
				P_RepeatedElementTuple,
				integerRangeType(fromInt(0), true, huge, true),
				element))
	}

	/**
	 * Answer the type that [P_TupleReplaceAt] guarantees for its result,
	 * given the types of the tuple, the subscript, and the new element.  This
	 * runs on the test's thread, which has no [Interpreter], so the answer is
	 * what the VM guarantees, unnarrowed by folding.
	 *
	 * @param tupleType
	 *   The type of the tuple whose element is replaced.
	 * @param subscriptType
	 *   The type of the subscript.
	 * @param elementType
	 *   The type of the new element.
	 * @return
	 *   The guaranteed type of the updated tuple.
	 */
	private fun replaced(
		tupleType: A_Type,
		subscriptType: A_Type,
		elementType: A_Type
	): A_Type =
		P_TupleReplaceAt.guaranteedRestriction(
			null, listOf(tupleType, subscriptType, elementType)).type

	/**
	 * Replacing the element at a single known subscript of a tuple whose
	 * element types are known replaces that element's type, and leaves the
	 * others as they were.  Updating `<1,2,3>` at `2` with `5` answers a tuple
	 * whose second element is `5`, never `2`; an optimizer told otherwise
	 * would prove that `<1,5,3>` is not the result.
	 */
	@Test
	fun tupleReplaceAtReplacesTheLeadingType()
	{
		val original = tupleTypeForTypes(
			intEnumeration(listOf(1)),
			intEnumeration(listOf(2)),
			intEnumeration(listOf(3)))
		val two = intEnumeration(listOf(2))
		val five = intEnumeration(listOf(5))
		assertEquals(
			tupleTypeForTypes(
				intEnumeration(listOf(1)),
				five,
				intEnumeration(listOf(3))),
			replaced(original, two, five))
		val constant = tupleFromIntegerList(listOf(1, 2, 3))
		val updated = tupleFromIntegerList(listOf(1, 5, 3))
		assertTrue(
			updated.isInstanceOf(replaced(instanceType(constant), two, five)))
	}

	/**
	 * Replacing an element whose subscript is beyond a tuple type's leading
	 * types still replaces that element's type, which would otherwise be
	 * given by the default type.  Updating a tuple of three natural numbers
	 * at `2` with a string answers a tuple whose second element is that
	 * string.  Where the subscript is one of several, each element it could
	 * name may hold either its old type or the new one.
	 */
	@Test
	fun tupleReplaceAtReplacesBeyondTheLeadingTypes()
	{
		val three = integerRangeType(fromInt(3), true, fromInt(3), true)
		val original = tupleTypeForSizesTypesDefaultType(
			three, emptyTuple, naturalNumbers)
		val foo = instanceType(stringFrom("foo"))
		assertEquals(
			tupleTypeForTypes(naturalNumbers, foo, naturalNumbers),
			replaced(original, intEnumeration(listOf(2)), foo))
		val either = naturalNumbers.typeUnion(foo)
		assertEquals(
			tupleTypeForTypes(either, either, naturalNumbers),
			replaced(
				original,
				integerRangeType(fromInt(1), true, fromInt(2), true),
				foo))
	}

	/**
	 * Knowing that a value is some `reader` type does not determine its
	 * object type variant.  The metatype `reader's type` has as instances
	 * not only `reader`, but every subtype of it, such as a reader type that
	 * adds an `element type` field, which has a variant of its own.  A
	 * guarantee naming only `reader`'s own variant would exclude the variant
	 * of that subtype, though it is a possible answer.
	 */
	@Test
	fun objectTypeVariantOfAMetatypeIncludesSubtypeVariants()
	{
		val reader = helper.objectType("reader", explicit = true) { }
		val integerReader = helper.objectType(
			"integer reader", explicit = false, supertype = reader
		) {
			"element type"(instanceMeta(integers))
		}
		assertTrue(integerReader.isSubtypeOf(reader))
		val readerVariant = reader.objectTypeVariant.variantId
		val integerReaderVariant = integerReader.objectTypeVariant.variantId
		assertNotEquals(readerVariant, integerReaderVariant)
		val guaranteed = P_ExtractObjectTypeVariantId
			.guaranteedRestriction(null, listOf(instanceMeta(reader)))
			.type
		assertTrue(
			fromInt(integerReaderVariant).isInstanceOf(guaranteed),
			"Expected the variant $integerReaderVariant of a subtype to be " +
				"possible, but the guarantee was $guaranteed")
	}
}
