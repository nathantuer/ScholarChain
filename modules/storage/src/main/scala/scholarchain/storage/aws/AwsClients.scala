package scholarchain.storage.aws

import java.time.Duration

import software.amazon.awssdk.auth.credentials.{
  AwsCredentialsProvider,
  ContainerCredentialsProvider,
  ProfileCredentialsProvider
}
import software.amazon.awssdk.awscore.retry.AwsRetryStrategy
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration
import software.amazon.awssdk.http.apache.ApacheHttpClient
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3vectors.S3VectorsClient
import software.amazon.awssdk.services.sqs.SqsClient
import scholarchain.storage.config.{CredentialMode, StorageSettings}

/**
 * Builders of the synchronous SDK clients (STORAGE.md sections 1, 1.1, 7). Every client has SDK
 * retries switched off (`AwsRetryStrategy.doNotRetry`; the one retry layer is
 * `scholarchain.storage.retry`), an explicit Region, the Apache HTTP client named explicitly (the
 * services assembly carries two `SdkHttpService` providers), and an explicit
 * `AwsCredentialsProvider` built from the configured [[CredentialMode]] by [[credentialsProvider]]:
 * the named profile (`profile`, every CLI and loader) or the ECS task role through
 * `ContainerCredentialsProvider` (`container`, the runtime services, decision H13-13). Never the
 * default credential chain. Building a client or a provider sends no request; tests never build a
 * client (they stub the client interface).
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

  /**
   * The credentials provider of a mode: `Profile` is `ProfileCredentialsProvider(profile)` (a blank
   * profile is refused with `IllegalArgumentException`, so settings from `loadRuntime` without a
   * profile cannot silently fall back); `Container` is `ContainerCredentialsProvider` (the ECS
   * container credential endpoint of the task role, resolved on first use, never at build time).
   */
  def credentialsProvider(mode: CredentialMode, profile: String): AwsCredentialsProvider =
    mode match {
      case CredentialMode.Profile =>
        require(!profile.isBlank, "credentials = profile needs scholarchain.store.profile")
        ProfileCredentialsProvider.builder().profileName(profile).build()
      case CredentialMode.Container => ContainerCredentialsProvider.builder().build()
    }

  /** The provider of the settings' mode and profile. */
  def credentialsProvider(s: StorageSettings): AwsCredentialsProvider =
    credentialsProvider(s.credentials, s.profile)

  def s3(
      s: StorageSettings,
      credentials: AwsCredentialsProvider,
      apiCallTimeout: Duration
  ): S3Client =
    S3Client
      .builder()
      .region(Region.of(s.region))
      .credentialsProvider(credentials)
      .httpClientBuilder(ApacheHttpClient.builder())
      .overrideConfiguration(overrideConfiguration(apiCallTimeout))
      .build()

  def s3(s: StorageSettings, apiCallTimeout: Duration = DefaultApiCallTimeout): S3Client =
    s3(s, credentialsProvider(s), apiCallTimeout)

  def dynamoDb(
      s: StorageSettings,
      credentials: AwsCredentialsProvider,
      apiCallTimeout: Duration
  ): DynamoDbClient =
    DynamoDbClient
      .builder()
      .region(Region.of(s.region))
      .credentialsProvider(credentials)
      .httpClientBuilder(ApacheHttpClient.builder())
      .overrideConfiguration(overrideConfiguration(apiCallTimeout))
      .build()

  def dynamoDb(
      s: StorageSettings,
      apiCallTimeout: Duration = DefaultApiCallTimeout
  ): DynamoDbClient =
    dynamoDb(s, credentialsProvider(s), apiCallTimeout)

  def s3Vectors(
      s: StorageSettings,
      credentials: AwsCredentialsProvider,
      apiCallTimeout: Duration
  ): S3VectorsClient =
    S3VectorsClient
      .builder()
      .region(Region.of(s.region))
      .credentialsProvider(credentials)
      .httpClientBuilder(ApacheHttpClient.builder())
      .overrideConfiguration(overrideConfiguration(apiCallTimeout))
      .build()

  def s3Vectors(
      s: StorageSettings,
      apiCallTimeout: Duration = DefaultApiCallTimeout
  ): S3VectorsClient =
    s3Vectors(s, credentialsProvider(s), apiCallTimeout)

  /**
   * The SQS client of the embedding work queue (section 16.4). The API call bound must exceed the
   * long-poll wait of `ReceiveMessage` (at most 20 s).
   */
  def sqs(
      s: StorageSettings,
      credentials: AwsCredentialsProvider,
      apiCallTimeout: Duration
  ): SqsClient =
    SqsClient
      .builder()
      .region(Region.of(s.region))
      .credentialsProvider(credentials)
      .httpClientBuilder(ApacheHttpClient.builder())
      .overrideConfiguration(overrideConfiguration(apiCallTimeout))
      .build()

  def sqs(s: StorageSettings, apiCallTimeout: Duration = DefaultApiCallTimeout): SqsClient =
    sqs(s, credentialsProvider(s), apiCallTimeout)
}
