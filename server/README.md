# Radinho — servidor de retransmissão (relay)

Servidor de retransmissão de voz do Radinho para o modo **Internet/dados móveis**
(WebSocket). Ele permite falar a grandes distâncias pelo sinal de dados da
operadora (4G/5G): recebe os pacotes de áudio de quem está falando e os repassa
**imediatamente** aos demais participantes da mesma sala, sem gravar nada.

- Implementa o contrato de `../docs/PROTOCOLO.md` (v1), incluindo a seção 6
  (latência e fluidez): floor de **350 ms**, aviso `busy` no máximo 1 a cada
  **250 ms**, sem compressão extra, `TCP_NODELAY` e backpressure por áudio.
- Node.js 20+ (ESM, `"type":"module"`), dependência única: `ws` 8.x.
- Sem framework web (apenas `node:http` + `ws` em modo `noServer`), sem banco,
  sem histórico e sem gravação de áudio.

## Estrutura

```text
server/
├── src/
│   ├── relay.js        # createRelayServer(...) — HTTP + WebSocket + salas em memória
│   └── index.js        # entrada: lê PORT/HOST, inicia e faz shutdown gracioso
├── test/
│   └── relay.test.js   # testes de integração (node:test + cliente ws, porta efêmera)
├── package.json
├── package-lock.json
├── Dockerfile          # pronto para Dokploy (node:22-alpine, usuário node)
├── .dockerignore
└── README.md
```

## Rodar localmente

Requisitos: Node.js 20 ou superior (testado com Node 26) e npm.

```bash
cd server
npm ci          # instala exatamente o que está no package-lock.json
npm test        # node --test — testes de integração
npm start       # node src/index.js — sobe em http://0.0.0.0:8080
```

Verificação rápida com o servidor rodando:

```bash
curl -i http://127.0.0.1:8080/health
# {"ok":true,"service":"radinho-relay","version":"1.3.2","rooms":0,"clients":0}

curl -i http://127.0.0.1:8080/
# {"name":"radinho-relay","service":"Radinho — servidor de retransmissão de voz","version":"1.3.2","protocol":"radinho-v1","endpoints":{"health":"GET /health","websocket":"WS /ws"}}
```

Exemplo mínimo de cliente local (salve como `cliente.mjs` dentro de `server/`
para aproveitar o `ws` instalado):

```js
import { WebSocket } from 'ws';

const url = process.env.RADINHO_URL ?? 'ws://127.0.0.1:8080/ws';
const ws = new WebSocket(url, { perMessageDeflate: false });

ws.on('open', () => {
  ws.send(JSON.stringify({ t: 'hello', v: 1, room: '123456', id: 1234, name: 'Ana' }));
});
ws.on('message', (data, isBinary) => {
  console.log(isBinary ? `áudio: ${data.length} bytes` : data.toString());
});
ws.on('close', (code, reason) => console.log('fechou', code, reason.toString()));
```

## Variáveis de ambiente

| Variável | Padrão | Descrição |
| --- | --- | --- |
| `PORT` | `8080` | Porta HTTP/WebSocket interna do container/processo. |
| `HOST` | `0.0.0.0` | Interface de escuta. |
| `NODE_ENV` | `production` (Dockerfile) | Modo de execução. |

Não há outras variáveis de ambiente obrigatórias, nem arquivo `.env`/segredos.
Todos os limites têm padrão no código; para testes ou ajustes programáticos,
`createRelayServer({ ... })` aceita:

| Opção | Padrão | Descrição |
| --- | --- | --- |
| `host` / `port` | `'0.0.0.0'` / `8080` | Escuta (`port: 0` usa porta efêmera). |
| `helloTimeoutMs` | `5000` | Prazo para o primeiro quadro ser `hello`. |
| `floorMs` | `350` | Tempo sem áudio após o qual o floor é liberado. |
| `busyThrottleMs` | `250` | Intervalo mínimo entre avisos `busy` para o mesmo remetente. |
| `heartbeatMs` | `30000` | Intervalo do ping WebSocket de controle do servidor. |
| `statsIntervalMs` | `300000` | Intervalo do log agregado (só loga se algo mudou). |
| `maxClientsPerRoom` | `16` | Limite de participantes por sala (configurável; padrão 16). |
| `audioBackpressureBytes` | `8192` | Limite de `bufferedAmount` por destinatário para pular áudio. |
| `maxConnections` | `500` | Máximo de conexões WebSocket abertas (inclui pré-hello). Inteiro positivo. |
| `maxRooms` | `500` | Máximo de salas simultâneas. Inteiro positivo. |
| `maxPendingHellos` | `100` | Máximo de conexões WebSocket aguardando `hello`. Inteiro positivo. |
| `logger` | console (`info`/`warn`/`error`) | `null` desliga os logs. |

`maxConnections`, `maxRooms` e `maxPendingHellos` são validados no início:
valores que não sejam inteiros positivos lançam `TypeError`.

`createRelayServer` retorna `{ server, wss, listen(), close(), address(), stats() }`.
`listen()` resolve com o `address()` efetivo; `close()` encerra conexões e servidor.

## HTTP

Todas as respostas são JSON (`Content-Type: application/json; charset=utf-8`,
`Cache-Control: no-store`, `X-Content-Type-Options: nosniff`), sem CORS e sem HTML.

| Rota | Método | Resposta |
| --- | --- | --- |
| `/health` | `GET` (ou `HEAD`) | `200` `{"ok":true,"service":"radinho-relay","version":"1.3.2","rooms":<n>,"clients":<n>}` |
| `/` | `GET` (ou `HEAD`) | `200` com nome, versão, protocolo e endpoints. |
| qualquer outra rota | — | `404` JSON `{"t":"error","code":"not_found",...}`. |
| `/` ou `/health` com outro método | — | `405` JSON `{"t":"error","code":"method_not_allowed",...}`. |

- `rooms`: salas ativas (com pelo menos 1 participante).
- `clients`: conexões WebSocket abertas, inclusive as que ainda não enviaram `hello`.
- WebSocket é aceito **somente** em `/ws`. Upgrade em qualquer outro caminho
  recebe `404` JSON e o socket é encerrado; upgrade inválido é recusado pela
  própria `ws` com `400`.
- Upgrade com cabeçalho `Origin` **não vazio** é recusado com `403` JSON
  (`{"t":"error","v":1,"code":"forbidden_origin","message":"..."}`) e o socket é
  encerrado, como proteção contra cross-site WebSocket hijacking. O app Android
  (OkHttp) não envia `Origin`; `Origin` vazio é tratado como ausente.
- Limites globais: se o total de conexões WebSocket abertas (incluindo
  pré-hello) for ≥ `maxConnections`, ou se as conexões ainda sem `hello` forem
  ≥ `maxPendingHellos`, o upgrade em `/ws` é recusado com `503` JSON
  (`{"t":"error","v":1,"code":"server_busy","message":"Servidor lotado; tente novamente"}`)
  e o socket é encerrado. Todas as recusas de upgrade contam em
  `upgradesRejected` (visível em `stats()`).

## WebSocket (`/ws`)

- `maxPayload: 4096` bytes, `perMessageDeflate: false`.
- Primeiro quadro em até **5 s** deve ser texto JSON
  `{"t":"hello","v":1,"room":"123456","id":1234,"name":"Ana"}`.
- Texto = JSON; binário = pacote de áudio de **325 bytes** começando com `0x01`
  (sala) ou `0x03` (direto/privado)
  (`[tipo][senderId uint16 BE][seq uint16 BE][320 bytes G.711 µ-law]`).
- Erros durante o handshake/uso: `{"t":"error","v":1,"code":"...","message":"..."}`
  seguido de fechamento (normalmente `1008`).

### Mensagens

Servidor → cliente: `welcome`, `presence` (lista completa, na ordem estável de
entrada), `busy`, `pong`, `error`.

Cliente → servidor: `hello` (primeira e única), `ping` (→ `{"t":"pong","v":1}`),
`dm` (destino do áudio direto; `to:0` limpa) e pacotes binários de áudio de sala
(`0x01`) ou direto (`0x03`). `hello` repetido, JSON inválido após o hello e tipos
desconhecidos são ignorados.

### Proprietário da sala (`kick` / `block` / `delete`)

- `presence` inclui `owner` (id do proprietário). O primeiro participante da
  sala é o proprietário; ao sair, o próximo na ordem de entrada assume.
- `{"t":"kick","v":1,"target":<id>}` remove o alvo (`error`/`kicked`, close 1008).
- `{"t":"block","v":1,"target":<id>}` remove e bloqueia o alvo
  (`error`/`blocked`); nova entrada na mesma sala com o mesmo id ou nome é
  recusada com `blocked` (bloqueio em memória enquanto a sala existir; sem
  contas, não é autenticação forte).
- `{"t":"delete","v":1}` apaga a sala e fecha todos com `error`/`room_deleted`.
- Comandos de não-proprietário recebem `error`/`not_owner` e não alteram a sala.

### Áudio direto (`dm` + `0x03`)

- `{"t":"dm","v":1,"to":<id>}` só vale para participante presente na **mesma
  sala** e diferente do remetente; `{"t":"dm","v":1,"to":0}` limpa e volta ao
  broadcast normal.
- Comando inválido (versão errada, `to` não inteiro/fora de `0..65535`,
  inexistente, de outra sala ou igual ao remetente) limpa o destino.
- Pacote `0x03` sem destino válido é descartado (**fail-closed**, nunca vira
  broadcast). Se o destino sair, o destino de quem falava com ele é limpo.
- O contador `audioDirectFramesAccepted` em `stats()` acompanha os quadros
  diretos aceitos; `audioFramesAccepted` cobre só os de sala.
- O `senderId` continua sendo sobrescrito pelo id autenticado da conexão; o
  relay entrega o `0x03` apenas ao destino, sem eco ao remetente e respeitando
  backpressure/floor.

### Validação do hello

- `v`: precisa ser `1`; caso contrário `bad_hello`.
- `room`: string com exatamente 6 dígitos (`^[0-9]{6}$`); obrigatório. Erro: `bad_room`.
- `id`: inteiro `1..65535`. Erro: `bad_id`. Se já estiver em uso na sala, o
  servidor atribui o próximo id livre (1..65535, com wrap) e informa no `welcome`.
- `name`: string aparada, sem caracteres de controle C0/C1 (`\p{Cc}`) **nem de
  formatação Unicode** (`\p{Cf}`: bidi/RLO, zero-width/ZWSP/ZWJ, BOM etc.),
  1..24 caracteres (contados por code point, sem quebrar emoji). Se faltar, não
  for string, ficar vazia ou só tiver controles/formatação/espaços, usa
  `"Convidado"`. Nomes maiores são truncados em 24 caracteres após a remoção.
- Sala cheia (16 participantes): `room_full`, o 17º não entra e não gera `presence`.
- Sala nova com `maxRooms` já atingido: `server_busy` (`"Servidor lotado; tente novamente"`)
  e fechamento `1008`; salas existentes continuam aceitando até 16 participantes.

### Códigos de erro e fechamento

| `code` | Quando | Resposta / fechamento |
| --- | --- | --- |
| `bad_hello` | 1º quadro não é `hello` JSON v1 (JSON inválido, binário, `ping` etc.) ou timeout de hello. | `1008` |
| `bad_room` | `room` ausente ou fora de `^[0-9]{6}$`. | `1008` |
| `room_full` | Sala já tem 16 participantes. | `1008` |
| `bad_id` | `id` não é inteiro em `1..65535`. | `1008` |
| `too_large` | Mensagem acima de 4096 bytes. | `1009` (fechado pela `ws` após o erro) |
| `rate_limited` | Flood: buckets de taxa esgotados. | `1008` |
| `bad_audio` | Binário após o hello com tamanho ≠ 325 ou primeiro byte fora de `0x01`/`0x03` (extensão deste servidor; o contrato não define código específico para pacote malformado). | `1008` |
| `server_busy` | `hello` para sala **nova** com `maxRooms` atingido (`"Servidor lotado; tente novamente"`). Também é o código do `503` JSON quando o upgrade é recusado por `maxConnections`/`maxPendingHellos`. | `1008` (WS) ou HTTP `503` (upgrade) |
| `forbidden_origin` | Upgrade WebSocket com cabeçalho `Origin` não vazio (cross-site WebSocket hijacking). | HTTP `403` JSON, socket encerrado |

Outros fechamentos: `1001` (`server_shutdown`, encerramento gracioso), `1011`
(erro interno inesperado no handler), `1000`/`1007` (fechamento normal do
cliente / UTF-8 inválido pela `ws`).

### Limites e proteções

- **Sala**: máximo 16 clientes; sala vazia é removida imediatamente; sem estado
  em disco.
- **Limites globais antiabuso** (padrões; configuráveis em `createRelayServer`):
  `maxConnections` 500 conexões WS abertas (incluindo pré-hello),
  `maxPendingHellos` 100 conexões ainda sem `hello` e `maxRooms` 500 salas
  simultâneas. Excesso: upgrade → HTTP `503` JSON `server_busy`; `hello` para
  sala nova → erro `server_busy` + fechamento `1008`. Salas existentes continuam
  aceitando até 8; ao fechar conexões/salas os limites são liberados na hora.
- **Origin**: upgrade com `Origin` não vazio → HTTP `403` JSON
  `forbidden_origin` + socket encerrado (proteção contra cross-site WebSocket
  hijacking em navegadores). O app nativo não envia `Origin`.
- **Floor**: um transmissor por vez por sala. O floor pertence ao último
  `senderId` aceito enquanto chegarem quadros dele com intervalo ≤ **350 ms**;
  depois disso fica livre. Quadros de outro participante são descartados e o
  remetente recebe `{"t":"busy","v":1}` no máximo 1 vez a cada **250 ms**.
  Quando quem detém o floor sai, o floor é liberado na hora.
- **IDs**: os bytes 1–2 de cada pacote aceito são sobrescritos com o id
  autenticado da conexão; o remetente nunca recebe o próprio áudio; o áudio
  nunca é decodificado.
- **Taxa por conexão** (token bucket): texto 20 mensagens de rajada e 10/s;
  áudio 100 quadros de rajada e 100/s (o tráfego normal é 50 quadros/s, então
  há 2x de folga e rajadas de ~2 s são absorvidas). Ao exceder: `rate_limited`
  e fechamento `1008`.
- **Heartbeat**: o servidor envia ping WebSocket a cada ~30 s e encerra quem não
  responde; pings do cliente são respondidos automaticamente pela `ws`.
- **Tamanho**: `maxPayload: 4096`. JSON de 4096 bytes é aceito; 4097+ recebe
  `too_large` e fecha com `1009`.
- **Robustez**: erros de socket, JSON inválido, mensagens após fechamento,
  exceções nos handlers HTTP/upgrade/mensagem e falhas de log são capturados;
  um cliente não derruba o servidor. Como última linha de defesa,
  `uncaughtException`/`unhandledRejection` em `index.js` são logados sem PII
  (apenas nome/código do erro), iniciam o encerramento gracioso/forçado com
  hard stop de 5 s e **encerram o processo com código 1** — o servidor não
  continua vivo com estado em memória possivelmente inconsistente. Há proteção
  contra recursão (uma segunda falha durante o encerramento não reentra nem
  gera log em loop) e, se a falha ocorrer durante um shutdown normal, o código
  de saída também passa a ser 1.
- **Shutdown gracioso**: `SIGTERM`/`SIGINT` fecham as conexões (`1001`), forçam
  `terminate` se necessário, fecham o servidor HTTP (inclusive conexões TCP
  ociosas, sem travar) e saem com código 0 (hard stop de 5 s com código 1 se o
  fechamento travar).

### Latência e fluidez (seção 6 do protocolo)

- `perMessageDeflate: false` no servidor (e o app deve usar o mesmo): o payload
  já é G.711 µ-law a 128 kbit/s; compressão só adicionaria atraso.
- **Relay por quadro, em streaming**: cada binário recebido é validado e
  retransmitido **na mesma chamada do evento de mensagem**, sem timers, lotes,
  filas, pré-buffer ou noção de "fala completa". O primeiro quadro chega ao
  receptor enquanto o transmissor ainda está falando.
- **Trabalho mínimo por quadro**: sem decodificar áudio, sem logar conteúdo, sem
  contadores por destinatário; apenas uma cópia de 325 bytes para sobrescrever
  `senderId` (não mutamos o buffer de entrada) e um `ws.send` por destinatário.
- **TCP_NODELAY**: `socket.setNoDelay(true)` em todo socket TCP aceito pelo
  servidor HTTP (o que cobre também os sockets promovidos a WebSocket) e
  novamente na conexão WebSocket. O cliente também deve usar `TCP_NODELAY`.
- **Backpressure**: antes de enviar áudio a um participante, se
  `ws.bufferedAmount > 8192`, o quadro é **pulado para aquele participante**
  (não é enfileirado); mensagens de controle (`welcome`, `presence`, `busy`,
  `pong`, `error`) nunca são puladas. Assim um receptor lento não acumula áudio
  atrasado nem atrasa os demais. No app, o equivalente é descartar quadros
  antigos quando a fila de reprodução passar de ~120 ms.
- **Hang time curto**: floor expira em 350 ms; `busy` limitado a 250 ms para não
  inundar o cliente que tentou falar durante a fala de outro.

## Deploy no Dokploy (VPS Linux + Cloudflare Tunnel existente)

O servidor é um processo HTTP/WebSocket simples, sem estado externo. O
`Dockerfile` já está pronto:

- base `node:22-alpine`, `WORKDIR /app`, `npm ci --omit=dev` com
  `package.json` + `package-lock.json`, cópia apenas de `src/`;
- usuário não-root `USER node`;
- `ENV NODE_ENV=production PORT=8080 HOST=0.0.0.0`, `EXPOSE 8080`;
- `HEALTHCHECK` a cada 30 s via `node -e "fetch('http://127.0.0.1:' + (process.env.PORT || 8080) + '/health')..."`;
- `CMD ["node", "src/index.js"]`.

Passos no Dokploy (o operador configura no painel; o servidor não altera nada
disso):

1. Criar um serviço/aplicação do tipo **Dockerfile** apontando para este
   repositório com diretório/contexto `server/` (Dockerfile em `server/Dockerfile`).
2. Porta interna do container: **8080**. Healthcheck: `GET /health` (o
   `HEALTHCHECK` da imagem já faz isso; pode repetir o caminho no Dokploy).
3. Variáveis: nenhuma obrigatória; os padrões `PORT=8080`, `HOST=0.0.0.0`,
   `NODE_ENV=production` já vêm da imagem. Não há volumes, banco ou segredos.
4. Manter **1 réplica** (o estado das salas é em memória; ver limitações).
5. Não publicar a porta 8080 diretamente na internet. O acesso público deve
   passar pelo **Cloudflare Tunnel existente** da VPS, como os demais serviços.

### Exposição pelo Cloudflare Tunnel existente

O túnel, o hostname e o DNS **são definidos pelo operador** no painel da
Cloudflare/Dokploy e **não são criados nem modificados pelo servidor**. O
servidor apenas escuta HTTP/WS na porta interna 8080.

1. No painel Cloudflare Zero Trust → Networks → Tunnels → túnel existente →
   **Public Hostnames** → adicionar um hostname próprio para o Radinho (ex.:
   `radinho.exemplo.com.br`), apontando o *service* para o endereço interno do
   Dokploy/Traefik que encaminha ao container na porta 8080 (ex.:
   `http://<serviço-no-dokploy>:8080` ou o endereço interno já usado pelos
   outros serviços do Dokploy — o operador define o valor correto da instalação).
2. O Cloudflare suporta WebSocket nativamente nesse encaminhamento; não é
   preciso criar outro túnel nem abrir portas adicionais na VPS. Ative/verifique
   "Always Use HTTPS" no hostname. O TLS de ponta (HTTPS/WSS) é terminado no
   edge da Cloudflare; dentro do túnel o tráfego segue para o Dokploy/container
   na rede interna.
3. O timeout de inatividade de WebSocket da Cloudflare (~100 s) é coberto pelo
   heartbeat do servidor (30 s) e pelo ping WebSocket do app (20 s).
4. No app, configure a URL `wss://<hostname>/ws` (ex.: `wss://radinho.exemplo.com.br/ws`).
   Se o usuário digitar apenas o host, o app normaliza para `wss://<host>/ws`
   conforme o protocolo.

> Resumo: hostname, DNS, certificado e túnel são responsabilidade do operador;
> o servidor não cria nem altera nenhum deles. Ele só precisa da porta interna
> 8080 e do caminho `/health` para o healthcheck e `/ws` para o app.

## Segurança e limitações

- **Sem cadastro/autenticação**: o código de 6 dígitos da sala é o único segredo
  de acesso (espaço de 1.000.000 de códigos; não há senha extra). Quem souber ou
  adivinhar o código entra na sala enquanto houver vaga. O rate limit é por
  conexão; não há bloqueio por IP nem limite global de tentativas — se
  necessário, aplique Rate Limiting/WAF na Cloudflare para o hostname.
- **TLS**: o processo não fala TLS; `ws://` só deve ser usado em
  desenvolvimento local. Em produção use sempre `wss://` através do Cloudflare
  Tunnel (ou de um proxy com TLS) e nunca exponha a porta 8080 publicamente.
- **Não é E2EE**: o áudio trafega em G.711 µ-law, que é decodificável se
  alguém tiver acesso ao tráfego dentro do túnel/rede interna ou ao processo.
  O servidor **não decodifica, não armazena e não registra** áudio, mas ele é
  um relay em texto claro na rede interna; a criptografia é a do TLS do edge.
- **Mensagens de controle não são descartadas** por backpressure (requisito do
  protocolo); um cliente que nunca lê o socket pode acumulá-las até o
  heartbeat/timeout encerrá-lo. O áudio, esse sim, é pulado acima de 8 KB.
- **Sem persistência**: sem banco, sem histórico, sem gravação. Reiniciar o
  serviço derruba todas as conexões e salas; o app deve reconectar e reenviar
  `hello`.
- **Instância única**: as salas vivem na memória deste processo. Não há
  coordenação entre réplicas; escalar horizontalmente sem afinidade quebraria
  o relay (mantenha 1 réplica ou use roteamento por sala no futuro).
- **Admin (`/admin/rooms`, `/admin/claim`)**: protegido por `RADINHO_ADMIN_TOKEN`
  (header `x-admin-key`), lista salas/donos/membros e permite garantir
  proprietário por nome em todas as salas persistidas.
- **Persistência permanente (`RADINHO_STATE_FILE`)**: salas, `ownerKey`,
  bloqueios e roster (incluindo offline) são gravados em JSON atômico
  (ex.: `/app/data/state.json`, volume `radinho-state` no Dokploy) e
  restaurados ao reiniciar/redeployar; sala só é removida quando o proprietário
  exclui. `keepEmptyRooms` (padrão `true`) mantém salas vazias.
- **Roster com offline (`presence`)**: participantes que caem ficam listados com
  `online:false` enquanto a sala tiver alguém online; `{"t":"leave","v":1}`
  remove explicitamente o participante e envia `removed:[id]` aos demais.
  Reconexão com mesma `ownerKey`/id substitui a entrada/conexão antiga sem
  duplicar.
- **Logs de lotação (`room_occupancy`/`room_full`)**: a cada entrada/saída e
  recusa por lotação o relay loga `roomRef` pseudônimo, `clients`, `peak`,
  `limit` (`maxClientsPerRoom`) e `fullRejected`; cada `audio_turn` também
  inclui `listeners`, `roomPeak`, `roomLimit` e `backpressureSkips` do turno.
- **Logs técnicos de turno de fala (`audio_turn`)**: a cada turno encerrado o
  relay emite uma linha JSON com `roomRef`/`speakerRef` pseudônimos (hash),
  `kind` (broadcast/direct), `startedAt`, `durationMs`, `frames`,
  `expectedFrames`, `coverage`, `lostFrames`, `seqGapEvents`, `outOfOrder`,
  `duplicates`, `maxGapMs`, `avgGapMs` e `cutSuspected`. Serve para avaliar
  cortes/lacunas sem gravar, armazenar ou registrar o áudio, nomes ou códigos
  de sala — leia pelo log do container no Dokploy.
- **Logs mínimos**: apenas eventos agregados/técnicos em JSON
  (`listening` com a porta, `stats` periódico quando há mudança, `shutdown`
  com totais, e erros com nome/código). Não são registrados nomes, códigos de
  sala, áudio, ids de participantes nem IPs.
- **Sala de 8**: limite fixo no código conforme o protocolo; 9º participante
  recebe `room_full`.
- **Sem CORS**: é WebSocket para o app nativo, não navegador; nenhum cabeçalho
  `Access-Control-Allow-*` é enviado.
- **Origin**: upgrades com cabeçalho `Origin` não vazio são recusados com `403`
  (`forbidden_origin`), o que bloqueia cross-site WebSocket hijacking a partir de
  navegadores; o app Android/OkHttp não envia `Origin` e continua funcionando.
  Isso não é autenticação: clientes não-navegador podem simplesmente omitir
  `Origin`, então a fronteira de acesso continua sendo o hostname/TLS/WAF na
  Cloudflare e o código de 6 dígitos da sala.
- **Limites globais**: `maxConnections`/`maxPendingHellos`/`maxRooms` protegem
  contra esgotamento de memória/salas por conexões ociosas ou criação em massa
  de salas; não substituem rate limiting por IP na Cloudflare.

## Testes

`npm test` executa `node --test` em `test/relay.test.js` com servidor real em
porta efêmera (`127.0.0.1:0`) e clientes `ws`:

- metadados do pacote e padrões do contrato (floor 350 ms, busy 250 ms);
- HTTP `/health`, `/`, 404, 405, cabeçalhos e ausência de CORS;
- upgrade recusado fora de `/ws` (404 JSON);
- `Origin` não vazio → `403` JSON `forbidden_origin` (via `origin` e via
  cabeçalho `Origin`), contagem em `upgradesRejected`; `Origin` vazio e cliente
  sem `Origin` continuam funcionando;
- limites globais: validação de `maxConnections`/`maxRooms`/`maxPendingHellos`
  (inteiros positivos) e comportamento com valores pequenos — `maxConnections=2`
  (inclui pré-hello), `maxPendingHellos=1` e `maxRooms=1` (sala existente ainda
  aceita; vaga liberada ao fechar);
- sem compressão: o servidor não negocia `permessage-deflate` nem quando o
  cliente oferece a extensão;
- `hello` → `welcome` → `presence` (ordem), `/health` e `ping`/`pong`;
- presença com 2 clientes, ordem estável e atualização na saída;
- relay de áudio: `senderId` sobrescrito, 325 bytes preservados, sem eco;
- isolamento entre salas (presença, áudio e floor);
- proprietário: primeiro a entrar é dono, `kick`/`block`/`delete`, `not_owner`,
  bloqueio por id/nome e transferência de dono ao sair;
- áudio direto: `dm` roteia `0x03` só ao destino (sem eco/aos demais), `dm 0`
  volta ao broadcast, comando inválido/inexistente/de outra sala/self é
  fail-closed, destino que sai limpa o alvo e permite novo `dm`, contadores
  `audioFramesAccepted`/`audioDirectFramesAccepted` conferidos;
- sala cheia (9º recebe `room_full` e não gera presença);
- sala inválida, hello inválido, binário antes do hello, nome sanitizado
  (controles C0/C1 e formatação Unicode `\p{Cf}` como RLO/ZWSP/ZWJ/BOM,
  fallback `"Convidado"`, 24 code points), colisão de id com reatribuição e
  wrap, ids inválidos;
- pacote binário com tamanho/tipo inválido (`bad_audio`);
- floor/busy com tempos reais de 350 ms / 250 ms: um transmissor, descarte do
  outro, aviso limitado, liberação após pausa e liberação imediata se quem fala
  sai;
- timeout de hello (com `helloTimeoutMs` curto) e heartbeat WebSocket;
- `hello` repetido, mensagens desconhecidas e JSON inválido após o hello;
- limpeza de sala e contagem em `/health` após desconexões normais e abruptas;
- rate limit de texto e de áudio, e áudio normal a 50 quadros/s sem perdas;
- `maxPayload`: 4096 bytes aceito, 4097 bytes → `too_large` + `1009`;
- backpressure: com `bufferedAmount > 8192` simulado no socket do receptor, o
  áudio é pulado para ele (e não enfileirado), `presence`/`pong` continuam
  chegando e, ao normalizar, só o áudio novo é entregue;
- streaming: B recebe o 1º quadro de A **antes** de A enviar o último, e cada
  quadro chega antes de o próximo ser enviado;
- `TCP_NODELAY`: `setNoDelay(true)` aplicado nos sockets aceitos pelo servidor;
- encerramento gracioso: fecha WS com `1001` mesmo com conexão TCP ociosa
  aberta, sem travar, e `close()` é idempotente;
- logs sem PII (sem nomes, salas, áudio ou IPs) com eventos de início e
  encerramento e totais agregados.
