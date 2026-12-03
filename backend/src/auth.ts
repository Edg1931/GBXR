import { createRemoteJWKSet, jwtVerify, type JWTPayload } from "jose";
import type { Config } from "./config.js";
import { HttpError } from "./context.js";

export type Authenticator = (authorization: string | undefined) => Promise<string>;

/**
 * Verifies the app's session JWT (Supabase Auth: email and password, or any
 * other provider configured in the project) and returns the user id (`sub`).
 * Set SUPABASE_JWKS_URL to the project's JWKS endpoint. SUPABASE_JWT_SECRET
 * is only a fallback for older shared-secret projects.
 * Every user brings their own account; all data is keyed by this id.
 *
 * `dev:<userId>` is accepted only when DEV_AUTH is on. That flag is forced
 * off when NODE_ENV=production or VERCEL=1.
 */
export function createAuthenticator(cfg: Pick<Config, "supabaseJwtSecret" | "supabaseJwksUrl" | "devAuth">): Authenticator {
  const jwks = cfg.supabaseJwksUrl ? createRemoteJWKSet(new URL(cfg.supabaseJwksUrl)) : undefined;
  const secret = cfg.supabaseJwtSecret ? new TextEncoder().encode(cfg.supabaseJwtSecret) : undefined;

  async function verify(token: string): Promise<JWTPayload> {
    if (jwks) return (await jwtVerify(token, jwks)).payload;
    if (secret) return (await jwtVerify(token, secret)).payload;
    throw new Error("no auth configured");
  }

  return async (authorization) => {
    const token = authorization?.match(/^Bearer (.+)$/)?.[1];
    if (!token) throw new HttpError(401, "missing bearer token");
    if (cfg.devAuth && token.startsWith("dev:")) return token.slice(4);
    let payload: JWTPayload;
    try {
      payload = await verify(token);
    } catch {
      throw new HttpError(401, "invalid token");
    }
    if (typeof payload.sub !== "string") throw new HttpError(401, "token has no subject");
    return payload.sub;
  };
}
