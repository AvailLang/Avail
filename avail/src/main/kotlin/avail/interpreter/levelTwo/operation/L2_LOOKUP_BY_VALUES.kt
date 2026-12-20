/*
 * L2_LOOKUP_BY_VALUES.kt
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

import avail.descriptor.functions.CompiledCodeDescriptor.Companion.decrementCountdownToReoptimize
import avail.descriptor.representation.A_Atom.Companion.atomName
import avail.descriptor.representation.A_Bundle
import avail.descriptor.representation.A_Bundle.Companion.bundleMethod
import avail.descriptor.representation.A_Bundle.Companion.message
import avail.descriptor.representation.A_Definition
import avail.descriptor.representation.A_Function
import avail.descriptor.representation.A_Method
import avail.descriptor.representation.A_Method.Companion.definitionsTuple
import avail.descriptor.representation.A_Method.Companion.lookupByTypesFromTuple
import avail.descriptor.representation.A_Method.Companion.lookupByValuesFromList
import avail.descriptor.representation.A_Method.Companion.testingTree
import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.A_RawFunction.Companion.addReoptimizationPressure
import avail.descriptor.representation.A_RawFunction.Companion.lookupStat
import avail.descriptor.representation.A_RawFunction.Companion.reoptimizationCountdown
import avail.descriptor.representation.A_RawFunction.Companion.startingChunk
import avail.descriptor.representation.A_Sendable.Companion.bodyBlock
import avail.descriptor.representation.A_Sendable.Companion.bodySignature
import avail.descriptor.representation.A_Sendable.Companion.isMethodDefinition
import avail.descriptor.representation.A_String.Companion.asNativeString
import avail.descriptor.representation.A_Tuple.Companion.tupleAt
import avail.descriptor.representation.A_Tuple.Companion.tupleSize
import avail.descriptor.representation.A_Type
import avail.descriptor.representation.A_Type.Companion.argsTupleType
import avail.descriptor.representation.A_Type.Companion.couldEverBeInvokedWith
import avail.descriptor.representation.A_Type.Companion.instances
import avail.descriptor.representation.A_Type.Companion.typeAtIndex
import avail.descriptor.representation.A_Type.Companion.typeUnion
import avail.descriptor.representation.AvailObject
import avail.descriptor.sets.SetDescriptor.Companion.set
import avail.descriptor.sets.SetDescriptor.Companion.toSet
import avail.descriptor.tuples.ObjectTupleDescriptor.Companion.tupleFromList
import avail.descriptor.types.AbstractEnumerationTypeDescriptor.Companion.enumerationWith
import avail.descriptor.types.BottomTypeDescriptor.Companion.bottom
import avail.dispatch.DecisionStep
import avail.dispatch.InternalLookupTree
import avail.dispatch.LeafLookupTree
import avail.exceptions.AvailErrorCode.E_ABSTRACT_METHOD_DEFINITION
import avail.exceptions.AvailErrorCode.E_AMBIGUOUS_METHOD_DEFINITION
import avail.exceptions.AvailErrorCode.E_FORWARD_METHOD_DEFINITION
import avail.exceptions.AvailErrorCode.E_NO_METHOD
import avail.exceptions.AvailErrorCode.E_NO_METHOD_DEFINITION
import avail.exceptions.MethodDefinitionException
import avail.interpreter.execution.Interpreter
import avail.interpreter.execution.Interpreter.Companion.log
import avail.interpreter.levelTwo.Chunk
import avail.interpreter.levelTwo.L2JVMChunk
import avail.interpreter.levelTwo.L2NamedOperandType.Purpose.FAILURE
import avail.interpreter.levelTwo.L2NamedOperandType.Purpose.SUCCESS
import avail.interpreter.levelTwo.On
import avail.interpreter.levelTwo.operand.L2ArbitraryConstantOperand
import avail.interpreter.levelTwo.operand.L2ConstantOperand
import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedVectorOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedOperand
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operation.L2_LOOKUP_BY_VALUES.LookupKind.MegamorphicFallback
import avail.optimizer.L2BasicBlock
import avail.optimizer.L2DispatchSite
import avail.optimizer.L2Generator.Companion.edgeTo
import avail.optimizer.L2Generator.Companion.maxPolymorphismToInlineDispatch
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.L2SplitCondition
import avail.optimizer.OptimizationLevel.Companion.slowLookupPressure
import avail.optimizer.PostPhiData
import avail.optimizer.jvm.CheckedMethod
import avail.optimizer.jvm.CheckedMethod.Companion.staticMethod
import avail.optimizer.jvm.JVMTranslator
import avail.optimizer.jvm.ReferencedInGeneratedCode
import avail.optimizer.manifest.L2ValueManifest
import avail.optimizer.reoptimizer.L2Inliner
import avail.optimizer.values.L2SemanticLookup
import avail.optimizer.values.L2SemanticValue
import avail.utility.cast
import java.lang.ref.WeakReference
import java.util.logging.Level
import org.objectweb.asm.Label
import org.objectweb.asm.Opcodes

/**
 * Look up the method to invoke. Use the provided vector of arguments to
 * perform a polymorphic lookup. Write the resulting function into the
 * specified destination register. If the lookup fails, then branch to
 * [ifLookupFailed].
 *
 * The Level One translation of a send produces this slow lookup, followed by
 * a single [L2_INVOKE] of the function it finds.  When the graph is
 * regenerated, the lookup may expand into *dispatch logic*: the type tests of
 * the method's [testingTree][A_Method.testingTree], each path of which
 * either determines the definition, writing its body function into
 * [lookedUpFunction] as a constant, or falls back to a slow lookup for the
 * cases the tree has not yet been expanded to decide.  It expands when code
 * splitting finds a wish downstream for the looked-up function to be known
 * exactly (see [conditionsSatisfiableByExpansion]), so that the same
 * regeneration splits the invoke into one call of each constant function.
 * It also expands whenever only one definition can be found, since that
 * splits nothing.
 *
 * @constructor
 * Build the instruction.
 *
 * @property messageBundle
 *   The [A_Bundle] in which to look up a method definition.
 * @property arguments
 *   The arguments supplied ot the lookup site.
 * @property kind
 *   The [LookupKind] of this lookup, which says whether it can still expand
 *   into dispatch logic, and whether its successful lookups charge
 *   reoptimization (see [addReoptimizationPressure]).
 * @property inlinedChunksPath
 *   The chunks whose code was embedded, one inside the next, to bring this
 *   lookup into the chunk containing it, innermost first.  It is empty when
 *   the lookup was generated for the containing chunk's own code.  When
 *   [L2Inliner] embeds a callee's chunk, each lookup it copies from that
 *   chunk's graph gets this path with the callee's chunk appended.  A
 *   charging lookup that falls back charges the running chunk's code, as
 *   always, but also each chunk on this path, since that chunk's graph is
 *   where the dispatch that missed came from.  Those chunks may never run
 *   themselves, being embedded wherever they are called, so their code is
 *   reoptimized right here if this lookup's charge brings its countdown to
 *   zero.  Reoptimizing the innermost first lets each outer chunk embed the
 *   new graph of the chunk inside it.  The chunks are weakly held, and one
 *   that is no longer valid, or no longer its code's
 *   [startingChunk][A_RawFunction.startingChunk], is skipped, since its code
 *   has already been translated again.
 * @property lookedUpFunction
 *   Where to write the looked up function if successful.  For a send, this
 *   writes the call site's [L2SemanticLookup], which the send's [L2_INVOKE]
 *   reads.
 * @property ifLookupSucceeded
 *   Where to jump if successful.
 * @property ifLookupFailed
 *   Where to jump if the lookup was unsuccessful.
 *
 * @author Mark van Gulik &lt;mark@availlang.org&gt;
 * @author Todd L Smith &lt;todd@availlang.org&gt;
 */
class L2_LOOKUP_BY_VALUES
constructor(
	var messageBundle: L2ConstantOperand,
	var arguments: L2ReadBoxedVectorOperand,
	var kind: L2ArbitraryConstantOperand<LookupKind>,
	var inlinedChunksPath:
		L2ArbitraryConstantOperand<Array<WeakReference<Chunk>>>,
	@On(SUCCESS) var lookedUpFunction: L2WriteBoxedOperand,
	@On(SUCCESS) var ifLookupSucceeded: L2PcOperand,
	@On(FAILURE) var ifLookupFailed: L2PcOperand
) : L2ControlFlowInstruction()
{
	override val hasSideEffect get() = true

	/**
	 * A lookup that falls back is charged to the callee's chunk as well,
	 * since its graph is where the dispatch came from.
	 */
	override fun embedIn(inliner: L2Inliner)
	{
		inliner.embedTranslated(sourceCopyInlinedFrom(inliner.calleeChunk))
	}

	/**
	 * If the lookup must fail, jump to [ifLookupFailed], which needs nothing
	 * written.  Nothing else finds the function, so a lookup that can't fail
	 * keeps its failure edge, leading nowhere, along with its [kind].
	 */
	override fun L2GeneratorInterface.emitWithoutImpossibleEdges(
		impossible: List<L2PcOperand>)
	{
		if (ifLookupSucceeded in impossible)
		{
			jumpTo(ifLookupFailed.targetBlock())
			return
		}
		emitWithUnreachableEdges(impossible)
	}

	override fun instructionWasAdded(
		manifest: L2ValueManifest)
	{
		super.instructionWasAdded(manifest)

		// If the lookup succeeds, the functionReg will be set, and we can also
		// conclude that the arguments satisfied at least one of the found
		// function types.
		val successManifest = ifLookupSucceeded.manifest()
		successManifest.setRestriction(
			lookedUpFunction.pickSemanticValue(),
			lookedUpFunction.restriction())
		// The function type should be an enumeration, so we know that each
		// argument satisfied at least one of the functions' corresponding
		// argument types.
		val arguments = arguments.elements
		val functionType = lookedUpFunction.restriction().type
		if (functionType.isEnumeration)
		{
			val numArgs = arguments.size
			val functions: Set<A_Function> = toSet(functionType.instances)
			val argumentTupleUnionType =
				functions.fold(bottom) { union, function ->
					union.typeUnion(
						function.code().functionType().argsTupleType)
				}
			for (i in 1 .. numArgs)
			{
				val argumentUnion = argumentTupleUnionType.typeAtIndex(i)
				val argument = arguments[i - 1]
				val semanticValue = argument.semanticValue()
				val intersection =
					successManifest.restrictionFor(semanticValue)
						.intersectionWithType(argumentUnion)
				if (intersection.isImpossible)
				{
					// We just discovered statically that the lookup can't
					// actually succeed.  Simply don't strengthen the argument,
					// and continue generating code that's not really reachable.
				}
				else if (!argument.isConstantRead)
				{
					successManifest.setRestriction(semanticValue, intersection)
				}
			}
			// If only one argument wasn't strongly typed enough to prove
			// statically, we could subtract the functions' argument types from
			// that argument register's restriction.  We won't bother here,
			// since this is the failed slow lookup case.
		}
	}

	/**
	 * The fallback of dispatch logic is cold, since it is reached only for
	 * the cases the dispatch leaves undecided.  The dispatch itself, and a
	 * lookup that has not expanded, are not, since code that leads only to
	 * such a lookup would then be cold too, and raise no wishes.
	 */
	override val isCold: Boolean get() = kind.constant.isDispatchFallback

	/** Lookups must not clobber the arguments. */
	override val readsThatMightDestroy: List<L2ReadBoxedOperand>
		get() = emptyList()

	/**
	 * Along the [ifLookupSucceeded] edge, claim a wish for the
	 * [lookedUpFunction] to be known exactly, if expanding into dispatch
	 * logic would determine the definition along some path.  That is so if
	 * the method's [testingTree][A_Method.testingTree] has been expanded down
	 * to some leaf with a single method definition that arguments of these
	 * types could reach, and there are not so many such leaves that the
	 * dispatch would be too large to generate.  The dispatch's own fallback
	 * claims nothing.
	 */
	override fun conditionsSatisfiableByExpansion(
		edge: L2PcOperand,
		conditions: Set<L2SplitCondition>
	): Set<L2SplitCondition>
	{
		if (edge !== ifLookupSucceeded || kind.constant.isDispatchFallback)
		{
			return emptySet()
		}
		val values = lookedUpFunction.semanticValues()
		val wished = conditions.filterTo(mutableSetOf()) {
			it.wishesToKnowExactly(values)
		}
		if (wished.isEmpty()) return wished
		val manifest = edge.manifest()
		val solutions = reachableSolutions(
			messageBundle.constant.bundleMethod,
			arguments.elements.map(manifest::restrictionFor))
		return when (solutions.size)
		{
			0 -> emptySet()
			in 1 .. maxPolymorphismToInlineDispatch -> wished
			else -> emptySet()
		}
	}

	override fun PostPhiData.rewritesWhenRegenerated(): Boolean =
		isMonomorphic

	/**
	 * Whether this lookup can only find one function, so that expanding it
	 * into dispatch logic would split nothing, and only test the arguments.
	 * The dispatch's own fallback never expands again.
	 */
	private val isMonomorphic: Boolean
		get() = !kind.constant.isDispatchFallback
			&& lookedUpFunction.restriction().constantOrNull !== null

	/**
	 * Expand into dispatch logic if only one function can be found (see
	 * [isMonomorphic]), since that splits nothing.  Otherwise keep the slow
	 * lookup, unless code splitting asks for the expansion (see
	 * [emitExpandedInstruction]).
	 */
	override fun L2GeneratorInterface.emitTransformedInstruction()
	{
		when
		{
			isMonomorphic -> emitExpandedInstruction()
			else -> +this@L2_LOOKUP_BY_VALUES
		}
	}

	/**
	 * Expand into the dispatch logic of the method's
	 * [testingTree][A_Method.testingTree], as far as the tree has been
	 * expanded.  Each internal node generates its [DecisionStep]'s tests.
	 * Each leaf with a single method definition writes that definition's
	 * body function into the [lookedUpFunction] as a constant, and continues
	 * at the [ifLookupSucceeded] target.  Every other path, at a node not yet
	 * expanded or at a leaf that does not determine a method definition, goes
	 * to a single fallback copy of this slow lookup, which reports a failure
	 * itself.  If too many definitions could be reached, only that fallback
	 * is generated, without tracking its lookups for reoptimization, since
	 * reoptimizing would generate the same code.
	 */
	override fun L2GeneratorInterface.emitExpandedInstruction()
	{
		if (kind.constant.isDispatchFallback)
		{
			+this@L2_LOOKUP_BY_VALUES
			return
		}
		val bundle: A_Bundle = messageBundle.constant
		val method = bundle.bundleMethod
		val argumentRestrictions = arguments.elements.map { it.restriction }
		if (method.definitionsTuple.tupleSize == 1)
		{
			warmUpSoleDefinition(method, argumentRestrictions)
		}
		val site = ExpansionSite(this, bundle)
		val solutionCount =
			reachableSolutions(method, argumentRestrictions).size
		if (solutionCount > maxPolymorphismToInlineDispatch)
		{
			jumpTo(site.slowLookup)
			site.generateSlowLookup(MegamorphicFallback)
			return
		}
		val semanticArguments = arguments.elements.map { it.semanticValue() }
		val edges = mutableListOf(
			Triple(
				null as L2BasicBlock?,
				method.testingTree,
				emptyList<L2SemanticValue>()))
		while (edges.isNotEmpty())
		{
			val (block, node, extraSemanticArguments) = edges.removeLast()
			if (block !== null) startBlock(block)
			if (!currentlyReachable()) continue
			when (node)
			{
				is InternalLookupTree -> when (
					val step = node.decisionStepOrNull)
				{
					null -> jumpTo(site.slowLookup)
					else -> edges.addAll(
						step.run {
							generateEdgesFor(
								semanticArguments,
								extraSemanticArguments,
								site)
						})
				}
				is LeafLookupTree ->
				{
					val solutions = node.solutionOrNull
					val definition: A_Definition? = when (solutions.tupleSize)
					{
						1 -> solutions.tupleAt(1)
						else -> null
					}
					when
					{
						definition === null
							|| !definition.isMethodDefinition() ->
							jumpTo(site.slowLookup)
						else ->
						{
							moveConstant(
								definition.bodyBlock(),
								lookedUpFunction.semanticValues())
							jumpTo(ifLookupSucceeded.targetBlock())
						}
					}
				}
			}
		}
		assert(!currentlyReachable())
		site.generateSlowLookup(kind.constant.fallbackKind)
	}

	/**
	 * Look up the sole definition of the method by the arguments' types,
	 * which expands the method's [testingTree][A_Method.testingTree] down to
	 * that definition, so that the dispatch can determine it.  It takes less
	 * space to generate that dispatch than a slow lookup.
	 *
	 * @param method
	 *   The [A_Method], which has exactly one definition.
	 * @param argumentRestrictions
	 *   The [TypeRestriction]s of the arguments.
	 * @throws AssertionError
	 *   If the definition cannot be found by the arguments' types, which means
	 *   the graph lost track of what some argument is.
	 */
	private fun warmUpSoleDefinition(
		method: A_Method,
		argumentRestrictions: List<TypeRestriction>)
	{
		val argumentTypes = argumentRestrictions.map(TypeRestriction::type)
		try
		{
			val result =
				method.lookupByTypesFromTuple(tupleFromList(argumentTypes))
			assert(result.equals(method.definitionsTuple.tupleAt(1)))
		}
		catch (_: MethodDefinitionException)
		{
			// Report what was being looked up.  A restriction that is wider
			// than the sole definition's signature means the manifest lost
			// track of what an argument is, which is otherwise very hard to
			// place from the bare assertion.
			throw AssertionError(
				"Couldn't look up method by its own signature" +
					"\n  Bundle: ${messageBundle.constant.message}" +
					"\n  Sole definition: " +
					method.definitionsTuple.tupleAt(1).bodySignature() +
					"\n  Argument restrictions: $argumentRestrictions" +
					"\n  Arguments: ${arguments.elements}")
		}
	}

	/**
	 * The [L2DispatchSite] of a lookup expanding into dispatch logic.  The
	 * cases that the dispatch leaves undecided all go to the one
	 * [slowLookup] block, where [generateSlowLookup] emits the fallback copy
	 * of the lookup.
	 *
	 * @property generator
	 *   The generator on which the dispatch is being generated.
	 * @property bundle
	 *   The [A_Bundle] being looked up.
	 * @constructor
	 * Create the site.
	 */
	private inner class ExpansionSite(
		val generator: L2GeneratorInterface,
		val bundle: A_Bundle
	) : L2DispatchSite
	{
		override val quotedBundleName: String =
			bundle.message.atomName.asNativeString()

		override val isSuper: Boolean get() = false

		override val superUnionType: A_Type get() = bottom

		/** The [slowLookup] block, once some path has needed it. */
		private var slowLookupOrNull: L2BasicBlock? = null

		override val slowLookup: L2BasicBlock
			get() = slowLookupOrNull
				?: generator.createBasicBlock(
					"fall back to slow lookup of $quotedBundleName",
					isCold = true
				).also { slowLookupOrNull = it }

		/** The number of branches named so far. */
		private var branchCount = 0

		override fun nextBranchNumber(): Int = ++branchCount

		/**
		 * If any path reached the [slowLookup] block, generate the fallback
		 * copy of the lookup there, with the original lookup's targets.
		 *
		 * @param fallbackKind
		 *   The fallback's [LookupKind], which is a
		 *   [dispatch&#32;fallback][LookupKind.isDispatchFallback].
		 */
		fun generateSlowLookup(fallbackKind: LookupKind) =
			generator.run {
				val block = slowLookupOrNull ?: return@run
				startBlock(block)
				if (!currentlyReachable()) return@run
				+L2_LOOKUP_BY_VALUES(
					messageBundle,
					L2ReadBoxedVectorOperand(
						arguments.elements.map {
							readBoxed(it.semanticValue())
						}),
					L2ArbitraryConstantOperand(fallbackKind),
					inlinedChunksPath,
					boxedWrite(
						lookedUpFunction.semanticValues(),
						lookedUpFunction.restriction()),
					edgeTo(ifLookupSucceeded.targetBlock()),
					edgeTo(ifLookupFailed.targetBlock()))
			}
	}

	/**
	 * Answer a copy of this instruction, standing in for it as a source
	 * instruction (see [sourceCopyWithOperands]), whose [inlinedChunksPath]
	 * has the given chunk appended.  [L2Inliner] embeds this in place of the
	 * instruction it copies from the given chunk's graph.
	 *
	 * @param chunk
	 *   The [L2JVMChunk] whose graph this instruction is in, and which is
	 *   being embedded.
	 * @return
	 *   The new, unemitted [L2_LOOKUP_BY_VALUES].
	 */
	fun sourceCopyInlinedFrom(chunk: L2JVMChunk): L2_LOOKUP_BY_VALUES
	{
		val copy: L2_LOOKUP_BY_VALUES = sourceCopyWithOperands { it }.cast()
		copy.inlinedChunksPath = L2ArbitraryConstantOperand(
			inlinedChunksPath.constant + chunk.weakReference)
		copy.inlinedChunksPath.setInstruction(copy)
		return copy
	}

	override fun JVMTranslator.translateToJVM()
	{
		loadInterpreter()
		// :: interpreter
		loadLiteralObject(messageBundle.constant)
		// :: interpreter, bundle
		objectArray(arguments.elements, AvailObject::class.java)
		// :: interpreter, bundle, argsArray
		kind.constant.run { generateLookupCall(this@L2_LOOKUP_BY_VALUES) }
		// :: function?
		method.visitInsn(Opcodes.DUP)
		// :: function?, function?
		val ifFound = Label()
		method.visitJumpInsn(Opcodes.IFNONNULL, ifFound)

		// The function was null, indicating a lookup failure.
		// :: null
		method.visitInsn(Opcodes.POP)
		// ::
		jump(ifLookupFailed)

		method.visitLabel(ifFound)
		// The function was not null, indicating a lookup success.
		// :: function
		store(lookedUpFunction.register())
		// ::
		jumpOrFallThrough(ifLookupSucceeded)
	}

	/**
	 * What an [L2_LOOKUP_BY_VALUES] is for, which decides whether it can still
	 * expand into dispatch logic, and whether its successful lookups charge
	 * reoptimization (see [addReoptimizationPressure]).  A charge is worth
	 * making only where a reoptimization could expand the dispatch further,
	 * since otherwise it would only produce the same code again.
	 *
	 * @property isDispatchFallback
	 *   Whether this is the slow lookup to which dispatch logic, already
	 *   expanded from a lookup for the same call, sends the cases it leaves
	 *   undecided.  Such a lookup never expands again, and is in a cold block.
	 */
	enum class LookupKind(val isDispatchFallback: Boolean)
	{
		/**
		 * The lookup of a send, which code splitting may expand into dispatch
		 * logic, as when a call of `_+_` on two values of unknown numeric
		 * types is followed by code that wishes to know which definition it
		 * reached.  Its successful lookups charge reoptimization, unless it is
		 * in a cold block, where code splitting raises no wish to expand it,
		 * such as the code after a fallible primitive, which runs only when
		 * the primitive fails.
		 */
		Expandable(false)
		{
			override fun chargesReoptimization(
				lookup: L2_LOOKUP_BY_VALUES
			): Boolean = !lookup.basicBlock().isCold
		},

		/**
		 * The lookup of a send that could reach more than
		 * [maxPolymorphismToInlineDispatch] definitions when it was
		 * generated, as when a call of `“_”` could reach any of its many
		 * definitions.  Its successful lookups charge nothing, since
		 * reoptimizing would generate the same lookup.  It still expands if
		 * a regeneration narrows its arguments enough.
		 */
		Megamorphic(false)
		{
			override fun chargesReoptimization(
				lookup: L2_LOOKUP_BY_VALUES
			): Boolean = false
		},

		/**
		 * The fallback of the dispatch logic that an [Expandable] lookup
		 * expanded into, reached only for the arguments the dispatch leaves
		 * undecided.  Its successful lookups always charge reoptimization,
		 * which expands the dispatch to decide those arguments too.
		 */
		DispatchFallback(true)
		{
			override fun chargesReoptimization(
				lookup: L2_LOOKUP_BY_VALUES
			): Boolean = true
		},

		/**
		 * The fallback of a lookup that could reach too many definitions to
		 * expand into dispatch logic, or of the dispatch logic that a
		 * [Megamorphic] lookup expanded into.  Its successful lookups charge
		 * nothing, as for a [Megamorphic] lookup.
		 */
		MegamorphicFallback(true)
		{
			override fun chargesReoptimization(
				lookup: L2_LOOKUP_BY_VALUES
			): Boolean = false
		};

		/**
		 * Answer whether the given lookup of this kind charges
		 * reoptimization for each successful lookup.
		 *
		 * @param lookup
		 *   An [L2_LOOKUP_BY_VALUES] of this kind, in its basic block.
		 * @return
		 *   Whether to charge.
		 */
		abstract fun chargesReoptimization(
			lookup: L2_LOOKUP_BY_VALUES
		): Boolean

		/**
		 * The kind of the fallback that dispatch logic expanded from a lookup
		 * of this kind ends with.  A fallback never expands.
		 */
		val fallbackKind: LookupKind
			get() = when (this)
			{
				Expandable -> DispatchFallback
				Megamorphic -> MegamorphicFallback
				DispatchFallback, MegamorphicFallback ->
					throw IllegalStateException("a fallback never expands")
			}

		/**
		 * Generate the JVM call that performs the given lookup, with the
		 * interpreter, the bundle, and the array of arguments on the stack,
		 * leaving the function found, or `null`, in their place.
		 *
		 * @param lookup
		 *   The [L2_LOOKUP_BY_VALUES] being translated, which has this kind.
		 */
		fun JVMTranslator.generateLookupCall(lookup: L2_LOOKUP_BY_VALUES)
		{
			if (chargesReoptimization(lookup))
			{
				loadLiteralObject(lookup.inlinedChunksPath.constant)
				// :: interpreter, bundle, argsArray, inlinedChunksPath
				generateCall(lookupWithTrackingMethod)
			}
			else
			{
				generateCall(lookupMethod)
			}
		}
	}

	companion object
	{
		/**
		 * Answer the method definitions found at the leaves of the method's
		 * [testingTree][A_Method.testingTree], as far as it has been
		 * expanded, that arguments with the given restrictions could reach.
		 * These are the definitions that dispatch logic expanded from a
		 * lookup of the method could determine.
		 *
		 * @param method
		 *   The [A_Method] being looked up.
		 * @param argumentRestrictions
		 *   The [TypeRestriction]s of the arguments.
		 * @return
		 *   The reachable method definitions.
		 */
		fun reachableSolutions(
			method: A_Method,
			argumentRestrictions: List<TypeRestriction>
		): Set<A_Definition>
		{
			val solutions = mutableSetOf<A_Definition>()
			val workList = mutableListOf(method.testingTree)
			while (workList.isNotEmpty())
			{
				when (val node = workList.removeLast())
				{
					is InternalLookupTree ->
						node.decisionStepOrNull?.simplyAddChildrenTo(workList)
					is LeafLookupTree ->
					{
						val leafSolutions = node.solutionOrNull
						if (leafSolutions.tupleSize != 1) continue
						val definition: A_Definition = leafSolutions.tupleAt(1)
						if (definition.isMethodDefinition()
							&& definition.bodySignature()
								.couldEverBeInvokedWith(argumentRestrictions))
						{
							solutions.add(definition)
						}
					}
				}
			}
			return solutions
		}

		/**
		 * The error codes that can be produced by a failed lookup.
		 */
		@JvmField
		val lookupErrorsType: A_Type =
			enumerationWith(set(
				E_NO_METHOD,
				E_NO_METHOD_DEFINITION,
				E_AMBIGUOUS_METHOD_DEFINITION,
				E_ABSTRACT_METHOD_DEFINITION,
				E_FORWARD_METHOD_DEFINITION))

		/**
		 * Perform the lookup.  Answer the looked-up function if found and
		 * unique, otherwise `null`.  This is invoked by fallback dispatch logic
		 * in L2 chunks.
		 *
		 * @param interpreter
		 *   The [Interpreter].
		 * @param bundle
		 *   The [A_Bundle].
		 * @param values
		 *   The [values][AvailObject] for the lookup.
		 * @return
		 *   The unique [function][A_Function], or `null`.
		 */
		@ReferencedInGeneratedCode
		@JvmStatic
		fun lookup(
			interpreter: Interpreter,
			bundle: A_Bundle,
			values: Array<AvailObject>
		): A_Function?
		{
			if (Interpreter.debugL2)
			{
				log(
					Interpreter.loggerDebugL2,
					Level.FINER,
					"{0}Lookup {1}",
					interpreter.debugModeString,
					bundle.message.atomName)
			}
			val definitionToCall = bundle.bundleMethod.lookupByValuesFromList(
				listOf(*values),
				interpreter.function?.code()?.lookupStat)
			if (!definitionToCall.isMethodDefinition()) return null
			return definitionToCall.bodyBlock()
		}

		/**
		 * Perform the lookup.  Answer the looked-up function if found and
		 * unique, otherwise `null`.  This is invoked by fallback dispatch logic
		 * in L2 chunks, when the dispatch would be worth regenerating to cover
		 * the values that missed it.  A successful lookup is charged to the
		 * running chunk's code, and to the code of each chunk on the
		 * [inlinedChunksPath], innermost first, reoptimizing the code of any
		 * of those for which the charge brings its countdown to zero.
		 *
		 * @param interpreter
		 *   The [Interpreter].
		 * @param bundle
		 *   The [A_Bundle].
		 * @param values
		 *   The [values][AvailObject] for the lookup.
		 * @param inlinedChunksPath
		 *   The weakly held chunks whose code was embedded to bring this
		 *   lookup into the running chunk, innermost first (see
		 *   [L2_LOOKUP_BY_VALUES.inlinedChunksPath]).
		 * @return
		 *   The unique [function][A_Function], or `null`.
		 */
		@ReferencedInGeneratedCode
		@JvmStatic
		fun lookupWithTracking(
			interpreter: Interpreter,
			bundle: A_Bundle,
			values: Array<AvailObject>,
			inlinedChunksPath: Array<WeakReference<Chunk>>
		): A_Function?
		{
			if (Interpreter.debugL2)
			{
				log(
					Interpreter.loggerDebugL2,
					Level.FINER,
					"{0}Lookup {1}",
					interpreter.debugModeString,
					bundle.message.atomName)
			}
			val definitionToCall = bundle.bundleMethod.lookupByValuesFromList(
				listOf(*values),
				interpreter.function?.code()?.lookupStat)
			if (!definitionToCall.isMethodDefinition()) return null
			interpreter.chunk!!.code
				.addReoptimizationPressure(slowLookupPressure)
			for (reference in inlinedChunksPath)
			{
				val chunk = reference.get() as L2JVMChunk? ?: continue
				val code = chunk.code
				if (!chunk.isValid || code.startingChunk !== chunk) continue
				code.addReoptimizationPressure(slowLookupPressure)
				if (decrementCountdownToReoptimize(
						code.reoptimizationCountdown))
				{
					chunk.optimizationLevel.optimize(code, interpreter)
				}
			}
			return definitionToCall.bodyBlock()
		}

		/**
		 * The [CheckedMethod] for [lookup].
		 */
		private val lookupMethod = staticMethod(
			::lookup,
			Interpreter::class.java,
			A_Bundle::class.java,
			Array<AvailObject>::class.java)

		/**
		 * The [CheckedMethod] for [lookupWithTracking].
		 */
		private val lookupWithTrackingMethod = staticMethod(
			::lookupWithTracking,
			Interpreter::class.java,
			A_Bundle::class.java,
			Array<AvailObject>::class.java,
			emptyArray<WeakReference<Chunk>>().javaClass)
	}
}
