import type { BotProfile } from "./bots.js";
import type { Instacart } from "./integrations/instacart.js";
import type { PriceProvider } from "./integrations/kroger.js";
import type { CareScope, Store, UserProfile } from "./store.js";
import type { FetchLike, Xai } from "./xai.js";

export interface Deps {
  store: Store;
  xai: Xai;
  bots: Map<string, BotProfile>;
  instacart: Instacart;
  prices: PriceProvider;
  fetch: FetchLike;
  now: () => Date;
  newId: () => string;
  /** Server-side GitHub token for the project board (optional). */
  githubToken?: string;
  /** Runs delegated tasks in the background. Tests can await it. */
  background: (work: Promise<unknown>) => void;
}

/** A request on behalf of a signed-in user, talking to one of their bots. */
export interface Ctx extends Deps {
  userId: string;
  profile: UserProfile;
  bot: BotProfile;
}

export class HttpError extends Error {
  constructor(public status: number, message: string) {
    super(message);
  }
}

export function defaultProfile(userId: string): UserProfile {
  return { userId, displayName: "friend", timezone: "America/New_York" };
}

/**
 * The profile is only a name and a timezone. A bad database password must not
 * take down voice or typed chat; those still work with [defaultProfile].
 */
export async function profileFor(store: Store, userId: string): Promise<UserProfile> {
  try {
    return (await store.getProfile(userId)) ?? defaultProfile(userId);
  } catch (err) {
    if (!databaseLoginFailure(err)) throw err;
    console.error("[gbxr] database login failed (28P01). Check DATABASE_URL. Using a default profile. No connection string logged.");
    return defaultProfile(userId);
  }
}

/** Postgres 28P01. The message names the failure and never includes the URL. */
export function databaseLoginFailure(err: unknown): boolean {
  const e = err as { code?: string; message?: string };
  if (e?.code === "28P01") return true;
  return typeof e?.message === "string" && /password authentication failed/i.test(e.message);
}

/** Record an alert for the senior's caregivers (deduplicated by key). */
export async function raiseAlert(
  d: Pick<Deps, "store" | "now" | "newId">,
  seniorId: string,
  scope: CareScope,
  text: string,
  key: string,
  urgent = false,
): Promise<boolean> {
  return d.store.addAlert({ id: d.newId(), seniorId, scope, urgent, text, at: d.now().toISOString(), key });
}
