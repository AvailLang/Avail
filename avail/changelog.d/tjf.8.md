### VM and optimizer

- An unboxed integer operation whose arguments are not both small enough falls back to the boxed computation once, rather than generating another unboxed attempt inside the fallback each time the graph is regenerated (avail-tjf.8)

### Internal architecture

- `P_Satisfactions`, a private foldable pseudo-primitive, names how many of its values are instances of the corresponding types in its constant first argument; its restriction, an integer range, survives a control flow merge where facts about the separate values do not, so the merged paths on which some test failed still know that not every value satisfies its type (avail-tjf.8)
- The two-int-to-int primitive generator names the count of its arguments in range before unboxing them, and declines to unbox where that count cannot be two (avail-tjf.8)

### Beads closed

- `avail-tjf.8`
