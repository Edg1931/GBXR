import snapshot from "./projects.json" with { type: "json" };
import type { FetchLike } from "./xai.js";

/** The projects on the office board. `branch` unset = the repo's default branch. */
export const PROJECTS = [
  { id: "relens", name: "Relens", repo: "Edg1931/ReLens" },
  { id: "digital-streets", name: "Digital Streets", repo: "Edg1931/Digital-Streets" },
  { id: "real-estate-crm", name: "Real-Estate-CRM", repo: "Edg1931/Real-Estate-CRM" },
  { id: "gbxr", name: "GBXR", repo: "Edg1931/GBXR", branch: "main" },
  { id: "family-locker", name: "Family Locker", repo: "Edg1931/healthcare-ai" },
] as const satisfies readonly { id: string; name: string; repo: string; branch?: string }[];

export interface ProjectState {
  id: string;
  name: string;
  repo: string;
  branch: string;
  openPrs: number;
  /** Latest workflow run on the branch: success, failure, in_progress, none, unknown... */
  ci: string;
  lastCommitAt?: string;
  lastCommit?: string;
  prTitles?: string[];
}

export interface ProjectBoard {
  source: "github" | "snapshot";
  updatedAt: string;
  projects: ProjectState[];
}

/** The checked-in snapshot. Counts and states only (the GBXR repo is not a place for private PR titles). */
export function snapshotBoard(): ProjectBoard {
  return snapshot as ProjectBoard;
}

/**
 * Live state from the GitHub REST API when [token] is set, else the snapshot.
 * The token only goes in the Authorization header. It is never logged or returned.
 * A project that fails live falls back to its snapshot row, so one bad repo can't blank the board.
 */
export async function projectBoard(opts: { token?: string; fetch: FetchLike; now: () => Date }): Promise<ProjectBoard> {
  const snap = snapshotBoard();
  if (!opts.token) return snap;
  const gh = async (path: string) => {
    const res = await opts.fetch(`https://api.github.com${path}`, {
      headers: {
        Authorization: `Bearer ${opts.token}`,
        Accept: "application/vnd.github+json",
        "X-GitHub-Api-Version": "2022-11-28",
        "User-Agent": "gbxr-backend",
      },
    });
    if (!res.ok) throw new Error(`GitHub ${res.status} for ${path.split("?")[0]}`);
    return (await res.json()) as any;
  };
  const projects = await Promise.all(
    PROJECTS.map(async (p): Promise<ProjectState> => {
      try {
        const branch: string = ("branch" in p && p.branch) || (await gh(`/repos/${p.repo}`)).default_branch;
        const [pulls, commit, runs] = await Promise.all([
          gh(`/repos/${p.repo}/pulls?state=open&per_page=50`),
          gh(`/repos/${p.repo}/commits/${encodeURIComponent(branch)}`),
          gh(`/repos/${p.repo}/actions/runs?branch=${encodeURIComponent(branch)}&per_page=1`),
        ]);
        const run = runs?.workflow_runs?.[0];
        return {
          id: p.id,
          name: p.name,
          repo: p.repo,
          branch,
          openPrs: Array.isArray(pulls) ? pulls.length : 0,
          ci: run ? String(run.conclusion ?? run.status ?? "unknown") : "none",
          lastCommitAt: commit?.commit?.committer?.date,
          lastCommit: String(commit?.commit?.message ?? "").split("\n")[0]?.slice(0, 120),
          prTitles: Array.isArray(pulls) ? pulls.slice(0, 5).map((x: any) => String(x.title).slice(0, 100)) : [],
        };
      } catch (err) {
        console.warn(`[gbxr] project board: ${p.name} fell back to the snapshot (${(err as Error).message})`);
        const row = snap.projects.find((s) => s.id === p.id);
        return row ?? { id: p.id, name: p.name, repo: p.repo, branch: "main", openPrs: 0, ci: "unknown" };
      }
    }),
  );
  return { source: "github", updatedAt: opts.now().toISOString(), projects };
}

/** One spoken-friendly line per project, for Jack's voice answers. */
export function describeProject(p: ProjectState): string {
  const ci = p.ci === "success" ? "CI is green" : p.ci === "failure" ? "CI is failing" : p.ci === "none" ? "no CI runs" : `CI is ${p.ci.replace(/_/g, " ")}`;
  const prs = p.openPrs === 1 ? "1 open pull request" : `${p.openPrs} open pull requests`;
  const when = p.lastCommitAt ? `, last commit ${p.lastCommitAt.slice(0, 10)}` : "";
  return `${p.name}: ${prs}, ${ci}${when}.`;
}
