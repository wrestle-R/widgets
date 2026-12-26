import Head from "next/head";
import type { ReactNode } from "react";
import { ArrowUpRight, Blocks, GitFork, Moon, Sun } from "lucide-react";
import { issueForm, repository, themeStorageKey, withBase } from "../lib/links";

const themeToggleScript = `(() => {
  const btn = document.querySelector(".site-theme-toggle");
  if (!btn) return;
  const sync = () => {
    const light = document.documentElement.dataset.siteTheme === "light";
    btn.setAttribute("aria-label", light ? "Switch to dark mode" : "Switch to light mode");
  };
  sync();
  btn.addEventListener("click", () => {
    const next = document.documentElement.dataset.siteTheme === "light" ? "dark" : "light";
    document.documentElement.dataset.siteTheme = next;
    try { localStorage.setItem("${themeStorageKey}", next); } catch {}
    sync();
  });
})();`;

export function Layout({
  title,
  description,
  children,
}: {
  title: string;
  description: string;
  children: ReactNode;
}) {
  return <>
    <Head>
      <meta name="viewport" content="width=device-width, initial-scale=1" />
      <title>{title}</title>
      <meta name="description" content={description} />
      <meta name="page-type" content="software" />
      <meta name="site-kind" content="software" />
    </Head>
    <header className="site-header"><div className="wrap nav">
      <a className="wordmark" href={withBase("/")}><Blocks size={22} aria-hidden="true"/> Widgets</a>
      <nav aria-label="Main">
        <a href={withBase("/#gallery")}>Gallery</a>
        <a href={withBase("/releases/")}>Releases</a>
        <button type="button" className="icon-link site-theme-toggle" aria-label="Switch to light mode">
          <Sun size={18} className="theme-icon-sun" aria-hidden="true"/>
          <Moon size={18} className="theme-icon-moon" aria-hidden="true"/>
        </button>
        <a href={repository} aria-label="GitHub repository" className="icon-link"><GitFork size={19} aria-hidden="true"/></a>
      </nav>
    </div></header>
    {children}
    <footer className="footer wrap">
      <a className="wordmark" href={withBase("/")}><Blocks size={19} aria-hidden="true"/> Widgets</a>
      <div>
        <a href={issueForm}>Suggest a widget <ArrowUpRight size={15} aria-hidden="true"/></a>
        <a href={repository}>GitHub <ArrowUpRight size={15} aria-hidden="true"/></a>
      </div>
    </footer>
    <script dangerouslySetInnerHTML={{ __html: themeToggleScript }} />
  </>;
}
