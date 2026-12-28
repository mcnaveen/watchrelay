// WatchRelay social image (1200x630), drawn from world coordinates.
// The font is embedded, so the SVG renders the same on any machine.
//   node docs/diagrams/og.mjs docs/og.svg
//   chrome --headless --hide-scrollbars --window-size=1200,630 --screenshot=docs/og.png file://$PWD/docs/og.svg
import { readFileSync, writeFileSync } from 'node:fs';
import { createIso, depthSort, fit } from './isometric.js';

const [WIDTH, HEIGHT] = [1200, 630];
const font = readFileSync(
  new URL('../../app/src/main/res/font/schibsted_grotesk.ttf', import.meta.url),
).toString('base64');

// World units, about 1 mm: x lower right, y lower left, z up. Both devices lie flat.
const phone = { x: 0, y: 0, z: 0, w: 78, d: 160, h: 9, r: 11 };
const watch = { x: 172, y: 50, z: 0, w: 62, d: 72, h: 13, r: 18 };
const strapBack = { x: 180, y: -8, z: 2, w: 46, d: 64, h: 5, r: 6 };
const strapFront = { x: 180, y: 116, z: 2, w: 46, d: 64, h: 5, r: 6 };
const crown = { x: 234, y: 66, z: 4, w: 4, d: 11, h: 6, r: 1 };

// One solid card is one notification: read on the phone, in flight, shown on the watch.
const CARD = { w: 58, d: 30, h: 5, r: 6 };
const cardY = 71;
const inFlight = { ...CARD, x: 106, y: cardY, z: 36 };
const delivered = { ...CARD, w: 50, x: 178, y: cardY, z: 21 };

const solids = [
  { kind: 'phone', box: phone },
  { kind: 'strap', box: strapBack },
  { kind: 'watch', box: watch },
  { kind: 'strap', box: strapFront },
  { kind: 'crown', box: crown },
  { kind: 'card', box: inFlight },
  { kind: 'card', box: delivered },
];

const AREA = { x: 470, width: 706 };
const frame = fit(solids.map((s) => s.box), { width: AREA.width, pad: 4 });
const k = createIso({
  scale: frame.scale,
  origin: [frame.origin[0] + AREA.x, frame.origin[1] + (HEIGHT - frame.height) / 2],
});

const path = (cls, d) => `<path class="${cls}" d="${d}"/>`;
const pill = (cls, x, y, w, d, z) => path(cls, k.outline(x, y, w, d, Math.min(w, d) / 2, z));

/** Icon and two text lines, flat on the top of a card. */
const cardFace = (cls, { x, y, w }, z) =>
  path(cls, k.outline(x + 6, y + 8, 14, 14, 4, z)) +
  pill(cls, x + 25, y + 9, w - 38, 4, z) +
  pill(cls, x + 25, y + 17, w - 32, 4, z);

const details = {
  phone() {
    const z = phone.h;
    const idle = [106].map((y) => {
      const card = { x: 10, y, ...CARD };
      return path('etch', k.outline(10, y, CARD.w, CARD.d, CARD.r, z)) + cardFace('etch-fill', card, z);
    });
    const slot = path('slot', k.outline(10, cardY, CARD.w, CARD.d, CARD.r, z));
    return (
      path('etch', k.outline(4, 4, 70, 152, 8, z)) +
      path('etch-fill', k.ring('z', [39, 12, z], 2.5)) +
      pill('etch-fill', 21, 30, 36, 11, z) +
      pill('etch-fill', 29, 48, 20, 4, z) +
      slot +
      idle.join('') +
      pill('etch-fill', 27, 150, 24, 2.5, z)
    );
  },
  watch: () => path('etch', k.outline(176, 54, 54, 64, 14, watch.h)),
  strap: ({ y }) =>
    [0, 1, 2].map((i) => pill('etch', 200, y + (y < 0 ? 10 : 24) + i * 11, 6, 4, 7)).join(''),
  crown: () => '',
  card: (box) => cardFace('lit', box, box.z + box.h),
};

const render = ({ kind, box }) => {
  const s = k.slab(box, { frontEdge: !box.r });
  return `<g class="${kind}">${path('left', s.left)}${path('right', s.right)}${path('edges', s.edges)}${path('top', s.top)}${details[kind](box)}</g>`;
};

const linkY = cardY + CARD.d / 2;
const link = k.seg(k.iso(phone.w + 6, linkY, 0), k.iso(watch.x - 5, linkY, 0));

const svg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${WIDTH} ${HEIGHT}" width="${WIDTH}" height="${HEIGHT}" role="img" aria-label="WatchRelay. Android notifications on your Apple Watch.">
  <style>
    @font-face { font-family: Grotesk; src: url(data:font/ttf;base64,${font}); font-weight: 400 900; }
    svg {
      --surface: #121311; --ink: #ecede8; --grey: #9ea198; --accent: #5ccb86;
      --top: #282b26; --left: #1f221e; --right: #181a17; --edge: #8b8f85; --etch: #4a4e46;
      font-family: Grotesk, sans-serif; stroke-width: 2; stroke-linecap: round; stroke-linejoin: round;
    }
    .card {
      --top: color-mix(in oklab, var(--surface), var(--accent) 34%);
      --left: color-mix(in oklab, var(--surface), var(--accent) 24%);
      --right: color-mix(in oklab, var(--surface), var(--accent) 16%);
      --edge: var(--accent);
    }
    .top { fill: var(--top); stroke: var(--edge); }
    .left { fill: var(--left); }
    .right { fill: var(--right); }
    .edges { fill: none; stroke: var(--edge); }
    .etch { fill: none; stroke: var(--etch); }
    .etch-fill { fill: var(--etch); }
    .lit { fill: var(--accent); }
    .slot { fill: none; stroke: var(--accent); stroke-dasharray: 6 7; }
    .link { fill: none; stroke: var(--accent); stroke-dasharray: 0.1 10; stroke-width: 4; }
    .headline { fill: var(--ink); font-size: 68px; font-weight: 600; letter-spacing: -2px; }
    .small { font-size: 28px; }
  </style>
  <rect width="${WIDTH}" height="${HEIGHT}" fill="var(--surface)"/>
  ${path('link', link)}
  ${depthSort(solids, (s) => s.box).map(render).join('\n  ')}
  <text class="small" x="64" y="92" fill="var(--ink)" font-weight="600">WatchRelay</text>
  <text class="headline"><tspan x="64" y="396">Android</tspan><tspan x="64" y="468">notifications on</tspan><tspan x="64" y="540">your Apple Watch</tspan></text>
</svg>
`;

const out = process.argv[2];
if (!out) throw new Error('Usage: node docs/diagrams/og.mjs <out.svg>');
writeFileSync(out, svg);
