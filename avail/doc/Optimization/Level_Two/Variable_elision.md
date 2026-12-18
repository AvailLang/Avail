# Variable Elision

Level Two code avoids creating a variable object until something could
observe that object.  An *elided* variable exists only as the value in a
register that it would hold: its creation is postponed, each write to it is
folded into that postponed creation, and each read of it becomes a move of
the value the creation would store.  This applies to every variable that
Level Two code creates, whatever it is for: a local of the function being
optimized, a local of a function embedded in it, or any other.

The variable is created, or *realized*, when something needs the variable
object itself (see [Realization](#realization)).  A realized variable is
treated as *escaped*: other code may hold it, read it, write it, share it
with another fiber, or give it a reactor, so every later access to it is the
general, ordered form (see [Escape](#escape)).  Whether a variable is
realized is decided again by each regeneration of the graph, from what that
regeneration actually emits, so embedding a callee can expose a variable
that no longer needs to exist.

The governing invariant is that **L1 code only ever sees real variables**.
Any continuation that would expose an elided local to the L1 interpreter, or
to another fiber, first creates the missing variables and switches its own
resumption to the L1 interpreter.

## Scope

Elision applies to every variable created by an [L2_CREATE_VARIABLE], in
chunks that the [L1Translator] and the L2 optimizer produce.  The unoptimized
[L1Chunk] and the [SimpleChunk] create every local up front, as does the
optimizer when `L2Generator.enableVariableElision` is `false`.

## Realization

A variable is realized where its `Create` is emitted, which happens where
something needs the variable object itself:

- An instruction other than a read or write of the variable reads the
  variable's register: an invocation that passes it, a closing that captures
  it, a tuple that holds it.  Moves and phis only carry it along.
- A read of it cannot tell from the postponed creation's initial value
  whether the variable is assigned.
- A write's value is computed from the variable itself, such as a closure
  that captures the variable being stored into it, since its creation would
  then depend on its own result.
- The incoming edges of a control flow merge hold different postponed
  creations of it, which are emitted along those edges (see [Control flow
  merges](Value_manifest.md#control-flow-merges)).

A freeze subgraph also creates the variable, for the frame that resumes in
L1, without realizing it along the path that continues in L2 (see
[Freezing](#freezing)).

Nothing about realization is decided before translation.  Pushing a local in
the L1 code says little about whether it escapes, since L1 hands nearly all
of its control flow to dispatched primitives.  After a callee is embedded,
the closing that captured a variable may never be emitted, because the
embedded block reads its outer straight from the caller's variable, and that
variable's every read and write then dissolves.

## Instructions

The mechanism is carried by ordinary L2 instructions that the postponement
machinery knows how to transform.  The diagrams below use the shorthand on
the left.

- **`Create x := y`** — [L2_CREATE_VARIABLE].  Create a variable, local `#n`
  of its frame, initialized to `y`, or unassigned if `y` is `nil`.  It can
  always be postponed.
- **`Set x := y`** — [L2_SET_VARIABLE_NO_CHECK], or [L2_SET_VARIABLE], which
  also checks that `y` satisfies `x`'s write type.  While `x`'s `Create` is
  postponed, the `Set` dissolves into it (see [Postponed
  creation](#postponed-creation)).  Otherwise it is an ordinary write,
  ordered against everything else that might access `x`, which handles a
  shared variable and write reactors itself.
- **`v ← Get x`** — [L2_GET_VARIABLE].  Read `x` into `v`, branching on
  whether `x` is assigned.  While `x`'s `Create` is postponed, the `Get`
  dissolves into a move and a jump if the creation's initial value says
  whether `x` is assigned.  It branches, so it is never postponed.
- **`v ← GetClearing x`** — [L2_GET_VARIABLE_CLEARING_IF_MUTABLE].  Like
  `Get`, but also clear `x` if it is mutable, so the value read need not be
  made immutable.  The compiler emits the clearing read only for the last
  read of a local (`AvailGetLocalVariable.canClear`).  It dissolves as `Get`
  does, leaving the creation's initial value in place, since not clearing a
  variable is always safe.
- **`v ← Eject x`** — [L2_GET_VARIABLE_CLEARING].  Read `x` into `v` and
  always leave `x` unassigned, as `eject` does.  It dissolves as `Get` does,
  and on success also replaces the postponed `Create` with one whose initial
  value is `nil`.
- **`SaveAll`** — [L2_SAVE_ALL_AND_PC_TO_INT].  Begin reifying this frame,
  capturing the registers live where it resumes in an [A_RegisterDump].
- **`CreateContinuation`** — [L2_CREATE_CONTINUATION].  Build the frame's
  continuation, with the dump.  A slot whose variable has not been created
  holds `nil`, and a *freeze* edge leads to the subgraph that creates those
  variables (see [Freezing](#freezing)).
- **`EnterFreeze`** — [L2_ENTER_FREEZE].  Start a freeze subgraph, restoring
  the registers it needs from the dump.
- **`UpdateSlots`** — [L2_UPDATE_SLOTS].  Write variables into the frame
  slots of the continuation being frozen.
- **`ExitFreeze`** — [L2_EXIT_FREEZE].  End a freeze subgraph.  In a callee
  embedded in another chunk, it becomes a jump to the call site's freeze
  block instead (see [Embedded frames](#embedded-frames)).
- **`CreateL1Continuation`** — [L2_CREATE_L1_CONTINUATION].  In a freeze
  subgraph, build the frame of a call that was inlined around the continuation
  being frozen, as level one would have reified it.
- **`AddUnderFrozenFrame`** — [L2_ADD_UNDER_FROZEN_FRAME].  Slide such a frame
  beneath the frames built so far.
- **`Invoke`** — [L2_INVOKE]: a call that is not inlined, whether or not its
  function is known.
- **`Return`** — [L2_RETURN].

## Translation

The [L1Translator] emits one `Create x := nil` per local at the head of the
function's body, before the interrupt check.  The `Create` is postponed from
the start, so a continuation reified to service that interrupt already has a
freeze subgraph that creates it (see [Reification](#reification)).

The L1 operations that read and write a local translate to `Get`,
`GetClearing`, and the unchecked `Set`, since L1 code guarantees statically
that a value written to a local satisfies its type.  Those that read and
write an outer translate to the same instructions, which dissolve once the
function reading the outer is embedded in the one that created the variable.

## Escape

A variable that has become shared is open to reads and writes from other
fibers, so L2 can no longer track its value in registers.  A variable with a
reactor must run that reactor on each write.  Neither can happen to an
elided variable, since sharing a variable or adding a reactor to it takes a
reference to the variable object, and an elided variable has no object yet.
Only its own reads and writes can observe it, which is why they may dissolve.

Once realized, a variable is treated as escaped, whether or not anything has
actually been handed it.  Every later read and write of it is the general
instruction, which stays in place, ordered against invocations and against
other accesses, and handles a shared variable and write reactors.

The frame's continuation can be reached by other code only after it is
reified and made immutable or shared, by label creation, the debugger, or
another fiber.  That transition freezes the continuation (see
[Freezing](#freezing)), which creates the frame's elided variables and
switches it to the L1 interpreter, so the L2 code that elided them never
resumes with it.

## Postponement

A side-effect-free instruction with a single output can be *postponed*: the
regenerator records it in the edge's [L2ValueManifest] instead of emitting it,
and emits it only when something reads its output.  `Create` is postponable,
and the rules below say what happens when it reaches another instruction
while still postponed.

The initial translation by the [L1Translator] applies these rules, and so does
every regeneration that tracks semantic values, such as code splitting.  There
is no separate postponement pass.  There is no versioning of a variable
either: the postponed `Create`, moving forward through the graph and
absorbing each write, stands for the variable's current contents.

### Postponed creation

```mermaid
---
title: A postponed Create reaching another instruction
---
flowchart LR
 Set["Create x := y<br>Set x := z"]
 Set'["Create x := z<br><i>(unless z is<br>from x itself)</i>"]
 Set .-> Set'
 Get["Create x := y<br>v ← Get x"]
 Get'["Move v ← y<br>go to success<br><i>(failure: y nil)</i><br>Create x := y"]
 Get .-> Get'
 Clear["Create x := y<br>v ← GetClearing x"]
 Clear .-> Clear'["Move v ← y<br>go to success<br>Create x := y"]
 Eject["Create x := y<br>v ← Eject x"]
 Eject .-> Eject'["Move v ← y<br>go to success<br>Create x := nil"]
 Check["Create x := y<br>Set x := z <i>(checked)</i>"]
 Check .-> Check'["z fits x?<br>yes: Create x := z<br>no: failure,<br>Create x := y"]
 Call["Create x := y<br>Invoke / Return<br><i>(x not used)</i>"]
 Call'["Invoke / Return<br>Create x := y<br><i>(dead after Return)</i>"]
 Call .-> Call'
 Use["Create x := y<br>… x … <i>(x itself used)</i>"]
 Use .-> Use'["Create x := y<br>… x …<br><i>(emitted: x is needed)</i>"]
```

A `Set` replaces the postponed `Create` with one holding the written value,
right where the `Set` is, and continues to the `Set`'s success edge.  The
earlier initial value is unobserved, since nothing but the variable's own
reads could have seen it, and those have already dissolved into moves of it.
A checked `Set` whose value is not known to satisfy the variable's write type
first tests the value's type.  Where the test passes, the `Set` dissolves;
where it fails, so would the `Set`, leaving the variable unchanged, so control
goes to the `Set`'s failure edge with the `Create` still postponed.  A `Set`
whose value is computed from the variable itself does not dissolve: it reads
the variable, realizing it.

When the value `y` might or might not be assigned, the `Get` reads the
variable, which forces the `Create` to be emitted first.  After a
`GetClearing`, the postponed creation keeps its initial value: the clearing
read is the local's last read, so nothing observes the difference, and the
creation is never emitted unless something later needs the variable itself.
After an `Eject`, the variable must be unassigned, so the creation's initial
value becomes `nil`.

No invoked code can read or write a variable whose creation is still
postponed, so the `Create` passes an `Invoke` or a `Return`, and is dead
after a `Return`.  If the frame is reified during the `Invoke`, the `Create`
stays postponed past the creation of its continuation, and is emitted in
that continuation's freeze subgraph (see [Reification](#reification)).

### Reification

`SaveAll` has two outgoing edges: the *fall-through* edge, which goes on to
build and store the frame's continuation, and the *reference* edge, where
execution resumes when that continuation is returned into while still
mutable.  A postponed `Create` follows both.

```mermaid
---
title: A postponed Create reaching SaveAll
---
flowchart LR
 subgraph Before["&nbsp;"]
  direction TB
  BeforeHead["Create x <i>(local #n)</i> := y<br>SaveAll"]
  BeforeRef["…"]
  BeforeFall["…<br>CreateContinuation<br>&lt;… x …&gt;"]
  BeforeHead ..->|reference| BeforeRef
  BeforeHead -->|fall-through| BeforeFall
 end
 subgraph After["&nbsp;"]
  direction TB
  AfterHead["SaveAll"]
  AfterRef["Create x := y<br><i>(still postponed)</i><br>…"]
  AfterFall["…<br>CreateContinuation<br>&lt;… nil …&gt;"]
  AfterFreeze["EnterFreeze<br>Create x := y<br>UpdateSlots (x)<br>ExitFreeze"]
  AfterHead ..->|reference| AfterRef
  AfterHead -->|fall-through| AfterFall
  AfterFall ..->|freeze| AfterFreeze
 end
 Before .-> After
```

Along the reference edge the creation stays postponed, so a frame that is
resumed while its continuation is still mutable continues in L2 with its
locals still elided.

Along the fall-through edge the creation also stays postponed, until it
reaches the `CreateContinuation`.  There, each frame slot holding a variable
whose `Create` is still postponed is written as `nil` instead, so the
`Create` stays postponed past the `CreateContinuation`, and is dead along its
fall-through edge.  The `CreateContinuation` then gets a freeze edge, which
the postponed instructions follow into a new freeze subgraph: an
`EnterFreeze`, then an `UpdateSlots` that writes the variable of each slot
written as `nil` back into that slot, then an `ExitFreeze`.  Reading those
variables forces their `Create`s, which are therefore emitted in the freeze
subgraph and nowhere else along this path, each holding the value of the
variable's latest write.

A `CreateContinuation` starts with no freeze edge, and gains one, with its
freeze subgraph, the first time it is emitted by translation or by a
regeneration that tracks semantic values with some creation still postponed
there.  While a callee's graph is being embedded in another chunk, it gains
one even with nothing postponed there (see
[Embedded frames](#embedded-frames)).  After that, each regeneration
regenerates the freeze subgraph along with the rest of the graph, since the
`Create`s it forces exist nowhere else along this path.  A creation that
reaches a `CreateContinuation` that already has a freeze edge, as when a later
regeneration postpones it further, is emitted before the `CreateContinuation`
instead, as is any postponed instruction that cannot run in a freeze (see
[The freeze method](#the-freeze-method)).

Control never flows along the freeze edge.  Like the reference edge of
`SaveAll`, it carries the manifest and determines which registers are live,
and JVM translation turns it into saved and restored registers (see
[Freezing](#freezing)).

## Freezing

A continuation is *frozen* when its elided locals are created, the frames of
any calls inlined around it are built, and it is switched to resume in the L1
interpreter.
`ContinuationDescriptor.createElidedVariables` freezes a continuation.  It
runs:

- when the continuation becomes immutable or shared, from
  `o_MakeImmutableInternal` and `o_MakeSharedInternal`;
- when the interpreter returns into a reified continuation whose chunk has
  been invalidated, or while a debugger is attached
  (`Interpreter.checkValidity`).

A mutable continuation belongs to its fiber, and is returned into at most
once along the path that created it, so L2 can restore its registers and
carry on with its locals still elided.  Once the continuation is immutable,
it can be examined or resumed more than once, and each of those must see the
same variable objects.  Once it is shared, other fibers can reach it, and
through it the locals, which exposes them to concurrent modification.  Either
way the locals have escaped, so they are created, and the continuation
resumes in the L1 interpreter, whose execution only uses real variables.  An
invalidated chunk cannot be resumed in L2 at all, though its freeze method
still runs, so its frame likewise resumes in L1, with real variables.  A
frozen continuation whose enclosing frames were
built cannot resume in L2 either: its chunk would go on to run the code of
those frames itself, and the frozen frame would then return into the frames
that were built, running that code a second time.

It calls the `freeze` method of the continuation's chunk (`Chunk.freeze`),
then sets the continuation's chunk to the [L1Chunk], at the dump's
`fallbackEntryPoint`.  It does nothing for a continuation of the [L1Chunk] or
of a [SimpleChunk], neither of which elides locals, or for a continuation
without a register dump.  It also does nothing when the dump has no freeze
subgraph (a `FREEZE_OFFSET` of -1) and the function has no locals: nothing
was postponed and no enclosing frame is missing, so the continuation can keep
resuming in L2.

### Embedded frames

When the optimizer embeds a callee's graph in its caller's chunk
(`L2Optimizer.embedCallees`, `L2Inliner`), the callee's frame exists only as registers of that chunk.  A
reification inside the embedded code builds one continuation for the whole
chunk.  It is the frame of the innermost embedded call, its dump holds every
register live there, including those of the frames around it, and its caller
is the chunk's own caller.  Resumed in L2, it restores all of those
registers.  Level one, however, resumes one frame per continuation, so
freezing it must build the frames that the embedding left out.

While a callee's graph is being embedded, every `CreateContinuation` gets a
freeze subgraph, even one with nothing postponed there
(`L2GeneratorInterface.freezesBuildEnclosingFrames`).  The callee's
`ExitFreeze` does not end the freeze: it becomes a jump to the freeze block
of the call site (`L2Inliner.exitFreeze`, `L2Inliner.freezeBlock`).  The
call site is the invoke that the embedding replaces, and the
`CreateContinuation` on that invoke's reification path, which reifies the
caller's frame stopped at the call, describes the frame to build
(`EmbeddableCallSite`).  The call site fills its freeze block with:

- the creations of the caller's elided locals from that
  `CreateContinuation`'s freeze subgraph, the instructions before its
  `UpdateSlots`;
- a `CreateL1Continuation`, which builds the caller's frame as level one would
  have reified it during the call: the `CreateContinuation`'s slots, with the
  variables that its `UpdateSlots` writes in place of their nils, and the
  call's expected type at its stack pointer, resuming in the
  [L1Chunk] at `REENTRY_FROM_REIFIED_CALL`, with no dump and no
  caller;
- an `AddUnderFrozenFrame`, which slides that frame beneath the outermost
  frame built so far;
- the rest of that freeze subgraph after its `UpdateSlots`.  That is only an
  `ExitFreeze` when the caller is the chunk's own function.  When the caller
  is itself an embedded frame, it builds the frames around the caller, the
  same way, before its `ExitFreeze`.  An `ExitFreeze` reached while a
  callee's graph is being embedded becomes a jump to the freeze block of
  that embedding's call site in turn.

The frames are therefore built innermost first.  Each one slides between the
frame built before it and that frame's caller, so the last one, the frame of
the chunk's own function, takes the frozen continuation's original caller.
The creations of the caller's elided locals are replayed from the
`CreateContinuation`'s freeze subgraph, rather than forced from the
manifest, because that subgraph may be the only place they remain: a
regeneration that postponed them past the `CreateContinuation` left them
nowhere else along the paths through the call.  They are emitted in the
freeze block just as the frozen frame's own are emitted before its
`UpdateSlots`.

```mermaid
---
title: Freezing inside C, embedded in B, embedded in A's chunk
---
flowchart LR
 subgraph Subgraph["Freeze subgraph"]
  direction TB
  FreezeC["EnterFreeze<br>UpdateSlots <i>(C's slots)</i>"]
  FreezeB["CreateL1Continuation (B)<br>AddUnderFrozenFrame"]
  FreezeA["CreateL1Continuation (A)<br>AddUnderFrozenFrame<br>ExitFreeze"]
  FreezeC -->|"C's ExitFreeze"| FreezeB
  FreezeB -->|"B's ExitFreeze"| FreezeA
 end
 subgraph Frames["Resulting frames"]
  direction TB
  FrameC["frozen continuation <i>(C)</i>"]
  FrameB["B's frame"]
  FrameA["A's frame"]
  Caller["original caller"]
  FrameC -->|caller| FrameB
  FrameB -->|caller| FrameA
  FrameA -->|caller| Caller
 end
 Subgraph .-> Frames
```

### The freeze method

A chunk translated to JVM code has a `freeze` method if it has any freeze
subgraphs; every other chunk inherits one that does nothing.  The freeze
subgraphs are translated into that method rather than into `runChunk`.  Like
`runChunk`, it starts with a lookupswitch on an L2 offset, in this case the
dump's `FREEZE_OFFSET`, which is the offset of the `EnterFreeze` of the
continuation's freeze subgraph, or -1 to return at once.  It takes the
continuation in place of the interpreter, which it does not have, since a
continuation can be frozen on any thread.  Code in the freeze subgraph that
would use the interpreter only as an optimization does without: boxing an int
does not use the interpreter's recycling pool.

The method keeps the outermost frame built so far in a JVM local, which
starts as the continuation being frozen.  Each `AddUnderFrozenFrame` replaces
it with the frame it slides.  `UpdateSlots` comes before any of them, and
writes into the continuation being frozen.

Only an instruction that can run without an interpreter may travel along a
freeze edge.  `L2Instruction.canRunInFreeze` says whether a postponed
instruction can.  For an `L2_RUN_INFALLIBLE_PRIMITIVE` it is true only when
the primitive is `Isolated`, needing nothing of what runs it but a way to
fail.  Whenever a `CreateContinuation` has a freeze subgraph, each postponed
instruction that cannot run in a freeze is emitted before it, where there is
an interpreter.  An isolated primitive runs in the freeze method with
`FreezePrimitiveContext` as its context.  Its invocation was infallible where
it was translated, so a failure there is a broken invariant of the optimizer.

The freeze method of an invalidated chunk still runs, since returning into
a continuation of that chunk freezes it before it resumes in L1.  The
chunk's freeze subgraphs may come from callees it embedded under method
definitions that have since been removed, and that is still correct.  A
freeze subgraph makes no calls and performs no lookups, so it never
consults the methods as they are now.  It only completes state that the
continuation already owes: the variables of locals that were elided, and
the frames of calls embedded around it.  Those calls really happened, under
the definitions in force when they were made, so building their frames
from the code that was running them is exactly what reification would have
produced at that time.

The dump holds what the freeze subgraph needs.  When JVM translation finds a
`CreateContinuation` with a freeze edge, it finds the `SaveAll` whose dump that
`CreateContinuation` uses, by following the fall-through edge backward.  That
`SaveAll` creates its dump with room reserved after its own registers, one
object slot for each boxed register live along the freeze edge, and one long
slot for each int or float register.  The `CreateContinuation` fills that
room with those registers' values and records the `FREEZE_OFFSET`, and the
`EnterFreeze` restores them into the same registers.  The registers that
`SaveAll` saved come first and are unchanged, so resuming the continuation
in L2 restores them as before.  The values reserved for freezing are the
values at the `CreateContinuation`, so later changes to those registers
along its fall-through edge cannot affect them.

A dump with reserved room is always a new one, never the shared empty dump,
since it must hold its `FREEZE_OFFSET`.  The shared empty dumps have a
`FREEZE_OFFSET` of -1.

[A_RegisterDump]: ../../../src/main/kotlin/avail/descriptor/representation/A_RegisterDump.kt
[L1Chunk]: ../../../src/main/kotlin/avail/interpreter/levelOne/L1Chunk.kt
[L1Translator]: ../../../src/main/kotlin/avail/optimizer/L1Translator.kt
[SimpleChunk]: ../../../src/main/kotlin/avail/interpreter/levelTwoSimple/SimpleChunk.kt
[L2ValueManifest]: ../../../src/main/kotlin/avail/optimizer/manifest/L2ValueManifest.kt
[L2_ADD_UNDER_FROZEN_FRAME]: ../../../src/main/kotlin/avail/interpreter/levelTwo/operation/L2_ADD_UNDER_FROZEN_FRAME.kt
[L2_CREATE_CONTINUATION]: ../../../src/main/kotlin/avail/interpreter/levelTwo/operation/L2_CREATE_CONTINUATION.kt
[L2_CREATE_L1_CONTINUATION]: ../../../src/main/kotlin/avail/interpreter/levelTwo/operation/L2_CREATE_L1_CONTINUATION.kt
[L2_CREATE_VARIABLE]: ../../../src/main/kotlin/avail/interpreter/levelTwo/operation/variables/L2_CREATE_VARIABLE.kt
[L2_ENTER_FREEZE]: ../../../src/main/kotlin/avail/interpreter/levelTwo/operation/L2_ENTER_FREEZE.kt
[L2_EXIT_FREEZE]: ../../../src/main/kotlin/avail/interpreter/levelTwo/operation/L2_EXIT_FREEZE.kt
[L2_GET_VARIABLE]: ../../../src/main/kotlin/avail/interpreter/levelTwo/operation/variables/L2_GET_VARIABLE.kt
[L2_GET_VARIABLE_CLEARING]: ../../../src/main/kotlin/avail/interpreter/levelTwo/operation/variables/L2_GET_VARIABLE_CLEARING.kt
[L2_GET_VARIABLE_CLEARING_IF_MUTABLE]: ../../../src/main/kotlin/avail/interpreter/levelTwo/operation/variables/L2_GET_VARIABLE_CLEARING_IF_MUTABLE.kt
[L2_INVOKE]: ../../../src/main/kotlin/avail/interpreter/levelTwo/operation/L2_INVOKE.kt
[L2_RETURN]: ../../../src/main/kotlin/avail/interpreter/levelTwo/operation/L2_RETURN.kt
[L2_SAVE_ALL_AND_PC_TO_INT]: ../../../src/main/kotlin/avail/interpreter/levelTwo/operation/L2_SAVE_ALL_AND_PC_TO_INT.kt
[L2_SET_VARIABLE]: ../../../src/main/kotlin/avail/interpreter/levelTwo/operation/variables/L2_SET_VARIABLE.kt
[L2_SET_VARIABLE_NO_CHECK]: ../../../src/main/kotlin/avail/interpreter/levelTwo/operation/variables/L2_SET_VARIABLE_NO_CHECK.kt
[L2_UPDATE_SLOTS]: ../../../src/main/kotlin/avail/interpreter/levelTwo/operation/L2_UPDATE_SLOTS.kt
