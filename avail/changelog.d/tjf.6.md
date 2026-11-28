### VM and optimizer

- A tuple assembled from parts in level two code is built only where something reads it, and an element read from it is the value that supplied it, so a tuple used only to pass values along is never built (avail-tjf.6)
- An unboxed integer operation whose arguments are not both small enough falls back to the boxed computation once, rather than generating another unboxed attempt inside the fallback each time the graph is regenerated (avail-tjf.6)

### Internal architecture

- `P_CreateTuple`, a private foldable primitive, names every tuple assembled in level two code by its elements, `⟨e₁, …, eₙ⟩`; what an element excludes, the tuple excludes at that index, and the tuple's type narrows each element, so a fact about several values at once survives a control flow merge as one exclusion on their tuple (avail-tjf.6)
- `Primitive.guaranteedRestrictionFromArguments` answers what a primitive's result is guaranteed to be from its arguments' whole restrictions, exclusions included; the manifest uses it to narrow an invocation when an argument narrows (avail-tjf.6)
- `L2Generator.createTuple` folds a tuple of constants and otherwise emits a postponable `P_CreateTuple` invocation, in place of the template-and-update chain or `L2_CREATE_TUPLE`, which is gone; the choice of representation moves to the primitive's JVM code (avail-tjf.6)

### Bug fixes

- The value manifest treated two invocations of the same primitive as the same value when one's arguments began with the other's, so tuples of different sizes assembled from the same leading values merged into one impossible value, and code after them was discarded as unreachable (avail-tjf.6)
- The JVM code that built a string from characters, some of them constant, placed each constant one position early and read past the end of its list of constants (avail-tjf.6)

### Beads closed

- `avail-tjf.6`

### Beads opened

- `avail-tjf.7`
