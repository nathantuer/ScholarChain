package scholarchain.storage.parquet

import java.nio.file.{Files, Path}

import scala.jdk.CollectionConverters.*
import scala.util.Using
import scala.util.control.NonFatal

import org.apache.parquet.example.data.Group
import org.apache.parquet.example.data.simple.convert.GroupRecordConverter
import org.apache.parquet.hadoop.ParquetFileReader
import org.apache.parquet.io.{ColumnIOFactory, LocalInputFile}
import org.apache.parquet.schema.{GroupType, LogicalTypeAnnotation, PrimitiveType, Type}
import scholarchain.core.json.Json
import scholarchain.core.model.{
  GraphEdge,
  GraphNode,
  LoadFile,
  ResearcherMetricsV2,
  SemanticSummary
}
import scholarchain.storage.load.{LoadError, RecordSource, RowError}
import scholarchain.storage.ports.ObjectStore
import scholarchain.storage.retry.Retrier
import scholarchain.storage.uri.S3Uri
import upickle.default.ReadWriter

/**
 * The Parquet reader of the loader CLI (STORAGE.md section 8, ruling O9): parquet-mr's example
 * `Group` records read from a local file (`LocalInputFile`; S3 objects are downloaded to a local
 * temporary file first, so no `hadoop-aws`), each row turned into a JSON object by the Parquet
 * field names and decoded with the core codec. The only package that references parquet-mr or
 * Hadoop classes (page decompression goes through parquet-mr's Hadoop codec factory); referenced
 * only by `scholarchain.storage.cli`. Its libraries are `Optional` scope, so `rag` and `services`
 * never get them (`ParquetIsolationSuite`).
 *
 * Mapping (the shapes Spark writes): a primitive by its type (binary as UTF-8 string, int32 and
 * int64 and floating point as numbers, boolean); an absent optional value as `null`; a `LIST` group
 * (three-level `list`/`element`, or a two-level repeated field) as an array; a `MAP` group
 * (`key_value` with `key` and `value`) as an object; any other group as an object.
 */
object ParquetRows {

  /** Every row of the Parquet file at `path`, as JSON objects, in file order. */
  def readJson(path: Path): Either[String, Vector[ujson.Value]] =
    try
      Using.resource(ParquetFileReader.open(new LocalInputFile(path))) { reader =>
        val schema = reader.getFooter.getFileMetaData.getSchema
        val io = new ColumnIOFactory().getColumnIO(schema)
        val out = Vector.newBuilder[ujson.Value]
        var store = reader.readNextRowGroup()
        while (store != null) {
          val rr = io.getRecordReader(store, new GroupRecordConverter(schema))
          var i = 0L
          while (i < store.getRowCount) { out += obj(rr.read(), schema); i += 1 }
          store = reader.readNextRowGroup()
        }
        Right(out.result())
      }
    catch {
      case NonFatal(e) =>
        Left(s"cannot read Parquet file: ${e.getClass.getSimpleName}: ${e.getMessage}")
    }

  private def obj(g: Group, t: GroupType): ujson.Obj =
    ujson.Obj.from(t.getFields.asScala.toVector.zipWithIndex.map { (f, i) =>
      val n = g.getFieldRepetitionCount(i)
      val v =
        if (f.isRepetition(Type.Repetition.REPEATED))
          ujson.Arr.from((0 until n).map(j => value(g, i, j, f)))
        else if (n == 0) ujson.Null
        else value(g, i, 0, f)
      f.getName -> v
    })

  private def value(g: Group, i: Int, j: Int, f: Type): ujson.Value =
    if (f.isPrimitive)
      f.asPrimitiveType.getPrimitiveTypeName match {
        case PrimitiveType.PrimitiveTypeName.INT32 => ujson.Num(g.getInteger(i, j).toDouble)
        case PrimitiveType.PrimitiveTypeName.INT64 => ujson.Num(g.getLong(i, j).toDouble)
        case PrimitiveType.PrimitiveTypeName.DOUBLE => ujson.Num(g.getDouble(i, j))
        case PrimitiveType.PrimitiveTypeName.FLOAT => ujson.Num(g.getFloat(i, j).toDouble)
        case PrimitiveType.PrimitiveTypeName.BOOLEAN => ujson.Bool(g.getBoolean(i, j))
        case _ => ujson.Str(g.getString(i, j))
      }
    else {
      val sub = g.getGroup(i, j)
      val gt = f.asGroupType
      gt.getLogicalTypeAnnotation match {
        case _: LogicalTypeAnnotation.ListLogicalTypeAnnotation => list(sub, gt)
        case _: LogicalTypeAnnotation.MapLogicalTypeAnnotation => map(sub, gt)
        case _ => obj(sub, gt)
      }
    }

  private def list(g: Group, t: GroupType): ujson.Value = {
    val rep = t.getType(0)
    val n = g.getFieldRepetitionCount(0)
    ujson.Arr.from((0 until n).map { j =>
      if (rep.isPrimitive) value(g, 0, j, rep)
      else {
        val item = g.getGroup(0, j)
        val it = rep.asGroupType
        if (it.getFieldCount == 1)
          if (item.getFieldRepetitionCount(0) == 0) ujson.Null else value(item, 0, 0, it.getType(0))
        else obj(item, it)
      }
    })
  }

  private def map(g: Group, t: GroupType): ujson.Value = {
    val kv = t.getType(0).asGroupType
    val n = g.getFieldRepetitionCount(0)
    ujson.Obj.from((0 until n).map { j =>
      val e = g.getGroup(0, j)
      val k = e.getString(0, 0)
      val v = if (e.getFieldRepetitionCount(1) == 0) ujson.Null else value(e, 1, 0, kv.getType(1))
      k -> v
    })
  }

  /** Decodes one row with the core codec. */
  def decode[A: ReadWriter](row: ujson.Value): Either[String, A] =
    Json.parse[A](ujson.write(row))

  private def idOf(row: ujson.Value, field: String, fallback: String): String =
    row.objOpt.flatMap(_.get(field)).flatMap(_.strOpt).filter(_.nonEmpty).getOrElse(fallback)

  /**
   * A [[RecordSource]] over local copies of the manifest files: `fetch` gives the local path of a
   * file; each row is decoded into `A`, a row that does not decode is a `ROW_DECODE_FAILED`
   * [[RowError]] named by its `idField` (or `<path>#row<n>`).
   */
  def source[A: ReadWriter](
      fetch: LoadFile => Either[LoadError, Path],
      idField: String
  ): RecordSource[A] =
    (file: LoadFile) =>
      fetch(file).flatMap { p =>
        readJson(p).left.map(LoadError("PARQUET_UNREADABLE", _)).map { rows =>
          rows.zipWithIndex.map { (row, n) =>
            decode[A](row).left
              .map(e => RowError(idOf(row, idField, s"${file.path}#row$n"), "ROW_DECODE_FAILED", e))
          }
        }
      }

  def metrics(fetch: LoadFile => Either[LoadError, Path]): RecordSource[ResearcherMetricsV2] =
    source[ResearcherMetricsV2](fetch, "researcherId")

  def summaries(fetch: LoadFile => Either[LoadError, Path]): RecordSource[SemanticSummary] =
    source[SemanticSummary](fetch, "summaryId")

  /** Phase 6 `GraphNode` rows (researcher and author-mention nodes, `EntityLinkLoader`). */
  def graphNodes(fetch: LoadFile => Either[LoadError, Path]): RecordSource[GraphNode] =
    source[GraphNode](fetch, "nodeId")

  /** Phase 6 `GraphEdge` rows (`RESOLVES_TO` edges, `EntityLinkLoader`). */
  def graphEdges(fetch: LoadFile => Either[LoadError, Path]): RecordSource[GraphEdge] =
    source[GraphEdge](fetch, "edgeId")

  /**
   * Downloads a manifest file through the object store into `dir` (a fresh local file per call) and
   * checks its SHA-256 against the manifest (`HASH_MISMATCH`).
   */
  def downloader(
      objects: ObjectStore,
      retrier: Retrier,
      dir: Path
  ): LoadFile => Either[LoadError, Path] =
    (file: LoadFile) =>
      for {
        loc <- S3Uri.parse(file.path).left.map(e => LoadError("INVALID_URI", e.message))
        obj <- retrier(objects.get(loc)).left.map(LoadError.store)
        o <- obj.toRight(LoadError("FILE_MISSING", s"no object at ${S3Uri.render(loc)}"))
        _ <-
          if (scholarchain.core.ids.IdEncoding.sha256Hex(o.bytes) == file.sha256) Right(())
          else Left(LoadError("HASH_MISMATCH", s"${file.path} changed since verification"))
        p <-
          try {
            val f = Files.createTempFile(dir, "part-", ".parquet")
            Files.write(f, o.bytes)
            Right(f)
          } catch {
            case NonFatal(e) => Left(LoadError("LOCAL_WRITE_FAILED", e.getClass.getSimpleName))
          }
      } yield p
}
