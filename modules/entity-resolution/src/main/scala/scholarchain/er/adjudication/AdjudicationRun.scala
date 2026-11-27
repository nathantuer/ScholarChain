package scholarchain.er.adjudication

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, StandardCopyOption}
import java.security.MessageDigest

import scala.collection.mutable
import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}

import scholarchain.core.model.{MatchCandidate, MatchDecision, MatchOutcome}
import scholarchain.er.decision.DecisionContext

/** Typed failure of an [[Adjudicator]] call (ER.md section 14.6). */
enum AdjudicatorFailure {

  /** Replay mode: no stored valid response for the request. Never a call. */
  case CacheMiss

  /** Disabled mode: nothing is sent. */
  case Disabled

  /** A store or transport fault. The run fails closed (a Left). */
  case Fault(detail: String)
}

/**
 * What produced a response (R-ER-D2a MINOR-2, O17 Q1). Only `Live` responses are ever recorded in
 * or replayed from the cache; the label is stored in every cache entry as `adjudicatorKind`.
 */
enum AdjudicatorKind(val label: String) {
  case Live extends AdjudicatorKind("live")
  case Fake extends AdjudicatorKind("fake")
  case Replay extends AdjudicatorKind("replay")
  case Disabled extends AdjudicatorKind("disabled")
}

/**
 * One model adjudicator (ER.md section 14.6). It takes a built request and its rendered prompt and
 * returns the raw response text, or a typed failure. It never validates or maps: every response
 * goes through `AdjudicationResponse.validate` and `Adjudication.adjudicate` in
 * [[AdjudicationRunner]]. `billable` adjudicators spend the run budget; a later live implementation
 * is one more billable `Adjudicator` of kind `Live`. Only a `Live` adjudicator reads or writes the
 * cache (O17 Q1). The kind is the implementation's claim, not an authenticity guarantee.
 */
trait Adjudicator {
  def modelId: String
  def billable: Boolean
  def kind: AdjudicatorKind
  def call(request: AdjudicationRequest, prompt: String): Either[AdjudicatorFailure, String]
}

/**
 * Scripted responses, for `mode=fake` and tests. `script(request, attempt)` gives the raw answer of
 * the `attempt`-th call (0-based) for that request. Counts every call. Billable (it exercises the
 * budget), kind `Fake`: its answers are never recorded in the cache, so never replayable (O17 Q1).
 */
final class FakeAdjudicator(val modelId: String, script: (AdjudicationRequest, Int) => String)
    extends Adjudicator {
  private val attempts = mutable.HashMap.empty[String, Int]
  private var count = 0
  def calls: Int = count
  val billable: Boolean = true
  val kind: AdjudicatorKind = AdjudicatorKind.Fake
  def call(request: AdjudicationRequest, prompt: String): Either[AdjudicatorFailure, String] = {
    val n = attempts.getOrElse(request.sha256, 0)
    attempts(request.sha256) = n + 1
    count += 1
    Right(script(request, n))
  }
}

object FakeAdjudicator {

  /**
   * ER-G1 (PROPOSED): the deterministic script of settings `mode = fake`. Every answer is a valid
   * ABSTAIN (confidence 0, reason `EVIDENCE_TOO_WEAK`, citing the first request field name), so a
   * fake run never accepts or rejects a pair: the outcome stays UNRESOLVED.
   */
  val abstainScript: (AdjudicationRequest, Int) => String = (r, _) =>
    Adjudication.canonical(
      ujson.Obj(
        "candidateIds" -> ujson.Arr(r.candidateIds._1, r.candidateIds._2),
        "citedFields" -> ujson.Arr(r.fields.map(_._1).sorted.headOption.getOrElse("")),
        "confidence" -> 0,
        "decision" -> "ABSTAIN",
        "reasonCodes" -> ujson.Arr("EVIDENCE_TOO_WEAK")
      )
    )
}

/** Cache only: replays a stored validated response; a miss is `CacheMiss`, never a call. */
final class ReplayAdjudicator(val modelId: String, cache: AdjudicationCache) extends Adjudicator {
  val billable: Boolean = false
  val kind: AdjudicatorKind = AdjudicatorKind.Replay
  def call(request: AdjudicationRequest, prompt: String): Either[AdjudicatorFailure, String] =
    cache.lookupValid(request, modelId) match {
      case Left(e) => Left(AdjudicatorFailure.Fault(e))
      case Right(None) => Left(AdjudicatorFailure.CacheMiss)
      case Right(Some(raw)) => Right(raw)
    }
}

/** Sends nothing: every sendable pair stays UNRESOLVED with `LLM_DISABLED`. */
final class DisabledAdjudicator(val modelId: String) extends Adjudicator {
  val billable: Boolean = false
  val kind: AdjudicatorKind = AdjudicatorKind.Disabled
  def call(request: AdjudicationRequest, prompt: String): Either[AdjudicatorFailure, String] =
    Left(AdjudicatorFailure.Disabled)
}

/**
 * A deterministic, append-only file store: one sorted JSON Lines file named by the SHA-256 of its
 * bytes (`<name>-entries-<sha>.jsonl`, content-addressed) and a manifest `<name>-manifest.json`
 * that names it. Every line is the canonical JSON of one entry and carries `entrySha256`, the
 * SHA-256 of the canonical JSON of the entry without that key. Both files are written to a
 * temporary file in the same directory and moved atomically; the manifest is moved last, so a
 * reader sees either the old or the new state. Reading verifies the format, the file hash, every
 * entry hash, the key set, the sort order and the count; any mismatch is a Left (fail closed). The
 * hashes detect corruption and naive tampering; they are not an authenticity guarantee.
 */
private[adjudication] final class SealedJsonlStore(
    dir: Path,
    name: String,
    format: String,
    keys: Set[String]
) {
  private val EntryHash = "entrySha256"
  private val ManifestKeys = Set("entries", "entriesFile", "entriesSha256", "format")
  private val Sha256Hex = "[0-9a-f]{64}".r
  private def manifestPath: Path = dir.resolve(s"$name-manifest.json")

  /** The store's exclusive writer lock (MAJOR-1, O17): `<name>.lock` in the store directory. */
  def lockPath: Path = dir.resolve(s"$name.lock")
  private def entriesName(sha: String): String = s"$name-entries-$sha.jsonl"

  private def bytesSha(b: Array[Byte]): String =
    MessageDigest.getInstance("SHA-256").digest(b).map(x => f"${x & 0xff}%02x").mkString

  private def unsealed(o: ujson.Obj): ujson.Obj =
    ujson.Obj.from(o.value.toVector.filterNot(_._1 == EntryHash))

  /** The entry with its `entrySha256` (recomputed). */
  def seal(o: ujson.Obj): ujson.Obj = {
    val u = unsealed(o)
    ujson.Obj.from(
      u.value.toVector :+ (EntryHash -> ujson.Str(
        Adjudication.sha256Hex(Adjudication.canonical(u))
      ))
    )
  }

  def read(): Either[String, Vector[ujson.Obj]] =
    Try[Either[String, Vector[ujson.Obj]]] {
      if (!Files.exists(manifestPath)) {
        val stray = Files.isDirectory(dir) &&
          Using.resource(Files.list(dir))(
            _.iterator.asScala.exists(_.getFileName.toString.startsWith(s"$name-entries-"))
          )
        if (stray) Left(s"$name store: entries file without a manifest (fail closed)")
        else Right(Vector.empty)
      } else {
        // N2: the manifest's key set, canonical form and hash format are checked before the
        // entries file name is used in a path.
        val mText = Files.readString(manifestPath, StandardCharsets.UTF_8)
        val m = ujson.read(mText)
        val sha = m.obj.get("entriesSha256").collect { case ujson.Str(s) => s }.getOrElse("")
        if (m.obj.keySet.toSet != ManifestKeys)
          Left(s"$name store: manifest key set mismatch (fail closed)")
        else if (Adjudication.canonical(m) + "\n" != mText)
          Left(s"$name store: manifest not canonical (fail closed)")
        else if (!Sha256Hex.matches(sha))
          Left(s"$name store: manifest entriesSha256 is not 64 lowercase hex (fail closed)")
        else if (!m("entries").numOpt.exists(n => n >= 0 && n == n.floor))
          Left(s"$name store: manifest entry count is not a non-negative integer (fail closed)")
        else if (m("format").strOpt.forall(_ != format)) Left(s"$name store: format is not $format")
        else if (m("entriesFile").strOpt.forall(_ != entriesName(sha)))
          Left(s"$name store: manifest names a file that is not content-addressed")
        else {
          val bytes = Files.readAllBytes(dir.resolve(entriesName(sha)))
          if (bytesSha(bytes) != sha) Left(s"$name store: entries file hash mismatch (fail closed)")
          else {
            val text = new String(bytes, StandardCharsets.US_ASCII)
            val lines = if (text.isEmpty) Vector.empty else text.split("\n", -1).toVector.init
            val objs = lines.map(l => ujson.Obj.from(ujson.read(l).obj))
            val es = Vector.newBuilder[String]
            if (!text.isEmpty && !text.endsWith("\n")) es += "missing final newline"
            if (lines != lines.sorted || lines.distinct.size != lines.size) es += "not sorted"
            if (m("entries").num.toInt != lines.size) es += "entry count mismatch"
            lines.zip(objs).foreach { (l, o) =>
              if (o.value.keySet.toSet != keys + EntryHash) es += "entry key set mismatch"
              else if (Adjudication.canonical(o) != l) es += "entry not canonical"
              else if (o(EntryHash).str != seal(o)(EntryHash).str)
                es += "entry hash mismatch (fail closed)"
            }
            val all = es.result()
            if (all.nonEmpty) Left(s"$name store: ${all.distinct.mkString("; ")}")
            else Right(objs)
          }
        }
      }
    }.toEither.left.map(e => s"$name store unreadable (fail closed): $e").flatten

  private def atomicWrite(p: Path, s: String): Unit = {
    val tmp = Files.createTempFile(dir, s".$name-", ".tmp")
    try {
      Files.writeString(tmp, s, StandardCharsets.US_ASCII)
      Files.move(tmp, p, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally Files.deleteIfExists(tmp)
  }

  /**
   * Runs `body` while holding the exclusive lock file `<name>.lock` (MAJOR-1, O17). The lock is
   * created atomically (`CREATE_NEW`); an existing lock is never broken: the call fails closed with
   * a manual-recovery message and the store is not touched. The lock is released in `finally`,
   * after success and after failure. Single writer per store directory (ER.md section 14.6).
   */
  private def locked[A](body: => Either[String, A]): Either[String, A] = {
    // NIT-1 (R-ER-D2a-2): the lock holds a random token; release deletes it only while it still
    // holds this writer's token, so a writer never removes another writer's lock.
    val token = java.util.UUID.randomUUID().toString
    var created = false
    Try {
      Files.createDirectories(dir); Files.createFile(lockPath); created = true
      Files.writeString(lockPath, token, StandardCharsets.US_ASCII)
    }.toEither match {
      case Left(_: java.nio.file.FileAlreadyExistsException) =>
        Left(
          s"$name store: lock file $lockPath exists: another writer holds it, or a writer " +
            "crashed. It is never broken automatically (fail closed). Recovery (ER.md section " +
            "14.6): make sure no writer runs on this directory, check that the store reads, then " +
            "delete the lock file by hand."
        )
      case Left(e) =>
        // A lock this call created but could not write its token into is removed; a lock this
        // call did not create is never touched.
        if (created) Try(Files.deleteIfExists(lockPath))
        Left(s"$name store: cannot take the lock (fail closed): $e")
      case Right(_) =>
        var released: Try[Boolean] = scala.util.Failure(new IllegalStateException("not run"))
        val r =
          try Try(body).toEither.left.map(e => s"$name store write failed: $e").flatten
          finally
            released = Try {
              if (Files.readString(lockPath, StandardCharsets.US_ASCII) != token)
                throw new IllegalStateException("the lock no longer holds this writer's token")
              Files.delete(lockPath); true
            }
        if (released.isFailure)
          Left(
            s"$name store: lock release failed (${released.failed.get}); the lock is left in " +
              "place, check the store and remove it by hand"
          )
        else r
    }
  }

  /**
   * Writes exactly `entries` (sealed, sorted, identical lines once). Only [[update]] calls it,
   * under the lock; it keeps the store append-only.
   */
  private def write(entries: Vector[ujson.Obj]): Either[String, Unit] =
    Try {
      Files.createDirectories(dir)
      val lines = entries.map(e => Adjudication.canonical(seal(e))).distinct.sorted
      val text = lines.map(_ + "\n").mkString
      val sha = Adjudication.sha256Hex(text)
      val file = dir.resolve(entriesName(sha))
      if (!Files.exists(file)) atomicWrite(file, text)
      else if (bytesSha(Files.readAllBytes(file)) != sha)
        throw new IllegalStateException(s"existing ${file.getFileName} has other content")
      val manifest = Adjudication.canonical(
        ujson.Obj(
          "entries" -> lines.size,
          "entriesFile" -> entriesName(sha),
          "entriesSha256" -> sha,
          "format" -> format
        )
      ) + "\n"
      atomicWrite(manifestPath, manifest)
    }.toEither.left.map(e => s"$name store write failed: $e")

  /**
   * Under the lock: reads and verifies the store, asks `additions(old)` for the entries to add (a
   * Left aborts with no write), and writes old plus additions. No existing entry is removed or
   * changed. The whole read-modify-write holds the lock (MAJOR-1).
   */
  def update(
      additions: Vector[ujson.Obj] => Either[String, Vector[ujson.Obj]]
  ): Either[String, Unit] =
    locked(read().flatMap(old => additions(old).flatMap(add => write(old ++ add))))
}

/**
 * The adjudication cache `er-adjudication-cache-v2` (ER.md section 14.6). The key is
 * [[AdjudicationCache.key]]. Only a `Live` adjudicator's responses are recorded (O17 Q1), each with
 * its validation status and `adjudicatorKind`; only a `VALID` `live` entry is ever replayed, and it
 * is validated again against the request on replay. Every write holds the store lock.
 */
final class AdjudicationCache(dir: Path) {
  import AdjudicationCache.*
  private val store = SealedJsonlStore(dir, "cache", Format, EntryKeys)

  def entries: Either[String, Vector[ujson.Obj]] = store.read()

  /** The writer lock file of this cache directory (ER.md section 14.6). */
  def lockFile: Path = store.lockPath

  /**
   * Validates `raw` against the request, records it as VALID or INVALID; Right(valid). Any kind
   * other than `Live` is a Left and nothing is written (O17 Q1).
   */
  private[adjudication] def record(
      request: AdjudicationRequest,
      modelId: String,
      raw: String,
      kind: AdjudicatorKind
  ): Either[String, Boolean] = {
    val k = keyOf(request, modelId)
    val v = AdjudicationResponse.validate(raw, request)
    val rawSha = Adjudication.sha256Hex(raw)
    val e = ujson.Obj(
      "adjudicatorKind" -> kind.label,
      "cacheKey" -> k,
      "errors" -> ujson.Arr.from(v.left.getOrElse(Vector.empty).map(ujson.Str(_))),
      "modelId" -> modelId,
      "policyVersion" -> request.policyVersion,
      "promptVersion" -> request.promptVersion,
      "rawResponse" -> raw,
      "requestSha256" -> request.sha256,
      "responseSha256" -> rawSha,
      "status" -> (if (v.isRight) Valid else Invalid)
    )
    for {
      _ <- Either.cond(
        kind == AdjudicatorKind.Live,
        (),
        s"cache: only a live adjudicator's responses are recorded, not ${kind.label} (O17 Q1)"
      )
      _ <- store.update { old =>
        Either.cond(
          !(v.isRight && old.exists(o =>
            o("cacheKey").str == k && o("status").str == Valid && o("responseSha256").str != rawSha
          )),
          Vector(e),
          s"cache: a second, different VALID response for key $k (append-only, fail closed)"
        )
      }
    } yield v.isRight
  }

  /** The stored VALID raw response for the request, None on a miss, Left when inconsistent. */
  def lookupValid(request: AdjudicationRequest, modelId: String): Either[String, Option[String]] = {
    val k = keyOf(request, modelId)
    store.read().flatMap { es =>
      es.filter(o => o("cacheKey").str == k && o("status").str == Valid) match {
        case vs if vs.exists(_("adjudicatorKind").str != Live) =>
          Left(s"cache: a VALID entry for key $k is not live output, never replayed (fail closed)")
        case Vector() => Right(None)
        case Vector(h) =>
          val raw = h("rawResponse").str
          if (
            h("requestSha256").str != request.sha256 || h("modelId").str != modelId ||
            h("promptVersion").str != request.promptVersion ||
            h("policyVersion").str != request.policyVersion ||
            h("responseSha256").str != Adjudication.sha256Hex(raw)
          ) Left(s"cache: entry for key $k does not match the request (fail closed)")
          else if (AdjudicationResponse.validate(raw, request).isLeft)
            Left(s"cache: entry for key $k is marked VALID but fails validation (fail closed)")
          else Right(Some(raw))
        case _ => Left(s"cache: more than one VALID entry for key $k (fail closed)")
      }
    }
  }
}

object AdjudicationCache {
  val Format: String = "er-adjudication-cache-v2"
  val KeyEncoding: String = "er-adjudication-cache-key-v1"
  val Valid: String = "VALID"
  val Invalid: String = "INVALID"
  val Live: String = AdjudicatorKind.Live.label
  val EntryKeys: Set[String] = Set(
    "adjudicatorKind",
    "cacheKey",
    "errors",
    "modelId",
    "policyVersion",
    "promptVersion",
    "rawResponse",
    "requestSha256",
    "responseSha256",
    "status"
  )

  private def part(s: String): String = s"${s.getBytes(StandardCharsets.UTF_8).length}:$s\n"

  /**
   * SHA-256 (lowercase hex) of the UTF-8 bytes of: the line `er-adjudication-cache-key-v1`, then
   * for each of the canonical request JSON, the prompt version, the model ID and the policy
   * version, in that order, `<UTF-8 byte length>:<value>` and a line feed. The length prefix makes
   * the encoding unambiguous.
   */
  def key(
      canonicalRequest: String,
      promptVersion: String,
      modelId: String,
      policyVersion: String
  ): String =
    Adjudication.sha256Hex(
      KeyEncoding + "\n" + part(canonicalRequest) + part(promptVersion) + part(modelId) +
        part(policyVersion)
    )

  def keyOf(request: AdjudicationRequest, modelId: String): String =
    key(request.canonicalJson, request.promptVersion, modelId, request.policyVersion)
}

/**
 * Proof that a decision's provenance was persisted and verified (H16 Q3). Only
 * [[ProvenanceStore.persistAllThenVerify]] constructs one; the ResolveRun writer takes adjudicated
 * decisions only through permits (R-ER-D2b NIT-1).
 */
final class WritePermit private[adjudication] (
    val decision: MatchDecision,
    val provenanceEntrySha256: String
)

/**
 * The ER-owned provenance sidecar `er-adjudication-provenance-v3` (H16 Q3, O15 MINOR-5, O19 Q3;
 * ER.md section 14.6): one entry per `decisionId`, append-only, in a [[SealedJsonlStore]].
 */
final class ProvenanceStore(dir: Path) {
  import ProvenanceStore.*
  private val store = SealedJsonlStore(dir, "provenance", SchemaVersion, EntryKeys)

  def entries: Either[String, Vector[ujson.Obj]] = store.read()

  /** Appends the provenance of `a`; a second entry for the same `decisionId` fails (O15 P1). */
  def persist(a: AdjudicatedDecision): Either[String, Unit] = persistAll(Vector(a))

  /**
   * Appends the provenance of every decision in **one** locked `update` (R-ER-D2b MINOR-1): one
   * read, one new entries file. Strict (O19 Q2): a `decisionId` already stored, or repeated in
   * `as`, fails the whole batch and nothing is written (O15 P1). An empty batch writes nothing.
   */
  def persistAll(as: Vector[AdjudicatedDecision]): Either[String, Unit] = {
    val ids = as.map(_.decision.decisionId)
    if (as.isEmpty) Right(())
    else if (ids.distinct.size != ids.size)
      Left("provenance: a decisionId repeats in the batch (O15 P1)")
    else
      store.update { old =>
        val have = old.map(_("decisionId").str).toSet
        ids.find(have.contains) match {
          case Some(id) => Left(s"provenance: an entry for $id already exists (O15 P1)")
          case None => Right(as.map(a => toJson(a.decision.decisionId, a.provenance)))
        }
      }
  }

  /** The writer lock file of this sidecar directory (ER.md section 14.6). */
  def lockFile: Path = store.lockPath

  /**
   * Confirms that exactly one entry exists for the decision and equals `expected`, and that the
   * decision matches it: decision ID equal to the prior's, run ID, model version, policy version,
   * the LLM path rule, the current mapping, schema and limits versions, and the sha256 of the
   * template of the configured `promptVersion` (R-ER-D2b NIT-9). Returns the entry's `entrySha256`.
   */
  def verify(
      decision: MatchDecision,
      expected: AdjudicationProvenance,
      promptVersion: String = AdjudicationVersions.PromptVersion
  ): Either[String, String] =
    for {
      es <- store.read()
      t <- PromptTemplate.load(promptVersion)
      sha <- verifyIn(es, decision, expected, t)
    } yield sha

  private def verifyIn(
      es: Vector[ujson.Obj],
      decision: MatchDecision,
      expected: AdjudicationProvenance,
      t: PromptTemplate
  ): Either[String, String] = {
    def check(ok: Boolean, msg: String) = Either.cond(ok, (), s"provenance: $msg")
    for {
      e <- es.filter(_("decisionId").str == decision.decisionId) match {
        case Vector(h) => Right(h)
        case Vector() => Left(s"provenance: no entry for ${decision.decisionId}")
        case _ => Left(s"provenance: more than one entry for ${decision.decisionId}")
      }
      want = store.seal(toJson(decision.decisionId, expected))
      _ <- check(Adjudication.canonical(e) == Adjudication.canonical(want), "entry differs")
      _ <- check(expected.priorDecisionId == decision.decisionId, "decision ID is not the prior's")
      _ <- check(decision.modelVersion.contains(expected.modelVersion), "model version differs")
      _ <- check(
        expected.modelVersion.endsWith("@" + expected.promptVersion),
        "model version suffix is not @<promptVersion> (N5)"
      )
      _ <- check(reasonCodesFit(decision, expected), "reason codes are not the mapping's (N5)")
      _ <- check(decision.policyVersion == expected.priorPolicyVersion, "policy version differs")
      _ <- check(decision.rulesFired.contains(AdjudicationVersions.PathRule), "not an LLM decision")
      _ <- check(expected.mappingVersion == AdjudicationVersions.MappingVersion, "mapping version")
      _ <- check(
        expected.responseSchemaVersion == AdjudicationVersions.ResponseSchemaVersion &&
          expected.limitsVersion == AdjudicationLimits.Version,
        "schema or limits version"
      )
      _ <- check(responseFits(decision, expected), "decision does not fit the response (O18 P3)")
      _ <- check(expected.runId == decision.runId, "run ID is not the decision's (O19 Q3)")
      _ <- check(
        t.sha256 == expected.templateSha256 && t.version == expected.promptVersion,
        "template sha256 or prompt version is not the loaded template's"
      )
    } yield e("entrySha256").str
  }

  /**
   * O18 P3: the decision's outcome is the mapping of the response's decision and reason codes
   * (`AdjudicationVocabulary.mapping`; G11-2: a weak ACCEPT is UNRESOLVED), and its reason codes
   * hold every response reason code.
   */
  private def responseFits(d: MatchDecision, p: AdjudicationProvenance): Boolean = {
    val outcome =
      AdjudicationVocabulary.mapping(p.responseDecision, p.responseReasonCodes).map(_._1)
    outcome.contains(d.decision) && p.responseReasonCodes.nonEmpty &&
    p.responseReasonCodes.forall(d.reasonCodes.contains)
  }

  /**
   * N5: the decision's reason codes are exactly what `er-adjudication-map-v2` can write: the LLM
   * codes of the mapping of the response (`AdjudicationVocabulary.mapping`; G11-2 adds
   * `LLM_ACCEPT_WEAK_EVIDENCE` to a weak ACCEPT), every prior code except `LLM_ELIGIBLE`, and
   * otherwise only response vocabulary codes; never `LLM_ELIGIBLE`.
   */
  private def reasonCodesFit(d: MatchDecision, p: AdjudicationProvenance): Boolean = {
    import AdjudicationVocabulary.*
    val llm = mapping(p.responseDecision, p.responseReasonCodes)
      .map(_._2)
      .getOrElse(Vector(LlmAbstain))
    val kept = p.priorReasonCodes.filterNot(_ == "LLM_ELIGIBLE")
    // O18 P3: only the response's own codes (each in the vocabulary), not the whole vocabulary.
    val allowed = kept.toSet ++ p.responseReasonCodes.filter(ReasonCodes.contains) ++ llm
    llm.forall(d.reasonCodes.contains) && kept.forall(d.reasonCodes.contains) &&
    d.reasonCodes.forall(allowed.contains) && !d.reasonCodes.contains("LLM_ELIGIBLE")
  }

  /** Persist, then verify, then allow the write (H16 Q3). Any failure is a Left: no permit. */
  def persistThenVerify(
      a: AdjudicatedDecision,
      promptVersion: String = AdjudicationVersions.PromptVersion
  ): Either[String, WritePermit] =
    persistAllThenVerify(Vector(a), promptVersion).map(_.head)

  /**
   * The batch form (R-ER-D2b MINOR-1, O19): checks every kind (O18 P1: only a Live answer, or a
   * Replay of a VALID live cache entry), persists every entry in one locked `update`, reads the
   * store once, verifies every entry against its decision, and only then issues the permits, in the
   * order of `as`. All or nothing: any failure is a Left and no permit is issued (H16 Q3). A verify
   * failure after the persist leaves the persisted entries in the store (append-only); they carry
   * the run ID (ER.md section 14.7).
   */
  def persistAllThenVerify(
      as: Vector[AdjudicatedDecision],
      promptVersion: String = AdjudicationVersions.PromptVersion
  ): Either[String, Vector[WritePermit]] = persistAllThenVerify(as, promptVersion, false)

  /**
   * ER-G1 (PROPOSED): with `fakeRun` true, and only then, a `fake` answer also gets a permit. Only
   * `ResolveRun` in settings `mode = fake` passes true; that mode's model ID starts with `fake-`,
   * so every such decision names itself in `modelVersion`, and the run manifest records the mode.
   */
  private[er] def persistAllThenVerify(
      as: Vector[AdjudicatedDecision],
      promptVersion: String,
      fakeRun: Boolean
  ): Either[String, Vector[WritePermit]] = {
    val kinds =
      if (fakeRun) Set(AdjudicatorKind.Fake.label) else PermittedKinds
    as.find(a => !kinds.contains(a.provenance.adjudicatorKind)) match {
      case Some(a) =>
        Left(
          s"provenance: adjudicatorKind '${a.provenance.adjudicatorKind}' never gets a write " +
            "permit (O18 P1)"
        )
      case None if as.isEmpty => Right(Vector.empty)
      case None =>
        for {
          t <- PromptTemplate.load(promptVersion)
          _ <- persistAll(as)
          es <- store.read()
          shas <- as.foldLeft[Either[String, Vector[String]]](Right(Vector.empty)) { (acc, a) =>
            acc.flatMap(xs =>
              verifyIn(es, a.decision, a.provenance, t).left
                .map(e => s"${a.decision.decisionId}: $e")
                .map(xs :+ _)
            )
          }
        } yield as.zip(shas).map((a, sha) => new WritePermit(a.decision, sha))
    }
  }
}

object ProvenanceStore {

  /** v3 (R-ER-D2b MINOR-3, O19 Q3) adds `runId`; nothing was released. */
  val SchemaVersion: String = "er-adjudication-provenance-v3"

  /**
   * Kinds that may get a [[WritePermit]] (O18 P1): `live`, and `replay`, whose adjudicator serves
   * only VALID live cache entries (`AdjudicationCache.lookupValid`).
   */
  val PermittedKinds: Set[String] = Set(AdjudicatorKind.Live.label, AdjudicatorKind.Replay.label)

  val EntryKeys: Set[String] = Set(
    "adjudicatorKind",
    "decisionId",
    "limitsVersion",
    "mappingVersion",
    "modelVersion",
    "priorConfidence",
    "priorDecision",
    "priorDecisionId",
    "priorPolicyVersion",
    "priorReasonCodes",
    "priorRulesFired",
    "promptVersion",
    "requestSha256",
    "responseDecision",
    "responseReasonCodes",
    "responseSchemaVersion",
    "responseSha256",
    "runId",
    "schemaVersion",
    "templateSha256"
  )

  def toJson(decisionId: String, p: AdjudicationProvenance): ujson.Obj = ujson.Obj(
    "adjudicatorKind" -> p.adjudicatorKind,
    "decisionId" -> decisionId,
    "limitsVersion" -> p.limitsVersion,
    "mappingVersion" -> p.mappingVersion,
    "modelVersion" -> p.modelVersion,
    "priorConfidence" -> Adjudication.noNegativeZero(p.priorConfidence),
    "priorDecision" -> p.priorDecision.toString,
    "priorDecisionId" -> p.priorDecisionId,
    "priorPolicyVersion" -> p.priorPolicyVersion,
    "priorReasonCodes" -> ujson.Arr.from(p.priorReasonCodes.map(ujson.Str(_))),
    "priorRulesFired" -> ujson.Arr.from(p.priorRulesFired.map(ujson.Str(_))),
    "promptVersion" -> p.promptVersion,
    "requestSha256" -> p.requestSha256,
    "responseDecision" -> p.responseDecision,
    "responseReasonCodes" -> ujson.Arr.from(p.responseReasonCodes.map(ujson.Str(_))),
    "responseSchemaVersion" -> p.responseSchemaVersion,
    "responseSha256" -> p.responseSha256,
    "runId" -> p.runId,
    "schemaVersion" -> SchemaVersion,
    "templateSha256" -> p.templateSha256
  )
}

/**
 * Per-run limits (ER.md section 14.6). Every value must be non-negative; concurrency at least 1.
 */
final case class AdjudicationBudget(
    maxCalls: Int,
    maxInputTokens: Long,
    maxOutputTokens: Long,
    maxConcurrency: Int
) {
  def check: Either[String, AdjudicationBudget] =
    Either.cond(
      maxCalls >= 0 && maxInputTokens >= 0 && maxOutputTokens >= 0 && maxConcurrency >= 1,
      this,
      s"invalid adjudication budget $this"
    )
}

/**
 * Deterministic token estimate `er-token-estimate-v1` (no tokenizer is available): the UTF-8 byte
 * count divided by 4, rounded up.
 */
object TokenEstimate {
  val Version: String = "er-token-estimate-v1"
  def tokens(s: String): Long = (s.getBytes(StandardCharsets.UTF_8).length.toLong + 3) / 4

  /**
   * Output reserved per call: the worst case of a response at the length limit (3 bytes a unit).
   */
  val ReservedOutputPerCall: Long = (AdjudicationLimits.MaxResponseLength.toLong * 3 + 3) / 4
}

/**
 * Enforces an [[AdjudicationBudget]]. A call starts only when one more call, the prompt's input
 * estimate, the reserved output and one more in-flight call all fit; the actual output estimate is
 * charged when the call returns, capped at the reserved output (MINOR-5): an answer longer than the
 * response limit is invalid anyway, and is charged at most the reservation.
 *
 * Single-threaded (MINOR-5): not safe for concurrent use. The runner is sequential, so the
 * concurrency bound is checked but the peak is 1; a concurrent runner needs its own guard.
 */
final class BudgetGuard(val budget: AdjudicationBudget) {
  private var calls = 0
  private var in = 0L
  private var out = 0L
  private var inFlight = 0
  private var peak = 0
  def callsUsed: Int = calls
  def inputTokensUsed: Long = in
  def outputTokensUsed: Long = out
  def peakConcurrency: Int = peak

  def tryAcquire(prompt: String): Boolean = {
    val est = TokenEstimate.tokens(prompt)
    if (
      calls + 1 > budget.maxCalls || in + est > budget.maxInputTokens ||
      out + TokenEstimate.ReservedOutputPerCall > budget.maxOutputTokens ||
      inFlight + 1 > budget.maxConcurrency
    ) false
    else {
      calls += 1; in += est; inFlight += 1; peak = math.max(peak, inFlight); true
    }
  }

  def inFlightNow: Int = inFlight

  /** The call returned `raw`: frees the slot and charges its output, capped at the reservation. */
  def release(raw: String): Unit = {
    inFlight = math.max(0, inFlight - 1)
    out += math.min(TokenEstimate.tokens(raw), TokenEstimate.ReservedOutputPerCall)
  }

  /**
   * Nothing was sent (a CacheMiss or Disabled result, MINOR-5): frees the slot and refunds the call
   * and the input estimate of `prompt` taken by [[tryAcquire]], so nothing leaks.
   */
  def cancel(prompt: String): Unit = {
    inFlight = math.max(0, inFlight - 1)
    calls = math.max(0, calls - 1)
    in = math.max(0L, in - TokenEstimate.tokens(prompt))
  }
}

/** One pair offered to the runner, with the policy-permitted evidence of each side. */
final case class AdjudicationItem(
    candidate: MatchCandidate,
    prior: MatchDecision,
    left: SideEvidence,
    right: SideEvidence
)

/** The result of one item. */
enum ItemResult {
  case Adjudicated(value: AdjudicatedDecision)
  case KeptUnresolved(decision: MatchDecision, code: String)
  case NotSent(prior: MatchDecision, why: String)
}

/** Pure run-summary counters (ER.md section 14.6), for ER-D2b to write into the run manifest. */
final case class AdjudicationSummary(
    items: Int = 0,
    notSendable: Int = 0,
    sendable: Int = 0,
    cacheHits: Int = 0,
    replayed: Int = 0,
    calls: Int = 0,
    retries: Int = 0,
    invalidResponses: Int = 0,
    accepted: Int = 0,
    rejected: Int = 0,
    abstained: Int = 0,
    cacheMiss: Int = 0,
    disabled: Int = 0,
    budgetExhausted: Int = 0,
    invalidOutput: Int = 0,
    inputTokens: Long = 0,
    outputTokens: Long = 0,
    peakConcurrency: Int = 0
) {
  def toJson: ujson.Obj = ujson.Obj(
    "abstained" -> abstained,
    "accepted" -> accepted,
    "budgetExhausted" -> budgetExhausted,
    "cacheHits" -> cacheHits,
    "cacheMiss" -> cacheMiss,
    "calls" -> calls,
    "disabled" -> disabled,
    "inputTokens" -> inputTokens.toDouble,
    "invalidOutput" -> invalidOutput,
    "invalidResponses" -> invalidResponses,
    "items" -> items,
    "notSendable" -> notSendable,
    "outputTokens" -> outputTokens.toDouble,
    "peakConcurrency" -> peakConcurrency,
    "rejected" -> rejected,
    "replayed" -> replayed,
    "retries" -> retries,
    "sendable" -> sendable,
    "tokenEstimate" -> TokenEstimate.Version
  )

  /**
   * The summary invariant (MINOR-1; ER.md section 14.6), empty when it holds:
   *   - items = sendable + notSendable;
   *   - sendable = accepted + rejected + abstained + cacheMiss + disabled + budgetExhausted +
   *     invalidOutput (each sendable pair has exactly one outcome);
   *   - cacheHits + replayed + calls - invalidResponses = accepted + rejected + abstained (each
   *     adjudicated pair used exactly one valid answer, from the cache, a replay or a call);
   *   - retries <= invalidResponses and retries <= calls.
   */
  def invariantErrors: Vector[String] = Vector(
    Option.when(items != sendable + notSendable)("items != sendable + notSendable"),
    Option.when(
      sendable != accepted + rejected + abstained + cacheMiss + disabled + budgetExhausted +
        invalidOutput
    )("sendable != sum of outcomes"),
    Option.when(
      cacheHits + replayed + calls - invalidResponses != accepted + rejected + abstained
    )("valid answers (cacheHits + replayed + calls - invalidResponses) != adjudicated"),
    Option.when(retries > invalidResponses || retries > calls)("retries exceed invalid or calls")
  ).flatten
}

/**
 * Runs adjudication over items, in `decisionId` order, so budget exhaustion is reproducible (ER.md
 * section 14.6). Only sendable items (`Adjudication.ineligibility` is None) are adjudicated. Only a
 * `Live` adjudicator uses the optional cache (O17 Q1): it first consults it (a VALID hit costs no
 * budget, counted in `cacheHits`), then the budget; every live response is recorded in it. A
 * replayed answer is counted in `replayed` (MINOR-1). Budget exhaustion is sticky (O17 Q4): after
 * the first refusal every remaining sendable pair is `LLM_BUDGET_EXHAUSTED`. An invalid response
 * gets at most one retry, then `LLM_INVALID_OUTPUT`. Any fault, a duplicate `decisionId`, a request
 * that cannot be built, a mapping Left, or an invalid response from a non-billable (cache)
 * adjudicator is a Left for the whole run (fail closed).
 */
object AdjudicationRunner {

  def run(
      items: Vector[AdjudicationItem],
      adjudicator: Adjudicator,
      budget: AdjudicationBudget,
      cache: Option[AdjudicationCache],
      template: PromptTemplate,
      ctx: DecisionContext,
      journal: Option[AttemptJournal] = None
  ): Either[String, (Vector[ItemResult], AdjudicationSummary)] = {
    import AdjudicationVocabulary.*
    val sorted = items.sortBy(_.prior.decisionId)
    val dup = sorted.map(_.prior.decisionId).diff(sorted.map(_.prior.decisionId).distinct)
    if (dup.nonEmpty) return Left(s"duplicate decisionId ${dup.head} (O15 P1)")
    budget.check match {
      case Left(e) => return Left(e)
      case Right(_) => ()
    }
    // NIT-4 (R-ER-D2a-2): Live and Fake are billable, Replay and Disabled are not.
    val billableKinds = Set(AdjudicatorKind.Live, AdjudicatorKind.Fake)
    if (billableKinds.contains(adjudicator.kind) != adjudicator.billable)
      return Left(
        s"adjudicator kind ${adjudicator.kind.label} with billable=${adjudicator.billable} is " +
          "inconsistent (fail closed)"
      )
    // O17 Q1: only a live adjudicator reads or writes the cache.
    val liveCache = cache.filter(_ => adjudicator.kind == AdjudicatorKind.Live)
    // NIT-2 (R-ER-D2a-2): a held cache lock fails the run before the first billable call.
    liveCache.find(c => Files.exists(c.lockFile)) match {
      case Some(c) =>
        return Left(s"cache lock ${c.lockFile} exists: no call is made (fail closed, ER.md 14.6)")
      case None => ()
    }
    val guard = BudgetGuard(budget)
    var s = AdjudicationSummary(items = sorted.size)
    // O17 Q4: sticky exhaustion; after the first budget refusal every remaining pair is exhausted.
    var exhausted = false

    def keep(prior: MatchDecision, code: String): Either[String, ItemResult] = {
      s = code match {
        case LlmCacheMiss => s.copy(cacheMiss = s.cacheMiss + 1)
        case LlmDisabled => s.copy(disabled = s.disabled + 1)
        case LlmBudgetExhausted => s.copy(budgetExhausted = s.budgetExhausted + 1)
        case _ => s.copy(invalidOutput = s.invalidOutput + 1)
      }
      Adjudication.keepUnresolved(prior, code).map(ItemResult.KeptUnresolved(_, code))
    }

    def finish(it: AdjudicationItem, req: AdjudicationRequest, resp: AdjudicationResponse) =
      Adjudication
        .adjudicate(it.candidate, it.prior, req, resp, adjudicator.modelId, ctx)
        .map { a =>
          s = a.decision.decision match {
            case MatchOutcome.Accepted => s.copy(accepted = s.accepted + 1)
            case MatchOutcome.Rejected => s.copy(rejected = s.rejected + 1)
            case _ => s.copy(abstained = s.abstained + 1)
          }
          // O18 P1: the provenance records what produced the answer.
          ItemResult.Adjudicated(
            a.copy(provenance = a.provenance.copy(adjudicatorKind = adjudicator.kind.label))
          )
        }

    def attempt(
        it: AdjudicationItem,
        req: AdjudicationRequest,
        prompt: String,
        n: Int
    ): Either[String, ItemResult] = {
      val hit =
        if (adjudicator.billable && exhausted) Right(None)
        else if (n == 0)
          liveCache.map(_.lookupValid(req, adjudicator.modelId)).getOrElse(Right(None))
        else Right(None)
      hit match {
        case Left(e) => Left(e)
        case Right(Some(raw)) =>
          s = s.copy(cacheHits = s.cacheHits + 1)
          AdjudicationResponse.validate(raw, req) match {
            case Right(resp) => finish(it, req, resp)
            case Left(es) => Left(s"cache hit fails validation: ${es.mkString("; ")}")
          }
        case Right(None) =>
          if (adjudicator.billable && (exhausted || !guard.tryAcquire(prompt))) {
            exhausted = true
            keep(it.prior, LlmBudgetExhausted)
          } else
            // ER-G3 (MINOR-C, HQ-A): a live send is journaled and forced to disk before it leaves;
            // a journal failure sends nothing (the slot is refunded) and fails the run closed.
            journal
              .filter(_ => adjudicator.kind == AdjudicatorKind.Live)
              .map(_.append(it.prior.decisionId, n + 1))
              .getOrElse(Right(())) match {
              case Left(e) =>
                if (adjudicator.billable) guard.cancel(prompt)
                Left(s"$e; no request was sent")
              case Right(_) => send(it, req, prompt, n)
            }
      }
    }

    def send(
        it: AdjudicationItem,
        req: AdjudicationRequest,
        prompt: String,
        n: Int
    ): Either[String, ItemResult] =
      adjudicator.call(req, prompt) match {
        case Left(f @ (AdjudicatorFailure.CacheMiss | AdjudicatorFailure.Disabled)) =>
          // MINOR-5: nothing was sent, so a billable adjudicator's slot and call are refunded.
          if (adjudicator.billable) guard.cancel(prompt)
          keep(it.prior, if (f == AdjudicatorFailure.CacheMiss) LlmCacheMiss else LlmDisabled)
        case Left(AdjudicatorFailure.Fault(e)) =>
          if (adjudicator.billable) guard.release("")
          Left(e)
        case Right(raw) =>
          val recorded =
            if (adjudicator.billable) {
              guard.release(raw)
              s = s.copy(calls = s.calls + 1, retries = s.retries + (if (n > 0) 1 else 0))
              liveCache
                .map(_.record(req, adjudicator.modelId, raw, adjudicator.kind))
                .getOrElse(Right(true))
            } else {
              // MINOR-1: a stored answer served by a non-billable (replay) adjudicator.
              s = s.copy(replayed = s.replayed + 1)
              Right(true)
            }
          recorded.flatMap { _ =>
            // H28: the shared validator accepts the one exact ```json fence on the raw text.
            AdjudicationResponse.validate(raw, req) match {
              case Right(resp) => finish(it, req, resp)
              case Left(es) if !adjudicator.billable =>
                Left(s"stored response fails validation: ${es.mkString("; ")}")
              case Left(_) =>
                s = s.copy(invalidResponses = s.invalidResponses + 1)
                if (n == 0) attempt(it, req, prompt, 1)
                else keep(it.prior, LlmInvalidOutput)
            }
          }
      }

    val out = Vector.newBuilder[ItemResult]
    val it = sorted.iterator
    var err = Option.empty[String]
    while (err.isEmpty && it.hasNext) {
      val item = it.next()
      val r: Either[String, ItemResult] = Adjudication.ineligibility(item.prior) match {
        case Some(why) =>
          s = s.copy(notSendable = s.notSendable + 1)
          Right(ItemResult.NotSent(item.prior, why))
        case None =>
          s = s.copy(sendable = s.sendable + 1)
          Adjudication
            .buildRequest(item.candidate, item.prior, item.left, item.right, template)
            .flatMap(req => attempt(item, req, template.render(req), 0))
      }
      r match {
        case Left(e) => err = Some(e)
        case Right(x) => out += x
      }
    }
    err match {
      case Some(e) => Left(e)
      case None =>
        val fin = s.copy(
          inputTokens = guard.inputTokensUsed,
          outputTokens = guard.outputTokensUsed,
          peakConcurrency = guard.peakConcurrency
        )
        if (fin.invariantErrors.nonEmpty)
          Left(s"run summary invariant broken: ${fin.invariantErrors.mkString("; ")}")
        else if (guard.inFlightNow != 0) Left("budget guard: a slot was not released")
        else Right((out.result(), fin))
    }
  }
}
