# Defect 1: Cycle Guard Removal in `RecursiveDetourRouter`

* **Type:** Deliberately injected defect for bug-localization practice (SE314).
* **Symptom:** `java.lang.StackOverflowError` during route search on a cyclic road graph (`A -> B -> A`).
* **Root Cause:** Without tracking visited nodes (`visited.add(current)`), recursive exploration never terminates when the road network contains a cycle.
* **Fix:** Restore the visited-set guard before recursing into neighboring nodes so every node is expanded at most once per path.
