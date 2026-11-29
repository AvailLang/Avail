### VM and optimizer

- Callees are embedded again, now by an optimization pass after code splitting rather than during level one translation: a call in warm code whose function, or the raw function it was closed from, is known along that path is replaced by the callee's graph, including blocks that the caller creates and passes to primitives that invoke them, like `Cast_into_` (avail-tjf.4)
- Embedding runs twice, with code splitting between, so a callee's own calls that were not embedded when its chunk was built are embedded in the caller by the second pass, and the embedded code is specialized for what the caller knows (avail-tjf.4)
- A function is reoptimized once more, as `THIRD_JVM_TRANSLATION`, after another 200,000,000 calls at `SECOND_JVM_TRANSLATION`, giving it one more opportunity to embed callees that have been optimized since, and to embed them more deeply (avail-tjf.4)
- A call that could not be embedded only because its callee had not yet been optimized adds reoptimization pressure to the calling code, a tenth as much as a slow lookup, so a chunk that keeps making such calls is reoptimized soon, when it may embed them (avail-tjf.4)

### Internal architecture

- `EmbeddableCallSite` recognizes an invoke whose callee can be embedded, reads the caller's frame at the call from the continuation on the invoke's reification path, and builds the caller's frame in the embedded callee's freeze subgraphs by replaying that continuation's own freeze subgraph around it; an invoke whose result or reification path is not shaped as translation shapes every call is reported on standard error and left as a call (avail-tjf.4)
- `L2Inliner` reifies the caller's frame for an embedded fallback or wrong-result report at the replaced invoke's own reification target, and the embedding depth of a callee counts the frames its call site is already embedded in (avail-tjf.4)
- Slow lookups and calls awaiting embedding share one weighted count per raw function (`A_RawFunction.addReoptimizationPressure`, `OptimizationLevel.slowLookupPressure`, `pendingEmbeddingPressure`, `reoptimizationPressureThreshold`), replacing the count of fallback lookups; a thousand slow lookups still trigger reoptimization, as before (avail-tjf.4)

### Bug fixes

- Narrowing the object type that `P_GetObjectTypeField` reads to ⊥, as along a path that code splitting has proven impossible, crashed the optimizer by asking ⊥ for its fields; the primitive now says such a call must fail and would answer ⊥, and `P_GetObjectField` says the same of an object of type ⊥ (avail-tjf.4)

### Beads closed

- `avail-tjf.4`

### Beads opened

- `avail-vi8`
