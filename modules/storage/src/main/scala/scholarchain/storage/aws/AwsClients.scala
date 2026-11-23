package scholarchain.storage.aws

import java.time.Duration

import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider
import software.amazon.awssdk.awscore.retry.AwsRetryStrategy
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration
import software.amazon.awssdk.http.apache.ApacheHttpClient
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3vectors.S3VectorsClient
import scholarchain.storage.config.StorageSettings

/**
 * Builders of the synchronous SDK clients (STORAGE.md sections 1, 7). Every client has SDK retries
 * switched off (`AwsRetryStrategy.doNotRetry`; the one retry layer is
 * `scholarchain.storage.retry`), an explicit Region and an explicit named profile from
 * [[StorageSettings]]: never the default credential chain. Building a client sends no request;
 * tests never build one (they stub the client interface).
 */
object AwsClients {

  /** Override configuration shared by every client: no SDK retries, bounded call time. */
  def overrideConfiguration(apiCallTimeout: Duration): ClientOverrideConfiguration =
    ClientOverrideConfiguration
      .builder()
      .retryStrategy(AwsRetryStrategy.doNotRetry())
      .apiCallTimeout(apiCallTimeout)
      .build()

  /** Default bound of one API call (not of the retried operation, which `RetryPolicy` bounds). */
  val DefaultApiCallTimeout: Duration = Duration.ofSeconds(60)

  private def credentials(s: StorageSettings): ProfileCredentialsProvider =
    ProfileCredentialsProvider.builder().profileName(s.profile).build()

  def s3(s: StorageSettings, apiCallTimeout: Duration = DefaultApiCallTimeout): S3Client =
    S3Client
      .builder()
      .region(Region.of(s.region))
      .credentialsProvider(credentials(s))
      .httpClientBuilder(ApacheHttpClient.builder())
      .overrideConfiguration(overrideConfiguration(apiCallTimeout))
      .build()

  def dynamoDb(
      s: StorageSettings,
      apiCallTimeout: Duration = DefaultApiCallTimeout
  ): DynamoDbClient =
    DynamoDbClient
      .builder()
      .region(Region.of(s.region))
      .credentialsProvider(credentials(s))
      .httpClientBuilder(ApacheHttpClient.builder())
      .overrideConfiguration(overrideConfiguration(apiCallTimeout))
      .build()

  def s3Vectors(
      s: StorageSettings,
      apiCallTimeout: Duration = DefaultApiCallTimeout
  ): S3VectorsClient =
    S3VectorsClient
      .builder()
      .region(Region.of(s.region))
      .credentialsProvider(credentials(s))
      .httpClientBuilder(ApacheHttpClient.builder())
      .overrideConfiguration(overrideConfiguration(apiCallTimeout))
      .build()
}
