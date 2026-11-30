// Prints the CI matrix for the packages a change touches, plus their dependents.
// Usage: node .github/scripts/affected.mjs <base-sha|all> [head-sha]
// A change outside packages/ (root config, wrapper, workflows) selects every package.
import { execFileSync } from 'node:child_process';
import { appendFileSync } from 'node:fs';

const [base = 'all', head = 'HEAD'] = process.argv.slice(2);

// Dependencies come from the Gradle build: video and music depend on core as a project.
const PACKAGES = {
  core: { short: 'core', deps: [] },
  'video-player': { short: 'video', deps: ['core'] },
  'music-player': { short: 'music', deps: ['core'] },
};
const dirs = Object.keys(PACKAGES);

const reach = (d, seen = new Set()) => {
  for (const dep of PACKAGES[d].deps) {
    if (!seen.has(dep)) { seen.add(dep); reach(dep, seen); }
  }
  return seen;
};

let selected;
let reason;
if (base === 'all' || /^0+$/.test(base)) {
  selected = new Set(dirs);
  reason = 'no base: all packages';
} else {
  const files = execFileSync('git', ['diff', '--name-only', `${base}...${head}`], { encoding: 'utf8' })
    .split('\n').filter(Boolean);
  const outside = files.filter(f => !f.startsWith('packages/'));
  if (outside.length) {
    selected = new Set(dirs);
    reason = `root change (${outside[0]}): all packages`;
  } else {
    const touched = new Set(files.map(f => f.split('/')[1]).filter(d => dirs.includes(d)));
    selected = new Set(touched);
    for (const d of dirs) {
      if ([...reach(d)].some(dep => touched.has(dep))) selected.add(d);
    }
    reason = `touched: ${[...touched].join(', ') || 'none'}`;
  }
}

const include = dirs.filter(d => selected.has(d)).map(d => ({ short: PACKAGES[d].short, dir: d }));

console.error(`affected: ${reason} -> ${include.map(i => i.short).join(', ') || 'none'}`);
const matrix = JSON.stringify({ include });
console.log(matrix);
if (process.env.GITHUB_OUTPUT) {
  appendFileSync(process.env.GITHUB_OUTPUT, `matrix=${matrix}\nany=${include.length > 0}\n`);
}
