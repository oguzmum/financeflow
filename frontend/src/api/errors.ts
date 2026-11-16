import type { Problem } from "./types";

/**
 * A failed API call. `problem` is the server's Problem Details (German `detail`, stable `code`); it is absent when the
 * request never got an answer (offline, timeout), in which case retrying is safe for captures (same Idempotency-Key).
 */
export class ApiError extends Error {
  readonly problem?: Problem;

  constructor(problem?: Problem) {
    super(problem?.detail ?? problem?.title ?? "Keine Verbindung zum Server.");
    this.name = "ApiError";
    this.problem = problem;
  }

  get code(): string | undefined {
    return this.problem?.code;
  }

  /** Field errors of a 400 response, by JSON field name. */
  fieldErrors(): Record<string, string> {
    const result: Record<string, string> = {};
    for (const error of this.problem?.errors ?? []) result[error.field] = error.message;
    return result;
  }
}

function isProblem(value: unknown): value is Problem {
  return typeof value === "object" && value !== null && "status" in value && "code" in value;
}

/**
 * Unwraps an openapi-fetch result: returns `data` or throws an `ApiError`. A network failure (fetch rejects) is turned
 * into an `ApiError` without a problem.
 */
export async function call<T>(
  request: () => Promise<{ data?: T; error?: unknown; response: Response }>,
): Promise<T> {
  let result: Awaited<ReturnType<typeof request>>;
  try {
    result = await request();
  } catch {
    throw new ApiError();
  }
  if (!result.response.ok) {
    throw new ApiError(
      isProblem(result.error)
        ? result.error
        : {
            type: "about:blank",
            title: "Serverfehler",
            status: result.response.status,
            code: "INTERNAL",
            detail: `Der Server hat mit ${result.response.status} geantwortet.`,
          },
    );
  }
  return result.data as T;
}

/** German message for any error thrown by a query or mutation. */
export function errorMessage(error: unknown): string {
  if (error instanceof ApiError) return error.message;
  return "Unerwarteter Fehler.";
}
