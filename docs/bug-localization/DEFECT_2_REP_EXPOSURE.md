# Defect 2: Representation Invariant Violation in `PolicyParseResult`

* **Type:** Deliberately injected defect for bug-localization practice (SE314).
* **Symptom:** Mutating a caller-supplied error list after construction or calling `getSyntaxErrors().add(...)` silently alters internal state.
* **Root Cause:** Returning or storing the raw mutable `List<String>` reference breaks defensive copying and causes representation exposure.
* **Fix:** Defensively copy both `rules` and `syntaxErrors` in the constructor and wrap them in `Collections.unmodifiableList(...)`, verified by `PolicyParseResultRepExposureTest`.
