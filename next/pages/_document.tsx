import fs from "node:fs";
import path from "node:path";
import Document, { Head, Html, Main, NextScript, type DocumentProps } from "next/document";
import { basePath, themeStorageKey, withBase } from "../lib/links";

const isProd = process.env.NODE_ENV === "production";

function readBuiltCss(cssFiles: readonly string[]): string {
  const parts: string[] = [];
  for (const file of cssFiles) {
    const abs = path.join(process.cwd(), ".next", file);
    if (fs.existsSync(abs)) parts.push(fs.readFileSync(abs, "utf8"));
  }
  return parts.join("");
}

type DocumentFiles = {
  sharedFiles: readonly string[];
  pageFiles: readonly string[];
  allFiles: readonly string[];
};

// Inline compiled CSS in production and omit Next.js client runtime scripts
// (all interactivity uses tiny inline scripts). Font preloads are intentionally
// omitted so the hero LCP image gets full initial bandwidth; fonts use swap.
class PerfHead extends Head {
  override getCssLinks(files: DocumentFiles) {
    if (!isProd) return super.getCssLinks(files);
    const cssFiles = files.allFiles.filter(file => file.endsWith(".css"));
    const css = readBuiltCss(cssFiles);
    if (!css) return super.getCssLinks(files);
    return [<style key="inlined-css" dangerouslySetInnerHTML={{ __html: css }} />];
  }

  override getPreloadMainLinks(files: DocumentFiles) {
    return isProd ? [] : super.getPreloadMainLinks(files);
  }

  override getPreloadDynamicChunks() {
    return isProd ? [] : super.getPreloadDynamicChunks();
  }

  override getScripts(files: DocumentFiles) {
    return isProd ? [] : super.getScripts(files);
  }

  override getPolyfillScripts() {
    return isProd ? [] : super.getPolyfillScripts();
  }

  override getPreNextScripts() {
    return isProd ? <></> : super.getPreNextScripts();
  }
}

class StaticNextScript extends NextScript {
  override render() {
    if (!isProd) return super.render();
    this.context.docComponentsRendered.NextScript = true;
    return <></>;
  }
}

const headThemeScript = `try{document.documentElement.dataset.siteTheme=localStorage.getItem("${themeStorageKey}")==="light"?"light":"dark";}catch{}`;

const heroPreloadScript = `(()=>{try{var l=document.documentElement.dataset.siteTheme==="light";var m=window.matchMedia("(max-width: 680px)").matches;var p="${basePath}/"+(l?"glass-light":"substrate")+(m?"-mobile":"")+".avif";var k=document.createElement("link");k.rel="preload";k.as="image";k.type="image/avif";k.setAttribute("fetchpriority","high");k.href=p;document.head.appendChild(k);}catch{}})();`;

const heroVarsStyle = `:root{--hero-dark:image-set(url("${withBase("/substrate.avif")}") type("image/avif"),url("${withBase("/substrate.webp")}") type("image/webp"));--hero-light:image-set(url("${withBase("/glass-light.avif")}") type("image/avif"),url("${withBase("/glass-light.webp")}") type("image/webp"));--stage-light:image-set(url("${withBase("/glass-light.avif")}") type("image/avif"),url("${withBase("/glass-light.webp")}") type("image/webp"));}@media(max-width:680px){:root{--hero-dark:image-set(url("${withBase("/substrate-mobile.avif")}") type("image/avif"),url("${withBase("/substrate-mobile.webp")}") type("image/webp"));--hero-light:image-set(url("${withBase("/glass-light-mobile.avif")}") type("image/avif"),url("${withBase("/glass-light-mobile.webp")}") type("image/webp"));--stage-light:image-set(url("${withBase("/glass-light-mobile.avif")}") type("image/avif"),url("${withBase("/glass-light-mobile.webp")}") type("image/webp"));}}`;

export default class MyDocument extends Document<DocumentProps> {
  render() {
    const isHome = this.props.__NEXT_DATA__.page === "/";
    return (
      <Html lang="en" data-type="software">
        <PerfHead>
          <script dangerouslySetInnerHTML={{ __html: headThemeScript }} />
          {isHome && <script dangerouslySetInnerHTML={{ __html: heroPreloadScript }} />}
          <style dangerouslySetInnerHTML={{ __html: heroVarsStyle }} />
        </PerfHead>
        <body>
          <Main />
          <StaticNextScript />
        </body>
      </Html>
    );
  }
}
