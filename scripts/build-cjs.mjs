import { readFileSync, readdirSync, unlinkSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

const cjsDir = 'dist/cjs';
for (const file of readdirSync(cjsDir)) {
  if (!file.endsWith('.js')) continue;
  const full = join(cjsDir, file);
  const src = readFileSync(full, 'utf8').replace(
    /require\("(\.\/[^"]+)\.js"\)/g,
    'require("$1.cjs")'
  );
  writeFileSync(full.replace(/\.js$/, '.cjs'), src, 'utf8');
  unlinkSync(full);
}
writeFileSync(join(cjsDir, 'package.json'), JSON.stringify({ type: 'commonjs' }, null, 2) + '\n');
