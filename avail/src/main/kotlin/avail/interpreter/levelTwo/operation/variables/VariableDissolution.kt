/*
 * VariableDissolution.kt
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

package avail.interpreter.levelTwo.operation.variables

import avail.descriptor.representation.A_Type.Companion.writeType
import avail.descriptor.representation.NilDescriptor.Companion.nil
import avail.descriptor.types.PrimitiveTypeDescriptor.Types.ANY
import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedOperand
import avail.interpreter.levelTwo.register.BOXED_KIND
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.L2Optimizer.GenerationMode.BySemanticValue
import avail.utility.notNullAnd

/**
 * Answer the [L2_CREATE_VARIABLE] that will create the given variable, if
 * the variable has not been created yet: its creation is still postponed in
 * the [current&#32;manifest][L2GeneratorInterface.currentManifest], so no
 * code has been handed the variable, and nothing but the instructions being
 * generated here can read or write it
 * (doc/Optimization/Level_Two/Variable_elision.md §Postponement).  Answer
 * `null` if the variable may already exist, or if semantic values are not
 * being tracked.
 *
 * @receiver
 *   The [L2GeneratorInterface] generating code.
 * @param variable
 *   The read of the variable.
 * @return
 *   The postponed [L2_CREATE_VARIABLE], or `null`.
 */
private fun L2GeneratorInterface.postponedCreationOf(
	variable: L2ReadBoxedOperand
): L2_CREATE_VARIABLE?
{
	if (mode != BySemanticValue) return null
	val semanticVariable = variable.semanticValue()
	if (currentManifest.hasLiveSemanticValue(semanticVariable, BOXED_KIND))
	{
		return null
	}
	return currentManifest.postponedInstructionFor(
		semanticVariable, BOXED_KIND) as? L2_CREATE_VARIABLE
}

/**
 * Replace the postponed [creation] of the given variable with one whose
 * initial value is [initialValueOrNil], so that the variable, when it is
 * eventually created, holds the value most recently dissolved into it.
 *
 * @receiver
 *   The [L2GeneratorInterface] generating code.
 * @param variable
 *   The read of the variable.
 * @param creation
 *   The variable's postponed [L2_CREATE_VARIABLE].
 * @param initialValueOrNil
 *   The read of the variable's new initial value, or of `nil` to leave it
 *   unassigned.
 */
private fun L2GeneratorInterface.replacePostponedCreation(
	variable: L2ReadBoxedOperand,
	creation: L2_CREATE_VARIABLE,
	initialValueOrNil: L2ReadBoxedOperand)
{
	val manifest = currentManifest
	val semanticVariable = variable.semanticValue()
	val synonym = manifest.semanticValueToSynonym(semanticVariable)
	manifest.removePostponedInstructionFor(semanticVariable, BOXED_KIND)
	manifest.recordPostponedInstruction(
		synonym.pickSemanticValue(),
		L2_CREATE_VARIABLE(
			localIndex = creation.localIndex,
			outerType = creation.outerType,
			variable = L2WriteBoxedOperand(
				creation.variable.semanticValues(),
				creation.variable.restriction()),
			initialValueOrNil = initialValueOrNil))
}

/**
 * Dissolve a read of a variable that has not been created yet, if its
 * creation's initial value says whether the read succeeds.  The variable
 * holds exactly that value, since its creation, which has absorbed every
 * write since, is still postponed.  If the initial value is assigned, the
 * read's result becomes a synonym of it and control jumps to
 * [ifReadSucceeded]; if it is `nil`, control jumps to [ifReadFailed].
 *
 * A read that may clear the variable, but need not, dissolves as a plain
 * read: the compiler clears a variable only at its last read, so nothing
 * observes that the postponed creation keeps its value.  A read that must
 * clear the variable, when it succeeds, also replaces the creation with one
 * whose initial value is `nil`, so that the variable is created unassigned
 * if it is ever created.
 *
 * @receiver
 *   The [L2GeneratorInterface] generating code.
 * @param variable
 *   The read of the variable.
 * @param extractedValue
 *   Where the read writes the variable's value.
 * @param ifReadSucceeded
 *   Where the read goes if the variable is assigned.
 * @param ifReadFailed
 *   Where the read goes if the variable is unassigned.
 * @param clears
 *   Whether a successful read must leave the variable unassigned.
 * @return
 *   `true` if the read was dissolved, or `false` if it must be emitted,
 *   which realizes the variable if it has not been created yet.
 */
internal fun L2GeneratorInterface.dissolveVariableRead(
	variable: L2ReadBoxedOperand,
	extractedValue: L2WriteBoxedOperand,
	ifReadSucceeded: L2PcOperand,
	ifReadFailed: L2PcOperand,
	clears: Boolean = false
): Boolean
{
	val creation = postponedCreationOf(variable) ?: return false
	val origin = creation.initialValueOrNil
	val originRestriction = currentManifest.restrictionFor(origin)
	when
	{
		originRestriction.containedByType(ANY()) ->
		{
			// The restriction on the origin can be far more precise than the
			// variable's read type, so keep both.
			currentManifest.agglomerateSynonym(
				extractedValue.semanticValues() + origin.semanticValue(),
				extractedValue.restriction().intersection(
					originRestriction))
			if (clears)
			{
				replacePostponedCreation(
					variable, creation, boxedConstant(nil))
			}
			jumpTo(ifReadSucceeded.targetBlock())
		}
		originRestriction.constantOrNull.notNullAnd { isNil } ->
			jumpTo(ifReadFailed.targetBlock())
		else -> return false
	}
	return true
}

/**
 * Dissolve a write of a variable that has not been created yet, by replacing
 * its postponed creation with one whose initial value is the value being
 * written, then jumping to [ifWriteSucceeded].  The variable has no reactors
 * and is not shared, since no code has been handed it, so the write could
 * only fail its type check.
 *
 * A write that checks the type, of a value not known to satisfy the
 * variable's write type, first tests the value's type.  Where the test
 * passes, the write dissolves as above.  Where it fails, so would the write,
 * leaving the variable unchanged, so control jumps to [ifWriteFailed] with
 * the creation still postponed.
 *
 * The write is not dissolved if the value is computed from the variable
 * itself, such as a closure that captures the variable being stored into
 * it, since its creation would then depend on its own result.
 *
 * @receiver
 *   The [L2GeneratorInterface] generating code.
 * @param variable
 *   The read of the variable.
 * @param valueToWrite
 *   The read of the value to write.
 * @param ifWriteSucceeded
 *   Where the write goes once it has happened.
 * @param ifWriteFailed
 *   Where the write goes if it fails.
 * @param checksType
 *   Whether the write checks that the value satisfies the variable's write
 *   type.
 * @return
 *   `true` if the write was dissolved, or `false` if it must be emitted,
 *   which realizes the variable if it has not been created yet.
 */
internal fun L2GeneratorInterface.dissolveVariableWrite(
	variable: L2ReadBoxedOperand,
	valueToWrite: L2ReadBoxedOperand,
	ifWriteSucceeded: L2PcOperand,
	ifWriteFailed: L2PcOperand,
	checksType: Boolean
): Boolean
{
	val creation = postponedCreationOf(variable) ?: return false
	val manifest = currentManifest
	if (manifest.checkDependency(valueToWrite.semanticValue(), creation))
	{
		return false
	}
	val writeType = creation.outerType.constant.writeType
	if (!checksType
		|| manifest.restrictionFor(valueToWrite).containedByType(writeType))
	{
		replacePostponedCreation(variable, creation, valueToWrite)
		jumpTo(ifWriteSucceeded.targetBlock())
		return true
	}
	val passed = createBasicBlock("value fits postponed variable")
	val failed = createBasicBlock("value does not fit postponed variable")
	jumpIfKindOfConstant(valueToWrite, writeType, passed, failed)
	startBlock(failed)
	if (currentlyReachable())
	{
		jumpTo(ifWriteFailed.targetBlock())
	}
	startBlock(passed)
	if (currentlyReachable())
	{
		// The value's restriction is narrower here, so read it afresh.
		replacePostponedCreation(
			variable, creation, readBoxed(valueToWrite.semanticValue()))
		jumpTo(ifWriteSucceeded.targetBlock())
	}
	return true
}
