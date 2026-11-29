### VM and optimizer

- A message send is translated to level two as a slow method lookup followed by one call of whatever function it finds; code splitting then expands the lookup into dispatch logic wherever knowing the function would pay, splitting the call into one per method definition, and each split call becomes the definition's primitive code where it has one (avail-tjf.3)
- A call of a function closed in the same chunk, whose code is a primitive, becomes the primitive's own code whenever the graph is regenerated (avail-tjf.3)
- After an unboxed integer operation overflows, its boxed fallback knows the answer is outside the unboxed range, so regenerating the graph does not try the unboxed code there again, and adding or multiplying two values that fit runs the boxed primitive directly instead of calling it (avail-tjf.3)
- Rounding a whole number down to a multiple, `(a ÷ d) × d`, is known to lie between `a - (d - 1)` (and zero) and `a`, so it never needs an overflow check (avail-tjf.3)

### Internal architecture

- `CallSiteHelper` is gone, along with the per-definition invocation sites and the separate checked and unchecked result slots of a call; a send's result has one slot, its return-type check is generated once, and reification re-enters just before it (avail-tjf.3)
- `L2SemanticLookup` names the function looked up at a call site, by the calling frame and the call's pc; the lookup writes it and the call reads it (avail-tjf.3)
- `L2DispatchSite` is what a lookup tree's `DecisionStep`s generate their tests for, in place of `CallSiteHelper` (avail-tjf.3)
- An instruction can tell code splitting which wished-for conditions it could make true along its edges by expanding (`L2Instruction.conditionsSatisfiableByExpansion`, `emitExpandedInstruction`), and whether regeneration would rewrite it (`rewritesWhenRegenerated`); code splitting regenerates whenever something would be rewritten, even with nothing to split (avail-tjf.3)
- `L2_LOOKUP_BY_VALUES` claims wishes for its looked-up function to be known exactly, and expands into dispatch logic whose undecided cases share one fallback lookup that never expands again; it always expands when only one function can be found (avail-tjf.3)
- `L2_INVOKE` claims wishes for its result to meet a restriction that some function it may call guarantees, so a send's return-type check splits away along the paths whose results pass it statically; `L2_INVOKE_CONSTANT_FUNCTION` narrows its result to what its function guarantees (avail-tjf.3)
- `L2Inliner` no longer has an entry point for level one translation; its graph-copying core takes the block where the caller's frame is reified, and leaves its freeze and return blocks for the call site to generate (avail-tjf.3)
- The two-int-to-int primitive generator sends the overflow path to its own fallback (`BinaryIntGeneratorHelper.outputOutOfRange`), whose answer excludes the unboxed range (`BinaryNonIntGeneratorHelper.answerRestriction`), and its fallback calls may generate in place again when the graph is regenerated, under whatever is then known (avail-tjf.3)
- An instruction can declare its block warm whatever its successors are (`L2Instruction.isWarm`): a loop's jump back, and a call that never returns but restarts or exits a continuation; a call that never returns is cold only if it cannot switch continuations as a jump (avail-tjf.3)
- The per-pass `.l2` dumps mark cold blocks with ❄ (avail-tjf.3)

### Bug fixes

- Code splitting treated a loop's body as cold when the loop's restart was still a call, since the call never returns, and the coldness persisted after the restart became a jump back, so the body raised no wishes and was barely split (avail-tjf.3)
- A redundant control flow instruction, whose result was already computed along the same path, was dropped without its jump, leaving the block unterminated; it is now replaced by a jump along the edge of its result (avail-tjf.3)
- Falling back to level one after a failed lookup for a send with no arguments, made when the stack was empty, wrote past the end of the frame's slots (avail-tjf.3)
- The bound on `(a ÷ d) × d` was applied only to values that fit in 32 bits, a leftover from before level two registers held 64-bit integers (avail-tjf.3)

### Beads closed

- `avail-tjf.3`

### Beads opened

- `avail-vyw`
- `avail-5lb`
- `avail-tjf.6`
- `avail-tjf.8`
