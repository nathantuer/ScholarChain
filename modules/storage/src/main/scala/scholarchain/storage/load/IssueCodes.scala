package scholarchain.storage.load

import scholarchain.storage.ports.StoreError

/**
 * Stable report codes for store and service errors (STORAGE.md section 7.1, work order repair-03).
 *
 * Report issue codes and rejected-record reasons must be upper snake (`Codes.isCode`), but an AWS
 * adapter copies the service's own error code into [[StoreError.code]] (for example
 * `AccessDeniedException`, `NoSuchBucket`, from `AwsErrors.fromThrowable`). Such a code is mapped
 * to `STORE_` plus the wire name of its error class (`STORE_AUTHORIZATION`, `STORE_THROTTLING`,
 * `STORE_MISSING_RESOURCE`, ...), and the original code is kept in the detail as
 * `serviceCode=<code>`. A code that is already upper snake (a storage reason code such as
 * `INDEX_NOT_FOUND`, `RETRIES_EXHAUSTED`, or a fake's code) is kept unchanged.
 *
 * The safety net ([[issue]], [[reason]]) maps any remaining non-code to [[Unmapped]], keeping the
 * original as `originalCode=<code>`, so a report is never rejected for its codes. Kept codes are
 * reduced to `[A-Za-z0-9._:-]` and at most [[MaxKeptCode]] characters; service codes carry no
 * credentials or record text.
 */
private[storage] object IssueCodes {

  val Prefix: String = "STORE_"

  /** The safety-net code for a non-code that did not come through a [[StoreError]]. */
  val Unmapped: String = "STORE_UNMAPPED_CODE"

  val MaxKeptCode: Int = 128

  /** The service code reduced to safe characters and bounded in length. */
  def clean(code: String): String = {
    val kept = code.filter(c =>
      (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') ||
        c == '.' || c == '_' || c == ':' || c == '-'
    )
    val bounded = kept.take(MaxKeptCode)
    if (bounded.isEmpty) "(empty)" else bounded
  }

  /** True when `e.code` is not an upper snake code and is therefore mapped. */
  def mapped(e: StoreError): Boolean = !Codes.isCode(e.code)

  /** The report code of a store error. */
  def code(e: StoreError): String =
    if (mapped(e)) Prefix + e.errorClass.wire else e.code

  /** `<context><CLASS>: <message>`, plus `; serviceCode=<code>` when the code was mapped. */
  def detail(e: StoreError, context: String = ""): String = {
    val base = s"$context${e.errorClass.wire}: ${e.message}"
    if (mapped(e)) s"$base; serviceCode=${clean(e.code)}" else base
  }

  /** `<context><message>`, plus `; serviceCode=<code>` when the code was mapped. */
  def message(e: StoreError, context: String = ""): String =
    if (mapped(e)) s"$context${e.message}; serviceCode=${clean(e.code)}"
    else s"$context${e.message}"

  /** A short `<code>: <message>` cause that keeps the original code (details only). */
  def cause(e: StoreError): String =
    if (mapped(e)) s"${code(e)}: ${e.message}; serviceCode=${clean(e.code)}"
    else s"${e.code}: ${e.message}"

  /** Safety net: a valid `(code, detail)` for any code. */
  def safe(code: String, detail: String): (String, String) =
    if (Codes.isCode(code)) (code, detail)
    else (Unmapped, s"$detail; originalCode=${clean(code)}")

  /** A report issue whose code is always valid. */
  def issue(severity: IssueSeverity, code: String, detail: String): ReportIssue = {
    val (c, d) = safe(code, detail)
    ReportIssue(severity, c, d)
  }

  /** A rejected record whose reason is always valid. */
  def reason(r: RejectedRecord): RejectedRecord =
    if (Codes.isCode(r.reason)) r
    else {
      val (c, d) = safe(r.reason, r.detail)
      r.copy(reason = c, detail = d)
    }
}
