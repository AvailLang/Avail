/*
 * P_CreateTuple.kt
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

package avail.interpreter.primitive.tuples

import avail.descriptor.representation.A_BasicObject
import avail.descriptor.representation.A_Character.Companion.codePoint
import avail.descriptor.representation.A_Number.Companion.equalsInt
import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.A_Type
import avail.descriptor.representation.A_Type.Companion.instance
import avail.descriptor.representation.A_Type.Companion.instanceCount
import avail.descriptor.representation.A_Type.Companion.instances
import avail.descriptor.representation.A_Type.Companion.isSubtypeOf
import avail.descriptor.representation.A_Type.Companion.typeAtIndex
import avail.descriptor.representation.A_Type.Companion.typeUnion
import avail.descriptor.representation.AvailObject
import avail.descriptor.sets.SetDescriptor.Companion.emptySet
import avail.descriptor.tuples.ByteStringDescriptor.Companion.createUninitializedByteStringMethod
import avail.descriptor.tuples.ByteTupleDescriptor.Companion.createUninitializedByteTupleMethod
import avail.descriptor.tuples.IntTupleDescriptor.Companion.createUninitializedIntTupleMethod
import avail.descriptor.tuples.LongTupleDescriptor.Companion.createUninitializedLongTupleMethod
import avail.descriptor.tuples.NybbleTupleDescriptor.Companion.createUninitializedNybbleTupleMethod
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tuple1Method
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tuple2Method
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tuple3Method
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tuple4Method
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tuple5Method
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tupleFromArrayMethod
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tupleFromList
import avail.descriptor.tuples.StringDescriptor.Companion.generateStringFromCodePoints
import avail.descriptor.tuples.TupleDescriptor
import avail.descriptor.tuples.TupleDescriptor.Companion.tupleAtPuttingMethod
import avail.descriptor.tuples.TwentyOneBitStringDescriptor.Companion.createUninitializedTwentyOneBitStringMethod
import avail.descriptor.tuples.TwoByteStringDescriptor.Companion.createUninitializedTwoByteStringMethod
import avail.descriptor.types.BottomTypeDescriptor.Companion.bottom
import avail.descriptor.types.FunctionTypeDescriptor.Companion.functionTypeFromArgumentTupleType
import avail.descriptor.types.InstanceTypeDescriptor.Companion.instanceType
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.i32
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.i64
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.u4
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.u8
import avail.descriptor.types.PrimitiveTypeDescriptor.Types.ANY
import avail.descriptor.types.PrimitiveTypeDescriptor.Types.CHARACTER
import avail.descriptor.types.TupleTypeDescriptor.Companion.mostGeneralTupleType
import avail.descriptor.types.TupleTypeDescriptor.Companion.tupleTypeForTypesList
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedVectorOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedOperand
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType
import avail.interpreter.levelTwo.operation.L2_RUN_INFALLIBLE_PRIMITIVE
import avail.interpreter.primitive.Foldable
import avail.interpreter.primitive.Primitive.Flag.CanInline
import avail.interpreter.primitive.Primitive.Flag.CannotFail
import avail.interpreter.primitive.Primitive.Flag.Private
import avail.interpreter.primitive.PrimitiveContext
import avail.interpreter.primitive.PrimitiveIsolatedN
import avail.interpreter.primitive.functions.P_CloseFunction
import avail.optimizer.jvm.JVMTranslator
import avail.optimizer.manifest.L2ValueManifest
import avail.optimizer.values.L2SemanticPrimitiveInvocation
import avail.optimizer.values.L2SemanticValue
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type

/**
 * **Primitive:** Answer a [tuple][TupleDescriptor] whose elements are the
 * arguments, in order.  It cannot fail.
 *
 * This is how the optimizer represents assembling a tuple from its parts,
 * both as the [L2_RUN_INFALLIBLE_PRIMITIVE] that builds it and as the
 * [L2SemanticPrimitiveInvocation] that names the result, written
 * `⟨e₁, …, eₙ⟩`.  Because the tuple is named by its elements, the manifest
 * relates the tuple and its elements in both directions.  What is known or
 * excluded about an element is known or excluded about the tuple at that
 * element's index (see [guaranteedRestrictionFromArguments]), and what is
 * known about the tuple is known about each element (see
 * [propagateManifestRestrictions]).  A fact about several values at once,
 * such as "these two integers are not both in [i64]", can therefore be
 * recorded as a single exclusion on the tuple of those values, which a
 * control flow merge preserves even where it must forget each element's own
 * exclusion.  An element of a tuple assembled here is read directly from the
 * value that supplied it (see [elementIn]), so the tuple may never have to be
 * built at all.
 *
 * Like [P_CloseFunction], it is not available to Avail code; only the
 * optimizer produces it.  It keeps the default [canDestroyArguments], since
 * the tuple holds its elements.
 */
@Suppress("unused")
object P_CreateTuple
	: PrimitiveIsolatedN(-1, Private, CannotFail, CanInline), Foldable
{
	override fun attemptIsolated(
		context: PrimitiveContext,
		args: Array<AvailObject>
	): A_BasicObject? = tupleFromList(args.asList())

	/**
	 * A function type cannot say how many arguments a variadic primitive
	 * takes, so the argument types are left fully general.
	 */
	override fun privateBlockTypeRestriction(): A_Type =
		functionTypeFromArgumentTupleType(
			mostGeneralTupleType, mostGeneralTupleType, emptySet)

	/** The tuple has exactly one element of each argument's type. */
	context(_: Protected)
	override fun restrictionGuaranteedByVM(
		rawFunction: A_RawFunction?,
		argumentTypes: List<A_Type>
	): TypeRestriction =
		restrictionForType(tupleTypeForTypesList(argumentTypes))

	/**
	 * Every type or value excluded from an element is excluded from the tuple
	 * at that element's index: for an element at index `i` that excludes `T`,
	 * the tuple excludes the tuple type with `T` at `i` and [any][ANY]
	 * everywhere else.  An excluded value becomes its instance type there,
	 * except an excluded value that is itself a type: its only one-value
	 * type is its instance meta, which also admits every subtype of it, so
	 * excluding that meta would exclude far more than the one value.  These
	 * exclusions are not bounded in number, but [TypeRestriction] drops any
	 * excluded type that is a subtype of another, which keeps the growth
	 * modest in practice.
	 */
	override fun guaranteedRestrictionFromArguments(
		rawFunction: A_RawFunction?,
		argumentRestrictions: List<TypeRestriction>
	): TypeRestriction
	{
		val guaranteed = super.guaranteedRestrictionFromArguments(
			rawFunction, argumentRestrictions)
		val size = argumentRestrictions.size
		val exclusions = mutableSetOf<A_Type>()
		argumentRestrictions.forEachIndexed { zeroIndex, restriction ->
			val excluded = restriction.excludedTypes +
				restriction.excludedValues
					.filterNot { it.isType }
					.map(::instanceType)
			excluded.forEach { excludedType ->
				exclusions.add(
					tupleTypeForTypesList(
						List(size) { i ->
							if (i == zeroIndex) excludedType else ANY()
						}))
			}
		}
		return when
		{
			exclusions.isEmpty() -> guaranteed
			else -> guaranteed.minusTypes(exclusions)
		}
	}

	/**
	 * Each element is an instance of the tuple's type at its index.
	 */
	override fun propagateManifestRestrictions(
		arguments: List<L2SemanticValue>,
		manifest: L2ValueManifest,
		restriction: TypeRestriction)
	{
		val tupleType = restriction.type
		arguments.forEachIndexed { zeroIndex, argument ->
			manifest.equivalentSemanticValue(argument)?.let { element ->
				manifest.updateRestriction(element) {
					intersectionWithType(tupleType.typeAtIndex(zeroIndex + 1))
				}
			}
		}
	}

	/**
	 * Answer the assembly that names the tuple held by the given
	 * [L2SemanticValue] in the given manifest, or `null` if the tuple is not
	 * known to have been assembled by this primitive.  Its arguments are the
	 * elements' semantic values.
	 *
	 * @param manifest
	 *   The [L2ValueManifest] in which to look.
	 * @param tuple
	 *   The [L2SemanticValue] of the tuple.
	 * @return
	 *   The [L2SemanticPrimitiveInvocation] of this primitive among the
	 *   tuple's synonyms, or `null`.
	 */
	fun assemblyIn(
		manifest: L2ValueManifest,
		tuple: L2SemanticValue
	): L2SemanticPrimitiveInvocation? =
		manifest.semanticValueToSynonymOrNull(tuple)
			?.semanticValues()
			?.firstNotNullOfOrNull { value ->
				(value as? L2SemanticPrimitiveInvocation)
					?.takeIf { it.foldable === this }
			}

	/**
	 * Answer the [L2SemanticValue] of the element at the given index of the
	 * tuple held by the given [L2SemanticValue], if the tuple is known in the
	 * given manifest to have been assembled by this primitive (see
	 * [assemblyIn]).  Otherwise answer `null`.
	 *
	 * @param manifest
	 *   The [L2ValueManifest] in which to look.
	 * @param tuple
	 *   The [L2SemanticValue] of the tuple.
	 * @param index
	 *   The one-based index of the element.
	 * @return
	 *   The element's semantic value, or `null`.
	 */
	fun elementIn(
		manifest: L2ValueManifest,
		tuple: L2SemanticValue,
		index: Int
	): L2SemanticValue? =
		assemblyIn(manifest, tuple)
			?.argumentSemanticValues
			?.getOrNull(index - 1)

	override fun printSemanticInvocation(
		invocation: L2SemanticPrimitiveInvocation
	): String
	{
		assert(invocation.primitive === this)
		return invocation.argumentSemanticValues.joinToString(
			separator = ", ", prefix = "⟨", postfix = "⟩"
		) { element ->
			element.constant?.toString() ?: element.toString()
		}
	}

	override fun StringBuilder.describeL2Invocation(
		arguments: List<L2ReadBoxedOperand>)
	{
		arguments.joinTo(this, separator = ", ", prefix = "⟨", postfix = "⟩")
	}

	override fun JVMTranslator.generateJvmCodeWithoutTracking(
		arguments: L2ReadBoxedVectorOperand,
		result: L2WriteBoxedOperand
	) = generateTupleCreation(arguments.elements, result)

	/**
	 * Generate JVM code that builds a tuple from the given registers and
	 * stores it in the given register, choosing the tuple's representation
	 * from what the elements' types say about them.  Characters build a
	 * string, starting from a template that already holds the elements known
	 * to be constant.  Integers that fit in an [i64] build the narrowest
	 * numeric tuple that holds them.  Anything else builds an object tuple.
	 *
	 * Generated code uses:
	 *
	 *  * [tuple1Method] … [tuple5Method] (1..5 elements)
	 *  * [tupleFromArrayMethod] (more than 5 elements)
	 *  * the uninitialized string and numeric tuple constructors, followed
	 *    by [tupleAtPuttingMethod] for each element
	 *
	 * @param elements
	 *   The reads of the elements, in order.  There must be at least one.
	 * @param tuple
	 *   Where to store the tuple.
	 */
	fun JVMTranslator.generateTupleCreation(
		elements: List<L2ReadBoxedOperand>,
		tuple: L2WriteBoxedOperand)
	{
		val size = elements.size
		assert(size > 0)
		val unionType = elements.fold(bottom) { t, read ->
			t.typeUnion(read.type)
		}
		when
		{
			unionType.isSubtypeOf(CHARACTER()) ->
			{
				val maxCodepoint = elements
					.map { it.type }
					.filter(A_Type::isEnumeration)
					.maxOfOrNull { it.instances.maxOf { c -> c.codePoint } }
				val constantEntries = elements.map { read ->
					read.type.let { t ->
						if (t.instanceCount.equalsInt(1)) t.instance
						else null
					}
				}
				if (constantEntries.any { it !== null })
				{
					// Some elements are constant.  Pre-build a constant string
					// with those values filled in, and dummy characters for the
					// rest, then generate code to push that string and perform
					// necessary updates on it (the first update will clone it
					// as mutable).
					val template = generateStringFromCodePoints(size) {
						constantEntries[it - 1]?.codePoint ?: 0
					}.makeShared()
					loadLiteralObject(template)
					// :: template-string
					elements.forEachIndexed { zeroIndex, read ->
						if (constantEntries[zeroIndex] === null)
						{
							// Replace the dummy character, cloning the template
							// and even changing its representation if needed.
							intConstant(zeroIndex + 1)
							load(read)
							generateCall(tupleAtPuttingMethod)
						}
					}
					// :: string
					store(tuple.register())
					return
				}
				// There weren't any literal character elements.
				intConstant(size)
				// :: size
				when
				{
					maxCodepoint === null || maxCodepoint <= 0xFF ->
						// There are no enumeration character types present, or
						// they're all single-bytes.  Guess that we're creating
						// a byte string, although it may have to be upgraded.
						generateCall(createUninitializedByteStringMethod)
					maxCodepoint <= 0xFFFF ->
						// A two-byte character may be present.
						generateCall(createUninitializedTwoByteStringMethod)
					else ->
						// One of the enumerations for an element indicated a
						// possible value beyond the 16-bit range.
						generateCall(
							createUninitializedTwentyOneBitStringMethod)
				}
				// :: uninitialized-string
			}
			unionType.isSubtypeOf(i64) ->
			{
				// It'll be a numeric tuple that we're able to optimize.  Call
				// the appropriate operation to create an uninitialized tuple
				// with the best representation.
				intConstant(size)
				// :: size
				when
				{
					unionType.isSubtypeOf(u4) ->
						generateCall(createUninitializedNybbleTupleMethod)
					unionType.isSubtypeOf(u8) ->
						generateCall(createUninitializedByteTupleMethod)
					unionType.isSubtypeOf(i32) ->
						generateCall(createUninitializedIntTupleMethod)
					else -> generateCall(createUninitializedLongTupleMethod)
				}
				// :: uninitialized-numeric-tuple
			}
			else ->
			{
				// Build a general object tuple.  First, push the elements.
				if (size <= 5)
				{
					elements.forEach { load(it) }
					// :: element1... elementN
				}
				when (size)
				{
					1 -> generateCall(tuple1Method)
					2 -> generateCall(tuple2Method)
					3 -> generateCall(tuple3Method)
					4 -> generateCall(tuple4Method)
					5 -> generateCall(tuple5Method)
					else ->
					{
						// The elements are NOT already pushed.
						objectArray(elements, A_BasicObject::class.java)
						// :: initialized_array
						generateCall(tupleFromArrayMethod)
					}
				}
				// :: A_Tuple
				method.visitTypeInsn(
					Opcodes.CHECKCAST,
					Type.getInternalName(AvailObject::class.java))
				// :: AvailObject
				store(tuple.register())
				return
			}
		}
		// :: an-uninitialized-tuple
		elements.forEachIndexed { zeroIndex, read ->
			intConstant(zeroIndex + 1)
			load(read)
			generateCall(tupleAtPuttingMethod)
		}
		// :: AvailObject
		store(tuple.register())
	}
}
