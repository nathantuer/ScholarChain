package scholarchain.storage.testkit

import java.nio.charset.StandardCharsets

import munit.FunSuite
import scholarchain.core.ids.IdEncoding
import scholarchain.storage.contract.ObjectStoreContractSuite
import scholarchain.storage.ports.*
import scholarchain.storage.retry.ErrorClass
import scholarchain.storage.uri.S3Location

/** The [[ObjectStore]] contract on the fake. */
class FakeObjectStoreContractSuite extends ObjectStoreContractSuite {
  def newStore(): ObjectStore = new FakeObjectStore
  def bucket: String = "example-store-bucket"
}

/** Fake-only behaviour: injected 409, throttling, ambiguous outcomes, seeded foreign objects. */
class FakeObjectStoreSuite extends FunSuite {

  private val run = "run1:00000000-0000-4000-8000-00000000000a"
  private val loc = S3Location("example-store-bucket", "scholarchain/reports/x.json")
  private def bytes(s: String) = s.getBytes(StandardCharsets.UTF_8)
  private def sha(s: String) = IdEncoding.sha256Hex(bytes(s))
  private val raced = StoreError(ErrorClass.ConditionalWriteRaced, "Conflict", "409", Some(409))

  test("an injected 409 is returned as ConditionalWriteRaced and writes nothing") {
    val s = new FakeObjectStore
    s.injector.inject(FakeObjectStore.Ops.Put, InjectedFailure(raced))
    assertEquals(s.putIfAbsent(loc, bytes("x"), sha("x"), run), Left(raced))
    assertEquals(s.head(loc), Right(None))
    assertEquals(s.putIfAbsent(loc, bytes("x"), sha("x"), run), Right(PutOutcome.Created))
  }

  test("an applied failure writes the object; the retry sees AlreadyPresentSameContent") {
    val s = new FakeObjectStore
    s.injector.inject(
      FakeObjectStore.Ops.Put,
      InjectedFailure(StoreError.serverError(), applied = true)
    )
    assertEquals(
      s.putIfAbsent(loc, bytes("x"), sha("x"), run).left.map(_.code),
      Left("INTERNAL_ERROR")
    )
    assertEquals(
      s.putIfAbsent(loc, bytes("x"), sha("x"), run),
      Right(PutOutcome.AlreadyPresentSameContent)
    )
  }

  test("an object without scholarchain-sha256 is Conflict(None)") {
    val s = new FakeObjectStore
    s.seed(loc, bytes("x"), Map.empty)
    assertEquals(s.putIfAbsent(loc, bytes("x"), sha("x"), run), Right(PutOutcome.Conflict(None)))
  }

  test("throttling on head, get and listKeys is returned unchanged") {
    val s = new FakeObjectStore
    val t = StoreError.throttled()
    s.injector.inject(FakeObjectStore.Ops.Head, InjectedFailure(t))
    s.injector.inject(FakeObjectStore.Ops.Get, InjectedFailure(t))
    s.injector.inject(FakeObjectStore.Ops.List, InjectedFailure(t))
    assertEquals(s.head(loc), Left(t))
    assertEquals(s.get(loc), Left(t))
    assertEquals(s.listKeys(loc.bucket, "", 10), Left(t))
    assertEquals(s.injector.calls(FakeObjectStore.Ops.Head), 1)
  }

  test("an invalid key is INVALID_OBJECT_KEY and nothing is recorded as sent") {
    val s = new FakeObjectStore
    val bad = S3Location("example-store-bucket", "a/../b")
    assertEquals(
      s.putIfAbsent(bad, bytes("x"), sha("x"), run).left.map(_.code),
      Left("INVALID_OBJECT_KEY")
    )
    assertEquals(
      s.head(S3Location("example-store-bucket", "k" * 1025)).left.map(_.code),
      Left("INVALID_OBJECT_KEY")
    )
    assertEquals(s.get(S3Location("Bad_Bucket", "k")).left.map(_.code), Left("INVALID_OBJECT_KEY"))
    assertEquals(s.injector.calls(FakeObjectStore.Ops.Put), 0)
  }

  test("listKeys refuses maxKeys outside 1..1000") {
    val s = new FakeObjectStore
    assertEquals(
      s.listKeys("example-store-bucket", "", 0).left.map(_.code),
      Left("INVALID_MAX_KEYS")
    )
    assertEquals(
      s.listKeys("example-store-bucket", "", 1001).left.map(_.code),
      Left("INVALID_MAX_KEYS")
    )
  }

  test("locations lists stored objects byte-wise") {
    val s = new FakeObjectStore
    s.putIfAbsent(loc.copy(key = "b"), bytes("1"), sha("1"), run)
    s.putIfAbsent(loc.copy(key = "a"), bytes("1"), sha("1"), run)
    assertEquals(s.locations.map(_.key), Vector("a", "b"))
  }
}
