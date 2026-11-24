# Embedding-provider facts verified from public documentation (2026-11-23, ruling O5)

Read by two read-only web-fetch agents (no AWS or Voyage API call; no credentials). Quotes are the
agents' quotations of the pages. Reverify before any live use (H7-5). `[V]` verified on the page;
`[NF]` not found on the pages read.

## Amazon Titan Text Embeddings V2 (Amazon Bedrock)

Pages: `docs.aws.amazon.com/bedrock/latest/userguide/titan-embedding-models.html`,
`.../model-parameters-titan-embed-text.html`, `.../model-cards.html`,
`.../model-card-amazon-titan-text-embeddings-v2.md`, `docs.aws.amazon.com/general/latest/gr/bedrock.html`
(partially read), `aws.amazon.com/bedrock/pricing/` (partially read).

| Fact | Value | Status |
|---|---|---|
| Model ID | `amazon.titan-embed-text-v2:0` (bedrock-runtime) | [V] |
| us-east-2 (Ohio) | "In-Region" supported; Geo and Global not supported; Standard tier (pay per token) | [V] |
| Inference types | "On-Demand, Provisioned Throughput" | [V] |
| Output dimensions | "1,024 (default), 512, 256" | [V] |
| `normalize` | optional, "Defaults to true" | [V] |
| Request | `{"inputText": string, "dimensions": int, "normalize": boolean, "embeddingTypes": list}`; `inputText` required; `embeddingTypes` "float", "binary" or both, default float | [V] |
| Response | `{"embedding": [float], "inputTextTokenCount": int, "embeddingsByType": {...}}`; `embedding` absent if only binary is requested | [V] |
| Max input | 8,192 tokens or 50,000 characters; non-empty string | [V] |
| Texts per call | one `inputText` per `InvokeModel`; batch inference jobs are separate (minimum 100 records per job) | [V] |
| Quota | "On-demand model inference requests per minute for Amazon Titan Text Embeddings V2: 6,000" (each supported Region, not adjustable); throttled by RPM, not TPM | [V] |
| Price per 1,000 input tokens | not visible in the portion of the pricing page read | [NF] |
| Recommended similarity | none stated ("similarity computation ... performed by your vector database") | [NF] |

**Consequence for H8-2:** 1,024 dimensions is confirmed (the default). Descriptor:
`amazon.titan-embed-text-v2:0`, `dimensions=1024`, `normalize=true`, `embeddingTypes=["float"]`,
one text per call. Cosine distance is the project's design choice (with normalized vectors it ranks
like dot product); it is not an AWS recommendation. The price stays unverified: the cost estimate
uses a stated assumption until the human or a later read confirms it.

## Voyage AI `voyage-4-lite` (fallback, professor Q&A Q3)

Pages: `docs.voyageai.com/docs/embeddings`, `/reference/embeddings-api`, `/docs/pricing`,
`/docs/rate-limits`.

| Fact | Value | Status |
|---|---|---|
| Model string | `voyage-4-lite` ("Optimized for latency and cost"; 4-series embeddings mutually compatible) | [V] |
| Dimensions | 1024 (default), 256, 512, 2048 (`output_dimension`) | [V] |
| Context length | 32,000 tokens per input; `truncation` default true | [V] |
| Per request | at most 1,000 inputs; at most 1M total tokens | [V] |
| Endpoint and auth | `POST https://api.voyageai.com/v1/embeddings`, header `Authorization: Bearer <key>`, JSON | [V] |
| Request | `input`, `model`, `input_type` (null, "query", "document"), `truncation`, `output_dimension`, `output_dtype` ("float" default) | [V] |
| Response | `data[].embedding`, `data[].index`, `model`, `usage.total_tokens` | [V] |
| `input_type` | "query" and "document" prepend retrieval prompts; with and without are compatible | [V] |
| Normalization, recommended metric | not stated | [NF] |
| Price | $0.02 per million tokens; first 200 million tokens free per account; Batch API 33% discount (free tokens not applicable) | [V] |
| Basic tier limits | 16M TPM, 2,000 RPM | [V] |

**Consequence:** a Voyage descriptor would be `voyage-4-lite`, `output_dimension=1024`,
`output_dtype=float`, `input_type=document` for corpus units and `query` for queries. Because
normalization is not documented, the adapter L2-normalises client-side or the descriptor records
that it does not; storage's version string records the choice. Switching provider means new
indexes (or a fresh bucket), never mixing in one index.
