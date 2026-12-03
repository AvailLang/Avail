### VM and optimizer

- An infallible primitive that has already been turned into a direct run is offered its specialized generation again whenever the graph is regenerated, so arithmetic that only becomes known to fit in machine integers after code splitting is now computed unboxed (avail-tjf.9)
- A primitive's in-place code is written once against any call site, and serves both its calls and its direct runs (avail-tjf.9)
- A primitive that falls back to its own general invocation marks that fallback so it is never expanded again, while still letting it be folded or run directly when its arguments allow (avail-tjf.9)

### Internal architecture

- The separate instruction for calling a known function is merged into the general call instruction, which now tests whether its function is known (avail-tjf.9)
- A direct run of a primitive no longer carries a raw function; the few primitives that read their own function's literals or outers always generate other code instead (avail-tjf.9)
- Unused primitive hooks for rewriting and tracing direct runs are removed (avail-tjf.9)
- With sanity checks on, a finished optimized graph is checked to hold no unresolved impossible-code markers (avail-tjf.9)
- Optimizer listings abbreviate large constants and show an object's creation as one field assignment per line (avail-tjf.9)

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
- When one case of a multi-way dispatch on an object's variant became impossible, the neighboring ranges were joined without being widened, sending some variants to another case's code, and an edge shared by adjacent hashes claimed to carry only the first of them (avail-tjf.9)
