package scholarchain.rag.cli

import scala.collection.mutable
import scala.jdk.CollectionConverters.*

import software.amazon.awssdk.awscore.exception.AwsErrorDetails
import software.amazon.awssdk.services.sqs.SqsClient
import software.amazon.awssdk.services.sqs.model.*

/**
 * A test-only, in-memory model of the SQS calls of storage's `SqsWorkQueue` and `SqsBatchProducer`
 * behind the SDK `SqsClient` interface (no client built, no network, no credentials). Messages are
 * immediately visible; a receive hides a message for its visibility timeout on a logical clock that
 * never advances, increments its receive count and issues a new receipt handle (only the latest is
 * valid, as the service documents).
 */
final class StubSqsClient extends SqsClient {
  final class Msg(val id: String, val body: String) {
    var receives = 0
    var hidden = false
    var handle: Option[String] = None
  }
  val queue = mutable.ArrayBuffer.empty[Msg]
  val dlq = mutable.ArrayBuffer.empty[SendMessageRequest]
  val batchSends = mutable.ArrayBuffer.empty[SendMessageBatchRequest]
  val deletes = mutable.ArrayBuffer.empty[String]
  val queueUrls = mutable.ArrayBuffer.empty[String]
  private var nextId = 0

  def serviceName(): String = "sqs"
  def close(): Unit = ()

  private def invalid(): Nothing =
    throw ReceiptHandleIsInvalidException
      .builder()
      .statusCode(400)
      .awsErrorDetails(AwsErrorDetails.builder().errorCode("ReceiptHandleIsInvalid").build())
      .build()

  private def byHandle(h: String): Msg = queue.find(_.handle.contains(h)).getOrElse(invalid())

  override def receiveMessage(r: ReceiveMessageRequest): ReceiveMessageResponse = {
    queueUrls += r.queueUrl
    val got = queue.filterNot(_.hidden).take(r.maxNumberOfMessages)
    got.foreach { m =>
      m.receives += 1
      m.hidden = r.visibilityTimeout.intValue > 0
      m.handle = Some(s"${m.id}#${m.receives}")
    }
    ReceiveMessageResponse
      .builder()
      .messages(got.map { m =>
        Message
          .builder()
          .messageId(m.id)
          .body(m.body)
          .receiptHandle(m.handle.get)
          .attributes(
            Map(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT -> m.receives.toString).asJava
          )
          .build()
      }.asJava)
      .build()
  }

  override def deleteMessage(r: DeleteMessageRequest): DeleteMessageResponse = {
    queue -= byHandle(r.receiptHandle)
    deletes += r.receiptHandle
    DeleteMessageResponse.builder().build()
  }

  override def changeMessageVisibility(
      r: ChangeMessageVisibilityRequest
  ): ChangeMessageVisibilityResponse = {
    byHandle(r.receiptHandle).hidden = r.visibilityTimeout.intValue > 0
    ChangeMessageVisibilityResponse.builder().build()
  }

  override def sendMessage(r: SendMessageRequest): SendMessageResponse = {
    dlq += r
    SendMessageResponse.builder().messageId(s"d${dlq.size}").build()
  }

  override def sendMessageBatch(r: SendMessageBatchRequest): SendMessageBatchResponse = {
    batchSends += r
    queueUrls += r.queueUrl
    val ok = r.entries.asScala.toVector.map { e =>
      nextId += 1
      val m = new Msg(s"m$nextId", e.messageBody)
      queue += m
      SendMessageBatchResultEntry.builder().id(e.id).messageId(m.id).build()
    }
    SendMessageBatchResponse.builder().successful(ok.asJava).failed(Vector().asJava).build()
  }
}
