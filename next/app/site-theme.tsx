"use client";

import { useSyncExternalStore } from "react";
import { Moon, Sun } from "lucide-react";

const storageKey = "widgets-site-theme";
const changeEvent = "widgets-theme-change";

function subscribe(listener: () => void) {
  window.addEventListener(changeEvent, listener);
  return () => window.removeEventListener(changeEvent, listener);
}

function isLight() {
  return document.documentElement.dataset.siteTheme === "light";
}

export function SiteTheme() {
  const light = useSyncExternalStore(subscribe, isLight, () => false);

  return <>
    <script dangerouslySetInnerHTML={{ __html: `
      try {
        document.documentElement.dataset.siteTheme =
          localStorage.getItem("${storageKey}") === "light" ? "light" : "dark";
      } catch {}
    ` }} />
    <button type="button" className="icon-link site-theme-toggle"
      aria-label={light ? "Switch to dark mode" : "Switch to light mode"}
      onClick={() => {
        const theme = light ? "dark" : "light";
        document.documentElement.dataset.siteTheme = theme;
        try { localStorage.setItem(storageKey, theme); } catch {}
        window.dispatchEvent(new Event(changeEvent));
      }}>
      {light ? <Moon size={18}/> : <Sun size={18}/>}
    </button>
  </>;
}
