// The red ramp encodes *effective* sample position after blur and compositing.
// This is a repeatable Koma comparison, not the physical index of refraction.
const fs = require('node:fs')
const path = require('node:path')
const assert = require('node:assert/strict')
const dir = process.argv[2] || path.join(__dirname, '../docs/liquid-glass/dynamics')
const rows = [2, 4, 8, 25, 41, 45, 47]

function measure(platform, version) {
  const file = path.join(dir, platform + '-' + version + '.csv')
  const lines = fs.readFileSync(file, 'utf8').trim().split(/\r?\n/)
  assert.equal(lines.shift(), 'input,y,red')
  const values = new Map()
  for (const line of lines) {
    if (/^GLASS SAMPLED API \d+$/.test(line)) continue
    assert.match(line, /^[012],\d+,\d+$/)
    const [input, y, red] = line.split(',').map(Number)
    const key = input + ',' + y
    assert(rows.includes(y) && red <= 255 && !values.has(key), line)
    values.set(key, red)
  }
  assert.equal(values.size, 21)
  const sample = y => {
    const lo = values.get('0,' + y)
    const hi = values.get('1,' + y)
    const red = values.get('2,' + y)
    assert(hi - lo >= 32 && lo <= red && red <= hi, file + ' y=' + y)
    return 49 * (red - lo) / (hi - lo) - y
  }
  assert(Math.abs(sample(25)) < 1, 'unstable centre')
  assert(sample(2) > 0 && sample(47) < 0, 'inverted rim')
  const mean = (sample(2) - sample(47)) / 2
  console.log(platform, version, 'signed displacement:', rows.map(y=>sample(y).toFixed(2)).join(' '),
    'mean rim:', mean.toFixed(2))
  return mean
}
for (const platform of ['android','windows']) {
  const before = measure(platform, 'old')
  const after = measure(platform, 'new')
  assert(after > before && after < 11, 'check the lens profile for ' + platform)
}
