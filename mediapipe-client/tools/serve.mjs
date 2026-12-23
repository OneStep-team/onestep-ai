/** 측정 페이지를 이 PC에서만 여는 작은 서버: node tools/serve.mjs */
import { createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
import { extname, join, normalize, sep } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('..', import.meta.url));
const types = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript', '.mjs': 'text/javascript' };

createServer(async (req, res) => {
  const path = normalize(new URL(req.url, 'http://localhost').pathname);
  const type = types[extname(path)];
  const allowed = path.startsWith(`${sep}tools${sep}`) || path.startsWith(`${sep}src${sep}`);
  try {
    if (!type || !allowed) throw new Error('not served');
    const body = await readFile(join(root, path));
    res.writeHead(200, { 'Content-Type': type, 'Cache-Control': 'no-store' }).end(body);
  } catch {
    res.writeHead(404).end();
  }
}).listen(5190, '127.0.0.1', () => console.log('http://127.0.0.1:5190/tools/measure.html'));
