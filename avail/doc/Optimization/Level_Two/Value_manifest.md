# Value manifest

An [L2ValueManifest] records what the Level Two optimizer knows about the
values available at one point in a control flow graph: which semantic values
name the same value, the [TypeRestriction] bounding each value, which
registers hold it, and which postponed instruction would produce it if no
register does yet.  Every edge ([L2PcOperand]) carries its own manifest, and
the generator keeps a current manifest for the position where it is emitting
instructions.  A manifest is copied when control flow branches, narrowed
differently along each outgoing edge, and rebuilt from the incoming edges'
manifests when control flow merges.

This document describes how a manifest is structured and why, how values are
merged and narrowed, and the invariants that keep it consistent.  How
postponed instructions are moved and emitted is in
[Variable_elision.md](Variable_elision.md); how a block's synonyms and
restrictions survive regeneration of the graph is in
[Post_phi_data.md](Post_phi_data.md).

## Data model

A manifest separates the *identity* of a value from what is known about it.

- A [ValueClass] is the identity: an equivalence class of semantic values,
  holding nothing but a small integer id.
- A [ValueState] is what the manifest knows about one class: its members,
  its restriction, the classes of the primitive invocations computed from it,
  and one [Representation] per [RegisterKind].
- A [Representation] is what is known about the value in one register kind:
  the registers of that kind holding it, and at most one postponed
  instruction that would populate them.
- An [L2Synonym] is an immutable view of a state's members, hashed and
  compared by its member set.  It is how the rest of the optimizer refers to
  a group of synonymous values, and is never a key of the manifest's own
  maps.

```mermaid
classDiagram
    direction LR
    class L2ValueManifest {
        mode : GenerationMode
        classOf : Map~L2SemanticValue, ValueClass~
        forward : Map~ValueClass, ValueClass~
        states : Map~ValueClass, ValueState~
        postponedReaders : Map~ValueClass, Set~ValueClass~~
        impossibleRestrictionCount : Int
        nextValueClassId : Int
    }
    class ValueClass {
        <<value class>>
        id : Int
    }
    class ValueState {
        <<immutable>>
        members : Set~L2SemanticValue~
        restriction : TypeRestriction
        boxedRepresentation : Representation
        intRepresentation : Representation
        floatRepresentation : Representation
        usingClasses : Set~ValueClass~
    }
    class Representation~K~ {
        <<immutable>>
        definitions : List~L2Register~K~~
        postponedInstruction : L2Instruction?
    }
    class L2Synonym {
        <<immutable view>>
        semanticValues : Set~L2SemanticValue~
    }

    L2ValueManifest --> ValueClass : classOf, forward
    L2ValueManifest --> ValueState : states
    ValueState --> Representation : one per register kind
    ValueState --> ValueClass : usingClasses
    ValueState ..> L2Synonym : synonym
```

### Identity and state

The manifests of a control flow graph share a great deal.  Both outgoing
edges of a branch start from the same manifest, and must agree about which
value is which, while disagreeing about what is known of it: along one edge a
value is an integer, along the other it is not.  So the identity is shareable
and the state is not.

- A `ValueClass` holds no state at all, so the same class can be referred to
  from any number of manifests without one manifest's facts leaking into
  another's.  Merging two classes is recorded in each manifest's own
  [forwarding map](#the-manifests-maps), not in the class.
- A `ValueState` and its `Representation`s are immutable.  A manifest never
  changes a state in place; it builds a new one and replaces its own entry.
  States are therefore safely shared between a manifest and its copies, and
  copying a manifest clones only its maps.

### The manifest's maps

- `classOf` maps each semantic value the manifest knows to its class.  The
  class recorded there may since have been merged away, so every read goes
  through `resolve`.
- `forward` records each class that has been merged into another.  It is a
  union-find structure held entirely in the manifest: `resolve` follows the
  chain to the surviving class and compresses the path as it goes.
- `states` maps each surviving class to its `ValueState`.  A forwarded class
  has no state.
- `postponedReaders` maps a class to the classes whose postponed instructions
  read it (see [Postponed instructions](#postponed-instructions)).
- `impossibleRestrictionCount` counts the states whose restriction is
  impossible, so that `hasImpossibleRestriction` can tell the generator
  without a scan that the current position cannot be reached.
- `nextValueClassId` numbers classes.  Ids are allocated per manifest and
  continue from the original's when a manifest is copied, so a class created
  in a copy cannot collide with one it inherited.

`adoptEverythingFrom` is the one place that knows all of these, and copying
or inheriting a manifest goes through it, so that no part of what the
original knew can be quietly dropped.

### Determinism

Code generation must not vary from run to run, so nothing in a manifest may
iterate in an order that depends on identity hash codes.  `ValueClass`
compares and hashes by its id, which is assigned deterministically, and the
manifest's collections are Kotlin's insertion-ordered `mutableMapOf` and
`mutableSetOf`.  A collection keyed by a class or a semantic value is never
replaced with an explicit `HashMap` or `HashSet`.

### Generation modes

A manifest's [GenerationMode] says how the graph is held together.  In
`BySemanticValue` mode, the manifest tracks semantic values, postpones
instructions, and generates phis by matching semantic values at merges.  In
`ByRegister` and `WithFixedRegisterMap` modes, used by the late phases, the
graph is connected by registers instead: semantic values are not consulted
(`caresAboutSemanticValues` is false), and no representation has a
postponed instruction.  The mode of a long-lived manifest changes as the
phases progress, so it is the mode, not the presence of a map, that decides
whether semantic values are consulted.

### Known and live

A manifest can know a value without any register holding it.  In each
register kind, a value it knows has registers holding it, a postponed
instruction that would produce it, or neither.  It has neither when it is a
constant, which the generator can produce directly; an argument introduced
for a primitive invocation (see [Introduced arguments](#introduced-arguments));
a value restored by replaying post-phi data; or a value briefly between
being introduced and being written.  A postponed instruction is present
only when some member of the class has no register of that kind, and it is
never a move when the class has no register of that kind at all.

The queries distinguish two degrees of presence, and a third question that
cuts across them:

- *Known*: the value is a member of some class (`hasSemanticValue`).
  `equivalentSemanticValue` finds a known value equivalent to a given one.
- *Live* in a kind: some register of that kind holds the value's class
  (`hasLiveSemanticValue`).  `equivalentLiveSemanticValue` finds a live
  value equivalent to a given one, and `hasLiveSemanticValueInAnyKind` asks
  whether the value is live in any kind.
- *Producible*: code could produce the value here, without failing and
  without side effects (`isProducible`).  See
  [Producible](#producible).

A register holds its whole class, whichever member its write named.  A name
can join a class without being written, as when a move is elided, an
equality test succeeds, or post-phi data is replayed, and the registers
already holding the class then hold the value under that name too.  So
`getDefinitions` answers every register of the requested kind that holds
the class.

Reading a value that is known but not live forces its postponed
instruction to be emitted, so a caller that only needs to read a value
should use the known queries, and reuse a postponed equivalent rather than
compute the value again.  The live queries are for a caller that needs a
register already holding the value.

Registers and semantic values are not one to one.  In SSA form each
register has a single definition, but one value can be held by several
registers at once: a control flow merge creates new registers for the
values it carries, and a cold block can reconstruct a value that is already
held elsewhere.  That is why a `Representation` holds a list of registers.

### Producible

Being known is not enough to read a value: a manifest can know a value, and
what it is restricted to, with nothing able to produce it.  Such a value is
harmless, since nothing reads it, and its restriction is still worth
knowing.  `isProducible` answers whether a value could be produced boxed,
and it is producible when:

1. a register of any kind holds it, since boxing an unboxed value cannot
   fail;
2. it is a semantic constant, or its restriction is a single value;
3. it has a postponed instruction of any kind; or
4. it, or another member of its class, is a primitive invocation whose
   arguments are all producible (`producibleInvocationFor`).

The value need not be known: a semantic constant, or an invocation of
producible arguments, is producible without being in the manifest.  Only
the last case recurses, and it is tried last.  A class already being
checked does not count as producible along the path that reached it again,
which ends cycles such as the class `{x, x + 0}`, whose invocation reads `x`
itself.  An argument repeated within an invocation, as in `(a + a) + (a +
a)`, is checked again each time it appears, which costs little in practice.

Producing a value in an `int` or `float` register additionally requires
that its restriction fit the kind, since unboxing is not checked at run time
(see [The int register invariant](#the-int-register-invariant)).

## Semantic values

Every member of a state is an [L2SemanticValue].  A value held in an `int`
register and the same value held boxed are the same semantic value; the
register kind of the operand that reads or writes it says which
`Representation` is meant.  Keeping each kind's registers in a
`Representation` of their own is what lets one value be held in several
kinds at once without ever mixing registers of different kinds in one list.

Two kinds of semantic value deserve mention:

- An [L2SemanticConstant] names one particular value.  There is one per
  constant, so finding a constant's class is a lookup.  A class whose
  restriction becomes a single value always includes that value's semantic
  constant (see [Narrowing](#narrowing)).
- An [L2SemanticPrimitiveInvocation] names the result of applying a
  [Foldable] primitive to argument semantic values.  Only a foldable
  primitive can be named this way, which the invocation's type guarantees;
  a primitive is foldable by implementing `Foldable`, from which its
  `CanFold` flag is derived.  Values derived from another value are
  expressed this way: a value's type tag is an invocation of
  `P_ExtractTagOrdinal`, and an object's or object type's layout variant id
  is an invocation of `P_ExtractObjectVariantId` or
  `P_ExtractObjectTypeVariantId`.  Facts flow between an invocation and its
  arguments through the primitive, in both directions (see
  [Narrowing](#narrowing)).
- A closure is named by an invocation of `P_CloseFunction`, whose first
  argument is the raw function and whose others are the values of its
  outers.  Wherever the closure is known, its class therefore holds that
  invocation, which says what code the closure runs and what it captured,
  however the closure got there: through moves, postponement, or a merge
  whose incoming edges all closed the same values.  Two closings of the same
  raw function over the same values are congruent, and are one value, as
  function equality says they are.  The closing is also the instruction
  that makes the closure, an `L2_RUN_INFALLIBLE_PRIMITIVE` of
  `P_CloseFunction`, which is postponed like any other until something
  needs the closure itself.

An invocation is assumed to be infallible and stable wherever it is known:
running it again there produces the same value and cannot fail.  Its
arguments' types cannot always show this.  A subscript is known to be in
bounds only on the passing side of a bounds check, which no type expresses,
and a control flow merge can widen arguments whose combinations along each
incoming path could not fail.  So nothing checks it; an invocation is named
only where the primitive has run, or provably could run, without failing.

## Restrictions

Each state holds one [TypeRestriction], in boxed form, whatever registers
hold the value.  Its only flags are whether it may describe ⊥
(`CAN_BE_BOTTOM_FLAG`) and whether the value is known to be immutable
(`IMMUTABLE_FLAG`).  A restriction is *impossible* when it equals
`bottomRestriction`, meaning no value satisfies it, which in turn means the
position cannot be reached.

The manifest is the authority on read restrictions.  A read operand does not
store a restriction: while the graph is being generated it asks the current
manifest, and once the graph is complete it asks its block's post-phi data
(see [Post_phi_data.md](Post_phi_data.md#other-uses)).  A write operand
records the restriction of the value it writes.

Restrictions also carry the object and object type layout variants a value
may have.  These are read where no manifest exists: the JVM translation of
the object field instructions, and the dispatch lookup trees, which are built
from bare restrictions outside of Level Two generation.

### The int register invariant

Unboxing to an `int` register extracts a 64-bit value, and the extraction is
not checked at run time.  The guarantee is established beforehand, by a type
test whose passing edge carries the narrower restriction, or by the
restriction already being within the 64-bit range.  So:

> If a value has a non-empty `int` representation, its restriction is
> contained by `i64`.

This is a safety invariant.  [L2_UNBOX_INT] asserts it when added, and
[L2Generator]'s infallible int read asserts it before unboxing.  An
instruction that needs a narrower range, such as 32 bits, asserts that range
itself.

## Merging

Two classes are merged when they are shown to be the same value: by a move,
by an equality test along its equal edge, by a postponed instruction whose
result is a known constant, by replaying post-phi data, and by
[congruence](#congruence).  Merging is a strengthening, and nothing ever
splits a class except a control flow merge, which builds a new manifest
rather than altering an old one.

`agglomerateSynonym` is the general entry point.  It takes semantic values,
some of which may be unknown to the manifest, and a restriction they are
known to satisfy.  If they already form one class, it only narrows that
class.  Otherwise:

- One of the existing classes survives, or a new class is created if none of
  the values was known.  Every other class is forwarded to the survivor.
- The members are the union of the classes' members and the new values.
- The restriction is the intersection of the classes' restrictions and the
  given one, which may be strictly narrower than any of them, or impossible.
  `impossibleRestrictionCount` is adjusted for the states removed and the
  state added.
- Each register kind's `Representation` is reconciled separately: the
  registers of that kind from every class hold the merged value, and a
  postponed instruction is kept only when nothing yet writes the value in
  that kind.  A value with a constant member needs no postponed instruction,
  since a constant can be produced in any kind directly.
- The users (`usingClasses`) are the union of the classes' users.
- If the merged restriction is a single value, its semantic constant joins
  the class, merging with that constant's class if it has one.
- The members are bound to the survivor, which indexes any member that is a
  primitive invocation under the classes of its arguments.

Then congruent users are merged.

### Congruence

If two classes are the same value, then two invocations of one primitive
reading them are the same value as well.  After a merge, the users of the
merged classes are grouped by primitive and by the resolved classes of their
arguments, and each group with more than one class is merged.  That merge
may in turn make *its* users congruent, so the same step follows each merge
of users, as for any other merge.

An invocation bound after its arguments are already synonyms, such as one
replayed from an embedded callee's post-phi data, is checked as it is bound.
Since congruence is already closed, at most one other class holds an
invocation congruent with it, and that class is merged with the
invocation's.  It is found among the users of whichever argument class has
the fewest (see [Equivalence search](#equivalence-search)).

Congruence holds in this direction only.  Primitives are not injective: two
values can have the same tag without being the same value.  Merging two
invocations never merges their arguments.

### Termination

Every merge reduces the number of classes by at least one, so a cascade of
merges, including the merges congruence triggers, is finite.

## Narrowing

`updateRestriction` narrows a value's restriction, and always intersects:
the new restriction is the old one intersected with the narrowing, so a
narrowing can never weaken what is known.  If the intersection differs from
the old restriction, the change propagates immediately:

1. **Postponed consumers.**  Each postponed instruction that reads the value
   is re-narrowed (see [Postponed instructions](#postponed-instructions)).
2. **Constant.**  If the restriction became a single value, the class gains
   that value's semantic constant, merging with the constant's class if it
   exists.
3. **Users.**  Each primitive invocation computed from the value has its
   result recomputed from the primitive's `guaranteedRestriction` for the
   arguments' types, and is narrowed by the result.  This is skipped
   unless every argument satisfies the primitive's declared argument types,
   since the primitive's answer assumes a call that could actually happen.
4. **Arguments.**  Each primitive invocation among the value's members asks
   its primitive what the result's restriction implies about the arguments
   (`propagateManifestRestrictions`), which may narrow them.  Knowing a
   value's tag, for instance, says a good deal about the value.

Each of these narrows through the same entry point, and a step whose
intersection changes nothing propagates no further.  The comparison is
equality of the old and new restrictions, not `isStrongerThan`, which is
reflexive and would always report progress.

### Why recursion, not a worklist

Propagation recurses directly from the point of change.  It needs no
worklist because it damps:

- Restrictions only intersect, so each step either strictly narrows
  something or stops.
- Restrictions form a lattice with a bottom, so there is no infinite
  descending chain to follow.
- Each step reaches its neighbors through a map lookup or a member of the
  state, never through a search, and the neighborhood is small: the
  postponed readers of a class, the users of a value, and the arguments of
  an invocation.  Chains of derived values are short in practice.

So the depth is bounded by the size of the neighborhood, not of the manifest.

## Postponed instructions

In `BySemanticValue` mode, an instruction with no side effect can be
postponed: instead of being emitted, it is recorded in the representation of
the value it writes, and emitted only where the value is read.  The written
semantic values are not baked into the postponed instruction's write
operand; they are supplied from the class's members when it is emitted.
[Variable_elision.md](Variable_elision.md) describes when instructions are
postponed and where they are emitted.  This section describes how the
manifest holds them.

Moves are never recorded.  Postponing a move ([L2_MOVE]) only merges its
destination into its source's class, after which whatever produces the
source, a register or a postponed instruction, produces the destination as
well.  A constant move is not postponed either, since the constant can be
produced wherever it is needed.  Any other instruction is recorded through
`installOrFoldPostponed`: if its write restriction is already a single
value, the class simply joins that value's constant class and nothing is
postponed; otherwise the instruction is installed in the representation of
its kind and indexed in `postponedReaders` under the class of each value it
reads.

### Elided postponement

Some instructions need not be recorded at all, because the value's
existence and synonymy are enough to produce it again when it is needed
(`canBeElidedFromPostponement`): a move, a constant move, boxing or
unboxing, and an [L2_RUN_INFALLIBLE_PRIMITIVE] whose result names the
invocation of its primitive on its arguments.  Postponing one of these only
merges its outputs into their class, with the write's restriction, and
records nothing.  Whether an instruction may be postponed in the first place
is a separate question (`canBePostponed`); an infallible primitive defers
it to the primitive, which allows it when the primitive neither reads hidden
state nor has side effects.

The generator produces an elided value where it is read, through
`ensureDefinedOrEmitMove`: from a register of another kind by boxing or
unboxing, from a constant, from a postponed instruction, or by running a
producible invocation in the value's class.  Running one emits an
`L2_RUN_INFALLIBLE_PRIMITIVE` built from the [Foldable] primitive alone,
without a raw function, which only primitives that cannot be folded need;
its arguments are produced in turn as the instruction is added.  Code that
asks which instruction produces a value
(`L2ReadOperand.definitionSkippingMoves`) is given the instruction that
would run the invocation, as it is given a constant move for a constant.
The kinds of elision and the kinds of production must agree: each elidable
instruction is one the generator can produce again.

### Re-narrowing

When a value is narrowed, each postponed instruction that reads it may now
compute a more precise result.  `renarrowPostponedConsumersOf` finds them
through `postponedReaders`, asks each for a clone with its reads narrowed
(`narrowedForManifest`), computes the restriction those reads imply for its
write (`impliedWriteRestriction`), installs the clone, and narrows the
written value.  If that makes the value a single constant, the postponed
instruction is dropped, and a constant move will be emitted wherever the
value is needed.

The rules that make this sound:

- **Clone, never mutate.**  A postponed instruction is shared by every
  manifest copied from the one that recorded it, including both outgoing
  edges of a branch, whose narrowings contradict each other.  Re-narrowing
  produces a new instruction, which only this manifest holds.
- **Narrow from the manifest.**  The implied write restriction is computed
  from the manifest's restrictions for the reads, never from the producing
  instruction's write operand, so a chain of postponed instructions narrows
  link by link as each written value narrows.
- **Key by class.**  `postponedReaders` is keyed by the class read, not by a
  semantic value.  A narrowing reaches propagation through whichever member
  happened to be narrowed, which is often not the member the postponed
  instruction reads.  When classes merge, `forwardClass` moves the loser's
  readers to the survivor; the reader classes in the sets are resolved only
  when used.

### Refresh at emission

When a postponed instruction is finally emitted, as a clone in the block
that needs its value, the clone's write restriction is intersected with the
manifest's current restriction for the written value
(`refreshRestrictionsFrom`).  That picks up anything learned since the last
re-narrowing, whether or not re-narrowing propagated it, at no cost to
values that are never emitted.  Since the instruction being refreshed is a
fresh clone, mutating it is safe.

## Introduced arguments

A primitive invocation is meaningful only relative to the values it reads,
and congruence works through the arguments' classes.  If `x` and `y` both
have their tags computed and are then shown to be equal, the merge of `x`
and `y` is what makes `Tag(x)` and `Tag(y)` synonymous.  So when an
invocation is bound to a class, every argument the manifest does not yet
know is introduced as a class of its own (`recordInvocationUse`).  This
happens when a value is named only by something computed from it, and at
merges, where a postponed instruction's result can arrive before the values
it reads have been populated.

An introduced argument has no registers and no postponed instruction: it
anchors congruence, and is not a value anything reads from.  Its restriction
starts as the default, which says nothing about it, and the primitive is
then asked what the invocation's restriction implies about its arguments,
narrowing the argument as far as the facts allow.

Dead code removal regenerates the graph without the instructions it found
dead, so a value whose only writer was dead is not written in the new graph.
The synonyms it belonged to are not lost: the regenerator replays each
block's post-phi data at the start of the corresponding new block, which
re-establishes the synonyms and restrictions the old block knew, including
those of values with no writer at all (see
[Post_phi_data.md](Post_phi_data.md#replay)).

## Control flow merges

`populateForMerge` fills an empty manifest for a block with several
predecessors.  A block with one predecessor simply adopts that edge's
manifest.  A loop head is not a merge (see [Loop heads](#loop-heads)).

In `BySemanticValue` mode, each incoming manifest first simplifies its
postponed instructions, and the merge then proceeds in two phases.

**Slicing.**  The values that survive the merge are those known on every
incoming edge and [producible](#producible) on every incoming edge.  A
value whose postponement was elided survives this way, carried by the
invocation in its class.  The survivors are grouped by the list of synonyms
they belong to on each incoming edge, and each group, a *slice*, becomes
one class of the new manifest: values that were synonymous on every edge
stay synonymous, and values that were synonymous on only some edges are
split.  This is the one place where a class is split, and the information
lost here is what code splitting exists to recover.  Each slice is supplied
in one of four ways:

- **Constant.**  The slice holds a semantic constant, or the union of its
  restrictions is a single value.  It needs no register.
- **Registers.**  Some edge holds the slice in a register of some kind.
  Every edge must then hold it in a register of one kind, chosen to avoid
  producing it anew and to avoid reboxing where possible.
- **Postponed.**  No edge holds it in a register, and every edge has a
  postponed instruction for it in some kind, all `equivalentTo` one
  another, reading only values that survive the merge.
- **Implicit.**  No edge holds it in a register, no edge has a postponed
  instruction for it that is better than running its invocation, and it is
  named by an invocation of an `Isolated` primitive whose arguments survive
  the merge (see [Implicit values](#implicit-values)).

A slice that is none of the last three is supplied in registers.  The
postponed and implicit slices are then [grounded](#implicit-values), which
supplies in registers any of them that could only be produced from one
another.

**Phase one: agreement.**  Each edge lacking a register of the chosen kind
for a slice supplied in registers has the value produced there, by code
generated retroactively before the edge, after splitting it if necessary.
Producing one value can change how the edges supply another, by emitting a
postponed instruction or making a register live, so the slicing is redone
and the phase repeats until a pass produces nothing.  It terminates because
each repetition leaves more values live in registers.

Producing a value can also uncover a contradiction latent in an edge's
manifest: some restriction becomes impossible, showing that the edge can
never be taken.  The predecessor block is then reduced to a lone
`L2_IMPOSSIBLE_CODE`, or merely ended with one if it is an entry point or a
loop head, which removes the edge from the merge, and the phase starts over
with the edges that remain.  If none remains, the merge block is left
unreachable, with no code generated in it, and is removed as dead code.  If
one remains, the new manifest simply adopts its manifest.

**Phase two: construction.**  The edges now agree on how each slice is
supplied, so building the new manifest generates nothing but phis.  Each
slice becomes a class restricted to the union of the edges' restrictions,
or for a semantic constant, to that constant.  A slice supplied in
registers keeps every register that holds it on every edge, of any kind,
and gets a phi of its chosen kind unless one of those registers is of that
kind.  A postponed slice gets an instruction merged from the edges', still
postponed.  These are recorded after every class exists, so each is
indexed under the classes it reads.

Binding each new class's members rebuilds the index of users, so it never
needs to be carried across a merge separately.

### Loop heads

A loop is formed by restarts of a frame, and its head is generated before
any of its back edges exist, so the head cannot merge what they will bring.
It needs no merge.  The loop is entered by an `L2_LOOP_ENTER` carrying the
frame's initial arguments, and the head begins with an `L2_LOOP_HEAD`,
which writes the arguments afresh, restricted to their declared parameter
types.  Each restart is an `L2_JUMP_BACK` carrying new arguments.  The
three argument vectors correspond by position, and take the place of phis
for the arguments.  Only a frame whose code creates a label can be
restarted, so only such a frame has a loop.  A block cannot have both a
primitive and a label, so a frame with a primitive never has one.

Every other value at the head is one that stays the same while the frame
loops: a constant, the frame's function or caller, a value of a frame
outside the looping one, or an invocation of only such values.  The
entry's edge keeps exactly those, dropping the values of the looping
frame's slots, of frames inside it, and anything computed from them, along
with the registers of constants.  A value that is only postponed when the
loop is entered, such as a function that a caller closes and passes into
an embedded callee's loop, is forced before the `L2_LOOP_ENTER`, so that
the loop doesn't compute it again on every pass.  Only a postponed value
that is a constant or a primitive invocation stays postponed across the
entry.  The head adopts that edge's manifest, so it has exactly one entry,
and a block that ends with an `L2_LOOP_ENTER` is never split, since each
copy would bring another.  The registers it keeps were written before
the loop and dominate it, so every back edge supplies them unchanged: an
`L2_JUMP_BACK`'s edge manifest is a copy of the entry's.  Liveness along a
back edge is not taken from that manifest.  A register can be available at
the head and yet have no use inside the loop, and register coloring may then
reuse its register within the loop.  Instead, liveness analysis computes
the least fixed point around each loop: every back edge starts with nothing
live, and takes its head's live-in from one pass to the next until none
changes.

When phi moves are inserted, the entry and each back edge take over the
writes of the registers that the `L2_LOOP_HEAD` wrote, and the
`L2_LOOP_HEAD`, which generates no code, reads them instead, keeping them
and their restrictions visible at the head.  Each jump then transfers all
of its arguments into the head's registers at once, as a parallel move:
it pushes every argument onto the JVM operand stack, then pops each into
its head register, so an argument may come from a head register that the
same jump replaces, as when two arguments trade places, with no temporary
and no ordering of moves.

The arguments of one iteration end their lives at the jump, as the head
registers of the next begin theirs, so register coloring finds no
interference between an argument and the head register it is transferred
into, and treats each pair as a move it may coalesce, which elides that
transfer.  Merging two registers can rule out a later merge, so the
transfers of the back edges are considered before those of the entry: a
transfer saved at a back edge is saved on every iteration, one saved at
the entry only once.

Loops nest when a callee that loops is embedded in a caller, inside or
outside the caller's own loop.  Each block records the heads of the loops
that enclose it, innermost last, as the common prefix of its
predecessors' records: an `L2_LOOP_ENTER` adds its head, and an
`L2_LOOP_EXIT`, which generates no code, removes the innermost.  An
embedded callee that loops leaves its loops through exits wherever it
returns.  A restart of a frame whose loop encloses the current position
leaves every loop nested inside it, innermost first, then jumps back to
its head.  A restart of any other frame's label, even one still known
after its loop was left, reifies the label and restarts it, since a label
may outlive its frame and no jump reaches it.

### Implicit values

A group is implicit at a merge when no edge holds it in a register of any
kind, the edges do not all have equivalent postponed instructions for it,
and it can be produced by an invocation of an `Isolated` primitive in its
class, as after its postponement was [elided](#elided-postponement).  An
edge may have a postponed instruction for it only if that instruction
merely runs the same invocation (`canBeLeftBehindAtMerge`), which the edge
then leaves behind, since running the invocation after the merge does the
same thing.  The same invocation produces the group on every edge,
so nothing needs to be produced before the merge, and no phi is needed to
combine what the edges produced.  The group becomes a class of the new
manifest with no registers and no postponed instruction, restricted to the
union of the edges' restrictions, and is produced once, after the merge,
wherever it is first read.

Populating it in a register kind instead would produce it on every incoming
edge, each copy computing the same thing, and add a phi merely to rejoin
them; were the edges' copies postponed again in a later regeneration, they
would still not be recognized as one computation, since nothing records
them.

Any other postponed instruction is better than the invocation, and is never
left behind.  A primitive that generates code in place of its invocation,
such as unboxed division, typically ends one path with a postponed
`L2_BIT_LOGIC_OP` and another with a fallback to the invocation itself,
whose postponement is elided.  Carrying the group past the merge where those
paths meet would discard the unboxed arithmetic in favor of the general
invocation, and the same would happen to any later expansion of that
invocation, at its own merge.  Such a group is supplied in registers
instead, each edge producing it in its own way.

The group can be carried only if the new manifest can produce it, which
needs every argument of one of its invocations to be producible there.  A
group with an argument that neither survives nor is a semantic constant is
supplied in registers like any other.

Surviving is decided edge by edge, though, and is not enough on its own.
A slice supplied as a constant or in registers is producible in the new
manifest outright, but one supplied implicitly, or by a postponed
instruction, is producible only if what it reads is, and two slices can
each survive only through the other.  An embedded frame's function, for
example, is made by closing its code over an outer, and the outer is
extracted from the function.  On each edge the outer may be a different
constant, so both survive there, but after the merge neither is a
constant, and neither can be produced first.

So the slices are then *grounded*.  A slice supplied as a constant or in
registers is grounded.  A postponed slice is grounded once everything its
instructions read is a semantic constant or in a grounded slice, and an
implicit slice once the arguments of one of its invocations are.  A slice
still not grounded when nothing more can be is part of a cycle, so the
one on which the most others of them depend is supplied in registers
instead, and grounding resumes, until every slice is grounded.  In the
example, one of the two is supplied in registers, each edge producing its
own copy for a phi, and the other remains implicit, produced from it
wherever it is read.

In the register-connected modes, there are no postponed instructions, and
the merge is computed from the registers common to the incoming edges.

### Doomed positions

Besides its values, a manifest records whether it is *doomed*: whether no
value can ever be returned into the frame at that position.  An `L2_INVOKE`
that cannot return, because what it invokes can only fail or never returns,
has no return edge and no result.  It may still reify, as when the code it
runs raises an exception, so its reification path still captures the frame
as a continuation.  But nothing can be returned into that continuation
either, so resuming it is impossible.

The invoke marks the manifest doomed as it is added, before its edges copy
it, so the flag travels along the reification path, through the
`L2_SAVE_ALL_AND_PC_TO_INT` that captures the frame, into the block that
resumes it.  It ends at the `L2_CREATE_CONTINUATION` that captures that
frame, since what follows builds the frames around it, and a value may
still be returned into those: the invoked code may exit the doomed frame
itself with a value, returning it to the frame's caller.  A merge is doomed
only if every incoming edge is, and clearing a manifest clears the flag.
The entry point that resumes such a continuation would capture the returned
value; regenerating an `L2_ENTER_L2_CHUNK` with that write where the
manifest is doomed emits the entry point without its writes, followed by
unreachable code, which keeps the reification path from rejoining the code
after the call.  The visualizer marks a block reached only by doomed edges
with a skull.

## Equivalence search

`equivalentSemanticValue` and `equivalentLiveSemanticValue` look for a
semantic value in the manifest that is equivalent to a probe: the probe
itself, a member of its class, a value whose restriction is the constant
that the probe names, or an invocation of the same primitive whose arguments
are recursively equivalent (`isEquivalentSemanticValue`).  When the probe is
in the manifest, or live in the requested kind, the answer is immediate.

Otherwise, while the manifest tracks semantic values, the classes answer the
question without a scan, because three facts hold there:

- A value known to be a constant shares a class with that constant's
  semantic constant, since a restriction that becomes a constant joins the
  constant's class.
- Congruent invocations share a class (see [Congruence](#congruence)).
- Every bound invocation's arguments are bound too, and each argument's
  class records, as its users, the classes of the invocations that read it.

So a probe present in the manifest is equivalent to exactly the members of
its class.  An absent invocation is equivalent to the invocations of its
primitive whose arguments are in the classes of its own arguments'
equivalents, found recursively.  If some argument has no equivalent, neither
does the invocation, and the search ends at once.  Otherwise each candidate
reads every one of those classes, so it is among the users of each, and
only the users of the class with the fewest are examined.  Any other absent
probe is equivalent to nothing in the manifest.  Merging a newly bound
invocation with a congruent one finds the congruent one the same way.

The classes can find more than the pairwise test would: an invocation whose
argument is a synonym of an equivalent invocation, rather than such an
invocation itself, has the same argument class, though the pairwise test
does not relate them.  When `deepManifestDebugCheck` is set, each such
search also scans the manifest, and asserts that the classes found every
value the scan did.

In the register-connected modes, which do not keep these facts, the
manifest's semantic values are scanned instead.  The scan considers only
candidates of the probe's own concrete class, unless
the probe is a semantic constant or is present in the manifest.  That is
sound because, for an absent probe that is not a constant, every way
`isEquivalentSemanticValue` can succeed requires the two values to have the
same concrete class:

- Equality: the `equals` of every semantic value class requires the other
  value to be of that same, final class.
- Membership in one class requires the probe to be in the manifest, which
  is excluded.
- A constant probe can match a value of any class, which is why a constant
  probe is never filtered.
- A constant candidate matches only a probe present in the manifest, which
  is excluded.
- Two primitive invocations are of the same class.

Filtering keeps the candidates' order, and every candidate that could match
survives the filter, so the value found is the one an unfiltered scan would
find.

## Consistency checking

`check()` verifies a manifest's internal consistency, and does nothing
unless `deepManifestDebugCheck` is set, since it is far too slow to run
routinely.  It asserts:

- each semantic constant belongs to only one class;
- the classes reachable from `classOf`, once resolved, are exactly the keys
  of `states`;
- every argument of every primitive invocation in the manifest is known to
  it;
- no class holding an invocation of a side-effectless primitive is
  restricted to ⊤, since `any` is the weakest restriction such a value can
  truthfully have;
- a postponed instruction writes no explicit semantic values;
- a representation with registers or a postponed instruction has a
  restriction that fits its kind: within `i64` for `int`, and within
  `double` for `float`;
- no register appears in two places, except under a fixed register map;
- `impossibleRestrictionCount` equals the number of impossible states.

### The paired-update window

`classOf` and `states` must be updated together, and between the two
updates the invariants above do not hold.  That window is deliberate and
kept as short and as local as possible: the paired update happens inside a
single private operation, which does not call `check()` partway through, and
no public operation returns with the two maps disagreeing.

## Rejected alternatives

### A mutable L2Synonym

An `L2Synonym` that compared by identity and whose member set grew in place
would seem to provide a stable class identity without a separate
`ValueClass`.  It cannot work: synonyms are shared between the manifests of
a graph, so growing one along one edge of a branch would change it along the
other.  It also conflates identity with state, which are separated
precisely so that one can be shared and the other cannot.  Several uses
also depend on synonyms comparing by their members: grouping live values by
their per-edge synonyms at a control flow merge, matching postponed
instructions across edges as `InstructionEquivalence`s, and keying post-phi
data by synonym.

### Keying the manifest by value and kind

Keying the manifest's maps by a pair of semantic value and register kind
would also keep different kinds' registers apart, but it gives no stable
identity for a class, no union, and no way to reach a value's neighbors
except by search.  A `ValueState` with one `Representation` per kind keeps
the kinds apart and provides all three.

### A worklist for narrowing

Spreading propagation over a worklist was considered when each propagation
step had to search the manifest for the values to narrow next, which made
each step expensive.  Once neighbors are reached by lookup, a step costs a
few map accesses, and a worklist would add indirection without bounding
anything that is not already bounded (see
[Why recursion, not a worklist](#why-recursion-not-a-worklist)).

[L2ValueManifest]: ../../../src/main/kotlin/avail/optimizer/manifest/L2ValueManifest.kt
[ValueState]: ../../../src/main/kotlin/avail/optimizer/manifest/L2ValueManifest.kt
[Representation]: ../../../src/main/kotlin/avail/optimizer/manifest/L2ValueManifest.kt
[ValueClass]: ../../../src/main/kotlin/avail/optimizer/ValueClass.kt
[L2Synonym]: ../../../src/main/kotlin/avail/optimizer/L2Synonym.kt
[L2PcOperand]: ../../../src/main/kotlin/avail/interpreter/levelTwo/operand/L2PcOperand.kt
[TypeRestriction]: ../../../src/main/kotlin/avail/interpreter/levelTwo/operand/TypeRestriction.kt
[RegisterKind]: ../../../src/main/kotlin/avail/interpreter/levelTwo/register/RegisterKind.kt
[GenerationMode]: ../../../src/main/kotlin/avail/optimizer/L2Optimizer.kt
[L2SemanticValue]: ../../../src/main/kotlin/avail/optimizer/values/L2SemanticValue.kt
[L2SemanticConstant]: ../../../src/main/kotlin/avail/optimizer/values/L2SemanticConstant.kt
[L2SemanticPrimitiveInvocation]: ../../../src/main/kotlin/avail/optimizer/values/L2SemanticPrimitiveInvocation.kt
[L2_UNBOX_INT]: ../../../src/main/kotlin/avail/interpreter/levelTwo/operation/numbers/L2_UNBOX_INT.kt
[L2_MOVE]: ../../../src/main/kotlin/avail/interpreter/levelTwo/operation/L2_MOVE.kt
[L2_RUN_INFALLIBLE_PRIMITIVE]: ../../../src/main/kotlin/avail/interpreter/levelTwo/operation/L2_RUN_INFALLIBLE_PRIMITIVE.kt
[Foldable]: ../../../src/main/kotlin/avail/interpreter/primitive/Foldable.kt
[L2Generator]: ../../../src/main/kotlin/avail/optimizer/L2Generator.kt
[InstructionEquivalence]: ../../../src/main/kotlin/avail/interpreter/levelTwo/L2Instruction.kt
