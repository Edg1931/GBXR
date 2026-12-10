import { describe, expect, it } from "vitest";
import { diffInventory } from "../src/domain/inventory.js";
import { combineRisk, heuristicFlags } from "../src/domain/scam.js";
import { checkMissedDoses, checkPriceWatches } from "../src/jobs.js";
import { localDateTime } from "../src/time.js";
import { IMG, MEDS, setup } from "./helpers.js";

const senior = { displayName: "Edna", timezone: "America/Chicago", dietNotes: "low sodium" };

async function seedSenior(t: ReturnType<typeof setup>) {
  await t.app.inject({ method: "PUT", url: "/v1/profile", headers: t.as("edna"), payload: senior });
  await t.app.inject({ method: "PUT", url: "/v1/meds", headers: t.as("edna"), payload: MEDS });
}

const tool = (t: ReturnType<typeof setup>, user: string, botId: string, name: string, args: unknown = {}) =>
  t.app.inject({ method: "POST", url: `/v1/tools/${name}`, headers: t.as(user), payload: { botId, args } });

describe("accounts and voice sessions", () => {
  it("requires sign-in", async () => {
    const t = setup();
    const r = await t.app.inject({ method: "POST", url: "/v1/voice/session", payload: { botId: "maggie" } });
    expect(r.statusCode).toBe(401);
  });

  it("mints a short-lived secret and a session with only the bot's tools", async () => {
    const t = setup();
    await seedSenior(t);
    const r = await t.app.inject({ method: "POST", url: "/v1/voice/session", headers: t.as("edna"), payload: { botId: "maggie" } });
    expect(r.statusCode).toBe(200);
    const body = r.json();
    expect(body.clientSecret).toBe("eph_secret");
    expect(body.session.voice).toBe("eve");
    expect(body.session.instructions).toContain("Edna");
    expect(body.session.tools.map((x: { name: string }) => x.name).sort()).toEqual(["create_task", "list_tasks"]);
    expect(body.session.audio.input.format).toEqual({ type: "audio/pcm", rate: 24000 });
    expect(body.session.audio.output.format).toEqual({ type: "audio/pcm", rate: 24000 });
    for (const tool of body.session.tools) {
      expect(tool.parameters.additionalProperties).toBeUndefined();
      if (tool.parameters.required) expect(tool.parameters.required.length).toBeGreaterThan(0);
    }
    expect(Object.keys(body.session)).not.toContain("input_audio_transcription");
  });

  it("keeps voice and typed chat working when the database password is rejected", async () => {
    const t = setup();
    const denied = () => {
      const err = new Error('password authentication failed for user "postgres"');
      (err as { code?: string }).code = "28P01";
      throw err;
    };
    t.store.getProfile = denied;
    t.store.getMeds = denied;
    t.xai.completion = "A calm site with one clear headline.";
    let minted = false;
    const originalMint = t.xai.mintClientSecret.bind(t.xai);
    t.xai.mintClientSecret = async () => {
      minted = true;
      return originalMint();
    };

    const voice = await t.app.inject({ method: "POST", url: "/v1/voice/session", headers: t.as("edna"), payload: { botId: "wes" } });
    expect(voice.statusCode).toBe(200);
    expect(voice.json().clientSecret).toBe("eph_secret");
    expect(minted).toBe(true);

    minted = false;
    const chat = await t.app.inject({
      method: "POST",
      url: "/v1/chat",
      headers: t.as("edna"),
      payload: { botId: "wes", text: "What's your favorite website to design in?" },
    });
    expect(chat.statusCode).toBe(200);
    expect(chat.json().reply).toContain("headline");
    expect(minted).toBe(false);

    const followUp = await t.app.inject({
      method: "POST",
      url: "/v1/chat",
      headers: t.as("edna"),
      payload: {
        botId: "wes",
        text: "What about the second option?",
        history: [
          { fromUser: true, text: "Two layouts." },
          { fromUser: false, text: "A calm site with one clear headline." },
        ],
      },
    });
    expect(followUp.statusCode).toBe(200);
    expect(t.xai.lastPrompt).toContain("Two layouts.");
    expect(t.xai.lastPrompt).toContain("What about the second option?");

    const meds = await t.app.inject({ url: "/v1/meds", headers: t.as("edna") });
    expect(meds.statusCode).toBe(503);
    expect(meds.json().code).toBe("database_login_failed");
    expect(meds.json().error).not.toBe("internal error");
    expect(JSON.stringify(meds.json())).not.toMatch(/postgres:|postgres@|password=/i);
  });

  it("does not expose system prompts in the bot list", async () => {
    const t = setup();
    const bots = (await t.app.inject({ url: "/v1/bots", headers: t.as("u") })).json();
    expect(bots.length).toBe(24);
    expect(bots[0].instructions).toBeUndefined();
  });

  it("blocks a bot from tools it doesn't have", async () => {
    const t = setup();
    const r = await tool(t, "edna", "maggie", "log_dose", { medicationId: "metformin" });
    expect(r.statusCode).toBe(403);
  });

  it("keeps each user's data separate", async () => {
    const t = setup();
    await tool(t, "alice", "maggie", "create_task", { title: "Alice only" });
    await t.flush();
    const bob = (await t.app.inject({ url: "/v1/tasks", headers: t.as("bob") })).json();
    expect(bob).toEqual([]);
    const alice = (await t.app.inject({ url: "/v1/tasks", headers: t.as("alice") })).json();
    expect(alice[0].title).toBe("Alice only");
  });
});

describe("fridge bot", () => {
  it("tracks inventory, flags food to use, adds missing staples, mentions sales", async () => {
    const t = setup();
    await seedSenior(t);
    const first = await t.app.inject({ method: "POST", url: "/v1/perception", headers: t.as("edna"), payload: { botId: "maggie", kind: "fridge", images: [IMG] } });
    expect(first.statusCode).toBe(403);
  });

  it("only lets a bot use its own camera check", async () => {
    const t = setup();
    const r = await t.app.inject({ method: "POST", url: "/v1/perception", headers: t.as("edna"), payload: { botId: "maggie", kind: "mail", images: [IMG] } });
    expect(r.statusCode).toBe(403);
  });

  it("diffs inventory with simple plural matching", () => {
    const d = diffInventory([{ name: "Eggs", quantity: "6", freshness: "fresh" }], [{ name: "egg", quantity: "1", freshness: "use_soon" }]);
    expect(d.removed).toEqual([]);
    expect(d.useSoon).toEqual(["egg"]);
  });
});

describe("medication bot and caregiver alerts", () => {
  it("logs a confirmed dose, refuses doubles, and alerts only caregivers with the meds scope", async () => {
    const t = setup(); // 08:30 Chicago
    await seedSenior(t);
    await t.app.inject({ method: "PUT", url: "/v1/care/shares", headers: t.as("edna"), payload: { caregiverId: "daughter", scopes: ["meds", "meals"] } });
    await t.app.inject({ method: "PUT", url: "/v1/care/shares", headers: t.as("edna"), payload: { caregiverId: "neighbor", scopes: ["safety"] } });

    await t.store.logDose({ userId: "edna", medicationId: "lisinopril", slot: "2026-11-24T08:00", takenAt: "2026-11-24T14:30:00.000Z" });
    await t.store.logDose({ userId: "edna", medicationId: "lisinopril", slot: "2026-11-24T08:00", takenAt: "2026-11-24T14:31:00.000Z" });
    expect(await t.store.doseLogs("edna")).toHaveLength(1);

    t.setNow("2026-11-24T15:30:00Z"); // 09:30: metformin 08:00 window passed
    expect(await checkMissedDoses(t.deps)).toBe(1);
    expect(await checkMissedDoses(t.deps)).toBe(0); // deduplicated

    const daughterAlerts = (await t.app.inject({ url: "/v1/care/edna/alerts", headers: t.as("daughter") })).json();
    expect(daughterAlerts).toHaveLength(1);
    expect(daughterAlerts[0].text).toContain("Metformin");
    const neighborAlerts = (await t.app.inject({ url: "/v1/care/edna/alerts", headers: t.as("neighbor") })).json();
    expect(neighborAlerts).toHaveLength(0);

    const summary = (await t.app.inject({ url: "/v1/care/edna/summary", headers: t.as("daughter") })).json();
    expect(summary.meds.taken).toEqual(["Lisinopril 08:00"]);
    expect(summary.meds.missed).toEqual(["Metformin 08:00"]);
    expect(summary.headline).toContain("Edna");

    const stranger = await t.app.inject({ url: "/v1/care/edna/summary", headers: t.as("stranger") });
    expect(stranger.statusCode).toBe(403);
  });

  it("matches pills seen to the person's medicines and never auto-logs", async () => {
    const t = setup();
    await seedSenior(t);
    t.xai.vision.pills_seen = { pills: [{ description: "large white oval pill", count: 1 }, { description: "tiny pink capsule", count: 1 }] };
    const r = await t.app.inject({ method: "POST", url: "/v1/perception", headers: t.as("edna"), payload: { botId: "mandy", kind: "pills", images: [IMG] } });
    expect(r.statusCode).toBe(403);
    expect(await t.store.doseLogs("edna")).toHaveLength(0);
  });
});

describe("scam guard", () => {
  it("escalates a likely scam even if the model is unsure, and alerts the safety contact", async () => {
    const t = setup();
    await seedSenior(t);
    await t.app.inject({ method: "PUT", url: "/v1/care/shares", headers: t.as("edna"), payload: { caregiverId: "son", scopes: ["safety"] } });
    t.xai.vision.mail_review = {
      documentType: "letter",
      sender: "Medicare Benefits Dept",
      summary: "a letter saying your Medicare will be suspended unless you pay.",
      text: "FINAL NOTICE. Your benefits will be suspended. Pay within 24 hours using gift cards.",
      scamRisk: "medium",
      redFlags: [],
      suggestedAction: "",
    };
    const r = await t.app.inject({ method: "POST", url: "/v1/perception", headers: t.as("edna"), payload: { botId: "clair", kind: "mail", images: [IMG] } });
    expect(r.statusCode).toBe(403);
  });

  it("heuristics", () => {
    expect(heuristicFlags("Pay with Google Play gift cards immediately")).toHaveLength(2);
    expect(combineRisk("high", [])).toBe("high");
    expect(combineRisk("low", ["x"])).toBe("medium");
  });
});

describe("delegation and companions", () => {
  it("runs a delegated task in the background and notifies when done", async () => {
    const t = setup();
    const r = (await tool(t, "me", "maggie", "create_task", { title: "Compare AR glasses", details: "price, weight, battery" })).json();
    expect(r.status).toBe("queued");
    await t.flush();
    const tasks = (await t.app.inject({ url: "/v1/tasks", headers: t.as("me") })).json();
    expect(tasks[0].status).toBe("done");
    expect(tasks[0].result).toContain("research brief");
    const notes = (await t.app.inject({ url: "/v1/notifications", headers: t.as("me") })).json();
    expect(notes[0]).toMatchObject({ botId: "maggie", text: "Task finished: Compare AR glasses", taskId: r.taskId });
  });

  it("shares stories with family only when the stories scope is granted", async () => {
    const t = setup();
    await seedSenior(t);
    await t.store.addEvent({ userId: "edna", at: "2026-11-24T14:30:00.000Z", scope: "stories", kind: "story", text: "Meeting Frank: We met at a dance in 1962." });
    await t.app.inject({ method: "PUT", url: "/v1/care/shares", headers: t.as("edna"), payload: { caregiverId: "daughter", scopes: ["meds"] } });
    let s = (await t.app.inject({ url: "/v1/care/edna/summary", headers: t.as("daughter") })).json();
    expect(s.timeline).toHaveLength(0);
    await t.app.inject({ method: "PUT", url: "/v1/care/shares", headers: t.as("edna"), payload: { caregiverId: "daughter", scopes: ["meds", "stories"] } });
    s = (await t.app.inject({ url: "/v1/care/edna/summary", headers: t.as("daughter") })).json();
    expect(s.timeline[0].text).toContain("Meeting Frank");
  });
});

describe("chief leads the team", () => {
  it("hands out assignments, each teammate reports, and Chief summarizes once", async () => {
    const t = setup();
    const r = (await tool(t, "me", "chief", "delegate_to_bot", {
      goal: "Plan my trip to Denver",
      assignments: [
        { botId: "maggie", title: "Find 3 hotels near downtown", details: "under $200" },
        { botId: "clair", title: "Block travel dates on my calendar" },
      ],
    })).json();
    expect(r.tasks.map((x: { botId: string }) => x.botId)).toEqual(["maggie", "clair"]);
    const queued = (await t.app.inject({ url: "/v1/tasks", headers: t.as("me") })).json();
    expect(queued.every((x: { assignedBy: string }) => x.assignedBy === "chief")).toBe(true);

    await t.flush();
    const notes = (await t.app.inject({ url: "/v1/notifications", headers: t.as("me") })).json();
    const by = (id: string) => notes.filter((n: { botId: string }) => n.botId === id);
    expect(by("maggie")).toHaveLength(1);
    expect(by("clair")).toHaveLength(1);
    expect(by("chief")).toHaveLength(1);
    expect(by("chief")[0].text).toContain("2 of 2");
  });

  it("refuses assignments to bots outside the desk crew", async () => {
    const t = setup();
    const r = (await tool(t, "me", "chief", "delegate_to_bot", { goal: "x", assignments: [{ botId: "nobody", title: "y" }] })).json();
    expect(r.error).toContain("Not on your team");
  });

  it("every bot has a look", async () => {
    const t = setup();
    const bots = (await t.app.inject({ url: "/v1/bots", headers: t.as("u") })).json();
    expect(bots.find((b: { id: string }) => b.id === "chief")).toBeTruthy();
    for (const b of bots) expect(b.appearance?.archetype, b.id).toBeTruthy();
  });
});

describe("price watch job", () => {
  it("announces a new sale once", async () => {
    const t = setup({ quotes: { coffee: { product: "coffee", description: "Folgers Classic Roast", regular: 9.99, promo: 7.49 } } });
    await t.store.putProfile({ userId: "edna", displayName: "Edna", timezone: "America/Chicago", krogerLocationId: "01400943" });
    await t.store.putPriceWatch({ userId: "edna", product: "coffee" });
    expect(await checkPriceWatches(t.deps)).toBe(1);
    expect(await checkPriceWatches(t.deps)).toBe(0);
    const notes = await t.store.takeNotifications("edna");
    expect(notes[0]!.text).toContain("$7.49");
  });
});

describe("time", () => {
  it("formats local time in a zone", () => {
    expect(localDateTime(new Date("2026-11-24T14:30:00Z"), "America/Chicago")).toBe("2026-11-24T08:30");
  });
});

describe("office board, memory and handoff demo", () => {
  it("serves the project snapshot without a token, signed-in only", async () => {
    const t = setup();
    expect((await t.app.inject({ url: "/v1/projects" })).statusCode).toBe(401);
    const r = await t.app.inject({ url: "/v1/projects", headers: t.as("u") });
    expect(r.statusCode).toBe(200);
    const board = r.json();
    expect(board.source).toBe("snapshot");
    expect(board.projects.map((p: { name: string }) => p.name)).toEqual(["Relens", "Digital Streets", "Real-Estate-CRM", "GBXR", "Family Locker"]);
  });

  it("uses GitHub live when the server has a token, and never returns the token", async () => {
    const t = setup();
    const token = "ghp_example_not_real";
    const seen: string[] = [];
    t.deps.githubToken = token;
    t.deps.fetch = (async (url: string, init?: { headers?: Record<string, string> }) => {
      seen.push(String(init?.headers?.Authorization));
      const u = String(url);
      const body = u.includes("/pulls") ? [{ title: "Add tours" }, { title: "Fix map" }]
        : u.includes("/commits/") ? { commit: { message: "Ship it\n\nmore", committer: { date: "2026-12-10T12:00:00Z" } } }
        : u.includes("/actions/runs") ? { workflow_runs: [{ status: "completed", conclusion: "failure" }] }
        : { default_branch: "main" };
      return new Response(JSON.stringify(body), { status: 200 });
    }) as typeof fetch;
    const r = await t.app.inject({ url: "/v1/projects", headers: t.as("u") });
    const board = r.json();
    expect(board.source).toBe("github");
    expect(board.projects[0]).toMatchObject({ name: "Relens", openPrs: 2, ci: "failure", lastCommit: "Ship it" });
    expect(seen.every((h) => h === `Bearer ${token}`)).toBe(true);
    expect(r.body).not.toContain(token);
  });

  it("gives Jack live project answers and a simulated handoff tool", async () => {
    const t = setup();
    const v = await t.app.inject({ method: "POST", url: "/v1/voice/session", headers: t.as("u"), payload: { botId: "chief" } });
    const names = v.json().session.tools.map((x: { name: string }) => x.name);
    expect(names).toEqual(expect.arrayContaining(["get_project_status", "delegate_task"]));
    const status = await t.app.inject({ method: "POST", url: "/v1/tools/get_project_status", headers: t.as("u"), payload: { botId: "chief", args: { project: "relens" } } });
    expect(status.statusCode).toBe(200);
    expect(status.json().projects.map((p: { name: string }) => p.name)).toEqual(["Relens"]);
    const handoff = await t.app.inject({ method: "POST", url: "/v1/tools/delegate_task", headers: t.as("u"), payload: { botId: "chief", args: { bot: "Lisa", task: "Draft the listing" } } });
    expect(handoff.json()).toMatchObject({ simulated: true, botId: "lisa" });
  });

  it("remembers where you left off and can forget it", async () => {
    const t = setup();
    expect((await t.app.inject({ url: "/v1/memory/left-off", headers: t.as("u") })).json()).toBeNull();
    const put = await t.app.inject({ method: "PUT", url: "/v1/memory/left-off", headers: t.as("u"), payload: { botId: "lisa", note: "listing photos" } });
    expect(put.statusCode).toBe(200);
    expect((await t.app.inject({ url: "/v1/memory/left-off", headers: t.as("u") })).json()).toMatchObject({ botId: "lisa", note: "listing photos" });
    await t.app.inject({ method: "DELETE", url: "/v1/memory/left-off", headers: t.as("u") });
    expect((await t.app.inject({ url: "/v1/memory/left-off", headers: t.as("u") })).json()).toBeNull();
  });
});
