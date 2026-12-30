// Ponto de entrada do servidor de retransmissão do Radinho.
// Lê PORT (padrão 8080) e HOST (padrão 0.0.0.0), inicia e faz shutdown
// gracioso em SIGTERM/SIGINT.

import { createRelayServer } from './relay.js';

function log(level, fields) {
  const line = JSON.stringify(fields);
  if (level === 'error') console.error(line);
  else if (level === 'warn') console.warn(line);
  else console.log(line);
}

function readPort(raw) {
  if (raw === undefined || raw === '') return 8080;
  if (!/^[0-9]+$/.test(raw)) throw new Error('PORT inválida');
  const value = Number(raw);
  if (!Number.isInteger(value) || value < 0 || value > 65535) {
    throw new Error('PORT inválida');
  }
  return value;
}

let port;
try {
  port = readPort(process.env.PORT);
} catch {
  log('error', { event: 'config_error', variable: 'PORT' });
  process.exit(1);
}
const host = (process.env.HOST ?? '').trim() || '0.0.0.0';

const relay = createRelayServer({ host, port });

relay.listen().catch((err) => {
  log('error', { event: 'listen_failed', code: err?.code ?? err?.name ?? 'ERR' });
  process.exit(1);
});

let shuttingDown = false;
let shutdownExitCode = 0;
async function shutdown(exitCode = 0) {
  if (shuttingDown) {
    // Uma falha fatal durante um shutdown normal (SIGTERM/SIGINT) eleva o
    // código de saída para 1, pois o estado pode estar inconsistente.
    if (exitCode !== 0) shutdownExitCode = 1;
    return;
  }
  shuttingDown = true;
  shutdownExitCode = exitCode;
  // Hard stop ativo (sem unref): se algum cliente travar o fechamento
  // gracioso, o processo sai à força em 5 s com código de falha.
  const hardStop = setTimeout(() => process.exit(1), 5000);
  try {
    await relay.close();
  } catch {
    /* o log de encerramento é feito pelo relay; nunca expor detalhes aqui */
  }
  clearTimeout(hardStop);
  process.exit(shutdownExitCode);
}

process.on('SIGTERM', () => {
  shutdown(0);
});
process.on('SIGINT', () => {
  shutdown(0);
});

// Falhas não tratadas: loga sem PII (nome/código), inicia o encerramento
// gracioso/forçado e sai com código 1 — o processo não continua vivo com
// estado em memória possivelmente inconsistente. `fatalHandling` evita
// recursão (ex.: nova exceção durante o próprio encerramento).
let fatalHandling = false;
function handleFatal(event, err) {
  if (fatalHandling) return;
  fatalHandling = true;
  try {
    log('error', {
      event,
      name: err?.name ?? 'Error',
      code: err?.code ?? null,
    });
  } catch {
    /* ignore */
  }
  shutdown(1);
}

process.on('uncaughtException', (err) => handleFatal('uncaught_exception', err));
process.on('unhandledRejection', (err) => handleFatal('unhandled_rejection', err));
