### Bug fixes

- A value that no incoming path of a control flow merge had computed yet, but that every path could compute the same way from values it already had, was computed separately on each incoming path, often through boxed numbers, and the copies rejoined; it is now carried past the merge and computed once, where it is first needed, so arithmetic such as a Mersenne Twister's seeding stays on unboxed integers (avail-tjf.9)
