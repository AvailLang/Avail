/*
 * Chunk.kt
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
import avail.AvailRuntimeSupport
import avail.descriptor.fiber.FiberDescriptor
import avail.descriptor.functions.CompiledCodeDescriptor
import avail.descriptor.methods.MethodDescriptor
import avail.descriptor.pojos.PojoDescriptor
import avail.descriptor.pojos.RawPojoDescriptor.Companion.identityPojo
import avail.descriptor.representation.A_ChunkDependable
import avail.descriptor.representation.A_Continuation
import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.A_RawFunction.Companion.codeStartingLineNumber
import avail.descriptor.representation.A_RawFunction.Companion.methodName
import avail.descriptor.representation.A_RawFunction.Companion.setStartingChunkAndReoptimizationCountdown
import avail.descriptor.representation.A_RegisterDump
import avail.descriptor.representation.A_RegisterDump.Companion.freezeOffset
import avail.descriptor.representation.A_Set
import avail.descriptor.representation.A_String.Companion.asNativeString
import avail.descriptor.representation.AvailObject
import avail.descriptor.representation.NilDescriptor.Companion.nil
import avail.descriptor.sets.SetDescriptor.Companion.emptySet
import avail.interpreter.execution.Interpreter
import avail.interpreter.execution.Interpreter.Companion.log
import avail.interpreter.levelOne.L1Chunk
import avail.interpreter.levelTwo.Chunk.Generation.Companion.generations
import avail.interpreter.levelTwo.Chunk.Generation.Companion.maximumNewestGenerationSize
import avail.interpreter.levelTwo.Chunk.InvalidationReason.EVICTION
import avail.interpreter.levelTwoSimple.SimpleChunk
import avail.interpreter.levelTwoSimple.instructions.L2SimpleInstruction
import avail.optimizer.L2ControlFlowGraph
import avail.optimizer.StackReifier
import avail.optimizer.jvm.CheckedMethod
import avail.optimizer.jvm.ReferencedInGeneratedCode
import avail.performance.Statistic
import avail.performance.StatisticReport.L2_OPTIMIZATION_TIME
import avail.utility.safeWrite
import java.lang.ref.WeakReference
import java.util.ArrayDeque
import java.util.Collections.synchronizedSet
import java.util.Deque
import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.locks.ReentrantReadWriteLock
import java.util.logging.Level
import javax.annotation.concurrent.GuardedBy
import kotlin.concurrent.withLock

/**
 * A chunk is a runnable implementation of a
 * [compiled&#32;code&#32;object][CompiledCodeDescriptor].  There are three
 * kinds:
 *
 * * [L1Chunk], the single chunk that interprets any code's L1 nybblecodes,
 *   which every code starts with, and falls back to when its chunk becomes
 *   invalid.
 * * [SimpleChunk], which runs a sequence of [L2SimpleInstruction]s produced
 *   by a quick translation of the nybblecodes.
 * * [L2JVMChunk], the abstract superclass of the classes generated from an
 *   optimized [L2ControlFlowGraph], each of which runs its code as JVM
 *   bytecodes.
 *
 * An [A_RawFunction] refers to the chunk that it should run in its place.  An
 * [A_Continuation] also refers to the chunk that allows the continuation to be
 * returned into, restarted, or resumed after an interrupt.  The [Generation]
 * mechanism maintains approximate age information of chunks, in particular
 * how long it has been since a chunk was last used, so that the least recently
 * used chunks can be evicted when there are too many chunks in memory.
 *
 * A chunk also keeps track of the methods that it depends on, and the methods
 * keep track of which chunks depend on them.  New method definitions can be
 * added – or existing ones removed – only while all fiber execution is paused.
 * At this time, the chunks that depend on the changed method are marked as
 * invalid.  Each [A_RawFunction] associated (1:1) with an invalidated chunk has
 * its [A_RawFunction.startingChunk] reset to the [L1Chunk].  Existing
 * continuations may still be referring to the invalid chunk – but not Java call
 * frames, since all fibers are paused.  When resuming a continuation, its
 * chunk's validity is immediately checked, and if it's invalid, the [L1Chunk]
 * is resumed at a suitable entry point instead.
 *
 * @author Mark van Gulik &lt;mark@availlang.org&gt;
 * @author Todd L Smith &lt;todd@availlang.org&gt;
 *
 * @property offsetAfterInitialTryPrimitive
 *   The offset at which to start if the corresponding [A_RawFunction] is a
 *   primitive, and it has already been attempted and failed.  If it's not a
 *   primitive, this is the offset of the start of the code (0).
 *
 * @constructor
 * Create a new [Chunk] with the given information.
 *
 * @param contingentValues
 *   The set of [contingent&#32;values][A_ChunkDependable] on which this chunk
 *   depends.
 */
abstract class Chunk protected constructor(
	val offsetAfterInitialTryPrimitive: Int,
	contingentValues: A_Set)
{
	/**
	 * The code that this chunk runs in place of its nybblecodes.  The
	 * [L1Chunk] runs every code, so it has none of its own.
	 */
	abstract val code: A_RawFunction

	/** A descriptive (non-unique) name for this chunk. */
	abstract val name: String

	/**
	 * The set of [contingent&#32;values][A_ChunkDependable] on which this chunk
	 * depends.  If one of these changes significantly, this chunk must be
	 * invalidated, at which time this set is emptied.  A chunk that embeds
	 * this chunk's code at a call site depends on all of them as well.
	 */
	var contingentValues: A_Set = contingentValues
		private set

	/** The [WeakReference] that points to this [Chunk]. */
	@Suppress("LeakingThis")
	val weakReference = WeakReference(this)

	/**
	 * An indication of how recently this chunk has been accessed, expressed as
	 * a reference to a [Generation].
	 */
	@Volatile
	var generation: Generation? = Generation.newest

	/**
	 * A group of chunks with approximately equal most-recent access time.
	 */
	class Generation
	{
		/**
		 * The weak set of [Chunk]s in this generation.
		 */
		private val chunks = synchronizedSet(HashSet<WeakReference<Chunk>>())

		override fun toString(): String
		{
			return super.toString() + " (size=" + chunks.size + ")"
		}

		companion object
		{
			/**
			 * The [Deque] of [Generation]s.  New ones are added with
			 * [Deque.addFirst], and older ones are removed with
			 * [Deque.removeLast] (while invalidating the contained chunks).
			 */
			@GuardedBy("generationsLock")
			private val generations: Deque<Generation> = ArrayDeque()

			/** The lock for accessing the [Deque] of [Generation]s. */
			private val generationsLock = ReentrantReadWriteLock()

			/**
			 * A [Generation] that has not yet been added to the [generations]
			 * [Deque].  When this becomes fuller than approximately
			 * [maximumNewestGenerationSize], queue it and create a new one.
			 */
			@Volatile
			var newest = Generation()

			/**
			 * The maximum number of chunks to place in this generation before
			 * creating a newer one.  If the working set of chunks is larger
			 * than this, there is a risk of thrashing (invalidating and
			 * recompiling a lot of [Chunk]s), which is balanced against
			 * over-consumption of memory by chunks.
			 */
			private const val maximumNewestGenerationSize = 1_000

			/**
			 * The approximate maximum number of chunks that should exist at any
			 * time.  When there are significantly more chunks than this, the
			 * ones in the oldest generations will be invalidated.
			 */
			private const val maximumTotalChunkCount = 10_000

			/**
			 * Record a newly created chunk in the latest generation, triggering
			 * eviction of some of the least recently used chunks if necessary.
			 *
			 * @param newChunk
			 *   The new chunk to track.
			 */
			fun addNewChunk(newChunk: Chunk)
			{
				newChunk.generation = newest
				newest.chunks.add(newChunk.weakReference)
				if (newest.chunks.size > maximumNewestGenerationSize)
				{
					generationsLock.safeWrite {
						var lastGenerationToKeep = newest
						generations.addFirst(newest)
						newest = Generation()
						var liveCount = 0
						for (gen in generations)
						{
							val genSize = gen.chunks.size
							liveCount += genSize
							if (liveCount >= maximumTotalChunkCount) break
							lastGenerationToKeep = gen
						}
						// Remove the obsolete generations, gathering the chunks.
						val chunksToInvalidate =
							mutableListOf<WeakReference<Chunk>>()
						while (generations.last !== lastGenerationToKeep)
						{
							chunksToInvalidate.addAll(
								generations.removeLast().chunks)
						}
						// Remove empty generations that would otherwise be kept.
						val toKeep =
							generations.filter { it.chunks.isNotEmpty() }
						generations.clear()
						generations.addAll(toKeep)
						if (chunksToInvalidate.isNotEmpty())
						{
							// Queue a task to safely invalidate the evicted
							// chunks.  This *MUST* happen within a safe point,
							// because the validity check is performed only mhen
							// reentering a reified continuation, and entering
							// a safe point causes all fibers' continuations to
							// become fully reified.
							AvailRuntime.currentRuntime().whenSafePointDo(
								FiberDescriptor.bulkL2InvalidationPriority)
							{
								invalidationLock.withLock {
									chunksToInvalidate.forEach {
										it.get()?.invalidate(EVICTION)
									}
								}
							}
						}
					}
				}
			}

			/**
			 * Deal with the fact that the given chunk has just been invoked,
			 * resumed, restarted, or otherwise continued.  Optimize for the
			 * most common case that the chunk is already in the newest
			 * generation, but also make it reasonably quick to move it there
			 * from an older generation.
			 *
			 * @param chunk
			 *   The [Chunk] that has just been used.
			 */
			fun usedChunk(chunk: Chunk)
			{
				val theNewest = newest
				val oldGen = chunk.generation
				if (oldGen === theNewest)
				{
					// The chunk is already in the newest generation, which
					// should be the most common case by far.  Do nothing.
					return
				}
				// Move the chunk to the newest generation.  Create a newer
				// generation if it fills up.
				oldGen?.run { chunks.remove(chunk.weakReference) }
				theNewest.chunks.add(chunk.weakReference)
				chunk.generation = theNewest
				if (theNewest.chunks.size > maximumNewestGenerationSize)
				{
					generationsLock.safeWrite {
						// Now that we have the lock, make sure a new generation
						// hasn't been introduced by some other thread.
						if (theNewest == newest)
						{
							generations.add(newest)
							newest = Generation()
							// Even though simply using a chunk doesn't exert
							// any cache pressure, we might accumulate a bunch
							// of empty generations that simply take up space.
							// Be generous and only bother scanning if there are
							// so many generations that there's definitely at
							// least one empty one.
							if (generations.size > maximumTotalChunkCount)
							{
								generations.removeIf { it.chunks.isEmpty() }
							}
						}
					}
				}
			}

			/**
			 * A [Chunk] has been invalidated.  Remove it from its generation.
			 *
			 * @param chunk
			 *   The invalidated [Chunk] to remove from its generation.
			 */
			fun removeInvalidatedChunk(chunk: Chunk)
			{
				chunk.generation?.let {
					it.chunks.remove(chunk.weakReference)
					chunk.generation = null
				}
			}
		}
	}

	/**
	 * A flag indicating whether this chunk is valid or if it has been
	 * invalidated by the addition or removal of a method signature.  It doesn't
	 * have to be `volatile`, since it can only be set when Avail code
	 * execution is temporarily suspended in all fibers, which involves
	 * synchronization (and therefore memory coherence) before it can start
	 * running again.
	 */
	var isValid = true
		private set

	/**
	 * Answer the Avail [pojo][PojoDescriptor] associated with this chunk.
	 */
	@Suppress("LeakingThis")
	val chunkPojo: AvailObject = identityPojo(this).makeShared()

	override fun toString(): String = buildString {
		if (!isValid)
		{
			append("[INVALID] ")
		}
		append(
			String.format("Chunk #%08x", System.identityHashCode(this@Chunk)))
		append(" for ${code.methodName}")
	}

	/**
	 * Run this chunk to completion.  Note that a [reification][StackReifier]
	 * request may cut this short.  For an initial invocation, the
	 * [Interpreter.argsBuffer] will have been set up for the call.  For a
	 * return into this continuation, the offset will refer to code that will
	 * rebuild the register set from the top reified continuation, using the
	 * [Interpreter.getLatestResult].  For resuming the continuation, the
	 * offset will point to code that also rebuilds the register set from the
	 * top reified continuation, but it won't expect a return value.  These
	 * re-entry points should perform validity checks on the chunk, allowing an
	 * orderly off-ramp into the [L1Chunk] (which simply interprets the L1
	 * nybblecodes).
	 *
	 * @param interpreter
	 *   An interpreter that is appropriately set up to execute the receiver.
	 * @param offset
	 *   The offset at which to begin execution.
	 * @return
	 *   The returned value if returning normally, otherwise `null` to indicate
	 *   the [Interpreter.currentReifier] has been set for reification.
	 */
	@ReferencedInGeneratedCode
	abstract fun runChunk(interpreter: Interpreter, offset: Int): AvailObject?

	/**
	 * The given mutable [continuation][A_Continuation], created by this chunk,
	 * is about to become immutable or shared, or to resume after this chunk
	 * was invalidated, so it will continue in the [L1Chunk].  Create the local
	 * variables whose creation the chunk postponed past the continuation's
	 * creation, and write them into the continuation's frame slots, which hold
	 * [nil] until then.  Then build the frames of the calls that were inlined
	 * around the continuation, and slide them beneath it.  The continuation's
	 * register dump says where to start, as its [A_RegisterDump.freezeOffset],
	 * and holds the values all of this needs.  A freeze offset of -1 means
	 * there is nothing to do.
	 *
	 * This runs without an [Interpreter], since a continuation can become
	 * immutable or shared on any thread.  Only a chunk with freeze subgraphs
	 * has anything to do here, so the default does nothing.  See
	 * doc/Optimization/Level_Two/Variable_elision.md §Freezing.The freeze
	 * method.
	 *
	 * @param continuation
	 *   The mutable continuation whose elided variables should be created.
	 */
	@ReferencedInGeneratedCode
	open fun freeze(continuation: AvailObject) = Unit

	/**
	 * Called just before running this chunk.  This gives the opportunity for
	 * logging the chunk execution.
	 *
	 * @param offset
	 *   The L2 offset at which we're about to start or continue running this
	 *   chunk.
	 */
	fun beforeRunChunk(offset: Int)
	{
		if (Interpreter.debugL2)
		{
			log(
				Interpreter.loggerDebugL2,
				Level.INFO,
				"Running chunk {0} at offset {1}.",
				name,
				offset)
		}
	}

	/**
	 * An enumeration of reasons why a chunk might be invalidated.
	 *
	 * @constructor
	 *
	 * @property countdownToNextOptimization
	 *   The number of invocations that must happen after this invalidation
	 *   before the code will be optimized into another chunk.
	 */
	enum class InvalidationReason constructor(
		val countdownToNextOptimization: Long)
	{
		/**
		 * The chunk is being invalidated because a method it depends on has
		 * changed.
		 */
		DEPENDENCY_CHANGED(200L),

		/**
		 * The chunk is being invalidated due to it being evicted due to too
		 * many chunks being in existence.
		 */
		EVICTION(20_000L),

		/** The chunk is being invalidated to collect code coverage stats. */
		CODE_COVERAGE(200L)

		;

		/**
		 * [Statistic] for tracking the cost of invalidating [SimpleChunk]s
		 * due to this reason.
		 */
		val statisticForL2Simple = Statistic(
			L2_OPTIMIZATION_TIME, "(invalidate L2Simple from $name)")

		/**
		 * [Statistic] for tracking the cost of invalidating [L2JVMChunk]s
		 * due to this reason.
		 */
		val statisticForL2 = Statistic(
			L2_OPTIMIZATION_TIME, "(invalidate L2 from $name)")
	}

	/**
	 * Something that this chunk depended on has changed.  This must have been
	 * because it was optimized in a way that relied on some aspect of the
	 * available definitions (e.g., monomorphic inlining), so we need to
	 * invalidate the chunk now, so that an attempt to invoke it or return into
	 * it will be detected and converted into using the [L1Chunk].  Also remove
	 * this chunk from the contingent set of each object on which it was
	 * depending.
	 *
	 * This can only happen when L2 execution is suspended, due to a method
	 * changing (TODO`MvG` - we'll have to consider dependent nearly-constant
	 * variables changing at some point).  The [invalidationLock] must be
	 * acquired by the caller to ensure safe manipulation of the dependency
	 * information.
	 *
	 * Note that all we do here is clear the valid flag and update the
	 * dependency information.  It's up to any re-entry points within this
	 * optimized code to determine that invalidation has happened,
	 * using the default chunk.
	 *
	 * @param reason
	 *   The [InvalidationReason] that indicates why this invalidation is
	 *   happening.
	 */
	fun invalidate(reason: InvalidationReason)
	{
		val before = AvailRuntimeSupport.captureNanos()
		assert(invalidationLock.isHeldByCurrentThread)
		AvailRuntime.currentRuntime().assertInSafePoint()
		assert(this !== L1Chunk)
		isValid = false
		val contingents: A_Set = contingentValues.makeImmutable()
		contingentValues = emptySet
		for (value in contingents)
		{
			value.removeDependentChunk(this)
		}
		code.setStartingChunkAndReoptimizationCountdown(
			L1Chunk, reason.countdownToNextOptimization)
		Generation.removeInvalidatedChunk(this)
		val after = AvailRuntimeSupport.captureNanos()
		// Use interpreter #0, since the invalidationLock prevents concurrent
		// updates.
		val stat = when (this)
		{
			is SimpleChunk -> reason.statisticForL2Simple
			else -> reason.statisticForL2
		}
		stat.record(after - before, 0)
	}

	companion object
	{
		/**
		 * Answer a descriptive (non-unique) name for a chunk that runs the
		 * specified [function][A_RawFunction].
		 *
		 * @param code
		 *   The code that the chunk runs.
		 * @return
		 *   The effective name of the chunk.
		 */
		fun name(code: A_RawFunction): String = buildString {
			val line = code.codeStartingLineNumber
			if (line != 0)
			{
				val lineString = line.toString()
				// Zero-pad to at least 5 digits.
				repeat(5 - lineString.length) { append('0') }
				append(lineString)
				append("-")
			}
			append(code.methodName.asNativeString())
		}

		/** The checked instance method for [runChunk]. */
		val runChunkMethod = CheckedMethod.instanceMethod(
			Chunk::runChunk,
			Interpreter::class.java,
			Int::class.javaPrimitiveType!!)

		/**
		 * Each time an [A_RawFunction] is found to be the running code for some
		 * interpreter during periodic polling, atomically decrease its
		 * countdown by this amount, avoiding going below one (`1`).
		 *
		 * This temporal signal is more effective at deciding what to optimize
		 * than just counting the number of times the code is called.
		 */
		const val decrementForPolledActiveCode: Long = 100

		/**
		 * The [lock][ReentrantLock] that protects invalidation of chunks due to
		 * [method][MethodDescriptor] changes from interfering with each other.
		 * The alternative to a global lock seems to imply deadlock conditions.
		 */
		val invalidationLock = ReentrantLock()
	}
}
