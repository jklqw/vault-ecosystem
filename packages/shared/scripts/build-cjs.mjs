import { execSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';

const root = path.resolve(import.meta.dirname, '..');
execSync('npx tsc -p tsconfig.cjs.json', { cwd: root, stdio: 'inherit' });

const cjsDir = path.join(root, 'dist', 'cjs');
function walk(dir) {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      walk(full);
    } else if (entry.name.endsWith('.js')) {
      let code = fs.readFileSync(full, 'utf8');
      code = code.replace(/require\("(\.[^"]+)\.js"\)/g, 'require("$1.cjs")');
      const target = full.slice(0, -3) + '.cjs';
      fs.writeFileSync(target, code);
      fs.unlinkSync(full);
    }
  }
}
walk(cjsDir);
fs.writeFileSync(path.join(cjsDir, 'package.json'), JSON.stringify({ type: 'commonjs' }, null, 2));
