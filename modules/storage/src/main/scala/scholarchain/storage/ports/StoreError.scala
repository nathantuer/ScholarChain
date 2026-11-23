package scholarchain.storage.ports

import scholarchain.storage.retry.ErrorClass

/**
 * A store failure as every port reports it: no SDK type. `code` is the service error code or a
 * storage reason code (for example `ITEM_TOO_LARGE`, `INDEX_NOT_FOUND`); `httpStatus` is set when a
 * service returned one. Messages never contain secrets or record text.
 */
final case class StoreError(
    errorClass: ErrorClass,
    code: String,
    message: String,
    httpStatus: Option[Int] = None
)

object StoreError {
  def validation(code: String, message: String): StoreError =
    StoreError(ErrorClass.Validation, code, message, Some(400))

  def sizeLimit(code: String, message: String): StoreError =
    StoreError(ErrorClass.SizeLimit, code, message, Some(400))

  def missing(code: String, message: String): StoreError =
    StoreError(ErrorClass.MissingResource, code, message, Some(404))

  def throttled(message: String = "throttled"): StoreError =
    StoreError(ErrorClass.Throttling, "THROTTLED", message, Some(429))

  def serverError(message: String = "internal server error"): StoreError =
    StoreError(ErrorClass.ServerError, "INTERNAL_ERROR", message, Some(500))
}
