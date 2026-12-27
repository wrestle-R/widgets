import type { CSSProperties } from "react";
import { Activity, Circle, LockKeyholeOpen, Moon, SlidersHorizontal, Sun, Terminal, Ticket } from "lucide-react";
import designs from "../../shared/widgets.json";
import { withBase } from "../lib/links";

type Design = (typeof designs)[number];

const icons = {
  classic: LockKeyholeOpen,
  signal: Activity,
  orbit: Circle,
  ticket: Ticket,
  terminal: Terminal,
};

const sampleBuckets = [62, 94, 71, 103, 58, 76, 85];
const sampleCount = sampleBuckets[sampleBuckets.length - 1];
const maxBucket = Math.max(...sampleBuckets);

const inspectorScript = `(() => {
  const studio = document.querySelector(".studio");
  if (!studio) return;
  const stage = studio.querySelector(".resize-stage");
  const sized = studio.querySelector(".sized");
  const tile = studio.querySelector(".unlock-tile");
  const title = studio.querySelector(".inspector h3");
  const desc = studio.querySelector(".inspector > p");
  const widthInput = studio.querySelector("#width");
  const heightInput = studio.querySelector("#height");
  const opacityInput = studio.querySelector("#opacity");
  const widthOut = studio.querySelector('output[for="width"]');
  const heightOut = studio.querySelector('output[for="height"]');
  const opacityOut = studio.querySelector('output[for="opacity"]');
  const choices = Array.from(studio.querySelectorAll(".widget-choice"));
  const themeBtns = Array.from(studio.querySelectorAll(".theme-control button"));
  if (!stage || !sized || !tile || !title || !desc || !widthInput || !heightInput || !opacityInput) return;

  // The other hero background is only needed if the visitor switches themes.
  const toggle = document.querySelector(".site-theme-toggle");
  const warmHero = () => {
    if (navigator.connection?.saveData) return;
    const dark = document.documentElement.dataset.siteTheme !== "light";
    const mobile = window.matchMedia("(max-width: 680px)").matches;
    const image = new Image();
    image.fetchPriority = "low";
    image.src = ${JSON.stringify(withBase("/"))} + (dark ? "glass-light" : "substrate") + (mobile ? "-mobile" : "") + ".avif";
    toggle.removeEventListener("pointerenter", warmHero);
    toggle.removeEventListener("focus", warmHero);
  };
  toggle?.addEventListener("pointerenter", warmHero);
  toggle?.addEventListener("focus", warmHero);

  let stageArtwork = null;
  const warmStageArtwork = () => {
    if (stageArtwork || navigator.connection?.saveData) return;
    stageArtwork = new Image();
    stageArtwork.decoding = "async";
    stageArtwork.setAttribute("fetchpriority", "low");
    stageArtwork.src = ${JSON.stringify(withBase("/glass-light"))} + (window.matchMedia("(max-width: 680px)").matches ? "-mobile" : "") + ".avif";
  };

  // Touch users can jump straight to Light without hovering or picking a design.
  if (window.matchMedia("(hover: none) and (pointer: coarse)").matches) {
    for (const link of document.querySelectorAll('a[href$="#gallery"]')) {
      link.addEventListener("click", warmStageArtwork, { once: true });
    }
  }

  const updateShape = () => {
    const w = Number(widthInput.value);
    const h = Number(heightInput.value);
    sized.style.setProperty("--size-width", String(w));
    sized.style.setProperty("--size-height", String(h));
    if (widthOut) widthOut.textContent = w + " cells";
    if (heightOut) heightOut.textContent = h + " cells";
    const shape = Math.min(w, h) === 1 ? "compact" : w / h >= 1.45 ? "wide" : h / w >= 1.45 ? "tall" : "square";
    tile.dataset.shape = shape;
  };

  for (const btn of choices) {
    btn.addEventListener("click", () => {
      warmStageArtwork();
      for (const other of choices) other.setAttribute("aria-pressed", String(other === btn));
      tile.dataset.design = btn.dataset.design || "classic";
      tile.style.setProperty("--tile-color", btn.dataset.color || "");
      tile.setAttribute("aria-label", (btn.dataset.title || "") + " sample widget, ${sampleCount} phone unlocks today");
      title.textContent = btn.dataset.title || "";
      desc.textContent = btn.dataset.description || "";
    });
  }

  widthInput.addEventListener("input", updateShape);
  heightInput.addEventListener("input", updateShape);
  opacityInput.addEventListener("input", () => {
    const op = Number(opacityInput.value);
    tile.style.setProperty("--tile-opacity", String(op / 100));
    if (opacityOut) opacityOut.textContent = op + "%";
  });

  for (const btn of themeBtns) {
    if (btn.dataset.theme === "light") {
      btn.addEventListener("pointerenter", warmStageArtwork, { once: true });
      btn.addEventListener("focus", warmStageArtwork, { once: true });
    }
    btn.addEventListener("click", () => {
      const light = btn.dataset.theme === "light";
      for (const other of themeBtns) other.setAttribute("aria-pressed", String(other === btn));
      stage.dataset.light = String(light);
      tile.dataset.light = String(light);
    });
  }
})();`;

export function UnlockTile({
  design,
  light = false,
  opacity = 100,
  width = 2,
  height = 2,
  interactive = false,
}: {
  design: Design;
  light?: boolean;
  opacity?: number;
  width?: number;
  height?: number;
  interactive?: boolean;
}) {
  const shape = Math.min(width, height) === 1 ? "compact" : width / height >= 1.45 ? "wide" : height / width >= 1.45 ? "tall" : "square";
  return <div
    className="tile unlock-tile"
    data-design={design.id}
    data-light={light}
    data-shape={shape}
    role="img"
    aria-label={`${design.title} sample widget, ${sampleCount} phone unlocks today`}
    style={{ "--tile-opacity": opacity / 100, "--tile-color": design.color } as CSSProperties}
  >
    {(interactive || design.id === "classic") && <span className="tile-icon" aria-hidden="true"><LockKeyholeOpen size={17} aria-hidden="true"/></span>}
    {(interactive || design.id === "terminal") && <span className="terminal-title" aria-hidden="true">UNLOCKS</span>}
    {(interactive || design.id === "orbit") && <i className="orbit-ring" aria-hidden="true"/>}
    <div className="tile-reading" aria-hidden="true"><strong>{sampleCount}</strong><small>Unlocks today</small></div>
    {(interactive || design.id === "signal") && <div className="signal-bars" aria-hidden="true">
      {sampleBuckets.map((value, index) => <i key={index} style={{ height: `${value / maxBucket * 100}%` }} />)}
    </div>}
  </div>;
}

export function Inspector() {
  const initial = designs[0];
  return <div className="studio">
    <div className="widget-list" role="group" aria-label="Widget design">
      {designs.map((design, index) => {
        const Icon = icons[design.id as keyof typeof icons];
        return <button
          key={design.id}
          type="button"
          className="widget-choice"
          aria-pressed={index === 0}
          data-design={design.id}
          data-title={design.title}
          data-description={design.description}
          data-color={design.color}
        >
          <Icon size={17} aria-hidden="true"/> {design.title}
        </button>;
      })}
    </div>
    <div className="workbench">
      <div className="resize-stage" data-light="false">
        <span className="stage-label">Sample preview</span>
        <div className="sized" style={{ "--size-width": 2, "--size-height": 2 } as CSSProperties}>
          <UnlockTile design={initial} interactive />
        </div>
      </div>
      <div className="inspector">
        <div className="inspector-title"><SlidersHorizontal size={17} aria-hidden="true"/><h3>{initial.title}</h3></div>
        <p>{initial.description}</p>
        <div className="size-controls">
          <div>
            <label htmlFor="width">Width</label><output htmlFor="width">2 cells</output>
            <input id="width" type="range" min={1} max={4} defaultValue={2} />
          </div>
          <div>
            <label htmlFor="height">Height</label><output htmlFor="height">2 cells</output>
            <input id="height" type="range" min={1} max={4} defaultValue={2} />
          </div>
          <div>
            <label htmlFor="opacity">Background opacity</label><output htmlFor="opacity">100%</output>
            <input id="opacity" type="range" min={0} max={100} defaultValue={100} />
          </div>
        </div>
        <div className="theme-control" role="group" aria-label="Widget theme">
          <button type="button" data-theme="dark" aria-pressed="true"><Moon size={15} aria-hidden="true"/> Dark</button>
          <button type="button" data-theme="light" aria-pressed="false"><Sun size={15} aria-hidden="true"/> Light</button>
        </div>
        <p className="hint">Drag the widget’s edges to resize it on your Android home screen.</p>
      </div>
    </div>
    <script dangerouslySetInnerHTML={{ __html: inspectorScript }} />
  </div>;
}
