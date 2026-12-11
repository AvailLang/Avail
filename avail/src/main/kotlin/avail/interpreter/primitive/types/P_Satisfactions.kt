/*
 * P_Satisfactions.kt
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

package avail.interpreter.primitive.types

import avail.descriptor.numbers.IntegerDescriptor.Companion.fromInt
import avail.descriptor.representation.A_BasicObject
import avail.descriptor.representation.A_Number.Companion.equalsInt
import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.A_Tuple
import avail.descriptor.representation.A_Tuple.Companion.tupleAt
import avail.descriptor.representation.A_Tuple.Companion.tupleSize
import avail.descriptor.representation.A_Type
import avail.descriptor.representation.A_Type.Companion.instance
import avail.descriptor.representation.A_Type.Companion.instanceCount
import avail.descriptor.representation.AvailObject
import avail.descriptor.sets.SetDescriptor.Companion.emptySet
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tuple
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tupleFromList
import avail.descriptor.types.FunctionTypeDescriptor.Companion.functionTypeFromArgumentTupleType
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.i64
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.inclusive
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.wholeNumbers
import avail.descriptor.types.TupleTypeDescriptor.Companion.mostGeneralTupleType
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedVectorOperand
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType
import avail.interpreter.levelTwo.operation.L2_RUN_INFALLIBLE_PRIMITIVE
import avail.interpreter.primitive.Primitive.Flag.CanInline
import avail.interpreter.primitive.Primitive.Flag.CannotFail
import avail.interpreter.primitive.Primitive.Flag.Private
import avail.interpreter.primitive.PrimitiveContext
import avail.interpreter.primitive.PrimitiveIsolatedN
import avail.interpreter.primitive.Stable
import avail.interpreter.primitive.functions.P_CloseFunction
import avail.interpreter.primitive.semanticInvocation
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.values.L2SemanticPrimitiveInvocation
import avail.optimizer.values.L2SemanticValue

/**
 * **Primitive:** Given a tuple of `n` types followed by `n` values, answer
 * how many of the values are instances of the corresponding types: the
 * number of indices `i` for which the `i`th value is an instance of the
 * `i`th type.  It cannot fail.
 *
 * Like [P_CloseFunction], it is not available to Avail code; only the
 * optimizer produces it, and its first argument is special, a constant
 * tuple whose size is the number of values that follow.  The optimizer
 * never needs its answer at run time.  It names the count as an
 * [L2SemanticPrimitiveInvocation] (see [nameSatisfactions]), so that what
 * the manifest knows about the values becomes a fact about the count, and
 * that fact survives where facts about the separate values do not.
 *
 * The count's restriction is an integer range, the sum of what each value
 * contributes (see [guaranteedRestrictionFromArguments]).  The union of
 * integer ranges at a control flow merge is their hull, and that is what
 * makes the count useful: the paths on which some value fails its type have
 * counts of at most `n - 1`, so a merge of only those paths still knows that
 * the values do not all satisfy their types, even when what each path knew
 * about the separate values is lost.  For example, code that unboxes two
 * integers when both are in [i64] falls back to a boxed computation where
 * either test fails, and the fallback knows from the count that unboxing
 * there again is pointless.
 */
@Suppress("unused")
object P_Satisfactions
	: PrimitiveIsolatedN(-1, Private, CannotFail, CanInline), Stable
{
	/**
	 * A tuple containing two types, each of them [i64].  This is a tuple
	 * *of* types, the first argument of this primitive, *not* a tuple type.
	 * It names the count of two values that are both in [i64] (see
	 * [nameSatisfactions]).  It is shared as soon as it is created.
	 */
	val tupleOfTwoI64: A_Tuple = tuple(i64, i64).makeShared()

	override fun attemptIsolated(
		context: PrimitiveContext,
		args: Array<AvailObject>
	): A_BasicObject?
	{
		val types: A_Tuple = args[0]
		assert(types.tupleSize == args.size - 1)
		return fromInt(
			(1 .. types.tupleSize).count { i ->
				args[i].isInstanceOf(types.tupleAt(i))
			})
	}

	/**
	 * A function type cannot say how many arguments a variadic primitive
	 * takes, so the argument types are left fully general.  The first must be
	 * a tuple of types, and as many values must follow as it has types.
	 */
	override fun privateBlockTypeRestriction(): A_Type =
		functionTypeFromArgumentTupleType(
			mostGeneralTupleType, wholeNumbers, emptySet)

	/** The count is whatever the argument types say about it. */
	context(_: Protected)
	override fun restrictionGuaranteedByVM(
		rawFunction: A_RawFunction?,
		argumentTypes: List<A_Type>
	): TypeRestriction =
		countRestriction(argumentTypes[0], argumentTypes.drop(1).map {
			restrictionForType(it)
		})

	/**
	 * Each value contributes exactly one to the count if its restriction is
	 * contained in its type, exactly zero if its restriction cannot intersect
	 * its type, by the restriction's type or by what it excludes, and zero or
	 * one otherwise.  The count is the range of the sum.
	 */
	override fun guaranteedRestrictionFromArguments(
		rawFunction: A_RawFunction?,
		argumentRestrictions: List<TypeRestriction>
	): TypeRestriction =
		countRestriction(
			argumentRestrictions[0].type, argumentRestrictions.drop(1))

	/**
	 * Answer the restriction on the count, given the type of the tuple of
	 * types and the restrictions of the values.  If that tuple is not known
	 * to be a particular one of the right size, the count is only known not
	 * to exceed the number of values.
	 *
	 * @param typesTupleType
	 *   The type of the first argument, the tuple of types.
	 * @param valueRestrictions
	 *   The restrictions of the values, in order.
	 * @return
	 *   The restriction on the count.
	 */
	private fun countRestriction(
		typesTupleType: A_Type,
		valueRestrictions: List<TypeRestriction>
	): TypeRestriction
	{
		val size = valueRestrictions.size
		val types: A_Tuple? = typesTupleType
			.takeIf { it.instanceCount.equalsInt(1) && !it.isInstanceMeta }
			?.instance
			?.takeIf { it.isTuple && it.tupleSize == size }
		if (types === null) return restrictionForType(inclusive(0, size))
		var least = 0
		var most = 0
		valueRestrictions.forEachIndexed { zeroIndex, restriction ->
			val type = types.tupleAt(zeroIndex + 1)
			when
			{
				restriction.containedByType(type) ->
				{
					least++
					most++
				}
				restriction.intersectsType(type) -> most++
			}
		}
		return restrictionForType(inclusive(least, most))
	}

	/**
	 * Name the count of how many of the given values are instances of the
	 * corresponding types, so that the current manifest, and the manifests
	 * downstream of it, know what it can be.  Nothing computes the count
	 * unless something reads it.
	 *
	 * @receiver
	 *   The [L2GeneratorInterface] on which to name the count.
	 * @param types
	 *   The types to test the values against, one per value.
	 * @param values
	 *   The values to test.
	 * @return
	 *   The [L2SemanticValue] of the count.
	 */
	fun L2GeneratorInterface.nameSatisfactions(
		types: List<A_Type>,
		values: List<L2ReadBoxedOperand>
	): L2SemanticValue =
		nameSatisfactions(tupleFromList(types).makeShared(), values)

	/**
	 * Name the count of how many of the given values are instances of the
	 * corresponding types, so that the current manifest, and the manifests
	 * downstream of it, know what it can be.  Nothing computes the count
	 * unless something reads it.
	 *
	 * @receiver
	 *   The [L2GeneratorInterface] on which to name the count.
	 * @param types
	 *   A shared tuple containing the types to test the values against, one
	 *   per value, such as [tupleOfTwoI64].  It is a tuple *of* types, not a
	 *   tuple type.
	 * @param values
	 *   The values to test.
	 * @return
	 *   The [L2SemanticValue] of the count.
	 */
	fun L2GeneratorInterface.nameSatisfactions(
		types: A_Tuple,
		values: List<L2ReadBoxedOperand>
	): L2SemanticValue
	{
		assert(types.tupleSize == values.size)
		assert(types.descriptor.isShared)
		val typesRead = boxedConstant(types)
		val arguments = listOf(typesRead) + values
		val count = semanticInvocation(
			arguments.map(L2ReadBoxedOperand::semanticValue))
		+L2_RUN_INFALLIBLE_PRIMITIVE(
			this@P_Satisfactions,
			L2ReadBoxedVectorOperand(arguments),
			boxedWrite(
				setOf(count),
				guaranteedRestrictionFromArguments(
					null, arguments.map { it.restriction })))
		return count
	}

	/**
	 * Show it as the count of the values' memberships, such as
	 * `#⟨a ∈ i64, b ∈ i64⟩`.
	 */
	override fun printSemanticInvocation(
		invocation: L2SemanticPrimitiveInvocation
	): String
	{
		assert(invocation.primitive === this)
		val arguments = invocation.argumentSemanticValues
		val types = arguments[0].constant
		return arguments.drop(1).withIndex().joinToString(
			separator = ", ", prefix = "#⟨", postfix = "⟩"
		) { (zeroIndex, value) ->
			val type = types?.tupleAt(zeroIndex + 1)?.toString() ?: "?"
			"${value.constant ?: value} ∈ $type"
		}
	}

	override fun StringBuilder.describeL2Invocation(
		arguments: List<L2ReadBoxedOperand>)
	{
		val types: A_Tuple? = arguments[0].semanticValue().constant
		arguments.drop(1).withIndex().joinTo(
			this, separator = ", ", prefix = "#⟨", postfix = "⟩"
		) { (zeroIndex, value) ->
			val type = types?.tupleAt(zeroIndex + 1)?.toString() ?: "?"
			"$value ∈ $type"
		}
	}

	override val canDestroyArguments get() = false
}
