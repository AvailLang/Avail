### Internal architecture

- Optimized code reads a returned value, the function that returned it, and a primitive's failure code only where execution enters or resumes the chunk, as optional outputs of the entry instructions; the separate instructions that read them later, and the hidden-state bookkeeping that kept those reads from moving past a call, are removed (avail-3ib)
- Only a function whose code creates a label is translated with a loop for restarting it; every other function, including every primitive function, has none (avail-3ib)

### Beads closed

- avail-3ib
