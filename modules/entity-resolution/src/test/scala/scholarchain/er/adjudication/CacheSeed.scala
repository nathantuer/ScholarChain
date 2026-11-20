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
