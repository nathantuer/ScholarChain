# Work order S8R: spark-engineer, SPARK.md fixes from review R-EMR

Budget: 15 minutes. Write `modules/spark/SPARK.md` only; no sbt (not relevant under §8.1), no AWS,
no Git writes. Source of truth: `docs/agent-runs/phase-06/emr-run-report-e301.md` and
`docs/agent-runs/phase-06/emr-run-e301/evidence-e301.txt`.

1. **Finding 2:** at about lines 1769-1770, the −26-byte Parquet delta is stated as caused by the
   writer string. Restore the hedge, as the report now words it: "cause not established, possibly a
   different Parquet writer string". Add one sentence: the comparison is row content (`toJSON`), so
   Parquet schemas and footers are not compared.
2. **Finding 3:** "driver and executor on different hosts" (line ~44 and §9a). Cite the evidence:
   `evidence-e301.txt` §5 shows the executor host differs from `spark.driver.host`.
3. **Finding 4:** §8l's opening (line ~1506) says nothing in it is verified against AWS. Reword it
   so that it does not contradict the new e301 bullet, for example "unless a bullet says it was
   observed in run e301".
4. **Finding 9:** lines ~97-98, "not observed on a cluster" for the core-site loading. Say that run
   e301 read its `s3a://` config and inputs successfully. This is indirect evidence that the
   configuration was in effect; keep it labeled as indirect.
5. **Finding 10:** wrap line ~90 (and any other line you touched that is over 100 characters).

Report with the `docs/agents.md` §7 contract.
