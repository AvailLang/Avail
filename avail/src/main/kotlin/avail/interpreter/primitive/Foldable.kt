/*
 * Foldable.kt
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

package avail.interpreter.primitive

import avail.interpreter.primitive.Primitive.Flag.CanFold

/**
 * A [Primitive] that may be folded: run ahead of time, at compile time, on
 * constant arguments, with its result used in place of the call.  The
 * primitive must have no side effects that folding would lose, and a
 * successful fold must answer what the call would have answered, up to the
 * identity of any new object it creates.  Implementing this interface is what
 * gives a primitive the [CanFold] flag, which also lets a method whose body is
 * the primitive be declared stable in Avail.
 *
 * Being foldable says nothing about whether two calls with equal arguments
 * answer equal results.  Such a primitive is [Stable], and only a stable
 * primitive's calls may be treated as values by the optimizer.  A foldable
 * primitive that answers a new variable or a new raw function on each call,
 * such as creating a module variable or a pojo function, is foldable but not
 * stable.
 *
 * Only a [Primitive] is ever foldable, and code that needs both is written
 * with two bounds on one type parameter (see [Stable]).
 */
interface Foldable
