/*
 * L2_MULTIPLY_INT_BY_INT.kt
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

package avail.interpreter.levelTwo.operation.numbers

import avail.descriptor.numbers.IntegerDescriptor.Companion.one
import avail.descriptor.numbers.IntegerDescriptor.Companion.zero
import avail.descriptor.representation.A_Number
import avail.descriptor.representation.A_Number.Companion.divideCanDestroy
import avail.descriptor.representation.A_Number.Companion.extractLong
import avail.descriptor.representation.A_Number.Companion.greaterThan
import avail.descriptor.representation.A_Number.Companion.isLong
import avail.descriptor.representation.A_Number.Companion.minusCanDestroy
import avail.descriptor.representation.A_Number.Companion.plusCanDestroy
import avail.descriptor.representation.A_Number.Companion.timesCanDestroy
import avail.descriptor.representation.A_Type
import avail.descriptor.representation.A_Type.Companion.isSubtypeOf
import avail.descriptor.representation.A_Type.Companion.lowerBound
import avail.descriptor.representation.A_Type.Companion.typeIntersection
import avail.descriptor.representation.A_Type.Companion.upperBound
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.i64
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.inclusive
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.naturalNumbers
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.wholeNumbers
import avail.interpreter.JavaLibrary.longMultiplyHighMethod
import avail.interpreter.levelTwo.L2NamedOperandType.Purpose.FAILURE
import avail.interpreter.levelTwo.L2NamedOperandType.Purpose.SUCCESS
import avail.interpreter.levelTwo.L2OperandType
import avail.interpreter.levelTwo.On
import avail.interpreter.levelTwo.operand.L2IntImmediateOperand
import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.interpreter.levelTwo.operand.L2ReadIntOperand
import avail.interpreter.levelTwo.operand.L2WriteIntOperand
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForConstant
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.restrictionForType
import avail.interpreter.levelTwo.operation.L2ControlFlowInstruction
import avail.interpreter.levelTwo.operation.L2_MOVE_CONSTANT_INT
import avail.interpreter.levelTwo.operation.numbers.L2_BIT_LOGIC_OP.BitOperation.Mul
import avail.interpreter.primitive.numbers.P_Division
import avail.interpreter.primitive.numbers.P_Multiplication
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.jvm.JVMTranslator
import avail.optimizer.manifest.L2ValueManifest
import avail.optimizer.values.L2SemanticPrimitiveInvocation
import org.objectweb.asm.Label
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type

/**
 * Multiply the value in one int register by the value in another int register,
 * storing the product if it fits in a long without overflow.  Otherwise jump to
 * the specified target.
 *
 * @author Mark van Gulik &lt;mark@availlang.org&gt;
 * @author Todd L Smith &lt;todd@availlang.org&gt;
 */
class L2_MULTIPLY_INT_BY_INT(
	var multiplicand: L2ReadIntOperand,
	var multiplier: L2ReadIntOperand,
	@On(SUCCESS) var product: L2WriteIntOperand,
	@On(SUCCESS) var inRange: L2PcOperand,
	@On(FAILURE) var outOfRange: L2PcOperand
): L2ControlFlowInstruction()
{
	// It jumps if the result doesn't fit in an int.
	override val hasSideEffect get() = true

	override fun instructionWasAdded(
		manifest: L2ValueManifest
	): Unit = manifest.run {
		super.instructionWasAdded(manifest)
		// The product overflowed, so it is one of the possible products
		// outside i64.  Recording that lets the code along the overflow path,
		// such as a fallback to the boxed multiplication, know not to try i64
		// again.
		val products =
			P_Multiplication.binaryBound(multiplicand.type, multiplier.type)
		product.semanticValues().forEach { semanticProduct ->
			outOfRange.manifest().updateRestriction(semanticProduct) {
				intersectionWithType(products).minusType(i64)
			}
		}
	}

	override fun StringBuilder.appendToWithWarnings(
		desiredOperandTypes: Set<L2OperandType>,
		ignoreMisconnections: Boolean,
		warningStyleChange: (Boolean)->Unit)
	{
		renderPreamble()
		append(' ')
		append(product.registerString())
		append(" ← ")
		append(multiplicand.registerString())
		append(" × ")
		append(multiplier.registerString())
		renderOperandsExcludingFields(
			desiredOperandTypes,
			::multiplicand,
			::multiplier,
			::product)
	}

	override fun L2GeneratorInterface.emitTransformedInstruction()
	{
		// See if we can reduce it to an always-succeeds version.
		if (multiplicand.isConstantRead && multiplier.isConstantRead)
		{
			val constantProduct =
				multiplicand.constantOrNull!!.timesCanDestroy(
					multiplier.constantOrNull!!, false)
			if (constantProduct.isLong)
			{
				+L2_MOVE_CONSTANT_INT(
					L2IntImmediateOperand(constantProduct.extractLong),
					L2WriteIntOperand(
						product.semanticValues(),
						restrictionForConstant(constantProduct),
						product.register()))
				jumpTo(inRange.targetBlock())
				return
			}
			jumpTo(outOfRange.targetBlock())
			return
		}
		var range = currentManifest.narrowedType(
			product.semanticValues(),
			P_Multiplication.binaryBound(multiplicand.type, multiplier.type))
		// The result isn't a constant.  See if it has the form (y / x) * x.
		for ((a, b) in
			listOf(multiplicand to multiplier, multiplier to multiplicand))
		{
			// Look for it having the form (y / x) * x.
			val divisions = currentManifest
				.semanticValueToSynonym(a.semanticValue())
				.semanticValues()
				.filterIsInstance<L2SemanticPrimitiveInvocation>()
				.filter { div ->
					div.primitive == P_Division &&
						currentManifest.isEquivalentSemanticValue(
							div.argumentSemanticValues[1], // denominator
							b.semanticValue())
				}
			for (div in divisions)
			{
				val (numeratorOriginal, denominatorOriginal) =
					div.argumentSemanticValues
				val numerator = currentManifest
					.equivalentSemanticValue(numeratorOriginal)
					?: continue
				val denominator = currentManifest
					.equivalentSemanticValue(denominatorOriginal)
					?: continue
				val numeratorType =
					currentManifest.restrictionFor(numerator).type
				val denominatorType =
					currentManifest.restrictionFor(denominator).type
				if (numeratorType.isSubtypeOf(wholeNumbers)
					&& denominatorType.isSubtypeOf(naturalNumbers))
				{
					range = range.typeIntersection(
						roundedDownBound(numeratorType, denominatorType))
					break
				}
			}
		}
		when
		{
			range.upperBound.equals(range.lowerBound) ->
			{
				currentManifest.updateRestriction(product.pickSemanticValue()) {
					restrictionForConstant(range.upperBound)
				}
				// The result is a constant.
				if (range.isSubtypeOf(i64))
				{
					// The result is a long constant.
					jumpTo(inRange.targetBlock())
				}
				else
				{
					// The result is an integer constant outside i64.
					jumpTo(outOfRange.targetBlock())
				}
			}
			range.isSubtypeOf(i64) ->
			{
				// The result of this multiplication will not overflow i64, so
				// the unchecked multiply suffices.
				+L2_BIT_LOGIC_OP(
					Mul,
					multiplicand,
					multiplier,
					intWrite(
						product.semanticValues(),
						restrictionForType(range)))
				jumpTo(inRange.targetBlock())
			}
			range.typeIntersection(i64).isVacuousType ->
			{
				// The result definitely will not fit in a long.
				jumpTo(outOfRange.targetBlock())
			}
			else ->
			{
				// It's still unknown whether the result will fit in a long.
				// But at least we can narrow the restriction.
				product.restrict {
					restrictionForType(range.typeIntersection(i64))
				}
				+this@L2_MULTIPLY_INT_BY_INT
			}
		}
	}

	/**
	 * If the product can't overflow, the unchecked multiplication suffices.
	 * If it must overflow, jump to [outOfRange], which needs nothing written.
	 */
	override fun L2GeneratorInterface.emitWithoutImpossibleEdges(
		impossible: List<L2PcOperand>)
	{
		if (inRange in impossible)
		{
			jumpTo(outOfRange.targetBlock())
			return
		}
		+L2_BIT_LOGIC_OP(Mul, multiplicand, multiplier, product)
		jumpTo(inRange.targetBlock())
	}

	override fun JVMTranslator.translateToJVM()
	{
		// :: longProduct = multiplicand * multiplier;
		loadLong(multiplicand)
		loadLong(multiplier)
		method.visitInsn(Opcodes.LMUL)
		val longProductStart = Label()
		val longProductEnd = Label()
		val longProductLocal = nextLocal(Type.LONG_TYPE)
		method.visitLocalVariable(
			"longProduct",
			Type.LONG_TYPE.descriptor,
			null,
			longProductStart,
			longProductEnd,
			longProductLocal)
		method.visitVarInsn(Opcodes.LSTORE, longProductLocal)
		method.visitLabel(longProductStart)
		// The product fits in a long exactly when the high 64 bits of the
		// 128-bit product are the sign extension of the low 64 bits.
		// :: if (Math.multiplyHigh(multiplicand, multiplier)
		// ::       != longProduct >> 63)
		// ::    goto outOfRange;
		loadLong(multiplicand)
		loadLong(multiplier)
		longMultiplyHighMethod.generateCall(this)
		method.visitVarInsn(Opcodes.LLOAD, longProductLocal)
		intConstant(63)
		method.visitInsn(Opcodes.LSHR)
		method.visitInsn(Opcodes.LCMP)
		jumpIf(Opcodes.IFNE, outOfRange)
		// :: else {
		// ::    product = longProduct;
		// ::    goto inRange;
		// :: }
		method.visitVarInsn(Opcodes.LLOAD, longProductLocal)
		storeLong(product.register())
		jump(inRange)
		method.visitLabel(longProductEnd)
		endLocal(longProductLocal, Type.LONG_TYPE)
	}

	companion object
	{
		/**
		 * Answer the range of `(n ÷ d) × d`, which is `n` rounded down to a
		 * multiple of `d`, for a non-negative `n` and a positive `d` of the
		 * given types.  Rounding down loses at most `d - 1`, and never goes
		 * below zero, so the product is in `[max(0, n - (d - 1)) .. n]`,
		 * whatever the size of `n`.  If `d` is a constant, the bounds of `n`
		 * themselves round down exactly.
		 *
		 * @param numeratorType
		 *   The type of `n`, a subtype of the whole numbers.
		 * @param denominatorType
		 *   The type of `d`, a subtype of the natural numbers.
		 * @return
		 *   The integer range type that the product is in.
		 */
		fun roundedDownBound(
			numeratorType: A_Type,
			denominatorType: A_Type
		): A_Type
		{
			val minNumerator = numeratorType.lowerBound
			val maxNumerator = numeratorType.upperBound
			val maxDenominator = denominatorType.upperBound
			if (!maxNumerator.isFinite) return wholeNumbers
			if (denominatorType.lowerBound.equals(maxDenominator))
			{
				// The denominator is a constant, so round each bound down.
				val roundedDown = { n: A_Number ->
					n.divideCanDestroy(maxDenominator, false)
						.timesCanDestroy(maxDenominator, false)
				}
				return inclusive(
					roundedDown(minNumerator), roundedDown(maxNumerator))
			}
			if (!maxDenominator.isFinite)
			{
				return inclusive(zero, maxNumerator)
			}
			val lowest = minNumerator
				.minusCanDestroy(maxDenominator, false)
				.plusCanDestroy(one, false)
			return inclusive(
				if (lowest.greaterThan(zero)) lowest else zero,
				maxNumerator)
		}
	}
}
