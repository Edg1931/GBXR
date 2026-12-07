import { mkdir, writeFile } from "node:fs/promises";
import { dirname, join } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

/** Non-empty static file so Vercel's Other preset does not fail with an empty output directory. */
export const PLACEHOLDER_HTML = `<!doctype html>
<html lang="en">
<meta charset="utf-8">
<title>GBXR</title>
<p>GBXR backend. The API is the serverless function. This page only fills the static output so the deploy can finish.</p>
</html>
`;

export async function writePublicPlaceholder(dir) {
  await mkdir(dir, { recursive: true });
  const file = join(dir, "index.html");
  await writeFile(file, PLACEHOLDER_HTML);
  return file;
}

const invoked = process.argv[1] ? pathToFileURL(process.argv[1]).href : "";
if (import.meta.url === invoked) {
  const dir = process.argv[2] ?? join(dirname(fileURLToPath(import.meta.url)), "..", "public");
  await writePublicPlaceholder(dir);
}
