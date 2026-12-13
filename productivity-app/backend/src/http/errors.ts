import type { FastifyError, FastifyReply, FastifyRequest } from "fastify";
import { ZodError } from "zod";

export type ErrorCode =
  | "unauthenticated"
  | "forbidden"
  | "not_found"
  | "validation_failed"
  | "conflict"
  | "rate_limited"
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

export function errorHandler(error: FastifyError | Error, request: FastifyRequest, reply: FastifyReply) {
  let appError: AppError;
  if (error instanceof AppError) {
    appError = error;
  } else if (error instanceof ZodError) {
    appError = fromZod(error);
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
