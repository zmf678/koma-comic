// Check measured plate centres, not a simulation of a shader or full-screen text.
const fs = require('node:fs');
const path = require('node:path');
const assert = require('node:assert/strict');

const presets = ['dock', 'search', 'reader', 'panel', 'translate', 'page'];
const modes = ['标准', '通透', '降低透明度'];
const rgb = hex => {
  assert.match(hex, /^#[0-9a-f]{6}$/i);
  return hex.slice(1).match(/../g).map(x => parseInt(x, 16));
};
function luminous(hex) {
  return rgb(hex).reduce((sum, c, i) => {
    const v = c / 255;
    const linear = v <= .04045 ? v / 12.92 : ((v + .055) / 1.055) ** 2.4;
    return sum + [.2126, .7152, .0722][i] * linear;
  }, .05);
}

function measure(file) {
  const lines = fs.readFileSync(file,'utf8').trim().split(/\r?\n/);
  assert.equal(lines.shift(), 'case,gray,center,ink,contrast');
  const rows = new Map();
  for (const line of lines) {
    if (/^GLASS SAMPLED API \d+$/.test(line)) continue;
    const [name, gray, bg, fg, contrast] = line.split(',');
    const key = name + '/' + gray;
    assert(!rows.has(key), key);
    assert.equal(fg, name.endsWith('-dark') ? '#E1EAF8' : '#151B26');
    const ratio = luminous(bg) / luminous(fg);
    const actual = Math.max(ratio, 1 / ratio);
    assert(Math.abs(actual - Number(contrast)) < .0051, line);
    assert(actual >= 4.5, line);
    rows.set(key, {bg, actual});
  }
  assert.equal(rows.size, 108);
  for (const [index, label] of modes.entries()) {
    let minimum = Infinity;
    for (const role of presets) for (const ink of ['light','dark']) {
      const key = index + '-' + role + '-' + ink;
      const values = [0,128,255].map(gray => {
        const row = rows.get(key + '/' + gray);
        assert(row, key + '/' + gray);
        minimum = Math.min(minimum, row.actual);
        return row.bg;
      });
      const unique = new Set(values).size;
      if (index === 2) assert.equal(unique, 1, key);
      else assert(unique > 1, key);
      if (index === 1) {
        const dry = gray => rows.get('0-' + role + '-' + ink + '/' + gray).bg;
        const range = (a,b) => Math.abs(luminous(a) - luminous(b));
        assert(range(values[0],values[2]) > range(dry(0),dry(255)), key);
      }
    }
    console.log(path.basename(file), label, '36', minimum.toFixed(2));
  }
  return rows;
}

const files = process.argv.length > 2 ? process.argv.slice(2) :
  ['android','windows'].map(p => path.join(__dirname, '../docs/liquid-glass/' + p + '-matrix.csv'));
const data = files.map(measure);
if (data.length === 2) {
  let delta = 0;
  for (const [key,{bg}] of data[0]) {
    if (key.startsWith('2-')) continue; // Native opaque palettes are intentionally independent.
    const other = rgb(data[1].get(key).bg);
    delta = Math.max(delta, ...rgb(bg).map((c,i) => Math.abs(c - other[i])));
  }
  console.log('两端透光样本最大单通道差值',delta);
}
