# Phase 10 orchestrator `sbt -batch check` results (§8.2)

Raw logs are in the session scratchpad (not durable); the summary lines below are copied verbatim from
each log's `Passed: Total` and `markTestRun` lines.

| After | EXIT | Suites passed (ignored) | inputs-sha256 | Files |
|---|---|---|---|---|
| D10-1 | 0 | 598, 654, 257, 578 (4), 237 (3), 243, 147 (1) | 3116efcbd0185b21bca246c354baa7c3522d2d407e8cd05d35da237bf123eeb6 | 681 |
| S10-1 | 0 | 598, 654, 257, 623 (4), 237 (3), 243, 147 (1) | 27a9daf3cf03b9f70af488eb40a0530f4dc132b5d956bf7aa6749c5d61888294 | 692 |
| R10-1R / T10-1 | 0 | 598, 257, 654, 302 (3), 623 (4), 147 (1), 389 | b011467f63d642e5f363cb1828d34b01a67af050dfbb74fc6b5caa6ae84d31b3 | 699 |
| R10-2R..S10-1R | 0 | 598, 257, 654, 638 (4), 337 (3), 147 (1), 476 | 390c230035e84e189f79bf421e9c71de16cfe5454541df26234230806bf46b0f | 704 |
| R10-4R..R10-5R | 0 | 257, 598, 654, 638 (4), 372 (3), 147 (1), 972 | e1386c68e55eb6047684961dbf69e1e2fe9cb43b639080ea8edccb2df604425e | 707 |
| G10-1 (R10-6R, T10-3R) | 0 | 654, 598, 257, 638 (4), 380 (3), 147 (1), 1070 | 2e9bb9d009720483d0cdf9d4ebec7725535c915c5c5ed89103e539cbd7fb0279 | 709 |
| G10-2 (R10-7R, T10-4R) | 0 | 598, 654, 257, 638 (4), 394 (3), 147 (1), 1139 | b7442ca0eba44aece177909a1d7566d9165f69fd79476fd85f2b60a21c3fc505 | 711 |
| SV10-1 | 0 | 257, 654, 598, 638 (4), 394 (3), services 72, 147 (1), 1139 | 68cc727b34b60b4432d58e384276e8a426390ee469fdde7544e05f3e100bb404 | 737 |
| SV10-2 | 0 | 257, 654, 598, 638 (4), 394 (3), services 113, 147 (1), 1139 | 8bba08f8b3823b72b0250766fd51756a708b80e14877fce66c407e374bae24d1 | 748 |
| T10-2, SV10-2R, T10-2F | 0 | 654, 598, 257, 638 (4), 394 (3), 147 (1), services 119, 1214 | a30849bcb24727de1b56096d0fccabac73764005750bffd710fe8ae28a580944 | 757 |

Every run: 0 failed, 0 errors. Module mapping: core 598; storage 578 → 638; rag 237 → 394; tests 243 →
1139; the other three suites (654, 257, 147) are the unchanged batch modules.
