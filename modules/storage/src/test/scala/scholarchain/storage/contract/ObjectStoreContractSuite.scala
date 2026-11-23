package scholarchain.storage.contract

import scholarchain.storage.ports.*
import scholarchain.storage.retry.ErrorClass
import scholarchain.storage.uri.S3Location

/** Contract of [[ObjectStore]] (STORAGE.md sections 2.3, 2.4, 3.1). */
abstract class ObjectStoreContractSuite extends PortContractSuite {

  def newStore(): ObjectStore
  def bucket: String

  private val runA = "run1:00000000-0000-4000-8000-00000000000a"
  private val runB = "run1:00000000-0000-4000-8000-00000000000b"

  private def loc(name: String) = S3Location(bucket, s"$uniquePrefix/objects/$name")

  contract("putIfAbsent creates an absent object and stores sha256 and run ID metadata") {
    val s = newStore()
    assertEquals(
      s.putIfAbsent(loc("a.json"), utf8("{}\n"), sha("{}\n"), runA),
      Right(PutOutcome.Created)
    )
    val head = s.head(loc("a.json")).toOption.flatten.get
    assertEquals(head.sizeBytes, 3L)
    assertEquals(
      head.sha256,
      Some("ca3d163bab055381827226140568f3bef7eaac187cebd76878e0b63e9e442356")
    )
    assertEquals(head.runId, Some(runA))
    assertEquals(
      s.get(loc("a.json")).toOption.flatten.map(o => new String(o.bytes, "UTF-8")),
      Some("{}\n")
    )
  }

  contract("putIfAbsent with the same content is AlreadyPresentSameContent, from any run") {
    val s = newStore()
    s.putIfAbsent(loc("b.json"), utf8("x"), sha("x"), runA)
    assertEquals(
      s.putIfAbsent(loc("b.json"), utf8("x"), sha("x"), runB),
      Right(PutOutcome.AlreadyPresentSameContent)
    )
    assertEquals(s.head(loc("b.json")).toOption.flatten.flatMap(_.runId), Some(runA))
  }

  contract(
    "putIfAbsent with different content is Conflict with the stored hash; never overwritten"
  ) {
    val s = newStore()
    s.putIfAbsent(loc("c.json"), utf8("x"), sha("x"), runA)
    assertEquals(
      s.putIfAbsent(loc("c.json"), utf8("y"), sha("y"), runA),
      Right(PutOutcome.Conflict(Some(sha("x"))))
    )
    assertEquals(
      s.get(loc("c.json")).toOption.flatten.map(o => new String(o.bytes, "UTF-8")),
      Some("x")
    )
  }

  contract("putIfAbsent with a sha256 that does not match the bytes is SHA256_MISMATCH") {
    val s = newStore()
    val r = s.putIfAbsent(loc("d.json"), utf8("x"), sha("y"), runA)
    assertEquals(
      r.left.map(e => (e.errorClass, e.code)),
      Left((ErrorClass.Validation, "SHA256_MISMATCH"))
    )
    assertEquals(s.head(loc("d.json")), Right(None))
  }

  contract("head, get and digest of an absent object are None") {
    val s = newStore()
    assertEquals(s.head(loc("absent")), Right(None))
    assertEquals(s.get(loc("absent")).map(_.isDefined), Right(false))
    assertEquals(s.digest(loc("absent")), Right(None))
  }

  contract("digest returns the byte count and the SHA-256 of the stored bytes") {
    val s = newStore()
    s.putIfAbsent(loc("e.json"), utf8("{}\n"), sha("{}\n"), runA)
    assertEquals(
      s.digest(loc("e.json")),
      Right(
        Some(
          ObjectDigest(3L, "ca3d163bab055381827226140568f3bef7eaac187cebd76878e0b63e9e442356")
        )
      )
    )
  }

  contract("listKeys returns every key with the prefix, byte-wise sorted, bounded by maxKeys") {
    val s = newStore()
    Vector("p/a", "p/ab", "p/a/c", "q/a").foreach(k => s.putIfAbsent(loc(k), utf8(k), sha(k), runA))
    val base = s"$uniquePrefix/objects/p/a"
    assertEquals(
      s.listKeys(bucket, base, 10),
      Right(KeyListing(Vector(s"$base", s"$base/c", s"${base}b"), truncated = false))
    )
    assertEquals(s.listKeys(bucket, base, 2).map(_.truncated), Right(true))
    assertEquals(s.listKeys(bucket, base, 2).map(_.keys.size), Right(2))
  }
}
