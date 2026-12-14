import type { FastifyError, FastifyReply, FastifyRequest } from "fastify";
import { ZodError } from "zod";

export type ErrorCode =
  | "unauthenticated"
  | "forbidden"
  | "not_found"
  | "validation_failed"
  | "conflict"
  | "rate_limited"
  | "payload_too_large"
  | "unsupported_media_type"
  | "unprocessable"
  | "ai_unavailable"
  | "service_unavailable"
  | "internal";

const STATUS: Record<ErrorCode, number> = {
  unauthenticated: 401,
  forbidden: 403,
  not_found: 404,
  validation_failed: 400,
  conflict: 409,
  rate_limited: 429,
  payload_too_large: 413,
  unsupported_media_type: 415,
  unprocessable: 422,
  ai_unavailable: 503,
  service_unavailable: 503,
  internal: 500,
};

export interface ErrorDetail {
  path?: string;
  message: string;
}

/** An error whose message is safe to show to the client. */
export class AppError extends Error {
  readonly status: number;
  readonly code: ErrorCode;
  readonly details: ErrorDetail[];
  constructor(code: ErrorCode, message: string, details: ErrorDetail[] = []) {
    super(message);
    this.code = code;
    this.details = details;
    this.status = STATUS[code];
  }
}

export const notFound = (what: string) => new AppError("not_found", `${what} was not found.`);
export const unauthenticated = (message = "Sign in to continue.") => new AppError("unauthenticated", message);

export function validationError(details: ErrorDetail[], message = "Some fields need attention.") {
  return new AppError("validation_failed", message, details);
}

export function fromZod(error: ZodError): AppError {
  return validationError(
    error.issues.map((issue) => ({ path: issue.path.map(String).join("."), message: issue.message })),
  );
}

export interface ErrorBody {
  error: { code: ErrorCode; message: string; details: ErrorDetail[]; requestId: string };
}

const PG_CLIENT_ERRORS: Record<string, () => AppError> = {
  "23505": () => new AppError("conflict", "That item already exists."),
  "23503": () => new AppError("validation_failed", "That refers to something that doesn't exist."),
  "22021": () => new AppError("validation_failed", "The request contains characters that can't be stored."),
  "22P05": () => new AppError("validation_failed", "The request contains characters that can't be stored."),
  "22003": () => new AppError("validation_failed", "A number in the request is out of range."),
  "22007": () => new AppError("validation_failed", "A date in the request isn't valid."),
  "22008": () => new AppError("validation_failed", "A date in the request is out of range."),
};

function isPgError(error: unknown): error is { code: string } {
  return typeof error === "object" && error !== null && typeof (error as { code?: unknown }).code === "string" && /^[0-9A-Z]{5}$/.test((error as { code: string }).code);
}

export function errorHandler(error: FastifyError | Error, request: FastifyRequest, reply: FastifyReply) {
  let appError: AppError;
  if (error instanceof AppError) {
    appError = error;
  } else if (error instanceof ZodError) {
    appError = fromZod(error);
  } else if (isPgError(error) && PG_CLIENT_ERRORS[error.code]) {
    // Database rejections caused by the request (a duplicate client id, a NUL byte,
    // a number out of range) are the client's mistake, not a server failure.
    appError = PG_CLIENT_ERRORS[error.code]!();
  } else if ("statusCode" in error && error.statusCode === 413) {
    appError = new AppError("payload_too_large", "That request is too large.");
  } else if ("statusCode" in error && error.statusCode === 415) {
    appError = new AppError("unsupported_media_type", "Send JSON with Content-Type: application/json.");
  } else if ("statusCode" in error && error.statusCode === 429) {
    appError = new AppError("rate_limited", "Too many requests. Try again shortly.");
  } else if ("validation" in error && error.validation) {
    appError = validationError([{ message: error.message }]);
  } else if ("statusCode" in error && typeof error.statusCode === "number" && error.statusCode < 500) {
    appError = new AppError("validation_failed", "The request could not be processed.");
  } else {
    // Never echo internal messages; they can contain SQL or user content.
    request.log.error({ err: { name: error.name, message: error.message, stack: error.stack } }, "unhandled error");
    appError = new AppError("internal", "Something went wrong on our side. Please try again.");
  }
  const body: ErrorBody = {
    error: { code: appError.code, message: appError.message, details: appError.details, requestId: request.id },
  };
  void reply.status(appError.status).send(body);
}
