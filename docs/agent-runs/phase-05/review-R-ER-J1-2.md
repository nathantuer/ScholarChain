# Re-review R-ER-J1-2 (code-reviewer, read-only), 2026-11-20

Archived by the orchestrator from the reviewer's hand-back. This is an AI verdict, not human acceptance.

**Verdict: APPROVE.** M1, M2, m1 and m2 from R-ER-J1 are closed, and the bearer-token handling meets ER-J2 item 3. One non-blocking MINOR remains.

The reviewer relied on the orchestrator's check: exit 0, ER 646, marker `e95fc156…c2d4`.

## Verified

- **M1: closed.**
  - No `System.err` or `println` remains in `BedrockAdjudicator.scala`.
  - Every Left names only an exception class or a fixed text: :56, :128, :132, :179-180, :212, :228.
- **M2: closed.**
  - The Scaladoc at :195-203 names `BedrockBackend` and has the H29 note; the duplicate block is gone.
  - ER.md §14.8 :2009-2014 is accurate.
  - The construction (:221-225) matches the reviewed version: an explicit `DefaultCredentialsProvider`, the settings region, and `maxRetries(0)` (:193).
- **Bearer token: passed.**
  - **Pure, value never shown:** `bearerTokenRefusal` (:176-182).
  - **Order:** `liveWith` (:208-217) checks the mode, then the token, then builds the client. The refusal comes before `adjudicateItems`, where the journal is written and calls are sent (`ResolveRun.scala:570-587`).
  - **One variable:** production reads only that variable (:205).
  - **Tests:** `AdjudicationWiringSuite.scala:1596-1639`.
  - **ER.md:** :2016-2026, the live command :2286-2288, checklist :2315-2316.
  - Nothing in the code contradicts the bytecode finding.
- **m1: closed.** The test is `AdjudicatorSuite.scala:487-515`. `seedStoreEntry` (`CacheSeed.scala:22-24`) writes only to a temporary directory, and the store is append-only.
- **m2: closed.** `AdjudicatorSuite.scala:479-483`.
- **No collateral changes found:**
  - the H28 grammar (`Adjudication.scala:266-304`);
  - the cache format and its entry keys;
  - `maxRetries(0)`;
  - the request parameters.

## Finding

**N1 (MINOR, non-blocking).** The test "ER-J2 M1: an SDK transport exception yields only its class, never its message" (`AdjudicationWiringSuite.scala:1574-1594`) does not pin which exception caused the Left.
- If the SDK skipped the stub's hooks, the test would pass on a loopback connection failure without testing anything.
- **Fix:** `assertEquals(r, Left("transport failure: java.lang.IllegalStateException"))`, or the class of the SDK's wrapper.

## Limitations

- Without git, the reviewer compared against R-ER-J1's description, not a byte diff.
- The cap, journal and fake-refusal code are in files outside the ER-J2 change list, and were last verified in R-ER-J1.

## Orchestrator disposition

ER-J1 and ER-J2 are accepted at the AI level. N1 is offered to the human as an optional one-line fix and is not dispatched (H29: keep changes limited). No further review loop.
