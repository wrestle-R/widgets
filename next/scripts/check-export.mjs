import fs from "node:fs";
import path from "node:path";

const outDir = path.resolve(process.argv[2] || path.join(process.cwd(), "out"));
const basePath = (process.env.NEXT_PUBLIC_BASE_PATH ?? "").replace(/\/+$/, "");
const prefix = basePath ? `${basePath}/` : "/";

function assert(condition, message) {
  if (!condition) throw new Error(message);
}

function listHtmlFiles(dir) {
  const results = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const abs = path.join(dir, entry.name);
    if (entry.isDirectory()) results.push(...listHtmlFiles(abs));
    else if (entry.isFile() && entry.name.endsWith(".html")) results.push(abs);
  }
  return results;
}

function assertLocalAssetExists(urlPath, owner) {
  const clean = urlPath.split("?")[0].split("#")[0];
  assert(clean.startsWith(prefix), `${owner}: expected basePath prefix "${prefix}" on asset "${urlPath}"`);
  const rel = basePath ? clean.slice(basePath.length) : clean;
  const fp = path.resolve(outDir, `.${rel}`);
  assert(fp.startsWith(`${outDir}${path.sep}`), `${owner}: asset escapes export dir "${urlPath}"`);
  assert(fs.existsSync(fp) && fs.statSync(fp).isFile(), `${owner}: missing exported asset "${urlPath}" (${fp})`);
}

const requiredHtml = ["index.html", path.join("releases", "index.html"), "404.html"];
for (const rel of requiredHtml) {
  assert(fs.existsSync(path.join(outDir, rel)), `Missing expected HTML export: ${rel}`);
}

const htmlFiles = listHtmlFiles(outDir);
for (const file of htmlFiles) {
  const rel = path.relative(outDir, file);
  const html = fs.readFileSync(file, "utf8");
  const isHome = rel === "index.html";
  const isReleases = rel === path.join("releases", "index.html");

  // 1. Zero Next.js runtime bundle scripts, hydration payloads, or blocking external CSS links.
  assert(!/<script\b[^>]*src="[^"]*\/_next\/static\//i.test(html), `${rel}: unexpected Next runtime script tag`);
  assert(!/id="__NEXT_DATA__"/i.test(html), `${rel}: unexpected __NEXT_DATA__ payload`);
  assert(!/<link\b[^>]*rel="stylesheet"[^>]*_next\/static\/css\//i.test(html), `${rel}: uninlined Next stylesheet link`);
  assert(/<style>[\s\S]*@font-face/.test(html), `${rel}: missing inlined CSS / @font-face rules`);

  // 2. Preserve full Unicode font families (no subset stripping).
  for (const family of ["Inter Variable", "Space Grotesk Variable"]) {
    assert(html.includes(family), `${rel}: missing font-family ${family}`);
  }
  for (const subset of ["inter-latin-wght-normal.", "inter-latin-ext-wght-normal.", "inter-greek-wght-normal.", "inter-cyrillic-wght-normal.", "space-grotesk-latin-wght-normal.", "space-grotesk-latin-ext-wght-normal."]) {
    assert(html.includes(subset), `${rel}: missing Unicode font subset ${subset}`);
  }

  // 3. Every @font-face woff2 URL must match basePath and exist in out/.
  const fontUrls = [...html.matchAll(/url\(([^)]+\.woff2)\)/g)].map(m => m[1].replace(/^["']|["']$/g, ""));
  assert(fontUrls.length >= 10, `${rel}: expected >= 10 @font-face woff2 URLs, found ${fontUrls.length}`);
  for (const fontUrl of fontUrls) {
    assertLocalAssetExists(fontUrl, rel);
  }

  // 4. Shared inline theme script and basePath-aware navigation links.
  assert(html.includes('localStorage.getItem("widgets-site-theme")'), `${rel}: missing head theme init script`);
  assert(html.includes(".site-theme-toggle"), `${rel}: missing theme toggle control`);
  assert(html.includes(`href="${prefix}"`), `${rel}: missing root link with basePath "${prefix}"`);
  assert(html.includes(`href="${prefix}releases/"`), `${rel}: missing releases link with basePath "${prefix}"`);
  assert(html.includes(`href="${prefix}#gallery"`), `${rel}: missing gallery link with basePath "${prefix}"`);

  // 5. Route-specific invariants.
  if (isHome) {
    for (const img of ["/substrate.avif", "/substrate.webp", "/substrate-mobile.avif", "/substrate-mobile.webp", "/glass-light.avif", "/glass-light.webp", "/glass-light-mobile.avif", "/glass-light-mobile.webp"]) {
      const full = `${basePath}${img}`;
      assert(html.includes(`url("${full}")`), `${rel}: missing hero/stage asset "${full}"`);
      assertLocalAssetExists(full, rel);
    }
    assert(html.includes('var p="' + prefix + '"+(l?"glass-light":"substrate")'), `${rel}: missing heroPreloadScript with basePath "${prefix}"`);
    assert(html.includes(`"${basePath}/glass-light"`), `${rel}: missing light gallery warm-up URL for basePath "${prefix}"`);
    assert(html.includes("widget-choice") && html.includes("resize-stage"), `${rel}: missing gallery studio markup`);
  } else {
    assert(!html.includes("--hero-dark:"), `${rel}: unexpected homepage hero CSS vars on non-home route`);
  }

  const is404 = rel === "404.html" || rel === path.join("404", "index.html");
  const css = [...html.matchAll(/<style>([\s\S]*?)<\/style>/g)].map(match => match[1]).join("");
  if (isHome || isReleases || is404) {
    assert(css.includes(".gallery") === isHome, `${rel}: wrong gallery styles`);
    assert(css.includes(".release-history") === isReleases, `${rel}: wrong release styles`);
    assert(css.includes(".not-found") === is404, `${rel}: wrong 404 styles`);
    if (isHome) assert(css.includes(".section-title p"), `${rel}: missing section title styles`);
    else assert(!/\.(hero|gallery|widget-choice|unlock-tile|suggest)\b/.test(css), `${rel}: unexpected home styles`);
  }
  if (isReleases) {
    for (const selector of [".release-header>p", ".release-history", ".actions", ".button", ".secondary"]) {
      assert(css.includes(selector), `${rel}: missing release styles for ${selector}`);
    }
    assert(html.includes("https://api.github.com/repos/wrestle-R/widgets/releases"), `${rel}: missing releases API fetch`);
    assert(html.includes("No published releases yet."), `${rel}: missing empty-state fallback`);
    assert(html.includes("GitHub releases"), `${rel}: missing error-state fallback link`);
  }
}

console.log(`Verified ${htmlFiles.length} static export HTML files in ${outDir} (basePath="${basePath || "/"}")`);
