/** A failed API call: problem+json from the platform, or a network / timeout failure (status 0). */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    readonly fieldErrors: Record<string, string> = {},
    readonly retryAfterSeconds: number | null = null,
  ) {
    super(code);
    this.name = 'ApiError';
  }

  get isNetwork(): boolean {
    return this.status === 0;
  }
}

interface ProblemBody {
  code?: string;
  errors?: { field?: string; code?: string }[];
}

export async function toApiError(response: Response): Promise<ApiError> {
  let body: ProblemBody = {};
  try {
    body = (await response.json()) as ProblemBody;
  } catch {
    // Not JSON (proxy page, empty body): keep the status only.
  }
  const fields: Record<string, string> = {};
  for (const error of body.errors ?? []) {
    if (error.field && error.code && !fields[error.field]) fields[error.field] = error.code;
  }
  const header = response.headers.get('Retry-After');
  const retryAfter = header && /^\d+$/.test(header.trim()) ? Number(header.trim()) : null;
  return new ApiError(response.status, body.code ?? `HTTP_${response.status}`, fields, retryAfter);
}

export const networkError = () => new ApiError(0, 'NETWORK');
