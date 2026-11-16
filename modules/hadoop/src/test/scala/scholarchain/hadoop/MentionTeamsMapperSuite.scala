package scholarchain.hadoop

import java.nio.file.Path

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.io.{DataInputBuffer, LongWritable, NullWritable, Text}
import org.apache.hadoop.mapred.RawKeyValueIterator
import org.apache.hadoop.mapreduce.TaskAttemptID
import org.apache.hadoop.mapreduce.lib.input.FileSplit
import org.apache.hadoop.mapreduce.lib.map.WrappedMapper
import org.apache.hadoop.mapreduce.lib.reduce.WrappedReducer
import org.apache.hadoop.mapreduce.task.{MapContextImpl, ReduceContextImpl, TaskAttemptContextImpl}
import org.apache.hadoop.util.Progress
import scholarchain.hadoop.jobs.{
  BlockPolicy,
  BlockingJob,
  BlockingMapper,
  InputFile,
  JobKeys,
  JobSupport,
  MentionTeamsMapper,
  MentionTeamsReducer
}

/**
 * Review R3-MINOR-3: the mention-teams mapper fails fast on a split whose file the driver did not
 * list (as a works input or as an attributes input), and accepts the files it did list. The
 * mapper's `setup` runs against a real Hadoop map context (no job, no thread).
 */
class MentionTeamsMapperSuite extends munit.FunSuite {

  private def context(
      conf: Configuration,
      file: Path
  ): org.apache.hadoop.mapreduce.Mapper[LongWritable, Text, Text, Text]#Context = {
    val split =
      new FileSplit(new org.apache.hadoop.fs.Path(file.toUri), 0L, 10L, Array.empty[String])
    val mc = new MapContextImpl[LongWritable, Text, Text, Text](
      conf,
      new TaskAttemptID(),
      null,
      null,
      null,
      new TaskAttemptContextImpl.DummyReporter(),
      split
    )
    new WrappedMapper[LongWritable, Text, Text, Text]().getMapContext(mc)
  }

  test("R3-MINOR-3: a split of a file the driver did not list fails the mapper's setup") {
    val dir = TestSupport.tempDir("scholarchain-hadoop-r3m3")
    try {
      val conf = new Configuration()
      conf.set("fs.defaultFS", "file:///")
      def q(p: Path): String = JobSupport.qualified(new org.apache.hadoop.fs.Path(p.toUri), conf)
      val works = dir.resolve("works/part-r-00000.jsonl.gz")
      val attrs = dir.resolve("attrs/part-r-00000.jsonl.gz")
      val other = dir.resolve("other/part-r-00000.jsonl.gz")
      JobKeys.setInputs(conf, Vector(InputFile(q(works), ""), InputFile(q(attrs), "")))
      JobKeys.setAttributeInputs(conf, Vector(q(attrs)))
      // listed files: no failure
      new MentionTeamsMapper().setup(context(conf, works))
      new MentionTeamsMapper().setup(context(conf, attrs))
      // a file on neither list
      val e = intercept[IllegalStateException](new MentionTeamsMapper().setup(context(conf, other)))
      assert(e.getMessage.contains("was not listed by the driver"), e.getMessage)
      assert(e.getMessage.contains(q(other)), e.getMessage)
      // an attributes file that is listed only as an attribute input is still accepted
      val conf2 = new Configuration(conf)
      JobKeys.setInputs(conf2, Vector(InputFile(q(works), "")))
      new MentionTeamsMapper().setup(context(conf2, attrs))
      // a works file that the driver removed from its input list fails
      JobKeys.setInputs(conf2, Vector.empty)
      intercept[IllegalStateException](new MentionTeamsMapper().setup(context(conf2, works)))
    } finally TestSupport.deleteTree(dir)
  }

  /** A real Hadoop reduce context with no input (setup only; nothing is written). */
  private def reduceContext(
      conf: Configuration
  ): org.apache.hadoop.mapreduce.Reducer[Text, Text, NullWritable, Text]#Context = {
    val noInput = new RawKeyValueIterator {
      def getKey: DataInputBuffer = null
      def getValue: DataInputBuffer = null
      def next(): Boolean = false
      def close(): Unit = ()
      def getProgress: Progress = new Progress()
    }
    val rc = new ReduceContextImpl[Text, Text, NullWritable, Text](
      conf,
      new TaskAttemptID(),
      noInput,
      null,
      null,
      null,
      null,
      new TaskAttemptContextImpl.DummyReporter(),
      null,
      classOf[Text],
      classOf[Text]
    )
    new WrappedReducer[Text, Text, NullWritable, Text]().getReducerContext(rc)
  }

  test(
    "HX5 (R21 M1-NIT-3, M6-NIT-2): the mention-teams reducer and the job 4 mapper call the " +
      "threshold reader at setup; job 4 only under refine-then-chunk-v1; 2 is accepted"
  ) {
    val dir = TestSupport.tempDir("scholarchain-hadoop-hx5-threshold")
    try {
      val conf = new Configuration()
      conf.set("fs.defaultFS", "file:///")
      conf.set(JobKeys.RunId, TestSupport.runId(4502L))
      // mention-teams reducer: unset fails, 1 fails, 2 is accepted
      def teams(c: Configuration) = new MentionTeamsReducer().setup(reduceContext(c))
      val e = intercept[IllegalStateException](teams(conf))
      assert(e.getMessage.contains(JobKeys.OversizeTeamThreshold), e.getMessage)
      val c1 = new Configuration(conf)
      c1.setInt(JobKeys.OversizeTeamThreshold, 1)
      intercept[IllegalStateException](teams(c1))
      val c2 = new Configuration(conf)
      c2.setInt(JobKeys.OversizeTeamThreshold, 2)
      teams(c2)
      // job 4 mapper: a listed works file with the title settings set
      def q(p: Path): String = JobSupport.qualified(new org.apache.hadoop.fs.Path(p.toUri), conf)
      val works = dir.resolve("works/part-r-00000.jsonl.gz")
      val b = new Configuration(conf)
      BlockingJob.setRoles(b, Map(q(works) -> BlockingJob.WorksRole))
      b.setInt(BlockingJob.TitlePrefixWordsKey, 3)
      b.setInt(BlockingJob.TitleWordMinLengthKey, 4)
      def blocking(c: Configuration) = new BlockingMapper().setup(context(c, works))
      // another policy: the threshold is not read (unset is accepted)
      b.set(BlockingJob.PolicyKey, BlockPolicy.ChunkSorted.name)
      blocking(b)
      // refine-then-chunk-v1: unset fails, 2 is accepted
      b.set(BlockingJob.PolicyKey, BlockPolicy.RefineThenChunk.name)
      val e4 = intercept[IllegalStateException](blocking(b))
      assert(e4.getMessage.contains(JobKeys.OversizeTeamThreshold), e4.getMessage)
      // HX7 (R22 F2-NIT-3): 1 fails under refine-then-chunk-v1 too, and names the key
      b.setInt(JobKeys.OversizeTeamThreshold, 1)
      val e1 = intercept[IllegalStateException](blocking(b))
      assert(e1.getMessage.contains(JobKeys.OversizeTeamThreshold), e1.getMessage)
      b.setInt(JobKeys.OversizeTeamThreshold, 2)
      blocking(b)
    } finally TestSupport.deleteTree(dir)
  }
}
