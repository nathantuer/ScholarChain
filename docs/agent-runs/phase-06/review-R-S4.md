# Review R-S4 (code-reviewer, 2026-11-21): REQUEST-CHANGES (1 MAJOR, 4 MINOR, 3 NIT)

Summary by the orchestrator.

**Verified:**
- the R-S3 MAJOR cache leak is resolved (each hop materializes before releasing; `release()`; tested bound of 4);
- R-S3 F2 to F8 resolved; O10 implemented as ruled;
- job 6 follows the work order as written;
- job 7 equals §5.15 (0.375 checked by hand);
- job 8's h-index coreness is correct (fixtures checked by hand, plus the peeling oracle);
- the final v2 assembly is correct;
- driver audit PASS.

**Findings:**
1. **MAJOR:** in synchronous label propagation a vertex's own label never votes, so every bipartite piece (an isolated pair, a star, a path, K2,2) swaps labels forever.
   - On real data no window converges, so `converged` carries no information.
   - Communities can hold researchers who are not coauthors: the end-to-end test pins {Bob, Cat}, who share only Ann; the 3-path gives {n1, n3}.
   - Every isolated pair yields two singletons with a cross-edge between them.
   - The README gate item :1344 is met only formally, and :1303 ("appropriate method") is not met in substance.
   - **Recommended fix:** a self-vote weighted by the vertex's heaviest incident edge (smallest label on ties; not "prefer current"), plus splitting each label group into connected parts. The reviewer hand-checked: K2 converges in 1 iteration, K2,2 in 2, the 3-path in 3, and the two cliques still give 2 communities.
2. **MINOR:** `communityId` is implemented as the smallest member of the group; §5.15 says "the final label". Amend the text (domain-engineer).
3. **MINOR:** some counters never fire: cross-community-edge invalid records, k-core invalid records, communities `OUTPUT_RECORD_INVALID`.
4. **MINOR:** graph-sized frames from jobs 4, 6 and 8 stay cached until the session ends (no per-iteration growth).
5. **MINOR:** SPARK.md wrongly says disconnected communities were not observed, and its parity claims are untestable.
6. **NIT:** no GraphRun-level test of the k-core cap.
7. **NIT:** the provenance of the final v2 row is job 3's only.
8. **NIT:** the parity comments in the tests.

**Orchestrator rulings:**
- **O12:** adopt the reviewer's fix: method `lpa-weighted-sync-selfvote-v1` with connected splitting. It is still label propagation, the method G6-0 approved ("documented label propagation"), so no approved decision changes. **Reported to the human.**
  - A semi-synchronous colouring method (Cordasco and Gargano) has a convergence proof, but it costs about 29 times the shuffles. Not chosen.
- **O13:** F2 goes to a domain-engineer text order (C1C2R3), together with the deferred items: R-S1 F4 (Parquet nullability wording), R-S1 NIT 10 (`pe1:`/`ss1:` reviewed status) and the `validateRoot` observation from R-S1-2.
- **O14:** S4R must be reviewed APPROVE before S5, because job 9 and the summaries use the communities.
