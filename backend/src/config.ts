export interface Config {
  port: number;
  xaiApiKey: string;
  xaiBaseUrl: string;
  visionModel: string;
  taskModel: string;
  supabaseJwtSecret?: string;
  supabaseJwksUrl?: string;
  devAuth: boolean;
  instacartApiKey?: string;
  instacartBaseUrl: string;
  krogerClientId?: string;
  krogerClientSecret?: string;
  /** Postgres connection string (Supabase transaction pooler). Unset = in-memory store. */
  databaseUrl?: string;
  /** Shared secret the scheduler sends to /v1/jobs/* (Vercel sets CRON_SECRET for its crons). */
  cronSecret?: string;
  /** Read-only GitHub token for the office project board. Never logged, never sent to the app. */
  githubToken?: string;
}

/**
 * Local testing only. `DEV_AUTH=1` accepts `dev:<userId>` tokens.
 * Production (`NODE_ENV=production`) and any Vercel process (`VERCEL=1`, including preview) ignore it.
 */
export function devAuthFromEnv(env: NodeJS.ProcessEnv, warn: (message: string) => void = console.warn): boolean {
  if (env.DEV_AUTH !== "1") return false;
  if (env.NODE_ENV === "production" || env.VERCEL === "1") {
    warn("[gbxr] DEV_AUTH=1 is ignored on production and Vercel. Use Supabase JWTs (SUPABASE_JWKS_URL).");
    return false;
  }
  return true;
}

export function loadConfig(env: NodeJS.ProcessEnv = process.env): Config {
  const opt = (k: string) => (env[k] && env[k]!.trim() !== "" ? env[k]!.trim() : undefined);
  return {
    port: Number(env.PORT ?? 8787),
    xaiApiKey: opt("XAI_API_KEY") ?? "",
    xaiBaseUrl: opt("XAI_BASE_URL") ?? "https://api.x.ai/v1",
    visionModel: opt("XAI_VISION_MODEL") ?? "grok-4.20-0309-non-reasoning",
    taskModel: opt("XAI_TASK_MODEL") ?? "grok-4.20-reasoning",
    supabaseJwtSecret: opt("SUPABASE_JWT_SECRET"),
    supabaseJwksUrl: opt("SUPABASE_JWKS_URL"),
    devAuth: devAuthFromEnv(env),
    instacartApiKey: opt("INSTACART_API_KEY"),
    instacartBaseUrl: opt("INSTACART_BASE_URL") ?? "https://connect.dev.instacart.tools",
    krogerClientId: opt("KROGER_CLIENT_ID"),
    krogerClientSecret: opt("KROGER_CLIENT_SECRET"),
    databaseUrl: opt("DATABASE_URL"),
    cronSecret: opt("CRON_SECRET"),
    githubToken: opt("GBXR_GITHUB_TOKEN"),
  };
}
