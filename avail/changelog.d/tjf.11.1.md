### VM and optimizer

- A loop formed by restarting a label is entered, headed, and restarted by three new instructions, each carrying the frame's arguments; the loop's head has no phis, and every value that stays the same while the frame loops, such as its function, keeps the register it had on entry, instead of being copied around the loop (avail-tjf.11.1)
- A restart transfers all of its arguments into the loop head's registers at once, through the JVM operand stack, so arguments that trade places need no temporary, replacing the two full copies through temporaries that every restart used to make (avail-tjf.11.1)
- Register coloring considers the transfers of a loop's restarts before those of its entry, so the registers it merges save a transfer on every iteration rather than once (avail-tjf.11.1)

### Documentation

- The value manifest design describes loop heads, and no longer describes phis forced at them (avail-tjf.11.1)

### Internal architecture

- A loop head block records the frame whose restarts form its loop, and each semantic value can say whether it stays the same while a given frame loops (avail-tjf.11.1)
- The instruction that stripped the manifest before a loop's back edge, and the phis forced at a loop head, are removed (avail-tjf.11.1)
- Each instruction says whether a callee containing it can be embedded in a caller, and how it is embedded, instead of the inliner deciding both by its kind (avail-tjf.11.1)
- Regenerating a graph keeps each block's irremovability, so an entry point such as the block after a failed primitive stays a block of its own, except when a callee's graph is embedded in a caller (avail-tjf.11.1)

### Beads closed

- avail-tjf.11.1
