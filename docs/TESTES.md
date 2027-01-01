# Testes e QA — Radinho 1.4.28

Última atualização: 30/12/2026. Este documento registra o que foi testado, os
resultados reais, as correções feitas após cada rodada de QA e o que ainda
depende de aparelhos físicos.

## 1. Resumo executivo

| Frente | Resultado |
| --- | --- |
| Servidor relay (`server/`) | **50/50 testes** de integração passando (persistência em arquivo/volume incluída); relay 1.3.0 |
| App Android — testes JVM | **97/97 testes** passando (`testDebugUnitTest`), incluindo DSP, `0x03`/`dm`, salas isoladas, salas múltiplas sem duplicatas, modo salvo, abas, proprietário, updater e contatos |
| App Android — lint | **0 erros** (warnings benignos; ver build 1.1.0) |
| App Android — build release | `BUILD SUCCESSFUL`; APK 1.4.28 assinado v2 (`CN=Radinho`) |
| QA independente do app | 1ª rodada (45 testes): aprovado com ressalvas → correções; 2ª rodada (62 testes): aprovado com ressalvas → correções do Automático; 3ª checagem: 11 itens OK + B1–B3 corrigidos → **aprovado com ressalvas** (seção 6) |
| Testes em aparelho físico | **Não executados** (sem emulador/aparelho ou KVM neste ambiente) — roteiro na seção 8 |
| Docker | **Não executado** (binário ausente); Dockerfile validado por inspeção + `npm ci --omit=dev` simulado |

## 2. Ambiente

- Alpine Linux (aarch64), Node.js v26.15.1, npm 12.2.3, JDK 17, Android SDK
  `compileSdk 35` / build-tools 35.0.0, Gradle 8.11.1.
- Sem `/dev/kvm` e sem imagens de sistema Android: não foi possível rodar
  emulador nem instrumentação (`androidTest`).
- O `aapt2` x86_64 do SDK roda via emulação neste sandbox; os builds usam
  `-Pandroid.aapt2FromMavenOverride=/workspace/tools/aapt2`. Isso é específico
  do ambiente e não está no projeto.
- Sem Docker/Podman.

## 3. Servidor relay

Comandos:

```bash
cd server
npm ci
npm test
npm audit --omit=dev
node --check src/relay.js src/index.js test/relay.test.js
```

Resultados:

- `npm test` (1.2.0): **42 testes, 42 pass, 0 fail** (~6 s).
- `npm audit --omit=dev`: **0 vulnerabilidades** (1 dependência de produção:
  `ws@8.23.4`).
- Build de produção simulado: cópia de `package.json`, `package-lock.json` e
  `src/` + `npm ci --omit=dev` (produção) OK; processo real respondeu
  `/health`, fez `hello`/`welcome`/`presence`/`ping`/`pong` e encerrou com
  `SIGTERM` (close `1001`, exit 0). Falhas fatais (`uncaughtException`/
  `unhandledRejection`) agora encerram com código 1 e log sem PII.

### 3.1 QA independente do servidor (1ª rodada — antes do endurecimento)

- 30/30 testes em 4 execuções; 7 cenários E2E independentes aprovados.
- **Streaming:** 1º quadro de A chegou a B em 1,11–2,02 ms, ~169–170 ms antes
  de A enviar o último; 10/10 em ordem, sem duplicação, sem eco, `senderId`
  sobrescrito, 325 B preservados.
- **Carga:** 2 salas × 8 clientes, 450 quadros de 325 B a 50 q/s por ~9 s:
  6.300/6.300 entregas, zero perda/duplicação/ordem; latência de relay
  **p50 1,15 ms · p95 4,76 ms · p99 8,45 ms · máx 32,87 ms**; RSS ~72 MB; CPU
  ~4,3% de 1 núcleo; `/health` limpo depois.
- **Backpressure:** com `bufferedAmount > 8192`, 50 quadros pulados só para o
  receptor lento; outro receptor recebeu 50/50 com p50 0,47 ms; controle
  (`pong`/`busy`/`presence`) continuou chegando; sem backlog antigo ao
  normalizar.
- **Limites/robustez:** hello timeout em 5003 ms; payload 4096 B aceito, 4097 B
  → `too_large` + 1009; binário inválido → `bad_audio`; rate limit sem afetar
  50 q/s; fechamento gracioso com conexão TCP ociosa.
- **Logs:** apenas 2 linhas JSON (`listening`, `shutdown`) sem nome, sala, IP ou
  áudio.
- Veredito: **aprovado com ressalvas** (nenhum crítico/alto; proteção de borda
  Cloudflare recomendada; achados baixos corrigidos em seguida).

### 3.2 Endurecimento pós-QA (implementado e testado)

- `Origin` presente no upgrade → `403 forbidden_origin`.
- Limites globais configuráveis: `maxConnections=500`, `maxRooms=500`,
  `maxPendingHellos=100`; excesso → `503 server_busy` ou `error/server_busy` +
  1008.
- Nomes removem controles C0/C1 e formatação Unicode `Cf` (RLO, ZWSP, ZWJ,
  isolates, BOM).
- `uncaughtException`/`unhandledRejection` → shutdown gracioso/forçado com
  exit 1, sem PII.
- **6 novos testes** (total 36) cobrindo `Origin`, validação dos limites,
  `maxConnections`, `maxPendingHellos`, `maxRooms` e nomes Unicode.

### 3.3 Atualização 1.1.0 — áudio direto e salas

- Novos testes de integração (total 39): `dm` com `0x03` só ao destino e sem
  eco, `dm 0` voltando ao broadcast, fail-closed para `dm` ausente/inválido/
  inexistente/self/versão errada, `dm` não cruza sala, destino que sai limpa o
  alvo e novo `dm` funciona, contadores `audioFramesAccepted` ×
  `audioDirectFramesAccepted`, metadados versão `1.1.0` e isolamento entre
  salas.
- `npm audit --omit=dev`: 0 vulnerabilidades.

### 3.4 Ressalvas operacionais do servidor

- Exige Rate Limiting/WAF no hostname público (Cloudflare) e nunca expor a
  porta 8080; os limites do processo são a última barreira, não substituem
  proteção por IP.
- TLS é terminado no edge (Cloudflare Tunnel); o processo fala HTTP/WS na rede
  interna. Use sempre `wss://`.
- Instância única em memória: reinício derruba as salas; múltiplas réplicas sem
  afinidade quebram o relay.
- `too_large` depende de detalhe interno da `ws` 8.23.4 (fixada no lock); se
  mudar, o cliente ainda fecha com 1009, mas sem o JSON `too_large`.
- Docker build não executado neste ambiente.

## 4. App Android

Comando de build limpo:

```bash
cd /workspace/radinho
./gradlew clean testDebugUnitTest lintDebug assembleRelease --no-daemon \
  -Pandroid.aapt2FromMavenOverride=/workspace/tools/aapt2
```

Resultado (build limpo 1.1.0 em 30/12/2026): **`BUILD SUCCESSFUL`**,
**86 testes, 0 falhas, 0 erros, 0 ignorados**.

| Classe de teste | Testes | Cobertura principal |
| --- | ---: | --- |
| `G711Test` | 5 | µ-law: valores conhecidos, round-trip, SNR |
| `AudioPacketTest` | 10 | pacote 325 B, cabeçalho BE, `0x01`/`0x03`, `withSenderId`, rejeições |
| `ProtocolTest` | 18 | JSON, hello/presence/error, nome/sala/id, URL/TLS, descoberta, IP:porta, `dm`, sala única |
| `LocalHubTest` | 12 | hello/welcome/presence, colisão de id, relay sem eco, floor 350 ms/busy 250 ms, lotação, streaming, peer lento/backpressure, pipe real, `bad_room`, áudio direto/fail-closed/saída do destino |
| `VoiceDspTest` | 7 | EQ de captura/reprodução, leveler/limitador, silêncio/ruído, invariantes de quadro |
| `RoomBookTest` | 4 | migração legada, código+modo, sem duplicatas (preserva modo original), limite de 8 |
| `UpdateReleaseTest` | 3 | parser da release GitHub/APK HTTPS, rejeição de dados inválidos e comparação numérica de versões |
| `PlaybackQueueTest` | 3 | primeiro quadro imediato, limite ~120 ms, descarte do mais antigo |
| `ServicePolicyTest` | 8 | notificação/banner, minimizar x encerrar, backoff, foco de áudio, rótulos de abas |
| `RealtimeTransportTest` | 7 | timeout real com `ServerSocket` (hub e cliente), framing, fechamento, roster autenticado com tag |
| `AutoPolicyTest` | 13 | prioridade Wi‑Fi > BT > Internet, host por `node`, ordem de nome BT, backoff, textos e anúncio `auto`/`node`, legendas de alcance, seleção host × cliente, guarda de tentativa BT, backoff de host, modo inicial AUTO |

- **Lint:** 0 erros; 19 warnings (dependências mais novas, `UseKtx`,
  `UnusedResources`, `InlinedApi` de FGS, `DataExtractionRules`,
  `ObsoleteSdkInt`, `RedundantLabel`, versão de AGP).
- **APK 1.4.13:** `app/build/outputs/apk/release/app-release.apk` (cópia em
  `/workspace/Radinho-1.4.13.apk`) — **11.889.563 bytes**, SHA-256
  `c710229c218486fac30c3b8249b33170ff3872b4eeefe996b6798cca53784bd9`
- **APK 1.4.14:** `app/build/outputs/apk/release/app-release.apk` (cópia em
  `/workspace/Radinho-1.4.14.apk`) — **11.933.739 bytes**, SHA-256
  `560930854afb5e3672a8780cd75ad0b42bde10d3ec3cb9bb9215dccd7d6af7e0`
- **APK 1.4.15:** `app/build/outputs/apk/release/app-release.apk` (cópia em
  `/workspace/Radinho-1.4.15.apk`) — **11.933.739 bytes**, SHA-256
  `b935e8ca881910d03f998c400d69c85c24ddcb1aa4cf1b76c393eb81dd8567b0`
- **APK 1.4.16:** `app/build/outputs/apk/release/app-release.apk` (cópia em
  `/workspace/Radinho-1.4.16.apk`) — **11.933.739 bytes**, SHA-256
  `fa0206a9f983ef1a88a116470b9087cc6028e6e324be4a6562c12cc25532672f`
- **APK 1.4.17:** `app/build/outputs/apk/release/app-release.apk` (cópia em
  `/workspace/Radinho-1.4.17.apk`) — **11.933.783 bytes**, SHA-256
  `a4bfdc27758150e59827b6e534fc05e7fba1819473374aea3a0ed622b00dfc58`
- **APK 1.4.18:** `app/build/outputs/apk/release/app-release.apk` (cópia em
  `/workspace/Radinho-1.4.18.apk`) — **11.933.783 bytes**, SHA-256
  `849aa49eff6fd8207fe5d3c0a5e9b6eb3cffb38d6d8a6af0ef7b11b7d3f5b73c`
- **APK 1.4.19:** `app/build/outputs/apk/release/app-release.apk` (cópia em
  `/workspace/Radinho-1.4.19.apk`) — **11.933.783 bytes**, SHA-256
  `72fa25dc2572bff82cc5bb1e598ec7c86d02e9e834e689f5a79418ebedd141a9`
- **APK 1.4.20:** `app/build/outputs/apk/release/app-release.apk` (cópia em
  `/workspace/Radinho-1.4.20.apk`) — **11.933.783 bytes**, SHA-256
  `2b23887cfd19b3e56cde46cfe193e66c434f848f670ca5ecabfd8c98e2500bd2`
- **APK 1.4.21:** `app/build/outputs/apk/release/app-release.apk` (cópia em
  `/workspace/Radinho-1.4.21.apk`) — **11.934.263 bytes**, SHA-256
  `3fd4e5e29155c7d17dca0ad3632c3242f8b3ca85b0d826783eff0cb9df536fd2`
- **APK 1.4.22:** `app/build/outputs/apk/release/app-release.apk` (cópia em
  `/workspace/Radinho-1.4.22.apk`) — **11.934.263 bytes**, SHA-256
  `81ac24f80373addda5ef078cb6f3d2a1fa93e60736dccdd19767754a6dfc306c`
- **APK 1.4.23:** `app/build/outputs/apk/release/app-release.apk` (cópia em
  `/workspace/Radinho-1.4.23.apk`) — **11934263 bytes**, SHA-256
  `72fe589c9524a219cf2c021d30283bf5aba5e2030605b699157d946b7398e8e2`
  (build com `RADINHO_DEFAULT_RELAY_URL=wss://radinho.168.138.247.146.sslip.io/ws`;
  a URL padrão foi localizada no `classes2.dex` do APK).
  `apksigner`: v2 válido, certificado `CN=Radinho`. `aapt2`: pacote
  `app.radinho.ptt`, versionCode 33, versionName 1.4.28, minSdk 26, targetSdk 35,
  label `Radinho`, `RadioService` `exported=false` / `stopWithTask=false` /
  `foregroundServiceType=0x82` (mediaPlayback|microphone), `MainActivity`
  singleTop, permissões de FGS/notificação/wake lock/microfone/multicast,
  `BLUETOOTH`/`BLUETOOTH_ADMIN` limitadas a API 30 + `BLUETOOTH_CONNECT`,
  `CHANGE_WIFI_MULTICAST_STATE`, `android.hardware.microphone` obrigatório.
  Sem keystore, `local.properties`, `.env` ou segredo dentro do APK/repo
  versionável.

### 4.1 1ª rodada de QA independente do app (45 testes — antes das correções)

Build limpo `BUILD SUCCESSFUL`, 45/45 testes, lint 0 erros, APK v2 válido;
veredito **aprovado com ressalvas**, com estes achados:

- **Alto A1:** timeout de hello/welcome de 5 s não interrompia `InputStream.read()`
  em TCP/RFCOMM (comprovado com `ServerSocket` real: 10 s em vez de 300 ms).
- **Médios:** M1 descoberta UDP sem `MulticastLock`; M2 corrida start × cleanup
  dos hosts; M3 `AudioCapture` sem proteção de exceções e `release()` com
  `runBlocking` na main; M4 escrita bloqueante sem backpressure no hub local;
  M5 `ws://` público aceito em release.
- **Baixos/UX:** S6–S16 e U1–U18 (WebSocket sem limites, notificação pública na
  tela bloqueada, foco sem listener, validações de nome/discovery/versão,
  acessibilidade do PTT/código/switch, textos longos, botão de servidor sem
  teste, banner “em segundo plano”, etc.).

### 4.2 Correções aplicadas após a 1ª rodada

- **A1:** `JoinHandshake.awaitWelcome` e `LocalHub.readFirstWithTimeout` usam
  watchdog que **fecha o transporte/link** no prazo; `RealtimeTransportTest`
  prova com `ServerSocket` real (hub fecha conexão silenciosa em ~200 ms;
  cliente falha em ~250 ms com servidor mudo).
- **M1:** `CHANGE_WIFI_MULTICAST_STATE` + `MulticastLock` em `WifiDiscovery` e
  `WifiHostManager`, com release em `finally`/`stop()`.
- **M2:** `HostStartGate` coordenado nos hosts Wi-Fi/Bluetooth; `RadioService`
  confere identidade da sessão antes de atualizar endereço/nome.
- **M3:** `AudioCapture` protege `read`/`onFrame`/`onError`; `release()` de
  captura e reprodução não usa mais `runBlocking` na main (join/limpeza em IO);
  falha de `AudioPlayer.prepare` gera aviso.
- **M4:** `LocalHub` com fila de controle (32, prioridade) + fila de áudio (16,
  descarte do excesso) e writer por peer; `slowPeerDoesNotDelayOthers...`
  comprova que peer lento não atrasa os demais.
- **M5:** `ServerUrl.check/normalize(raw, allowPublicPlaintext)`; em release
  `ws://`/`http://` só para loopback/faixas privadas/link-local/`.local` (e ULA
  IPv6), com aviso visual “Sem TLS”; host público é recusado com mensagem clara.
- **S6:** fila de texto limitada (64), limite de 4096 B e validação do binário
  (325 B, tipo `0x01`) antes de copiar; helper `WebSocketFrames` testado.
- **S8:** notificação e canal com visibilidade `PRIVATE`.
- **S9:** accept loops com backoff, parada após 5 falhas e saída em
  `SecurityException`/parada.
- **S10:** `OnAudioFocusChangeListener` via `AudioFocusPolicy` (testado): perda
  para captura e silencia; ganho restaura.
- **S11/S15/S16:** nomes removem `Cf`/bidi/zero-width; `parseIntExact` rejeita
  frações; hub exige `hello.v == 1`.
- **S12/S14:** wake lock com timeout de 12 h; removido `bluetooth_le`; incluído
  `android.hardware.microphone` obrigatório.
- **B1–B3:** fechamento seguro em corrida `close()` × `connect()`; host
  Bluetooth ignora não pareados; reconexão reenvia `myId` adotado.
- **U1–U18:** teste de conexão do servidor, texto de ajuda curto, permissões
  com “Tentar novamente” e retomada, `start*` retorna booleano com erro visível,
  banner “Canal ativo” com estados reais, PTT com semântica de TalkBack e
  `stateDescription`, `liveRegion` em status/avisos, `CodeInput` com
  `stateDescription`, switch “Toque para falar” com linha `toggleable`, cartão
  de espera Wi-Fi com endereço em destaque, textos padronizados, snackbar com
  `imePadding`, placeholder de nome, anéis do PTT só quando ativo, adaptação
  para telas baixas/fonte grande.

### 4.3 Novo modo Automático e UI minimalista

- Home com grade 2×2: **Automático** (padrão, “Melhor sinal”), **Wi‑Fi local**
  (“Sinal bom · ~50 m”), **Bluetooth** (“Sinal bom · ~10 m”) e **Internet**
  (“Qualquer distância”).
- Automático com um único botão **Entrar** (zero configuração para perto):
  hosts locais Wi‑Fi (TCP 8989..8998 + UDP 8988 com `auto:1,node`) e Bluetooth
  (RFCOMM) ativos; Wi‑Fi elege host pelo menor `node`; Bluetooth pelo nome de
  adaptador; fallback Internet (3/5/10 s) somente com código de 6 dígitos +
  servidor; troca automática Wi‑Fi > Bluetooth > Internet com aviso “Trocando
  para…” e uma única sessão de áudio ativa.
- Código de internet opcional e escondido em “Código para internet”; painéis
  manuais sem parágrafos; dica do canal em uma linha.
- `DEFAULT_RELAY_URL` via `RADINHO_DEFAULT_RELAY_URL` no build permite Internet
  zero-config quando o operador define a URL pública (vazio neste APK).
- Testes: `AutoPolicyTest` (12) + ampliações em `ProtocolTest`,
  `ServicePolicyTest` e `RealtimeTransportTest` (7).

### 4.4 Atualização 1.1.0 — áudio direto, salas múltiplas/protegidas, DSP e UI

- **Áudio direto (`0x03` + `dm`) no app:** chips de participantes selecionáveis
  na tela do canal, chip **Todos** para limpar, status de envio/recebimento
  privado, `setDirectTarget` propagado até `ChannelSession`, destino limpo ao
  sair/reconectar. Hub local e relay entregam `0x03` só ao destino e aplicam
  fail-closed; testes em `AudioPacketTest`, `ProtocolTest`, `LocalHubTest` e
  `server/test/relay.test.js`.
- **Salas isoladas e múltiplas salas:** `Prefs.savedRooms` virou
  `List<SavedRoom>` (código + modo de criação), persistido até 8 salas; campos
  visíveis de código, chips **Minhas salas** com modo, botões **Criar sala** /
  **Criar outra**. `Validation.generateUniqueRoom` + `RoomBook.add` garantem que
  não há códigos duplicados entre Automático (local/Bluetooth) e Internet;
  `RoomBookTest` cobre migração legada, serialização, deduplicação e limite.
  `selectRoom`/`startAutoChannel`/`startInternetChannel` redirecionam para o
  modo de criação da sala (sala AUTO abre no Automático; sala INTERNET abre no
  modo Internet), e a sala selecionada/entrada não é duplicada.
- **Isolamento local:** `room` propagado ao `LocalHub`, ao anúncio/descoberta
  Wi-Fi e ao `hello` do Automático; hub recusa `bad_room`; testes em
  `ProtocolTest`, `AutoPolicyTest` e `LocalHubTest`.
- **DSP de voz:** `VoiceDsp` com HPF/EQ de captura, EQ de reprodução e
  leveler/soft-limiter; captura em `VOICE_RECOGNITION` com fallbacks e
  `AudioBufferPolicy`; `VoiceDspTest` (7 testes) cobre resposta em frequência,
  ganho, limitador, silêncio/ruído e invariantes de quadro. Efeitos de
  plataforma (AEC/NoiseSuppressor) removidos para evitar timbre abafado.
- **UI:** card único de canal ativo substitui o painel de entrada; Configurações
  condensadas; textos de marketing removidos do app/README.
- **Validação:** `./gradlew clean testDebugUnitTest lintDebug assembleRelease`
  `BUILD SUCCESSFUL` (86 testes, 0 falhas, lint 0 erros); `npm test` 39/39;
  `git diff --check` limpo. Revisão independente por subagente ficou indisponível
  nesta rodada por limite de saldo do provedor; revisão estática e testes
  automatizados foram executados pelo orquestrador. Testes em aparelho físico
  continuam pendentes (seção 8).

### 4.5 Atualização 1.2.0 — várias salas ativas, Internet padrão e privado × todos

- **Várias salas ativas simultaneamente:** `RadioService` passou a manter um
  mapa de sessões (`Slot`) por sala; iniciar uma nova sala adiciona em vez de
  encerrar a anterior. Cada slot tem sessão/controlador próprios; a sala em
  foco recebe o PTT e toca o áudio, e as demais permanecem conectadas com o
  áudio silenciado (`setPlaybackMuted`) e indicador de fala. `leaveChannel(key)`
  encerra só a sala pedida; o serviço só para quando a última sai.
  `RadioState`/`UiState` carregam `channels` e o foco; a tela do canal mostra
  abas com ponto animado para fala, e a Home mantém o cartão de salas ativas
  junto do painel para criar/entrar em outra sala sem encerrar a atual.
- **Internet padrão quando online:** o `RadinhoViewModel` monitora
  conectividade validada (`ConnectivityManager.NetworkCallback`) e inicia no
  modo Internet; com internet a Home mostra só Internet (modos locais ocultos),
  sem internet sugere Automático/Wi‑Fi local/Bluetooth.
- **Privado × todos mais claro:** selo fixo “MODO SALA · TODOS OUVEM” em
  laranja ou “MODO PRIVADO · SÓ X OUVE” em azul (cadeado), textos de status
  explícitos (“Falando para todos” / “Falando só com X”), botão PTT azul com
  cadeado no privado e botão “Todos” sempre visível.
- **Botões de participantes maiores e animados:** chips viram cartões com
  avatar/inicial, altura/padding maiores, escala com mola ao selecionar privado,
  pulso contínuo ao falar, cores animadas (menta falando, azul privado) e
  descrições de acessibilidade/estado.
- **Validação:** build limpo `clean testDebugUnitTest lintDebug assembleRelease`
  `BUILD SUCCESSFUL` (**87 testes, 0 falhas, lint 0 erros**); relay 1.1.0
  inalterado (39/39); E2E público não muda no protocolo. Testes em aparelho
  físico continuam pendentes (seção 8), incluindo múltiplas salas simultâneas.

### 4.6 Atualização 1.3.0 — layout repaginado e atualização in-app

- **Visual:** nova paleta azul-escuro (#07090e/#10141d/#151b26) com laranja
  (#ff790d/#ff9a24), verde (#4be28a), azul privado (#36aaff) e vermelho
  (#ff6573); fundo com gradiente vertical e brilho radial laranja
  (`Modifier.radinhoBackground()`), símbolo da marca com pulso suave,
  cartões de modo em gradiente com ícone em destaque e escala animada,
  cartões de sala/atualização em gradiente, radar com 3 órbitas animadas ao
  redor do PTT, fundo radial no botão de falar, barras de voz animadas,
  abas com ponto pulsante e botões de participantes com avatar/inicial,
  mola ao selecionar e pulso ao falar. Sem histórico/gravação (mantém
  privacidade) e sem telas de marketing.
- **Atualização in-app:** `UpdateReleaseParser` (puro) lê a release mais
  recente do GitHub (`tag_name`, asset `.apk` HTTPS, notas) e compara versões
  numéricas (`isNewer`); `UpdateManager` busca a release com timeout e
  User-Agent, baixa o APK para `filesDir/updates` com progresso (arquivo
  `.part` + rename) e abre o instalador via `FileProvider`
  (`${applicationId}.fileprovider`), com `REQUEST_INSTALL_PACKAGES` e
  `file_paths.xml`. A Home mostra o cartão “Nova versão X disponível” com
  **Baixar e atualizar**; Configurações → Atualização mostra a versão
  instalada, o botão **Verificar atualização**, progresso e mensagens de erro.
- **Proprietário da sala:** presence carrega `owner` (primeiro a entrar;
  transfere ao sair); `kick`/`block`/`delete` só para o proprietário, com
  `not_owner` para os demais; alvo removido recebe `kicked`/`blocked` e fecha;
  bloqueio por id/nome recusa nova entrada; `delete` encerra a sala e
  desconecta todos com `room_deleted`; UI mostra badge **PROPRIETÁRIO**, botões
  de remover/bloquearnos cartões dos participantes e de excluir sala, todos com
  confirmação; implementado no `LocalHub` e no relay (agora `1.2.0`).
- **Validação:** build limpo `clean testDebugUnitTest lintDebug assembleRelease`
  `BUILD SUCCESSFUL` (**91 testes, 0 falhas, lint 0 erros**); relay 1.2.0
  (42/42). Testes em aparelho físico continuam pendentes (seção 8),
  incluindo o fluxo real de instalar um APK novo (permissão de origem e
  confirmação do Android).

### 4.7 Atualização 1.4.0 — nome obrigatório na primeira entrada

- `Prefs.name` deixa de cair em nome genérico/dispositivo: fica vazio até o
  usuário escolher; `effectiveName()` não usa fallback e `launchChannel()`
  recusa entrar sem nome.
- No primeiro acesso (e antes de qualquer entrada iniciada sem nome), o app
  mostra o diálogo não dispensável **“Como você quer aparecer?”** com campo de
  nome; **Continuar** só habilita com texto não vazio. O nome é salvo e usado
  em `hello`/presença/conversas; pode ser alterado em Configurações.
- Ações pendentes (entrar em sala, abrir/entrar Wi‑Fi/Bluetooth, permissões)
  são retomadas automaticamente após confirmar o nome.
- **Home com sala ativa unificada:** a tela inicial deixa de empilhar cartão de
  modo + canal ativo + código ou painel repetido; mostra apenas o cartão único
  da sala (detalhe, abas quando >1, **Encerrar** e **Voltar ao canal**) e um
  botão **Entrar em outra sala** que abre o campo de código sob demanda (com
  limpeza do código atual e botões Criar/Entrar/Cancelar). Ações principais
  ficam em barra inferior fixa (Home, Configurações e abas no rodapé do canal).
- **Renomear sem sair:** `Prefs.name` vazio até definir; ao editar o nome em
  Configurações o `RadinhoViewModel` chama `RadioService.updateName`, que
  atualiza todas as sessões ativas (`ChannelSession.setName`) enviando
  `{"t":"name","v":1,"name":...}` ao relay/`LocalHub` e atualizando o próprio
  chip imediatamente; `AutoController.updateName` propaga às sessões internas.
- **Conectividade mais rápida:** `RadinhoViewModel` revalida a rede a cada
  700 ms e reagenda checagens em 150 ms/550 ms após `onLost`, além dos
  callbacks `onAvailable`/`onCapabilitiesChanged`/`onUnavailable`, para sugerir
  os modos locais quase imediatamente ao ficar sem internet.
- Validação: testes JVM e build release 1.4.0 (91/91); relay 1.2.0 inalterado
  (42/42); validação física do diálogo/teclado pendente.

### 4.8 Atualização 1.4.2 — excluir sala visível e confirmação ao sair

- **Excluir sala:** removido o ícone discreto do topo; o proprietário agora vê
  um botão vermelho explícito **“Excluir sala”** na parte inferior da tela do
  canal, com modal de confirmação antes de desconectar todos. Os ícones de
  **remover/bloquear** só aparecem no cartão do participante depois que o
  proprietário o seleciona (modo privado), reduzindo a poluição visual.
- **Encerrar/Sair:** o botão **Encerrar** no canal e na Home abre modal **“Sair
  da sala?”** explicando que você deixará de ouvir/falar e que a sala continua
  ativa para os demais; só confirma após tocar em **Sair**.
- **Efeito de conversa ativa na Home (1.4.5):** cartão da sala que está
  recebendo ou transmitindo pulsa (borda/brilho menta, fundo em gradiente
  animado, ponto com escala e mini barras de voz); sem fala permanece
  estático.
- **Cartões de participantes com tamanho fixo (1.4.5):** Todos (`122×64 dp`) e
  cada participante (`154×64 dp`) têm largura/altura fixas; a segunda linha
  reserva altura constante e, no modo privado, os ícones de remover/bloquear
  substituem o texto no mesmo espaço — selecionar/falar não altera o tamanho
  nem faz o cartão mudar de linha. A tela de Configurações também removeu o
  botão de voltar do topo (fica só o **Voltar** da barra inferior).
- **Ícone do launcher:** `ic_launcher`/`ic_launcher_round` agora usam fundo
  vetorial em gradiente laranja (#FFAD34 → #FF6800) com as mesmas ondas de
  rádio escuras (#1B0E04) do símbolo interno (`RadioMark`), alinhando ícone
  externo e marca interna.
- **Logo e botões maiores:** símbolo centralizado na Home com brilho pulsante
  (72 dp + halo animado), botões primários/secundários com 60 dp de altura e
  cartões de modo com 104 dp/ícones 44 dp para toque confortável.
- **Home com cartões por sala:** cada sala ativa tem cartão próprio com
  título/código, transporte, participantes, quem está falando, selo de
  proprietário e botões **Encerrar** (com modal) e **Abrir/Voltar ao canal**; a
  barra inferior ativa fica apenas com **Criar ou entrar em outra sala**.
- **Barra inferior em todas as telas:** a tela do canal removeu os botões do
  topo (voltar, copiar, encerrar) e o botão solto de excluir; agora tudo fica
  na `BottomActionBar` inferior (minimizar/voltar, copiar Quando houver,
  Excluir para proprietário, Encerrar com confirmação), com abas acima quando
  há várias salas. Home e Configurações também usam a barra inferior.
- Build 1.4.2 (versionCode 7), 91/91 testes JVM, lint 0 erros; relay 1.2.0
  inalterado.

### 4.9 Atualização 1.4.3 — sons personalizados da interface

- `SoundFeedback` (`ToneGenerator`, sem assets extras) com tons distintos:
  `TAP` (navegação), `PTT_START`/`PTT_STOP`, `PEER_JOIN` (chime ascendente),
  `PEER_LEAVE`, `ROOM_CREATED` (sequência 0‑1‑2), `ROOM_ENTERED`, `PRIVATE`
  (duplo tom), `ALL`, `SUCCESS` e `ERROR`.
- Disparos no `RadinhoViewModel`: PTT, alvo privado × todos, criar/entrar/sair
  de sala, remover/bloquear, salvar servidor, erro/aviso, entrada/saída de
  participantes detectada por diferença de presença entre salas ativas.
- Preferência `Prefs.uiSounds` (padrão ligado) e switch **Sons da interface**
  em Configurações → Fala; `setUiSounds` aplica na hora e toca confirmação.
- **Cartão de atualização no topo da Home:** verificação ao abrir, ao voltar ao
  app (mínimo 60 s) e ao recuperar internet; se houver versão nova, o
  `UpdateBanner` com versão + **Baixar e atualizar** aparece imediatamente
  acima do conteúdo (com sala ativa ou não).
- **Nome com feedback de salvamento:** Configurações usa rascunho local com
  botão **Salvar nome** (e ação do teclado); exibe “Alteração não salva” em
  laranja quando há mudança pendente e “Nome salvo ✓”/“Salvo: Nome” em menta
  após salvar, além do som de sucesso.
- **Servidor único oculto:** removidos o campo/URL/teste de servidor das
  Configurações, a linha “Servidor: wss://…” da Home e o botão “Configurar
  internet”; `RelayConfig.effectiveServer` usa sempre o `DEFAULT_RELAY_URL`
  embutido no APK (ignora valor salvo antigo).
- **Layout compacto sem rolagem:** Configurações reorganizada em cartões
  compactos (switches lado a lado, atualização em linha, privacidade/bateria
  juntas) para exibir tudo numa tela; Home/Channel seguem com conteúdo cabendo
  acima da barra inferior (rolagem fica só como fallback de acessibilidade).
- Build 1.4.3 (versionCode 8), 91/91 testes JVM, lint 0 erros; relay 1.2.0
  inalterado. Validação sonora em aparelho físico ainda pendente.

## 5. Revisão de segurança e UX (1ª rodada)

- **Segurança:** 0 críticos, 2 altos (S1 TLS/cleartext; S2 timeout de hello/DoS
  local), 9 médios, 6 baixos. S1/S2 e os médios S3–S11 foram tratados (S3/S4/S5
  no servidor/hub; S6–S11 no app); S4 (força bruta/abuso por IP) permanece
  dependente de Rate Limiting/WAF na Cloudflare, documentado.
- **UX/acessibilidade:** 0 altos, 13 médios, 6 baixos. U1–U18 aplicados; U9
  (telas pequenas/fonte grande) atendido parcialmente (modo compacto, sem
  validação visual em dispositivo).

## 6. Revalidações independentes pós-correções

- **Servidor:** 36/36 testes reexecutados pelo orquestrador após o endurecimento
  (`npm test`) e `npm audit` sem vulnerabilidades.
- **App — 2ª rodada (QA independente, 62 testes):** `testDebugUnitTest
  --rerun-tasks` OK, 62/62, lint 0 erros, APK/hash conferidos. Veredito:
  **aprovado com ressalvas**. Correções anteriores confirmadas (A1, M1, M2,
  B1–B3, S6, S8, S9, S11, S15, S16). Novos achados reais no Automático:
  - **A1 (alto):** `onEnded` do `AutoController` não chamava `close()`, vazando
    `AudioRecord`/`AudioTrack`/transporte a cada queda/retry.
  - **A2 (alto):** corrida entre timeout do probe Bluetooth (6,5 s) e promoção
    da sessão podia deixar `activeTransport=BLUETOOTH` órfão e travar o canal.
  - **M1:** contagem bruta de sockets (antes do `hello`) iniciava host/trocava
    transporte com conexão silenciosa.
  - **M2:** `hostSession` ficava bloqueado quando havia sessão cliente ativa
    (peer local órfão / prioridade Wi‑Fi ignorada).
  - **M3:** fila de áudio do `LocalHub` (16 quadros/320 ms) descartava o quadro
    novo em vez do mais antigo.
  - **M4:** `ServerUrl` aceitava hostnames públicos iniciados por `fc`/`fd`/
    `fe8..feb` como se fossem IPv6 privados (`ws://` bypass).
  - **M5:** mute por perda de foco não era aplicado a sessões Automático
    criadas depois.
  - **M6:** falha fatal/start dos hosts no Automático era silenciosa e o host
    não era recriado.
  - **M7:** `RadinhoViewModel` iniciava em `Mode.INTERNET` (deveria ser AUTO).
  - **M8:** AutoPanel mostrava “Código incompleto” com campo oculto e usava
    código antigo escondido.
- **Correções finais aplicadas (todas):** `close()` em todo `onEnded`;
  `AutoAttemptGuard` + `abortBtAttempt` recalculando o transporte;
  `LocalHub.RosterPeer` com tag (`wifi`/`bt`/`host`) e contagem só de
  participantes autenticados; `AutoPolicy.select` escolhendo uma única sessão
  (host vence empate, cliente Wi‑Fi pausa host BT); fila de áudio com 6 quadros
  descartando o mais antigo; `isLocalOrPrivateHost` só aplica faixas IPv6 a
  literais com `:`; mute desejado propagado a novas sessões; recuperação de
  hosts com backoff 2 s → 5 s → 10 s; `mode = Mode.AUTO` como padrão no
  ViewModel; AutoPanel só usa código visível e completo.
- **App — 3ª checagem (revisão dirigida da QA):** os 11 itens foram
  confirmados; `testDebugUnitTest --rerun-tasks` OK (66 testes naquele momento).
  Achados residuais: **B1 (médio)** snapshots do roster podiam ser aplicados
  fora de ordem e deixar contagem fantasma; **B2 (baixo)** `hostSession.onEnded`
  não reavaliava o roster; **B3 (baixo)** `markEstablished()` retornava `true`
  em chamadas repetidas. Todos corrigidos:
  - `LocalHub` atribui `rosterVersion` monotônico dentro do mesmíssimo
    `mutex.withLock` que captura o snapshot e entrega `(version, roster)`;
    `AutoController` usa `RosterOrder` e só aceita versões estritamente maiores.
  - `hostSession.onEnded` chama `onLocalHostCountsChanged()` além de
    `updateActive()`.
  - `AutoAttemptGuard.markEstablished()` retorna `false` se já estabelecido ou
    abortado.
  - Novos testes: `AutoPolicyTest.rosterOrderIgnoresOldOutOfOrderSnapshots`
    (AutoPolicyTest vai a 12) e verificação de versões crescentes/roster final
    em `RealtimeTransportTest`.
- **Build final (orquestrador + agente):** `BUILD SUCCESSFUL`, **67/67 testes**
  (0 falhas), lint 0 erros/20 warnings, APK 11.790.679 bytes. O primeiro build
  final teve SHA-256 `5f737869…`; após embutir o relay padrão
  (`RADINHO_DEFAULT_RELAY_URL`), o APK final passou a
  `a47e9c9611aa6820adbded2300927ba5e8c062227e058be324b51105a4976566`,
  com 67/67 testes e lint 0 erros revalidados.
  A QA independente não rodou uma 4ª rodada após B1–B3; as três correções são
  pequenas, têm testes JVM e foram revisadas pelo orquestrador.

## 7. Cobertura e lacunas

**Coberto por testes automatizados JVM/servidor:**

- G.711, pacote de áudio, framing, JSON, validações, URL/TLS, descoberta.
- Hub local: handshake, presença, colisão de id, limite de 8, relay com
  `senderId` sobrescrito e sem eco, floor/busy, streaming quadro a quadro,
  backpressure, timeout real em socket.
- Filas de reprodução, políticas de reconexão/backoff, notificação/banner,
  foco de áudio e regras puras do Automático.
- Servidor: HTTP, WS, salas, isolamento, limites, `Origin`, rate limit,
  backpressure, shutdown, logs, streaming e carga.

**Não coberto (exige aparelho/emulador):**

- `AudioRecord`/`AudioTrack` reais: latência audível, AEC/NoiseSuppressor,
  rota de saída, primeiro quadro ouvido, tela apagada.
- `ChannelSession` completo em Android real; `WebSocketTransport`/OkHttp real
  (TLS, ping, reconexão, handover Wi‑Fi ↔ 4G).
- Sockets TCP/RFCOMM reais, pareamento, `MulticastLock`/broadcast UDP em
  roteadores/hotspots e AP isolation.
- `RadioService` em foreground: notificação, ação Encerrar, swipe de recentes,
  wake/wifi locks, permissões Android 13/14, fabricantes agressivos.
- **AutoController**: hosts concorrentes, probes Bluetooth, tempos de troca,
  fallback Internet em campo.
- UI Compose em dispositivo: TalkBack, fontes grandes, rotação, teclado,
  animações, ícone/launcher.

## 8. Roteiro de teste manual em dois celulares reais

Pré-requisitos: dois Android 8.0+ com o APK instalado; opcionalmente um
servidor relay publicado e `RADINHO_DEFAULT_RELAY_URL` definido no build (ou URL
configurada em Configurações).

1. **Automático zero-config (Wi‑Fi local):** mesma rede Wi‑Fi; abrir o app nos
   dois; tocar **Entrar**; conceder microfone/notificações (e Bluetooth). Devem
   se encontrar em poucos segundos e mostrar “via Wi‑Fi local” e 2/8. Segurar
   **Falar** em um e confirmar áudio ao vivo no outro; soltar; alternar.
2. **Segundo plano:** com o canal ativo, bloquear a tela, ir para a Home e
   remover o Radinho dos recentes. Falar do outro celular e confirmar que o
   primeiro continua tocando e a notificação mostra “X está falando…”. Tocar na
   notificação e voltar ao canal; encerrar pela ação da notificação.
3. **Automático Bluetooth:** desligar Wi‑Fi (ou sair da rede) nos dois, manter
   Bluetooth ligado e aparelhos pareados. O app deve abrir o host Bluetooth e,
   após “Trocando para Bluetooth…”, conversar. Testar também abrir o app com
   Bluetooth desligado e ativar depois. Anotar aparelhos com nomes de adaptador
   iguais (limitação conhecida).
4. **Automático Internet e salas (se houver servidor):** em Configurações,
   salvar URL (ou usar a padrão do build) e **Testar conexão**. Em Automático,
   digitar o mesmo código de 6 dígitos no campo **Sala** nos dois (ou criar uma
   sala em um e digitar o código no outro) e entrar. Com um celular no 4G e
   outro no Wi‑Fi, confirmar “via Internet”. Aproximar os dois na mesma rede
   Wi‑Fi e confirmar upgrade para “via Wi‑Fi local”; desligar Wi‑Fi de um e
   confirmar retorno para Internet/Bluetooth.
5. **Salas múltiplas e modo salvo:** criar uma sala no Automático e outra no
   Internet; confirmar chips “código · modo” em **Minhas salas** sem códigos
   repetidos; criar várias salas até 8; tocar num chip de sala Internet estando
   no Automático e confirmar que o app muda para o painel Internet; tocar num
   chip Automático estando no Internet e confirmar que muda para Automático;
   entrar digitando o código de uma sala salva em outro modo e confirmar que o
   app também muda para o modo de criação. Entrar nos dois aparelhos com o
   mesmo código e confirmar áudio; com códigos diferentes, confirmar que não se
   ouvem (isolamento local/Internet).
6. **Áudio direto:** em sala com 3 aparelhos, tocar no chip de B na tela do
   canal de A; falar em A e confirmar que só B ouve e que B mostra áudio direto
   de A; confirmar que C não ouve. Tocar em **Todos** e confirmar broadcast para
   B e C. Com A falando em privado para B, B sai da sala; confirmar que o app
   limpa o destino e avisa, e que novo envio não vaza para a sala. Repetir em
   Wi‑Fi local/Automático e Internet.
7. **Qualidade de voz:** com fones ou alto-falante em volume normal, comparar
   antes/depois e confirmar voz nítida, sem timbre “de lata”, sem chiado no
   silêncio, sem estouro em fala alta e sem cortes/“pumping” perceptíveis;
   testar segurar o PTT e alternar quem fala.
8. **Queda de rede:** durante canal Internet, ativar modo avião por ~10 s e
   desativar; confirmar “Tentando reconectar…”/“Trocando para Internet…” e
   retomada do áudio.
9. **Manuais:** Wi‑Fi local (Abrir canal → IP:porta → Entrar/listar host e
   entrada manual), Bluetooth (Abrir canal → Entrar → aparelho pareado) e
   Internet (campo Sala + Criar sala/Entrar).
10. **Bordas:** negar microfone, negar notificações, negar Bluetooth no
    Automático, revogar permissão com canal ativo, “Forçar parada” (limitação
    esperada), economia de bateria agressiva, chamada telefônica durante PTT.
11. **Latência/fluidez:** medir percepção de imediatismo ao segurar/soltar;
    verificar se o primeiro quadro toca enquanto o outro ainda fala; verificar se
    o botão responde no toque e se a UI permanece fluida.

## 9. Veredito e riscos residuais

- **Servidor:** aprovado (36/36), com ressalvas operacionais (WAF/Cloudflare,
  instância única, TLS no edge, Docker não construído aqui).
- **App:** **aprovado com ressalvas** em build/testes JVM/lint/APK e revisões
  estáticas (QA independente + checagem dirigida); **requer validação em dois
  aparelhos reais** para o caminho de rádio (áudio, RFCOMM, UDP, foreground,
  troca automática). Nenhum teste instrumentado foi executado.
- **Riscos residuais conhecidos:** troca de transporte com reconexão breve;
  Bluetooth automático limitado a aparelhos pareados com nomes diferentes;
  `AutoController` sem teste instrumental; o Automático local foi desenhado
  para **dois celulares** (com 3+, preferir Wi‑Fi local/Internet manuais, pois
  descoberta parcial pode não convergir para o host de menor `node`); Internet
  zero-config dependente de `RADINHO_DEFAULT_RELAY_URL` no build; Wi‑Fi local
  depende da rede permitir broadcast/tráfego entre clientes; sem E2EE; “Forçar
  parada” encerra o canal; abuso por IP depende da borda Cloudflare;
  `Dockerfile` não construído neste ambiente.

## 10. Publicação e verificação em produção

- **GitHub:** repositório público <https://github.com/elizaelcezar/radinho>;
  release `v1.4.28` com os assets `Radinho-1.4.28.apk` e `Radinho-latest.apk`
  (link estável: <https://github.com/elizaelcezar/radinho/releases/latest/download/Radinho-latest.apk>)
  e releases anteriores preservadas.
- **Dokploy:** projeto `radinho` → aplicação `radinho-relay` (Dockerfile em
  `server/`, contexto `/server`, porta interna 8080, healthcheck `/health`),
  domínio `radinho.168.138.247.146.sslip.io` com HTTPS Let's Encrypt via
  Traefik. O primeiro deploy falhou por contexto `.`; corrigido para `/server`
  e o build Docker concluiu com sucesso. Detalhes em `docs/DEPLOY.md`.
- **Healthcheck público (1.2.0):** `GET https://radinho.168.138.247.146.sslip.io/health`
  → `200` `{"ok":true,"service":"radinho-relay","version":"1.2.0",...}`.
- **E2E WSS público:** dois clientes reais em
  `wss://radinho.168.138.247.146.sslip.io/ws`, sala `482913`: `welcome` +
  `presence` (1 → 2), pacote de áudio de 325 B de A recebido por B em ~2 ms
  com `senderId` sobrescrito e sem eco, `ping`/`pong`, `/health` com
  `rooms:1, clients:2` e depois `rooms:0, clients:0`.
- **APK padrão 1.4.23:** `RADINHO_DEFAULT_RELAY_URL=wss://radinho.168.138.247.146.sslip.io/ws`
  embutido no build (servidor único oculto no app); testes 97/97, lint 0 erros;
  assinatura v2 `CN=Radinho`; 11934263 bytes; SHA-256
  `72fe589c9524a219cf2c021d30283bf5aba5e2030605b699157d946b7398e8e2`. Link estável `Radinho-latest.apk` publicado na release.
  O teste de áudio real no aparelho com esse relay ainda depende de dois
  celulares físicos (roteiro na seção 8).
