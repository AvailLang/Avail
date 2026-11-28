/*
 * L2DispatchSite.kt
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
package avail.optimizer

import avail.descriptor.representation.A_Type
import avail.dispatch.DecisionStep
import avail.dispatch.LookupTree
import avail.interpreter.levelTwo.operation.L2_LOOKUP_BY_VALUES

/**
 * A method lookup whose dispatch logic is being generated, as seen by the
 * [DecisionStep]s of the method's [LookupTree].  Each step emits the tests
 * that choose among its subtrees, and sends any case it cannot decide to the
 * [slowLookup].
 *
 * An [L2_LOOKUP_BY_VALUES] presents itself this way when it expands into
 * dispatch logic during regeneration.
 */
interface L2DispatchSite
{
	/** The name of the message being dispatched, for naming blocks. */
	val quotedBundleName: String

	/** Whether this is a super call, which looks up by [superUnionType]. */
	val isSuper: Boolean

	/**
	 * Bottom for an ordinary call, but for a super call a tuple type with an
	 * element for each argument.  The lookup uses the type union of each
	 * argument's runtime type with the corresponding element of this type.
	 */
	val superUnionType: A_Type

	/**
	 * The block that performs the lookup without dispatch logic, for the
	 * cases that the generated tests leave undecided.
	 */
	val slowLookup: L2BasicBlock

	/**
	 * Answer a number not yet used in this dispatch, to distinguish the names
	 * of the blocks of its branches.
	 *
	 * @return
	 *   The next number.
	 */
	fun nextBranchNumber(): Int
}
