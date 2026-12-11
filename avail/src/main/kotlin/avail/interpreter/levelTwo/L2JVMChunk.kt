/*
 * L2JVMChunk.kt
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
package avail.interpreter.levelTwo

import avail.AvailRuntime
import avail.builder.ModuleName
import avail.builder.UnresolvedDependencyException
import avail.descriptor.functions.CompiledCodeDescriptor
import avail.descriptor.methods.MethodDescriptor
import avail.descriptor.representation.A_ChunkDependable
import avail.descriptor.representation.A_Module.Companion.moduleNameNative
import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.A_RawFunction.Companion.module
import avail.descriptor.representation.A_Set
import avail.descriptor.representation.AvailObject
import avail.interpreter.JavaLibrary.int
import avail.interpreter.execution.Interpreter
import avail.interpreter.levelTwo.operation.L2_DECREMENT_COUNTER_AND_REOPTIMIZE_ON_ZERO
import avail.interpreter.levelTwo.operation.L2_LOOKUP_BY_VALUES
import avail.optimizer.L2ControlFlowGraph
import avail.optimizer.OptimizationLevel
import avail.optimizer.OptimizationPhase
import avail.optimizer.jvm.CheckedConstructor
import avail.optimizer.jvm.CheckedField
import avail.optimizer.jvm.CheckedField.Companion.staticField
import avail.optimizer.jvm.CheckedMethod
import avail.optimizer.jvm.CheckedMethod.Companion.staticMethod
import avail.optimizer.jvm.JVMChunkClassLoader
import avail.optimizer.jvm.JVMChunkL1Source
import avail.optimizer.jvm.JVMChunkL2Source
import avail.optimizer.jvm.JVMTranslator
import avail.optimizer.jvm.ReferencedInGeneratedCode
import avail.optimizer.reoptimizer.EmbeddableCallSite
import avail.optimizer.reoptimizer.L2Inliner
import java.lang.ref.SoftReference
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Paths
import java.util.Collections.synchronizedMap
import java.util.WeakHashMap

/**
 * An [L2JVMChunk] is a [Chunk] whose code runs as JVM bytecodes.  This class
 * is abstract; a [JVMTranslator] translates the optimized
 * [L2ControlFlowGraph] of an [A_RawFunction] into a final subclass of it,
 * whose generated [runChunk] (and, when the graph has freeze subgraphs,
 * [freeze]) runs the code.  Each generated class has its own
 * [JVMChunkClassLoader], which supplies the constants that its static
 * initializer stores in `static final` fields, and the class has exactly one
 * instance.
 *
 * The chunk keeps neither its instructions nor its final graph, which are
 * needed only to generate its class.  It keeps the graph that callers'
 * optimizations embed, its [inlinableGraph], only softly.
 *
 * @author Todd L Smith &lt;todd@availlang.org&gt;
 * @author Mark van Gulik &lt;mark@availlang.org&gt;
 *
 * @constructor
 * Create the chunk from the given [Parameters].  Only a generated subclass's
 * constructor invokes this.
 *
 * @param parameters
 *   The [Parameters] that describe the chunk.
 */
abstract class L2JVMChunk
@ReferencedInGeneratedCode
constructor(
	parameters: Parameters
) : Chunk(
	parameters.offsetAfterInitialTryPrimitive,
	parameters.contingentValues)
{
	/**
	 * Everything that describes an [L2JVMChunk] except its generated code,
	 * gathered so that each generated subclass's constructor takes a single
	 * argument, whatever the chunk comes to hold.
	 *
	 * @property code
	 *   The code that was translated.
	 * @property offsetAfterInitialTryPrimitive
	 *   The offset at which to begin if the code is primitive and its
	 *   primitive has already been attempted and failed.
	 * @property inlinableGraph
	 *   The [L2ControlFlowGraph] as it stood at
	 *   [OptimizationPhase.CAPTURE_INLINABLE_GRAPH], in SSA form and keyed by
	 *   semantic value, for [L2Inliner] to embed at a call site in another
	 *   chunk, or `null` if none was captured.
	 * @property optimizationLevel
	 *   The [OptimizationLevel] at which the chunk was translated.
	 * @property embeddingDepth
	 *   How deeply callees are embedded one inside another in the chunk.
	 * @property instructionCount
	 *   The number of [L2Instruction]s from which the chunk's JVM code was
	 *   generated.
	 * @property runChunkBytecodeSize
	 *   The size in bytes of the bytecode of the chunk's generated
	 *   [runChunk] method.
	 * @property contingentValues
	 *   The set of [contingent&#32;values][A_ChunkDependable] on which the
	 *   chunk depends.
	 *
	 * @constructor
	 * Gather the given information.
	 */
	class Parameters(
		val code: A_RawFunction,
		val offsetAfterInitialTryPrimitive: Int,
		val inlinableGraph: L2ControlFlowGraph?,
		val optimizationLevel: OptimizationLevel,
		val embeddingDepth: Int,
		val instructionCount: Int,
		val runChunkBytecodeSize: Int,
		val contingentValues: A_Set)

	final override val code = parameters.code

	final override val name = name(code)

	/**
	 * The [OptimizationLevel] at which this chunk was translated, which says
	 * how to [reoptimize][OptimizationLevel.optimize] its code.  The chunk's
	 * own [L2_DECREMENT_COUNTER_AND_REOPTIMIZE_ON_ZERO] carries the same
	 * level, but a chunk whose code has been embedded elsewhere may need
	 * reoptimizing without being run (see
	 * [L2_LOOKUP_BY_VALUES.inlinedChunksPath]).
	 */
	val optimizationLevel = parameters.optimizationLevel

	/**
	 * How deeply callees are embedded one inside another in this chunk: zero
	 * if it embeds none, and otherwise one more than the deepest
	 * `embeddingDepth` of the chunks whose graphs it embedded.  [L2Inliner]
	 * bounds it.
	 */
	val embeddingDepth = parameters.embeddingDepth

	/**
	 * The number of [L2Instruction]s from which this chunk's JVM code was
	 * generated.  [EmbeddableCallSite.embed] uses it to estimate how much
	 * embedding this chunk's code elsewhere adds to the chunk being
	 * generated.
	 */
	val instructionCount = parameters.instructionCount

	/**
	 * The size in bytes of the bytecode of this chunk's generated [runChunk]
	 * method, as measured when the class was generated.  It is a more direct
	 * measure than [instructionCount] of how close the method is to the
	 * JVM's limit on the size of a method, and of what embedding this
	 * chunk's code elsewhere costs.
	 */
	val runChunkBytecodeSize = parameters.runChunkBytecodeSize

	/**
	 * The [SoftReference] that holds the [inlinableGraph], so that memory
	 * pressure can reclaim it.
	 */
	private val inlinableGraphReference =
		SoftReference(parameters.inlinableGraph)

	/**
	 * The [L2ControlFlowGraph] as it stood at
	 * [OptimizationPhase.CAPTURE_INLINABLE_GRAPH], in SSA form and keyed by
	 * semantic value, for [L2Inliner] to embed at a call site in another
	 * chunk.  It is `null` if none was captured, or if memory pressure has
	 * since reclaimed it, in which case this chunk's code is not embedded.
	 */
	val inlinableGraph: L2ControlFlowGraph?
		get() = inlinableGraphReference.get()

	/**
	 * The L1 source code, if any is available; `null` otherwise.  Primarily
	 * intended for debugging.
	 */
	@Suppress("unused")
	val l1Source: String?
		get() = try
		{
			val m = javaClass.getMethod(
				Chunk::runChunk.name,
				Interpreter::class.java)
			val an = m.getAnnotation(JVMChunkL1Source::class.java)
			val bytes = Files.readAllBytes(Paths.get(an.sourcePath))
			val buffer =
				StandardCharsets.UTF_8.decode(ByteBuffer.wrap(bytes))
			buffer.toString()
		}
		catch (e: Throwable)
		{
			null
		}

	/**
	 * The L2 source code, if any is available; `null` otherwise.  Primarily
	 * intended for debugging.
	 */
	@Suppress("unused")
	val l2Source: String?
		get() = try
		{
			val m = javaClass.getMethod(
				Chunk::runChunk.name,
				Interpreter::class.java)
			val an = m.getAnnotation(JVMChunkL2Source::class.java)
			val bytes = Files.readAllBytes(Paths.get(an.sourcePath))
			val buffer =
				StandardCharsets.UTF_8.decode(ByteBuffer.wrap(bytes))
			buffer.toString()
		}
		catch (e: Throwable)
		{
			null
		}

	companion object
	{
		/** The [CheckedConstructor] for the constructor. */
		val chunkConstructor: CheckedConstructor =
			CheckedConstructor.constructorMethod(
				L2JVMChunk::class.java,
				Parameters::class.java)

		/**
		 * Whether to remember the final [L2ControlFlowGraph] of each new
		 * chunk, for [finalGraphOf] to answer.  Chunks never hold their final
		 * graphs themselves, since only their generation needs them.  Tests
		 * that inspect the optimized code set this.
		 */
		@Volatile
		var retainFinalGraphs = false

		/**
		 * The final [L2ControlFlowGraph] of each chunk created while
		 * [retainFinalGraphs] was set, held only as long as the chunk is.
		 */
		private val finalGraphs =
			synchronizedMap(WeakHashMap<L2JVMChunk, L2ControlFlowGraph>())

		/**
		 * Answer the final [L2ControlFlowGraph] from which the given chunk was
		 * generated, if it was created while [retainFinalGraphs] was set.
		 *
		 * @param chunk
		 *   The chunk.
		 * @return
		 *   The chunk's final graph, or `null` if it was not retained.
		 */
		fun finalGraphOf(chunk: L2JVMChunk): L2ControlFlowGraph? =
			finalGraphs[chunk]

		/**
		 * Allocate and set up a new [L2JVMChunk] with the given information,
		 * by generating and instantiating its class, then registering it with
		 * each of its contingent values and with the newest [Generation].
		 *
		 * @param code
		 *   The [code][CompiledCodeDescriptor] for which to use the new chunk.
		 * @param offsetAfterInitialTryPrimitive
		 *   The offset into the instructions at which to begin if the code
		 *   was primitive and that primitive has already been attempted and
		 *   failed.
		 * @param instructions
		 *   The [L2Instruction]s to translate, in order.
		 * @param controlFlowGraph
		 *   The optimized, non-SSA [L2ControlFlowGraph] from which the
		 *   instructions came.
		 * @param inlinableGraph
		 *   The SSA [L2ControlFlowGraph] for [L2Inliner] to embed at call
		 *   sites in other chunks, or `null` if this chunk's code should not be
		 *   inlined.
		 * @param optimizationLevel
		 *   The [OptimizationLevel] at which the chunk was translated.
		 * @param embeddingDepth
		 *   How deeply callees are embedded one inside another in the chunk.
		 * @param trackBranches
		 *   Whether to emit bytecodes that track directions taken by branches.
		 * @param contingentValues
		 *   A [Set] of [methods][MethodDescriptor] on which the chunk depends.
		 * @return
		 *   The new chunk.
		 */
		fun allocate(
			code: A_RawFunction,
			offsetAfterInitialTryPrimitive: Int,
			instructions: List<L2Instruction>,
			controlFlowGraph: L2ControlFlowGraph,
			inlinableGraph: L2ControlFlowGraph?,
			optimizationLevel: OptimizationLevel,
			embeddingDepth: Int,
			trackBranches: Boolean,
			contingentValues: A_Set
		): L2JVMChunk
		{
			assert(offsetAfterInitialTryPrimitive >= 0)
			var sourceFileName: String? = null
			val module = code.module
			if (module.notNil)
			{
				try
				{
					val resolved =
						AvailRuntime.currentRuntime().moduleNameResolver
							.resolve(
								ModuleName(module.moduleNameNative),
								null)
					sourceFileName =
						resolved.resolverReference.uri.toString()
				}
				catch (e: UnresolvedDependencyException)
				{
					// Maybe the file was deleted.  Play nice.
				}
			}
			val jvmTranslator = JVMTranslator(
				code,
				name(code),
				sourceFileName,
				controlFlowGraph,
				instructions,
				trackBranches)
			jvmTranslator.translate()
			val chunk = jvmTranslator.instantiate(
				Parameters(
					code,
					offsetAfterInitialTryPrimitive,
					inlinableGraph,
					optimizationLevel,
					embeddingDepth,
					instructions.size,
					jvmTranslator.runChunkBytecodeSize,
					contingentValues))
			if (retainFinalGraphs)
			{
				finalGraphs[chunk] = controlFlowGraph
			}
			for (value in contingentValues)
			{
				value.addDependentChunk(chunk)
			}
			Generation.addNewChunk(chunk)
			return chunk
		}

		/** An empty `long` array. */
		@ReferencedInGeneratedCode
		@JvmField
		val noLongs = LongArray(0)

		/** Access to the field [noLongs]. */
		val noLongsField = staticField(::noLongs)

		/** An empty [AvailObject] array. */
		@ReferencedInGeneratedCode
		@JvmField
		val noObjects = arrayOf<AvailObject>()

		/** Access to the field [noObjects]. */
		val noObjectsField: CheckedField = staticField(::noObjects)

		/** Create an array containing one [AvailObject]. */
		@ReferencedInGeneratedCode
		@JvmStatic
		fun createObjectArray1(
			value1: AvailObject
		): Array<AvailObject> =
			arrayOf(value1)

		/** The [CheckedMethod] for [createObjectArray1]. */
		val createObjectArray1Method = staticMethod(
			::createObjectArray1,
			AvailObject::class.java)

		/** Create an array containing 2 [AvailObject]s. */
		@ReferencedInGeneratedCode
		@JvmStatic
		fun createObjectArray2(
			value1: AvailObject,
			value2: AvailObject
		): Array<AvailObject> =
			arrayOf(value1, value2)

		/** The [CheckedMethod] for [createObjectArray2]. */
		val createObjectArray2Method = staticMethod(
			::createObjectArray2,
			AvailObject::class.java,
			AvailObject::class.java)

		/** Create an array containing 3 [AvailObject]s. */
		@ReferencedInGeneratedCode
		@JvmStatic
		fun createObjectArray3(
			value1: AvailObject,
			value2: AvailObject,
			value3: AvailObject
		): Array<AvailObject> =
			arrayOf(value1, value2, value3)

		/** The [CheckedMethod] for [createObjectArray3]. */
		val createObjectArray3Method = staticMethod(
			::createObjectArray3,
			AvailObject::class.java,
			AvailObject::class.java,
			AvailObject::class.java)

		/** Create an array containing 4 [AvailObject]s. */
		@ReferencedInGeneratedCode
		@JvmStatic
		fun createObjectArray4(
			value1: AvailObject,
			value2: AvailObject,
			value3: AvailObject,
			value4: AvailObject
		): Array<AvailObject> =
			arrayOf(value1, value2, value3, value4)

		/** The [CheckedMethod] for [createObjectArray4]. */
		val createObjectArray4Method = staticMethod(
			::createObjectArray4,
			AvailObject::class.java,
			AvailObject::class.java,
			AvailObject::class.java,
			AvailObject::class.java)

		/** Create an array containing 5 [AvailObject]s. */
		@ReferencedInGeneratedCode
		@JvmStatic
		fun createObjectArray5(
			value1: AvailObject,
			value2: AvailObject,
			value3: AvailObject,
			value4: AvailObject,
			value5: AvailObject
		): Array<AvailObject> =
			arrayOf(value1, value2, value3, value4, value5)

		/** The [CheckedMethod] for [createObjectArray5]. */
		val createObjectArray5Method = staticMethod(
			::createObjectArray5,
			AvailObject::class.java,
			AvailObject::class.java,
			AvailObject::class.java,
			AvailObject::class.java,
			AvailObject::class.java)

		/**
		 * Throw a [RuntimeException] on account of a bad offset into the
		 * calling chunk's [runChunk][runChunk].  Since the JVM doesn't have a
		 * way to indicate a call site always throws, we pretend to return the
		 * exception that the caller pretends to throw, even though it can
		 * never actually get to that code.
		 *
		 * @param offset
		 *   The illegal offset into the caller.
		 * @return
		 *   Pretends to return a [RuntimeException], but actually throws it
		 *   instead.  This is for the convenience of the caller.
		 */
		@ReferencedInGeneratedCode
		@JvmStatic
		fun badOffset(offset: Int): RuntimeException
		{
			throw RuntimeException("bad offset $offset")
		}

		/** The [CheckedMethod] for [badOffset]. */
		val badOffsetMethod = staticMethod(::badOffset, int)
	}
}
