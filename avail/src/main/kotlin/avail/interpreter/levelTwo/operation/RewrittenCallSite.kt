/*
 * RewrittenCallSite.kt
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
package avail.interpreter.levelTwo.operation

import avail.descriptor.representation.A_Function
import avail.descriptor.representation.A_Type.Companion.returnType
import avail.interpreter.levelTwo.operand.L2ArbitraryConstantOperand
import avail.interpreter.levelTwo.operand.L2ConstantOperand
import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedVectorOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedVectorOperand
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.primitive.Primitive
import avail.optimizer.L2CallSite
import avail.optimizer.L2Generator.Companion.edgeTo
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.reoptimizer.L2Regenerator

/**
 * The [L2CallSite] of an [L2_INVOKE] or [L2_INVOKE_CONSTANT_FUNCTION] whose
 * function's [Primitive] is generating code in place of the call during
 * regeneration.  The call's own operands say where each path goes: an answer
 * produced in place is written to the call's [result], with the
 * [invokedFunction] named as the one that produced it, and continues at its
 * [ifReturn] target.  A function invoked in the primitive's place is called
 * with the same targets, writing the same values.
 *
 * Each nested call's reification edge goes to the same target as the call's.
 * That target begins with an entry point, which must be reached by a single
 * edge, but [L2Regenerator] gives each incoming edge its own copy of such a
 * block.
 *
 * @property generator
 *   The generator regenerating the graph.
 * @property invokedFunction
 *   The function that the call invokes, as read at the call.
 * @property result
 *   The call's write of its result.
 * @property returningFunction
 *   The call's write of the function that returned its result, if the result
 *   must be checked (see [L2_INVOKE.returningFunction]).
 * @property ifReturn
 *   The call's edge for a normal return.
 * @property ifReification
 *   The call's edge for reification during the call.
 * @constructor
 * Create the call site.
 */
internal class RewrittenCallSite(
	override val generator: L2GeneratorInterface,
	private val invokedFunction: L2ReadBoxedOperand,
	private val result: L2WriteBoxedOperand,
	private val returningFunction: L2WriteBoxedVectorOperand,
	private val ifReturn: L2PcOperand,
	private val ifReification: L2PcOperand
) : L2CallSite
{
	override fun useAnswer(answer: L2ReadBoxedOperand) = generator.run {
		if (answer.type.isBottom)
		{
			// The VM says the answer cannot actually be produced.
			addUnreachableCode()
			return@run
		}
		move(answer.semanticValue(), result.semanticValues())
		returningFunction.elements.forEach { write ->
			when (val constant = invokedFunction.constantOrNull)
			{
				null -> move(
					invokedFunction.semanticValue(), write.semanticValues())
				else -> moveConstant(constant, write.semanticValues())
			}
		}
		jumpTo(ifReturn.targetBlock())
	}

	/** What the call promises about its answer, as its result says. */
	override val answerRestriction: TypeRestriction
		get() = result.restriction()

	override fun generateGeneralFunctionInvocation(
		functionToCall: L2ReadBoxedOperand,
		tryToGenerateSpecialPrimitiveInvocation: Boolean,
		arguments: List<L2ReadBoxedOperand>,
		willAlwaysFailPrimitive: Boolean,
		answerRestriction: TypeRestriction,
		mayGenerateInPlaceLater: Boolean
	): Unit = generator.run {
		// The nested function's answer is the call's answer, so it must be at
		// least as strong as what the call promised, and as what is known
		// about the answer along this path.
		val returnType = functionToCall.type.returnType
		val promised = result.restriction().intersection(answerRestriction)
		val restriction = when
		{
			returnType.isBottom -> promised
			else -> promised.intersectionWithType(returnType)
		}
		val nestedResult = boxedWrite(result.semanticValues(), restriction)
		val nestedReturningFunction = L2WriteBoxedVectorOperand(
			returningFunction.elements.map { write ->
				boxedWrite(write.semanticValues(), write.restriction())
			})
		val nestedIfReturn = edgeTo(ifReturn.targetBlock())
		val nestedIfReification = edgeTo(ifReification.targetBlock())
		val mayGenerateInPlace =
			L2ArbitraryConstantOperand(mayGenerateInPlaceLater)
		val constant: A_Function? = functionToCall.constantOrNull
		val nested = when (constant)
		{
			null -> L2_INVOKE(
				functionToCall,
				L2ReadBoxedVectorOperand(arguments),
				mayGenerateInPlace,
				nestedResult,
				nestedReturningFunction,
				nestedIfReturn,
				nestedIfReification)
			else -> L2_INVOKE_CONSTANT_FUNCTION(
				L2ConstantOperand(constant),
				L2ReadBoxedVectorOperand(arguments),
				mayGenerateInPlace,
				nestedResult,
				nestedReturningFunction,
				nestedIfReturn,
				nestedIfReification)
		}
		when
		{
			tryToGenerateSpecialPrimitiveInvocation ->
				nested.run { emitTransformedInstruction() }
			else -> +nested
		}
	}

	override fun generateRestartContinuation(
		restartArguments: List<L2ReadBoxedOperand>
	): Unit = generator.generateRestartOfTopFrame(restartArguments)
}
