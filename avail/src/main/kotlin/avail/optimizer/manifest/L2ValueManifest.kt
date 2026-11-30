/*
 * L2ValueManifest.kt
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
 * POSSIBILITY OF SUCH DAMAGE."
 */
package avail.optimizer.manifest

import avail.descriptor.representation.A_Type
import avail.descriptor.representation.A_Type.Companion.argsTupleType
import avail.descriptor.representation.A_Type.Companion.isSubtypeOf
import avail.descriptor.representation.A_Type.Companion.typeAtIndex
import avail.descriptor.representation.A_Type.Companion.typeUnion
import avail.descriptor.representation.AvailObject
import avail.descriptor.types.IntegerRangeTypeDescriptor.Companion.i64
import avail.descriptor.types.PrimitiveTypeDescriptor.Types.DOUBLE
import avail.descriptor.types.TypeTag
import avail.interpreter.levelTwo.L2Instruction
import avail.interpreter.levelTwo.L2Instruction.InstructionEquivalence
import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.L2ReadFloatOperand
import avail.interpreter.levelTwo.operand.L2ReadIntOperand
import avail.interpreter.levelTwo.operand.L2ReadOperand
import avail.interpreter.levelTwo.operand.L2WriteOperand
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.bottomRestriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.i64Restriction
import avail.interpreter.levelTwo.operand.TypeRestriction.Companion.topRestriction
import avail.interpreter.levelTwo.operation.L2_IMPOSSIBLE_CODE_CONTINUING_FOR_NOW
import avail.interpreter.levelTwo.operation.L2_MOVE
import avail.interpreter.levelTwo.operation.L2_MOVE_CONSTANT
import avail.interpreter.levelTwo.operation.L2_NOP
import avail.interpreter.levelTwo.operation.L2_PHI
import avail.interpreter.levelTwo.register.BOXED_KIND
import avail.interpreter.levelTwo.register.FLOAT_KIND
import avail.interpreter.levelTwo.register.INTEGER_KIND
import avail.interpreter.levelTwo.register.L2BoxedRegister
import avail.interpreter.levelTwo.register.L2FloatRegister
import avail.interpreter.levelTwo.register.L2IntRegister
import avail.interpreter.levelTwo.register.L2Register
import avail.interpreter.levelTwo.register.RegisterKind
import avail.interpreter.primitive.Isolated
import avail.interpreter.primitive.Primitive
import avail.optimizer.L2BasicBlock
import avail.optimizer.L2Generator
import avail.optimizer.L2GeneratorInterface
import avail.optimizer.L2Optimizer.GenerationMode
import avail.optimizer.L2Optimizer.GenerationMode.BySemanticValue
import avail.optimizer.L2Optimizer.GenerationMode.WithFixedRegisterMap
import avail.optimizer.L2Synonym
import avail.optimizer.PostPhiData
import avail.optimizer.ValueClass
import avail.optimizer.manifest.L2ValueManifest.Representation.Companion.emptyRepresentation
import avail.optimizer.manifest.L2ValueManifest.ValueState.Companion.newEmptyState
import avail.optimizer.reoptimizer.L2Regenerator
import avail.optimizer.values.L2SemanticConstant
import avail.optimizer.values.L2SemanticDummy
import avail.optimizer.values.L2SemanticPrimitiveInvocation
import avail.optimizer.values.L2SemanticValue
import avail.optimizer.values.L2SemanticValue.Companion.constant
import avail.utility.Mutable
import avail.utility.PrefixSharingList.Companion.append
import avail.utility.cast
import avail.utility.isNullOr
import avail.utility.mapToSet
import avail.utility.notNullAnd
import kotlin.LazyThreadSafetyMode.NONE

/**
 * The [L2ValueManifest] maintains information about which [L2SemanticValue]s
 * hold equivalent values at this point, the [TypeRestriction]s for those
 * semantic values, and the list of [L2WriteOperand]s that are visible
 * definitions of those values.  It also tracks postponed instructions, which
 * are only generated into real instructions when a semantic value is read, but
 * there is not yet a [L2WriteOperand] that populates that semantic value.
 *
 * To avoid reevaluating primitives with the same values, a manifest also tracks
 * [L2Register]s that hold values representing which [L2SemanticValue]s,
 * specifically using [L2Synonym]s as the binding mechanism.
 *
 * The basic structure of the manifest is two maps: One from semantic value to
 * synonym (kept exactly in sync with each synonym's membership), and  a mapping
 * from synonym to [Representation], which contains a [TypeRestriction] that
 * must hold for the value, and the [L2Register]s that hold that value.  The
 * [Representation]s are mutable, and are copied when cloning a manifest.
 *
 * During code [generation][L2Generator] or [regeneration][L2Regenerator],
 * control flow merges usually create [phi][L2_PHI] instructions in the
 * destination block, partitioning incoming synonyms so that only semantic
 * values that are in the same synonyms in *all* incoming edges will be in the
 * same synonym at the destination.  The restriction for a semantic value is the
 * union of the incoming restrictions for that value.  The set of registers is
 * the intersection, which leads to phi creation only if it is empty (otherwise
 * there's already a common register available along all edges, and a phi is
 * unnecessary).  Phi instructions are eventually replaced with moves to a
 * common register at the end of each predecessor block.
 *
 * During some optimization passes, a manifest can also track postponed
 * instructions that have no side effects, allowing them to propagate to later
 * points in the code, or perhaps only to places where the values they produce
 * are actually needed.  When we're lucky, those places are along reification
 * off-ramps, which are relatively rarely reached.  The [Representation]
 * associated with an [L2Synonym] holds up to one postponed instruction that
 * will populate any semantic values that don't yet have a visible definition.
 * Using such a semantic value in a read operand causes the postponed
 * instruction to be emitted first, which, if it itself has reads, may cause
 * other postponed instructions to be emitted recursively.
 *
 * @author Mark van Gulik &lt;mark@availlang.org&gt;
 * @author Todd L Smith &lt;todd@availlang.org&gt;
 */
class L2ValueManifest
{
	/**
	 * Answer whether this manifest indicates that phis have already been
	 * eliminated, replaced by non-SSA moves in predecessor blocks.
	 */
	val hasEliminatedPhis: Boolean get() = mode != BySemanticValue

	/**
	 * The [GenerationMode] that controls how this monifest should treat
	 * semantic values, synonyms, and registers.  At different phases of
	 * compilation, different aspects will be respected, due to transition from
	 * SSA, replacement of registers after coloring, and removal of same-color
	 * moves.
	 */
	var mode: GenerationMode

	/**
	 * The register-level facts about one value, for a single [RegisterKind]:
	 * the [L2Register]s currently holding it in that kind, and the postponed
	 * [L2Instruction] that would populate them.
	 *
	 * This is the structure that lets one value be described in several
	 * representations at once.  A [ValueState] contains a separate
	 * [Representation] for each [RegisterKind]
	 * (doc/Optimization/Level_Two/Value_manifest.md §Data model).
	 *
	 * Keeping the definitions of different kinds in separate representations is
	 * a requirement, not an incidental arrangement.  An earlier incarnation
	 * mixed kinds within one list and it caused problems.
	 *
	 * @param K
	 *   The [RegisterKind] that this representation describes.
	 * @property definitions
	 *   An immutable [List] of [L2Register]s of kind [K] that hold the value.
	 *   It is a list because one value can be held by several registers at
	 *   once, although in SSA form each register has a single definition.  The
	 *   list may be replaced, but not internally modified, and the caller must
	 *   not modify the list after passing it to this constructor.
	 * @property postponedInstruction
	 *   The optional [L2Instruction] that is responsible for populating members
	 *   that do not yet have definitions of kind [K].  It has *not* yet been
	 *   emitted, and might never be, if the values it populates are never read.
	 */
	class Representation<K: RegisterKind<K>>(
		val definitions: List<L2Register<K>>,
		val postponedInstruction: L2Instruction?)
	{
		/**
		 * Answer a copy of the receiver with the given postponed instruction.
		 *
		 * @param newPostponed
		 *   The replacement postponed [L2Instruction], or `null`.
		 * @return
		 *   The new [Representation], or the receiver if nothing changed.
		 */
		fun withPostponed(newPostponed: L2Instruction?) = when
		{
			newPostponed === postponedInstruction -> this
			else -> Representation(definitions, newPostponed)
		}

		/**
		 * Whether this representation can produce a value: either it has
		 * live [definitions] (registers), or a [postponedInstruction] to
		 * populate them.
		 */
		fun canProduceValue(): Boolean =
			definitions.isNotEmpty() || postponedInstruction != null

		/**
		 * Whether this is the [emptyRepresentation] standing for a value that
		 * is *not held in this kind at all*.
		 *
		 * Distinct from having no definitions, which a real representation has
		 * between the moment a value is introduced and the moment something
		 * writes it.  Both say "no register yet"; only this one says "and no
		 * register is coming, because the value has no life in this kind".
		 */
		val isAbsent: Boolean
			get() = postponedInstruction === null && definitions.isEmpty()

		/**
		 * Make every [AvailObject] that this representation holds
		 * [shared][AvailObject.makeShared]: the constants of its
		 * [definitions], and those held by the operands of its
		 * [postponedInstruction].
		 */
		fun makeRepresentationShared()
		{
			definitions.forEach(L2Register<K>::makeShared)
			postponedInstruction?.makeOperandsShared()
		}

		override fun toString() =
			buildList {
				if (definitions.isNotEmpty())
				{
					add(definitions.joinToString("+"))
				}
				postponedInstruction?.let(::add)
			}.joinToString(", ", "Representation(", ")")

		companion object
		{
			/**
			 * The [Representation] standing for a value that is not held in a
			 * register of some particular [RegisterKind] at all.  Shared, since
			 * it says nothing about the value: it is the *absence* of facts,
			 * and a manifest holds an immense number of those.
			 */
			private val privateEmptyRepresentation =
				Representation<Nothing>(emptyList(), null)

			/**
			 * The [Representation] standing for a value that is not held in a
			 * register of some particular [RegisterKind] at all.  Shared, since
			 * it says nothing about the value: it is the *absence* of boxed
			 * facts, and a manifest holds an immense number of those.
			 */
			fun <K: RegisterKind<K>> emptyRepresentation(): Representation<K> =
				privateEmptyRepresentation.cast()
		}
	}

	/**
	 * The manifest's record of one value: the [L2SemanticValue]s that name it,
	 * the [TypeRestriction] bounding it, and one [Representation] for each
	 * [RegisterKind] in which it is currently held.  It also holds the set of
	 * [usingClasses] computed from it.  The referenced [ValueClass]es have to
	 * be [resolve]d through indirections before use, due to synonym merges.
	 *
	 * This is deliberately *not* generic.  A value can be held in a boxed
	 * register and an int register at the same time, so "what kind is this
	 * value" is not a property of the value at all – it is a property of each
	 * individual question asked about it.  Those questions are asked through a
	 * [Representation], which is a kind-scoped view of one of these records
	 * (doc/Optimization/Level_Two/Value_manifest.md §Data model).
	 *
	 * @property members
	 *   The canonical, boxed [L2SemanticValue]s naming this value.
	 * @property restriction
	 *   The [TypeRestriction] that describes the types, constant values,
	 *   excluded types and excluded values that constrain this value.  It is
	 *   held by the [ValueState], but exposed to each [Representation] for
	 *   convenience.
	 * @property boxedRepresentation
	 *   The [L2BoxedRegister]s holding this value and the postponed
	 *   [L2Instruction] that would populate them.  A value not held boxed at
	 *   all has [emptyRepresentation] here rather than nothing,
	 *   so that every kind can be asked about and answer.
	 * @property intRepresentation
	 *   As [boxedRepresentation], for [L2IntRegister]s.
	 * @property floatRepresentation
	 *   As [boxedRepresentation], for [L2FloatRegister]s.
	 * @property usingClasses
	 *   The [ValueClass]es of the [L2SemanticPrimitiveInvocation]s that read
	 *   this value – the tag extracted from it, the variant id extracted from
	 *   it, the sum of it and something else.  Only this direction needs an
	 *   index: an invocation already holds the values it reads, so narrowing an
	 *   invocation reaches its arguments structurally, while narrowing an
	 *   argument has no way to find what was computed from it.
	 */
	data class ValueState
	constructor(
		val members: Set<L2SemanticValue>,
		val restriction: TypeRestriction,
		val boxedRepresentation: Representation<BOXED_KIND> =
			emptyRepresentation(),
		val intRepresentation: Representation<INTEGER_KIND> =
			emptyRepresentation(),
		val floatRepresentation: Representation<FLOAT_KIND> =
			emptyRepresentation(),
		val usingClasses: Set<ValueClass>)
	{
		/**
		 * Every [Representation] this value currently has, for the
		 * [RegisterKind]s it is held in – the [absent][Representation.isAbsent]
		 * ones excluded, since they describe no register and name no synonym.
		 *
		 * A view over the three slots, for the operations that treat the kinds
		 * symmetrically – folding the registers of every kind together,
		 * clearing every postponed instruction, checking each kind in turn.
		 * The slots are the storage, so "at most one representation per kind"
		 * is structural rather than an invariant to be checked.
		 */
		val representations: List<Representation<*>> get() = buildList {
			forEachRepresentation { representation, _ -> add(representation) }
		}

		/**
		 * Run the provided [action] with each non-absent [Representation] and
		 * its corresponding [RegisterKind].
		 */
		fun forEachRepresentation(
			action: (Representation<*>, RegisterKind<*>)->Unit)
		{
			if (!boxedRepresentation.isAbsent)
				action(boxedRepresentation, BOXED_KIND)
			if (!intRepresentation.isAbsent)
				action(intRepresentation, INTEGER_KIND)
			if (!floatRepresentation.isAbsent)
				action(floatRepresentation, FLOAT_KIND)
		}

		/**
		 * Every [L2Register] holding this value, across all of its
		 * [Representation]s.
		 *
		 * Callers wanting *a particular kind's* registers must ask that kind
		 * for its [RegisterKind.representationIn] instead.  This is for the
		 * aggregate questions – "which registers does this manifest mention at
		 * all" – where taking only one kind's would silently under-report once
		 * a value has more than one representation.
		 */
		val allDefinitions: List<L2Register<*>> get() = buildList {
			forEachRepresentation { representation, _ ->
				addAll(representation.definitions)
			}
		}

		/** Whether this value is impossible to satisfy with any value. */
		val isImpossible get() = restriction.isImpossible

		/** The synonym, created lazily and cached. */
		val synonym: L2Synonym by lazy(NONE) { L2Synonym(members) }

		/**
		 * Answer a copy of the receiver with the given members, [restriction],
		 * and one replaced [Representation].
		 *
		 * Any [Representation] of a *different* [RegisterKind] is preserved: a
		 * value held in an int register as well as a boxed one must not lose
		 * the int register merely because a boxed-scoped update rebuilt the
		 * record.
		 *
		 * @param newMembers
		 *   The replacement members, in any single kind's spelling; they are
		 *   canonicalized to boxed on the way in.
		 * @param newRestriction
		 *   The replacement [TypeRestriction].
		 * @param newRepresentation
		 *   The [Representation] to install, replacing any existing one of the
		 *   same [RegisterKind].
		 * @return
		 *   The new [ValueState].
		 */
		fun <K: RegisterKind<K>> updated(
			newMembers: Set<L2SemanticValue>,
			newRestriction: TypeRestriction,
			newRepresentation: Representation<K>,
			kind: K
		): ValueState = kind.stateWith(
			newMembers, newRestriction, newRepresentation, this)

		/**
		 * Answer a copy of the receiver naming the given members instead.
		 *
		 * @param newMembers
		 *   The replacement members, in any single kind's spelling.
		 * @return
		 *   The new [ValueState].
		 */
		fun withMembers(
			newMembers: Set<L2SemanticValue>
		): ValueState = copy(members = newMembers)


		/**
		 * Answer a copy of the receiver with the given [Representation]
		 * installed, replacing any existing one of the same [RegisterKind].
		 *
		 * @param newRepresentation
		 *   The [Representation] to install.
		 * @return
		 *   The new [ValueState].
		 */
		fun <K: RegisterKind<K>> withRepresentation(
			newRepresentation: Representation<K>,
			kind: K
		): ValueState = updated(members, restriction, newRepresentation, kind)

		/**
		 * Answer a copy of the receiver with no postponed [L2Instruction] in
		 * any of its [Representation]s.
		 *
		 * @return
		 *   The new [ValueState], or the receiver if nothing was postponed.
		 */
		fun withoutPostponed(): ValueState = when
		{
			boxedRepresentation.postponedInstruction === null
				&& intRepresentation.postponedInstruction === null
				&& floatRepresentation.postponedInstruction === null
			-> this
			else -> copy(
				boxedRepresentation = boxedRepresentation.withPostponed(null),
				intRepresentation = intRepresentation.withPostponed(null),
				floatRepresentation = floatRepresentation.withPostponed(null))
		}

		/**
		 * Answer the [Representation] of this value in the given
		 * [RegisterKind].
		 *
		 * @param kind
		 *   The [RegisterKind] to retrieve the representation for.
		 * @return
		 *   The [Representation] for this kind.
		 */
		fun <K: RegisterKind<K>> representationFor(kind: K): Representation<K> =
			kind.representationIn(this)

		init
		{
			forEachRepresentation { representation, _ ->
				val registers = representation.definitions
				val postponed = representation.postponedInstruction
				assert(registers.size == registers.toSet().size)
				assert(
					postponed.isNullOr {
						writeOperands.single().semanticValues().isEmpty()
					})
			}
		}

		override fun toString(): String = buildString {
			when
			{
				restriction.isImpossible -> append("⛔️Impossible")
				allDefinitions.isEmpty() -> append("⌛️️Postponed")
				else -> allDefinitions.joinTo(this)
			}
			append(": ")
			append(restriction)
		}

		companion object
		{
			/**
			 * Create a [ValueState] without any [Representation].
			 *
			 * @param members
			 *   The [L2SemanticValue]s naming this value.
			 * @param restriction
			 *   The [TypeRestriction] constraining it.
			 * @return
			 *   The new [ValueState].
			 */
			fun newEmptyState(
				members: Set<L2SemanticValue>,
				restriction: TypeRestriction,
			): ValueState = ValueState(
				members,
				restriction,
				emptyRepresentation(),
				emptyRepresentation(),
				emptyRepresentation(),
				emptySet())

			/**
			 * Create a record with a single [Representation], taking its
			 * [RegisterKind] from the members.  This is the shape that code
			 * which creates a value from scratch still uses, since a value is
			 * born in exactly one kind.
			 *
			 * @param kind
			 *   The [RegisterKind] of [Representation] to construct, which is
			 *   in aggrement with the provided [definitions], if any.
			 * @param members
			 *   The [L2SemanticValue]s naming this value.
			 * @param definitions
			 *   The [L2Register]s holding it, of the given [kind].
			 * @param restriction
			 *   The [TypeRestriction] bounding it.
			 * @param postponedInstruction
			 *   The postponed [L2Instruction] that would populate it with the
			 *   given [kind], or `null`.
			 * @return
			 *   The new [ValueState].
			 */
			fun <K: RegisterKind<K>> newState(
				kind: K,
				members: Set<L2SemanticValue>,
				definitions: List<L2Register<K>>,
				restriction: TypeRestriction,
				postponedInstruction: L2Instruction?
			): ValueState = kind.stateWith(
				members,
				restriction,
				Representation(definitions, postponedInstruction),
				null)
		}
	}

	/**
	 * A mutable builder for updating a [ValueState]'s [Representation] for a
	 * specific [RegisterKind], without breaking the sharing of [ValueState]s
	 * between manifests.
	 *
	 * The builder tracks changes and produces a new [ValueState] only if
	 * modifications were made; otherwise it returns the original.
	 *
	 * @param state
	 *   The [ValueState] being modified.
	 * @param kind
	 *   The [RegisterKind] whose [Representation] is being updated.
	 * @param synonym
	 *   The [L2Synonym] for convenience during updates.
	 */
	class RepresentationBuilder<K: RegisterKind<K>>(
		private val state: ValueState,
		private val kind: K,
		val synonym: L2Synonym)
	{
		private val originalRepresentation = kind.representationIn(state)
		private var modified = false

		var definitions: List<L2Register<K>> =
				originalRepresentation.definitions
			set(value)
			{
				if (value != field)
				{
					field = value
					modified = true
				}
			}

		var restriction: TypeRestriction = state.restriction
			set(value)
			{
				if (value != field)
				{
					field = value
					modified = true
				}
			}

		var postponedInstruction: L2Instruction? =
			originalRepresentation.postponedInstruction
			set(value)
			{
				if (value != field)
				{
					field = value
					modified = true
				}
			}

		/**
		 * Either reuse the original [ValueState] if not modified, or create a
		 * new one with the updated [Representation].
		 */
		fun toValueState(): ValueState = when
		{
			!modified -> state
			else -> state.updated(
				synonym.semanticValues(),
				restriction,
				Representation(definitions, postponedInstruction),
				kind)
		}
	}


	/**
	 * The [ValueClass] that each [L2SemanticValue] currently belongs to.
	 * The class recorded here may have been merged away since, so every read
	 * must go through [resolve]; use [classOrNull] or [classFor] rather than
	 * indexing this map directly.
	 *
	 * It is always present, even in the modes where the graph is held together
	 * by registers and semantic values are not tracked.  Whether to consult it
	 * is decided by [caresAboutSemanticValues], which follows the current
	 * [mode] – the map's mere existence cannot decide it, since [mode] is
	 * reassigned on a long-lived manifest as the phases progress, while this
	 * map is created once.
	 */
	private val classOf: MutableMap<L2SemanticValue, ValueClass> =
		mutableMapOf()

	/**
	 * Where merged [ValueClass]es forward to.  This is the union-find, and it
	 * lives here – per manifest – rather than in [ValueClass], so that a merge
	 * performed along one edge of a branch cannot be seen along the other.
	 *
	 * It grows monotonically within a manifest and is compacted lazily by the
	 * path compression in [resolve] (doc/Optimization/Level_Two/
	 * Value_manifest.md §Data model.The manifest's maps).
	 */
	private val forward: MutableMap<ValueClass, ValueClass>

	/**
	 * A map from each [ValueClass] to the [ValueState] recording what this
	 * manifest knows about that value: its membership, its [TypeRestriction],
	 * and one [Representation] – the [L2Register]s holding it and any postponed
	 * [L2Instruction] – for each [RegisterKind] it is held in.
	 *
	 * A [ValueState] answers only questions that are independent of
	 * [RegisterKind]; anything kind-specific is asked of a [Representation]
	 * view obtained from it.
	 *
	 * Keys are always resolved; a class that has been merged away has no entry.
	 */
	private val states: MutableMap<ValueClass, ValueState>

	/**
	 * An index from the [ValueClass] that some postponed [L2Instruction]
	 * *reads*, to the [ValueClass]es under which those postponed instructions
	 * are recorded.  It lets a narrowing of the read find the postponed
	 * instructions that consume it, without scanning every [Representation].
	 *
	 * This is keyed by [ValueClass] rather than by [L2SemanticValue] for a
	 * reason that is easy to get wrong: narrowing is reported for whichever
	 * member of a synonym happens to be [L2Synonym.pickSemanticValue], which
	 * is very often *not* the member that the postponed instruction reads.  An
	 * index keyed by the exact semantic value silently misses in that case, and
	 * the specialization never happens.
	 *
	 * Keys are merged in [forwardClass]; values are resolved lazily on use, so
	 * a merge costs one map operation rather than a scan
	 * (doc/Optimization/Level_Two/Value_manifest.md §Postponed
	 * instructions.Re-narrowing).
	 */
	private val postponedReaders:
		MutableMap<ValueClass, MutableSet<ValueClass>>

	/**
	 * The number of [ValueState]s in the manifest that are impossible, which
	 * is the case when the state's restriction is [bottomRestriction].  Every
	 * operation that adds, removes, or replaces a state keeps it current, so
	 * [hasImpossibleRestriction] needs no scan.
	 */
	private var impossibleRestrictionCount = 0

	/**
	 * The [ValueClass.id] to give the next [ValueClass] created here.
	 *
	 * Numbering is per manifest rather than global, since a [ValueClass] never
	 * escapes the manifest that created it.  It is carried across by
	 * [adoptEverythingFrom], so a manifest cloned or inherited from another
	 * keeps minting ids that are distinct from the ones it inherited.
	 */
	private var nextValueClassId = 1

	/**
	 * Answer a [ValueClass] distinct from every other in this manifest.
	 *
	 * @return
	 *   The new [ValueClass].
	 */
	private fun newValueClass() = ValueClass(nextValueClassId++)

	/**
	 * Answer whether there are any impossible restrictions in this manifest.
	 */
	val hasImpossibleRestriction: Boolean get() = impossibleRestrictionCount > 0

	/**
	 * First [resolve] the given [valueClass], then look that up in the map of
	 * [states].  It must be present.
	 */
	private fun stateFromClass(valueClass: ValueClass): ValueState =
		states[resolve(valueClass)]!!

	/**
	 * Repeatedly reduce the postponed instructions until no more reductions are
	 * available.
	 */
	fun rewriteAllPostponed()
	{
		do
		{
			var changed = false
			states.entries.toList().forEach { (valueClass, state) ->
				// A previous rewrite may have disrupted the synonym structure,
				// so we have to check it here.  It can only have had an effect
				// if it answered true, in which case we'll do another pass to
				// make sure we get every rewrite that we can.
				if (valueClass in states)
				{
					state.forEachRepresentation { representation, _ ->
						representation.postponedInstruction
							?.let { instruction ->
								val newChange = instruction.run {
									rewritePostponed(state.synonym)
								}
								changed = newChange or changed
							}
					}
				}
			}
		} while (changed)
	}

	/**
	 * In later passes, the control flow graph is effectively held together by
	 * registers, rather than semantic values.  Answer whether we still care
	 * about semantic values in this manifest.
	 */
	val caresAboutSemanticValues: Boolean
		get() = mode == BySemanticValue

	/**
	 * Create a new empty manifest.
	 *
	 * @param mode
	 *   The [GenerationMode] that interprets semantic values and registers.
	 */
	constructor(mode: GenerationMode)
	{
		this.mode = mode
		forward = mutableMapOf()
		states = mutableMapOf()
		postponedReaders = mutableMapOf()
	}

	/**
	 * Copy an existing manifest.  Clone the maps; the [ValueState]s they
	 * contain are immutable and are shared rather than copied.
	 *
	 * @param original
	 *   The original [L2ValueManifest].
	 */
	constructor(original: L2ValueManifest) : this(original.mode)
	{
		adoptEverythingFrom(original)
	}

	/**
	 * Copy every piece of state that another manifest holds into the receiver,
	 * which must be empty.
	 *
	 * This is the one place that knows what a manifest is made of, so that a
	 * manifest inherited wholesale cannot quietly lose part of what the
	 * original knew.  Note that the index from a value to the invocations
	 * reading it travels inside the [ValueState]s, so it cannot be forgotten
	 * here.
	 *
	 * @param original
	 *   The manifest to copy.  It is left unchanged: the maps are cloned, and
	 *   the [ValueState]s within them are immutable and safely shared.
	 */
	private fun adoptEverythingFrom(original: L2ValueManifest)
	{
		classOf.putAll(original.classOf)
		forward.putAll(original.forward)
		states.putAll(original.states)
		original.postponedReaders.forEach { (readClass, consumers) ->
			postponedReaders[readClass] = consumers.toMutableSet()
		}
		impossibleRestrictionCount = original.impossibleRestrictionCount
		// Continue the original's numbering, so that a class minted here cannot
		// collide with one inherited from it.
		nextValueClassId = original.nextValueClassId
	}

	/**
	 * Produce an abstract of this manifest, without any information about
	 * registers or postponed instructions.  This will be plugged into a block's
	 * [L2BasicBlock.postPhiData].
	 *
	 * Leave out constants that have no other semantic value
	 * (doc/Optimization/Level_Two/Post_phi_data.md §Content).
	 */
	fun extractPostPhiData() = PostPhiData(
		states.values
			// Leave off synonyms built from only a constant.
			.filterNot {
				it.members.singleOrNull().notNullAnd { isConstant }
			}
			.associate { L2Synonym(it.members) to it.restriction })

	/**
	 * Record an [L2Instruction] suitable for subsequent emission, if necessary,
	 * to produce its output values.  The sole writeOperand should have no
	 * target semantic values, as these will be supplied by the current synonym
	 * at emission time (doc/Optimization/Level_Two/Value_manifest.md
	 * §Postponed instructions).
	 *
	 * @param semanticValue
	 *   A semantic value that will be defined by the instruction.  This is used
	 *   to locate the synonym under which to record the [instruction].
	 * @param instruction
	 *   The instruction to record for later emission.  It must have no target
	 *   semantic values in its sole writeOperand.
	 */
	fun recordPostponedInstruction(
		semanticValue: L2SemanticValue,
		instruction: L2Instruction)
	{
		assert(instruction.canBePostponed(this))
		assert(!instruction.hasBeenEmitted)
		assert(instruction.writeOperands.single().semanticValues().isEmpty())
		// A move is postponed by merging its destination into its source's
		// synonym, never by being recorded; see L2_MOVE.postponeInstruction.
		assert(instruction !is L2_MOVE<*>)
		// MOVE_CONSTANT instructions should not be postponed; they should be
		// emitted immediately or replaced with constant folding.
		if (instruction is L2_MOVE_CONSTANT<*, *>)
			return
		installOrFoldPostponed(semanticValue, instruction)
	}

	/**
	 * Either record the given [L2Instruction] as the postponed instruction for
	 * the synonym containing [semanticValue], or – if its result is already
	 * known to be a particular constant – skip it entirely, letting the synonym
	 * be folded into the corresponding constant synonym instead.  In the latter
	 * case [L2Generator.ensureDefinedOrEmitMove] will subsequently emit a
	 * constant move, since it tests for a constant restriction before falling
	 * back to a postponed instruction.
	 *
	 * This is shared between the original recording of a postponed instruction
	 * and the re-recording performed by [renarrowPostponedConsumersOf] once a
	 * narrowing has made the instruction's result more precise, so that the two
	 * cannot disagree about when folding happens.
	 *
	 * @param semanticValue
	 *   A semantic value that the instruction would define.
	 * @param instruction
	 *   The postponable instruction.
	 */
	private fun installOrFoldPostponed(
		semanticValue: L2SemanticValue,
		instruction: L2Instruction)
	{
		assert(instruction !is L2_MOVE<*>)
		assert(instruction !is L2_MOVE_CONSTANT<*, *>)
		val originalWrite = instruction.writeOperands.single()
		val constant = originalWrite.restriction().constantOrNull
		if (constant != null)
		{
			// Ensure postponable instructions that produce a constant simply
			// augment an existing synonym, or at worst become a constant move.
			agglomerateSynonym(
				setOf(constant(constant)),
				originalWrite.restriction())
			return
		}
		updateRepresentation(
			semanticValueToSynonym(semanticValue),
			originalWrite.kind
		) {
			postponedInstruction = instruction
		}
		// Index the instruction under the class of everything it reads, so
		// that narrowing any member of those classes can find it again.
		val target = classFor(semanticValue)
		instruction.readOperands.forEach { read ->
			classOrNull(read.semanticValue())?.let { readClass ->
				postponedReaders
					.getOrPut(readClass, ::mutableSetOf)
					.add(target)
			}
		}
	}

	/**
	 * The restriction on [narrowed] has just been tightened.  Find any
	 * postponed [L2Instruction]s that read it, re-derive their read
	 * restrictions, and if that makes an instruction's result more precise,
	 * replace the postponed instruction with the narrowed clone and tighten the
	 * restriction on the synonym it will populate.
	 *
	 * That tightening re-enters [updateRestriction], which is what ultimately
	 * introduces an [L2SemanticConstant] and lets the value be emitted as a
	 * constant move rather than as the original computation.
	 *
	 * @param narrowed
	 *   The [L2SemanticValue] whose restriction just became stronger.
	 */
	private fun renarrowPostponedConsumersOf(narrowed: L2SemanticValue)
	{
		if (!caresAboutSemanticValues) return
		// Bound the mutual recursion with narrowing.  Chains of postponed
		// instructions are short; anything deeper simply waits until the value
		// is actually needed, when the emit-time refresh handles it.
		val narrowedClass = classOrNull(narrowed) ?: return
		val targets = postponedReaders[narrowedClass]
		if (targets === null) return
		// Copy, since re-narrowing can modify the index and the constraints.
		targets.toList().forEach { staleTarget ->
			// Values are resolved lazily, and the target may since have
			// been forgotten or had its instruction emitted.
			val targetClass = resolve(staleTarget)
			val state = states[targetClass] ?: return@forEach
			// A value can have a postponed instruction per kind, and the
			// narrowing may sharpen any of them.
			state.forEachRepresentation inner@{ representation, kind ->
				val postponed =
					representation.postponedInstruction ?: return@inner
				assert(postponed.writeOperands.size == 1)
				val synonym = state.synonym
				val narrowedClone = postponed.narrowedForManifest(this, synonym)
				if (narrowedClone === null) return@inner
				// Compute what the write restriction should be based on
				// narrowed reads, but don't restrict the operand (to avoid
				// staleness issues).
				val implied = narrowedClone.impliedWriteRestriction(
					narrowedClone.readOperands.map(::restrictionFor))
				val target = synonym.pickSemanticValue()
				updateRepresentation(synonym, kind.cast()) {
					postponedInstruction = narrowedClone
				}
				// isStrongerThan is reflexive, so test for an actual
				// change.
				val existing = restrictionFor(target)
				if (implied.intersection(existing) != existing)
				{
					// This may make the value constant, in which case the
					// synonym gains an L2SemanticConstant and the postponed
					// instruction becomes unnecessary.
					updateRestriction(target) { implied }
					if (restrictionFor(target).isConstant)
					{
						updateRepresentation(
							semanticValueToSynonym(target),
							kind.cast()
						) {
							postponedInstruction = null
						}
					}
				}
			}
		}
	}

	/**
	 * Answer a set of [InstructionEquivalence]s, one for each postponed
	 * [L2Instruction] in the entire manifest, capturing the [L2Synonym] that
	 * it will populate.
	 *
	 * @return
	 *   A [Set] of [InstructionEquivalence]s.
	 */
	fun allPostponedInstructions(): Set<InstructionEquivalence> = buildSet {
		states.values.forEach { state ->
			state.forEachRepresentation { representation, kind ->
				representation.postponedInstruction?.let {
					add(InstructionEquivalence(it, state.synonym))
				}
			}
		}
	}

	/**
	 * If there's a postponed instruction for the synonym containing the given
	 * semantic value, answer that instruction, otherwise `null`.
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to look up.
	 * @return
	 *   The postponed [L2Instruction] for the given semantic value, or `null`
	 *   if none exists.
	 */
	fun <K: RegisterKind<K>> postponedInstructionFor(
		semanticValue: L2SemanticValue,
		kind: K
	): L2Instruction? =
		representationOrNull(semanticValue, kind)?.postponedInstruction

	/**
	 * If there's a postponed instruction for the synonym containing the given
	 * semantic value, answer that instruction, removing it from the manifest.
	 * Otherwise answer `null`.
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to look up.
	 * @param kind
	 *   The [RegisterKind] that would be produced by the instruction to be
	 *   removed.
	 * @return
	 *   The postponed [L2Instruction] for the given semantic value, or `null`
	 *   if none existed.
	 */
	fun <K: RegisterKind<K>> removePostponedInstructionFor(
		semanticValue: L2SemanticValue,
		kind: K
	): L2Instruction?
	{
		if (!caresAboutSemanticValues) return null
		if (!hasSemanticValue(semanticValue)) return null
		val instruction = postponedInstructionFor(semanticValue, kind)
		if (instruction == null)
		{
			// Synthesize a postponed instruction to return.
			val values = stateOrNull(semanticValue)!!.members
			val defined = getDefinitions(semanticValue, kind)
				.flatMap(L2Register<*>::definitions)
				.flatMap(L2WriteOperand<*>::semanticValues)
			val notDefined = values - defined
			val restriction = restrictionFor(semanticValue)
			return when
			{
				// Everything is defined, so there's no instruction.
				notDefined.isEmpty() -> null
				restriction.isImpossible ->
				{
					// A contradiction was discovered.  We can't do a move from
					// it, but it doesn't matter – we just have to ensure the
					// manifest has recorded a contradiction for the notDefined
					// values, which we accomplish by just augmenting the
					// synonym.  There won't be an *instruction* that would
					// reconstruct this on subsequent regenerations, but the
					// impossible restriction will avoid code generation for
					// this basic block anyhow.
					agglomerateSynonym(values, restriction)
					L2_IMPOSSIBLE_CODE_CONTINUING_FOR_NOW()
				}
				// Return a move from a defined value.
				defined.isNotEmpty() ->
					kind.dynamicMove(
						defined.first(), emptySet(), this, restriction)
				restriction.isConstant ->
					kind.moveConstant(
						restriction.constantOrNull!!,
						emptySet())
				else -> null
			}
		}
		updateRepresentation(semanticValueToSynonym(semanticValue), kind) {
			postponedInstruction = null
		}
		return instruction
	}

	/** Remove all postponed instructions. */
	fun clearPostponedInstructions()
	{
		postponedReaders.clear()
		states.entries.forEach { entry ->
			entry.setValue(entry.value.withoutPostponed())
		}
	}

	/**
	 * Update the [Representation] for a given [RegisterKind] in the
	 * [ValueState] associated with the given [L2Synonym].
	 *
	 * @param synonym
	 *   The [L2Synonym] to look up.
	 * @param kind
	 *   The [RegisterKind] being updated.
	 * @param body
	 *   What to perform with the [RepresentationBuilder] as the receiver.
	 */
	private fun <K: RegisterKind<K>, Result> updateRepresentation(
		synonym: L2Synonym,
		kind: K,
		body: RepresentationBuilder<K>.() -> Result
	): Result
	{
		val valueClass = classOrNull(synonym.pickSemanticValue())
			?: newValueClass().also { fresh ->
				bind(synonym.semanticValues(), fresh)
			}
		var state = states[valueClass]
		if (state == null)
		{
			state = ValueState.newState(
				kind,
				members = synonym.semanticValues(),
				definitions = emptyList(),
				restriction = bottomRestriction,
				postponedInstruction = null)
			impossibleRestrictionCount++
			bind(synonym.semanticValues(), valueClass)
		}
		val builder = RepresentationBuilder(state, kind, synonym)
		val oldRestriction = state.restriction
		val result = builder.body()
		assert(caresAboutSemanticValues || builder.postponedInstruction == null)
		states[valueClass] = builder.toValueState()
		val newRestriction = states[valueClass]!!.restriction
		if (newRestriction != oldRestriction)
		{
			if (oldRestriction == bottomRestriction)
				impossibleRestrictionCount--
			if (newRestriction == bottomRestriction)
				impossibleRestrictionCount++
			propagateForRestrictionChange(synonym.pickSemanticValue())
		}
		return result
	}

	/**
	 * Find the [ValueState] associated with the given [valueClass], and replace
	 * it with one having a restriction intersected with the value returned by
	 * [body].
	 */
	private fun updateRestriction(
		valueClass: ValueClass,
		body: TypeRestriction.() -> TypeRestriction)
	{
		// TODO; A bit cheesy for now – this should be primary and the one
		//  taking a semanticValue should call it.
		updateRestriction(
			stateFromClass(valueClass).synonym.pickSemanticValue(),
			body)
	}

	/**
	 * Update the [TypeRestriction] in the [Representation] associated with the
	 * [L2Synonym] containing the given [L2SemanticValue].
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to look up.
	 * @param body
	 *   How to transform the restriction, taking the old one as the receiver
	 *   and answering the new one.
	 */
	fun updateRestriction(
		semanticValue: L2SemanticValue,
		body: TypeRestriction.() -> TypeRestriction)
	{
		if (!hasSemanticValue(semanticValue))
		{
			val equivalent = equivalentSemanticValue(semanticValue)
			introduceSynonym(
				setOf(semanticValue), semanticValue.defaultRestriction)
			if (equivalent != null)
			{
				mergeExistingSemanticValues(semanticValue, equivalent)
			}
		}
		// After the phase where we replace constant-valued registers with
		// definitionless constants, we may still encounter places where
		// comparison operations are attempting to narrow the restriction.
		// Ignore such attempts.  In fact, ignore anything that attempts to
		// narrow the restriction on a *semantic constant*.
		val valueClass = classOrNull(semanticValue)
			?: newValueClass().also { fresh ->
				bind(setOf(semanticValue), fresh)
			}
		var state = states[valueClass]
		if (state == null)
		{
			state = newEmptyState(
				members = setOf(semanticValue),
				restriction = bottomRestriction)
			impossibleRestrictionCount++
			bind(state.members, valueClass)
		}
		val oldRestriction = state.restriction
		val newRestriction = oldRestriction.intersection(oldRestriction.body())
		if (newRestriction != oldRestriction)
		{
			states[valueClass] = state.copy(restriction = newRestriction)
			if (oldRestriction == bottomRestriction)
				impossibleRestrictionCount--
			if (newRestriction == bottomRestriction)
				impossibleRestrictionCount++
			propagateForRestrictionChange(semanticValue)
		}
		newRestriction.constantOrNull?.let { constant ->
			val semanticConstant = constant(constant)
			if (semanticConstant !in
				semanticValueToSynonym(semanticValue).semanticValues())
			{
				agglomerateSynonym(
					listOf(semanticValue, semanticConstant),
					newRestriction)
			}
		}
	}

	/**
	 * The restriction for a [semanticValue] has just changed.  Narrow what
	 * depends on it: the postponed instructions that read it, the constant it
	 * may have become, the primitive invocations computed from it, and the
	 * arguments of the primitive invocations naming it
	 * (doc/Optimization/Level_Two/Value_manifest.md §Narrowing).
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] whose restriction was just changed.
	 */
	private fun propagateForRestrictionChange(
		semanticValue: L2SemanticValue)
	{
		val restriction = restrictionFor(semanticValue)
		// Any postponed instruction that reads this value may now compute a
		// more precise result – possibly a constant, which lets it be emitted
		// as a constant move instead of as the original computation.
		renarrowPostponedConsumersOf(semanticValue)
		// If we're at the point that we're only considering registers, don't
		// automatically introduce constant moves.
		if (caresAboutSemanticValues)
		{
			restriction.constantOrNull?.let { constant ->
				val semanticConstant= constant(constant)
				val synonym = semanticValueToSynonym(semanticValue)
				val constSynonym: L2Synonym? =
					semanticValueToSynonymOrNull(semanticConstant)
				when (constSynonym) {
					null -> extendSynonym(synonym, semanticConstant)
					else -> mergeExistingSemanticValues(
						semanticValue, semanticConstant)
				}
			}
		}
		// Anything computed *from* this value can now be recomputed from a
		// narrower argument.  This is the direction that needs the index, since
		// an invocation cannot be reached from the values it reads.
		stateOrNull(semanticValue)?.let { state ->
			// Copy the set to avoid accidental modification while iterating.
			state.usingClasses.toList().forEach { staleUsingClass ->
				renarrowUser(resolve(staleUsingClass))
			}
		}
		// Let every primitive invocation in the synonym have a chance to narrow
		// related restrictions.  This is the other direction, from a result to
		// the arguments it was computed from, and needs no index because the
		// invocation names its own arguments.
		stateOrNull(semanticValue)?.let { state ->
			state.members
				.filterIsInstance<L2SemanticPrimitiveInvocation>()
				.forEach { primInvocation ->
					primInvocation.primitive.propagateManifestRestrictions(
						primInvocation.argumentSemanticValues,
						this,
						state.restriction
					)
				}
		}
	}

	/**
	 * An argument of the [L2SemanticPrimitiveInvocation]s naming the given
	 * [ValueClass] has been narrowed, so recompute what the primitive
	 * guarantees about its result from the arguments' restrictions (see
	 * [Primitive.guaranteedRestrictionFromArguments]), and narrow the result
	 * to match.
	 *
	 * Skipped unless every argument satisfies the primitive's declared argument
	 * types.  [Primitive.guaranteedRestriction] starts from the primitive's own
	 * [restrictionGuaranteedByVM][Primitive.restrictionGuaranteedByVM], which
	 * is written on the assumption that it is being asked about a call that
	 * could actually happen, and is entitled to do things like ask a metatype
	 * for its instance; a value widened by a merge, or narrowed to ⊥ by a
	 * contradiction, can violate that.  An argument of type ⊥ is checked for
	 * separately, since ⊥ is a subtype of every declared argument type.
	 * Skipping it loses nothing: the contradiction has already made the
	 * argument's restriction impossible, which marks the position unreachable.
	 *
	 * @param usingClass
	 *   The resolved [ValueClass] of the invocations to recompute.
	 */
	private fun renarrowUser(usingClass: ValueClass)
	{
		val invocation = states[usingClass]
			?.members
			?.filterIsInstance<L2SemanticPrimitiveInvocation>()
			?.firstOrNull()
			?: return
		val primitive = invocation.primitive
		val argumentRestrictions =
			invocation.argumentSemanticValues.map(::restrictionFor)
		val argumentTypes = argumentRestrictions.map(TypeRestriction::type)
		val declaredTypes = primitive.blockTypeRestriction().argsTupleType
		if (argumentTypes.withIndex().any { (zeroIndex, argumentType) ->
				argumentType.isBottom
					|| !argumentType.isSubtypeOf(
						declaredTypes.typeAtIndex(zeroIndex + 1))
			})
		{
			return
		}
		updateRestriction(usingClass) {
			intersection(
				primitive.guaranteedRestrictionFromArguments(
					null, argumentRestrictions))
		}
	}

	/**
	 * Update the [List] of [L2Register] definitions in the [Representation]
	 * associated with the [L2Synonym] containing the given [L2SemanticValue].
	 * Note that [Representation]s are shared between manifests, so always
	 * update a copy.
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to look up.
	 * @param body
	 *   How to transform the list of definitions, taking the old list as the
	 *   receiver and answering the new list.
	 */
	fun <K: RegisterKind<K>> updateDefinitions(
		semanticValue: L2SemanticValue,
		kind: K,
		body: List<L2Register<K>>.() -> List<L2Register<K>>
	): Unit =
		updateRepresentation(semanticValueToSynonym(semanticValue), kind) {
			definitions = definitions.body()
		}

	/**
	 * Verify that this manifest is internally consistent.
	 */
	fun check()
	{
		if (!deepManifestDebugCheck) return
		checkUniqueConstantSynonyms()
		if (caresAboutSemanticValues)
		{
			assert(
				classOf.values.mapTo(mutableSetOf(), ::resolve) ==
					states.keys)
			checkInvocationArgumentsAreKnown()
			checkInvocationsAreNotTop()
			if (false)
			{
				// Too slow to leave on, even here.  Enable it when hunting a
				// phi that tries to overwrite a value at a merge point: that
				// is usually an invocation bound without being merged with a
				// congruent one, which this catches where it happens.
				checkCongruenceClosed()
			}
		}
		checkRepresentationsFitTheirKinds()
		// Aggregate: every register in the manifest, of every kind.
		val registers = states.values.flatMap(ValueState::allDefinitions)
		if (mode !is WithFixedRegisterMap)
		{
			assert(registers.size == registers.toSet().size)
		}
		// A synonym of mixed kind used to be checked for here.  It is no longer
		// representable: members are stored as canonical boxed values, and each
		// kind's spelling of them is synthesized by the corresponding
		// [Representation], so every synonym this manifest can hand out is of a
		// single kind by construction.
		val count = states.values.count(ValueState::isImpossible)
		assert(count == impossibleRestrictionCount)
		{
			"Incorrect value for hasImpossibleRestriction."
		}
	}

	/**
	 * Answer whether the receiver is at least as informative as [other], a
	 * manifest that describes an earlier or analogous point in the code
	 * (doc/Optimization/Level_Two/Post_phi_data.md §Monotonicity).
	 *
	 * Only the facts that survive any rewrite are compared: which semantic
	 * values are synonyms, and the [TypeRestriction]s bounding them.
	 * Registers, postponed instructions, and [ValueClass]es are particular to
	 * one manifest, and are ignored.  For each synonym of [other], the members
	 * that the receiver knows must be synonyms in the receiver too, with a
	 * restriction at least as strong.  A value the receiver does not know at
	 * all is not a weakening, since a value may be forgotten once nothing can
	 * read it.
	 *
	 * @param other
	 *   The [L2ValueManifest] that the receiver must be at least as strong as.
	 * @return
	 *   Whether the receiver keeps everything [other] knows about the values
	 *   they share.
	 */
	fun isStrongerThanManifest(other: L2ValueManifest): Boolean =
		weakeningsRelativeTo(other).isEmpty()

	/**
	 * Answer whether the receiver already knows everything that [data]
	 * records: every semantic value of each of its synonyms is known here, in
	 * one synonym, with a restriction at least as strong.  Unlike
	 * [isStrongerThanManifest], a value the receiver does not know counts
	 * against it, since the question is whether [data] could be discarded
	 * without losing anything.
	 *
	 * @param data
	 *   The [PostPhiData] whose facts must already be known here.
	 * @return
	 *   Whether nothing in [data] is missing from the receiver.
	 */
	fun isStrongerThanPostPhiData(data: PostPhiData): Boolean =
		weakeningsRelativeTo(
			data.restrictionsBySynonym, forgettingIsWeakening = true
		).isEmpty()

	/**
	 * Describe each way in which the receiver is weaker than [other], in the
	 * sense of [isStrongerThanManifest], for reporting a violation.
	 *
	 * @param other
	 *   The [L2ValueManifest] that the receiver should be at least as strong
	 *   as.
	 * @return
	 *   One description per weakening, empty if there is none.
	 */
	fun weakeningsRelativeTo(other: L2ValueManifest): List<String> =
		weakeningsRelativeTo(
			other.states.values.associate { it.synonym to it.restriction },
			forgettingIsWeakening = false)

	/**
	 * Describe each way in which the receiver is weaker than the given facts,
	 * each a synonym and the [TypeRestriction] bounding it.
	 *
	 * @param facts
	 *   The synonyms and restrictions the receiver should be at least as
	 *   strong as.
	 * @param forgettingIsWeakening
	 *   Whether a semantic value of [facts] that the receiver does not know
	 *   at all counts as a weakening.
	 * @return
	 *   One description per weakening, empty if there is none.
	 */
	private fun weakeningsRelativeTo(
		facts: Map<L2Synonym, TypeRestriction>,
		forgettingIsWeakening: Boolean
	): List<String> = buildList {
		facts.forEach { (synonym, restriction) ->
			val (shared, forgotten) =
				synonym.semanticValues().partition(::hasSemanticValue)
			if (forgettingIsWeakening && forgotten.isNotEmpty())
			{
				add("$synonym lost $forgotten")
			}
			if (shared.isEmpty()) return@forEach
			val ownStates = shared
				.mapTo(mutableSetOf(), ::classFor)
				.map { states[it]!! }
			if (ownStates.size > 1)
			{
				add(
					"synonym $synonym was split into " +
						ownStates.joinToString { it.synonym.toString() })
			}
			ownStates.forEach { ownState ->
				if (!ownState.restriction.isStrongerThan(restriction))
				{
					add(
						"${ownState.synonym} has restriction " +
							"${ownState.restriction}, weaker than $restriction")
				}
			}
		}
	}

	/**
	 * Answer the set of [L2SemanticValue]s that are known to this manifest in
	 * any way, whether currently assigned to registers, or ready to be
	 * populated by a postponed instruction, automatic move, or automatic
	 * constant move.
	 */
	fun liveOrPostponedSemanticValues(): Set<L2SemanticValue> =
		states.values.flatMapTo(mutableSetOf(), ValueState::members)

	/**
	 * Look up the given [L2SemanticValue], answering the [L2Synonym]
	 * that's bound to it.  Answer `null` if it's not found.
	 *
	 * @param semanticValue
	 *   The semantic value to look up.
	 * @return
	 *   The [L2Synonym] bound to that semantic value, or `null`.
	 */
	fun semanticValueToSynonymOrNull(
		semanticValue: L2SemanticValue
	): L2Synonym? = stateOrNull(semanticValue)?.synonym

	/**
	 * Answer the [ValueClass] that the given class has been merged into,
	 * following and compacting the chain of [forward] links.
	 *
	 * @param valueClass
	 *   A possibly stale [ValueClass].
	 * @return
	 *   The live [ValueClass] representing the same value.
	 */
	fun resolve(valueClass: ValueClass): ValueClass
	{
		var target = forward[valueClass] ?: return valueClass
		while (true)
		{
			target = forward[target] ?: break
		}
		// Path compression.  Rewrite every link on the way to the root.
		var link = valueClass
		while (link != target)
		{
			val next = forward[link]!!
			forward[link] = target
			link = next
		}
		return target
	}

	/**
	 * Answer the live [ValueClass] of the given [L2SemanticValue], or
	 * `null` if this manifest doesn't know the value.
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to look up.
	 * @return
	 *   Its [ValueClass], or `null`.
	 */
	private fun classOrNull(
		semanticValue: L2SemanticValue
	): ValueClass? = classOf[semanticValue]?.let(::resolve)

	/**
	 * Answer the live [ValueClass] of the given [L2SemanticValue].  Fail
	 * if the value is unknown to this manifest.
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to look up.
	 * @return
	 *   Its [ValueClass].
	 */
	private fun classFor(
		semanticValue: L2SemanticValue
	): ValueClass = classOrNull(semanticValue)!!

	/**
	 * Answer the [ValueState] recording the given [L2SemanticValue], or
	 * `null` if this manifest doesn't know the value.
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to look up.
	 * @return
	 *   Its [ValueState], or `null`.
	 */
	fun stateOrNull(
		semanticValue: L2SemanticValue
	): ValueState? = classOrNull(semanticValue)?.let(states::get)

	/**
	 * Bind the given [L2SemanticValue]s to the given [ValueClass],
	 * replacing any prior binding.
	 *
	 * @param semanticValues
	 *   The [L2SemanticValue]s to bind.
	 * @param valueClass
	 *   The [ValueClass] to bind them to.
	 */
	private fun bind(
		semanticValues: Iterable<L2SemanticValue>,
		valueClass: ValueClass)
	{
		val orphanedClasses = mutableSetOf<ValueClass>()
		semanticValues.forEach { semanticValue ->
			val oldClass = classOf[semanticValue]
			if (oldClass != null && oldClass != valueClass)
			{
				// Track the old class; we'll check if it's orphaned after all
				// rebindings
				orphanedClasses.add(oldClass)
			}
			classOf[semanticValue] = valueClass
		}
		// After rebinding, check if any of the old classes have become
		// orphaned.  The invocations recorded as reading an orphaned class
		// read its values, which are now in the new class, so they become the
		// new class's users.
		orphanedClasses.forEach { oldClass ->
			if (oldClass !in classOf.values)
			{
				// This class is no longer referenced by any semantic value
				val oldUsers = states[oldClass]?.usingClasses.orEmpty()
				states[valueClass]?.let { state ->
					states[valueClass] = state.copy(
						usingClasses = state.usingClasses + oldUsers)
				}
				forwardClass(valueClass, oldClass)
			}
		}
		// If a value is computed from others, index it under each of them.
		// This is done for every member as it is bound, which is the one place
		// every class membership passes through, so the index cannot drift out
		// of step with the memberships it describes.  It is done only once
		// every member is bound, so that an argument bound in the same batch is
		// found in its new class, not one it is leaving.
		semanticValues.forEach { semanticValue ->
			semanticValue.recordUsesIn(this, valueClass)
		}
	}

	/**
	 * Index the given [L2SemanticPrimitiveInvocation]'s [ValueClass] under each
	 * of the values it reads, **introducing an argument's class if this
	 * manifest does not have one**.  Called by the invocation as it is bound;
	 * see [L2SemanticValue.recordUsesIn].
	 *
	 * Keeping the argument is the whole point.  An invocation is only
	 * meaningful relative to what it reads, and the arguments' classes are what
	 * carry the synonymy that makes two invocations equal.  If `x` and `y` have
	 * had their tags computed separately and are then discovered to be equal,
	 * merging their classes is what makes `Tag(x)` and `Tag(y)` synonymous; if
	 * `x` and `y` were subsequently dropped for being dead, that synonymy could
	 * only survive in a class common to both.
	 *
	 * An argument introduced here gets no definition – it is an anchor, not a
	 * value anyone will read – and its default restriction, which asserts that
	 * nothing at all is known about it.  That is untrue and contagious, since
	 * everything computed from it inherits the ⊤, so the primitive is
	 * immediately asked what its result implies about its arguments.  Knowing a
	 * value's [TypeTag] says a great deal about the value, and that is how it
	 * gets said.
	 *
	 * @param invocation
	 *   The [L2SemanticPrimitiveInvocation] just bound.
	 * @param invocationClass
	 *   The [ValueClass] it was bound to.
	 */
	fun recordInvocationUse(
		invocation: L2SemanticPrimitiveInvocation,
		invocationClass: ValueClass)
	{
		if (!caresAboutSemanticValues) return
		var introducedAnyArgument = false
		invocation.argumentSemanticValues.forEach { argument ->
			val argumentClass = classOrNull(argument)
				?: run {
					// The argument is not (yet) known here.  That happens when
					// a value is named only by something computed from it - a
					// tag computed for a dispatch on a value that has no
					// register of its own yet - and at a merge, where
					// mergeIncomingPostponedInstructions brings a postponed
					// instruction's result across before populateForMerge
					// populates the ordinary values.
					introduceSynonym(
						setOf(argument), argument.defaultRestriction)
					introducedAnyArgument = true
					classFor(argument)
				}
			states[argumentClass]?.let { state ->
				states[argumentClass] = state.copy(
					usingClasses = state.usingClasses + invocationClass)
			}
		}
		if (introducedAnyArgument)
		{
			states[resolve(invocationClass)]?.let { state ->
				invocation.primitive.propagateManifestRestrictions(
					invocation.argumentSemanticValues, this, state.restriction)
			}
		}
	}

	/**
	 * Record that [loser] has been merged into [winner], so that any
	 * [L2SemanticValue] still bound to [loser] resolves to [winner].  The
	 * loser's entry in [states] is removed; the caller is responsible for
	 * having already folded its contents into the winner's.
	 *
	 * @param winner
	 *   The surviving [ValueClass].
	 * @param loser
	 *   The [ValueClass] being merged away.
	 */
	private fun forwardClass(winner: ValueClass, loser: ValueClass)
	{
		if (winner == loser) return
		states.remove(loser)
		forward[loser] = winner
		postponedReaders.remove(loser)?.let { consumers ->
			postponedReaders.getOrPut(winner, ::mutableSetOf).addAll(consumers)
		}
	}

	/**
	 * Congruence: if two classes are the same value, then two invocations of
	 * one primitive that read them are the same value as well.  Merge each such
	 * group of users, having just merged the values they read.
	 *
	 * Note that this direction only – merging arguments merges the invocations
	 * that read them, never the converse, since a primitive is not injective.
	 *
	 * Every invocation among a user's members is considered, not just one,
	 * since a class can be named by invocations of several primitives.  An
	 * invocation with an argument unknown to this manifest is skipped, since
	 * two unknown arguments say nothing about each other.
	 *
	 * @param usingClasses
	 *   The [ValueClass]es of the invocations reading the merged value.
	 */
	private fun mergeCongruentUsers(usingClasses: Set<ValueClass>)
	{
		if (usingClasses.size < 2) return
		usingClasses
			.map(::resolve)
			.distinct()
			.flatMap { usingClass ->
				states[usingClass]?.members.orEmpty()
					.filterIsInstance<L2SemanticPrimitiveInvocation>()
					.mapNotNull { invocation ->
						val argumentClasses = invocation.argumentSemanticValues
							.map { classOrNull(it) ?: return@mapNotNull null }
						(invocation.primitive to argumentClasses) to usingClass
					}
			}
			.groupBy({ it.first }, { it.second })
			.values
			.forEach { group -> group.zipWithNext(::mergeValueClasses) }
	}

	/**
	 * Merge two [ValueClass]es that have been shown to describe the same value,
	 * folding the second into the first.  Then merge any users that have become
	 * congruent, and propagate the merged restriction if it is narrower than
	 * either class's was (doc/Optimization/Level_Two/Value_manifest.md
	 * §Merging).
	 *
	 * Either class may have been merged away already, in which case it is
	 * resolved first, and merging a class with itself does nothing.
	 *
	 * @param survivor
	 *   The [ValueClass] that absorbs the other.
	 * @param loser
	 *   The [ValueClass] to merge away.
	 */
	private fun mergeValueClasses(survivor: ValueClass, loser: ValueClass)
	{
		val winner = resolve(survivor)
		val other = resolve(loser)
		if (winner == other) return
		val winnerState = states[winner]!!
		val loserState = states[other]!!
		val members = winnerState.members + loserState.members
		val restriction =
			winnerState.restriction.intersection(loserState.restriction)
		val sources = listOf(winnerState, loserState)
		val usingClasses = winnerState.usingClasses + loserState.usingClasses
		forwardClass(winner, other)
		states[winner] = ValueState(
			members,
			restriction,
			mergedRepresentation(BOXED_KIND, sources, restriction),
			mergedRepresentation(INTEGER_KIND, sources, restriction),
			mergedRepresentation(FLOAT_KIND, sources, restriction),
			usingClasses)
		if (winnerState.isImpossible) impossibleRestrictionCount--
		if (loserState.isImpossible) impossibleRestrictionCount--
		if (restriction.isImpossible) impossibleRestrictionCount++
		// Rebinding the loser's members is not needed for lookup, since their
		// class forwards to the winner, but it indexes any invocation among
		// them under its arguments' classes again.
		bind(loserState.members, winner)
		mergeCongruentUsers(usingClasses)
		if (restriction != winnerState.restriction
			|| restriction != loserState.restriction)
		{
			// The merge is a narrowing of at least one of the two values, and
			// may even have made it a constant.
			propagateForRestrictionChange(members.first())
		}
	}

	/**
	 * Look up the given [L2SemanticValue], answering the [L2Synonym] that's
	 * bound to it.  Fail if it's not found.
	 *
	 * @param semanticValue
	 *   The semantic value to look up.
	 * @return
	 *   The [L2Synonym] bound to that semantic value.
	 */
	fun semanticValueToSynonym(
		semanticValue: L2SemanticValue
	): L2Synonym = semanticValueToSynonymOrNull(semanticValue)!!

	/**
	 * Capture information about a new [L2Synonym] and its [TypeRestriction].
	 * It's an error if any of the provided [L2SemanticValue]s are already bound
	 * to other synonyms in this manifest.
	 *
	 * @param semanticValues
	 *   The new [L2SemanticValue]s to place in the new synonym.
	 * @param restriction
	 *   The [TypeRestriction] to constrain the new synonym.
	 */
	fun introduceSynonym(
		semanticValues: Iterable<L2SemanticValue>,
		restriction: TypeRestriction)
	{
		assert(semanticValues.none(::hasSemanticValue))
		val valueClass = newValueClass()
		states[valueClass] = newEmptyState(
			semanticValues.toSet(),
			restriction)
		if (restriction.isImpossible) impossibleRestrictionCount++
		bind(semanticValues, valueClass)
		// This joins the constant's class if the restriction is a constant.
		updateRestriction(valueClass) { restriction }
		mergeWithCongruentInvocations(semanticValues)
	}

	/**
	 * Merge the class of each [L2SemanticPrimitiveInvocation] among the given
	 * newly bound [L2SemanticValue]s with the class of any invocation already
	 * present that is congruent with it: the same primitive, reading the same
	 * classes.  Such an invocation would be found among the users of its
	 * arguments.
	 *
	 * Merging argument classes merges the invocations that read them (see
	 * [mergeCongruentUsers]), but that only covers invocations present when
	 * the arguments merge.  An invocation that arrives after its arguments are
	 * already synonyms has to be checked as it is bound, whatever path binds
	 * it, or two classes describe one value.  A later merge point that unifies
	 * them would then find both classes already holding registers.
	 *
	 * Users are only indexed while semantic values are being tracked, so this
	 * does nothing otherwise.
	 *
	 * @param semanticValues
	 *   The [L2SemanticValue]s just bound.
	 */
	private fun mergeWithCongruentInvocations(
		semanticValues: Iterable<L2SemanticValue>)
	{
		if (!caresAboutSemanticValues) return
		semanticValues
			.filterIsInstance<L2SemanticPrimitiveInvocation>()
			.forEach { invocation ->
				val argumentClasses =
					invocation.argumentSemanticValues.map(::classFor)
				// Congruence is already closed, so at most one other class
				// holds an invocation congruent with this one.
				congruentClassesOf(invocation, argumentClasses)
					.firstOrNull { it != classFor(invocation) }
					?.let { mergeValueClasses(it, classFor(invocation)) }
			}
	}

	/**
	 * Answer the [ValueClass]es holding an invocation of the given
	 * invocation's primitive whose arguments are in the given classes, which
	 * may include the invocation's own class if it is bound.  Each such
	 * invocation reads every one of the classes, so it is among the users of
	 * each (see [ValueState.usingClasses]); only those of the class with the
	 * fewest users are examined.
	 *
	 * @param invocation
	 *   The [L2SemanticPrimitiveInvocation] whose congruent invocations to
	 *   find.
	 * @param argumentClasses
	 *   The live [ValueClass]es of its arguments, in order.
	 * @return
	 *   The live classes holding a congruent invocation, without duplicates.
	 */
	private fun congruentClassesOf(
		invocation: L2SemanticPrimitiveInvocation,
		argumentClasses: List<ValueClass>
	): List<ValueClass>
	{
		val fewestUsers = argumentClasses
			.map { states[it]!!.usingClasses }
			.minByOrNull { it.size }
			?: return emptyList()
		return fewestUsers
			.map(::resolve)
			.distinct()
			.filter { usingClass ->
				states[usingClass]?.members.orEmpty().any { member ->
					member is L2SemanticPrimitiveInvocation
						&& member.primitive === invocation.primitive
						&& member.argumentSemanticValues
							.map(::classOrNull) == argumentClasses
				}
			}
	}

	/**
	 * Answer whether the [L2SemanticValue] is known to this manifest, whether
	 * or not any register holds it (doc/Optimization/Level_Two/
	 * Value_manifest.md §Data model.Known and live).
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue].
	 * @return
	 *   Whether this semantic value is known to this manifest, due to a
	 *   previous instruction that wrote it, or its synonymy with a previously
	 *   written instruction's written value, or the presence of a postponed
	 *   instruction, or the fact of an [L2BasicBlock.postPhiData] causing it to
	 *   come into existence.
	 */
	fun hasSemanticValue(semanticValue: L2SemanticValue): Boolean =
		semanticValue in classOf

	/**
	 * Answer whether the [L2SemanticValue] is live in the given [kind]: known
	 * to this manifest, with some register of that kind holding its class.
	 * The register need not have been written under this exact name, since
	 * every member of a class names the same value
	 * (doc/Optimization/Level_Two/Value_manifest.md §Data model.Known and
	 * live).
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue].
	 * @param kind
	 *   The [RegisterKind] for which a live value is sought.
	 * @return
	 *   Whether a register of the requested [kind] holds this value.
	 */
	fun <K: RegisterKind<K>> hasLiveSemanticValue(
		semanticValue: L2SemanticValue,
		kind: K
	): Boolean = stateOrNull(semanticValue).notNullAnd {
		kind.representationIn(this).definitions.isNotEmpty()
	}

	/**
	 * Answer whether the [L2SemanticValue] is live in at least one
	 * [RegisterKind]: known to this manifest, with some register of any kind
	 * holding its class (doc/Optimization/Level_Two/Value_manifest.md §Data
	 * model.Known and live).
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue].
	 * @return
	 *   Whether a register of any kind holds this value.
	 */
	fun hasLiveSemanticValueInAnyKind(
		semanticValue: L2SemanticValue
	): Boolean = stateOrNull(semanticValue).notNullAnd {
		allDefinitions.isNotEmpty()
	}

	/**
	 * Answer whether code could produce the [L2SemanticValue], boxed, at this
	 * point, without failing and without side effects.  A value is producible
	 * when a register of any kind holds it, since boxing an unboxed value
	 * cannot fail; when it is a semantic constant, or restricted to a single
	 * value; when it has a postponed instruction of any kind; or when it, or
	 * another member of its synonym, is a primitive invocation whose arguments
	 * are themselves producible (see [producibleInvocationFor]).  The
	 * invocation case, the only recursive one, is tried last.
	 *
	 * Producing a value in an `int` or `float` register additionally requires
	 * that its restriction fit that kind, since unboxing is not checked at run
	 * time (doc/Optimization/Level_Two/Value_manifest.md §Restrictions.The int
	 * register invariant).
	 *
	 * Being known is not enough: a manifest can know a value, and what it is
	 * restricted to, with nothing able to produce it
	 * (doc/Optimization/Level_Two/Value_manifest.md §Data model.Producible).
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to test.  It need not be known to this manifest.
	 * @return
	 *   Whether the value could be produced.
	 */
	fun isProducible(semanticValue: L2SemanticValue): Boolean =
		isProducible(semanticValue, mutableSetOf())

	/**
	 * Answer whether the [L2SemanticValue] is [producible][isProducible],
	 * given that the values in [inProgress] are already being checked
	 * further up the recursion.
	 *
	 * The recursive case is a primitive invocation naming the value: the value
	 * itself, or any member of its synonym, since every member names the same
	 * value.  A value already being checked does not count as producible
	 * along the path that reached it again, which ends cycles such as the
	 * synonym `{x, x + 0}`, whose invocation reads `x` itself.
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to test.
	 * @param inProgress
	 *   The [ValueClass]es, or the unknown values themselves, already being
	 *   checked.
	 * @return
	 *   Whether the value could be produced.
	 */
	private fun isProducible(
		semanticValue: L2SemanticValue,
		inProgress: MutableSet<Any>
	): Boolean = when
	{
		hasLiveSemanticValueInAnyKind(semanticValue) -> true
		semanticValue.isConstant -> true
		stateOrNull(semanticValue)?.restriction?.isConstant == true -> true
		hasPostponedInstructionInAnyKind(semanticValue) -> true
		else ->
			producibleInvocationFor(semanticValue, inProgress) !== null
	}

	/**
	 * Answer a primitive invocation naming the [L2SemanticValue], either the
	 * value itself or a member of its synonym, whose arguments are all
	 * [producible][isProducible], or `null` if there is none.  Running that
	 * invocation produces the value.
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to produce.
	 * @return
	 *   An [L2SemanticPrimitiveInvocation] that produces it, or `null`.
	 */
	fun producibleInvocationFor(
		semanticValue: L2SemanticValue
	): L2SemanticPrimitiveInvocation? =
		producibleInvocationFor(semanticValue, mutableSetOf())

	/**
	 * Answer a primitive invocation naming the [L2SemanticValue] whose
	 * arguments are all producible, given that the values in [inProgress] are
	 * already being checked further up the recursion.
	 *
	 * An invocation is assumed to be built only where running it cannot fail,
	 * and to stay that way.  Its arguments' types cannot always show it: a
	 * subscript is known to be in bounds only on the passing side of a bounds
	 * check, which no type expresses, and a control flow merge can widen
	 * arguments whose combinations along each incoming path could not fail.
	 *
	 * Only an invocation of an [Isolated] primitive is produced, since it may
	 * be produced in a freeze subgraph, which has no interpreter.
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to produce.
	 * @param inProgress
	 *   The [ValueClass]es, or the unknown values themselves, already being
	 *   checked.
	 * @return
	 *   An [L2SemanticPrimitiveInvocation] that produces it, or `null`.
	 */
	private fun producibleInvocationFor(
		semanticValue: L2SemanticValue,
		inProgress: MutableSet<Any>
	): L2SemanticPrimitiveInvocation?
	{
		val key: Any = classOrNull(semanticValue) ?: semanticValue
		if (!inProgress.add(key)) return null
		try
		{
			val names =
				stateOrNull(semanticValue)?.members ?: setOf(semanticValue)
			return names
				.filterIsInstance<L2SemanticPrimitiveInvocation>()
				.firstOrNull { invocation ->
					invocation.primitive is Isolated
						&& invocation.argumentSemanticValues.all {
							isProducible(it, inProgress)
						}
				}
		}
		finally
		{
			inProgress.remove(key)
		}
	}

	/**
	 * Answer whether the [L2SemanticValue] has a postponed instruction that
	 * would produce it in a register of any kind.
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to test.
	 * @return
	 *   Whether some kind's representation of it is postponed.
	 */
	private fun hasPostponedInstructionInAnyKind(
		semanticValue: L2SemanticValue
	): Boolean = postponedInstructionFor(semanticValue, BOXED_KIND) !== null
		|| postponedInstructionFor(semanticValue, INTEGER_KIND) !== null
		|| postponedInstructionFor(semanticValue, FLOAT_KIND) !== null

	/**
	 * Answer whether a value of the receiver type can be held in a register of
	 * the given [kind]: any value can be boxed, an `int` register holds values
	 * within `i64`, and a `float` register holds `double`s.
	 *
	 * @param kind
	 *   The [RegisterKind] to test.
	 * @return
	 *   Whether every value of the receiver type fits that kind.
	 */
	private fun A_Type.fitsIn(kind: RegisterKind<*>): Boolean = when (kind)
	{
		BOXED_KIND -> true
		INTEGER_KIND -> isSubtypeOf(i64)
		FLOAT_KIND -> isSubtypeOf(DOUBLE())
	}

	/**
	 * Given an [L2SemanticValue], see if there's already an equivalent one in
	 * this manifest.  If an [L2SemanticPrimitiveInvocation] is supplied, look
	 * for a recursively synonymous one.
	 *
	 * Answer the extant [L2SemanticValue] if found, otherwise answer `null`.
	 * Note that there may be multiple [L2SemanticPrimitiveInvocation]s that are
	 * equivalent, in which case an arbitrary (and not necessarily stable) one
	 * is chosen.
	 *
	 * The value found is only known, and may be produced by a postponed
	 * instruction.  That is what a caller that reads the value wants, since
	 * reading it forces the postponed instruction to be emitted; a caller that
	 * needs a register already holding it uses [equivalentLiveSemanticValue]
	 * instead (doc/Optimization/Level_Two/Value_manifest.md §Data model.Known
	 * and live).
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to look up.
	 * @return
	 *   An [L2SemanticValue] from this manifest which is equivalent to the
	 *   given one, or `null` if no such value is in the manifest.
	 */
	fun <K: RegisterKind<K>> equivalentSemanticValue(
		semanticValue: L2SemanticValue
	): L2SemanticValue?
	{
		if (hasSemanticValue(semanticValue))
		{
			// It already exists in exactly the form given, which is the vast
			// majority of cases.
			return semanticValue
		}
		indexedEquivalentsOf(semanticValue)?.let { return it.firstOrNull() }
		// Without the index, examine every value.
		val onlyClass = classRestrictingSearchFor(semanticValue)
		return classOf.keys.firstOrNull { other ->
			(onlyClass === null || other.javaClass === onlyClass)
				&& isEquivalentSemanticValue(semanticValue, other)
		}.cast()
	}

	/**
	 * Answer the [L2SemanticValue]s of this manifest that are equivalent to the
	 * given one (see [isEquivalentSemanticValue]), found through the value
	 * classes rather than by examining every value, or `null` if this manifest
	 * does not keep what that takes, and every value must be examined
	 * (doc/Optimization/Level_Two/Value_manifest.md §Equivalence search).
	 *
	 * While semantic values are tracked, the manifest keeps three facts that
	 * make the classes enough:
	 *  * a value known to be a constant shares a class with that constant's
	 *    [L2SemanticConstant],
	 *  * congruent invocations share a class (see [mergeCongruentUsers]), and
	 *  * every bound invocation's arguments are bound too, and each argument's
	 *    class records the classes of the invocations that read it, as its
	 *    [ValueState.usingClasses].
	 *
	 * So a value present here is equivalent to exactly the members of its
	 * class.  An absent invocation is equivalent to the invocations of its
	 * primitive whose arguments are in the classes of its own arguments'
	 * equivalents, so if some argument has no equivalent here, neither does
	 * the invocation.  Any other absent value is equivalent to nothing here.
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] whose equivalents to find.
	 * @return
	 *   The equivalent values, or `null` if they cannot be found this way.
	 */
	private fun indexedEquivalentsOf(
		semanticValue: L2SemanticValue
	): List<L2SemanticValue>?
	{
		if (!caresAboutSemanticValues) return null
		val equivalents = when (val ownClass = classOrNull(semanticValue))
		{
			null -> when (semanticValue)
			{
				is L2SemanticPrimitiveInvocation ->
				{
					val argumentClasses = semanticValue.argumentSemanticValues
						.map { argument ->
							classOrNull(argument)
								?: indexedEquivalentsOf(argument)!!
									.firstOrNull()
									?.let(::classFor)
								?: return emptyList()
						}
					congruentClassesOf(semanticValue, argumentClasses)
						.flatMap { congruentClass ->
							states[congruentClass]!!.members.filter {
								it is L2SemanticPrimitiveInvocation
									&& it.primitive === semanticValue.primitive
									&& it.argumentSemanticValues
										.map(::classOrNull) == argumentClasses
							}
						}
				}
				else -> emptyList()
			}
			else -> states[ownClass]!!.members.toList()
		}
		if (deepManifestDebugCheck)
		{
			// The scan's pairwise test can miss an invocation whose argument
			// is a synonym of an equivalent invocation rather than one itself,
			// which the classes find, so the index may find more.  It must
			// never find less.
			val scanned = classOf.keys.filter {
				isEquivalentSemanticValue(semanticValue, it)
			}
			check(equivalents.containsAll(scanned)) {
				"indexed equivalents of $semanticValue were $equivalents, " +
					"but a scan found $scanned"
			}
		}
		return equivalents
	}

	/**
	 * If a search for something equivalent to the given [L2SemanticValue] can
	 * safely be narrowed to candidates having one particular concrete class,
	 * answer that class, otherwise answer `null` to indicate that every
	 * candidate must be considered.
	 *
	 * [isEquivalentSemanticValue] can only relate two semantic values of
	 * differing concrete classes in three ways:
	 *  * the shared-synonym test, which requires the probe to be present in
	 *    this manifest already,
	 *  * the case where the probe is an [L2SemanticConstant], which can match
	 *    any value whose restriction is that same constant, and
	 *  * the case where the *candidate* is an [L2SemanticConstant], which
	 *    likewise requires the probe to be present in this manifest.
	 *
	 * When the probe is absent and is not itself a constant, none of the three
	 * applies, and the remaining cases – equality and the recursion through
	 * the arguments of two primitive invocations – both require the values to
	 * have the same (final) class.  Filtering candidates preserves their
	 * relative order, and any candidate that could have matched is retained,
	 * so the value chosen is unchanged
	 * (doc/Optimization/Level_Two/Value_manifest.md §Equivalence search).
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] being searched for.
	 * @return
	 *   The only concrete class worth examining, or `null` if all candidates
	 *   must be examined.
	 */
	private fun classRestrictingSearchFor(
		semanticValue: L2SemanticValue
	): Class<out L2SemanticValue>? = when
	{
		semanticValue is L2SemanticConstant -> null
		hasSemanticValue(semanticValue) -> null
		else -> semanticValue.javaClass
	}

	/**
	 * Given an [L2SemanticValue], see if there's already an equivalent one
	 * in this manifest that is [live][hasLiveSemanticValue] in the specified
	 * [kind][RegisterKind]: some register of that kind holds it.  If an
	 * [L2SemanticPrimitiveInvocation] is supplied, look for a recursively
	 * synonymous one.  A caller that only reads the value should use
	 * [equivalentSemanticValue] instead
	 * (doc/Optimization/Level_Two/Value_manifest.md §Data model.Known and
	 * live).
	 *
	 * Answer the extant [L2SemanticValue] if found, otherwise answer `null`.
	 * Note that there may be multiple [L2SemanticPrimitiveInvocation]s that are
	 * equivalent, in which case an arbitrary (and not necessarily stable) one
	 * is chosen.
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to look up.
	 * @param kind
	 *   The [RegisterKind] for which to look for a register.
	 * @return
	 *   An [L2SemanticValue] from this manifest which is equivalent to the
	 *   given one and held in a register of the requested [kind], or `null` if
	 *   there is no such value.
	 */
	fun <K: RegisterKind<K>> equivalentLiveSemanticValue(
		semanticValue: L2SemanticValue,
		kind: K
	): L2SemanticValue?
	{
		if (hasLiveSemanticValue(semanticValue, kind)) return semanticValue
		indexedEquivalentsOf(semanticValue)?.let { equivalents ->
			return equivalents.firstOrNull { hasLiveSemanticValue(it, kind) }
		}
		// Without the index, examine every value.  Note that the probe may be
		// present in the manifest but not live, in which case the search
		// cannot be narrowed by class, since the shared-synonym test can then
		// match a candidate of some other class.
		val onlyClass = classRestrictingSearchFor(semanticValue)
		return classOf.keys.firstOrNull { other ->
			(onlyClass === null || other.javaClass === onlyClass)
				&& isEquivalentSemanticValue(semanticValue, other)
				&& hasLiveSemanticValue(other, kind)
		}
	}

	/**
	 * Given two [L2SemanticValue]s, see if they represent the same value in
	 * this manifest: they are equal, they are synonyms, one is a semantic
	 * constant and the other's restriction is that constant, or they are
	 * invocations of one primitive with recursively equivalent arguments.
	 *
	 * @param semanticValue
	 *   The first [L2SemanticValue] to compare.
	 * @param otherSemanticValue
	 *   The second [L2SemanticValue] to compare.
	 * @return
	 *   True iff the two semantic values represent the same value in this
	 *   manifest.
	 */
	fun isEquivalentSemanticValue(
		semanticValue: L2SemanticValue,
		otherSemanticValue: L2SemanticValue
	): Boolean
	{
		if (semanticValue == otherSemanticValue) return true
		val ownClass = classOrNull(semanticValue)
		if (ownClass != null && ownClass == classOrNull(otherSemanticValue))
		{
			// They're already synonyms of each other.
			return true
		}
		when
		{
			semanticValue is L2SemanticConstant ->
			{
				if (!hasSemanticValue(otherSemanticValue)) return false
				val otherRestriction = restrictionFor(otherSemanticValue)
				if (otherRestriction.constantOrNull
					.notNullAnd { equals(semanticValue.value) })
				{
					return true
				}
			}
			otherSemanticValue is L2SemanticConstant ->
			{
				if (!hasSemanticValue(semanticValue)) return false
				val restriction = restrictionFor(semanticValue)
				if (restriction.constantOrNull
					.notNullAnd { equals(otherSemanticValue.value) })
				{
					return true
				}
			}
			semanticValue is L2SemanticPrimitiveInvocation &&
				otherSemanticValue is L2SemanticPrimitiveInvocation &&
				semanticValue.primitive == otherSemanticValue.primitive ->
			{
				// They're invocations of the same primitive, so see if the
				// arguments happen to correspond.  A variadic primitive, such
				// as P_CreateTuple, may be invoked with different numbers of
				// arguments, and those invocations never correspond.
				val arguments = semanticValue.argumentSemanticValues
				val otherArguments = otherSemanticValue.argumentSemanticValues
				return arguments.size == otherArguments.size
					&& arguments.zip(otherArguments).all { (a, b) ->
						isEquivalentSemanticValue(a, b)
					}
			}
		}
		// We couldn't find a way in which they're equal.
		return false
	}

	/**
	 * Combine what several [ValueState]s know about one [RegisterKind] into the
	 * single [Representation] that the merged value has in that kind.
	 *
	 * The rule is the same for every kind, and is therefore expressed once:
	 * every register of that kind holds the merged value, and the value needs
	 * a postponed instruction to populate it only where no register does yet,
	 * and only when it is neither impossible nor a known constant, which the
	 * generator can produce in any kind directly
	 * (doc/Optimization/Level_Two/Value_manifest.md §Merging).
	 *
	 * @param kind
	 *   The [RegisterKind] to reconcile.
	 * @param sources
	 *   The [ValueState]s being merged.
	 * @param restriction
	 *   The [TypeRestriction] bounding the merged value.
	 * @return
	 *   The merged [Representation] for that kind.
	 */
	private fun <K: RegisterKind<K>> mergedRepresentation(
		kind: K,
		sources: List<ValueState>,
		restriction: TypeRestriction
	): Representation<K>
	{
		val present = sources
			.map(kind::representationIn)
			.filterNot(Representation<K>::isAbsent)
		if (present.isEmpty()) return emptyRepresentation()
		// After coloring, the same register can appear in more than one.
		val definitions = present
			.flatMap(Representation<K>::definitions)
			.distinct()
		val postponedInstruction = when
		{
			// The graph is held together by registers instead.
			!caresAboutSemanticValues -> null
			definitions.isNotEmpty() -> null
			restriction.isImpossible -> null
			restriction.isConstant -> null
			// They all populate the same value, so any of them will do.
			else -> present.firstNotNullOfOrNull(
				Representation<K>::postponedInstruction)
		}
		return Representation(definitions, postponedInstruction)
	}

	/**
	 * Make the given [L2SemanticValue]s synonyms of each other: merge the
	 * classes of those this manifest already knows, add those it does not, and
	 * narrow the resulting value by [baseRestriction]
	 * (doc/Optimization/Level_Two/Value_manifest.md §Merging).
	 *
	 * @param semanticValues
	 *   The [L2SemanticValue]s known to denote one value.  There must be at
	 *   least one.
	 * @param baseRestriction
	 *   A [TypeRestriction] that the value is known to satisfy.
	 */
	fun agglomerateSynonym(
		semanticValues: Iterable<L2SemanticValue>,
		baseRestriction: TypeRestriction)
	{
		val constant = baseRestriction.constantOrNull
		if (constant != null && semanticValues.none { it.isConstant })
		{
			// Recurse, but with the semantic constant present.
			agglomerateSynonym(
				semanticValues + constant(constant),
				baseRestriction)
			return
		}
		val existingClasses = mutableSetOf<ValueClass>()
		val strandedValues = mutableSetOf<L2SemanticValue>()
		semanticValues.forEach { sv ->
			classOrNull(sv)?.let(existingClasses::add)
				?: strandedValues.add(sv)
		}
		// Common path, synonym already exists.
		if (existingClasses.size == 1 && strandedValues.isEmpty())
		{
			if (!restrictionFor(semanticValues.first())
					.isStrongerThan(baseRestriction))
			{
				updateRestriction(semanticValues.first()) {
					baseRestriction
				}
			}
			return
		}

		// A semantic constant says exactly what the value is.
		val restriction = strandedValues
			.firstNotNullOfOrNull(L2SemanticValue::constantRestrictionOrNull)
			?.intersection(baseRestriction)
			?: baseRestriction
		if (existingClasses.isEmpty())
		{
			introduceSynonym(strandedValues, restriction)
			return
		}
		val survivor = existingClasses.first()
		var narrowedEarly = false
		if (strandedValues.isNotEmpty())
		{
			// Narrow the surviving class as its members are added, before
			// binding them.  Binding a primitive invocation propagates the
			// class's restriction to the invocation's arguments, and an interim
			// restriction, such as the ⊤ of an argument introduced as an
			// anchor, says nothing true about them.  The change is propagated
			// below, once the class is complete.
			val state = states[survivor]!!
			val narrowed = state.restriction.intersection(restriction)
			if (narrowed != state.restriction)
			{
				narrowedEarly = true
				if (state.isImpossible) impossibleRestrictionCount--
				if (narrowed.isImpossible) impossibleRestrictionCount++
			}
			states[survivor] = state
				.withMembers(state.members + strandedValues)
				.copy(restriction = narrowed)
			bind(strandedValues, survivor)
			mergeWithCongruentInvocations(strandedValues)
		}
		existingClasses.drop(1).forEach { mergeValueClasses(survivor, it) }
		if (narrowedEarly)
		{
			propagateForRestrictionChange(
				stateFromClass(resolve(survivor)).synonym.pickSemanticValue())
		}
		updateRestriction(resolve(survivor)) { restriction }
	}

	/**
	 * Merge a new [L2SemanticValue] into an existing [L2Synonym]. Update
	 * the manifest to reflect the merge.
	 *
	 * Note that because the [L2SemanticValue] is new, we don't have to
	 * check for existing [L2SemanticPrimitiveInvocation]s becoming synonyms of
	 * each other, which is much faster than the general case in
	 * [mergeExistingSemanticValues].
	 *
	 * @param existingSynonym
	 *   An existing [L2Synonym].
	 * @param semanticValue
	 *   Another [L2SemanticValue] representing the same value.
	 */
	fun extendSynonym(
		existingSynonym: L2Synonym,
		semanticValue: L2SemanticValue)
	{
		assert(!hasSemanticValue(semanticValue))
		val semanticValues = existingSynonym.semanticValues() + semanticValue
		// The class keeps its identity; only its state is replaced, since the
		// constraint records its own membership.
		val valueClass = classFor(existingSynonym.pickSemanticValue())
		states[valueClass] = states[valueClass]!!.withMembers(semanticValues)
		bind(semanticValues, valueClass)
	}

	/**
	 * Given two [L2SemanticValue]s, merge their [L2Synonym]s together, if
	 * they're not already.  Update the manifest to reflect the merged synonyms.
	 *
	 * @param semanticValue1
	 *   An [L2SemanticValue].
	 * @param semanticValue2
	 *   Another [L2SemanticValue] representing what has just been shown to
	 *   be the same value as [semanticValue1].  They may already be synonyms.
	 */
	fun mergeExistingSemanticValues(
		semanticValue1: L2SemanticValue,
		semanticValue2: L2SemanticValue)
	{
		// When we care about semantic values, introduce a constant definition
		// automaatically.
		if (caresAboutSemanticValues)
		{
			// Deal with the introduction of constant registers that don't yet
			// appear in the manifest.
			if (semanticValue1.isConstant && !hasSemanticValue(semanticValue1))
			{
				introduceSynonym(
					setOf(semanticValue1),
					semanticValue1.constantRestrictionOrNull!!)
			}
			if (semanticValue2.isConstant && !hasSemanticValue(semanticValue2))
			{
				introduceSynonym(
					setOf(semanticValue2),
					semanticValue2.constantRestrictionOrNull!!)
			}
		}
		mergeValueClasses(classFor(semanticValue1), classFor(semanticValue2))
	}

	/**
	 * Given two semantic values, check if there is an equivalent semantic value
	 * for each in this manifest, and if so, merge their synonyms.  Otherwise do
	 * nothing.
	 *
	 * Only merge them if they're both live in the same kind.
	 */
	fun mergeSemanticValueEquivalentsIfPresent(
		value1: L2SemanticValue,
		value2: L2SemanticValue)
	{
		RegisterKind.forEachKind { kind ->
			equivalentLiveSemanticValue(value1, kind.cast())
				?.let { eqv1 ->
					equivalentLiveSemanticValue(value2, kind.cast())
						?.let { eqv2 ->
							mergeExistingSemanticValues(eqv1, eqv2)
						}
				}
		}
	}

	/**
	 * Retrieve the oldest register of the given [kind] holding the given
	 * [L2SemanticValue]'s class, whatever member of the class its write
	 * named.  If there is no such register, return `null`.
	 *
	 * @param K
	 *   The [RegisterKind] of the desired register.
	 * @param semanticValue
	 *   The [L2SemanticValue] being examined.
	 * @return
	 *   The requested [L2Register] or `null`.
	 */
	fun <K: RegisterKind<K>> getDefinitionOrNull(
		semanticValue: L2SemanticValue,
		kind: K
	): L2Register<K>?
	{
		if (!hasSemanticValue(semanticValue))
		{
			// Postponed instructions don't have registers assigned.
			return null
		}
		return representation(semanticValue, kind).definitions.firstOrNull()
	}

	/**
	 * Retrieve the oldest register of the given [kind] holding the given
	 * [L2SemanticValue]'s class, whatever member of the class its write
	 * named.  The value must be live in that kind.
	 *
	 * @param K
	 *   The [RegisterKind] of the desired register.
	 * @param semanticValue
	 *   The [L2SemanticValue] being examined.
	 * @return
	 *   The requested [L2Register].
	 */
	fun <K: RegisterKind<K>> getDefinition(
		semanticValue: L2SemanticValue,
		kind: K
	): L2Register<K> = getDefinitionOrNull(semanticValue, kind)!!

	/**
	 * Retrieve all [L2Register]s of the specified [kind] holding the given
	 * [L2SemanticValue]'s class, whatever member of the class their writes
	 * named.
	 *
	 * @param K
	 *   The [RegisterKind] of the desired registers.
	 * @param semanticValue
	 *   The [L2SemanticValue] being examined.
	 * @return
	 *   A [List] of the requested [L2Register]s.
	 */
	fun <K: RegisterKind<K>> getDefinitions(
		semanticValue: L2SemanticValue,
		kind: K
	): List<L2Register<K>> = representation(semanticValue, kind).definitions

	/**
	 * Narrow the [TypeRestriction] associated with the given [L2SemanticValue]
	 * to its intersection with [newRestriction].  This also restricts any
	 * synonymous semantic values, and may even cause propagation of narrowing
	 * to related synonyms, which may also merge if they become constrained to
	 * constants that are already present in other synonyms.
	 *
	 * @param semanticValue
	 *   The given [L2SemanticValue].
	 * @param newRestriction
	 *   The [TypeRestriction] to bound the synonym.
	 */
	fun setRestriction(
		semanticValue: L2SemanticValue,
		newRestriction: TypeRestriction)
	{
		updateRestriction(semanticValue) { newRestriction }
	}

	/**
	 * Replace the [TypeRestriction] associated with the given
	 * [L2SemanticValue], which must be known by this manifest, with the
	 * intersection of its current restriction and the restriction implied by
	 * the given [A_Type].  Note that this also restricts any synonymous
	 * semantic values, and can also propagate narrowing to related semantic
	 * values, including merging synonyms if a restriction narrows to a constant
	 * and that constant is already present in another synonym.
	 *
	 * @param semanticValue
	 *   The given [L2SemanticValue].
	 * @param type
	 *   The [A_Type] to intersect with the existing restriction.
	 */
	fun intersectType(semanticValue: L2SemanticValue, type: A_Type)
	{
		updateRestriction(semanticValue) { intersectionWithType(type) }
	}

	/**
	 * Replace the [TypeRestriction] associated with the given
	 * [L2SemanticValue], which must be known by this manifest, with the
	 * difference between its current restriction and the given restriction.
	 * Note that this also restricts any synonymous semantic values.
	 *
	 * @param semanticValue
	 *   The given [L2SemanticValue].
	 * @param type
	 *   The [A_Type] to exclude from the synonym's restriction.
	 */
	fun subtractType(semanticValue: L2SemanticValue, type: A_Type)
	{
		updateRestriction(semanticValue) { minusType(type) }
	}

	fun restrictionFor(read: L2ReadOperand<*>): TypeRestriction =
		restrictionFor(read.semanticValue())

	/**
	 * Alter this read's [restriction] within the manifest.
	 *
	 * @param transformer
	 *   An extension lambda to produce a new [TypeRestriction] from the
	 *   existing one.
	 */
	fun L2ReadOperand<*>.restrict(
		transformer: TypeRestriction.()->TypeRestriction)
	{
		// Try to preserve the restriction's identity if unchanged.
		val newRestriction = restriction.transformer().intersection(restriction)
		if (newRestriction != restriction)
		{
			setRestriction(semanticValue(), newRestriction)
		}
	}

	fun restrictionFor(write: L2WriteOperand<*>): TypeRestriction = when
	{
		// Simplify things for the caller, as for the read overload above.
		!caresAboutSemanticValues -> write.restriction()
		!hasSemanticValue(write.pickSemanticValue()) -> write.restriction()
		else -> restrictionFor(write.pickSemanticValue())
			.intersection(write.restriction())
	}

	/**
	 * Look up the [TypeRestriction] that currently bounds this
	 * [L2SemanticValue].  Fail if there is none.
	 *
	 * @param semanticValue
	 *   The given [L2SemanticValue].
	 * @return
	 *   The [TypeRestriction] that bounds the synonym.
	 */
	fun restrictionFor (
		semanticValue: L2SemanticValue
	): TypeRestriction
	{
		if (semanticValue is L2SemanticDummy)
		{
			// When the control flow graph is held together by registers instead
			// of semantic values, the restrictions can be ignored.  The
			// L2ReadOperands carry their own restrictions.
			return topRestriction
		}
		if (semanticValue.isConstant)
		{
			return semanticValue.constantRestrictionOrNull!!
		}
		val equivalent = equivalentSemanticValue(semanticValue)
		if (equivalent == null)
		{
			// Semantic value doesn't exist in this manifest. This can happen
			// with dummy values or registers in late optimization stages.
			return topRestriction
		}
		return stateOrNull(equivalent)!!.restriction
	}

	/**
	 * Answer this read's restriction in this manifest.
	 *
	 * @return
	 *   The [TypeRestriction] of the [L2ReadOperand] in this manifest.
	 */
	val L2ReadOperand<*>.restriction: TypeRestriction
		get() = restrictionFor(this)

	/**
	 * Answer this read's restriction's bounding type in this manifest.
	 *
	 * @return
	 *   The [A_Type] of the [L2ReadOperand] in this manifest.
	 */
	val L2ReadOperand<*>.type: A_Type
		get() = restrictionFor(this).type

	/**
	 * Answer this read's restriction's constant value (i.e., the exact value
	 * that this read is guaranteed to produce), within this manifest, or `null`
	 * if such a constraint is not available.
	 *
	 * @param semanticValue
	 *   The given [L2SemanticValue].
	 * @return
	 *   The [AvailObject] that the synonym is bound to, or `null` if it's not a
	 *   constant.
	 */
	fun constantOrNullFor (
		semanticValue: L2SemanticValue
	): AvailObject? = semanticValue.constant ?:
		restrictionFor(semanticValue).constantOrNull

	/**
	 * Answer this read's restriction's constant value (i.e., the exact value
	 * that this read is guaranteed to produce), within this manifest, or `null`
	 * if such a constraint is not available.
	 *
	 * @return
	 *   The exact [AvailObject] that's known to be in this register, or else
	 *   `null`.
	 */
	val L2ReadOperand<*>.constantOrNull: AvailObject?
		get() = constantOrNullFor(semanticValue())

	/**
	 * Answer the [Representation] having the given [kind] and associated with
	 * the [L2Synonym] containing the given [L2SemanticValue], or null if it
	 * doesn't exist.
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] whose synonym is to be looked up.
	 * @param kind
	 *   The [RegisterKind] for the [Representation].
	 * @return
	 *   The [Representation] associated with the synonym, or `null`.
	 */
	private fun <K: RegisterKind<K>> representationOrNull(
		semanticValue: L2SemanticValue,
		kind: K
	): Representation<K>? =
		equivalentSemanticValue(semanticValue)?.let { equivalent ->
			stateOrNull(equivalent)?.representationFor(kind)
		}

	/**
	 * Answer the [Representation] associated with the [L2Synonym] containing
	 * the given [L2SemanticValue] for the given [kind].
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] whose synonym is to be looked up.
	 * @return
	 *   The [Representation] associated with the synonym.
	 */
	private fun <K: RegisterKind<K>> representation(
		semanticValue: L2SemanticValue,
		kind: K
	): Representation<K> = representationOrNull(semanticValue, kind)!!

	/**
	 * Answer an arbitrarily ordered array of the [L2Synonym]s in this manifest,
	 * one per value per [RegisterKind] it is held in, since a synonym names its
	 * members in one kind's spelling.
	 *
	 * @return
	 *   An array of [L2Synonym]s.
	 */
	fun synonymsArray(): Array<L2Synonym> =
		states.values
			.mapToSet(mutableSetOf(), ValueState::synonym)
			.toTypedArray()

	/**
	 * Describe the manifest one value per line: its synonym, the registers
	 * holding it (or that it is only postponed), and its restriction.
	 */
	override fun toString(): String =
		states.values.joinToString("\n") { "${it.synonym} $it" }

	/**
	 * Expose the current collection of [ValueState]s as a list.
	 */
	fun valueStates(): List<ValueState> = states.values.toList()

	/**
	 * Make every [AvailObject] that this manifest holds
	 * [shared][AvailObject.makeShared]: those in its [L2SemanticValue]s and
	 * [TypeRestriction]s, and those in each [Representation].
	 */
	fun makeAllShared()
	{
		classOf.keys.forEach(L2SemanticValue::makeShared)
		states.values.forEach { state ->
			state.members.forEach(L2SemanticValue::makeShared)
			state.restriction.makeShared()
			state.forEachRepresentation { representation, _ ->
				representation.makeRepresentationShared()
			}
		}
	}

	/**
	 * Answer a [Set] of all [L2SemanticValue]s in this manifest.  This is only
	 * exposed to make sanity checking easier.
	 */
	val allSemanticValuesForChecking: Set<L2SemanticValue> get() =
		synonymsArray().flatMapTo(mutableSetOf()) { it.semanticValues() }

	/**
	 * Anwser a [Set] of all [L2Register]s present in this manifets.  This is
	 * only exposed to make sanity checking easier.
	 */
	val allRegistersForChecking: Set<L2Register<*>> get() =
		// Aggregate: every register in the manifest, of every kind.
		states.values.flatMapTo(mutableSetOf(), ValueState::allDefinitions)


	/**
	 * Remove all information about registers and semantic values from this
	 * manifest.
	 */
	fun clear()
	{
		classOf.clear()
		forward.clear()
		states.clear()
		impossibleRestrictionCount = 0
		clearPostponedInstructions()
		// Back to the state of a newly created manifest, [ValueClass] numbering
		// included.  A generator reuses one manifest object for every block, so
		// anything left behind here is attributed to the *next* block's values
		// - and since ids are numbered per manifest, a leftover derivation edge
		// would not merely be stale, it would relate two unrelated values that
		// happen to have been numbered alike.
		nextValueClassId = 1
	}

	/**
	 * Record the fact that an [L2Instruction] has been emitted, which writes to
	 * the given [L2WriteOperand].
	 *
	 * [L2Instruction]s that move values between semantic values should
	 * customize their [L2Instruction.instructionWasAdded] method to use
	 * [recordDefinitionForMove].
	 *
	 * @param writer
	 *   The operand that received the value.
	 */
	fun recordDefinition(writer: L2WriteOperand<*>)
	{
		recordDefinitionNoCheck(writer)
	}

	/**
	 * Record the fact that an [L2Instruction] has been emitted, which writes to
	 * the given [L2WriteOperand].
	 *
	 * [L2Instruction]s that move values between semantic values should
	 * customize their [L2Instruction.instructionWasAdded] method to use
	 * [recordDefinitionForMove].
	 *
	 * This form does not check consistency of the L2ValueManifest, to allow phi
	 * functions to be replaced by moves.
	 *
	 * @param writer
	 *   The operand that received the value.
	 */
	fun <K: RegisterKind<K>> recordDefinitionNoCheck(writer: L2WriteOperand<K>)
	{
		assert(writer.instructionHasBeenEmitted)
		var semanticValues = writer.semanticValues()
		val constant = writer.restriction().constantOrNull
		if (constant !== null)
		{
			// Automatically add the semantic constant if not already present in
			// the writer.
			semanticValues += L2SemanticConstant(constant)
		}
		val pickSemanticValue = semanticValues.firstOrNull(::hasSemanticValue)
		if (pickSemanticValue !== null)
		{
			// This is a new RegisterKind for an existing semantic value.
			semanticValues
				.filterNot(::hasSemanticValue)
				.forEach {
					extendSynonym(semanticValueToSynonym(pickSemanticValue), it)
				}
			updateRestriction(pickSemanticValue) {
				// The restriction is intersected with the existing one, so a
				// write never weakens what the manifest already knows (such as
				// restrictions replayed from post-phi data).
				writer.restriction()
			}
		}
		else
		{
			// This is a write to a synonym that does not yet exist.
			assert(semanticValues.none(::hasSemanticValue))
			introduceSynonym(semanticValues, writer.restriction())
		}
		updateDefinitions(semanticValues.first(), writer.kind) {
			// After register coloring, a regeneration might need to add the
			// same register to the manifest multiple times.
			if (writer.register() !in this) append(writer.register())
			else this
		}
		removePostponedInstructionFor(semanticValues.first(), writer.kind)
	}

	/**
	 * Record the fact that an [L2Instruction] has been emitted, which writes to
	 * the given [L2WriteOperand].  The source and destination should end up in
	 * the same synonym.
	 *
	 * @param writer
	 *   The operand that received the value.
	 * @param sourceSemanticValue
	 *   The [L2SemanticValue] that already holds the value.
	 */
	fun <K: RegisterKind<K>> recordDefinitionForMove(
		writer: L2WriteOperand<K>,
		sourceSemanticValue: L2SemanticValue)
	{
		assert(writer.instructionHasBeenEmitted)
		// After constant register substitution, we need to build entries in the
		// manifest for those constants here, (because they're the source of a
		// move).
		if (!caresAboutSemanticValues
			&& sourceSemanticValue.isConstant
			&& !hasSemanticValue(sourceSemanticValue))
		{
			introduceSynonym(
				setOf(sourceSemanticValue),
				sourceSemanticValue.constantRestrictionOrNull!!)
		}

		// Always do synonym updates for moves, even in late phases
		// (needed for branch manifest manipulation)
		for (semanticValue in writer.semanticValues())
		{
			if (semanticValue == sourceSemanticValue) continue
			if (hasSemanticValue(semanticValue))
			{
				if (semanticValueToSynonym(semanticValue)
					!= semanticValueToSynonym(sourceSemanticValue))
				{
					mergeExistingSemanticValues(
						semanticValue, sourceSemanticValue)
				}
			}
			else
			{
				extendSynonym(
					semanticValueToSynonym(sourceSemanticValue), semanticValue)
			}
		}
		val register = writer.register()
		updateDefinitions(sourceSemanticValue, writer.kind) {
			when
			{
				contains(register) -> this
				else -> append(register)
			}
		}
		removePostponedInstructionFor(writer.pickSemanticValue(), writer.kind)
	}

	/**
	 * Given an [L2Register], find which [L2Synonym]s, if any, are
	 * mapped to it in this manifest.  The CFG does not have to be in SSA form.
	 *
	 * @param register
	 *   The [L2Register] to find in this manifest.
	 * @return
	 *   A [Set] of [L2Synonym]s that are mapped to the given register within
	 *   this manifest.
	 */
	fun <K: RegisterKind<K>> synonymsForRegister(
		register: L2Register<K>
	): Set<L2Synonym> = synonymsForRegisters(setOf(register))

	/**
	 * Given a [Set] of [L2Register]s, find which [L2Synonym]s, if any, are
	 * mapped to it in this manifest.  The CFG does not have to be in SSA form.
	 *
	 * @param registers
	 *   The [L2Register]s to find in this manifest.
	 * @return
	 *   A [Set] of [L2Synonym]s that are mapped to any of the given registers
	 *   within this manifest.
	 */
	private fun <K: RegisterKind<K>> synonymsForRegisters(
		registers: Set<L2Register<K>>
	): Set<L2Synonym> = when
	{
		registers.isEmpty() -> emptySet()
		else -> states.values
			.filter { state ->
				state.allDefinitions.any { def -> def in registers }
			}
			.mapToSet(transform = ValueState::synonym)
	}

	/**
	 * Create an [L2ReadOperand] for the [L2SemanticValue] of the earliest known
	 * write for any semantic values in the same [L2Synonym] as the given
	 * [semanticValue].
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to read.
	 * @return
	 *   An [L2ReadOperand] that reads the value.
	 */
	fun <K: RegisterKind<K>> read(
		semanticValue: L2SemanticValue,
		kind: K
	): L2ReadOperand<K> = kind.readOperand(semanticValue)

	/**
	 * Create an [L2ReadBoxedOperand] for the given [L2SemanticValue].
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to read as an [L2ReadBoxedOperand].
	 */
	fun readBoxed(
		semanticValue: L2SemanticValue
	): L2ReadBoxedOperand = L2ReadBoxedOperand(semanticValue)

	/**
	 * Create an [L2ReadIntOperand] for the given [L2SemanticValue].
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to read as an [L2ReadIntOperand].
	 * @param optionalRestriction
	 *   A restriction known to hold for the value, which is intersected into
	 *   its synonym's restriction.  It defaults to [i64], which is everything
	 *   an int register can hold, so it doesn't narrow the value.
	 */
	fun readInt(
		semanticValue: L2SemanticValue,
		optionalRestriction: TypeRestriction = i64Restriction,
		register: L2IntRegister? = null
	): L2ReadIntOperand
	{
		agglomerateSynonym(setOf(semanticValue), optionalRestriction)
		return L2ReadIntOperand(semanticValue)
	}

	/**
	 * Create an [L2ReadFloatOperand] for the given [L2SemanticValue].
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to read as an [L2ReadFloatOperand].
	 */
	fun readFloat(
		semanticValue: L2SemanticValue
	): L2ReadFloatOperand = L2ReadFloatOperand(semanticValue)

	/**
	 * Populate the empty receiver with bindings from the manifests on edges
	 * leading to the generator's current block. Only keep the bindings for
	 * [L2SemanticValue]s that occur in all incoming manifests.  Generate phi
	 * functions as needed on the provided [generator].  The phi functions'
	 * source registers correspond positionally with the incoming edges.
	 *
	 * @param generator
	 *   The [L2GeneratorInterface] on which to write any necessary [L2_PHI]
	 *   functions.  This can be an [L2Regenerator] if there are any postponed
	 *   instructions.
	 * @param forcePhis
	 *   Whether to force creation of every possible phi instruction at this
	 *   point, even if the values always come from the same source. This is
	 *   needed for loop heads, where the back-edges only show up after that
	 *   basic block has already produced instructions.  Must only be true if
	 *   the [generator]'s [L2GeneratorInterface.mode] is [BySemanticValue].
	 */
	fun populateForMerge(
		generator: L2GeneratorInterface,
		forcePhis: Boolean)
	{
		assert(classOf.isEmpty())
		assert(states.isEmpty())
		// Here's a good place to reduce postponed instructions into simpler
		// equivalents, since we're right at the merge that would consume them,
		// and each edge will be visited once.
		val block = generator.currentBlock()
		var edges = block.predecessorEdges()
		var manifests = edges.map(L2PcOperand::manifest)
		manifests.forEach(L2ValueManifest::rewriteAllPostponed)
		when (edges.size)
		{
			// Unreachable, or an entry point where no registers are set yet.
			0 -> return
			1 if !forcePhis ->
			{
				val soleManifest = block.predecessorEdges().single().manifest()
				adoptEverythingFrom(soleManifest)
				return
			}
		}
		if (generator.mode == BySemanticValue)
		{
			// Compute live semantic values (intersection across all edges).
			var liveSemanticValues = manifests
				.map(L2ValueManifest::liveOrPostponedSemanticValues)
				.reduce(Set<L2SemanticValue>::intersect)
				// Filter out phantom values: those that appear in the
				// intersection but can't actually be produced on all edges.
				// These can occur when a value has a restriction but no
				// registers, postponed instructions, constant, or producible
				// invocation backing.
				.filter { sv -> manifests.all { it.isProducible(sv) } }
				.toList()

			// Force any postponed instructions in the predecessors, if they
			// don't have an equivalent in each edge.  If equivalent postponed
			// instructions are found in each edge, just propagate it to the new
			// manifest.
			if (manifests.any { it.allPostponedInstructions().isNotEmpty() })
			{
				mergeIncomingPostponedInstructions(generator)
				// Recompute liveSemanticValues after forcing postponed
				// instructions, since the manifests may have changed.  Even
				// some incoming edges may have been removed due to discovery of
				// impossible constraints.
				edges = block.predecessorEdges()
				manifests = edges.map(L2PcOperand::manifest)
				liveSemanticValues = manifests
					.map(L2ValueManifest::liveOrPostponedSemanticValues)
					.reduce(Set<L2SemanticValue>::intersect)
					// Strip phantom values again, since the manifests changed.
					.filter { sv -> manifests.all { it.isProducible(sv) } }
					.toList()
			}

			// Build phiMap - chop synonyms into maximal consistent groups.  The
			// map is from a list of synonyms, one per manifest, to the semantic
			// values that were present in all the synonyms.
			val phiMap = mutableMapOf<
				List<L2Synonym>,
				MutableList<L2SemanticValue>>()
			liveSemanticValues.forEach { sv ->
				if (manifests.all { it.hasSemanticValue(sv) })
				{
					val key = manifests.map { it.semanticValueToSynonym(sv) }
					phiMap.getOrPut(key, ::mutableListOf).add(sv)
				}
			}

			// Create and populate each output synonym group.  A group that no
			// incoming edge holds in a register or postponed instruction, and
			// that each edge can produce by the same invocation, is carried
			// past the merge as it is, to be produced once wherever it is
			// first needed.
			val implicitGroups = mutableListOf<List<L2SemanticValue>>()
			phiMap.values.forEach { relatedSemanticValues ->
				if (relatedSemanticValues.any(L2SemanticValue::isConstant))
				{
					// The value is definitely the same constant on each
					// incoming edge.  Just preserve the synonym.
					agglomerateSynonym(
						relatedSemanticValues,
						relatedSemanticValues
							.map{ it.defaultRestriction }
							.reduce(TypeRestriction::intersection))
					return@forEach
				}
				if (!forcePhis
					&& isImplicitOnEveryEdge(relatedSemanticValues, manifests))
				{
					implicitGroups.add(relatedSemanticValues)
					return@forEach
				}
				populateMergedGroup(
					relatedSemanticValues, manifests, generator, forcePhis)
			}
			carryImplicitGroups(implicitGroups, manifests, generator)
			if (manifests.size > 1)
			{
				generator.run {
					+L2_NOP("finished merge here")
				}
			}
		}
		else
		{
			assert(manifests.all { it.allPostponedInstructions().isEmpty() })
			val registerMaps = manifests.map { manifest ->
				val registerMap = mutableMapOf<
					L2Register<*>,
					Pair<
						MutableSet<L2SemanticValue>,
						Mutable<TypeRestriction>
					>
				>()
				// One representation per (value, kind), since a register
				// belongs to exactly one kind's representation.
				manifest.states.values.forEach { state ->
					state.forEachRepresentation { representation, _ ->
						representation.definitions.forEach { register ->
							when (val pair = registerMap[register])
							{
								null ->
								{
									registerMap[register] = Pair(
										state.members.toMutableSet(),
										Mutable(state.restriction))
								}
							else ->
							{
								// The same register *can* occur multiple times,
								// but only after register coloring.
								assert(generator.mode is WithFixedRegisterMap)
								val (values, restriction) = pair
								values.addAll(state.members)
								restriction.update {
									// Use the intersection, since it's the same
									// register constrained twice.
									intersection(state.restriction)
								}
							}
						}
						}
					}
				}
				registerMap
			}.toMutableList()
			// Note that the first map will be modified.
			val liveRegisters = registerMaps.removeFirst()
			registerMaps.forEach { nextMap ->
				liveRegisters.keys.retainAll(nextMap.keys)
				liveRegisters.forEach { (register, pair) ->
					val (values, restriction) = pair
					val (nextValues, nextRestriction) = nextMap[register]!!
					values.retainAll(nextValues)
					if (values.isNotEmpty())
					{
						restriction.update { union(nextRestriction.value) }
					}
				}
			}
			liveRegisters.values.removeIf { (semanticValues, _) ->
				semanticValues.isEmpty()
			}
			// We now have just the registers that are live in all incoming
			// edges.  The semantic values associated with the registers are
			// those that were associated with the same register(s) in *each* of
			// the incoming manifests, so at this point we can create maximal
			// synonyms based on overlapping membership, since they must all be
			// equivalent here anyhow.
			liveRegisters.forEach { register, (semanticValues, restriction) ->
				updateForPhiRegister(
					register,
					semanticValues.cast(),
					restriction.value)
			}
			// Also preserve semantic values that were in the same synonyms
			// across all predecessors, even if they don't have common
			// registers.
			val allLiveValues = manifests
				.map(L2ValueManifest::liveOrPostponedSemanticValues)
				.reduce(Set<L2SemanticValue>::intersect)
			val registerlessGroups = mutableMapOf<
				List<L2Synonym>,
				MutableList<L2SemanticValue>>()
			allLiveValues.forEach { sv ->
				if (!hasSemanticValue(sv) &&
					manifests.all { it.hasSemanticValue(sv) })
				{
					val key = manifests.map { it.semanticValueToSynonym(sv) }
					registerlessGroups.getOrPut(key, ::mutableListOf).add(sv)
				}
			}
			// Merge these registerless values into existing synonyms or create
			// new ones.
			registerlessGroups.values.forEach { values ->
				// Try to find any value already in the manifest that's
				// equivalent.  Reaching the scan means every probe is
				// absent from the manifest, so each probe that isn't a
				// constant can only match a candidate of its own class.
				val equivalentAnchor = values
					.firstOrNull(::hasSemanticValue)
					?: run {
						val onlyClasses = values
							.map(::classRestrictingSearchFor)
							.run {
								when
								{
									any { it === null } -> null
									else -> toSet()
								}
							}
						classOf.keys.firstOrNull { existing ->
							(onlyClasses === null
									|| existing.javaClass in onlyClasses)
								&& values.any { sv ->
									isEquivalentSemanticValue(sv, existing)
								}
						}
					}
				if (equivalentAnchor != null)
				{
					// Merge into existing synonym
					values.forEach { sv ->
						if (sv != equivalentAnchor && !hasSemanticValue(sv))
						{
							extendSynonym(
								semanticValueToSynonym(equivalentAnchor),
								sv)
						}
					}
				}
				else
				{
					// None are in the manifest, and no equivalent was
					// found.  Create a new synonym.
					val restriction = manifests
						.map { it.restrictionFor(values.first()) }
						.reduce(TypeRestriction::union)
					introduceSynonym(values, restriction)
				}
			}
		}
		// Merge synonyms that contain equivalent semantic values (e.g.,
		// constants with the same value, equivalent outer references).
		mergeAllEquivalentSynonyms()
		check()
	}

	/**
	 * Answer whether the group of [L2SemanticValue]s, which are synonymous on
	 * each of the incoming [manifests], has no register and no postponed
	 * instruction on any of them, and is named by an invocation of an
	 * [Isolated] primitive, which each manifest can therefore produce.  Such
	 * a group needs no phi: the same invocation produces it after the merge
	 * (doc/Optimization/Level_Two/Value_manifest.md §Control flow
	 * merges.Implicit values).
	 *
	 * @param group
	 *   The semantic values common to corresponding synonyms of the
	 *   [manifests].
	 * @param manifests
	 *   The [L2ValueManifest]s of the incoming edges.
	 * @return
	 *   Whether the group is implicit on every edge.
	 */
	private fun isImplicitOnEveryEdge(
		group: List<L2SemanticValue>,
		manifests: List<L2ValueManifest>
	): Boolean
	{
		if (group.none(::isIsolatedInvocation)) return false
		val pick = group[0]
		return manifests.all { manifest ->
			!manifest.hasLiveSemanticValueInAnyKind(pick)
				&& !manifest.hasPostponedInstructionInAnyKind(pick)
		}
	}

	/**
	 * Answer whether the [L2SemanticValue] is an invocation of an [Isolated]
	 * primitive, which can be produced from its arguments anywhere (see
	 * [producibleInvocationFor]).
	 *
	 * @param semanticValue
	 *   The [L2SemanticValue] to test.
	 * @return
	 *   Whether it is such an invocation.
	 */
	private fun isIsolatedInvocation(semanticValue: L2SemanticValue) =
		semanticValue is L2SemanticPrimitiveInvocation
			&& semanticValue.primitive is Isolated

	/**
	 * Carry each group that is [implicit][isImplicitOnEveryEdge] on every
	 * incoming edge past the merge as a synonym with neither registers nor
	 * postponed instructions, restricted to the union of its incoming
	 * restrictions.  A group can be carried once one of its invocations has
	 * every argument producible in the receiver, which may depend on another
	 * implicit group being carried first.  A group that never becomes
	 * producible here, because some argument did not survive the merge, is
	 * populated with registers as any other group is.
	 *
	 * @param groups
	 *   The implicit groups, each a list of semantic values common to
	 *   corresponding synonyms of the [manifests].
	 * @param manifests
	 *   The [L2ValueManifest]s of the incoming edges.
	 * @param generator
	 *   The [L2GeneratorInterface] on which to populate a group that cannot
	 *   be carried.
	 */
	private fun carryImplicitGroups(
		groups: List<List<L2SemanticValue>>,
		manifests: List<L2ValueManifest>,
		generator: L2GeneratorInterface)
	{
		var pending = groups
		while (pending.isNotEmpty())
		{
			val (ready, notReady) = pending.partition { group ->
				group.any { value ->
					isIsolatedInvocation(value)
						&& (value as L2SemanticPrimitiveInvocation)
							.argumentSemanticValues.all(::isProducible)
				}
			}
			if (ready.isEmpty()) break
			ready.forEach { group ->
				agglomerateSynonym(
					group,
					manifests
						.map { it.restrictionFor(group[0]) }
						.reduce(TypeRestriction::union))
			}
			pending = notReady
		}
		pending.forEach { group ->
			populateMergedGroup(group, manifests, generator, false)
		}
	}

	/**
	 * Populate the receiver with one group of [L2SemanticValue]s that are
	 * synonymous on each of the incoming [manifests], choosing the
	 * [RegisterKind] in which to merge them, and creating a phi if the
	 * incoming registers differ.
	 *
	 * @param relatedSemanticValues
	 *   The semantic values common to corresponding synonyms of the
	 *   [manifests].
	 * @param manifests
	 *   The [L2ValueManifest]s of the incoming edges.
	 * @param generator
	 *   The [L2GeneratorInterface] on which to write any phi.
	 * @param forcePhis
	 *   Whether to force a phi, as at a loop head.
	 */
	private fun populateMergedGroup(
		relatedSemanticValues: List<L2SemanticValue>,
		manifests: List<L2ValueManifest>,
		generator: L2GeneratorInterface,
		forcePhis: Boolean)
	{
		val pick = relatedSemanticValues[0]

		val unionType = manifests
			.map { it.restrictionFor(pick).type }
			.reduce { a, b -> a.typeUnion(b) }
		// If forcing phis (loop heads), use BOXED. Otherwise, prefer
		// any kind that has common registers in all input edges to
		// avoid phi creation.  If the result is int and *some* edges
		// have it already unboxed, force the other edges to unbox.
		val kind = when {
			forcePhis -> BOXED_KIND
			// It's in int registers in all edges.
			manifests.all {
				it.hasLiveSemanticValue(pick, INTEGER_KIND)
			} -> INTEGER_KIND
			// It's in float registers in all edges.
			manifests.all {
				it.hasLiveSemanticValue(pick, FLOAT_KIND)
			} -> FLOAT_KIND
			// It's int, and available in int registers in some edges,
			// so force the remaining edges to unbox to int.  This
			// reduces occurrences of unnecessary reboxing.
			unionType.isSubtypeOf(i64) && manifests.any {
				it.hasLiveSemanticValue(pick, INTEGER_KIND)
			} -> INTEGER_KIND
			// It's in boxed registers in all edges.
			manifests.all {
				it.hasLiveSemanticValue(pick, BOXED_KIND)
			} -> BOXED_KIND
			// No common registers; choose based on union type.
			unionType.isSubtypeOf(i64) -> INTEGER_KIND
			unionType.isSubtypeOf(DOUBLE()) -> FLOAT_KIND
			else -> BOXED_KIND
		}
		populateOneSynonym(
			kind.cast(),
			relatedSemanticValues,
			manifests,
			generator,
			forcePhis)
	}

	/**
	 * Create an [L2Synonym] in this [L2ValueManifest].  It should include the
	 * [relatedSemanticValues] as members.  It should have a [TypeRestriction]
	 * that's the union of the restriction of the [relatedSemanticValues] in
	 * each of the [manifests].  If the restriction isn't a constant, ensure at
	 * least one register definition is present for the synonym, synthesizing an
	 * [L2_PHI] via the [generator] if needed.
	 *
	 * @param kind
	 *   The kind of register to use for the synonym.  This also anchors
	 *   Kotlin's type checker.
	 * @param relatedSemanticValues
	 *   The semantic values that should be members of the synonym.
	 * @param manifests
	 *   The manifests that should be used to determine the restriction of the
	 *   synonyms.  They also provide information about register definitions
	 *   along the incoming edges.
	 * @param generator
	 *   The generator to use to synthesize an [L2_PHI] if needed.
	 * @param forcePhis
	 *   Whether to force the creation of phi instructions, even if not needed.
	 *   Loops must force phi creation, even though their back-edges won't have
	 *   been created and attached yet.
	 */
	private fun <K: RegisterKind<K>> populateOneSynonym(
		kind: K,
		relatedSemanticValues: List<L2SemanticValue>,
		manifests: List<L2ValueManifest>,
		generator: L2GeneratorInterface,
		forcePhis: Boolean
	): Unit
	{
		val firstSemanticValue = relatedSemanticValues[0]

		// Compute the union of the incoming restrictions.
		val restriction = manifests
			.map { it.restrictionFor(firstSemanticValue) }
			.reduce(TypeRestriction::union)
		// If the restriction is now a constant but there isn't a corresponding
		// constant in the synonym, add it.
		val constant = restriction.constantOrNull
		val semanticValuesToInclude = when
		{
			constant == null -> relatedSemanticValues
			relatedSemanticValues.any {
				it.isConstant && it.constant!! == constant
			} -> relatedSemanticValues
			else -> relatedSemanticValues + constant(constant)
		}

		// Ensure the related semantic values are in the same synonym, and
		// suitably restricted.
		agglomerateSynonym(semanticValuesToInclude, restriction)
		postponedInstructionFor(firstSemanticValue, kind)?.let {
			// There's already a postponed instruction in the manifest, which
			// will automatically populate the mhole synonym.
			return
		}

		// Find any registers that are defined for the same semantic value in
		// all incoming manifests.
		val commonRegisters = relatedSemanticValues
			.map { value ->
				manifests
					.map { m -> m.getDefinitions(value, kind).toSet() }
					.reduce(Set<L2Register<K>>::intersect)
			}
			.flatten()
			.toSet()
		// Make those common registers available at the merge.
		if (commonRegisters.isNotEmpty() && !forcePhis)
		{
			updateDefinitions(firstSemanticValue, kind) {
				plus(commonRegisters - this)
			}
			// Update the restriction to the union of incoming restrictions,
			// since the registers are the same but the restrictions may differ.
			val restriction = manifests
				.map { it.restrictionFor(firstSemanticValue) }
				.reduce(TypeRestriction::union)
			// A merged restriction may exclude ⊥ only if every incoming one
			// does.
			assert(restriction.canBeBottom
				|| manifests.none {
					it.restrictionFor(firstSemanticValue).canBeBottom
				})
			{
				"Common register merge of $firstSemanticValue excludes ⊥, " +
					"but an incoming restriction permits it: " +
					manifests.map { it.restrictionFor(firstSemanticValue) }
			}
			val constant = restriction.constantOrNull
			val semanticValuesToInclude = when
			{
				constant == null -> relatedSemanticValues
				relatedSemanticValues.any {
					it.constant.notNullAnd { equals(constant) }
				} -> relatedSemanticValues
				else -> relatedSemanticValues + constant(constant)
			}
			agglomerateSynonym(semanticValuesToInclude, restriction)
			return
		}
		// There were no common registers, but we might be able to construct
		// a phi that merges different registers (without emitting any
		// postponed instructions in the predecessors).
		var liveValues = relatedSemanticValues
			.filter { sv ->
				manifests.all { it.hasLiveSemanticValue(sv, kind) }
			}
		if (liveValues.isEmpty())
		{
			// There are no semantic values that are live in all edges,
			// (even in different registers).  Force firstSemanticValue to
			// be populated in each predecessor.
			generator.run {
				val mergeBlock = currentBlock()
				mergeBlock.predecessorEdges().forEach { edge ->
					splitEdge(edge)
					forcePostponedTranslationsBeforeEdge(
						edge, listOf(firstSemanticValue to kind))
					assert(currentBlock() == mergeBlock)
				}
				assert(manifests.all {
					it.hasLiveSemanticValue(firstSemanticValue, kind)
				})
				liveValues = listOf(firstSemanticValue)
			}
		}
		assert(liveValues.isNotEmpty())

		// Now merge the disparate registers for one of the liveValues with
		// a phi.
		val firstLive = liveValues.first()
		val sources = manifests.map { m ->
			kind.readOperand(
				firstLive,
				m.getDefinition(firstLive, kind))
		}
		// The phi's destination may exclude ⊥ only if every source does.
		assert(restriction.canBeBottom
			|| manifests.none { it.restrictionFor(firstLive).canBeBottom })
		{
			"Phi for $firstLive excludes ⊥, but a source permits it: " +
				manifests.map { it.restrictionFor(firstLive) }
		}
		generator.addInstruction(
			kind.createPhi(
				kind.createVector(sources),
				kind.createWrite(setOf(firstLive), restriction)))
	}

	/**
	 * We're at a merge point, and there's at least one postponed instruction in
	 * a predecessor.  Move into the receiver (the manifest at the start of the
	 * merged block) any postponed instructions in common (up to equivalency) in
	 * all predecessors, but taking care not to move instructions that write
	 * values consumed by other postponed instructions that vary between
	 * predecessors.
	 *
	 * Find all instructions that don't have equivalent instructions in all
	 * incoming edges, and emit those unmatched instructions in the predecessor
	 * blocks, which may force other instructions to be emitted as well,
	 * possibly including some instructions that *do* have equivalents in all
	 * edges.
	 *
	 * Repeat until the only instructions remaining are common to all edges.
	 * Finally, move those remaining instructions into the postponed map of the
	 * receiver, the merged manifest.
	 *
	 * @param generator
	 *   The [L2GeneratorInterface] on which the transformed graph is being
	 *   written.
	 */
	private fun mergeIncomingPostponedInstructions(
		generator: L2GeneratorInterface)
	{
		// Group the postponed instructions along each incoming manifest by the
		// set of semantic values that it writes.  Then we look for instructions
		// that are in common (up to equivalency) along all edges.  For any
		// other instructions that we encounter, we force them to be
		// *recursively* generated in their predecessor blocks.  If any
		// instructions were generated on an iteration, we do another iteration
		// until no differences remain.  At that point, the remaining
		// instructions must all be equivalent along all incoming paths – even
		// having same structure of dependencies.  Move those instructions past
		// this merge point, keeping them postponed.
		val predecessorEdges = generator.currentBlock().predecessorEdges()
		val manifests = predecessorEdges.map(L2PcOperand::manifest)
		do
		{
			val instructionEquivalencesByManifest = manifests.map { manifest ->
				manifest.allPostponedInstructions()
			}
			val commonInstructions = instructionEquivalencesByManifest
				.reduce(Set<InstructionEquivalence>::intersect)

			// For each instruction that isn't in commonInstructions, force its
			// emission in its predecessor block.
			var changed = false
			// It's safe to capture the *incoming* edges, since they won't
			// change if we have to do edge-splitting.
			predecessorEdges.forEachIndexed { i, edge ->
				// NOTE: The forced emission in a predecessor can cause the
				// predecessorEdges to be modified (e.g., by splitting edges),
				// but the predecessor edge at index i will still be the same
				// effective edge, and have the effective manifest.
				val toEmit =
					instructionEquivalencesByManifest[i] - commonInstructions
				if (toEmit.isEmpty()) return@forEachIndexed
				changed = true
				generator.splitEdge(edge)
				// The same edge and manifest should be present as a
				// predecessor, even though that edge is now an operand of
				// an [L2_JUMP] (if the split was required).
				assert(predecessorEdges[i] === edge)
				assert(manifests[i] === edge.manifest())
				val pairsToForce = toEmit
					.flatMapTo(mutableSetOf()) { equivalence ->
						val kind = equivalence.kind
						equivalence.synonym.semanticValues()
							.map { sv -> sv to kind }
					}
				generator.forcePostponedTranslationsBeforeEdge(
					edge, pairsToForce)
//				assert(pairsToForce.all { (sv, kind) ->
//					edge.manifest().hasLiveSemanticValue(sv, kind.cast())
//				})
			}
		} while (changed)
		// The same (up to equivalence) instructions are postponed in each
		// predecessor edge.  Produce new instructions by combining information
		// from corresponding originals, and add the new instructions to the
		// postponed map of the receiver.
		val selfMaps = manifests.map { manifest ->
			manifest.allPostponedInstructions().associateWith { it.instruction }
		}
		selfMaps[0].keys.forEach { equivalence ->
			val kind = equivalence.kind
			val oldInstructions = selfMaps.map { it[equivalence]!! }
			// Strengthen read operand restrictions by intersecting with each
			// edge's manifest, to avoid propagating overly-broad restrictions
			// upward.
			val newInstruction = oldInstructions[0]
				.mergeInstructions(oldInstructions)
			agglomerateSynonym(
				equivalence.synonym.semanticValues(),
				newInstruction.writeOperands.single().restriction())
			val pick = equivalence.synonym.pickSemanticValue()
			val commonDefinitions = manifests
				.map { it.getDefinitions(pick, kind.cast()).toSet() }
				.reduce(Set<L2Register<*>>::intersect)
			updateDefinitions(pick, kind.cast()) {
				plus(commonDefinitions).cast()
			}
			if (newInstruction !is L2_MOVE<*>)
			{
				recordPostponedInstruction(pick, newInstruction)
			}
		}
	}

	/**
	 * Given a map from synonyms to restrictions, add this information to this
	 * manifest.  That may entail merging synonyms and narrowing restrictions
	 * (doc/Optimization/Level_Two/Post_phi_data.md §Replay).
	 *
	 * @param data
	 *   The [PostPhiData] containing [L2Synonym]s and the associated
	 *   [TypeRestriction]s to apply.
	 */
	fun applyPostPhiData(data: PostPhiData)
	{
		data.restrictionsBySynonym.forEach { synonym, restriction ->
			agglomerateSynonym(synonym.semanticValues(), restriction)
		}
	}

	/**
	 * Recurse through the postponed instructions, starting with the writer of
	 * [valueToCheck], looking for a dependency chain for [stopInstruction],
	 * which is also postponed.  If such a dependency path is found, answer
	 * true, otherwise answer false.  Avoid recursing into the same path twice
	 * by adding to the [ignore] set.
	 *
	 * @param valueToCheck
	 *   The [L2SemanticValue] at which to search ancestor postponed
	 *   instructions.
	 * @param stopInstruction
	 *   The [L2Instruction] which, if reached recursively, causes the
	 *   original call to return true, indicating it was found.
	 * @param ignore
	 *   The [MutableSet] of [L2Instruction]s that have been reached so far,
	 *   which prevents investigating the same dependencies more than once.
	 * @return
	 *   Whether the [stopInstruction] was reachable as an ancestor of the
	 *   [valueToCheck].
	 */
	fun checkDependency(
		valueToCheck: L2SemanticValue,
		stopInstruction: L2Instruction,
		ignore: MutableSet<L2Instruction>
	): Boolean
	{
		val instruction =
			postponedInstructionFor(valueToCheck, BOXED_KIND) ?: return false
		if (instruction == stopInstruction) return true
		if (instruction in ignore) return false
		ignore += instruction
		var any = instruction.readOperands.any { read ->
			checkDependency(read.semanticValue(), stopInstruction, ignore)
		}
		ignore -= instruction
		return any
	}

	/**
	 * A helper that allows the [RegisterKind] to be correlated among values,
	 * which Kotlin can't do for lambdas or subexpressions.  Note that the
	 * Kotlin type deduction algorithm is *very* sensitive to the order of the
	 * arguments at the call site, and is likely to break as Kotlin's type
	 * deduction algorithm changes.
	 */
	private fun <K: RegisterKind<K>> updateForPhiRegister(
		register: L2Register<K>,
		semanticValues: Set<L2SemanticValue>,
		restriction: TypeRestriction)
	{
		val newSemanticValues = mutableSetOf<L2SemanticValue>()
		val existingSynonyms = mutableSetOf<L2Synonym>()
		semanticValues.forEach { sv ->
			if (hasSemanticValue(sv))
				existingSynonyms.add(semanticValueToSynonym(sv))
			else newSemanticValues.add(sv)
		}
		if (newSemanticValues.isNotEmpty())
		{
			introduceSynonym(newSemanticValues, restriction)
			existingSynonyms.add(L2Synonym(newSemanticValues))
		}
		val synonymsIterator = existingSynonyms.iterator()
		val sampleSynonym = synonymsIterator.next()
		val sampleSemanticValue = sampleSynonym.pickSemanticValue()
		synonymsIterator.forEachRemaining { nextSynonym ->
			mergeExistingSemanticValues(
				sampleSemanticValue,
				nextSynonym.pickSemanticValue())
		}
		// All the relevant synonyms and semantic values are merged.
		updateDefinitions(sampleSemanticValue, register.kind) { plus(register) }
	}

	/**
	 * Look for equivalent [L2SemanticValue]s in separate [L2Synonym]s, and
	 * merge them.
	 *
	 * This also recomputes the impossible restriction count, since merging
	 * groups will intersect their restrictions, potentially introducing
	 * impossible restrictions.  Merging two already impossible restrictions
	 * will also *decrease* the count.
	 */
	fun mergeAllEquivalentSynonyms()
	{
		// First we determine the equivalence set of synonyms, based on whether
		// two synonyms share equivalent members.
		val initialSynonyms = synonymsArray()
		val count = initialSynonyms.size
		val groups = Array(count, ::mutableListOf)
		for (i in 0..<count)
		{
			inner@for (j in 0..<i)
			{
				val group1 = groups[i]
				val group2 = groups[j]
				if (group1 == group2) continue
				val syn1 = initialSynonyms[i].semanticValues()
				val syn2 = initialSynonyms[j].semanticValues()
//				if (constraintOrNull(syn1.first())!!.definitions.isEmpty() !=
//					constraintOrNull(syn2.first())!!.definitions.isEmpty())
//				{
//					// DO NOT mix synonyms where one has no definitions and the
//					// other does.  A synonym with no definition indicates it's
//					// holding information (restriction, synonymy) for a
//					// postponed instruction.
//					continue
//				}
				if (syn1.any { value1 ->
					syn2.any { value2 ->
						isEquivalentSemanticValue(value1, value2)
					}})
				{
					// Merge the equivalence sets.
					val (big, little) = when
					{
						group1.size > group2.size -> group1 to group2
						else -> group2 to group1
					}
					big.addAll(little)
					for (eachLittle in little)
					{
						groups[eachLittle] = big
					}
				}
			}
		}
		// We now know which sets of synonyms should be merged.  Merge them.
		for (group in groups.toSet())
		{
			for (i in 1..<group.size)
			{
				mergeExistingSemanticValues(
					initialSynonyms[group[0]].pickSemanticValue(),
					initialSynonyms[group[i]].pickSemanticValue())
			}
		}
		// Recompute the impossible restriction count.
		impossibleRestrictionCount =
			states.values.count(ValueState::isImpossible)
	}

	/**
	 * Transform this manifest by mapping its [L2SemanticValue]s.
	 *
	 * @param semanticValueTransformer
	 *   The transformation for [L2SemanticValue]s.
	 * @return
	 *   The transformed manifest.
	 */
	fun transform(
		semanticValueTransformer: (L2SemanticValue) -> L2SemanticValue
	): L2ValueManifest
	{
		assert(mode == BySemanticValue)
		val newManifest = L2ValueManifest(mode)
		for (oldSynonym in synonymsArray())
		{
			// A synonym restricted to a constant joins that constant's class,
			// which a later synonym may name too, so merge rather than assume
			// each synonym is new.
			newManifest.agglomerateSynonym(
				oldSynonym.semanticValues().map(semanticValueTransformer),
				restrictionFor(oldSynonym.pickSemanticValue()))
		}
		newManifest.check()
		return newManifest
	}

	/**
	 * Retain as definitions only those [L2Register]s that are in the given
	 * [Set], removing the rest.
	 *
	 * @param registersToRetain
	 *   The [L2Register]s that can be retained by the list of definitions as
	 *   all others are removed.
	 * @return
	 *   Whether the manifest was modified.
	 */
	fun retainRegisters(registersToRetain: Set<L2Register<*>>): Boolean
	{
		// Iterate over a copy of the map, so we can remove from it.  Registers
		// of every kind are subject to retention, so every kind's synonym is
		// visited.
		var changed = false
		synonymsArray().forEach { synonym ->
			RegisterKind.forEachKind { kind ->
				// Warning; don't switch to short-circuit "||".
				changed = changed or
					retainRegistersHelper(
						registersToRetain, synonym, kind.cast())
			}
		}
		// Removing constraints can only transition from impossible to
		// possible.
		impossibleRestrictionCount = states.values.count { it.isImpossible }
		check()
		return changed
	}

	/**
	 * A helper to allow the [RegisterKind] to be fixed within this scope.
	 * Answer whether any changes were made.
	 */
	private fun <K: RegisterKind<K>> retainRegistersHelper(
		registersToRetain: Set<L2Register<*>>,
		synonym: L2Synonym,
		kind: K
	): Boolean = updateRepresentation(synonym, kind) {
		val definitionList = definitions.toMutableList()
		val changed = definitionList.retainAll(registersToRetain)
		if (changed)
		{
			definitions = definitionList
		}
		changed
	}

	/**
	 * Remove all occurrences of the specified registers from this manifest.
	 */
	fun removeRegisters(registersToBeOverwritten: Set<L2Register<*>>)
	{
		if (registersToBeOverwritten.isEmpty()) return
		synonymsArray().forEach { synonym ->
			RegisterKind.forEachKind { kind ->
				updateDefinitions(synonym.pickSemanticValue(), kind.cast()) {
					filterNot(registersToBeOverwritten::contains)
				}
			}
		}
	}

	/**
	 * Retain information only about the [L2SemanticValue]s that are present in
	 * the given [Set], removing the rest.
	 *
	 * @param semanticValuesToRetain
	 *   The [L2SemanticValue]s that can be retained in the manifest.
	 */
	fun retainSemanticValues(
		semanticValuesToRetain: Set<L2SemanticValue>)
	{
		check()
		for (syn in synonymsArray())
		{
			retainSemanticValuesInSynonym(syn, semanticValuesToRetain)
		}
		check()
	}

	/**
	 * Within the given [L2Synonym], retain information only about the
	 * [semanticValuesToRetain].
	 */
	fun retainSemanticValuesInSynonym(
		synonym: L2Synonym,
		semanticValuesToRetain: Set<L2SemanticValue>)
	{
		val originalSemanticValues = synonym.semanticValues()
		val intersection =
			originalSemanticValues.intersect(semanticValuesToRetain)
		val valueClass = classFor(synonym.pickSemanticValue())
		val state = states[valueClass]!!
		val constant = state.restriction.constantOrNull
		val newSemanticValues: Set<L2SemanticValue> = when
		{
			// DO NOT add a constant to the new synonym if it's empty.
			intersection.isEmpty() -> intersection
			// Not a constant.
			constant == null -> intersection
			// Combine non-empty survivor set with a constant.
			else -> intersection + constant(constant)
		}
		// Exit quickly if no change to the synonym.
		if (newSemanticValues == originalSemanticValues) return
		// Unbind every original member; the survivors are rebound below.
		classOf.keys.removeAll(originalSemanticValues)
		// Exit quickly if no semantic values survive.
		if (newSemanticValues.isEmpty())
		{
			states.remove(valueClass)
			// See if we just eliminated an impossible constraint.
			if (state.isImpossible) impossibleRestrictionCount--
			return
		}
		// The class survives with a reduced membership; only its state is
		// replaced, so anything still holding the class stays valid.
		states[valueClass] = state.withMembers(newSemanticValues)
		bind(newSemanticValues, valueClass)
	}

	/**
	 * Check that this manifest is closed under congruence: no two classes hold
	 * invocations of one primitive whose arguments are in the same classes,
	 * since those invocations denote the same value.
	 *
	 * A violation means some path bound an invocation without merging it with
	 * its congruent peer.  It goes unnoticed until a merge point unifies the
	 * two classes after each already holds a register, and a phi then fails
	 * far from the path at fault.  This check fails at the fault.
	 *
	 * It examines every invocation in the manifest each time, which is too
	 * slow to leave on even under [deepManifestDebugCheck].
	 */
	private fun checkCongruenceClosed()
	{
		classOf.keys
			.filterIsInstance<L2SemanticPrimitiveInvocation>()
			.mapNotNull { invocation ->
				val argumentClasses = invocation.argumentSemanticValues
					.map { classOrNull(it) ?: return@mapNotNull null }
				(invocation.primitive to argumentClasses) to invocation
			}
			.groupBy({ it.first }, { it.second })
			.values
			.forEach { congruent ->
				val classes = congruent.mapTo(mutableSetOf(), ::classFor)
				assert(classes.size == 1)
				{
					"Manifest holds congruent primitive invocations in " +
						"distinct classes: $congruent"
				}
			}
	}

	/**
	 * Check that no synonym mentions an [L2SemanticPrimitiveInvocation] one of
	 * whose arguments is absent from this manifest.
	 *
	 * An invocation such as `Tag(x)` names a fact *about* `x`, so a manifest
	 * that holds it while having forgotten `x` claims to know the tag of a
	 * value it no longer knows at all.  Later passes that reasonably assume the
	 * argument is present – code splitting in particular, which consults the
	 * tag to decide what to duplicate – then misbehave a long way from the
	 * damage.
	 *
	 * [recordInvocationUse] is what keeps this true, by introducing an argument
	 * that is not already present when the invocation is bound.  This is the
	 * check that would catch a path that fails to.
	 */
	private fun checkInvocationArgumentsAreKnown()
	{
		states.values.forEach { state ->
			state.members
				.filterIsInstance<L2SemanticPrimitiveInvocation>()
				.forEach { invocation ->
					invocation.argumentSemanticValues.forEach { argument ->
						assert(hasSemanticValue(argument))
						{
							buildString {
								append("Manifest holds a primitive invocation ")
								append("whose argument it does not know.")
								append("\n  Invocation: $invocation")
								append("\n  Missing argument: $argument")
								append("\n  Its synonym: ${state.members}")
							}
						}
					}
				}
		}
	}

	/**
	 * Check that every value held in, or postponed to, a register of some
	 * kind has a restriction that fits that kind: within `i64` for an `int`
	 * register, and within `double` for a `float` register.  Unboxing is not
	 * checked at run time, so a value outside those bounds in such a register
	 * is illegal, not merely unproducible (doc/Optimization/Level_Two/
	 * Value_manifest.md §Restrictions.The int register invariant).
	 */
	private fun checkRepresentationsFitTheirKinds()
	{
		states.values.forEach { state ->
			state.forEachRepresentation { representation, kind ->
				if (representation.canProduceValue())
				{
					assert(state.restriction.type.fitsIn(kind))
					{
						buildString {
							append("Manifest holds a value in a $kind ")
							append("register, or postpones one, that its ")
							append("restriction does not fit.")
							append("\n  Restriction: ${state.restriction}")
							append("\n  Its synonym: ${state.members}")
						}
					}
				}
			}
		}
	}

	/**
	 * Check that no synonym holding an invocation of a side-effectless
	 * primitive is restricted to ⊤.  Such an invocation produces a value, so
	 * `any` is the weakest restriction it can truthfully have.  A ⊤ means a
	 * restriction that described nothing true was applied to the synonym, such
	 * as the default restriction of an argument introduced as an anchor, and
	 * propagating it to the invocation's arguments asks the primitive about a
	 * call that cannot happen.
	 */
	private fun checkInvocationsAreNotTop()
	{
		states.values.forEach { state ->
			val invocation = state.members
				.filterIsInstance<L2SemanticPrimitiveInvocation>()
				.firstOrNull { !it.primitive.l2HasSideEffect }
				?: return@forEach
			assert(!state.restriction.type.isTop)
			{
				buildString {
					append("Manifest restricts an invocation of a ")
					append("side-effectless primitive to ⊤.")
					append("\n  Invocation: $invocation")
					append("\n  Its synonym: ${state.members}")
				}
			}
		}
	}

	fun checkUniqueConstantSynonyms()
	{
		val constants = mutableMapOf<AvailObject, MutableSet<L2Synonym>>()
		states.values.forEach { state ->
			state.restriction.constantOrNull?.let { constant ->
				val synonym = state.synonym
				constants.computeIfAbsent(constant) {
					mutableSetOf()
				}.add(synonym)
			}
		}
		val nonunique = constants.entries.filter { (_, syns) ->
			syns.size > 1
				|| syns.single().semanticValues().none { it.isConstant }
		}
		assert(nonunique.isEmpty())
		{
			buildString {
				append(
					"Multiple synonyms are constrained to the same constant, " +
						"or are missing a semantic constant:")
				nonunique.forEach { (con, syns) ->
					append("\n\t$syns = $con")
				}
			}
		}
	}

	companion object
	{
		/** Perform deep, slow checks every time a manifest changes. */
		var deepManifestDebugCheck = false
	}
}
