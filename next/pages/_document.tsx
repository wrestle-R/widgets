import Document, { Head, Html, Main, NextScript, type DocumentProps } from "next/document";
import { basePath, themeStorageKey, withBase } from "../lib/links";

const headThemeScript = `try{document.documentElement.dataset.siteTheme=localStorage.getItem("${themeStorageKey}")==="light"?"light":"dark";}catch{}`;

const heroPreloadScript = `(()=>{try{var l=document.documentElement.dataset.siteTheme==="light";var m=window.matchMedia("(max-width: 680px)").matches;var p="${basePath}/"+(l?"glass-light":"substrate")+(m?"-mobile":"")+".avif";var k=document.createElement("link");k.rel="preload";k.as="image";k.type="image/avif";k.setAttribute("fetchpriority","high");k.href=p;document.head.appendChild(k);}catch{}})();`;

const heroVarsStyle = `:root{--hero-dark:image-set(url("${withBase("/substrate.avif")}") type("image/avif"),url("${withBase("/substrate.webp")}") type("image/webp"));--hero-light:image-set(url("${withBase("/glass-light.avif")}") type("image/avif"),url("${withBase("/glass-light.webp")}") type("image/webp"));--stage-light:image-set(url("${withBase("/glass-light.avif")}") type("image/avif"),url("${withBase("/glass-light.webp")}") type("image/webp"));}@media(max-width:680px){:root{--hero-dark:image-set(url("${withBase("/substrate-mobile.avif")}") type("image/avif"),url("${withBase("/substrate-mobile.webp")}") type("image/webp"));--hero-light:image-set(url("${withBase("/glass-light-mobile.avif")}") type("image/avif"),url("${withBase("/glass-light-mobile.webp")}") type("image/webp"));--stage-light:image-set(url("${withBase("/glass-light-mobile.avif")}") type("image/avif"),url("${withBase("/glass-light-mobile.webp")}") type("image/webp"));}}`;

export default class MyDocument extends Document<DocumentProps> {
  render() {
    const isHome = this.props.__NEXT_DATA__.page === "/";
    return (
      <Html lang="en" data-type="software">
        <Head>
          <link rel="icon" href="data:," />
          <script dangerouslySetInnerHTML={{ __html: headThemeScript }} />
          {isHome && <script dangerouslySetInnerHTML={{ __html: heroPreloadScript }} />}
          {isHome && <style dangerouslySetInnerHTML={{ __html: heroVarsStyle }} />}
        </Head>
        <body>
          <Main />
          <NextScript />
        </body>
      </Html>
    );
  }
}
