/*
 * L2_ADD_INT_TO_INT.kt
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

import avail.descriptor.representation.A_Number.Companion.minusCanDestroy
import avail.descriptor.representation.A_Type.Companion.isSubtypeOf
import avail.descriptor.representation.A_Type.Companion.lowerBound
import avail.descriptor.representation.A_Type.Companion.typeIntersection
import avail.descriptor.representation.A_Type.Companion.upperBound
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.i64
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.inclusive
import avail.interpreter.levelTwo.L2NamedOperandType.Purpose.FAILURE
import avail.interpreter.levelTwo.L2NamedOperandType.Purpose.SUCCESS
import avail.interpreter.levelTwo.L2OperandType
import avail.interpreter.levelTwo.On
import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.interpreter.levelTwo.operand.L2ReadIntOperand
import avail.interpreter.levelTwo.operand.L2WriteIntOperand
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.i64Restriction
import avail.interpreter.levelTwo.operation.L2ControlFlowInstruction
import avail.interpreter.levelTwo.operation.numbers.L2_BIT_LOGIC_OP.BitOperation.Add
import avail.interpreter.primitive.numbers.P_Addition
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.jvm.JVMTranslator
import avail.optimizer.manifest.L2ValueManifest
import org.objectweb.asm.Label
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type

/**
 * Add the value in one int register to another int register, jumping to the
 * specified target if the result does not fit in a long.
 *
 * @author Mark van Gulik &lt;mark@availlang.org&gt;
 * @author Todd L Smith &lt;todd@availlang.org&gt;
 */
class L2_ADD_INT_TO_INT(
	var augend: L2ReadIntOperand,
	var addend: L2ReadIntOperand,
	@On(SUCCESS) var sum: L2WriteIntOperand,
	@On(SUCCESS) var inRange: L2PcOperand,
	@On(FAILURE) var outOfRange: L2PcOperand
): L2ControlFlowInstruction()
{
	override fun instructionWasAdded(
		manifest: L2ValueManifest
	): Unit = manifest.run {
		sum.restrict { i64Restriction }
		super.instructionWasAdded(manifest)
		// The sum overflowed, so it is one of the possible sums outside i64.
		// Recording that lets the code along the overflow path, such as a
		// fallback to the boxed addition, know not to try i64 again.
		val sums = P_Addition.binaryBound(augend.type, addend.type)
		sum.semanticValues().forEach { semanticSum ->
			outOfRange.manifest().updateRestriction(semanticSum) {
				intersectionWithType(sums).minusType(i64)
			}
		}
		addend.constantOrNull?.let { addendValue ->
			// By virtue of the overflow and the fact that the addend is
			// constant, we can compute a tighter constraint on the augend: it
			// is not in i64 - addend.
			outOfRange.manifest().updateRestriction(augend.semanticValue()) {
				minusType(
					inclusive(
						i64.lowerBound.minusCanDestroy(addendValue, false),
						i64.upperBound.minusCanDestroy(addendValue, false)))
			}
		}
		augend.constantOrNull?.let { augendValue ->
			// Similarly, by virtue of the overflow and the fact that the augend
			// is constant, the addend is not in i64 - augend.
			outOfRange.manifest().updateRestriction(addend.semanticValue()) {
				minusType(
					inclusive(
						i64.lowerBound.minusCanDestroy(augendValue, false),
						i64.upperBound.minusCanDestroy(augendValue, false)))
			}
		}
	}

	// It jumps if the result doesn't fit in a long.
	override val hasSideEffect get() = true

	override fun L2GeneratorInterface.emitTransformedInstruction()
	{
		val outputRange = currentManifest.narrowedType(
			sum.semanticValues(),
			P_Addition.binaryBound(augend.type, addend.type))
		if (outputRange.isSubtypeOf(i64))
		{
			// It can't overflow, so use the unchecked addition.
			+L2_BIT_LOGIC_OP(Add, augend, addend, sum)
			jumpTo(inRange.targetBlock())
			return
		}
		if (outputRange.typeIntersection(i64).isVacuousType)
		{
			// It must overflow, so the in-range path is unreachable.
			jumpTo(outOfRange.targetBlock())
			return
		}
		+this@L2_ADD_INT_TO_INT
	}

	/**
	 * If the sum can't overflow, the unchecked addition suffices.  If it must
	 * overflow, jump to [outOfRange], which needs nothing written.
	 */
	override fun L2GeneratorInterface.emitWithoutImpossibleEdges(
		impossible: List<L2PcOperand>)
	{
		if (inRange in impossible)
		{
			jumpTo(outOfRange.targetBlock())
			return
		}
		+L2_BIT_LOGIC_OP(Add, augend, addend, sum)
		jumpTo(inRange.targetBlock())
	}

	override fun StringBuilder.appendToWithWarnings(
		desiredOperandTypes: Set<L2OperandType>,
		ignoreMisconnections: Boolean,
		warningStyleChange: (Boolean)->Unit)
	{
		renderPreamble()
		append(' ')
		append(sum.registerString())
		append(" ← ")
		append(augend.registerString())
		append(" + ")
		append(addend.registerString())
		renderOperandsExcludingFields(
			desiredOperandTypes,
			::augend,
			::addend,
			::sum)
	}

	override fun JVMTranslator.translateToJVM()
	{
		// :: longSum = augend + addend;
		loadLong(augend)
		loadLong(addend)
		method.visitInsn(Opcodes.LADD)
		val longSumStart = Label()
		val longSumEnd = Label()
		val longSumLocal = nextLocal(Type.LONG_TYPE)
		method.visitLocalVariable(
			"longSum",
			Type.LONG_TYPE.descriptor,
			null,
			longSumStart,
			longSumEnd,
			longSumLocal)
		method.visitVarInsn(Opcodes.LSTORE, longSumLocal)
		method.visitLabel(longSumStart)
		// The sum overflowed exactly when both addends have the same sign and
		// the sum's sign differs from it.
		// :: if (((augend ^ longSum) & (addend ^ longSum)) < 0)
		// ::    goto outOfRange;
		loadLong(augend)
		method.visitVarInsn(Opcodes.LLOAD, longSumLocal)
		method.visitInsn(Opcodes.LXOR)
		loadLong(addend)
		method.visitVarInsn(Opcodes.LLOAD, longSumLocal)
		method.visitInsn(Opcodes.LXOR)
		method.visitInsn(Opcodes.LAND)
		method.visitInsn(Opcodes.LCONST_0)
		method.visitInsn(Opcodes.LCMP)
		jumpIf(Opcodes.IFLT, outOfRange)
		// :: else {
		// ::    sum = longSum;
		// ::    goto inRange;
		// :: }
		method.visitVarInsn(Opcodes.LLOAD, longSumLocal)
		storeLong(sum.register())
		jump(inRange)
		method.visitLabel(longSumEnd)
		endLocal(longSumLocal, Type.LONG_TYPE)
	}
}
