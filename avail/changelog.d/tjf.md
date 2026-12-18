### VM and optimizer

- Every variable that optimized code creates, not only a local of the function being optimized, is elided until something needs the variable object itself, with each write folded into its postponed creation and each read answered from it; whether a variable is realized is decided again by each regeneration (avail-tjf)
- A method lookup in code that is not expected to run often, such as the code after a call that never returns, no longer counts toward reoptimizing its chunk, since it can never be expanded into dispatch logic, and the count only rebuilt the same chunk again and again (avail-tjf)
- Which blocks are cold is computed again after the optimizer expands its placeholder instructions, so code moved into the blocks of an expansion keeps its coldness (avail-tjf)

### Documentation

- A new design document, *Continuation freezing*, describes how a reified continuation holds its frame in a register dump until something needs its frame slots (avail-tjf)
- The design document on variable elision describes elision of every variable, realization, and escape (avail-tjf)

### Internal architecture

- A method lookup's two flags, whether it counts toward reoptimization and whether it is the fallback of expanded dispatch, are replaced by one kind, which also chooses the code generated for the lookup (avail-tjf)
- The instructions for reading and writing an elidable local are removed, since every variable access now dissolves into its postponed creation when the variable has not been created (avail-tjf)
- Each instruction says how to emit itself when some of its outgoing edges are known to be impossible, and blocks reached only through such edges are marked unreachable (avail-tjf)
- Optimizer listings show a call as a compact assignment from the called function, and a function closure with one argument per line (avail-tjf)
- Regression tests pin the type lattice for tuple types whose leading element types extend past each other's maximum sizes, and the embedding of a recursive quicksort into its caller (avail-tjf)

### Bug fixes

- Intersecting two tuple types answered the empty type whenever their element types were disjoint at a position past one type's maximum size, although that only limits the size of the tuples both types contain; this made the optimizer treat reachable code as unreachable (avail-tjf)
- The union of two tuple types forgot where the tuples of the type with the smaller maximum size end, so union was not associative and could answer a type too general for its inputs (avail-tjf)
- Concatenating two small tuples without permission to destroy them could leave the elements they shared with the result mutable, so a destructive operation on the result could change the inputs (avail-tjf)
- Copying part of a mutable tuple while destroying the original could destroy the elements the copy held (avail-tjf)
- A type restriction to a constant type could be judged to overlap a type that excluded that constant, because the constant's metatype also admits the constant's subtypes (avail-tjf)
- Masking an integer with a constant, when the mask left the integer unchanged, kept the integer's range rather than the range the mask guarantees (avail-tjf)
