### VM and optimizer

- A test that a value held as an int is of an integer type is made by comparing the int with only those bounds of the type that the value is not already known to satisfy, rather than by boxing the value and testing its type; it applies whenever the values that pass lie within bounds that no failing value lies between (avail-tjf.5)

### Internal architecture

- The switch for variable elision, `enableVariableElision`, lives with the other optimizer settings in `L2Generator`'s companion, rather than in `L1Translator` (avail-tjf.5)

### Bug fixes

- Code splitting no longer discards a wish to know a value exactly at a merge whose incoming paths each know the value but disagree about it, so a function answering a constant along each of several paths returns each constant directly instead of merging them first (avail-tjf.5)
- Looking up a Java field or method of ⊥, which is an instance of every type of type, crashed the VM, including when the optimizer folded such a lookup along a path it had proven impossible; the lookup now fails, as for a type with no such field or method (avail-tjf.5)

### Beads closed

- `avail-tjf.5`

### Beads opened

- `avail-tjf.9`
- `avail-c81`
