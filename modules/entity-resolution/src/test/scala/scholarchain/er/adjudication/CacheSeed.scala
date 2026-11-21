package scholarchain.er.adjudication

/**
 * Package-private test path (ER-D2b item 5, NIT-3): `AdjudicationCache.record` is
 * `private[adjudication]`, so tests outside the package record through this helper. Test sources
 * only; nothing in main can reach it.
 */
object CacheSeed {
  def record(
      cache: AdjudicationCache,
      request: AdjudicationRequest,
      modelId: String,
      raw: String,
      kind: AdjudicatorKind
  ): Either[String, Boolean] = cache.record(request, modelId, raw, kind)

  /**
   * ER-J2 m1: appends `entry` to the cache store in `dir` at store level, without the validator, to
   * simulate an entry recorded under an older rule (for example a pre-H28 INVALID record of fenced
   * text). Test use only, temp directories only.
   */
  def seedStoreEntry(dir: java.nio.file.Path, entry: ujson.Obj): Either[String, Unit] =
    SealedJsonlStore(dir, "cache", AdjudicationCache.Format, AdjudicationCache.EntryKeys)
      .update(_ => Right(Vector(entry)))

  /**
   * R-ER-D2b NIT-8: a store update during which another writer's token replaces this writer's lock
   * token. Returns the update result and the lock path.
   */
  def updateWithForeignToken(
      dir: java.nio.file.Path,
      foreign: String
  ): (Either[String, Unit], java.nio.file.Path) = {
    val st = SealedJsonlStore(dir, "nit8", "nit8-v1", Set("a"))
    val r = st.update { _ =>
      java.nio.file.Files.writeString(st.lockPath, foreign)
      Right(Vector(ujson.Obj("a" -> "1")))
    }
    (r, st.lockPath)
  }
}
