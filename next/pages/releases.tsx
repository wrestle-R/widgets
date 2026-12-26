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

  let fmt;
  const formatter = () => fmt ??= new Intl.DateTimeFormat(undefined, { dateStyle: "medium" });
  let observer;
  if (window.PerformanceObserver?.supportedEntryTypes?.includes("paint")) {
    observer = new PerformanceObserver(list => {
      if (list.getEntriesByName("first-contentful-paint").length) {
        observer.disconnect();
        formatter();
      }
    });
    observer.observe({ type: "paint", buffered: true });
  }

  fetch("https://api.github.com/repos/wrestle-R/widgets/releases")
    .then(response => {
      if (!response.ok) throw new Error("Release history unavailable");
      return response.json();
    })
    .then(releases => {
      if (!Array.isArray(releases)) { showError(); return; }
      const published = releases.filter(r => r && !r.draft && !r.prerelease);
      if (published.length === 0) {
        const p = document.createElement("p");
        p.textContent = "No published releases yet.";
        container.replaceChildren(p);
        return;
      }
      formatter();
      const ul = document.createElement("ul");
      for (const release of published) {
        const li = document.createElement("li");
        const info = document.createElement("div");
        const h3 = document.createElement("h3");
        h3.textContent = String(release.tag_name || "");
        const time = document.createElement("time");
        time.dateTime = String(release.published_at || "");
        const parsed = new Date(release.published_at);
        time.textContent = Number.isNaN(parsed.getTime()) ? "" : fmt.format(parsed);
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
    .finally(() => observer?.disconnect());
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
