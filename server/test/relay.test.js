import test from 'node:test';
import assert from 'node:assert/strict';
import net from 'node:net';
import { once } from 'node:events';
import { readFile } from 'node:fs/promises';
import { performance } from 'node:perf_hooks';
import { WebSocket } from 'ws';
import { createRelayServer, DEFAULTS, VERSION } from '../src/relay.js';

const delay = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

// ------------------------------------------------------------------ helpers

class TestClient {
  constructor(url, options = {}) {
    this.messages = [];
    this.closed = null;
    this.waiters = new Set();
    this.binarySent = 0;
    this.ws = new WebSocket(url, { perMessageDeflate: false, ...options });
    this.ws.on('open', () => {
      // O app também usa TCP_NODELAY no socket cliente.
      try {
        this.ws._socket?.setNoDelay(true);
      } catch {
        /* ignore */
      }
    });
    this.ws.on('message', (data, isBinary) => {
      const at = performance.now();
      if (isBinary) {
        this.messages.push({ binary: true, data: Buffer.from(data), at });
      } else {
        const raw = data.toString('utf8');
        let json = null;
        try {
          json = JSON.parse(raw);
        } catch {
          /* raw inválido */
        }
        this.messages.push({ binary: false, json, raw, at });
      }
      this.#notify();
    });
    this.ws.on('close', (code, reason) => {
      this.closed = { code, reason: reason.toString(), at: performance.now() };
      this.#notify();
    });
    this.ws.on('error', () => {
      /* erros de socket são observados via close/erro JSON */
    });
  }

  #notify() {
    for (const fn of [...this.waiters]) fn();
  }

  open() {
    if (this.ws.readyState === WebSocket.OPEN) return Promise.resolve();
    if (this.ws.readyState === WebSocket.CLOSED) {
      return Promise.reject(new Error('socket já fechado'));
    }
    return new Promise((resolve, reject) => {
      const cleanup = () => {
        this.ws.off('open', onOpen);
        this.ws.off('error', onError);
        this.ws.off('close', onClose);
      };
      const onOpen = () => {
        cleanup();
        resolve();
      };
      const onError = (err) => {
        cleanup();
        reject(err);
      };
      const onClose = () => {
        cleanup();
        reject(new Error('socket fechou antes de abrir'));
      };
      this.ws.once('open', onOpen);
      this.ws.once('error', onError);
      this.ws.once('close', onClose);
    });
  }

  waitFor(check, label = 'condição', timeoutMs = 3000) {
    return new Promise((resolve, reject) => {
      let done = false;
      const run = () => {
        if (done) return;
        let value;
        try {
          value = check(this);
        } catch {
          value = undefined;
        }
        if (value !== undefined && value !== null && value !== false) {
          done = true;
          clearTimeout(timer);
          this.waiters.delete(run);
          resolve(value);
        }
      };
      const timer = setTimeout(() => {
        if (done) return;
        done = true;
        this.waiters.delete(run);
        reject(new Error(`timeout (${timeoutMs} ms) aguardando: ${label}`));
      }, timeoutMs);
      this.waiters.add(run);
      run();
    });
  }

  jsonMessages() {
    return this.messages.filter((m) => !m.binary).map((m) => m.json);
  }

  binaryMessages() {
    return this.messages.filter((m) => m.binary);
  }

  waitJson(predicate, label = 'mensagem JSON', timeoutMs = 3000) {
    return this.waitFor(
      (c) => c.jsonMessages().find((m) => m !== null && m !== undefined && predicate(m)),
      label,
      timeoutMs,
    );
  }

  waitBinaryCount(count, label = `>= ${count} quadros binários`, timeoutMs = 3000) {
    return this.waitFor((c) => {
      const list = c.binaryMessages();
      return list.length >= count ? list : null;
    }, label, timeoutMs);
  }

  waitClose(timeoutMs = 3000) {
    return this.waitFor((c) => c.closed, 'fechamento', timeoutMs);
  }

  sendRaw(data, options) {
    return new Promise((resolve, reject) => {
      if (this.ws.readyState !== WebSocket.OPEN) {
        reject(new Error('socket não está aberto'));
        return;
      }
      this.ws.send(data, options, (err) => (err ? reject(err) : resolve()));
    });
  }

  sendJson(obj) {
    return this.sendRaw(JSON.stringify(obj));
  }

  sendText(text) {
    return this.sendRaw(text);
  }

  sendBinary(buf) {
    this.binarySent += 1;
    return this.sendRaw(buf, { binary: true });
  }

  async close() {
    if (this.ws.readyState === WebSocket.OPEN) {
      try {
        this.ws.close();
      } catch {
        /* ignore */
      }
    }
    if (this.closed) return this.closed;
    return this.waitClose().catch(() => this.closed);
  }

  terminate() {
    try {
      this.ws.terminate();
    } catch {
      /* ignore */
    }
  }
}

async function startRelay(t, overrides = {}) {
  const relay = createRelayServer({ host: '127.0.0.1', port: 0, logger: null, keepEmptyRooms: false, ...overrides });
  const address = await relay.listen();
  const port = address.port;
  const clients = [];
  t.after(async () => {
    for (const c of clients) c.terminate();
    await relay.close();
  });

  function makeClient(path = '/ws') {
    const c = new TestClient(`ws://127.0.0.1:${port}${path}`);
    clients.push(c);
    return c;
  }

  return {
    relay,
    port,
    base: `http://127.0.0.1:${port}`,
    wsUrl: `ws://127.0.0.1:${port}/ws`,
    client: makeClient,
    async connect(path = '/ws') {
      const c = makeClient(path);
      await c.open();
      return c;
    },
  };
}

async function httpGet(base, path, init) {
  const res = await fetch(base + path, init);
  const text = await res.text();
  let json = null;
  try {
    json = JSON.parse(text);
  } catch {
    /* resposta não-JSON */
  }
  return { res, status: res.status, headers: res.headers, text, json };
}

function assertJsonHeaders(headers) {
  assert.equal(headers.get('content-type'), 'application/json; charset=utf-8');
  assert.equal(headers.get('cache-control'), 'no-store');
  assert.equal(headers.get('x-content-type-options'), 'nosniff');
  assert.equal(headers.get('access-control-allow-origin'), null);
}

async function waitForHealth(ctx, expected, timeoutMs = 2000) {
  const deadline = performance.now() + timeoutMs;
  let last = null;
  while (performance.now() < deadline) {
    last = (await httpGet(ctx.base, '/health')).json;
    if (last && last.rooms === expected.rooms && last.clients === expected.clients) return last;
    await delay(20);
  }
  assert.fail(
    `health não convergiu para ${JSON.stringify(expected)}; último: ${JSON.stringify(last)}`,
  );
}

async function helloOk(client, room, id, name) {
  await client.sendJson({ t: 'hello', v: 1, room, id, name });
  const msg = await client.waitJson((m) => m.t === 'welcome' || m.t === 'error', 'welcome');
  assert.equal(msg.t, 'welcome', `esperava welcome, recebeu ${JSON.stringify(msg)}`);
  assert.equal(msg.v, 1);
  assert.equal(msg.room, room);
  return msg;
}

async function expectError(client, code, closeCode = 1008) {
  const err = await client.waitJson((m) => m.t === 'error', `erro ${code}`);
  assert.equal(err.v, 1);
  assert.equal(err.code, code);
  assert.equal(typeof err.message, 'string');
  assert.ok(err.message.length > 0);
  const closed = await client.waitClose();
  assert.equal(closed.code, closeCode);
  return err;
}

function peersKey(peers) {
  return peers.map((p) => `${p.id}:${p.name}`).join('|');
}

// Espera a ÚLTIMA mensagem presence recebida ser exatamente `expected` e que
// pelo menos `minCount` mensagens presence já tenham chegado.
function waitPresence(client, expected, minCount = 1, timeoutMs = 3000) {
  const key = peersKey(expected);
  return client.waitFor(
    (c) => {
      const list = c.jsonMessages().filter((m) => m && m.t === 'presence');
      if (list.length < minCount) return null;
      const last = list[list.length - 1];
      // Lista online por padrão; o roster completo (offline) tem teste próprio.
      const onlinePeers = (last.peers || []).filter((p) => p.online !== false);
      return peersKey(onlinePeers) === key ? last : null;
    },
    `presence ${key} (>= ${minCount})`,
    timeoutMs,
  );
}

function makeAudioPacket({ senderId = 999, seq = 0, type = 0x01, length = 325, fill = 0x55 } = {}) {
  const buf = Buffer.alloc(length, fill);
  if (length >= 1) buf[0] = type;
  if (length >= 3) buf.writeUInt16BE(senderId, 1);
  if (length >= 5) buf.writeUInt16BE(seq, 3);
  for (let i = 5; i < length; i += 1) buf[i] = (seq * 7 + i) & 0xff;
  return buf;
}

function expectedRelayed(original, senderId) {
  const copy = Buffer.from(original);
  copy.writeUInt16BE(senderId, 1);
  return copy;
}

function expectUpgradeRejected(url, options) {
  return new Promise((resolve, reject) => {
    const ws = options ? new WebSocket(url, options) : new WebSocket(url);
    let settled = false;
    ws.on('unexpected-response', (req, res) => {
      let body = '';
      res.setEncoding('utf8');
      res.on('data', (chunk) => {
        body += chunk;
      });
      res.on('end', () => {
        if (settled) return;
        settled = true;
        ws.terminate();
        resolve({ status: res.statusCode, headers: res.headers, body });
      });
    });
    ws.on('open', () => {
      if (settled) return;
      settled = true;
      ws.terminate();
      reject(new Error('conexão aceita, mas deveria ser recusada'));
    });
    ws.on('error', (err) => {
      if (settled) return;
      settled = true;
      reject(err);
    });
  });
}

function pingTextOfSize(bytes) {
  const prefix = '{"t":"ping","p":"';
  const suffix = '"}';
  return prefix + 'x'.repeat(bytes - prefix.length - suffix.length) + suffix;
}

// -------------------------------------------------------------------- testes

test('metadados: versão, scripts, dependência única e padrões do contrato', async () => {
  const pkg = JSON.parse(await readFile(new URL('../package.json', import.meta.url), 'utf8'));
  assert.equal(pkg.name, 'radinho-relay');
  assert.equal(pkg.version, VERSION);
  assert.equal(pkg.version, '1.3.3');
  assert.equal(pkg.type, 'module');
  assert.equal(pkg.engines.node, '>=20');
  assert.deepEqual(pkg.scripts, { start: 'node src/index.js', test: 'node --test' });
  assert.deepEqual(Object.keys(pkg.dependencies), ['ws']);
  assert.equal(pkg.devDependencies, undefined);
  assert.equal(DEFAULTS.host, '0.0.0.0');
  assert.equal(DEFAULTS.port, 8080);
  assert.equal(DEFAULTS.helloTimeoutMs, 5000);
  // Contrato atualizado (PROTOCOLO.md seções 4 e 6): floor 350 ms, busy 250 ms.
  assert.equal(DEFAULTS.floorMs, 350);
  assert.equal(DEFAULTS.busyThrottleMs, 250);
  // Limites globais antiabuso expostos nos defaults.
  assert.equal(DEFAULTS.maxConnections, 500);
  assert.equal(DEFAULTS.maxRooms, 500);
  assert.equal(DEFAULTS.maxPendingHellos, 100);
});

test('HTTP: /health, / e 404 em JSON com cabeçalhos básicos (sem CORS)', async (t) => {
  const ctx = await startRelay(t);

  const health = await httpGet(ctx.base, '/health');
  assert.equal(health.status, 200);
  assertJsonHeaders(health.headers);
  assert.equal(health.res.headers.get('access-control-allow-methods'), null);
  assert.deepEqual(health.json, {
    ok: true,
    service: 'radinho-relay',
    version: '1.3.3',
    rooms: 0,
    clients: 0,
  });

  const root = await httpGet(ctx.base, '/');
  assert.equal(root.status, 200);
  assertJsonHeaders(root.headers);
  assert.equal(root.json.name, 'radinho-relay');
  assert.equal(root.json.version, '1.3.3');
  assert.ok(root.json.endpoints && typeof root.json.endpoints === 'object');
  assert.ok(!root.text.includes('<'), 'GET / não deve devolver HTML');
  assert.equal(root.text.trimStart()[0], '{');

  const missing = await httpGet(ctx.base, '/nao-existe');
  assert.equal(missing.status, 404);
  assertJsonHeaders(missing.headers);
  assert.equal(missing.json.t, 'error');
  assert.equal(missing.json.code, 'not_found');

  const post = await httpGet(ctx.base, '/health', { method: 'POST' });
  assert.equal(post.status, 405);
  assertJsonHeaders(post.headers);
  assert.equal(post.json.code, 'method_not_allowed');

  const deep = await httpGet(ctx.base, '/ws');
  assert.equal(deep.status, 404);
  assertJsonHeaders(deep.headers);

  // Query string não atrapalha as rotas conhecidas; caminho com // não vira rota.
  const withQuery = await httpGet(ctx.base, '/health?x=1');
  assert.equal(withQuery.status, 200);
  assert.equal(withQuery.json.ok, true);
  const weird = await httpGet(ctx.base, '//health');
  assert.equal(weird.status, 404);
  assert.equal(weird.json.code, 'not_found');
});

test('WebSocket: upgrade fora de /ws é recusado (404 JSON) e não cria conexão', async (t) => {
  const ctx = await startRelay(t);
  for (const path of ['/', '/outro', '/ws/', '/health']) {
    const rejected = await expectUpgradeRejected(`ws://127.0.0.1:${ctx.port}${path}`);
    assert.equal(rejected.status, 404, `caminho ${path}`);
    assert.equal(rejected.headers['content-type'], 'application/json; charset=utf-8');
    assert.equal(rejected.headers['cache-control'], 'no-store');
    assert.equal(rejected.headers['x-content-type-options'], 'nosniff');
    const json = JSON.parse(rejected.body);
    assert.equal(json.t, 'error');
    assert.equal(json.code, 'not_found');
  }
  const health = await httpGet(ctx.base, '/health');
  assert.equal(health.json.rooms, 0);
  assert.equal(health.json.clients, 0);
});

test('Origin: upgrade com Origin não vazio é recusado com 403 forbidden_origin; sem Origin funciona', async (t) => {
  const ctx = await startRelay(t);
  const attempts = [
    { origin: 'https://evil.example' },
    { headers: { Origin: 'https://evil.example' } },
    { origin: 'http://localhost:3000' },
    { headers: { Origin: 'null' } },
  ];
  for (const options of attempts) {
    const rejected = await expectUpgradeRejected(ctx.wsUrl, options);
    assert.equal(rejected.status, 403);
    assert.equal(rejected.headers['content-type'], 'application/json; charset=utf-8');
    assert.equal(rejected.headers['cache-control'], 'no-store');
    assert.equal(rejected.headers['x-content-type-options'], 'nosniff');
    const json = JSON.parse(rejected.body);
    assert.equal(json.t, 'error');
    assert.equal(json.v, 1);
    assert.equal(json.code, 'forbidden_origin');
    assert.equal(typeof json.message, 'string');
    assert.ok(json.message.length > 0);
  }
  let health = await httpGet(ctx.base, '/health');
  assert.equal(health.json.rooms, 0);
  assert.equal(health.json.clients, 0);
  assert.equal(ctx.relay.stats().upgradesRejected, attempts.length);

  // Origin vazio é tratado como ausente (não recusado).
  const emptyOrigin = new TestClient(ctx.wsUrl, { headers: { Origin: '' } });
  t.after(() => emptyOrigin.terminate());
  await emptyOrigin.open();
  await helloOk(emptyOrigin, '505050', 1, 'Ana');
  await waitPresence(emptyOrigin, [{ id: 1, name: 'Ana' }], 1);

  // Cliente sem Origin (app nativo/OkHttp) continua funcionando normalmente.
  const normal = await ctx.connect();
  await helloOk(normal, '505050', 2, 'Bia');
  const expected = [
    { id: 1, name: 'Ana' },
    { id: 2, name: 'Bia' },
  ];
  await waitPresence(normal, expected, 1);
  await waitPresence(emptyOrigin, expected, 2);
  health = await httpGet(ctx.base, '/health');
  assert.equal(health.json.rooms, 1);
  assert.equal(health.json.clients, 2);
});

test('sem compressão: servidor não negocia permessage-deflate mesmo se o cliente oferece', async (t) => {
  const ctx = await startRelay(t);
  // O cliente ws, por padrão, oferece permessage-deflate no handshake.
  const ws = new WebSocket(ctx.wsUrl);
  t.after(() => {
    try {
      ws.terminate();
    } catch {
      /* ignore */
    }
  });
  await once(ws, 'open');
  assert.equal(ws.extensions, '', 'servidor não deve negociar compressão');

  const messages = [];
  let resolveTwo;
  const gotTwo = new Promise((resolve) => {
    resolveTwo = resolve;
  });
  ws.on('message', (data, isBinary) => {
    if (!isBinary) messages.push(JSON.parse(data.toString('utf8')));
    if (messages.length >= 2) resolveTwo();
  });
  ws.send(JSON.stringify({ t: 'hello', v: 1, room: '262626', id: 1, name: 'Ana' }));
  await gotTwo;
  assert.deepEqual(
    messages.map((m) => m.t),
    ['welcome', 'presence'],
  );
});

test('hello → welcome → presence (ordem), /health e ping/pong JSON', async (t) => {
  const ctx = await startRelay(t);
  const a = await ctx.connect();
  await a.sendJson({ t: 'hello', v: 1, room: '123456', id: 1234, name: 'Ana' });

  const welcome = await a.waitJson((m) => m.t === 'welcome');
  assert.deepEqual(welcome, { t: 'welcome', v: 1, id: 1234, room: '123456' });
  const presence = await a.waitJson((m) => m.t === 'presence');
  assert.deepEqual(presence, { t: 'presence', v: 1, peers: [{ id: 1234, name: 'Ana' }], owner: 1234 });
  // welcome deve vir antes de presence, sem mensagens extras.
  assert.deepEqual(
    a.jsonMessages().map((m) => m.t),
    ['welcome', 'presence'],
  );
  assert.equal(a.binaryMessages().length, 0);

  const health = await httpGet(ctx.base, '/health');
  assert.deepEqual(health.json, {
    ok: true,
    service: 'radinho-relay',
    version: '1.3.3',
    rooms: 1,
    clients: 1,
  });

  await a.sendJson({ t: 'ping' });
  const pong = await a.waitJson((m) => m.t === 'pong');
  assert.deepEqual(pong, { t: 'pong', v: 1 });
});

test('dois clientes: presence completa e estável, atualizada na saída', async (t) => {
  const ctx = await startRelay(t);
  const a = await ctx.connect();
  const b = await ctx.connect();
  const wa = await helloOk(a, '123456', 100, 'Ana');
  assert.equal(wa.id, 100);
  await waitPresence(a, [{ id: 100, name: 'Ana' }], 1);

  const wb = await helloOk(b, '123456', 200, 'Bia');
  assert.equal(wb.id, 200);

  const expected = [
    { id: 100, name: 'Ana' },
    { id: 200, name: 'Bia' },
  ];
  // A recebe presence #2 com os dois, na ordem de entrada.
  const pa = await waitPresence(a, expected, 2);
  assert.deepEqual(pa, { t: 'presence', v: 1, peers: expected, owner: 100 });
  // B recebe welcome e depois presence com todos (incluindo ele mesmo).
  const pb = await waitPresence(b, expected, 1);
  assert.deepEqual(pb, { t: 'presence', v: 1, peers: expected, owner: 100 });
  assert.deepEqual(
    b.jsonMessages().map((m) => m.t),
    ['welcome', 'presence'],
  );

  let health = await httpGet(ctx.base, '/health');
  assert.equal(health.json.rooms, 1);
  assert.equal(health.json.clients, 2);

  await b.close();
  const paAfter = await waitPresence(a, [{ id: 100, name: 'Ana' }], 3);
  assert.deepEqual(paAfter.peers, [{ id: 100, name: 'Ana' }]);

  health = await httpGet(ctx.base, '/health');
  assert.equal(health.json.rooms, 1);
  assert.equal(health.json.clients, 1);
});

test('áudio: relay imediato com senderId sobrescrito, 325 B preservados e sem eco', async (t) => {
  const ctx = await startRelay(t);
  const a = await ctx.connect();
  const b = await ctx.connect();
  await helloOk(a, '111111', 100, 'Ana');
  await helloOk(b, '111111', 200, 'Bia');
  const expectedPeers = [
    { id: 100, name: 'Ana' },
    { id: 200, name: 'Bia' },
  ];
  await waitPresence(a, expectedPeers, 2);
  await waitPresence(b, expectedPeers, 1);

  // A tenta se passar por outro id (999); o servidor deve sobrescrever com 100.
  const p1 = makeAudioPacket({ senderId: 999, seq: 7 });
  await a.sendBinary(p1);
  const received = await b.waitBinaryCount(1);
  const r1 = received[0].data;
  assert.equal(r1.length, 325);
  assert.equal(r1[0], 0x01);
  assert.equal(r1.readUInt16BE(1), 100);
  assert.equal(r1.readUInt16BE(3), 7);
  assert.deepEqual(r1, expectedRelayed(p1, 100));

  // Sem eco para A.
  await delay(60);
  assert.equal(a.binaryMessages().length, 0);

  // Floor expira após 350 ms; então B fala e A recebe com o id 200 de B.
  await delay(400);
  const p2 = makeAudioPacket({ senderId: 999, seq: 8 });
  await b.sendBinary(p2);
  const receivedByA = await a.waitBinaryCount(1);
  const r2 = receivedByA[0].data;
  assert.equal(r2.readUInt16BE(1), 200);
  assert.deepEqual(r2, expectedRelayed(p2, 200));
  await delay(60);
  assert.equal(b.binaryMessages().length, 1, 'B só deve ter o áudio de A, nunca o próprio');
  assert.equal(a.binaryMessages().length, 1, 'A não deve receber eco do próprio áudio');
});

test('isolamento: salas diferentes não compartilham presença, áudio nem floor', async (t) => {
  const ctx = await startRelay(t);
  const a = await ctx.connect();
  const b = await ctx.connect();
  const c = await ctx.connect();
  await helloOk(a, '111111', 1, 'Ana');
  await helloOk(b, '111111', 2, 'Bia');
  await helloOk(c, '222222', 3, 'Caio');
  await waitPresence(a, [{ id: 1, name: 'Ana' }, { id: 2, name: 'Bia' }], 2);
  await waitPresence(b, [{ id: 1, name: 'Ana' }, { id: 2, name: 'Bia' }], 1);
  await waitPresence(c, [{ id: 3, name: 'Caio' }], 1);

  const health = await httpGet(ctx.base, '/health');
  assert.equal(health.json.rooms, 2);
  assert.equal(health.json.clients, 3);

  // A fala na sala 111111: só B recebe.
  const pA = makeAudioPacket({ senderId: 555, seq: 0 });
  await a.sendBinary(pA);
  const [gotB] = await b.waitBinaryCount(1);
  assert.deepEqual(gotB.data, expectedRelayed(pA, 1));

  // C fala na sala 222222: ninguém da sala 111111 recebe; C não é afetado pelo floor de A.
  const pC = makeAudioPacket({ senderId: 555, seq: 0 });
  await c.sendBinary(pC);
  // B tenta falar na sala 111111 enquanto A detém o floor → busy (floor é por sala).
  await b.sendBinary(makeAudioPacket({ seq: 1 }));
  await b.waitJson((m) => m.t === 'busy', 'busy de B');

  await delay(80);
  assert.equal(a.binaryMessages().length, 0);
  assert.equal(b.binaryMessages().length, 1);
  assert.equal(c.binaryMessages().length, 0);
  assert.equal(
    c.jsonMessages().some((m) => m && m.t === 'busy'),
    false,
    'C não deve receber busy por causa do floor de outra sala',
  );
  // B continua na sala; presença de C nunca chegou a A/B.
  assert.equal(
    a.jsonMessages().filter((m) => m && m.t === 'presence').length,
    2,
  );
  assert.equal(
    b.jsonMessages().filter((m) => m && m.t === 'busy').length,
    1,
  );
});

test('áudio direto: dm envia 0x03 só ao destino; dm 0 volta ao broadcast', async (t) => {
  const ctx = await startRelay(t);
  const a = await ctx.connect();
  const b = await ctx.connect();
  const c = await ctx.connect();
  await helloOk(a, '313131', 1, 'Ana');
  await helloOk(b, '313131', 2, 'Bia');
  await helloOk(c, '313131', 3, 'Caio');
  const peers = [
    { id: 1, name: 'Ana' },
    { id: 2, name: 'Bia' },
    { id: 3, name: 'Caio' },
  ];
  await waitPresence(a, peers, 3);
  await waitPresence(b, peers, 2);
  await waitPresence(c, peers, 1);

  const before = ctx.relay.stats();
  await a.sendJson({ t: 'dm', v: 1, to: 2 });
  const pDirect = makeAudioPacket({ senderId: 999, seq: 11, type: 0x03 });
  await a.sendBinary(pDirect);
  const [gotB] = await b.waitBinaryCount(1, 'B recebe áudio direto');
  assert.equal(gotB.data.length, 325);
  assert.equal(gotB.data[0], 0x03);
  assert.equal(gotB.data.readUInt16BE(1), 1);
  assert.deepEqual(gotB.data, expectedRelayed(pDirect, 1));

  await delay(100);
  assert.equal(a.binaryMessages().length, 0, 'sem eco para A');
  assert.equal(c.binaryMessages().length, 0, 'C não pode receber áudio privado');
  const after = ctx.relay.stats();
  assert.equal(after.audioDirectFramesAccepted, before.audioDirectFramesAccepted + 1);
  assert.equal(after.audioFramesAccepted, before.audioFramesAccepted);

  // dm 0 limpa o destino: o próximo quadro 0x01 é broadcast normal.
  await a.sendJson({ t: 'dm', v: 1, to: 0 });
  const pBroadcast = makeAudioPacket({ senderId: 999, seq: 12, type: 0x01 });
  await a.sendBinary(pBroadcast);
  const gotBList = await b.waitBinaryCount(2, 'B recebe broadcast');
  const gotB2 = gotBList[1];
  const [gotC] = await c.waitBinaryCount(1, 'C recebe broadcast');
  assert.equal(gotB2.data[0], 0x01);
  assert.equal(gotC.data[0], 0x01);
  assert.deepEqual(gotB2.data, expectedRelayed(pBroadcast, 1));
  assert.deepEqual(gotC.data, expectedRelayed(pBroadcast, 1));
});

test('áudio direto fail-closed: sem dm ou dm inválido/inexistente/self descarta 0x03', async (t) => {
  const ctx = await startRelay(t);
  const a = await ctx.connect();
  const b = await ctx.connect();
  const c = await ctx.connect();
  await helloOk(a, '323232', 1, 'Ana');
  await helloOk(b, '323232', 2, 'Bia');
  await helloOk(c, '323232', 3, 'Caio');
  const peers = [
    { id: 1, name: 'Ana' },
    { id: 2, name: 'Bia' },
    { id: 3, name: 'Caio' },
  ];
  await waitPresence(a, peers, 3);
  await waitPresence(b, peers, 2);
  await waitPresence(c, peers, 1);

  const before = ctx.relay.stats();
  // Sem dm definido.
  await a.sendBinary(makeAudioPacket({ seq: 1, type: 0x03 }));
  const invalidDms = [
    { t: 'dm', v: 2, to: 2 },
    { t: 'dm', v: 1, to: -1 },
    { t: 'dm', v: 1, to: 70000 },
    { t: 'dm', v: 1, to: 1 },
    { t: 'dm', v: 1, to: 999 },
    { t: 'dm', v: 1, to: '2' },
  ];
  for (const [i, dm] of invalidDms.entries()) {
    await a.sendJson(dm);
    await a.sendBinary(makeAudioPacket({ seq: 10 + i, type: 0x03 }));
  }
  await delay(150);
  assert.equal(a.binaryMessages().length, 0);
  assert.equal(b.binaryMessages().length, 0);
  assert.equal(c.binaryMessages().length, 0);
  assert.equal(ctx.relay.stats().audioDirectFramesAccepted, before.audioDirectFramesAccepted);
  assert.equal(ctx.relay.stats().audioFramesAccepted, before.audioFramesAccepted);

  // Novo dm válido volta a funcionar (não ficou preso ao último inválido).
  await a.sendJson({ t: 'dm', v: 1, to: 3 });
  const p = makeAudioPacket({ seq: 99, type: 0x03 });
  await a.sendBinary(p);
  const [gotC] = await c.waitBinaryCount(1, 'C recebe após dm válido');
  assert.deepEqual(gotC.data, expectedRelayed(p, 1));
  await delay(80);
  assert.equal(b.binaryMessages().length, 0, 'B não recebe dm de C');
});

test('áudio direto: dm não cruza sala, some quando destino sai e aceita novo destino', async (t) => {
  const ctx = await startRelay(t);
  const a = await ctx.connect();
  const b = await ctx.connect();
  const c = await ctx.connect();
  const d = await ctx.connect();
  await helloOk(a, '333333', 1, 'Ana');
  await helloOk(b, '333333', 2, 'Bia');
  await helloOk(c, '333333', 3, 'Caio');
  await helloOk(d, '343434', 4, 'Dora');
  await waitPresence(a, [{ id: 1, name: 'Ana' }, { id: 2, name: 'Bia' }, { id: 3, name: 'Caio' }], 3);
  await waitPresence(b, [{ id: 1, name: 'Ana' }, { id: 2, name: 'Bia' }, { id: 3, name: 'Caio' }], 2);
  await waitPresence(c, [{ id: 1, name: 'Ana' }, { id: 2, name: 'Bia' }, { id: 3, name: 'Caio' }], 1);
  await waitPresence(d, [{ id: 4, name: 'Dora' }], 1);

  // Destino de outra sala é inválido: 0x03 é descartado, nunca vira broadcast para B/C.
  await a.sendJson({ t: 'dm', v: 1, to: 4 });
  await a.sendBinary(makeAudioPacket({ seq: 1, type: 0x03 }));
  await delay(120);
  assert.equal(b.binaryMessages().length, 0);
  assert.equal(c.binaryMessages().length, 0);
  assert.equal(d.binaryMessages().length, 0);

  // Destino válido B; depois B sai, dm é limpo e 0x03 seguinte é descartado.
  await a.sendJson({ t: 'dm', v: 1, to: 2 });
  const pOk = makeAudioPacket({ seq: 2, type: 0x03 });
  await a.sendBinary(pOk);
  const [gotB] = await b.waitBinaryCount(1, 'B recebe dm');
  assert.deepEqual(gotB.data, expectedRelayed(pOk, 1));
  await b.close();
  await waitPresence(a, [{ id: 1, name: 'Ana' }, { id: 3, name: 'Caio' }], 4);

  const countC = c.binaryMessages().length;
  await a.sendBinary(makeAudioPacket({ seq: 3, type: 0x03 }));
  await delay(120);
  assert.equal(c.binaryMessages().length, countC, 'após B sair, 0x03 não pode cair em C');

  // Novo dm para C volta a funcionar.
  await a.sendJson({ t: 'dm', v: 1, to: 3 });
  const pC = makeAudioPacket({ seq: 4, type: 0x03 });
  await a.sendBinary(pC);
  const gotC = await c.waitBinaryCount(countC + 1, 'C recebe novo dm');
  assert.deepEqual(gotC[gotC.length - 1].data, expectedRelayed(pC, 1));
});

test('sala cheia: 16 participantes; o 17º recebe room_full (1008) e não entra', async (t) => {
  const ctx = await startRelay(t);
  const clients = [];
  const expectedPeers = [];
  for (let i = 1; i <= 16; i += 1) {
    const c = await ctx.connect();
    clients.push(c);
    const w = await helloOk(c, '444444', i, `P${i}`);
    assert.equal(w.id, i);
    expectedPeers.push({ id: i, name: `P${i}` });
  }
  // Ordem estável de entrada para o primeiro e o último.
  await waitPresence(clients[0], expectedPeers, 16);
  await waitPresence(clients[15], expectedPeers, 1);

  const extra = await ctx.connect();
  await extra.sendJson({ t: 'hello', v: 1, room: '444444', id: 99, name: 'Extra' });
  const err = await expectError(extra, 'room_full', 1008);
  assert.equal(err.message.length > 0, true);
  assert.equal(
    extra.jsonMessages().some((m) => m.t === 'welcome'),
    false,
  );

  // Nenhum novo presence para os que já estavam na sala.
  await delay(80);
  assert.equal(
    clients[0].jsonMessages().filter((m) => m && m.t === 'presence').length,
    16,
  );
  const health = await httpGet(ctx.base, '/health');
  assert.equal(health.json.rooms, 1);
  assert.equal(health.json.clients, 16);
  // Os 16 seguem funcionando: último fala e o primeiro recebe.
  const p = makeAudioPacket({ seq: 1 });
  await clients[15].sendBinary(p);
  const [got] = await clients[0].waitBinaryCount(1);
  assert.deepEqual(got.data, expectedRelayed(p, 16));
  // O 17º não consegue nem falar (já fechado).
  assert.equal(extra.closed.code, 1008);
});

test('sala inválida: bad_room (1008) e nenhuma sala é criada', async (t) => {
  const ctx = await startRelay(t);
  const invalidRooms = ['12345', '1234567', 'abcdef', '12345a', ' 123456', '123 456', 123456, null, ['123456'], ''];
  for (const room of invalidRooms) {
    const c = await ctx.connect();
    await c.sendJson({ t: 'hello', v: 1, room, id: 1, name: 'Ana' });
    await expectError(c, 'bad_room', 1008);
  }
  // room ausente
  const missing = await ctx.connect();
  await missing.sendJson({ t: 'hello', v: 1, id: 1, name: 'Ana' });
  await expectError(missing, 'bad_room', 1008);

  const health = await httpGet(ctx.base, '/health');
  assert.equal(health.json.rooms, 0);
  assert.equal(health.json.clients, 0);
});

test('limites globais: opções maxConnections/maxRooms/maxPendingHellos exigem inteiros positivos', () => {
  for (const option of ['maxConnections', 'maxRooms', 'maxPendingHellos']) {
    for (const bad of [0, -1, 1.5, '2', NaN, Infinity, true]) {
      assert.throws(
        () => createRelayServer({ [option]: bad, logger: null }),
        TypeError,
        `${option}=${String(bad)} deveria lançar TypeError`,
      );
    }
    // Inteiro positivo explícito é aceito.
    assert.doesNotThrow(() => createRelayServer({ [option]: 1, logger: null }));
  }
});

test('maxConnections=2: upgrade recusado com 503 server_busy (inclui pré-hello) e liberado ao fechar', async (t) => {
  const ctx = await startRelay(t, { maxConnections: 2 });
  const a = await ctx.connect(); // pré-hello (conta como conexão aberta)
  const b = await ctx.connect(); // pré-hello
  assert.equal(ctx.relay.stats().clients, 2);

  let rejected = await expectUpgradeRejected(ctx.wsUrl);
  assert.equal(rejected.status, 503);
  assert.equal(rejected.headers['content-type'], 'application/json; charset=utf-8');
  assert.equal(rejected.headers['cache-control'], 'no-store');
  let json = JSON.parse(rejected.body);
  assert.equal(json.t, 'error');
  assert.equal(json.v, 1);
  assert.equal(json.code, 'server_busy');
  assert.equal(typeof json.message, 'string');
  assert.equal(ctx.relay.stats().upgradesRejected, 1);

  // Mesmo depois de A entrar na sala, o total de conexões abertas continua 2.
  await helloOk(a, '606060', 1, 'Ana');
  rejected = await expectUpgradeRejected(ctx.wsUrl);
  assert.equal(rejected.status, 503);
  assert.equal(JSON.parse(rejected.body).code, 'server_busy');
  assert.equal(ctx.relay.stats().upgradesRejected, 2);
  let health = await httpGet(ctx.base, '/health');
  assert.equal(health.json.rooms, 1);
  assert.equal(health.json.clients, 2);

  // B (pré-hello) fecha → libera uma vaga.
  await b.close();
  await waitForHealth(ctx, { rooms: 1, clients: 1 });
  const c = await ctx.connect();
  await helloOk(c, '606060', 2, 'Bia');
  rejected = await expectUpgradeRejected(ctx.wsUrl);
  assert.equal(rejected.status, 503);
  assert.equal(ctx.relay.stats().upgradesRejected, 3);

  // A fecha → libera outra vaga; D entra na sala existente.
  await a.close();
  await waitForHealth(ctx, { rooms: 1, clients: 1 });
  const d = await ctx.connect();
  await helloOk(d, '606060', 3, 'Caio');
  const pres = await waitPresence(
    d,
    [
      { id: 2, name: 'Bia' },
      { id: 3, name: 'Caio' },
    ],
    1,
  );
  assert.equal(pres.peers.filter((x) => x.online !== false).length, 2);
  health = await httpGet(ctx.base, '/health');
  assert.equal(health.json.rooms, 1);
  assert.equal(health.json.clients, 2);
});

test('maxPendingHellos=1: limita conexões sem hello com 503 server_busy e libera ao entrar/sair', async (t) => {
  const ctx = await startRelay(t, { maxPendingHellos: 1 });
  const a = await ctx.connect(); // pendente = 1
  let rejected = await expectUpgradeRejected(ctx.wsUrl);
  assert.equal(rejected.status, 503);
  assert.equal(JSON.parse(rejected.body).code, 'server_busy');
  assert.equal(ctx.relay.stats().upgradesRejected, 1);

  // A envia hello: deixa de ser pendente e libera o slot de pré-hello.
  await helloOk(a, '616161', 1, 'Ana');
  const c = await ctx.connect(); // pendente = 1 de novo
  rejected = await expectUpgradeRejected(ctx.wsUrl);
  assert.equal(rejected.status, 503);
  assert.equal(JSON.parse(rejected.body).code, 'server_busy');
  assert.equal(ctx.relay.stats().upgradesRejected, 2);

  // C fecha sem enviar hello → pendente volta a 0.
  c.terminate();
  await c.waitClose();
  await waitForHealth(ctx, { rooms: 1, clients: 1 });
  const d = await ctx.connect();
  await helloOk(d, '616161', 2, 'Bia');
  await waitPresence(
    d,
    [
      { id: 1, name: 'Ana' },
      { id: 2, name: 'Bia' },
    ],
    1,
  );
  await waitForHealth(ctx, { rooms: 1, clients: 2 });
  assert.equal(ctx.relay.stats().upgradesRejected, 2);
});

test('maxRooms=1: sala nova falha com server_busy (1008); sala existente aceita e vaga é liberada', async (t) => {
  const ctx = await startRelay(t, { maxRooms: 1, emptyRoomTtlMs: 0 });
  const a = await ctx.connect();
  await helloOk(a, '626262', 1, 'Ana');
  await waitPresence(a, [{ id: 1, name: 'Ana' }], 1);

  // Sala nova com limite atingido → erro server_busy, fechamento 1008.
  const b = await ctx.connect();
  await b.sendJson({ t: 'hello', v: 1, room: '636363', id: 2, name: 'Bia' });
  const err = await expectError(b, 'server_busy', 1008);
  assert.equal(err.message, 'Servidor lotado; tente novamente');
  assert.equal(
    b.jsonMessages().some((m) => m.t === 'welcome'),
    false,
  );
  await waitForHealth(ctx, { rooms: 1, clients: 1 });

  // Sala existente continua aceitando até 8.
  const c = await ctx.connect();
  const wc = await helloOk(c, '626262', 2, 'Caio');
  assert.equal(wc.id, 2);
  const expected = [
    { id: 1, name: 'Ana' },
    { id: 2, name: 'Caio' },
  ];
  await waitPresence(a, expected, 2);
  await waitPresence(c, expected, 1);
  await waitForHealth(ctx, { rooms: 1, clients: 2 });

  // Todos saem → sala vazia é removida → nova sala volta a ser aceita.
  await a.close();
  await c.close();
  await waitForHealth(ctx, { rooms: 0, clients: 0 });
  const d = await ctx.connect();
  const wd = await helloOk(d, '636363', 3, 'Dora');
  assert.equal(wd.id, 3);
  await waitPresence(d, [{ id: 3, name: 'Dora' }], 1);
  await waitForHealth(ctx, { rooms: 1, clients: 1 });
});

test('hello inválido: bad_hello (1008) para JSON inválido, não-hello, versão errada e array', async (t) => {
  const ctx = await startRelay(t);

  const cases = [
    { type: 'json', value: { t: 'ping' } },
    { type: 'json', value: { t: 'hello', v: 2, room: '123456', id: 1, name: 'Ana' } },
    { type: 'json', value: { t: 'hello', room: '123456', id: 1, name: 'Ana' } },
    { type: 'json', value: [1, 2, 3] },
    { type: 'json', value: null },
    { type: 'json', value: 'hello' },
    { type: 'text', value: '{quebrado' },
    { type: 'text', value: 'hello' },
    { type: 'text', value: '' },
  ];
  for (const c of cases) {
    const client = await ctx.connect();
    if (c.type === 'json') await client.sendJson(c.value);
    else await client.sendText(c.value);
    await expectError(client, 'bad_hello', 1008);
  }

  const health = await httpGet(ctx.base, '/health');
  assert.equal(health.json.rooms, 0);
  assert.equal(health.json.clients, 0);
});

test('binário antes do hello é rejeitado com bad_hello (1008)', async (t) => {
  const ctx = await startRelay(t);
  const c = await ctx.connect();
  await c.sendBinary(makeAudioPacket({ seq: 0 }));
  await expectError(c, 'bad_hello', 1008);
  const health = await httpGet(ctx.base, '/health');
  assert.equal(health.json.rooms, 0);
  assert.equal(health.json.clients, 0);
});

test('nome sanitizado: aparado, sem caracteres de controle, 1..24 e fallback "Convidado"', async (t) => {
  const ctx = await startRelay(t);
  const room = '101010';
  const longAscii = 'A'.repeat(30);
  const longEmoji = '😀'.repeat(30);

  const cases = [
    { id: 1, input: '  \u0007Ana\u0000\u001f  ', expected: 'Ana' },
    { id: 2, input: '\u0000 \t\n\r ', expected: 'Convidado' },
    { id: 3, input: undefined, expected: 'Convidado' },
    { id: 4, input: 12345, expected: 'Convidado' },
    { id: 5, input: { nome: 'Ana' }, expected: 'Convidado' },
    { id: 6, input: longAscii, expected: 'A'.repeat(24) },
    { id: 7, input: longEmoji, expected: '😀'.repeat(24) },
  ];

  const first = await ctx.connect();
  for (let i = 0; i < cases.length; i += 1) {
    const { id, input, expected } = cases[i];
    const client = i === 0 ? first : await ctx.connect();
    const hello = { t: 'hello', v: 1, room, id };
    if (input !== undefined) hello.name = input;
    await client.sendJson(hello);
    const welcome = await client.waitJson((m) => m.t === 'welcome' || m.t === 'error');
    assert.equal(welcome.t, 'welcome', `caso ${id}: ${JSON.stringify(welcome)}`);
    assert.equal(welcome.id, id);
  }

  const expectedPeers = cases.map((c) => ({ id: c.id, name: c.expected }));
  const presence = await waitPresence(first, expectedPeers, cases.length);
  assert.deepEqual(presence.peers, expectedPeers);
  // Emoji de 24 code points ocupa 48 unidades UTF-16, mas é 1 nome de 24 caracteres.
  assert.equal(Array.from(presence.peers[6].name).length, 24);
});

test('nome sanitizado: remove formatação Unicode (RLO, ZWSP, ZWJ, BOM etc.) e mantém 24 code points/fallback', async (t) => {
  const ctx = await startRelay(t);
  const room = '646464';
  const cases = [
    { id: 1, input: 'Ana\u202E', expected: 'Ana' },
    { id: 2, input: '\u200BAna\u200C\u200D\u2060', expected: 'Ana' },
    { id: 3, input: '\u202E\u200B\u2066\u2069\uFEFF', expected: 'Convidado' },
    { id: 4, input: 'A\u202Eb\u200Bc\u2067', expected: 'Abc' },
    { id: 5, input: '\u202E' + 'B'.repeat(30) + '\u200B', expected: 'B'.repeat(24) },
    { id: 6, input: '\u202E\u200B \u200D', expected: 'Convidado' },
  ];

  const first = await ctx.connect();
  for (let i = 0; i < cases.length; i += 1) {
    const { id, input, expected } = cases[i];
    const client = i === 0 ? first : await ctx.connect();
    await client.sendJson({ t: 'hello', v: 1, room, id, name: input });
    const welcome = await client.waitJson((m) => m.t === 'welcome' || m.t === 'error');
    assert.equal(welcome.t, 'welcome', `caso ${id}: ${JSON.stringify(welcome)}`);
    assert.equal(welcome.id, id);
  }

  const expectedPeers = cases.map((c) => ({ id: c.id, name: c.expected }));
  const presence = await waitPresence(first, expectedPeers, cases.length);
  assert.deepEqual(presence.peers, expectedPeers);
  for (const p of presence.peers) {
    for (const ch of p.name) {
      assert.ok(!/[\p{Cc}\p{Cf}]/u.test(ch), `nome ainda contém caractere de controle/formatação: U+${ch.codePointAt(0).toString(16)}`);
    }
  }
  // Casos específicos com code points de formatação Unicode.
  assert.deepEqual(
    presence.peers.map((p) => p.name),
    ['Ana', 'Ana', 'Convidado', 'Abc', 'B'.repeat(24), 'Convidado'],
  );
});

test('colisão de id: reatribui id livre 1..65535, mantém o existente e o áudio usa o novo id', async (t) => {
  const ctx = await startRelay(t);
  const a = await ctx.connect();
  const wa = await helloOk(a, '313131', 5, 'Ana');
  assert.equal(wa.id, 5);

  const b = await ctx.connect();
  const wb = await helloOk(b, '313131', 5, 'Bia');
  assert.ok(Number.isInteger(wb.id) && wb.id >= 1 && wb.id <= 65535);
  assert.notEqual(wb.id, 5);

  const expectedPeers = [
    { id: 5, name: 'Ana' },
    { id: wb.id, name: 'Bia' },
  ];
  const presA = await waitPresence(a, expectedPeers, 2);
  assert.deepEqual(presA.peers, expectedPeers);
  const presB = await waitPresence(b, expectedPeers, 1);
  assert.deepEqual(presB.peers, expectedPeers);

  // B tenta usar o id 5 (de A) no áudio; sai com o id reatribuído.
  const p = makeAudioPacket({ senderId: 5, seq: 1 });
  await b.sendBinary(p);
  const [got] = await a.waitBinaryCount(1);
  assert.equal(got.data.readUInt16BE(1), wb.id);
  assert.deepEqual(got.data, expectedRelayed(p, wb.id));

  // Wrap: com 65535 ocupado, o próximo livre é 1.
  const c = await ctx.connect();
  const wc = await helloOk(c, '323232', 65535, 'Caio');
  assert.equal(wc.id, 65535);
  const d = await ctx.connect();
  const wd = await helloOk(d, '323232', 65535, 'Dora');
  assert.equal(wd.id, 1);

  // ids inválidos → bad_id (1008), sem criar sala.
  for (const badId of [0, 65536, -1, 1.5, '123', null, true, undefined]) {
    const x = await ctx.connect();
    const hello = { t: 'hello', v: 1, room: '333333', id: badId, name: 'X' };
    if (badId === undefined) delete hello.id;
    await x.sendJson(hello);
    await expectError(x, 'bad_id', 1008);
  }
  const health = await httpGet(ctx.base, '/health');
  assert.equal(health.json.rooms, 2);
});

test('tamanho/formato inválido de áudio: bad_audio (1008), sem retransmitir nem ecoar', async (t) => {
  const ctx = await startRelay(t);
  const room = '131313';
  const b = await ctx.connect();
  await helloOk(b, room, 2, 'Bia');
  await waitPresence(b, [{ id: 2, name: 'Bia' }], 1);

  const invalid = [
    makeAudioPacket({ seq: 0, length: 324 }),
    makeAudioPacket({ seq: 0, length: 326 }),
    makeAudioPacket({ seq: 0, length: 325, type: 0x02 }),
    makeAudioPacket({ seq: 0, length: 325, type: 0x00 }),
    Buffer.alloc(0),
  ];
  let joined = 0;
  for (let i = 0; i < invalid.length; i += 1) {
    const a = await ctx.connect();
    await helloOk(a, room, 10 + i, `A${i}`);
    joined += 1;
    await waitPresence(b, [{ id: 2, name: 'Bia' }, { id: 10 + i, name: `A${i}` }], 1 + joined);
    await a.sendBinary(invalid[i]);
    await expectError(a, 'bad_audio', 1008);
    // B recebe a saída de A, mas nunca o áudio inválido.
    await waitPresence(b, [{ id: 2, name: 'Bia' }], 2 + joined);
  }
  await delay(60);
  assert.equal(b.binaryMessages().length, 0);
  const health = await httpGet(ctx.base, '/health');
  assert.equal(health.json.rooms, 1);
  assert.equal(health.json.clients, 1);
});

test('floor/busy (350 ms / 250 ms): um transmissor, aviso limitado e liberação após pausa', async (t) => {
  const ctx = await startRelay(t);
  const a = await ctx.connect();
  const b = await ctx.connect();
  const c = await ctx.connect();
  await helloOk(a, '141414', 10, 'Ana');
  await helloOk(b, '141414', 20, 'Bia');
  await helloOk(c, '141414', 30, 'Caio');
  const peers = [
    { id: 10, name: 'Ana' },
    { id: 20, name: 'Bia' },
    { id: 30, name: 'Caio' },
  ];
  await waitPresence(a, peers, 3);
  await waitPresence(b, peers, 2);
  await waitPresence(c, peers, 1);

  const busyOf = (client) => client.jsonMessages().filter((m) => m && m.t === 'busy');

  // 1) A começa a falar (seq 1). B e C recebem.
  await a.sendBinary(makeAudioPacket({ seq: 1 }));
  await b.waitBinaryCount(1);
  await c.waitBinaryCount(1);

  // 2) B tenta falar no meio da fala de A → quadro descartado + 1 aviso busy.
  await b.sendBinary(makeAudioPacket({ seq: 1, senderId: 999 }));
  const firstBusy = await b.waitJson((m) => m.t === 'busy', '1º busy');
  assert.deepEqual(firstBusy, { t: 'busy', v: 1 });
  assert.equal(busyOf(b).length, 1);
  assert.equal(a.binaryMessages().length, 0, 'A nunca recebe eco');
  assert.equal(c.binaryMessages().length, 1, 'quadro de B não pode ser retransmitido');
  assert.equal(b.binaryMessages().length, 1, 'B só recebeu o quadro de A');

  // 3) B insiste dentro de 250 ms → nenhum busy novo (throttle).
  await b.sendBinary(makeAudioPacket({ seq: 2 }));
  await delay(40);
  await b.sendBinary(makeAudioPacket({ seq: 3 }));
  await delay(50);
  assert.equal(busyOf(b).length, 1);
  assert.equal(c.binaryMessages().length, 1);
  assert.equal(a.binaryMessages().length, 0);

  // 4) A mantém o floor (quadros dentro de 350 ms um do outro). Depois de
  //    >250 ms do 1º busy, B tenta de novo → recebe o 2º busy.
  await a.sendBinary(makeAudioPacket({ seq: 2 }));
  await c.waitBinaryCount(2);
  await delay(210);
  await a.sendBinary(makeAudioPacket({ seq: 3 }));
  await c.waitBinaryCount(3);
  await b.sendBinary(makeAudioPacket({ seq: 4 }));
  await b.waitFor((cl) => busyOf(cl).length >= 2, '2º busy');
  assert.equal(busyOf(b).length, 2);
  assert.equal(c.binaryMessages().length, 3);
  assert.equal(b.binaryMessages().length, 3);

  // 5) A para de falar. Após >350 ms sem áudio o floor é liberado e B fala:
  //    A e C recebem o quadro de B com o id 20; B não recebe o próprio áudio.
  await delay(430);
  const pB = makeAudioPacket({ seq: 10, senderId: 999 });
  await b.sendBinary(pB);
  const cAfter = await c.waitBinaryCount(4);
  const aAfter = await a.waitBinaryCount(1);
  assert.deepEqual(cAfter[3].data, expectedRelayed(pB, 20));
  assert.deepEqual(aAfter[0].data, expectedRelayed(pB, 20));
  assert.equal(busyOf(b).length, 2, 'quadro aceito não gera busy');
  await delay(60);
  assert.equal(b.binaryMessages().length, 3, 'B não recebe eco');
  assert.equal(a.binaryMessages().length, 1);
});

test('floor é liberado imediatamente quando quem fala sai da sala', async (t) => {
  const ctx = await startRelay(t);
  const a = await ctx.connect();
  const b = await ctx.connect();
  const c = await ctx.connect();
  await helloOk(a, '181818', 1, 'Ana');
  await helloOk(b, '181818', 2, 'Bia');
  await helloOk(c, '181818', 3, 'Caio');
  const peers = [
    { id: 1, name: 'Ana' },
    { id: 2, name: 'Bia' },
    { id: 3, name: 'Caio' },
  ];
  await waitPresence(a, peers, 3);
  await waitPresence(b, peers, 2);
  await waitPresence(c, peers, 1);

  await a.sendBinary(makeAudioPacket({ seq: 0 }));
  await c.waitBinaryCount(1);

  // A cai abruptamente; B e C recebem presence sem A.
  a.terminate();
  await waitPresence(b, [{ id: 2, name: 'Bia' }, { id: 3, name: 'Caio' }], 3);
  await waitPresence(c, [{ id: 2, name: 'Bia' }, { id: 3, name: 'Caio' }], 2);

  // B fala imediatamente (sem esperar 350 ms): floor foi limpo com a saída de A.
  const p = makeAudioPacket({ seq: 1, senderId: 999 });
  await b.sendBinary(p);
  const got = await c.waitBinaryCount(2);
  assert.deepEqual(got[1].data, expectedRelayed(p, 2));
  await delay(50);
  assert.equal(b.jsonMessages().some((m) => m && m.t === 'busy'), false);
});

test('timeout de hello: fecha com bad_hello (1008); hello a tempo não é afetado', async (t) => {
  const ctx = await startRelay(t, { helloTimeoutMs: 120 });
  const silent = await ctx.connect();
  const started = performance.now();
  await expectError(silent, 'bad_hello', 1008);
  const elapsed = performance.now() - started;
  assert.ok(elapsed >= 80, `fechou cedo demais (${elapsed.toFixed(1)} ms)`);
  assert.ok(elapsed < 1500, `fechou tarde demais (${elapsed.toFixed(1)} ms)`);

  const a = await ctx.connect();
  await helloOk(a, '151515', 1, 'Ana');
  await delay(260); // mais que o dobro do helloTimeoutMs
  assert.equal(a.closed, null);
  assert.equal(
    a.jsonMessages().some((m) => m && m.t === 'error'),
    false,
  );
  await a.sendJson({ t: 'ping' });
  await a.waitJson((m) => m.t === 'pong');

  const health = await httpGet(ctx.base, '/health');
  assert.equal(health.json.rooms, 1);
  assert.equal(health.json.clients, 1);
});

test('heartbeat WebSocket: cliente responde pong e continua; ping do cliente vira pong', async (t) => {
  const ctx = await startRelay(t, { heartbeatMs: 80 });
  const a = await ctx.connect();
  await helloOk(a, '151516', 1, 'Ana');

  // O cliente ws responde automaticamente aos pings do servidor.
  await delay(300);
  assert.equal(a.closed, null);
  await a.sendJson({ t: 'ping' });
  await a.waitJson((m) => m.t === 'pong');

  // Ping de controle WebSocket do cliente → pong automático da biblioteca.
  const pongPromise = once(a.ws, 'pong');
  a.ws.ping(Buffer.from('radinho'));
  const [payload] = await pongPromise;
  assert.equal(payload.toString(), 'radinho');
});

test('ping/pong JSON, hello repetido e mensagens desconhecidas/inválidas após hello são ignorados', async (t) => {
  const ctx = await startRelay(t);
  const a = await ctx.connect();
  const b = await ctx.connect();
  await helloOk(a, '161616', 1, 'Ana');
  await helloOk(b, '161616', 2, 'Bia');
  const peers = [
    { id: 1, name: 'Ana' },
    { id: 2, name: 'Bia' },
  ];
  await waitPresence(a, peers, 2);
  await waitPresence(b, peers, 1);

  await a.sendJson({ t: 'ping' });
  assert.deepEqual(await a.waitJson((m) => m.t === 'pong'), { t: 'pong', v: 1 });

  const before = a.messages.length;
  // hello repetido: ignorado (não muda nome/sala, não cria sala 999999).
  await a.sendJson({ t: 'hello', v: 1, room: '999999', id: 77, name: 'Outro' });
  // desconhecidas e JSON inválido pós-hello: ignorados.
  await a.sendJson({ t: 'nao_existe', x: 1 });
  await a.sendText('{json quebrado');
  await a.sendText('[]');
  await a.sendText('"texto"');
  await a.sendText('null');
  await delay(80);
  assert.equal(a.messages.length, before, 'nada novo deveria ter sido enviado a A');

  // Conexão segue viva, na sala original, com o nome original e sem sala extra.
  await a.sendJson({ t: 'ping' });
  await a.waitFor((c) => c.jsonMessages().filter((m) => m && m.t === 'pong').length >= 2, '2º pong');
  const health = await httpGet(ctx.base, '/health');
  assert.equal(health.json.rooms, 1);
  assert.equal(health.json.clients, 2);

  await b.close();
  const pres = await waitPresence(a, [{ id: 1, name: 'Ana' }], 3);
  assert.deepEqual(pres.peers, [{ id: 1, name: 'Ana' }]);
  assert.equal(a.closed, null);
});

test('limpeza: sala vazia removida na hora e /health reflete desconexões (inclusive abruptas)', async (t) => {
  const ctx = await startRelay(t, { emptyRoomTtlMs: 0 });
  const room = '171717';
  const a = await ctx.connect();
  const b = await ctx.connect();
  await helloOk(a, room, 1, 'Ana');
  await helloOk(b, room, 2, 'Bia');
  await waitPresence(a, [{ id: 1, name: 'Ana' }, { id: 2, name: 'Bia' }], 2);
  await waitPresence(b, [{ id: 1, name: 'Ana' }, { id: 2, name: 'Bia' }], 1);
  await waitForHealth(ctx, { rooms: 1, clients: 2 });

  await b.close();
  await waitPresence(a, [{ id: 1, name: 'Ana' }], 2);
  await waitForHealth(ctx, { rooms: 1, clients: 1 });

  // Nova entrada depois da saída: presença limpa, sem o antigo participante.
  const c = await ctx.connect();
  await helloOk(c, room, 3, 'Caio');
  await waitPresence(a, [{ id: 1, name: 'Ana' }, { id: 3, name: 'Caio' }], 3);
  await waitPresence(c, [{ id: 1, name: 'Ana' }, { id: 3, name: 'Caio' }], 1);
  await waitForHealth(ctx, { rooms: 1, clients: 2 });

  // Queda abrupta dos dois: sala é removida imediatamente.
  a.terminate();
  c.terminate();
  await a.waitClose();
  await c.waitClose();
  await waitForHealth(ctx, { rooms: 0, clients: 0 });

  // Reconectar na mesma sala começa do zero.
  const d = await ctx.connect();
  await helloOk(d, room, 4, 'Dora');
  const pres = await waitPresence(d, [{ id: 4, name: 'Dora' }], 1);
  assert.deepEqual(pres.peers, [{ id: 4, name: 'Dora' }]);
  await waitForHealth(ctx, { rooms: 1, clients: 1 });
});

test('rate limit: flood de texto fecha com rate_limited (1008) sem afetar os outros', async (t) => {
  const ctx = await startRelay(t);
  const a = await ctx.connect();
  const b = await ctx.connect();
  await helloOk(a, '191919', 1, 'Ana');
  await helloOk(b, '191919', 2, 'Bia');
  await waitPresence(a, [{ id: 1, name: 'Ana' }, { id: 2, name: 'Bia' }], 2);
  await waitPresence(b, [{ id: 1, name: 'Ana' }, { id: 2, name: 'Bia' }], 1);

  for (let i = 0; i < 40; i += 1) {
    try {
      await a.sendJson({ t: 'ping' });
    } catch {
      break;
    }
  }
  await expectError(a, 'rate_limited', 1008);

  // B não foi afetado e recebe a presença atualizada.
  await waitPresence(b, [{ id: 2, name: 'Bia' }], 2);
  assert.equal(b.closed, null);
  await b.sendJson({ t: 'ping' });
  await b.waitJson((m) => m.t === 'pong');
  await waitForHealth(ctx, { rooms: 1, clients: 1 });
});

test('rate limit não prejudica áudio normal a 50 quadros/s (60 quadros em ordem)', async (t) => {
  const ctx = await startRelay(t);
  const a = await ctx.connect();
  const b = await ctx.connect();
  await helloOk(a, '202020', 1, 'Ana');
  await helloOk(b, '202020', 2, 'Bia');
  const peers = [
    { id: 1, name: 'Ana' },
    { id: 2, name: 'Bia' },
  ];
  await waitPresence(a, peers, 2);
  await waitPresence(b, peers, 1);

  for (let seq = 0; seq < 60; seq += 1) {
    await a.sendBinary(makeAudioPacket({ seq }));
    await delay(20);
  }
  const received = await b.waitBinaryCount(60, '60 quadros', 4000);
  assert.equal(received.length, 60);
  assert.deepEqual(
    received.map((m) => m.data.readUInt16BE(3)),
    Array.from({ length: 60 }, (_, i) => i),
  );
  for (const m of received) {
    assert.equal(m.data.readUInt16BE(1), 1);
    assert.equal(m.data.length, 325);
  }
  assert.equal(a.closed, null);
  assert.equal(
    a.jsonMessages().some((m) => m && m.t === 'error'),
    false,
  );
  assert.equal(
    b.jsonMessages().some((m) => m && m.t === 'error'),
    false,
  );
  await waitForHealth(ctx, { rooms: 1, clients: 2 });
});

test('rate limit de áudio: rajada muito acima de 50 quadros/s fecha com rate_limited (1008)', async (t) => {
  const ctx = await startRelay(t);
  const a = await ctx.connect();
  const b = await ctx.connect();
  await helloOk(a, '212121', 1, 'Ana');
  await helloOk(b, '212121', 2, 'Bia');
  const peers = [
    { id: 1, name: 'Ana' },
    { id: 2, name: 'Bia' },
  ];
  await waitPresence(a, peers, 2);
  await waitPresence(b, peers, 1);

  let sent = 0;
  try {
    for (let i = 0; i < 180; i += 1) {
      await a.sendBinary(makeAudioPacket({ seq: i }));
      sent += 1;
    }
  } catch {
    /* socket fechou durante a rajada */
  }
  assert.ok(sent > 0);
  await expectError(a, 'rate_limited', 1008);
  // O bucket de áudio aceita ~100 quadros; o resto é descartado com o fechamento.
  assert.ok(b.binaryMessages().length >= 1);
  assert.ok(b.binaryMessages().length <= 105, `recebeu ${b.binaryMessages().length} quadros`);
  await waitPresence(b, [{ id: 2, name: 'Bia' }], 2);
  await waitForHealth(ctx, { rooms: 1, clients: 1 });
});

test('maxPayload 4096: 4096 B aceito; acima disso recebe too_large e fecha (1009)', async (t) => {
  const ctx = await startRelay(t);
  const a = await ctx.connect();
  const b = await ctx.connect();
  await helloOk(a, '222222', 1, 'Ana');
  await helloOk(b, '222222', 2, 'Bia');
  await waitPresence(b, [{ id: 1, name: 'Ana' }, { id: 2, name: 'Bia' }], 1);

  const atLimit = pingTextOfSize(4096);
  assert.equal(Buffer.byteLength(atLimit), 4096);
  await a.sendText(atLimit);
  await a.waitJson((m) => m.t === 'pong');
  assert.equal(a.closed, null);

  const overLimit = pingTextOfSize(4097);
  assert.equal(Buffer.byteLength(overLimit), 4097);
  await a.sendText(overLimit);
  const err = await a.waitJson((m) => m.t === 'error', 'erro too_large');
  assert.equal(err.v, 1);
  assert.equal(err.code, 'too_large');
  const closed = await a.waitClose();
  assert.equal(closed.code, 1009);

  // Servidor e B seguem normais; B recebe presença sem A.
  await waitPresence(b, [{ id: 2, name: 'Bia' }], 2);
  await b.sendJson({ t: 'ping' });
  await b.waitJson((m) => m.t === 'pong');
  await waitForHealth(ctx, { rooms: 1, clients: 1 });
});

test('backpressure: pula áudio para receptor com bufferedAmount > 8 KB, mas mantém controle', async (t) => {
  const ctx = await startRelay(t);
  const a = await ctx.connect();
  const b = await ctx.connect();
  const c = await ctx.connect();
  await helloOk(a, '232323', 1, 'Ana');
  await helloOk(b, '232323', 2, 'Bia');
  await helloOk(c, '232323', 3, 'Caio');
  const peers = [
    { id: 1, name: 'Ana' },
    { id: 2, name: 'Bia' },
    { id: 3, name: 'Caio' },
  ];
  await waitPresence(a, peers, 3);
  await waitPresence(b, peers, 2);
  await waitPresence(c, peers, 1);

  // Localiza a conexão do lado do servidor correspondente a B (mesma porta
  // remota vista pelo par TCP) e simula o socket dele congestionado.
  const serverSockets = [...ctx.relay.wss.clients];
  assert.equal(serverSockets.length, 3);
  const bLocalPort = b.ws._socket.localPort;
  const wsB = serverSockets.find((s) => s._socket?.remotePort === bLocalPort);
  assert.ok(wsB, 'não encontrei o socket do servidor correspondente a B');
  assert.equal(wsB.bufferedAmount, 0);

  // Simula o socket de B congestionado (> 8192 bytes acumulados).
  Object.defineProperty(wsB, 'bufferedAmount', { configurable: true, get: () => 9000 });

  for (let seq = 0; seq < 3; seq += 1) {
    await a.sendBinary(makeAudioPacket({ seq }));
  }
  // C (sem congestão) recebe os 3 quadros.
  const cList = await c.waitBinaryCount(3);
  assert.deepEqual(
    cList.map((m) => m.data.readUInt16BE(3)),
    [0, 1, 2],
  );
  await delay(60);
  // B não recebeu nenhum quadro de áudio enquanto esteve acima do limite.
  assert.equal(b.binaryMessages().length, 0);
  const statsAfterSkip = ctx.relay.stats();
  assert.ok(statsAfterSkip.audioBackpressureSkips >= 3);

  // Mensagens de controle continuam chegando a B (ping → pong e presence).
  await b.sendJson({ t: 'ping' });
  assert.deepEqual(await b.waitJson((m) => m.t === 'pong'), { t: 'pong', v: 1 });

  const d = await ctx.connect();
  await helloOk(d, '232323', 4, 'Dora');
  const peers4 = [...peers, { id: 4, name: 'Dora' }];
  await waitPresence(b, peers4, 3); // presence nunca é descartada

  // Sem congestão, B volta a receber o áudio novo (mas não os 3 antigos).
  delete wsB.bufferedAmount;
  assert.equal(wsB.bufferedAmount, 0);
  const p4 = makeAudioPacket({ seq: 4, senderId: 555 });
  await a.sendBinary(p4);
  const bList = await b.waitBinaryCount(1);
  assert.deepEqual(bList[0].data, expectedRelayed(p4, 1));
  await delay(60);
  assert.equal(b.binaryMessages().length, 1, 'áudio antigo não foi enfileirado');
  const cAfter = await c.waitBinaryCount(4);
  assert.deepEqual(cAfter[3].data, expectedRelayed(p4, 1));
  const dList = await d.waitBinaryCount(1);
  assert.deepEqual(dList[0].data, expectedRelayed(p4, 1));
});

test('streaming: B recebe o 1º quadro de A antes de A enviar o último (relay por quadro)', async (t) => {
  const ctx = await startRelay(t);
  const a = await ctx.connect();
  const b = await ctx.connect();
  await helloOk(a, '242424', 1, 'Ana');
  await helloOk(b, '242424', 2, 'Bia');
  const peers = [
    { id: 1, name: 'Ana' },
    { id: 2, name: 'Bia' },
  ];
  await waitPresence(a, peers, 2);
  await waitPresence(b, peers, 1);

  // A começa a falar: envia SÓ o primeiro quadro.
  await a.sendBinary(makeAudioPacket({ seq: 0, senderId: 555 }));
  assert.equal(a.binarySent, 1);
  // B recebe esse primeiro quadro imediatamente, com A ainda "falando" (os
  // quadros seguintes nem existem/enviados ainda).
  const first = await b.waitBinaryCount(1, '1º quadro de A', 1000);
  const firstArrivalAt = first[0].at;
  assert.equal(a.binarySent, 1, 'A ainda não enviou o restante da fala');
  assert.equal(first[0].data.length, 325);
  assert.equal(first[0].data.readUInt16BE(1), 1);
  assert.equal(first[0].data.readUInt16BE(3), 0);
  assert.equal(b.closed, null);

  // A envia os quadros intermediários um a um; cada um chega a B antes de o
  // próximo ser enviado (sem lote, sem esperar a fala terminar).
  for (let seq = 1; seq <= 4; seq += 1) {
    await a.sendBinary(makeAudioPacket({ seq, senderId: 555 }));
    const list = await b.waitBinaryCount(seq + 1);
    assert.equal(list[seq].data.readUInt16BE(3), seq);
    assert.equal(list[seq].data.readUInt16BE(1), 1);
    await delay(20);
  }

  // "Solta o PTT": só agora A envia o último quadro.
  const lastSentAt = performance.now();
  assert.ok(
    firstArrivalAt < lastSentAt,
    'B deveria ter recebido o 1º quadro antes de A enviar o último',
  );
  await a.sendBinary(makeAudioPacket({ seq: 5, senderId: 555 }));
  const all = await b.waitBinaryCount(6, '6 quadros');
  assert.deepEqual(
    all.map((m) => m.data.readUInt16BE(3)),
    [0, 1, 2, 3, 4, 5],
  );
  for (const m of all) {
    assert.equal(m.data.readUInt16BE(1), 1);
    assert.equal(m.data[0], 0x01);
  }
  await delay(60);
  // Nada de eco para A e nenhum quadro duplicado/atrasado em B.
  assert.equal(a.binaryMessages().length, 0);
  assert.equal(b.binaryMessages().length, 6);
  t.diagnostic(
    `B recebeu o 1º quadro ~${(lastSentAt - firstArrivalAt).toFixed(1)} ms antes de A enviar o último`,
  );
});

test('TCP_NODELAY: setNoDelay(true) é aplicado nos sockets aceitos pelo servidor (HTTP e WS)', async (t) => {
  const original = net.Socket.prototype.setNoDelay;
  const calls = [];
  net.Socket.prototype.setNoDelay = function patchedSetNoDelay(enable) {
    calls.push({ enable, localPort: this.localPort, remotePort: this.remotePort });
    return original.call(this, enable);
  };
  t.after(() => {
    net.Socket.prototype.setNoDelay = original;
  });

  const ctx = await startRelay(t);
  const isServerSocket = (c) => c.localPort === ctx.port && c.remotePort !== ctx.port;

  // HTTP: socket aceito pelo servidor recebe setNoDelay(true).
  const health = await httpGet(ctx.base, '/health');
  assert.equal(health.status, 200);
  const httpCalls = calls.filter((c) => isServerSocket(c) && c.enable === true);
  assert.ok(httpCalls.length >= 1, 'esperava setNoDelay(true) no socket HTTP');

  // WebSocket: o socket aceito pelo servidor também recebe setNoDelay(true).
  const a = await ctx.connect();
  await helloOk(a, '252525', 1, 'Ana');
  const wsCalls = calls.filter((c) => isServerSocket(c) && c.enable === true);
  assert.ok(wsCalls.length >= httpCalls.length + 1, 'esperava setNoDelay(true) no socket WS');
});

test('encerramento gracioso não trava com conexão TCP ociosa e fecha WS com 1001', async (t) => {
  const ctx = await startRelay(t);
  const idle = net.connect(ctx.port, '127.0.0.1');
  idle.on('error', () => {});
  await once(idle, 'connect');
  const a = await ctx.connect();
  await helloOk(a, '272727', 1, 'Ana');
  await waitPresence(a, [{ id: 1, name: 'Ana' }], 1);

  const started = performance.now();
  await ctx.relay.close();
  const elapsed = performance.now() - started;
  assert.ok(elapsed < 1500, `close() demorou ${elapsed.toFixed(0)} ms`);
  const closed = await a.waitClose();
  assert.equal(closed.code, 1001);
  assert.equal(closed.reason, 'server_shutdown');
  idle.destroy();
  // close() é idempotente.
  await ctx.relay.close();
});

test('logs: só eventos agregados/técnicos, sem nomes, salas, áudio ou IPs', async (t) => {
  const logs = [];
  const logger = {
    info: (line) => logs.push(line),
    warn: (line) => logs.push(line),
    error: (line) => logs.push(line),
  };
  const ctx = await startRelay(t, { logger });

  const a = await ctx.connect();
  await helloOk(a, '987654', 1234, 'NomeSecretoDaAna');
  await a.sendBinary(makeAudioPacket({ seq: 1 }));
  await a.sendJson({ t: 'ping' });
  await a.waitJson((m) => m.t === 'pong');
  a.terminate();
  await a.waitClose();
  await ctx.relay.close();

  assert.ok(logs.length >= 2);
  const all = logs.join('\n');
  for (const forbidden of ['NomeSecretoDaAna', '987654', '127.0.0.1', 'peers', 'audio"']) {
    assert.ok(!all.includes(forbidden), `log não pode conter ${JSON.stringify(forbidden)}`);
  }
  const events = logs.map((line) => JSON.parse(line));
  const listening = events.find((e) => e.event === 'listening');
  assert.ok(listening, 'deve registrar início');
  assert.equal(typeof listening.port, 'number');
  const shutdown = events.find((e) => e.event === 'shutdown');
  assert.ok(shutdown, 'deve registrar encerramento');
  assert.equal(shutdown.rooms, 0);
  assert.equal(shutdown.clients, 0);
  assert.equal(typeof shutdown.connectionsTotal, 'number');
  assert.ok(shutdown.connectionsTotal >= 1);
  assert.equal(typeof shutdown.audioFramesAccepted, 'number');
  assert.ok(shutdown.audioFramesAccepted >= 1);
});

test('proprietário: primeiro a entrar é dono, remove (kick), transfere ao sair e não-owner é recusado', async (t) => {
  const ctx = await startRelay(t);
  const a = await ctx.connect();
  const b = await ctx.connect();
  const c = await ctx.connect();
  await helloOk(a, '717171', 1, 'Ana');
  await helloOk(b, '717171', 2, 'Bia');
  await helloOk(c, '717171', 3, 'Caio');
  const pa = await waitPresence(a, [{ id: 1, name: 'Ana' }, { id: 2, name: 'Bia' }, { id: 3, name: 'Caio' }], 3);
  assert.equal(pa.owner, 1);
  await waitPresence(b, [{ id: 1, name: 'Ana' }, { id: 2, name: 'Bia' }, { id: 3, name: 'Caio' }], 2);
  await waitPresence(c, [{ id: 1, name: 'Ana' }, { id: 2, name: 'Bia' }, { id: 3, name: 'Caio' }], 1);

  // Não-owner recebe not_owner e continua conectado.
  await c.sendJson({ t: 'kick', v: 1, target: 1 });
  const denied = await c.waitJson((m) => m.t === 'error' && m.code === 'not_owner', 'not_owner');
  assert.ok(denied);
  assert.equal(c.closed, null);
  // Alvo inválido/self é ignorado sem derrubar ninguém.
  await a.sendJson({ t: 'kick', v: 1, target: 1 });
  await a.sendJson({ t: 'kick', v: 1, target: 999 });

  await a.sendJson({ t: 'kick', v: 1, target: 2 });
  await expectError(b, 'kicked', 1008);
  await waitPresence(a, [{ id: 1, name: 'Ana' }, { id: 3, name: 'Caio' }], 4);
  await waitPresence(c, [{ id: 1, name: 'Ana' }, { id: 3, name: 'Caio' }], 2);

  // Dono sai: próximo participante (Caio, id 3) vira dono no presence.
  await a.close();
  const pc = await waitPresence(c, [{ id: 3, name: 'Caio' }], 3);
  assert.equal(pc.owner, 3);
  const d = await ctx.connect();
  await helloOk(d, '717171', 4, 'Dora');
  const pd = await waitPresence(d, [{ id: 3, name: 'Caio' }, { id: 4, name: 'Dora' }], 1);
  assert.equal(pd.owner, 3);
  await c.sendJson({ t: 'kick', v: 1, target: 4 });
  await expectError(d, 'kicked', 1008);
});

test('bloqueio: owner bloqueia por id/nome; bloqueado é removido e não volta com mesmo id/nome', async (t) => {
  const ctx = await startRelay(t);
  const a = await ctx.connect();
  const b = await ctx.connect();
  await helloOk(a, '727272', 1, 'Ana');
  await helloOk(b, '727272', 2, 'Bia');
  await waitPresence(a, [{ id: 1, name: 'Ana' }, { id: 2, name: 'Bia' }], 2);
  await waitPresence(b, [{ id: 1, name: 'Ana' }, { id: 2, name: 'Bia' }], 1);
  await a.sendJson({ t: 'block', v: 1, target: 2 });
  await expectError(b, 'blocked', 1008);
  await waitPresence(a, [{ id: 1, name: 'Ana' }], 3);

  const b2 = await ctx.connect();
  await b2.sendJson({ t: 'hello', v: 1, room: '727272', id: 2, name: 'Outro' });
  await expectError(b2, 'blocked', 1008);
  const b3 = await ctx.connect();
  await b3.sendJson({ t: 'hello', v: 1, room: '727272', id: 55, name: 'Bia' });
  await expectError(b3, 'blocked', 1008);

  // Nome/id diferentes continuam podendo entrar na mesma sala.
  const c = await ctx.connect();
  await helloOk(c, '727272', 3, 'Caio');
  await waitPresence(a, [{ id: 1, name: 'Ana' }, { id: 3, name: 'Caio' }], 4);
});

test('excluir sala: só owner; todos recebem room_deleted, fecham e a sala some do relay', async (t) => {
  const ctx = await startRelay(t);
  const a = await ctx.connect();
  const b = await ctx.connect();
  await helloOk(a, '737373', 1, 'Ana');
  await helloOk(b, '737373', 2, 'Bia');
  await waitPresence(a, [{ id: 1, name: 'Ana' }, { id: 2, name: 'Bia' }], 2);
  await waitPresence(b, [{ id: 1, name: 'Ana' }, { id: 2, name: 'Bia' }], 1);

  await b.sendJson({ t: 'delete', v: 1 });
  const denied = await b.waitJson((m) => m.t === 'error' && m.code === 'not_owner', 'not_owner');
  assert.ok(denied);
  assert.equal(b.closed, null);

  await a.sendJson({ t: 'delete', v: 1 });
  await expectError(a, 'room_deleted', 1008);
  const errB = await b.waitJson((m) => m.t === 'error' && m.code === 'room_deleted', 'room_deleted');
  assert.equal(errB.code, 'room_deleted');
  assert.equal((await b.waitClose()).code, 1008);
  await waitForHealth(ctx, { rooms: 0, clients: 0 });
});


test('proprietário com ownerKey permanece dono após sair e voltar; não transfere', async (t) => {
  const ctx = await startRelay(t);
  const ownerKey = 'criador1234567890abcdef';
  const a = await ctx.connect();
  const b = await ctx.connect();
  await a.sendJson({ t: 'hello', v: 1, room: '747474', id: 1, name: 'Ana', ownerKey });
  await a.waitJson((m) => m.t === 'welcome');
  await helloOk(b, '747474', 2, 'Bia');
  const pa = await waitPresence(a, [{ id: 1, name: 'Ana' }, { id: 2, name: 'Bia' }], 2);
  assert.equal(pa.owner, 1);

  // Dono sai: Bia continua, mas não herda a propriedade.
  await a.close();
  const pb = await waitPresence(b, [{ id: 2, name: 'Bia' }], 2);
  assert.equal(pb.owner, null);
  await b.sendJson({ t: 'delete', v: 1 });
  const denied = await b.waitJson((m) => m.t === 'error' && m.code === 'not_owner');
  assert.ok(denied);
  await b.sendJson({ t: 'kick', v: 1, target: 2 });
  const denied2 = await b.waitJson((m) => m.t === 'error' && m.code === 'not_owner' && m !== denied);
  assert.ok(denied2);

  // Dono volta com a mesma chave: recupera a propriedade.
  const a2 = await ctx.connect();
  await a2.sendJson({ t: 'hello', v: 1, room: '747474', id: 3, name: 'Ana', ownerKey });
  const wa = await a2.waitJson((m) => m.t === 'welcome');
  assert.equal(wa.id, 3);
  const pb2 = await waitPresence(b, [{ id: 2, name: 'Bia' }, { id: 3, name: 'Ana' }], 3);
  assert.equal(pb2.owner, 3);
  const pa2 = await waitPresence(a2, [{ id: 2, name: 'Bia' }, { id: 3, name: 'Ana' }], 1);
  assert.equal(pa2.owner, 3);

  // E consegue excluir o canal.
  await a2.sendJson({ t: 'delete', v: 1 });
  const errA = await a2.waitJson((m) => m.t === 'error' && m.code === 'room_deleted');
  assert.ok(errA);
  const errB = await b.waitJson((m) => m.t === 'error' && m.code === 'room_deleted');
  assert.ok(errB);
});


test('canais 654321 e 287829: Elizael recupera a propriedade mesmo se outro participante era dono', async (t) => {
  const ctx = await startRelay(t);
  const otherKey = 'outro1234567890abcdef';
  const elizaelKey = 'elizael1234567890abcd';
  const b = await ctx.connect();
  await b.sendJson({ t: 'hello', v: 1, room: '654321', id: 2, name: 'Outro', ownerKey: otherKey });
  await b.waitJson((m) => m.t === 'welcome');
  const pb0 = await waitPresence(b, [{ id: 2, name: 'Outro' }], 1);
  assert.equal(pb0.owner, null);

  // Elizael entra: assume a propriedade mesmo com ownerKey diferente.
  const a = await ctx.connect();
  await a.sendJson({ t: 'hello', v: 1, room: '654321', id: 1, name: 'Elizael', ownerKey: elizaelKey });
  const wa = await a.waitJson((m) => m.t === 'welcome');
  assert.equal(wa.id, 1);
  const pa = await waitPresence(a, [{ id: 2, name: 'Outro' }, { id: 1, name: 'Elizael' }], 1);
  assert.equal(pa.owner, 1);
  const pb = await waitPresence(b, [{ id: 2, name: 'Outro' }, { id: 1, name: 'Elizael' }], 2);
  assert.equal(pb.owner, 1);

  // Outro perde o direito de expulsar/excluir.
  await b.sendJson({ t: 'kick', v: 1, target: 1 });
  const denied = await b.waitJson((m) => m.t === 'error' && m.code === 'not_owner');
  assert.ok(denied);
  // Elizael continua dono ao sair e voltar (ownerKey atualizada para a dele).
  await a.close();
  await waitPresence(b, [{ id: 2, name: 'Outro' }], 2);
  const a2 = await ctx.connect();
  await a2.sendJson({ t: 'hello', v: 1, room: '654321', id: 3, name: 'Elizael', ownerKey: elizaelKey });
  await a2.waitJson((m) => m.t === 'welcome');
  const pa2 = await waitPresence(a2, [{ id: 2, name: 'Outro' }, { id: 3, name: 'Elizael' }], 1);
  assert.equal(pa2.owner, 3);
});


test('log técnico de turno de fala: detecta lacunas de sequência sem registrar áudio', async (t) => {
  const lines = [];
  const logger = {
    info: (line) => lines.push(JSON.parse(line)),
    warn: (line) => lines.push(JSON.parse(line)),
    error: (line) => lines.push(JSON.parse(line)),
  };
  const ctx = await startRelay(t, { logger });
  const a = await ctx.connect();
  const b = await ctx.connect();
  await helloOk(a, '515151', 1, 'Ana');
  await helloOk(b, '515151', 2, 'Bia');
  await waitPresence(a, [{ id: 1, name: 'Ana' }, { id: 2, name: 'Bia' }], 1);

  await a.sendBinary(makeAudioPacket({ senderId: 1, seq: 0 }));
  await a.sendBinary(makeAudioPacket({ senderId: 1, seq: 1 }));
  await a.sendBinary(makeAudioPacket({ senderId: 1, seq: 2 }));
  await delay(30);
  // Pula seq 3 e 4: duas perdas no mesmo salto.
  await a.sendBinary(makeAudioPacket({ senderId: 1, seq: 5 }));
  await delay(30);
  await a.close();

  let turn = null;
  for (let i = 0; i < 50 && !turn; i += 1) {
    turn = lines.find((l) => l.event === 'audio_turn');
    if (!turn) await delay(20);
  }
  assert.ok(turn, 'audio_turn deveria ter sido registrado');
  assert.equal(typeof turn.roomRef, 'string');
  assert.equal(typeof turn.speakerRef, 'string');
  assert.equal(turn.kind, 'broadcast');
  assert.equal(turn.frames, 4);
  assert.equal(turn.lostFrames, 2);
  assert.equal(turn.seqGapEvents, 1);
  assert.equal(turn.cutSuspected, true);
  assert.equal(typeof turn.durationMs, 'number');
  assert.equal(typeof turn.maxGapMs, 'number');
  assert.equal('audio' in turn || 'samples' in turn || 'payload' in turn, false);
  const raw = JSON.stringify(turn);
  assert.equal(raw.includes('515151') || raw.includes('Ana'), false);
});


test('lotação: logs room_occupancy e room_full pseudônimos com limite configurável', async (t) => {
  const lines = [];
  const logger = {
    info: (line) => lines.push(JSON.parse(line)),
    warn: (line) => lines.push(JSON.parse(line)),
    error: (line) => lines.push(JSON.parse(line)),
  };
  const ctx = await startRelay(t, { logger, maxClientsPerRoom: 2 });
  const a = await ctx.connect();
  const b = await ctx.connect();
  await helloOk(a, '323232', 1, 'Ana');
  await helloOk(b, '323232', 2, 'Bia');
  await waitPresence(a, [{ id: 1, name: 'Ana' }, { id: 2, name: 'Bia' }], 1);
  const c = await ctx.connect();
  await c.sendJson({ t: 'hello', v: 1, room: '323232', id: 3, name: 'Caio' });
  const err = await expectError(c, 'room_full', 1008);
  assert.ok(err.message.includes('2'));

  const occ = lines.filter((l) => l.event === 'room_occupancy');
  assert.ok(occ.length >= 2);
  assert.equal(occ.some((l) => l.clients === 2 && l.peak === 2 && l.limit === 2), true);
  const full = lines.find((l) => l.event === 'room_full');
  assert.ok(full);
  assert.equal(full.clients, 2);
  assert.equal(full.limit, 2);
  assert.equal(full.fullRejected, 1);
  assert.equal(typeof full.roomRef, 'string');
  const raw = JSON.stringify(lines);
  assert.equal(raw.includes('323232') || raw.includes('Ana') || raw.includes('Bia'), false);
});


test('página pública /baixar e ícone com Open Graph para preview no WhatsApp', async (t) => {
  const ctx = await startRelay(t, { publicBaseUrl: 'https://radinho.example' });
  const page = await fetch(`${ctx.base}/baixar`);
  assert.equal(page.status, 200);
  assert.equal(page.headers.get('content-type'), 'text/html; charset=utf-8');
  const html = await page.text();
  assert.ok(html.includes('property="og:title"'));
  assert.ok(html.includes('property="og:description"'));
  assert.ok(html.includes('property="og:image" content="https://radinho.example/radinho-icon.png"'));
  assert.ok(html.includes('name="twitter:card" content="summary"'));
  assert.ok(html.includes('Radinho-latest.apk'));
  const icon = await fetch(`${ctx.base}/radinho-icon.png`);
  assert.equal(icon.status, 200);
  assert.equal(icon.headers.get('content-type'), 'image/png');
  const bytes = Buffer.from(await icon.arrayBuffer());
  assert.deepEqual([...bytes.slice(0, 8)], [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
  const root = await httpGet(ctx.base, '/');
  assert.equal(root.json.endpoints.download, 'GET /baixar');
});


test('roster offline: participante que cai fica listado; leave explícito remove; reconexão não duplica', async (t) => {
  const ctx = await startRelay(t);
  const a = await ctx.connect();
  const b = await ctx.connect();
  await helloOk(a, '565656', 1, 'Ana');
  await helloOk(b, '565656', 2, 'Misa');
  await waitPresence(a, [{ id: 1, name: 'Ana' }, { id: 2, name: 'Misa' }], 2);

  // Queda inesperada (fechou app): Misa fica offline no roster para um novo entrante.
  await b.terminate();
  await b.waitClose();
  await waitPresence(a, [{ id: 1, name: 'Ana' }], 3);
  const c = await ctx.connect();
  const wc = await helloOk(c, '565656', 3, 'Bia');
  assert.equal(wc.id, 3);
  const pc = await waitPresence(c, [{ id: 1, name: 'Ana' }, { id: 3, name: 'Bia' }], 1);
  const misa = pc.peers.find((p) => p.name === 'Misa');
  assert.ok(misa);
  assert.equal(misa.online, false);
  assert.equal(pc.peers.filter((p) => p.name === 'Misa').length, 1);

  // Volta com mesma ownerKey em outro id: remove a entrada offline antiga (não duplica).
  const key = 'misa1234567890abcdef';
  const b2 = await ctx.connect();
  await b2.sendJson({ t: 'hello', v: 1, room: '565656', id: 4, name: 'Misa', ownerKey: key });
  await b2.waitJson((m) => m.t === 'welcome');
  await waitPresence(c, [{ id: 1, name: 'Ana' }, { id: 3, name: 'Bia' }, { id: 4, name: 'Misa' }], 2);

  // Leave explícito remove do roster e os outros recebem removed=[4].
  const before = c.jsonMessages().filter((m) => m && m.t === 'presence').length;
  await b2.sendJson({ t: 'leave', v: 1 });
  await b2.waitClose();
  const withRemoved = await c.waitFor(
    (cl) => cl.jsonMessages().filter((m) => m && m.t === 'presence').slice(before).find((m) => Array.isArray(m.removed) && m.removed.includes(4)) || null,
    'presence removed 4',
  );
  assert.deepEqual(withRemoved.removed, [4]);
  assert.equal(withRemoved.peers.some((p) => p.name === 'Misa'), false);
});


test('canal 287829: Elizael recupera a propriedade mesmo após reinício/entrada de outro', async (t) => {
  const ctx = await startRelay(t);
  const otherKey = 'outro2878291234567890';
  const elizaelKey = 'elizael28782912345678';
  const b = await ctx.connect();
  await b.sendJson({ t: 'hello', v: 1, room: '287829', id: 2, name: 'Outro', ownerKey: otherKey });
  await b.waitJson((m) => m.t === 'welcome');
  const a = await ctx.connect();
  await a.sendJson({ t: 'hello', v: 1, room: '287829', id: 1, name: 'Elizael', ownerKey: elizaelKey });
  const wa = await a.waitJson((m) => m.t === 'welcome');
  assert.equal(wa.id, 1);
  const pa = await waitPresence(a, [{ id: 2, name: 'Outro' }, { id: 1, name: 'Elizael' }], 1);
  assert.equal(pa.owner, 1);
  const pb = await waitPresence(b, [{ id: 2, name: 'Outro' }, { id: 1, name: 'Elizael' }], 2);
  assert.equal(pb.owner, 1);
});


test('persistência: sala, roster e proprietário sobrevivem a reinício do relay', async (t) => {
  const { mkdtempSync } = await import('node:fs');
  const { tmpdir } = await import('node:os');
  const { join } = await import('node:path');
  const dir = mkdtempSync(join(tmpdir(), 'radinho-state-'));
  const stateFile = join(dir, 'state.json');
  const ownerKey = 'elizaelpersist123456';
  const ctx1 = await startRelay(t, { stateFile, keepEmptyRooms: true });
  const a = await ctx1.connect();
  const b = await ctx1.connect();
  await a.sendJson({ t: 'hello', v: 1, room: '287829', id: 1, name: 'Elizael', ownerKey });
  await a.waitJson((m) => m.t === 'welcome');
  await helloOk(b, '287829', 2, 'Misa');
  await waitPresence(a, [{ id: 1, name: 'Elizael' }, { id: 2, name: 'Misa' }], 2);
  await a.close();
  await b.close();
  await ctx1.relay.close();

  // Novo processo/servidor lendo o mesmo arquivo: sala e dono continuam.
  const ctx2 = await startRelay(t, { stateFile, keepEmptyRooms: true });
  const c = await ctx2.connect();
  await c.sendJson({ t: 'hello', v: 1, room: '287829', id: 3, name: 'Elizael', ownerKey });
  await c.waitJson((m) => m.t === 'welcome');
  const pc = await c.waitFor((cl) => {
    const list = cl.jsonMessages().filter((m) => m && m.t === 'presence');
    if (!list.length) return null;
    const last = list[list.length - 1];
    return last.peers && last.peers.length === 2 ? last : null;
  }, 'presence roster persistido');
  assert.ok(pc);
  assert.equal(pc.peers.filter((p) => p.name === 'Elizael').length, 1);
  assert.equal(pc.owner, 3);
  const misa = pc.peers.find((p) => p.name === 'Misa');
  assert.ok(misa);
  assert.equal(misa.online, false);
});


test('admin: lista salas e garante proprietário por nome com token', async (t) => {
  const ctx = await startRelay(t, { adminToken: 'segredo-admin' });
  const a = await ctx.connect();
  await a.sendJson({ t: 'hello', v: 1, room: '654321', id: 1, name: 'Elizael', ownerKey: 'elizael1234567890abcd' });
  await a.waitJson((m) => m.t === 'welcome');
  const b = await ctx.connect();
  await helloOk(b, '654321', 2, 'Outro');
  const noAuth = await fetch(`${ctx.base}/admin/rooms`);
  assert.equal(noAuth.status, 404);
  const list = await fetch(`${ctx.base}/admin/rooms`, { headers: { 'x-admin-key': 'segredo-admin' } });
  const json = await list.json();
  const room = json.rooms.find((r) => r.code === '654321');
  assert.equal(room.ownerName, 'Elizael');
  const claim = await fetch(`${ctx.base}/admin/claim`, { method: 'POST', headers: { 'x-admin-key': 'segredo-admin', 'Content-Type': 'application/json' }, body: JSON.stringify({ name: 'Elizael' }) });
  assert.equal(claim.status, 200);
});


test('canal 799070 reservado ao Elizael: outro não toma e Elizael recupera', async (t) => {
  const ctx = await startRelay(t, { adminToken: 'adm' });
  const a = await ctx.connect();
  await a.sendJson({ t: 'hello', v: 1, room: '799070', id: 1, name: 'Outro', ownerKey: 'outrokey1234567890ab' });
  await a.waitJson((m) => m.t === 'welcome');
  let pres = await waitPresence(a, [{ id: 1, name: 'Outro' }], 1);
  assert.equal(pres.owner, null);
  const b = await ctx.connect();
  await b.sendJson({ t: 'hello', v: 1, room: '799070', id: 2, name: 'Elizael', ownerKey: 'elizaelkey1234567890' });
  await b.waitJson((m) => m.t === 'welcome');
  pres = await waitPresence(b, [{ id: 1, name: 'Outro' }, { id: 2, name: 'Elizael' }], 1);
  assert.equal(pres.owner, 2);
  const claim = await fetch(`${ctx.base}/admin/claim`, { method: 'POST', headers: { 'x-admin-key': 'adm', 'Content-Type': 'application/json' }, body: JSON.stringify({ name: 'Elizael', room: '799070', force: true }) });
  assert.equal(claim.status, 200);
});


test('GET /channels lista somente canais em que o nome participa (roster do servidor)', async (t) => {
  const ctx = await startRelay(t);
  const a = await ctx.connect();
  await a.sendJson({ t: 'hello', v: 1, room: '654321', id: 1, name: 'Elizael', ownerKey: 'elizael1234567890abcd' });
  await a.waitJson((m) => m.t === 'welcome');
  const b = await ctx.connect();
  await helloOk(b, '111111', 2, 'Outro');
  const c = await ctx.connect();
  await helloOk(c, '799070', 3, 'elizael');
  const unknown = await (await fetch(`${ctx.base}/channels?name=Ninguem`)).json();
  assert.deepEqual(unknown.rooms, []);
  const res = await (await fetch(`${ctx.base}/channels?name=Elizael`)).json();
  const codes = res.rooms.map((r) => r.code).sort();
  assert.deepEqual(codes, ['654321', '799070']);
  const ownerEntry = res.rooms.find((r) => r.code === '654321');
  assert.equal(ownerEntry.owner, true);
});
