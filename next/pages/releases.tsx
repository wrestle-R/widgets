import { ArrowUpRight, Download, PackageCheck } from "lucide-react";
import { Layout } from "../components/layout";
import { latestApk, repository } from "../lib/links";

const releasesScript = `(() => {
  const container = document.querySelector(".release-history-body");
  const notesIcon = document.querySelector("#tpl-arrow-up-right");
  const downloadIcon = document.querySelector("#tpl-download");
  if (!container) return;
  const repoReleases = ${JSON.stringify(`${repository}/releases`)};
  const showError = () => {
    const p = document.createElement("p");
    p.append("Open ");
    const a = document.createElement("a");
    a.href = repoReleases;
    a.textContent = "GitHub releases";
    p.append(a, " for version history.");
    container.replaceChildren(p);
  };
  const safeHref = (url) => typeof url === "string" && url.startsWith("https://") ? url : "";

  // Cold Intl setup can block the first click while GitHub is responding.
  const makeFormatter = () => {
    const fmt = new Intl.DateTimeFormat(undefined, { dateStyle: "medium" });
    return dates => dates.map(d => Number.isNaN(d) ? "" : fmt.format(d));
  };
  let worker;
  let observer;
  if (window.PerformanceObserver?.supportedEntryTypes?.includes("paint")) {
    observer = new PerformanceObserver(list => {
      if (list.getEntriesByName("first-contentful-paint").length) {
        observer.disconnect();
        const source = "const format = (" + makeFormatter + ")(); onmessage = e => postMessage(format(e.data));";
        let url;
        try {
          url = URL.createObjectURL(new Blob([source], { type: "text/javascript" }));
          worker = new Worker(url);
          worker.onerror = () => { worker.terminate(); worker = null; };
        } catch {
          // Browsers can block blob workers. Format locally when the list arrives.
        } finally {
          if (url) URL.revokeObjectURL(url);
        }
      }
    });
    observer.observe({ type: "paint", buffered: true });
  }

  fetch("https://api.github.com/repos/wrestle-R/widgets/releases")
    .then(response => {
      if (!response.ok) throw new Error("Release history unavailable");
      return response.json();
    })
    .then(async releases => {
      if (!Array.isArray(releases)) { showError(); return; }
      const published = releases.filter(r => r && !r.draft && !r.prerelease);
      if (published.length === 0) {
        const p = document.createElement("p");
        p.textContent = "No published releases yet.";
        container.replaceChildren(p);
        return;
      }
      const timestamps = published.map(r => new Date(r.published_at).getTime());
      const formatted = worker && await new Promise(resolve => {
        // Keep the list usable even if the worker stalls or fails to start.
        const timer = setTimeout(() => resolve(null), 250);
        const finish = dates => { clearTimeout(timer); resolve(dates); };
        worker.onmessage = e => finish(e.data);
        worker.onerror = worker.onmessageerror = () => finish(null);
        try { worker.postMessage(timestamps); } catch { finish(null); }
      });
      const dates = formatted || makeFormatter()(timestamps);
      const ul = document.createElement("ul");
      for (const [index, release] of published.entries()) {
        const li = document.createElement("li");
        const info = document.createElement("div");
        const h3 = document.createElement("h3");
        h3.textContent = String(release.tag_name || "");
        const time = document.createElement("time");
        time.dateTime = String(release.published_at || "");
        time.textContent = dates[index];
        info.append(h3, time);

        const actions = document.createElement("div");
        actions.className = "actions";
        const notesUrl = safeHref(release.html_url);
        if (notesUrl) {
          const notes = document.createElement("a");
          notes.className = "button secondary";
          notes.href = notesUrl;
          notes.append("Release notes ");
          if (notesIcon) notes.append(notesIcon.content.cloneNode(true));
          actions.append(notes);
        }
        const apk = Array.isArray(release.assets) ? release.assets.find(asset => asset && asset.name === "widgets.apk") : null;
        const apkUrl = apk ? safeHref(apk.browser_download_url) : "";
        if (apkUrl) {
          const dl = document.createElement("a");
          dl.className = "button primary";
          dl.href = apkUrl;
          if (downloadIcon) dl.append(downloadIcon.content.cloneNode(true));
          dl.append(" APK");
          actions.append(dl);
        }
        li.append(info, actions);
        ul.append(li);
      }
      container.replaceChildren(ul);
    })
    .catch(showError)
    .finally(() => { observer?.disconnect(); worker?.terminate(); });
})();`;

export default function ReleasesPage() {
  return (
    <Layout
      title="Releases — Widgets"
      description="Download the latest signed Widgets APK for Android and browse earlier releases."
    >
      <main className="wrap release-page">
        <div className="release-header">
          <PackageCheck size={34} strokeWidth={1.5} aria-hidden="true"/>
          <h1>Releases.</h1>
          <p>Download Widgets for Android 9 and up.</p>
          <div className="actions">
            <a className="button primary" href={latestApk}><Download size={17} aria-hidden="true"/> Download latest APK</a>
            <a className="button secondary" href={`${repository}/releases`}>GitHub releases <ArrowUpRight size={16} aria-hidden="true"/></a>
          </div>
        </div>
        <section className="release-history" aria-labelledby="history-heading">
          <h2 id="history-heading">Version history</h2>
          <div className="release-history-body"><p role="status">Loading releases…</p></div>
          <template id="tpl-arrow-up-right"><ArrowUpRight size={15} aria-hidden="true"/></template>
          <template id="tpl-download"><Download size={15} aria-hidden="true"/></template>
        </section>
      </main>
      <script dangerouslySetInnerHTML={{ __html: releasesScript }} />
    </Layout>
  );
}
