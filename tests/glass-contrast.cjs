// Post-process *measured* center colors. Only the first strategy is rendered.
// Usage: node tests/glass-contrast.cjs [path/to/android.csv path/to/windows.csv]
const fs = require('node:fs');
const path = require('node:path');
const assert = require('node:assert/strict');

const ink = '#151B26', paper = '#FFFFFF', black = '#000000';
const rgb = hex => {
  assert.match(hex, /^#[0-9a-f]{6}$/i);
  return hex.slice(1).match(/../g).map(x => parseInt(x, 16));
};
function luminance(color) {
  const [r, g, b] = color.map(n => {
    const v = n / 255;
    return v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4;
  });
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}
function contrast(a, b) {
  const x = luminance(a) + 0.05, y = luminance(b) + 0.05;
  return Math.max(x, y) / Math.min(x, y);
}
function parse(file) {
  const rows = fs.readFileSync(file, 'utf8').replace(/^\uFEFF/, '').trim().split(/\r?\n/);
  assert.equal(rows.shift(), 'case,gray,center,ink,contrast');
  const groups = new Map();
  for (const line of rows) {
    if (/^GLASS SAMPLED API \d+$/.test(line)) continue;
    const [name, gray, bg, fg, reported] = line.split(',');
    assert(['search-light', 'search-dark', 'page', 'translate'].includes(name), line);
    assert(['0', '128', '255'].includes(gray), line);
    assert(Math.abs(contrast(rgb(bg), rgb(fg)) - Number(reported)) < 0.0051, line);
    if (!groups.has(name)) groups.set(name, { name, fg, samples: new Map() });
    const group = groups.get(name);
    assert.equal(group.fg, fg);
    assert(!group.samples.has(gray), line);
    group.samples.set(gray, rgb(bg));
  }
  assert.equal(groups.size, 4);
  for (const group of groups.values()) assert.equal(group.samples.size, 3);
  return [...groups.values()];
}

// One polarity per control. A local neutral fill sits between the plate and ink.
// Integer sRGB mixing here is an explicit approximation of a compositor.
function worst(patches, fg, fill, percent) {
  const target = rgb(fill);
  return Math.min(...patches.map(bg => contrast(rgb(fg),
    bg.map((v, i) => Math.round((v * (100 - percent) + target[i] * percent) / 100)))));
}
function policies({name, fg}, patches) {
  const best = amount => Math.max(worst(patches, ink, paper, amount),
                                  worst(patches, paper, black, amount));
  let amount = 0;
  while (amount < 100 && best(amount) < 5) amount += 5;
  return {
    original: worst(patches, fg, black, 0),
    fixed: worst(patches, fg, name === 'search-light' ? paper : black, 50),
    switchInk: best(0),
    localFill: best(amount),
    amount,
  };
}

const files = process.argv.length > 2 ? process.argv.slice(2) :
  ['android', 'windows'].map(os => path.join(__dirname, '..', 'docs', 'liquid-glass', os + '.csv'));
const cases = files.flatMap(parse);
// Stress case: assume the darkest and lightest outputs coexist under one label.
// No spatial blur, edge response, text shadow or time filtering is modeled here.
const uniform = cases.flatMap(c => [...c.samples.values()].map(p => policies(c, [p])));
const split = cases.map(c => policies(c, [c.samples.get('0'), c.samples.get('255')]));
for (const [name, set] of [['uniform', uniform], ['synthetic split', split]]) {
  console.log(name, set.length);
  for (const key of ['original', 'fixed', 'switchInk', 'localFill']) {
    const ratios = set.map(row => row[key]);
    console.log(key, 'minimum', Math.min(...ratios).toFixed(2),
      'below 4.5', ratios.filter(n => n < 4.5).length);
  }
  console.log('local fill range (%)', Math.min(...set.map(c => c.amount)), Math.max(...set.map(c => c.amount)));
}
