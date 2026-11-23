package scholarchain.storage.contract

import java.nio.charset.StandardCharsets

import munit.{FunSuite, Location, Tag, TestOptions}
import scholarchain.core.ids.IdEncoding

/**
 * Base of every port contract suite (STORAGE.md section 9, `PortContractSuite`). A contract suite
 * states the port behaviour the loaders rely on; the in-memory fake runs it now, and the AWS
 * adapter (S7-2 onward) runs the same suite with `contractTags = Set(Tag("RequiresAws"))`, which
 * `sbt check` excludes. Each test uses keys under `uniquePrefix` so a live run touches only its own
 * data.
 */
abstract class PortContractSuite extends FunSuite {

  /** Tags added to every contract test (the AWS subclasses add `RequiresAws`). */
  def contractTags: Set[Tag] = Set.empty

  /** A prefix unique to this suite run (the AWS subclasses use the test run ID). */
  def uniquePrefix: String = "contract-test"

  def contract(name: String)(body: => Any)(using Location): Unit =
    test(TestOptions(name).withTags(contractTags))(body)

  def utf8(s: String): Array[Byte] = s.getBytes(StandardCharsets.UTF_8)
  def sha(s: String): String = IdEncoding.sha256Hex(utf8(s))
}

object PortContractSuite {
  val RequiresAws: Tag = Tag("RequiresAws")
}
