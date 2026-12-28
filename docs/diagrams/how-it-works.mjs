// WatchRelay architecture drawing — isometric line art generated from world coordinates.
// Usage: node docs/diagrams/how-it-works.mjs > docs/how-it-works.svg
//        node docs/diagrams/how-it-works.mjs docs/how-it-works.svg
import { createIso, depthSort, fit } from './isometric.js';
import { writeFileSync } from 'node:fs';

const WIDTH = 720;
const PAD = 14;
const LABEL_ROW = 46;
const BOTTOM_PAD = 10;

// ---------------------------------------------------------------------------
// Parts (world units: x lower-right, y lower-left, z up)
// ---------------------------------------------------------------------------
const phone = { x: 0, y: 0, z: 0, w: 62, d: 14, h: 112, r: 7 };
const watchBody = { x: 112, y: 14, z: 24, w: 46, d: 18, h: 50, r: 7 };
const strapBottom = { x: 120, y: 18, z: 0, w: 30, d: 10, h: 24, r: 3 };
const strapTop = { x: 120, y: 18, z: 74, w: 30, d: 10, h: 20, r: 3 };
const crown = { x: 158, y: 19, z: 51, w: 5, d: 5, h: 7, r: 1.5 };
// One lit cube = one encrypted BLE indication chunk. Three are in flight.
const packets = [
  { x: 66, y: 3.5, z: 0, w: 7, d: 7, h: 5, r: 1.2 },
  { x: 76, y: 3.5, z: 0, w: 7, d: 7, h: 5, r: 1.2 },
  { x: 84.5, y: 16, z: 0, w: 7, d: 7, h: 5, r: 1.2 },
];

const solids = [
  { kind: 'phone', box: phone },
  ...packets.map((box, i) => ({ kind: 'packet', i, box })),
  { kind: 'strap', box: strapBottom },
  { kind: 'body', box: watchBody },
  { kind: 'crown', box: crown },
  { kind: 'topstrap', box: strapTop },
];

// Frame from every solid, then add room for labels above.
const frame = fit(solids.map((s) => s.box), { width: WIDTH, pad: PAD });
const height = frame.height + LABEL_ROW + BOTTOM_PAD;
const k = createIso({
  scale: frame.scale,
  origin: [frame.origin[0], frame.origin[1] + LABEL_ROW],
});

// ---------------------------------------------------------------------------
// BLE link on the ground: phone right edge -> elbow -> watch left edge.
// Painted before the solids so the ends tuck under both devices.
// ---------------------------------------------------------------------------
const link = k.pathOf(
  [
    [62, 7],
    [84, 7],
    [84, 23],
    [120, 23],
  ].map(([x, y]) => k.iso(x, y, 0)),
  false,
);

// ---------------------------------------------------------------------------
// Detail helpers: all on faces, in world coordinates.
// ---------------------------------------------------------------------------
// Face toward +y (largest y = visible left/front face).
const onYFace = (y, x0, x1, z0, z1) =>
  k.face([
    [x0, y, z1],
    [x1, y, z1],
    [x1, y, z0],
    [x0, y, z0],
  ]);
// Face toward +x (largest x = visible right face).
const onXFace = (x, y0, y1, z0, z1) =>
  k.face([
    [x, y0, z1],
    [x, y1, z1],
    [x, y1, z0],
    [x, y0, z0],
  ]);

const phoneFront = phone.y + phone.d; // 14
const watchFront = watchBody.y + watchBody.d; // 30

// --- Phone screen (etched UI) ---
const pScreen = (x0, x1, z0, z1) => onYFace(phoneFront, x0, x1, z0, z1);
const idleCard = (zTop) => [
  `<path class="etch" d="${pScreen(9, 53, zTop, zTop + 12)}"/>`,
  `<path class="etch-fill" d="${pScreen(12, 17, zTop + 8.8, zTop + 3.8)}"/>`,
  `<path class="etch-fill" d="${pScreen(20, 34, zTop + 8.6, zTop + 6.6)}"/>`,
  `<path class="etch-fill" d="${pScreen(20, 47, zTop + 4.8, zTop + 3)}"/>`,
];
const phoneScreen = [
  // bezel, dynamic island pill, home bar
  `<path class="etch" d="${pScreen(5, 57, 9, 103)}"/>`,
  `<path class="etch-fill" d="${pScreen(25, 37, 97, 100)}"/>`,
  `<path class="etch-fill" d="${pScreen(24, 38, 12, 13.4)}"/>`,
  // app title bar and status pill
  `<path class="etch-fill" d="${pScreen(9, 27, 88, 92)}"/>`,
  `<path class="etch" d="${pScreen(40, 53, 88, 92)}"/>`,
  // three idle notifications (etched)
  ...idleCard(54),
  ...idleCard(38),
  ...idleCard(22),
  // the alert being mirrored: highlighted card in accent state
  `<path class="alert-outline" d="${pScreen(9, 53, 70, 83)}"/>`,
  `<path class="alert-fill" d="${pScreen(12, 17, 79.8, 74.8)}"/>`,
  `<path class="alert-fill" d="${pScreen(20, 36, 79.8, 77.6)}"/>`,
  `<path class="alert-fill" d="${pScreen(20, 48, 75.8, 74)}"/>`,
  `<path class="alert-fill" d="${pScreen(20, 42, 73.2, 71.6)}"/>`,
].join('\n      ');

// Phone side button on the right face (+x = 62)
const phoneSideButton = `<path class="etch" d="${onXFace(62, 4, 10, 48, 62)}"/>`;
// Phone camera dot on the visible top face? subtle speaker slot on the back/top edge.
const phoneTopDetail = `<path class="etch" d="${k.quad(20, 4, 22, 3.2, 112)}"/>`;

// --- Watch screen (etched UI + one delivered alert card in accent) ---
const wScreen = (x0, x1, z0, z1) => onYFace(watchFront, x0, x1, z0, z1);
const watchScreen = [
  `<path class="etch" d="${wScreen(116.5, 153.5, 28.5, 69.5)}"/>`,
  `<path class="etch-fill" d="${wScreen(119.5, 128, 64, 66)}"/>`,
  `<path class="etch" d="${wScreen(145, 150.5, 64, 66.2)}"/>`,
  // delivered alert card (accent)
  `<path class="alert-outline" d="${wScreen(119.5, 150.5, 45.5, 62)}"/>`,
  `<path class="alert-fill" d="${wScreen(122, 137, 58, 55.9)}"/>`,
  `<path class="alert-fill" d="${wScreen(122, 147, 53.2, 51.5)}"/>`,
  `<path class="alert-fill" d="${wScreen(122, 141, 49.4, 47.7)}"/>`,
  // older idle alert card (etched)
  `<path class="etch" d="${wScreen(119.5, 150.5, 31, 42)}"/>`,
  `<path class="etch-fill" d="${wScreen(122, 138, 38.2, 36.4)}"/>`,
  `<path class="etch-fill" d="${wScreen(122, 147, 34.6, 33)}"/>`,
].join('\n      ');

// Watch strap seam lines on their front faces (+y)
const strapSeams = (box, zs) => zs
  .map((z) => `<path class="etch" d="${k.seg(k.iso(box.x + 4, box.y + box.d, z), k.iso(box.x + box.w - 4, box.y + box.d, z))}"/>`)
  .join('');

// Crown ridges on its outer right face (x = 163)
const crownRidges = [52.5, 54.5, 56.5]
  .map((z) => `<path class="etch" d="${k.seg(k.iso(163, 19.5, z), k.iso(163, 23.5, z))}"/>`)
  .join('');

// ---------------------------------------------------------------------------
// Solids: paint back to front.
// ---------------------------------------------------------------------------
const solid = ({ left, right, edges, top }) =>
  `<path class="left" d="${left}"/><path class="right" d="${right}"/><path class="edges" d="${edges}"/><path class="top" d="${top}"/>`;

const renderSolid = (item) => {
  const { kind, box } = item;
  const p = k.slab(box);
  switch (kind) {
    case 'phone':
      return `<g class="phone">${solid(p)}${phoneSideButton}${phoneTopDetail}${phoneScreen}</g>`;
    case 'packet':
      return `<g class="on">${solid(p)}</g>`;
    case 'strap':
      return `<g class="watch">${solid(p)}${strapSeams(box, [10, 14])}</g>`;
    case 'topstrap':
      return `<g class="watch">${solid(p)}${strapSeams(box, [84])}</g>`;
    case 'body':
      return `<g class="watch">${solid(p)}${watchScreen}</g>`;
    case 'crown':
      return `<g class="watch">${solid(p)}${crownRidges}</g>`;
    default:
      return solid(p);
  }
};

const ordered = depthSort(solids, (s) => s.box);

// ---------------------------------------------------------------------------
// Labels above the object, straight leaders up from anchors on the parts.
// ---------------------------------------------------------------------------
const label = ([x, y], side, name, value) => {
  const tx = side === 'end' ? x - 8 : x + 8;
  return `
  <line class="leader" x1="${x}" y1="${y}" x2="${x}" y2="${LABEL_ROW - 6}"/>
  <circle class="anchor" cx="${x}" cy="${y}" r="2.5"/>
  <text class="name" x="${tx}" y="14" text-anchor="${side}">${name}</text>
  <text class="value" x="${tx}" y="29" text-anchor="${side}">${value}</text>`;
};

const labels = [
  label(k.iso(31, 7, 112), 'start', 'Android phone', 'GATT server + advertiser'),
  label(k.iso(79.5, 7, 5), 'start', 'Bluetooth LE', 'AES-256-GCM packets'),
  label(k.iso(135, 23, 94), 'start', 'Apple Watch', 'central · decrypts'),
].join('');

// ---------------------------------------------------------------------------
// SVG. Roles as CSS custom properties; accent marks only data-controlled parts.
// ---------------------------------------------------------------------------
const svg = `<svg xmlns="http://www.w3.org/2000/svg" class="iso" viewBox="0 0 ${WIDTH} ${height}" width="${WIDTH}" height="${height}" role="img" aria-labelledby="wr-title wr-desc">
  <title id="wr-title">How WatchRelay works</title>
  <desc id="wr-desc">Isometric drawing: an Android phone acting as a Bluetooth LE GATT server and advertiser sends encrypted notification chunks to a native watchOS app on an Apple Watch, which acts as the BLE central and shows the alert.</desc>
  <style>
    .iso {
      --iso-surface: #ffffff;
      --iso-ink: #111420;
      --iso-accent: #3554f0;
      --iso-top: var(--iso-surface);
      --iso-left: color-mix(in oklab, var(--iso-surface), var(--iso-ink) 3%);
      --iso-right: color-mix(in oklab, var(--iso-surface), var(--iso-ink) 7%);
      --iso-edge: color-mix(in oklab, var(--iso-surface), var(--iso-ink) 45%);
      --iso-etch: color-mix(in oklab, var(--iso-surface), var(--iso-ink) 20%);
      stroke-width: 1;
      stroke-linecap: round;
      stroke-linejoin: miter;
      font: 12px ui-sans-serif, system-ui, -apple-system, "Segoe UI", sans-serif;
    }
    @media (prefers-color-scheme: dark) {
      .iso {
        --iso-surface: #131722;
        --iso-ink: #e3e6f0;
        --iso-accent: #8fa5ff;
        --iso-top: #222a3c;
        --iso-left: #1c2232;
        --iso-right: #171c29;
        --iso-edge: #5f6a86;
        --iso-etch: #3c455c;
      }
    }
    .on, .alert-outline {
      --iso-top: color-mix(in oklab, var(--iso-surface), var(--iso-accent) 8%);
      --iso-left: color-mix(in oklab, var(--iso-surface), var(--iso-accent) 16%);
      --iso-right: color-mix(in oklab, var(--iso-surface), var(--iso-accent) 26%);
      --iso-edge: var(--iso-accent);
    }
    .top { fill: var(--iso-top); stroke: var(--iso-edge); }
    .left { fill: var(--iso-left); }
    .right { fill: var(--iso-right); }
    .edges { fill: none; stroke: var(--iso-edge); }
    .etch { fill: none; stroke: var(--iso-etch); }
    .etch-fill { fill: var(--iso-etch); stroke: none; }
    .alert-outline { fill: color-mix(in oklab, var(--iso-surface), var(--iso-accent) 10%); stroke: var(--iso-accent); }
    .alert-fill { fill: var(--iso-accent); stroke: none; opacity: 0.8; }
    .cable { fill: none; stroke: var(--iso-edge); stroke-dasharray: 3 3; }
    .leader { stroke: var(--iso-edge); }
    .anchor { fill: var(--iso-surface); stroke: var(--iso-edge); }
    .name { fill: color-mix(in oklab, var(--iso-surface), var(--iso-ink) 60%); font-size: 11px; }
    .value { fill: var(--iso-ink); font-size: 12px; font-weight: 600; }
  </style>
  <path class="cable" d="${link}"/>
  ${ordered.map(renderSolid).join('\n  ')}
${labels}
</svg>
`;

const out = process.argv[2];
if (out) {
  writeFileSync(out, svg);
  console.log(`wrote ${out} (${WIDTH}x${height})`);
} else {
  process.stdout.write(svg);
}
