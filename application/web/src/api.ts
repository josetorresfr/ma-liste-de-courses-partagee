/** Refusé par le serveur, avec son code. */
export class ApiError extends Error {
  constructor(readonly status: number, readonly code: string | null) { super(`${status} ${code}`); }
}
/** Le serveur ne répond pas. */
export class Offline extends Error {}
/** La session est terminée. */
export class SignedOut extends Error {}

export async function request(method: string, path: string, body?: unknown, headers: Record<string, string> = {}): Promise<Response> {
  let answer: Response;
  try {
    answer = await fetch(`/webapi/v1${path}`, {
      method, cache: "no-store", signal: AbortSignal.timeout(30_000), body: body === undefined ? null : JSON.stringify(body),
      // Le serveur corrige ainsi l'horloge de cet appareil
      headers: { "X-Client-Time": String(Date.now()), ...(body === undefined ? {} : { "Content-Type": "application/json" }), ...headers },
    });
  } catch {
    throw new Offline();
  }
  if (answer.status === 401) throw new SignedOut();
  // La façade répond, mais pas le service derrière elle
  if (answer.status >= 502) throw new Offline();
  if (answer.ok || answer.status === 304) return answer;
  const { code = null } = await answer.json().catch(() => ({}));
  throw new ApiError(answer.status, code);
}

export async function call<T>(method: string, path: string, body?: unknown): Promise<T> {
  const answer = await request(method, path, body);
  try {
    return (answer.status === 204 ? null : await answer.json()) as T;
  } catch {
    throw new Offline(); // Coupé en route
  }
}
