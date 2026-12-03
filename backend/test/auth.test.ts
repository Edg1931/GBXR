import { createServer, type Server } from "node:http";
import type { AddressInfo } from "node:net";
import { calculateJwkThumbprint, exportJWK, generateKeyPair, SignJWT, type JWK } from "jose";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { createAuthenticator } from "../src/auth.js";
import { loadConfig } from "../src/config.js";
import { writePublicPlaceholder } from "../scripts/write-public-placeholder.mjs";
import { mkdtemp, readFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";

describe("JWT verification", () => {
  let server: Server;
  let jwksUrl = "";
  let token = "";
  let noSub = "";
  const secret = "test-secret-test-secret-test-secret";

  beforeAll(async () => {
    const { publicKey, privateKey } = await generateKeyPair("RS256", { extractable: true });
    const exported = await exportJWK(publicKey);
    const kid = await calculateJwkThumbprint(exported);
    const jwk: JWK = { ...exported, kid, alg: "RS256", use: "sig" };
    server = createServer((_req, res) => {
      res.writeHead(200, { "content-type": "application/json" });
      res.end(JSON.stringify({ keys: [jwk] }));
    });
    await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
    const { port } = server.address() as AddressInfo;
    jwksUrl = `http://127.0.0.1:${port}/auth/v1/.well-known/jwks.json`;
    const sign = (subject?: string) => {
      const jwt = new SignJWT({ role: "authenticated" }).setProtectedHeader({ alg: "RS256", kid }).setIssuedAt().setExpirationTime("5m");
      if (subject) jwt.setSubject(subject);
      return jwt.sign(privateKey);
    };
    token = await sign("user-123");
    noSub = await sign();
  });

  afterAll(async () => {
    await new Promise<void>((resolve, reject) => server.close((err) => (err ? reject(err) : resolve())));
  });

  it("accepts a Supabase-style JWT checked against SUPABASE_JWKS_URL", async () => {
    const auth = createAuthenticator({ supabaseJwksUrl: jwksUrl, devAuth: false });
    expect(await auth(`Bearer ${token}`)).toBe("user-123");
  });

  it("rejects a dev token, a bad signature, a missing subject, and a missing header when DEV_AUTH is off", async () => {
    const auth = createAuthenticator({ supabaseJwksUrl: jwksUrl, devAuth: false });
    await expect(auth("Bearer dev:edna")).rejects.toMatchObject({ status: 401 });
    await expect(auth(undefined)).rejects.toMatchObject({ status: 401 });
    await expect(auth("Basic abc")).rejects.toMatchObject({ status: 401 });
    await expect(auth(`Bearer ${noSub}`)).rejects.toMatchObject({ status: 401 });
    const [h, p, s] = token.split(".");
    const flipped = s!.slice(0, -2) + (s!.endsWith("a") ? "b" : "a");
    await expect(auth(`Bearer ${h}.${p}.${flipped}`)).rejects.toMatchObject({ status: 401 });
  });

  it("still accepts a dev token only when DEV_AUTH is on, and still checks real JWTs", async () => {
    const auth = createAuthenticator({ supabaseJwksUrl: jwksUrl, devAuth: true });
    expect(await auth("Bearer dev:edna")).toBe("edna");
    expect(await auth(`Bearer ${token}`)).toBe("user-123");
  });

  it("accepts a JWT signed with SUPABASE_JWT_SECRET", async () => {
    const hs = await new SignJWT({})
      .setProtectedHeader({ alg: "HS256" })
      .setSubject("secret-user")
      .setIssuedAt()
      .setExpirationTime("5m")
      .sign(new TextEncoder().encode(secret));
    const auth = createAuthenticator({ supabaseJwtSecret: secret, devAuth: false });
    expect(await auth(`Bearer ${hs}`)).toBe("secret-user");
  });
});

describe("DEV_AUTH stays off in production", () => {
  it("ignores DEV_AUTH when NODE_ENV is production or the process is on Vercel", () => {
    const notes: string[] = [];
    const orig = console.warn;
    console.warn = (...args: unknown[]) => {
      notes.push(args.map(String).join(" "));
    };
    try {
      expect(loadConfig({ DEV_AUTH: "1" }).devAuth).toBe(true);
      expect(loadConfig({ DEV_AUTH: "0" }).devAuth).toBe(false);
      expect(loadConfig({}).devAuth).toBe(false);
      expect(loadConfig({ DEV_AUTH: "1", NODE_ENV: "production" }).devAuth).toBe(false);
      expect(loadConfig({ DEV_AUTH: "1", VERCEL: "1" }).devAuth).toBe(false);
      expect(loadConfig({ DEV_AUTH: "1", VERCEL: "1", VERCEL_ENV: "preview" }).devAuth).toBe(false);
    } finally {
      console.warn = orig;
    }
    expect(notes.some((n) => n.includes("DEV_AUTH"))).toBe(true);
  });
});

describe("Vercel static output", () => {
  it("writes a non-empty public page", async () => {
    const dir = await mkdtemp(join(tmpdir(), "gbxr-public-"));
    const file = await writePublicPlaceholder(dir);
    const html = await readFile(file, "utf8");
    expect(html.length).toBeGreaterThan(20);
    expect(html).toContain("<title>GBXR</title>");
  });
});
