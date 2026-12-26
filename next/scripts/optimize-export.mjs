import fs from "node:fs";
import path from "node:path";
import postcss from "postcss";

const outDir = path.resolve(process.cwd(), "out");
const basePath = (process.env.NEXT_PUBLIC_BASE_PATH ?? "").replace(/\/+$/, "");

function listHtmlFiles(dir) {
  const results = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const abs = path.join(dir, entry.name);
    if (entry.isDirectory()) results.push(...listHtmlFiles(abs));
    else if (entry.isFile() && entry.name.endsWith(".html")) results.push(abs);
  }
  return results;
}

function getAttr(tag, name) {
  const match = tag.match(new RegExp(`\\b${name}="([^"]*)"`, "i"));
  return match ? match[1] : null;
}

function resolveOutAsset(href) {
  const clean = href.split("?")[0].split("#")[0];
  const rel = basePath && clean.startsWith(`${basePath}/`) ? clean.slice(basePath.length) : clean;
  const fp = path.resolve(outDir, `.${rel}`);
  if (!fp.startsWith(`${outDir}${path.sep}`)) return null;
  return fs.existsSync(fp) && fs.statSync(fp).isFile() ? fp : null;
}

// Only remove selectors rooted in a known home component. Keep unknown rules
// and the shared parts of lists such as ".button,.tile" in reduced motion.
const homeClasses = new Set([
  "hero", "hero-inner", "hero-copy", "platform", "lead", "android-version",
  "hero-product", "hero-tiles", "hero-tile", "hero-classic", "hero-orbit", "hero-signal",
  "gallery", "section-title", "studio", "widget-list", "widget-choice", "workbench",
  "resize-stage", "stage-label", "inspector", "inspector-title", "size-controls",
  "theme-control", "sized", "tile", "tile-icon", "unlock-tile", "tile-reading",
  "terminal-title", "orbit-ring", "signal-bars", "suggest", "suggest-art",
]);

function withoutHomeStyles(css) {
  const root = postcss.parse(css);
  root.walkRules(rule => {
    const selectors = rule.selectors.filter(selector => {
      const target = selector.replace(/^:root\[data-site-theme=light\]\s+/, "");
      return target !== ":is(.platform,.lead)" && !homeClasses.has(target.match(/^\.([\w-]+)/)?.[1]);
    });
    if (!selectors.length) rule.remove();
    else if (selectors.length !== rule.selectors.length) rule.selectors = selectors;
  });
  root.walkAtRules("keyframes", rule => {
    if (rule.params === "enter") rule.remove();
  });
  root.walkAtRules("media", rule => {
    if (!rule.nodes.length) rule.remove();
  });
  return root.toString();
}

const cssCache = new Map();
function readCss(href) {
  const fp = resolveOutAsset(href);
  if (!fp) throw new Error(`Missing exported CSS file for ${href}`);
  if (!cssCache.has(fp)) cssCache.set(fp, fs.readFileSync(fp, "utf8"));
  return cssCache.get(fp);
}

const htmlFiles = listHtmlFiles(outDir);
if (htmlFiles.length === 0) throw new Error(`No HTML files found in ${outDir}`);

for (const file of htmlFiles) {
  const rel = path.relative(outDir, file);
  const isReleases = rel === path.join("releases", "index.html");
  let html = fs.readFileSync(file, "utf8");
  let stylesheetCount = 0;

  // Inline Next.js static CSS and drop redundant preload/noscript tags.
  html = html.replace(/<link\b[^>]*\/?>/g, tag => {
    const relAttr = getAttr(tag, "rel");
    const href = getAttr(tag, "href") || "";
    if (relAttr === "preload" && href.includes("/_next/static/")) return "";
    if (relAttr === "stylesheet" && href.includes("/_next/static/css/")) {
      stylesheetCount += 1;
      const css = readCss(href);
      return `<style>${isReleases ? withoutHomeStyles(css) : css}</style>`;
    }
    return tag;
  });

  if (stylesheetCount === 0) throw new Error(`Expected stylesheet links in ${rel}`);
  html = html.replace(/<noscript\b[^>]*data-n-css[^>]*><\/noscript>/g, "");

  // Remove Next.js runtime bundle scripts and hydration payload, preserving inline app scripts.
  html = html.replace(/<script\b[^>]*src="[^"]*\/_next\/static\/[^"]+"[^>]*><\/script>/g, "");
  html = html.replace(/<script\b[^>]*id="__NEXT_DATA__"[^>]*>[\s\S]*?<\/script>/g, "");

  if (/_next\/static\/chunks\/|__NEXT_DATA__/.test(html)) {
    throw new Error(`Unexpected Next.js runtime reference left in ${rel}`);
  }

  fs.writeFileSync(file, html);
}

console.log(`Optimized ${htmlFiles.length} static HTML files in ${outDir}`);
