package scholarchain.core.ids

import scholarchain.core.model.SourceType

/**
 * The one normalized form of a source record ID per source (shared contract S4 amendment A2;
 * CONTRACTS.md section 2.1). Status: approved by the human 2026-11-07 (D1, CONTRACTS.md section 10
 * item 6).
 *
 * Every `Provenance.sourceRecordIds` entry, every `WorkRecord.sourceRecordId`, and every source
 * record ID that a stable-ID function hashes (am1, wf1, vnf1, inf1, tpf1) is in this form.
 *
 *   - ID functions **normalize first**: they reject surrounding whitespace, then map the raw value
 *     to its normal form (or reject it), and hash only the normal form. So
 *     `https://openalex.org/W1` and `W1`, or two cases of one DOI, give one ID.
 *   - Validation **rejects** a stored value that is not already in normal form; it never rewrites
 *     stored data.
 */
object SourceRecordIds {

  /**
   * Normalizes a raw source record ID of `source`, or explains why it has no normal form.
   *
   *   - DBLP: the record key as published (`ExternalIds.normalizeDblpKey`; URL forms are rejected).
   *   - OPENALEX: the bare ID (`W…`, `A…`, `I…`, `S…`, `T…`), `https://openalex.org/` stripped.
   *   - CROSSREF: the DOI under core's DOI rule (prefix stripped, lower case).
   *   - ORCID: the bare hyphenated iD with a valid check character, URL prefix stripped.
   *   - ARXIV: the arXiv ID under core's arXiv rule (version suffix dropped).
   *   - SCHOLARCHAIN: a ScholarChain stable ID that validates (no rewriting).
   *   - SEMANTIC_SCHOLAR, OPENCITATIONS: no normal form is defined yet (not selected in Phase 3);
   *     rejected until one is added.
   */
  def normalize(source: SourceType, raw: String): Either[String, String] = {
    val r: Either[String, String] = source match {
      case SourceType.Dblp => ExternalIds.normalizeDblpKey(raw)
      case SourceType.OpenAlex => ExternalIds.normalizeOpenAlex(raw)
      case SourceType.Crossref => ExternalIds.normalizeDoi(raw)
      case SourceType.Orcid => ExternalIds.normalizeOrcid(raw)
      case SourceType.Arxiv => ExternalIds.normalizeArxiv(raw)
      case SourceType.ScholarChain =>
        if (StableIds.kindOf(raw).isDefined) Right(raw)
        else Left(s"'$raw' is not a ScholarChain stable ID")
      case SourceType.SemanticScholar | SourceType.OpenCitations =>
        Left(
          s"no normalized source record ID form is defined for ${source.wire} yet " +
            "(CONTRACTS.md section 2.1)"
        )
    }
    r.left.map(m => s"${source.wire} source record ID: $m")
  }

  /**
   * Strict input rule of the ID functions: reject empty values and surrounding whitespace (never
   * trim), then normalize.
   */
  def normalizeInput(source: SourceType, raw: String): Either[String, String] =
    if (raw.isEmpty) Left("source record ID must not be empty")
    else if (raw != raw.strip())
      Left("source record ID must not have leading or trailing whitespace")
    else normalize(source, raw)

  /** Validation message for a stored value, or None when it is already in normal form. */
  def check(source: SourceType, stored: String): Option[String] =
    normalizeInput(source, stored) match {
      case Left(m) => Some(m)
      case Right(n) if n != stored =>
        Some(s"${source.wire} source record ID '$stored' is not in normalized form (expected '$n')")
      case Right(_) => None
    }
}
