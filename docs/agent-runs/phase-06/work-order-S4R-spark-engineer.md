# Work order S4R: spark-engineer, community method repair and R-S4 findings

**Authority:** G6-0 ("communities: documented label propagation"); orchestrator ruling O12 in `docs/agent-runs/phase-06/review-R-S4.md`. **Common rules:** `docs/agent-runs/phase-06/spark-common-rules.md` (binding). **Budget: 75 minutes, hard.**

## F1 (MAJOR): label propagation with a self-vote, and connected communities (ruling O12)

Change job 6's method to `lpa-weighted-sync-selfvote-v1`:

1. **Vote:** each vertex's vote counts its neighbours' labels, weighted by `jointPublicationCount`, **plus its own current label, weighted by the vertex's heaviest incident edge weight.** The label with the largest total wins; ties go to the smallest label. Do **not** add "prefer the current label" on ties.
2. Keep the synchronous update, the per-window `converged` and `iterations`, checkpointing, unpersisting, and the iteration cap (recorded, not a failure).
3. **Connected communities:** after propagation, split each final-label group into connected parts. Use only edges whose two ends share a final label, and reuse the component propagation from job 4. Each part is a community, named by its smallest member (byte-wise). No community can then be disconnected. Record per window how many label groups were split.
4. **Tests** (literal values):
   - K2 with weight 3: one community, converged in 1 iteration;
   - a star with 4 leaves: one community;
   - the 3-path: one community, converged;
   - K2,2: one community, converged in 2 iterations;
   - the two 4-cliques: still 2 communities and 1 cross-community edge;
   - a fixture whose label group would be disconnected without the split (for example by forcing the iteration cap to 1 on a graph that needs more), split into connected communities;
   - the end-to-end fixture (Bob, Cat and Ann): update the expectations, so that no community holds researchers who are not connected through it.
5. On the real data, report per window whether propagation converged, its iterations, the communities, the cross-community edges and the split groups.

## Other findings

- **F3:** tests that make `crossCommunityEdges.invalidRecords`, `kcore.invalidRecords` and the communities `OUTPUT_RECORD_INVALID` fire.
- **F4:** release the job 4, 6 and 8 adjacency lists and vertex frames after their outputs are written (or share one adjacency list), and document it.
- **F5:** correct SPARK.md (disconnected communities; the parity claims) for the new method, and document its limits: no general convergence proof, so `converged` is still recorded.
- **F6:** a GraphRun-level test that the k-core cap gives exit 1 with nothing published.
- **F7:** document that the final v2 row's provenance is job 3's, and that the IDs behind `componentId`, `communityId`, `coreness` and `bridgeScore` are in the membership, coreness and bridge records.
- **F8:** update the parity comments.
- **F2 (communityId wording)** is a core text change by domain-engineer, not you. Name communities by their smallest member, as item 3 says.

## Validation

As in the common rules. Real-data run into `<scratchpad>/s4r-graph` with graph run `run1:5a1e3c00-0000-4000-8000-0000000000f6`, the default master, and no square brackets in Bash text.
