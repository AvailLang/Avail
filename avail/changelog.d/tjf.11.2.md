### VM and optimizer

- A callee that loops by restarting its own label, but creates no label that escapes, can now be embedded in its caller, bringing its loop with it, and the loop is left by a new instruction wherever the callee returns (avail-tjf.11.2)
- A restart of a label whose frame's loop encloses the restart becomes a jump back to that loop's head, leaving any loops nested inside it, instead of reifying the label (avail-tjf.11.2)
- A value only postponed when a loop is entered, other than a constant or a primitive invocation, is computed once before the loop rather than on every pass (avail-tjf.11.2)
- Register liveness around a loop is computed as a least fixed point, so a register unused inside a loop no longer stays live through it, and the clamping of back edges is removed (avail-tjf.11.2, avail-6zs.4)

### Documentation

- The value manifest design describes values forced before a loop's entry, liveness around loops, and how nested loops are entered and left (avail-tjf.11.2)

### Internal architecture

- Each block records the heads of the loops that enclose it, and a generator can find the loop of the frame a label belongs to and generate a restart of it (avail-tjf.11.2)
- A block that ends by entering a loop is never split, so each loop head keeps its single entry (avail-tjf.11.2)

### Beads closed

- avail-tjf.11.2
- avail-6zs.4
