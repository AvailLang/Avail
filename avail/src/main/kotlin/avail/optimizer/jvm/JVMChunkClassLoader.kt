/*
 * JVMChunkClassLoader.kt
 * Copyright © 1993-2022, The Avail Foundation, LLC.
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
 *   may be used to endorse or promote products derived set this software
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
package avail.optimizer.jvm

import avail.interpreter.execution.Interpreter
import avail.interpreter.execution.Interpreter.Companion.log
import avail.interpreter.levelTwo.Chunk
import avail.interpreter.levelTwo.L2JVMChunk
import avail.optimizer.jvm.CheckedField.Companion.instanceField
import avail.utility.Strings.traceFor
import java.util.logging.Level

/**
 * A [JVMChunkClassLoader] is created for each generated [L2JVMChunk],
 * permitting dynamic loading and unloading of each `L2JVMChunk` independently.
 * The class loader holds onto zero or many [objects][Object] for usage during
 * static initialization of the generated `L2JVMChunk`; these values are
 * accessed from an [array][literals].
 *
 * @author Todd L Smith &lt;todd@availlang.org&gt;
 *
 * @constructor
 * Construct a new `JVMChunkClassLoader` that delegates to the same
 * [ClassLoader] that loaded [L2JVMChunk].
 */
class JVMChunkClassLoader : ClassLoader(L2JVMChunk::class.java.classLoader)
{
	/**
	 * The literals made available for the generated [L2JVMChunk] upon static
	 * initialization, which moves them into `private static final` fields and
	 * then clears this field.  It is `null` except while the generated class
	 * is being loaded.
	 */
	@ReferencedInGeneratedCode
	@JvmField
	var literals: Array<Any>? = null

	/**
	 * Answer an instance of a [L2JVMChunk] [implementation][Class] that is
	 * defined by the given bytes.
	 *
	 * @param chunkName
	 *   The name of the [Chunk].
	 * @param className
	 *   The class name.
	 * @param classBytes
	 *   The foundational class bytes.
	 * @param literals
	 *   The values that should be bundled into this class
	 *   [loader][JVMChunkClassLoader] for static initialization of the
	 *   generated `L2JVMChunk`.  These are accessible via the
	 *   [literals][JVMChunkClassLoader.literals] field.
	 * @param chunkParameters
	 *   The [L2JVMChunk.Parameters] to pass to the generated class's
	 *   constructor.
	 * @return
	 *   The newly constructed `L2JVMChunk` instance, or `null` if no such
	 *   instance could be constructed.
	 */
	fun newJVMChunkFrom(
		chunkName: String,
		className: String,
		classBytes: ByteArray,
		literals: Array<Any>,
		chunkParameters: L2JVMChunk.Parameters
	): L2JVMChunk?
	{
		// These need to become available now so that they are available during
		// loading of the generated class.
		this.literals = literals
		val cl = defineClass(
			className, classBytes, 0, classBytes.size)
		try
		{
			val constructor =
				cl.getConstructor(L2JVMChunk.Parameters::class.java)
			// Reflectively accessing the constructor forces the class to
			// actually load. The static initializer should have discarded the
			// literals after assignment to static final fields of the
			// generated L2JVMChunk.
			val o = constructor.newInstance(chunkParameters)
			return o as L2JVMChunk
		}
		catch (e: Throwable)
		{
			when (e)
			{
				is LinkageError,
				is ReflectiveOperationException,
				is ClassCastException ->
				{
					log(
						Interpreter.loggerDebugJVM,
						Level.SEVERE,
						"Failed to load L2JVMChunk ({0}) from Chunk ({1}): {2}",
						className,
						chunkName,
						traceFor(e))
				}
				else -> throw e
			}
		}
		return null
	}

	companion object
	{
		/** The [CheckedField] for [literals]. */
		val literalsField = instanceField(JVMChunkClassLoader::literals)
	}
}
