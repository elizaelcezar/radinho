// Servidor de retransmissão de voz do Radinho — protocolo v1 (PROTOCOLO.md).
// Sem framework web: node:http + ws (noServer). Salas em memória, sem banco,
// sem histórico e sem gravação de áudio.

import http from 'node:http';
import { STATUS_CODES } from 'node:http';
import { createHash } from 'node:crypto';
import { existsSync, mkdirSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import { dirname } from 'node:path';
import { performance } from 'node:perf_hooks';
import { WebSocket, WebSocketServer } from 'ws';

export const VERSION = '1.3.3';
export const SERVICE_NAME = 'radinho-relay';

export const DEFAULTS = Object.freeze({
  host: '0.0.0.0',
  port: 8080,
  helloTimeoutMs: 5000,
  floorMs: 350,
  busyThrottleMs: 250,
  heartbeatMs: 30000,
  statsIntervalMs: 300000,
  maxConnections: 500,
  maxRooms: 500,
  maxClientsPerRoom: 16,
  emptyRoomTtlMs: 120000,
  keepEmptyRooms: true,
  maxPendingHellos: 100,
});

const WS_PATH = '/ws';
const DEFAULT_MAX_CLIENTS_PER_ROOM = 16;
const MAX_PAYLOAD_BYTES = 4096;
const AUDIO_PACKET_BYTES = 325;
const AUDIO_TYPE_BYTE = 0x01;
const AUDIO_DIRECT_TYPE_BYTE = 0x03;
// Janela de silêncio que encerra um turno de fala no log técnico (sem áudio).
const AUDIO_TURN_GAP_MS = 600;
// Limiares para sinalizar possível corte na fala no log técnico.
const AUDIO_CUT_MAX_GAP_MS = 220;
const AUDIO_CUT_MIN_COVERAGE = 0.85;
const MAX_NAME_LENGTH = 24;
const DEFAULT_NAME = 'Convidado';
const ROOM_RE = /^[0-9]{6}$/;
// Canais com proprietário legado corrigido manualmente (código do canal -> nome).
// O participante com esse nome recupera a propriedade ao entrar, mesmo que a
// sala tenha outra ownerKey (ex.: canal 654321 criado pelo Elizael).
const OWNER_NAME_OVERRIDES = Object.freeze({ '654321': 'Elizael', '287829': 'Elizael', '799070': 'Elizael' });
// Controles C0/C1 (\p{Cc}) e formatação Unicode (\p{Cf}: bidi, zero-width etc.).
const CONTROL_OR_FORMAT_RE = /[\p{Cc}\p{Cf}]/gu;
const SERVER_BUSY_MESSAGE = 'Servidor lotado; tente novamente';

// Acima disso o áudio para aquele destinatário é pulado (nunca enfileira áudio
// atrasado). Mensagens de controle não passam por este limite.
const DEFAULT_AUDIO_BACKPRESSURE_BYTES = 8192;

// Limites por conexão. O tráfego normal é ~50 quadros/s de áudio (325 B cada),
// então o bucket de áudio tem folga de 2x na taxa e absorve rajadas de 2 s.
const TEXT_RATE = Object.freeze({ capacity: 20, refillPerSecond: 10 });
const AUDIO_RATE = Object.freeze({ capacity: 100, refillPerSecond: 100 });

const JSON_HEADERS = Object.freeze({
  'Content-Type': 'application/json; charset=utf-8',
  'Cache-Control': 'no-store',
  'X-Content-Type-Options': 'nosniff',
});

const ROOT_DOC = Object.freeze({
  name: SERVICE_NAME,
  service: 'Radinho — servidor de retransmissão de voz',
  version: VERSION,
  protocol: 'radinho-v1',
  endpoints: Object.freeze({
    health: 'GET /health',
    download: 'GET /baixar',
    icon: 'GET /radinho-icon.png',
    channels: 'GET /channels?name=SEU_NOME',
    websocket: 'WS /ws',
  }),
});

const PUBLIC_BASE_URL = 'https://radinho.168.138.247.146.sslip.io';

/** Timestamp ISO no fuso de São Paulo/BR (-03:00), usado nos logs técnicos. */
function saoPauloIso(date = new Date()) {
  const parts = new Intl.DateTimeFormat('en-CA', {
    timeZone: 'America/Sao_Paulo',
    year: 'numeric', month: '2-digit', day: '2-digit',
    hour: '2-digit', minute: '2-digit', second: '2-digit', hour12: false,
  }).formatToParts(date).reduce((acc, p) => { acc[p.type] = p.value; return acc; }, {});
  return `${parts.year}-${parts.month}-${parts.day}T${parts.hour}:${parts.minute}:${parts.second}-03:00`;
}
const APK_LATEST_URL =
  'https://github.com/elizaelcezar/radinho/releases/latest/download/Radinho-latest.apk';
const RADINHO_ICON_PNG = readFileSync(new URL('./assets/radinho-icon.png', import.meta.url));

function downloadPageHtml(baseUrl) {
  const base = baseUrl.replace(/\/$/, '');
  return `<!doctype html>
<html lang="pt-BR">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Radinho — rádio PTT ao vivo</title>
<meta name="description" content="Baixe o Radinho e fale comigo ao vivo.">
<meta property="og:type" content="website">
<meta property="og:site_name" content="Radinho">
<meta property="og:title" content="Radinho — rádio PTT ao vivo">
<meta property="og:description" content="Baixe o Radinho e fale comigo ao vivo.">
<meta property="og:url" content="${base}/baixar">
<meta property="og:image" content="${base}/radinho-icon.png">
<meta property="og:image:type" content="image/png">
<meta property="og:image:width" content="256">
<meta property="og:image:height" content="256">
<meta name="twitter:card" content="summary">
<meta name="twitter:title" content="Radinho — rádio PTT ao vivo">
<meta name="twitter:description" content="Baixe o Radinho e fale comigo ao vivo.">
<meta name="twitter:image" content="${base}/radinho-icon.png">
<style>
body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#07090E;color:#F5F6FB;font-family:system-ui,sans-serif;padding:24px;box-sizing:border-box}
.card{max-width:360px;width:100%;text-align:center}
.icon{width:96px;height:96px;border-radius:24px;display:block;margin:0 auto 16px}
h1{margin:0 0 8px;font-size:28px}
p{margin:0 0 22px;color:#9AA1B2;line-height:1.45}
a.btn{display:inline-block;background:#FF790D;color:#1B0E04;font-weight:700;text-decoration:none;padding:14px 24px;border-radius:16px}
small{display:block;margin-top:16px;color:#9AA1B2}
</style>
</head>
<body>
<div class="card">
<img class="icon" src="${base}/radinho-icon.png" alt="Ícone do Radinho" width="96" height="96">
<h1>Radinho</h1>
<p>Baixe o Radinho e fale comigo ao vivo.</p>
<a class="btn" href="${APK_LATEST_URL}">Baixar APK</a>
<small>Última versão · Android</small>
</div>
</body>
</html>`;
}

const BUSY_FRAME = JSON.stringify({ t: 'busy', v: 1 });

const defaultLogger = {
  info: (line) => console.log(line),
  warn: (line) => console.warn(line),
  error: (line) => console.error(line),
};

/**
 * Cria o servidor HTTP + WebSocket (sem escutar até chamar listen()).
 *
 * @param {object} [options]
 * @param {string} [options.host='0.0.0.0']
 * @param {number} [options.port=8080]
 * @param {number} [options.helloTimeoutMs=5000]
 * @param {number} [options.floorMs=350]
 * @param {number} [options.busyThrottleMs=250]
 * @param {number} [options.heartbeatMs=30000]
 * @param {number} [options.statsIntervalMs=300000]
 * @param {number} [options.audioBackpressureBytes=8192]
 * @param {number} [options.maxConnections=500] conexões WS abertas (inclui pré-hello)
 * @param {number} [options.maxRooms=500] salas simultâneas
 * @param {number} [options.maxPendingHellos=100] conexões WS ainda sem hello
 * @param {number} [options.maxClientsPerRoom=16] participantes por sala
 * @param {number} [options.emptyRoomTtlMs=120000] tempo que uma sala vazia fica reservada
 * @param {boolean} [options.keepEmptyRooms=true] mantém salas vazias permanentemente (persistência)
 * @param {string} [options.stateFile=''] arquivo JSON para persistir salas/donos/roster
 * @param {{info?:Function,warn?:Function,error?:Function}|null} [options.logger]
 */
export function createRelayServer(options = {}) {
  const host = options.host ?? DEFAULTS.host;
  const port = options.port ?? DEFAULTS.port;
  const helloTimeoutMs = options.helloTimeoutMs ?? DEFAULTS.helloTimeoutMs;
  const floorMs = options.floorMs ?? DEFAULTS.floorMs;
  const busyThrottleMs = options.busyThrottleMs ?? DEFAULTS.busyThrottleMs;
  const heartbeatMs = options.heartbeatMs ?? DEFAULTS.heartbeatMs;
  const statsIntervalMs = options.statsIntervalMs ?? DEFAULTS.statsIntervalMs;
  const maxConnections = options.maxConnections ?? DEFAULTS.maxConnections;
  const maxRooms = options.maxRooms ?? DEFAULTS.maxRooms;
  const maxPendingHellos = options.maxPendingHellos ?? DEFAULTS.maxPendingHellos;
  const maxClientsPerRoom = options.maxClientsPerRoom ?? DEFAULT_MAX_CLIENTS_PER_ROOM;
  const emptyRoomTtlMs = options.emptyRoomTtlMs ?? DEFAULTS.emptyRoomTtlMs;
  const keepEmptyRooms = options.keepEmptyRooms ?? DEFAULTS.keepEmptyRooms;
  const stateFile = options.stateFile ?? process.env.RADINHO_STATE_FILE ?? '';
  const adminToken = options.adminToken ?? process.env.RADINHO_ADMIN_TOKEN ?? '';
  const audioBackpressureBytes =
    options.audioBackpressureBytes ?? DEFAULT_AUDIO_BACKPRESSURE_BYTES;
  const logger = options.logger === undefined ? defaultLogger : options.logger;
  const publicBaseUrl = options.publicBaseUrl ?? process.env.RADINHO_PUBLIC_URL ?? PUBLIC_BASE_URL;

  for (const [name, value] of Object.entries({
    helloTimeoutMs,
    floorMs,
    busyThrottleMs,
    heartbeatMs,
    statsIntervalMs,
  })) {
    if (!Number.isFinite(value) || value <= 0) {
      throw new TypeError(`${name} deve ser um número positivo`);
    }
  }
  for (const [name, value] of Object.entries({
    maxConnections,
    maxRooms,
    maxPendingHellos,
    maxClientsPerRoom,
  })) {
    if (!Number.isInteger(value) || value < 1) {
      throw new TypeError(`${name} deve ser um inteiro positivo`);
    }
  }
  if (!Number.isInteger(port) || port < 0 || port > 65535) {
    throw new TypeError('port deve ser um inteiro entre 0 e 65535');
  }
  if (!Number.isFinite(emptyRoomTtlMs) || emptyRoomTtlMs < 0) {
    throw new TypeError('emptyRoomTtlMs deve ser um número >= 0');
  }
  if (!Number.isFinite(audioBackpressureBytes) || audioBackpressureBytes < 0) {
    throw new TypeError('audioBackpressureBytes deve ser um número >= 0');
  }

  /** @type {Map<string, {code: string, clients: Map<WebSocket, object>, floor: {senderId: number, lastAt: number}|null, ownerId: number|null, ownerKey: string|null, blockedIds: Set<number>, blockedNames: Set<string>, deleted: boolean, audioTurns: Map<number, object>}>} */
  const rooms = new Map();
  /** Chave do proprietário por código de sala; preserva o dono mesmo se ele sair e voltar. */
  const ownerTombstones = new Map();

  function persistState() {
    if (!stateFile) return;
    try {
      const roomsOut = [];
      for (const room of rooms.values()) {
        roomsOut.push({
          code: room.code,
          ownerKey: room.ownerKey,
          blockedIds: [...room.blockedIds],
          blockedNames: [...room.blockedNames],
          members: [...room.members.values()].map((m) => ({ id: m.id, name: m.name, ownerKey: m.ownerKey })),
        });
      }
      const payload = JSON.stringify({ version: VERSION, rooms: roomsOut });
      mkdirSync(dirname(stateFile), { recursive: true });
      const tmp = `${stateFile}.tmp`;
      writeFileSync(tmp, payload, 'utf8');
      renameSync(tmp, stateFile);
    } catch (err) {
      emit('error', { event: 'state_persist_error', name: err?.name ?? 'Error' });
    }
  }

  function loadPersistedState() {
    if (!stateFile || !existsSync(stateFile)) return;
    try {
      const data = JSON.parse(readFileSync(stateFile, 'utf8'));
      for (const r of Array.isArray(data?.rooms) ? data.rooms : []) {
        if (typeof r?.code !== 'string' || !ROOM_RE.test(r.code)) continue;
        const members = new Map();
        for (const m of Array.isArray(r.members) ? r.members : []) {
          if (!Number.isInteger(m?.id) || m.id < 1 || m.id > 65535) continue;
          members.set(m.id, {
            id: m.id,
            name: sanitizeName(m?.name),
            ownerKey: typeof m?.ownerKey === 'string' ? m.ownerKey : null,
            online: false,
          });
        }
        rooms.set(r.code, {
          code: r.code,
          clients: new Map(),
          floor: null,
          ownerId: null,
          ownerKey: typeof r.ownerKey === 'string' ? r.ownerKey : null,
          blockedIds: new Set(Array.isArray(r.blockedIds) ? r.blockedIds.filter(Number.isInteger) : []),
          blockedNames: new Set(Array.isArray(r.blockedNames) ? r.blockedNames.filter((x) => typeof x === 'string') : []),
          deleted: false,
          audioTurns: new Map(),
          members,
          peakClients: 0,
          fullRejected: 0,
          backpressureSkips: 0,
        });
      }
    } catch (err) {
      emit('error', { event: 'state_load_error', name: err?.name ?? 'Error' });
    }
  }
  loadPersistedState();
  /** @type {Set<object>} todas as conexões WebSocket abertas (inclusive pré-hello) */
  const connections = new Set();

  const counters = {
    connectionsTotal: 0,
    hellosAccepted: 0,
    audioFramesAccepted: 0,
    audioDirectFramesAccepted: 0,
    audioBusyDrops: 0,
    audioBackpressureSkips: 0,
    errorsSent: 0,
    rateLimited: 0,
    upgradesRejected: 0,
    socketErrors: 0,
    handlerErrors: 0,
  };

  let closing = false;
  let closePromise = null;
  let listenPromise = null;
  let heartbeatTimer = null;
  let statsTimer = null;
  let lastStatsFingerprint = '';

  function emit(level, fields) {
    if (!logger) return;
    const fn = logger[level];
    if (typeof fn !== 'function') return;
    try {
      // Apenas campos agregados/técnicos: nunca nomes, salas, áudio ou IPs.
      fn.call(logger, JSON.stringify(fields));
    } catch {
      // Logging nunca deve derrubar o relay.
    }
  }

  function countOpenClients() {
    let n = 0;
    for (const c of connections) {
      if (c.ws.readyState === WebSocket.OPEN) n += 1;
    }
    return n;
  }

  function countPendingHellos() {
    let n = 0;
    for (const c of connections) {
      if (!c.joined && c.ws.readyState === WebSocket.OPEN) n += 1;
    }
    return n;
  }

  function stats() {
    return {
      rooms: rooms.size,
      clients: countOpenClients(),
      ...counters,
    };
  }

  // --------------------------------------------------------------------- HTTP

  const server = http.createServer((req, res) => {
    Promise.resolve()
      .then(() => handleHttp(req, res))
      .catch((err) => {
        counters.handlerErrors += 1;
        emit('error', { event: 'http_handler_error', name: err?.name ?? 'Error' });
        try {
          if (!res.headersSent) {
            sendJson(res, 500, { t: 'error', code: 'internal_error', message: 'Erro interno' });
          } else {
            res.destroy();
          }
        } catch {
          try {
            res.destroy();
          } catch {
            /* ignore */
          }
        }
      });
  });

  // Extrai o caminho de um request-target de origem (/caminho?query), sem
  // interpretar //host como URL absoluta. Retorna null se não começar com /.
  function pathnameOf(rawUrl) {
    if (typeof rawUrl !== 'string' || rawUrl[0] !== '/') return null;
    const q = rawUrl.indexOf('?');
    return q === -1 ? rawUrl : rawUrl.slice(0, q);
  }

  async function handleHttp(req, res) {
    const pathname = pathnameOf(req.url);
    const known = pathname === '/' || pathname === '/health' || pathname === '/baixar' || pathname === '/radinho-icon.png' || pathname === '/channels' || pathname === '/admin/rooms' || pathname === '/admin/claim';
    if (!known) {
      sendJson(res, 404, { t: 'error', code: 'not_found', message: 'Rota não encontrada' });
      return;
    }
    if (req.method !== 'GET' && req.method !== 'HEAD' && !(pathname === '/admin/claim' && req.method === 'POST')) {
      sendJson(
        res,
        405,
        { t: 'error', code: 'method_not_allowed', message: 'Use GET' },
        { Allow: 'GET, HEAD' },
      );
      return;
    }
    if (pathname === '/health') {
      sendJson(res, 200, {
        ok: true,
        service: SERVICE_NAME,
        version: VERSION,
        rooms: rooms.size,
        clients: countOpenClients(),
      });
      return;
    }
    if (pathname === '/baixar') {
      const html = downloadPageHtml(publicBaseUrl);
      res.writeHead(200, {
        'Content-Type': 'text/html; charset=utf-8',
        'Cache-Control': 'public, max-age=300',
        'X-Content-Type-Options': 'nosniff',
        'Content-Length': Buffer.byteLength(html),
      });
      res.end(req.method === 'HEAD' ? undefined : html);
      return;
    }
    if (pathname === '/radinho-icon.png') {
      res.writeHead(200, {
        'Content-Type': 'image/png',
        'Cache-Control': 'public, max-age=86400',
        'X-Content-Type-Options': 'nosniff',
        'Content-Length': RADINHO_ICON_PNG.length,
      });
      res.end(req.method === 'HEAD' ? undefined : RADINHO_ICON_PNG);
      return;
    }
    if (pathname === '/channels') {
      const qIndex = typeof req.url === 'string' ? req.url.indexOf('?') : -1;
      const params = new URLSearchParams(qIndex === -1 ? '' : req.url.slice(qIndex + 1));
      const wanted = sanitizeName(params.get('name') ?? '').toLowerCase();
      const out = [];
      if (wanted) {
        for (const room of rooms.values()) {
          if (room.deleted) continue;
          if ([...room.blockedNames].some((n) => n.toLowerCase() === wanted)) continue;
          const member = [...room.members.values()].find((m) => m.name.toLowerCase() === wanted);
          if (!member) continue;
          out.push({
            code: room.code,
            owner: room.ownerKey !== null && member.ownerKey === room.ownerKey,
          });
        }
      }
      sendJson(res, 200, { rooms: out });
      return;
    }
    if (pathname === '/admin/rooms' || pathname === '/admin/claim') {
      if (!adminToken || req.headers['x-admin-key'] !== adminToken) {
        sendJson(res, 404, { t: 'error', code: 'not_found', message: 'Rota não encontrada' });
        return;
      }
      if (pathname === '/admin/rooms' && req.method === 'GET') {
        const out = [];
        for (const room of rooms.values()) {
          const ownerMember = room.ownerKey
            ? [...room.members.values()].find((m) => m.ownerKey === room.ownerKey) ?? null
            : null;
          out.push({
            code: room.code,
            ownerName: ownerMember?.name ?? null,
            lockedOwnerName: OWNER_NAME_OVERRIDES[room.code] ?? null,
            ownerKeySet: Boolean(room.ownerKey),
            clients: room.clients.size,
            members: [...room.members.values()].map((m) => ({ id: m.id, name: m.name, online: m.online, hasKey: Boolean(m.ownerKey), isOwner: room.ownerKey !== null && m.ownerKey === room.ownerKey })),
          });
        }
        sendJson(res, 200, { rooms: out });
        return;
      }
      if (pathname === '/admin/claim' && req.method === 'POST') {
        const body = await new Promise((resolve) => {
          let b = '';
          req.on('data', (chunk) => { b += chunk; if (b.length > 4096) req.destroy(); });
          req.on('end', () => resolve(b));
          req.on('error', () => resolve(''));
        });
        let payload = {};
        try { payload = JSON.parse(body || '{}'); } catch { payload = {}; }
        const wantedName = String(payload.name ?? '').trim().toLowerCase();
        const roomCode = typeof payload.room === 'string' ? payload.room : null;
        const changed = [];
        if (wantedName) {
          for (const room of rooms.values()) {
            if (roomCode && room.code !== roomCode) continue;
            const member = [...room.members.values()].find((m) => m.name.toLowerCase() === wantedName && m.ownerKey !== null);
            if (!member) {
              if (payload.force === true && roomCode && (room.ownerKey !== null || room.ownerId !== null)) {
                room.ownerKey = null;
                room.ownerId = null;
                changed.push(room.code);
                broadcastPresence(room);
              }
              continue;
            }
            if (room.ownerKey !== member.ownerKey || (room.ownerId !== null && room.ownerId !== member.id)) {
              room.ownerKey = member.ownerKey;
              const online = [...room.clients.values()].find((c) => c.ownerKey === member.ownerKey);
              room.ownerId = online ? online.id : null;
              changed.push(room.code);
              broadcastPresence(room);
            }
          }
          if (changed.length) persistState();
        }
        sendJson(res, 200, { changed });
        return;
      }
      sendJson(res, 405, { t: 'error', code: 'method_not_allowed', message: 'Use GET/POST' });
      return;
    }
    sendJson(res, 200, ROOT_DOC);
  }

  function sendJson(res, status, payload, extraHeaders) {
    const body = JSON.stringify(payload);
    res.writeHead(status, {
      ...JSON_HEADERS,
      'Content-Length': Buffer.byteLength(body),
      ...extraHeaders,
    });
    res.end(body);
  }

  // TCP sem Nagle em todo socket aceito (HTTP e WebSocket).
  server.on('connection', (socket) => {
    try {
      socket.setNoDelay(true);
    } catch {
      /* ignore */
    }
    socket.on('error', () => {
      counters.socketErrors += 1;
    });
  });

  // --------------------------------------------------------------------- WS

  const wss = new WebSocketServer({
    noServer: true,
    maxPayload: MAX_PAYLOAD_BYTES,
    perMessageDeflate: false,
    clientTracking: true,
  });

  wss.on('connection', (ws) => {
    try {
      onConnection(ws);
    } catch (err) {
      counters.handlerErrors += 1;
      emit('error', { event: 'connection_handler_error', name: err?.name ?? 'Error' });
      try {
        ws.terminate();
      } catch {
        /* ignore */
      }
    }
  });

  wss.on('error', (err) => {
    counters.socketErrors += 1;
    emit('error', { event: 'ws_server_error', code: err?.code ?? 'ERR' });
  });

  function rejectUpgrade(socket, status, code, message) {
    if (socket.destroyed) return;
    const body = JSON.stringify({ t: 'error', v: 1, code, message });
    const reason = STATUS_CODES[status] ?? 'Error';
    const response = [
      `HTTP/1.1 ${status} ${reason}`,
      'Content-Type: application/json; charset=utf-8',
      'Cache-Control: no-store',
      'X-Content-Type-Options: nosniff',
      'Connection: close',
      `Content-Length: ${Buffer.byteLength(body)}`,
      '',
      body,
    ].join('\r\n');
    // O socket é encerrado após a resposta; se o par não fechar, é destruído.
    const timer = setTimeout(() => {
      try {
        socket.destroy();
      } catch {
        /* ignore */
      }
    }, 1000);
    timer.unref?.();
    socket.once('close', () => clearTimeout(timer));
    try {
      socket.end(response);
    } catch {
      clearTimeout(timer);
      try {
        socket.destroy();
      } catch {
        /* ignore */
      }
    }
  }

  server.on('upgrade', (req, socket, head) => {
    socket.on('error', () => {
      counters.socketErrors += 1;
    });
    try {
      if (closing) {
        counters.upgradesRejected += 1;
        rejectUpgrade(socket, 503, 'unavailable', 'Servidor encerrando');
        return;
      }
      // App nativo (OkHttp) não envia Origin; navegadores enviam. Recusar
      // qualquer Origin não vazio evita cross-site WebSocket hijacking.
      const originHeader = req.headers.origin;
      const hasOrigin = Array.isArray(originHeader)
        ? originHeader.some((value) => String(value).trim() !== '')
        : typeof originHeader === 'string' && originHeader.trim() !== '';
      if (hasOrigin) {
        counters.upgradesRejected += 1;
        rejectUpgrade(
          socket,
          403,
          'forbidden_origin',
          'Conexões WebSocket com cabeçalho Origin não são aceitas',
        );
        return;
      }
      const pathname = pathnameOf(req.url);
      if (pathname === null) {
        counters.upgradesRejected += 1;
        rejectUpgrade(socket, 400, 'bad_request', 'Requisição inválida');
        return;
      }
      if (pathname !== WS_PATH) {
        counters.upgradesRejected += 1;
        rejectUpgrade(socket, 404, 'not_found', 'WebSocket disponível apenas em /ws');
        return;
      }
      // Limites globais antiabuso: conexões abertas (inclui pré-hello) e
      // conexões aguardando hello. A sala só é checada no handleHello.
      if (
        countOpenClients() >= maxConnections ||
        countPendingHellos() >= maxPendingHellos
      ) {
        counters.upgradesRejected += 1;
        rejectUpgrade(socket, 503, 'server_busy', SERVER_BUSY_MESSAGE);
        return;
      }
      wss.handleUpgrade(req, socket, head, (ws) => {
        wss.emit('connection', ws, req);
      });
    } catch (err) {
      counters.handlerErrors += 1;
      emit('error', { event: 'upgrade_handler_error', name: err?.name ?? 'Error' });
      try {
        socket.destroy();
      } catch {
        /* ignore */
      }
    }
  });

  function sendRaw(conn, payload) {
    const ws = conn.ws;
    if (ws.readyState !== WebSocket.OPEN) return;
    try {
      ws.send(payload);
    } catch {
      counters.socketErrors += 1;
    }
  }

  function sendJsonTo(conn, obj) {
    sendRaw(conn, JSON.stringify(obj));
  }

  function fail(conn, code, message, closeCode = 1008) {
    if (conn.closing) return;
    conn.closing = true;
    if (conn.helloTimer) {
      clearTimeout(conn.helloTimer);
      conn.helloTimer = null;
    }
    counters.errorsSent += 1;
    sendJsonTo(conn, { t: 'error', v: 1, code, message });
    const ws = conn.ws;
    const force = setTimeout(() => {
      try {
        ws.terminate();
      } catch {
        /* ignore */
      }
    }, 1000);
    force.unref?.();
    ws.once('close', () => clearTimeout(force));
    try {
      if (ws.readyState === WebSocket.OPEN) ws.close(closeCode, code);
    } catch {
      try {
        ws.terminate();
      } catch {
        /* ignore */
      }
    }
  }

  // ws 8.x: ao exceder maxPayload o receiver emite 'error' e o ws fecha com
  // 1009. Interceptamos antes (prepend) ainda em OPEN para avisar too_large.
  function watchTooLarge(conn) {
    const receiver = conn.ws._receiver;
    if (!receiver || typeof receiver.prependListener !== 'function') return;
    receiver.prependListener('error', (err) => {
      if (conn.closing) return;
      if (!err || err.message !== 'Max payload size exceeded') return;
      conn.closing = true;
      if (conn.helloTimer) {
        clearTimeout(conn.helloTimer);
        conn.helloTimer = null;
      }
      counters.errorsSent += 1;
      sendJsonTo(conn, {
        t: 'error',
        v: 1,
        code: 'too_large',
        message: 'Mensagem maior que 4096 bytes',
      });
      const ws = conn.ws;
      const force = setTimeout(() => {
        try {
          ws.terminate();
        } catch {
          /* ignore */
        }
      }, 1000);
      force.unref?.();
      ws.once('close', () => clearTimeout(force));
    });
  }

  // --------------------------------------------------------------- conexão

  function onConnection(ws) {
    try {
      ws._socket?.setNoDelay(true);
    } catch {
      /* ignore */
    }
    const now = performance.now();
    const conn = {
      ws,
      joined: false,
      closing: false,
      alive: true,
      room: null,
      id: 0,
      name: '',
      // Destino de áudio direto (tipo 0x03); null = falar para o canal toda.
      dmTarget: null,
      helloTimer: null,
      lastBusyAt: -Infinity,
      textBucket: makeBucket(TEXT_RATE, now),
      audioBucket: makeBucket(AUDIO_RATE, now),
    };
    connections.add(conn);
    counters.connectionsTotal += 1;

    conn.helloTimer = setTimeout(() => {
      if (!conn.joined && !conn.closing) {
        fail(conn, 'bad_hello', 'Hello não recebido a tempo');
      }
    }, helloTimeoutMs);
    conn.helloTimer.unref?.();

    ws.on('pong', () => {
      conn.alive = true;
    });
    ws.on('error', () => {
      counters.socketErrors += 1;
    });
    ws.on('close', () => {
      cleanupConnection(conn);
    });
    ws.on('message', (data, isBinary) => {
      try {
        handleMessage(conn, data, isBinary);
      } catch (err) {
        // Um cliente nunca deve derrubar o servidor.
        counters.handlerErrors += 1;
        emit('error', { event: 'message_handler_error', name: err?.name ?? 'Error' });
        conn.closing = true;
        try {
          ws.close(1011, 'internal_error');
        } catch {
          /* ignore */
        }
        const force = setTimeout(() => {
          try {
            ws.terminate();
          } catch {
            /* ignore */
          }
        }, 1000);
        force.unref?.();
        ws.once('close', () => clearTimeout(force));
      }
    });

    watchTooLarge(conn);
  }

  function makeBucket(rate, now) {
    return { tokens: rate.capacity, capacity: rate.capacity, refillPerSecond: rate.refillPerSecond, last: now };
  }

  function takeToken(bucket, now) {
    const elapsedSec = (now - bucket.last) / 1000;
    if (elapsedSec > 0) {
      bucket.tokens = Math.min(bucket.capacity, bucket.tokens + elapsedSec * bucket.refillPerSecond);
      bucket.last = now;
    }
    if (bucket.tokens >= 1) {
      bucket.tokens -= 1;
      return true;
    }
    return false;
  }

  function rateLimit(conn) {
    counters.rateLimited += 1;
    fail(conn, 'rate_limited', 'Muitas mensagens; tente novamente mais tarde');
  }

  function handleMessage(conn, data, isBinary) {
    if (conn.closing) return;
    if (conn.ws.readyState !== WebSocket.OPEN) return;
    const now = performance.now();
    if (isBinary) {
      if (!takeToken(conn.audioBucket, now)) {
        rateLimit(conn);
        return;
      }
      handleAudio(conn, data, now);
    } else {
      if (!takeToken(conn.textBucket, now)) {
        rateLimit(conn);
        return;
      }
      handleText(conn, data);
    }
  }

  function handleText(conn, data) {
    let msg;
    try {
      msg = JSON.parse(data.toString('utf8'));
    } catch {
      if (!conn.joined) {
        fail(conn, 'bad_hello', 'Primeira mensagem deve ser hello em JSON válido');
      }
      // Após o hello, JSON inválido é ignorado.
      return;
    }

    const isObject = msg !== null && typeof msg === 'object' && !Array.isArray(msg);

    if (!conn.joined) {
      if (!isObject || msg.t !== 'hello') {
        fail(conn, 'bad_hello', 'Primeira mensagem deve ser hello');
        return;
      }
      handleHello(conn, msg);
      return;
    }

    if (!isObject) return;
    if (msg.t === 'ping') {
      sendJsonTo(conn, { t: 'pong', v: 1 });
      return;
    }
    if (msg.t === 'dm') {
      handleDirectTarget(conn, msg);
      return;
    }
    if (msg.t === 'name') {
      handleRename(conn, msg);
      return;
    }
    if (msg.t === 'kick' || msg.t === 'block') {
      handleOwnerRemove(conn, msg, msg.t === 'block');
      return;
    }
    if (msg.t === 'delete') {
      handleOwnerDelete(conn, msg);
      return;
    }
    if (msg.t === 'leave') {
      conn.leaving = true;
      cleanupConnection(conn);
      try { conn.ws.close(1000, 'leave'); } catch { /* ignore */ }
      return;
    }
    // hello repetido e mensagens desconhecidas são ignorados.
  }

  function handleRename(conn, msg) {
    if (msg.v !== 1 || typeof msg.name !== 'string') return;
    const raw = msg.name.replace(CONTROL_OR_FORMAT_RE, '').trim();
    if (!raw) return;
    const name = sanitizeName(msg.name);
    if (name === conn.name) return;
    conn.name = name;
    const room = conn.room;
    if (room && !room.deleted) {
      const member = room.members.get(conn.id);
      if (member) member.name = name;
      persistState();
      broadcastPresence(room);
    }
  }

  function handleOwnerRemove(conn, msg, block) {
    const room = conn.room;
    if (!room || conn.closing) return;
    if (room.ownerId !== conn.id) {
      sendJsonTo(conn, { t: 'error', v: 1, code: 'not_owner', message: 'Apenas o proprietário do canal pode fazer isso' });
      return;
    }
    if (msg.v !== 1 || !Number.isInteger(msg.target) || msg.target < 1 || msg.target > 65535 || msg.target === conn.id) {
      return;
    }
    let target = null;
    for (const c of room.clients.values()) {
      if (c.id === msg.target) { target = c; break; }
    }
    if (!target) return;
    room.members.delete(target.id);
    persistState();
    if (block) {
      room.blockedIds.add(target.id);
      room.blockedNames.add(target.name);
      fail(target, 'blocked', 'Você foi bloqueado neste canal pelo proprietário');
    } else {
      fail(target, 'kicked', 'Você foi removido do canal pelo proprietário');
    }
  }

  function handleOwnerDelete(conn, msg) {
    const room = conn.room;
    if (!room || conn.closing) return;
    if (room.ownerId !== conn.id) {
      sendJsonTo(conn, { t: 'error', v: 1, code: 'not_owner', message: 'Apenas o proprietário do canal pode fazer isso' });
      return;
    }
    if (msg.v !== 1) return;
    deleteRoom(room);
  }

  function rememberOwner(room) {
    if (!room.ownerKey) return;
    ownerTombstones.set(room.code, room.ownerKey);
    while (ownerTombstones.size > maxRooms * 2) {
      const first = ownerTombstones.keys().next().value;
      if (first === undefined) break;
      ownerTombstones.delete(first);
    }
  }

  function deleteRoom(room) {
    if (room.deleted) return;
    if (room.emptyTimer) { clearTimeout(room.emptyTimer); room.emptyTimer = null; }
    flushRoomAudioTurns(room);
    room.deleted = true;
    ownerTombstones.delete(room.code);
    rooms.delete(room.code);
    persistState();
    for (const c of [...room.clients.values()]) {
      fail(c, 'room_deleted', 'O canal foi encerrado pelo proprietário');
    }
  }

  function handleDirectTarget(conn, msg) {
    // Fail-closed: qualquer comando inválido limpa o destino (volta a exigir novo dm).
    if (msg.v !== 1 || !Number.isInteger(msg.to) || msg.to < 0 || msg.to > 65535) {
      conn.dmTarget = null;
      return;
    }
    if (msg.to === 0) {
      conn.dmTarget = null;
      return;
    }
    const room = conn.room;
    if (!room || msg.to === conn.id) {
      conn.dmTarget = null;
      return;
    }
    let target = null;
    for (const c of room.clients.values()) {
      if (c.id === msg.to) {
        target = c;
        break;
      }
    }
    conn.dmTarget = target ? target.id : null;
  }

  function sanitizeName(input) {
    if (typeof input !== 'string') return DEFAULT_NAME;
    let name = input.replace(CONTROL_OR_FORMAT_RE, '').trim();
    if (name.length === 0) return DEFAULT_NAME;
    const chars = Array.from(name);
    if (chars.length > MAX_NAME_LENGTH) {
      name = chars.slice(0, MAX_NAME_LENGTH).join('').trim();
    }
    return name.length === 0 ? DEFAULT_NAME : name;
  }

  function handleHello(conn, msg) {
    if (msg.v !== 1) {
      fail(conn, 'bad_hello', 'Versão do protocolo não suportada');
      return;
    }
    const roomCode = msg.room;
    if (typeof roomCode !== 'string' || !ROOM_RE.test(roomCode)) {
      fail(conn, 'bad_room', 'Sala deve ter exatamente 6 dígitos');
      return;
    }
    const id = msg.id;
    if (!Number.isInteger(id) || id < 1 || id > 65535) {
      fail(conn, 'bad_id', 'ID deve ser inteiro entre 1 e 65535');
      return;
    }
    const name = sanitizeName(msg.name);
    const ownerKey = typeof msg.ownerKey === 'string' && /^[A-Za-z0-9_-]{8,64}$/.test(msg.ownerKey)
      ? msg.ownerKey
      : null;

    let room = rooms.get(roomCode);
    if (room && room.emptyTimer) { clearTimeout(room.emptyTimer); room.emptyTimer = null; }
    if (room && (room.blockedIds.has(id) || room.blockedNames.has(name))) {
      fail(conn, 'blocked', 'Você foi bloqueado neste canal pelo proprietário');
      return;
    }
    if (!room && rooms.size >= maxRooms) {
      fail(conn, 'server_busy', SERVER_BUSY_MESSAGE);
      return;
    }
    if (room && room.clients.size >= maxClientsPerRoom) {
      room.fullRejected += 1;
      // Log de lotação: referência pseudônima da sala, sem nomes/IPs.
      emit('warn', {
        event: 'room_full',
        roomRef: logRef(roomCode),
        clients: room.clients.size,
        peak: room.peakClients,
        limit: maxClientsPerRoom,
        fullRejected: room.fullRejected,
      });
      fail(conn, 'room_full', `Sala cheia (máximo de ${maxClientsPerRoom} participantes)`);
      return;
    }

    let assignedId = id;
    if (room) {
      // Reconexão do mesmo aparelho/canal (mesma ownerKey ou mesmo id offline):
      // remove a entrada/conexão antiga para não duplicar/“eu offline”.
      let existing = null;
      if (ownerKey !== null) {
        for (const m of room.members.values()) {
          if (m.ownerKey === ownerKey) { existing = m; break; }
        }
      }
      if (existing === null) {
        const byId = room.members.get(id);
        if (byId && !byId.online) existing = byId;
      }
      if (existing !== null && existing.ownerKey !== null && ownerKey !== null && existing.ownerKey !== ownerKey) {
        existing = null;
      }
      if (existing !== null) {
        for (const c of [...room.clients.values()]) {
          if (c !== conn && (c.id === existing.id || (ownerKey !== null && c.ownerKey === ownerKey))) {
            room.clients.delete(c.ws);
            c.joined = false;
            c.room = null;
            fail(c, 'replaced', 'Você entrou em outra conexão neste canal');
          }
        }
        room.audioTurns.delete(existing.id);
        if (room.floor && room.floor.senderId === existing.id) room.floor = null;
        room.members.delete(existing.id);
      }
      assignedId = id;
      while (roomHasId(room, assignedId) || room.members.has(assignedId)) {
        assignedId = assignedId >= 65535 ? 1 : assignedId + 1;
      }
    } else {
      const remembered = ownerTombstones.get(roomCode) ?? null;
      room = {
        code: roomCode,
        clients: new Map(),
        floor: null,
        ownerId: null,
        ownerKey: remembered ?? ownerKey,
        blockedIds: new Set(),
        blockedNames: new Set(),
        deleted: false,
        audioTurns: new Map(),
        members: new Map(),
        peakClients: 0,
        fullRejected: 0,
        backpressureSkips: 0,
      };
      rooms.set(roomCode, room);
    }

    // Remove entradas antigas do mesmo id/ownerKey do roster antes de inserir a atual.
    for (const [mid, m] of room.members) {
      if (mid === assignedId || (ownerKey !== null && m.ownerKey === ownerKey)) room.members.delete(mid);
    }
    room.members.set(assignedId, { id: assignedId, name, ownerKey, online: true });
    conn.joined = true;
    conn.id = assignedId;
    conn.name = name;
    conn.room = room;
    conn.ownerKey = ownerKey;
    conn.leaving = false;
    const forcedOwner = OWNER_NAME_OVERRIDES[roomCode];
    if (!forcedOwner) {
      if (room.ownerKey === null) {
        // Sala nova ou legada sem chave: quem apresenta a primeira ownerKey vira dono
        // (permite o criador recuperar canais criados antes do recurso); sem chave,
        // o primeiro a entrar vira dono como antes.
        if (ownerKey !== null) {
          room.ownerKey = ownerKey;
          room.ownerId = assignedId;
        } else if (room.ownerId === null) {
          room.ownerId = assignedId;
        }
      } else if (ownerKey !== null && ownerKey === room.ownerKey) {
        // Criador voltou: recupera a propriedade mesmo que outro id/participante exista.
        room.ownerId = assignedId;
      }
    } else if (name.toLowerCase() === forcedOwner.toLowerCase()) {
      // Correção administrativa: garante a propriedade ao dono legítimo do canal.
      if (ownerKey !== null) room.ownerKey = ownerKey;
      room.ownerId = assignedId;
    }
    if (conn.helloTimer) {
      clearTimeout(conn.helloTimer);
      conn.helloTimer = null;
    }
    // Map mantém a ordem estável de entrada na sala.
    room.clients.set(conn.ws, conn);
    if (room.clients.size > room.peakClients) room.peakClients = room.clients.size;
    emit('info', {
      event: 'room_occupancy',
      roomRef: logRef(roomCode),
      clients: room.clients.size,
      peak: room.peakClients,
      limit: maxClientsPerRoom,
      fullRejected: room.fullRejected,
    });
    counters.hellosAccepted += 1;

    persistState();
    sendJsonTo(conn, { t: 'welcome', v: 1, id: assignedId, room: roomCode });
    broadcastPresence(room, conn);
  }

  function roomHasId(room, id) {
    for (const c of room.clients.values()) {
      if (c.id === id) return true;
    }
    return false;
  }

  function broadcastPresence(room, includeOfflineFor = null, removedIds = null) {
    const onlinePeers = [];
    const fullPeers = [];
    for (const m of room.members.values()) {
      if (m.online) onlinePeers.push({ id: m.id, name: m.name });
      fullPeers.push(m.online ? { id: m.id, name: m.name } : { id: m.id, name: m.name, online: false });
    }
    const removed = removedIds && removedIds.length ? removedIds : null;
    for (const c of room.clients.values()) {
      const peers = c === includeOfflineFor ? fullPeers : onlinePeers;
      const payload = JSON.stringify({ t: 'presence', v: 1, peers, owner: room.ownerId, ...(removed ? { removed } : {}) });
      sendRaw(c, payload);
    }
  }

  function logRef(value) {
    return createHash('sha256').update(String(value)).digest('hex').slice(0, 10);
  }

  function closeAudioTurn(room, speakerId, endPerf = null) {
    const turn = room.audioTurns.get(speakerId);
    if (!turn) return;
    room.audioTurns.delete(speakerId);
    const end = endPerf ?? turn.lastAt;
    const durationMs = Math.max(0, end - turn.startedPerf);
    const expectedFrames = Math.max(1, Math.round(durationMs / 20));
    const coverage = turn.frames / expectedFrames;
    const avgGapMs = turn.gapCount > 0 ? turn.gapMsSum / turn.gapCount : 0;
    const cutSuspected =
      turn.lostFrames >= 2 ||
      turn.maxGapMs > AUDIO_CUT_MAX_GAP_MS ||
      (durationMs >= 200 && coverage < AUDIO_CUT_MIN_COVERAGE);
    const listeners = Math.max(0, room.clients.size - 1);
    // Log técnico do turno: nunca inclui amostras/áudio, só metadados para avaliar cortes.
    emit('info', {
      event: 'audio_turn',
      // Referências pseudônimas: nunca registra nome da pessoa nem código da sala.
      roomRef: logRef(room.code),
      speakerRef: logRef(`${room.code}|${speakerId}|${turn.name}`),
      kind: turn.direct ? 'direct' : 'broadcast',
      startedAt: turn.startedAtIso,
      durationMs: Math.round(durationMs),
      frames: turn.frames,
      expectedFrames,
      coverage: Number(coverage.toFixed(2)),
      lostFrames: turn.lostFrames,
      seqGapEvents: turn.seqGapEvents,
      outOfOrder: turn.outOfOrder,
      duplicates: turn.duplicates,
      maxGapMs: Math.round(turn.maxGapMs),
      avgGapMs: Number(avgGapMs.toFixed(1)),
      listeners,
      roomPeak: room.peakClients,
      roomLimit: maxClientsPerRoom,
      backpressureSkips: Math.max(0, room.backpressureSkips - (turn.bpStart ?? 0)),
      cutSuspected,
    });
  }

  function flushStaleAudioTurns(room, now) {
    for (const [speakerId, turn] of room.audioTurns) {
      if (now - turn.lastAt > AUDIO_TURN_GAP_MS) closeAudioTurn(room, speakerId, turn.lastAt);
    }
  }

  function recordAudioFrame(room, conn, data, now, direct) {
    // Fecha turnos antigos antes de contabilizar o quadro atual.
    flushStaleAudioTurns(room, now);
    let turn = room.audioTurns.get(conn.id);
    if (!turn) {
      turn = {
        name: conn.name,
        direct,
        startedPerf: now,
        lastAt: now,
        startedAtIso: saoPauloIso(),
        frames: 0,
        lastSeq: null,
        lostFrames: 0,
        seqGapEvents: 0,
        outOfOrder: 0,
        duplicates: 0,
        maxGapMs: 0,
        gapMsSum: 0,
        gapCount: 0,
        bpStart: room.backpressureSkips,
      };
      room.audioTurns.set(conn.id, turn);
    }
    turn.name = conn.name;
    turn.direct = direct;
    const seq = data.readUInt16BE(3);
    if (turn.lastSeq !== null) {
      const delta = (seq - turn.lastSeq + 65536) % 65536;
      if (delta === 0) {
        turn.duplicates += 1;
      } else if (delta >= 32768) {
        turn.outOfOrder += 1;
      } else if (delta > 1) {
        turn.lostFrames += delta - 1;
        turn.seqGapEvents += 1;
      }
      const gapMs = now - turn.lastAt;
      if (gapMs > turn.maxGapMs) turn.maxGapMs = gapMs;
      turn.gapMsSum += gapMs;
      turn.gapCount += 1;
    }
    turn.frames += 1;
    turn.lastSeq = seq;
    turn.lastAt = now;
  }

  function flushRoomAudioTurns(room) {
    for (const speakerId of [...room.audioTurns.keys()]) closeAudioTurn(room, speakerId);
  }

  function handleAudio(conn, data, now) {
    if (!conn.joined) {
      fail(conn, 'bad_hello', 'Envie hello antes de qualquer áudio');
      return;
    }
    if (
      data.length !== AUDIO_PACKET_BYTES ||
      (data[0] !== AUDIO_TYPE_BYTE && data[0] !== AUDIO_DIRECT_TYPE_BYTE)
    ) {
      fail(conn, 'bad_audio', 'Pacote de áudio inválido (esperado 325 bytes, tipo 0x01 ou 0x03)');
      return;
    }

    const room = conn.room;
    const direct = data[0] === AUDIO_DIRECT_TYPE_BYTE;
    let directTarget = null;
    if (direct) {
      // Áudio direto só vai para o destino escolhido; se ele saiu/é inválido, descarta.
      // Nunca há fallback para broadcast (privacidade fail-closed).
      if (conn.dmTarget === null) return;
      for (const c of room.clients.values()) {
        if (c.id === conn.dmTarget && c !== conn) {
          directTarget = c;
          break;
        }
      }
      if (directTarget === null) {
        conn.dmTarget = null;
        return;
      }
    }
    let floor = room.floor;
    if (floor !== null && now - floor.lastAt > floorMs) {
      floor = null;
      room.floor = null;
    }

    if (floor === null) {
      room.floor = { senderId: conn.id, lastAt: now };
    } else if (floor.senderId === conn.id) {
      floor.lastAt = now;
    } else {
      // Outro participante está falando: descarta e avisa no máximo 1x a cada
      // busyThrottleMs (sem tocar no lastAt de quem detém o floor).
      counters.audioBusyDrops += 1;
      if (now - conn.lastBusyAt >= busyThrottleMs) {
        conn.lastBusyAt = now;
        sendRaw(conn, BUSY_FRAME);
      }
      return;
    }

    recordAudioFrame(room, conn, data, now, direct);
    // Sobrescreve o senderId com o id autenticado desta conexão. Cópia de 325 B
    // por quadro aceito; sem decodificar áudio e sem armazenar conteúdo.
    const packet = Buffer.allocUnsafe(AUDIO_PACKET_BYTES);
    data.copy(packet);
    packet.writeUInt16BE(conn.id, 1);
    if (direct) {
      counters.audioDirectFramesAccepted += 1;
      relayAudioTo(directTarget, packet, room);
    } else {
      counters.audioFramesAccepted += 1;
      relayAudio(room, conn, packet);
    }
  }

  function relayAudioTo(target, packet, room = null) {
    if (!target) return;
    const ws = target.ws;
    if (ws.readyState !== WebSocket.OPEN) return;
    if (ws.bufferedAmount > audioBackpressureBytes) {
      counters.audioBackpressureSkips += 1;
      if (room) room.backpressureSkips += 1;
      return;
    }
    try {
      ws.send(packet, { binary: true });
    } catch {
      counters.socketErrors += 1;
    }
  }

  function relayAudio(room, sender, packet) {
    for (const c of room.clients.values()) {
      if (c === sender) continue; // nunca ecoa ao remetente
      relayAudioTo(c, packet, room);
    }
  }

  function cleanupConnection(conn) {
    if (!connections.delete(conn)) return;
    if (conn.helloTimer) {
      clearTimeout(conn.helloTimer);
      conn.helloTimer = null;
    }
    if (!conn.joined) return;

    const room = conn.room;
    conn.joined = false;
    conn.room = null;
    conn.dmTarget = null;
    closeAudioTurn(room, conn.id);
    room.clients.delete(conn.ws);
    if (room.deleted) return;
    const wasLeaving = Boolean(conn.leaving);
    if (wasLeaving) {
      room.members.delete(conn.id);
    } else {
      const member = room.members.get(conn.id);
      if (member) member.online = false;
    }
    const empty = room.clients.size === 0;
    if (empty) {
      flushRoomAudioTurns(room);
      rememberOwner(room);
      if (!keepEmptyRooms) {
        if (emptyRoomTtlMs <= 0) {
          rooms.delete(room.code);
        } else {
          if (room.emptyTimer) clearTimeout(room.emptyTimer);
          room.emptyTimer = setTimeout(() => {
            if (room.clients.size === 0) rooms.delete(room.code);
          }, emptyRoomTtlMs);
          room.emptyTimer.unref?.();
        }
        persistState();
        return;
      }
    }
    if (room.ownerId === conn.id) {
      if (room.ownerKey) {
        rememberOwner(room);
        room.ownerId = conn.clients?.[0]?.id ?? null;
        room.ownerId = null;
      } else {
        room.ownerId = room.clients.values().next().value?.id ?? null;
      }
    }
    if (empty) {
      persistState();
      return;
    }
    if (room.floor && room.floor.senderId === conn.id) {
      room.floor = null;
    }
    emit('info', {
      event: 'room_occupancy',
      roomRef: logRef(room.code),
      clients: room.clients.size,
      peak: room.peakClients,
      limit: maxClientsPerRoom,
      fullRejected: room.fullRejected,
    });
    // Quem falava em privado para este participante precisa escolher outro destino.
    for (const c of room.clients.values()) {
      if (c.dmTarget === conn.id) c.dmTarget = null;
    }
    persistState();
    broadcastPresence(room, null, wasLeaving ? [conn.id] : null);
  }

  // ------------------------------------------------------------- heartbeat

  function heartbeatTick() {
    for (const conn of connections) {
      const ws = conn.ws;
      if (ws.readyState !== WebSocket.OPEN) continue;
      if (!conn.alive) {
        try {
          ws.terminate();
        } catch {
          /* ignore */
        }
        continue;
      }
      conn.alive = false;
      try {
        ws.ping();
      } catch {
        /* ignore */
      }
    }
  }

  function statsTick() {
    const nowPerf = performance.now();
    for (const room of rooms.values()) flushStaleAudioTurns(room, nowPerf);
    const s = stats();
    const fingerprint = Object.values(s).join('/');
    if (fingerprint === lastStatsFingerprint) return;
    lastStatsFingerprint = fingerprint;
    emit('info', { event: 'stats', ...s });
  }

  // ----------------------------------------------------------- ciclo de vida

  function listen() {
    if (closing) return Promise.reject(new Error('Servidor encerrado'));
    if (listenPromise) return listenPromise;
    listenPromise = new Promise((resolve, reject) => {
      const onError = (err) => {
        server.removeListener('listening', onListening);
        reject(err);
      };
      const onListening = () => {
        server.removeListener('error', onError);
        const address = server.address();
        heartbeatTimer = setInterval(heartbeatTick, heartbeatMs);
        heartbeatTimer.unref?.();
        if (statsIntervalMs > 0) {
          statsTimer = setInterval(statsTick, statsIntervalMs);
          statsTimer.unref?.();
        }
        // Sem host/IP nem qualquer dado de cliente: só a porta efetiva.
        emit('info', {
          event: 'listening',
          port: address && typeof address === 'object' ? address.port : port,
        });
        resolve(address);
      };
      server.once('error', onError);
      server.once('listening', onListening);
      server.listen(port, host);
    });
    return listenPromise;
  }

  server.on('error', (err) => {
    emit('error', { event: 'http_server_error', code: err?.code ?? 'ERR' });
  });

  function waitForAllClosed(conns, timeoutMs) {
    const pending = conns.filter((c) => c.ws.readyState !== WebSocket.CLOSED);
    if (pending.length === 0) return Promise.resolve();
    return new Promise((resolve) => {
      let remaining = pending.length;
      const timer = setTimeout(resolve, timeoutMs);
      timer.unref?.();
      for (const c of pending) {
        c.ws.once('close', () => {
          remaining -= 1;
          if (remaining === 0) {
            clearTimeout(timer);
            resolve();
          }
        });
      }
    });
  }

  function close() {
    if (closePromise) return closePromise;
    closing = true;
    if (heartbeatTimer) {
      clearInterval(heartbeatTimer);
      heartbeatTimer = null;
    }
    if (statsTimer) {
      clearInterval(statsTimer);
      statsTimer = null;
    }
    closePromise = (async () => {
      const open = [...connections];
      for (const conn of open) {
        conn.closing = true;
        if (conn.helloTimer) {
          clearTimeout(conn.helloTimer);
          conn.helloTimer = null;
        }
        const ws = conn.ws;
        try {
          if (ws.readyState === WebSocket.OPEN) ws.close(1001, 'server_shutdown');
        } catch {
          /* ignore */
        }
      }
      await waitForAllClosed(open, 300);
      for (const conn of [...connections]) {
        try {
          conn.ws.terminate();
        } catch {
          /* ignore */
        }
      }
      await waitForAllClosed([...connections], 300);
      if (server.listening) {
        await new Promise((resolve) => {
          // Conexões TCP ociosas (sem requisição/upgrade) não podem segurar o
          // encerramento; em último caso são destruídas após 250 ms.
          const forceTimer = setTimeout(() => server.closeAllConnections?.(), 250);
          forceTimer.unref?.();
          server.close(() => {
            clearTimeout(forceTimer);
            resolve();
          });
          server.closeIdleConnections?.();
        });
      }
      server.closeAllConnections?.();
      try {
        wss.close();
      } catch {
        /* ignore */
      }
      for (const room of rooms.values()) {
        if (room.emptyTimer) clearTimeout(room.emptyTimer);
      }
      rooms.clear();
      emit('info', { event: 'shutdown', ...stats() });
    })();
    return closePromise;
  }

  return {
    server,
    wss,
    listen,
    close,
    address: () => server.address(),
    stats,
  };
}
