### Standard library

- A continuation's or a label's caller is answered as a tuple of at most one continuation, of the type `continuation?` (formerly the special object `continuation variable`), instead of as a new variable, so asking twice gives equal answers (avail-tjf.9)
- Asking a function type for a parameter type no longer rejects an index past the static arity, nor narrows the answer to subtypes of the static parameter type, since a subtype of a function type may accept more parameters, and more general ones (avail-tjf.9)

### VM and optimizer

- A primitive's algebraic identities, such as `x + 0 = x` or `x ⊕ x = 0`, now apply at calls as well as at runs of the primitive, including calls that might fail for other arguments (avail-tjf.9)
- A call that can never return has no result and no return edge, and the code that resumes its reified continuation, or anything else that would return into that frame, ends in unreachable code (avail-tjf.9)
- An infallible primitive that has already been turned into a direct run is offered its specialized generation again whenever the graph is regenerated, so arithmetic that only becomes known to fit in machine integers after code splitting is now computed unboxed (avail-tjf.9)
- A primitive's in-place code is written once against any call site, and serves both its calls and its direct runs (avail-tjf.9)
- A primitive that falls back to its own general invocation marks that fallback so it is never expanded again, while still letting it be folded or run directly when its arguments allow (avail-tjf.9)

### Internal architecture

- The separate instruction for calling a known function is merged into the general call instruction, which now tests whether its function is known (avail-tjf.9)
- A direct run of a primitive no longer carries a raw function; the few primitives that read their own function's literals or outers always generate other code instead (avail-tjf.9)
- Unused primitive hooks for rewriting and tracing direct runs are removed (avail-tjf.9)
- With sanity checks on, a finished optimized graph is checked to hold no unresolved impossible-code markers (avail-tjf.9)
- Optimizer listings abbreviate large constants and show an object's creation as one field assignment per line (avail-tjf.9)
- Each chunk is now a single object: the parallel hierarchies of chunk descriptions and executable chunks are merged into `Chunk`, with `L1Chunk`, `SimpleChunk`, and the abstract `L2JVMChunk` that each generated class extends, constructed directly from its description (avail-tjf.9)
- An optimized chunk no longer keeps its instruction list or final graph, and keeps the graph that callers embed only softly, so memory pressure can reclaim it; debugger support for re-dumping a chunk's generated files is removed, since the translator writes them when generating the class (avail-tjf.9)
- Primitives that may be folded are distinguished from stable ones, whose calls with equal arguments answer equal results; only a stable primitive's calls are treated as values by the optimizer (avail-tjf.9)
- Reading a function's outer is an invocation of a new stable primitive, replacing the dedicated instruction and semantic value, so an outer of a closure built in the same chunk is known to be the value the closure captured (avail-tjf.9)
- A primitive writes the code it generates in place of an invocation once, for calls and runs alike; the separate hook for regenerating a run is removed, and the dedicated instruction for an in-range tuple slice is replaced by an infallible run of the slicing primitive (avail-tjf.9)
- Optimizer graphs mark with a skull each block reached only after a call that cannot return (avail-tjf.9)

### Bug fixes

- A value that no incoming path of a control flow merge had computed yet, but that every path could compute the same way from values it already had, was computed separately on each incoming path, often through boxed numbers, and the copies rejoined; it is now carried past the merge and computed once, where it is first needed, so arithmetic such as a Mersenne Twister's seeding stays on unboxed integers (avail-tjf.9)
- A call of a known function declared too few effects on hidden VM state, so other instructions could in principle be reordered across it (avail-tjf.9)
- Reading a global variable or a private object field through a function that was not known exactly could run the primitive against the caller's function instead of the callee's (avail-tjf.9)
- Optimizing `0 + x` or `x + 0` skipped the identity exactly when it applied, and `0 & y` produced `y` instead of `0` (avail-tjf.9)
- An unboxed addition or subtraction that was certain to overflow still kept a path for an in-range result, which could leave an impossible path flowing into a merge and abort optimization (avail-tjf.9)
- Adding a finite number to an infinity, or subtracting one from it, was predicted to produce no value at all, which made the optimizer treat the code after such arithmetic as unreachable (avail-tjf.9)
- A contradiction found after a call could erase the code that resumes the call's reified continuation, failing JVM code generation; it now ends only the path after the call, and removes the call only when the call's continuation itself cannot be built (avail-tjf.9)
- A call or branch whose result could never be produced along one path was removed entirely, even though its other paths were still possible (avail-tjf.9)
- After an unboxed addition, subtraction, or multiplication overflowed, its fallback to the boxed operation could generate the same unboxed operation again (avail-tjf.9)
- Where an unboxed computation met its own boxed fallback, the unboxed computation could be discarded in favor of running the boxed primitive after the merge, so division, and arithmetic on numbers that may exceed 64 bits, stayed boxed (avail-tjf.9)
- A method held the chunks that depended on it strongly, so chunks replaced by reoptimization, with their graphs, stayed in memory until evicted, and long runs that reoptimize often ran out of memory (avail-tjf.9)
- When one case of a multi-way dispatch on an object's variant became impossible, the neighboring ranges were joined without being widened, sending some variants to another case's code, and an edge shared by adjacent hashes claimed to carry only the first of them (avail-tjf.9)
- After a control flow merge, a closure and an outer it captured could each be expected to be recomputed from the other, so neither could be produced and optimization aborted; such a merge now keeps one of them in a register (avail-tjf.9)
- Dividing a floating-point number by zero was assumed always to fail, so the optimizer treated the code after it as unreachable; only an integer divided by zero fails (avail-tjf.9)
- Asking a function type for a parameter type at an index past its arity was assumed always to fail, though a subtype of the function type may accept more parameters; and an index that might be past the arity was assumed never to fail (avail-tjf.9)

### Beads closed

- avail-tjf.9

### Beads opened

- avail-tjf.11
