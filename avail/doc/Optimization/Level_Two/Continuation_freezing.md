# Continuation Freezing

A Level Two chunk runs a *frame*: one activation of the function the chunk
was made for, together with every callee embedded in it.  While the frame
runs, its state lives in JVM locals and registers, and the variables whose
creation it postponed do not exist at all (see [Variable
elision](Variable_elision.md)).  When the stack is reified, the frame becomes
a continuation that holds that state in a [register dump][A_RegisterDump],
not in its frame slots.  The frame slots, the postponed variables, and the
frames of the calls embedded around this one are produced only when
something needs them, by *freezing* the continuation.

Freezing is lazy so that the common uses of a reified continuation, which
are resuming it and passing it around, cost no more than the dump that
reification already writes.  Only reflection and sharing pay for frame
slots.

## States

A frame is in one of three states.

- **Running.**  The frame is executing, or is waiting on a call it made,
  with its state on the JVM stack.  No continuation object exists.
- **Dumped.**  The frame has been reified into a continuation holding its
  function, its caller, its level one `pc` and `stackp`, its chunk and level
  two offset, and its register dump.  None of its frame slots is filled,
  none of its postponed variables exists, and the frames of the calls
  embedded around it are not built.  The register dump holds every value a
  freeze needs.  A dumped continuation may be mutable or immutable, but never
  shared.
- **Frozen.**  The continuation is an ordinary level one continuation, as the
  [L1Chunk] would have reified it: every frame slot is filled, every variable
  the frame postponed exists and is held in its slot, the frames of the
  calls that were embedded around it have been built and slid beneath it,
  and its chunk is the [L1Chunk], with its offset at the level one
  resumption point.  A frozen continuation never returns to the dumped state.

```mermaid
---
title: The states of a reified frame
---
stateDiagram-v2
	[*] --> Running: invoke
	Running --> Running: call / return
	Running --> Dumped: reify
	Running --> [*]: return
	Dumped --> Running: return into (chunk valid)
	Dumped --> Dumped: makeImmutable
	Dumped --> Frozen: freeze
	Dumped --> Dumped: resume immutable (nothing created)
	Dumped --> Frozen: resume immutable (variables created)
	Frozen --> Frozen: resume, reflect, makeShared
	Frozen --> [*]: resume in L1
	note right of Dumped
freeze is triggered by makeShared,
reflection, invalidation, and equality
	end note
```

## Call and return

A call from a running frame is a JVM call, and a return is a JVM return.
No continuation exists, and a return needs no validity check: a chunk is
invalidated only at a safe point, and no safe point can occur while any
state is on the JVM stack.

## Reification

When a callee suspends the fiber, raises an exception, yields its
timeslice, reaches the debugger, or creates a label, every running frame on
the JVM stack is reified.  Each frame runs its reification path, an
[L2_SAVE_ALL_AND_PC_TO_INT] followed by an [L2_CREATE_CONTINUATION], which
builds the dumped continuation and writes no frame slot.  The postponed
creations, and the values of every frame slot, travel along the
continuation's freeze edge, so the registers that hold them are saved in the
dump (see [Freezing](Variable_elision.md#freezing)).

## Return into a dumped continuation

Returning into a mutable dumped continuation whose chunk is still valid
restores the registers from the dump and continues the chunk at the
continuation's level two offset, running the frame again.  This is the
ordinary case: a reified caller being returned into, or a fiber resuming
after a suspension.  A fiber's continuation stays mutable even when the
fiber is shared, so suspending a fiber does not freeze its frames.

If the chunk has been invalidated, the continuation is frozen first, and
resumes in the level one interpreter.

An immutable continuation may be resumed more than once, as when the caller
of a stored label is exited into twice, and each resumption must see the
same variables: a variable created by one resumption of the dump would not
be the variable seen by the next.  So resuming an immutable dumped
continuation first runs the creations postponed along the path that
reached its reification point:

- If that path postponed no creation, nothing is created, and the frame
  continues in its chunk.  The continuation stays dumped, and every later
  resumption of it does the same.
- If any variable is created, the continuation is frozen, and the frame
  continues in the level one interpreter.  Continuing in the chunk instead
  would merge a path on which those variables exist with paths on which
  they are still postponed, which forces their creation on every path, and
  splitting the code by which variables exist would multiply it for each
  postponed variable.  Level one already holds every variable in a frame
  slot, so it is where the frame continues.

Creating a label makes the whole caller chain immutable, so after a label
is created, each frame below it whose path postponed a variable continues
in level one when it is returned into.  A frame with nothing postponed
continues in its chunk, and a frame that is never returned into, as when
an exception unwinds past it, is never frozen at all.

## Immutability and sharing

Making a dumped continuation immutable changes only its descriptor, up the
caller chain, and does not freeze it.  The freeze may later write the
continuation's frame slots, caller, chunk and offset even though it is
immutable; those fields are private to the virtual machine, and no Avail
code reads them except through a freeze.

Making a continuation shared freezes it first, and with it every
continuation down its caller chain.  So **a shared continuation is always
frozen**: a level one continuation with every value and variable present,
whose whole caller chain is shared and frozen too.  Since only an unshared
continuation is ever frozen, a freeze never races with another fiber.

Creating a label makes the label, and so its caller chain, immutable.  That
does not freeze the chain, so a frame below a label stays in its chunk
until something resumes or examines it (see [Return into a dumped
continuation](#return-into-a-dumped-continuation)).

## Reflection

Reading a continuation's function, level one `pc`, or `stackp` needs no
freeze: those are fixed when the continuation is built.  Reading its frame
slots does, as does building a description of the stack.

A continuation answers its caller in two ways:

- Its *level two caller* is the continuation of whatever invoked the chunk,
  skipping the frames of the calls embedded around this one.  Searching for
  an exception handler, to mark it or to catch an exception, walks level two
  callers, and so freezes nothing.
- Its *level one caller* is the caller as level one would see it, in which
  each embedded call is a frame of its own.  It exists only once the
  continuation is frozen.  The debugger and stack traces walk level one
  callers, freezing each continuation as they reach it, so only the frames
  actually visited are frozen.

## Equality

The virtual machine treats a continuation as an identity: the frame it
reifies.  Avail equality and hashing compare continuations by their level
one state instead, so each first freezes both continuations all the way down
their caller chains.

[A_RegisterDump]: ../../../src/main/kotlin/avail/descriptor/representation/A_RegisterDump.kt
[L1Chunk]: ../../../src/main/kotlin/avail/interpreter/levelOne/L1Chunk.kt
[L2_CREATE_CONTINUATION]: ../../../src/main/kotlin/avail/interpreter/levelTwo/operation/L2_CREATE_CONTINUATION.kt
[L2_SAVE_ALL_AND_PC_TO_INT]: ../../../src/main/kotlin/avail/interpreter/levelTwo/operation/L2_SAVE_ALL_AND_PC_TO_INT.kt
