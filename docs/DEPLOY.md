# Deploy do Radinho — relay público e APK

Última atualização: 30/12/2026.

## 1. Resultado

| Item | Valor |
| --- | --- |
| Repositório público | <https://github.com/elizaelcezar/radinho> |
| Download do APK | <https://github.com/elizaelcezar/radinho/releases/latest/download/Radinho-latest.apk> (estável) · <https://github.com/elizaelcezar/radinho/releases/download/v1.4.31/Radinho-1.4.31.apk> (fixo) |
| SHA-256 do APK | `8238de57a77faaa971b2f60d3356ed232b7b8dcf2f31dc8e9f550ce787c1a794` |
| Relay (HTTPS/WSS) | <https://radinho.168.138.247.146.sslip.io/> |
| WebSocket do app | `wss://radinho.168.138.247.146.sslip.io/ws` |
| Healthcheck | <https://radinho.168.138.247.146.sslip.io/health> |
| Plataforma | Dokploy (projeto `radinho`, aplicação `radinho-relay`, ambiente `production`) |
| Container | `server/Dockerfile` (Node 22 Alpine, usuário `node`, porta interna `8080`) |
| TLS | Let's Encrypt via Traefik do Dokploy |
| App Android | `RADINHO_DEFAULT_RELAY_URL=wss://radinho.168.138.247.146.sslip.io/ws` embutido no build |

O APK final já aponta para esse relay como servidor padrão. O usuário não
precisa configurar servidor: no modo Automático basta um código de 6 dígitos
para o fallback Internet; no modo Internet, o mesmo código. Quem preferir pode
salvar outro servidor em Configurações (o valor salvo tem prioridade).

## 2. Como o relay foi publicado no Dokploy

1. Repositório público `elizaelcezar/radinho` criado e branch `main` enviada
   (código do app, servidor, Dockerfile, testes e docs).
2. Projeto `radinho` criado no Dokploy com ambiente `production`.
3. Aplicação `radinho-relay` criada e conectada ao GitHub (`owner:
   elizaelcezar`, `repository: radinho`, `branch: main`).
4. Build configurado como `dockerfile` com:
   - **build path:** `/server`
   - **dockerfile:** `Dockerfile`
   - **docker context path:** `/server`
   - **trigger:** `push`
   - O primeiro deploy usou contexto `.` (raiz do repo) e falhou porque o
     Dockerfile está em `server/`; com o contexto `/server` o build passou.
5. Variáveis de ambiente do container: `NODE_ENV=production`, `PORT=8080`,
   `HOST=0.0.0.0` (também definidas no Dockerfile).
6. Domínio adicionado à aplicação:
   - host: `radinho.168.138.247.146.sslip.io`
   - porta do container: `8080`
   - HTTPS: sim; certificado: Let's Encrypt; path `/`; stripPath: não.
7. Deploy executado pelo Dokploy: `docker build` + container iniciado; logs de
   runtime: `{"event":"listening","port":8080}`. Healthcheck do Dockerfile:
   `GET /health` na porta 8080.

O domínio usa `sslip.io` (DNS curinga público que resolve
`radinho.168.138.247.146.sslip.io` para `168.138.247.146`), o mesmo padrão já
usado por outros serviços do Dokploy. Não foi criado túnel novo, não foi
alterado DNS da Cloudflare e a porta 8080 não é publicada diretamente; o
Tráfego público entra pelo Traefik do Dokploy em 443 com TLS.

## 3. Verificações feitas no ambiente público

- `GET https://radinho.168.138.247.146.sslip.io/health` → `200`:
  `{"ok":true,"service":"radinho-relay","version":"1.0.0","rooms":0,"clients":0}` (verificação da versão 1.0.0; a 1.1.0 está descrita abaixo).
- `GET /` → JSON com nome, versão, protocolo e endpoints.
- Dois clientes `ws` reais conectados em
  `wss://radinho.168.138.247.146.sslip.io/ws` na sala `482913`:
  - `hello` → `welcome` + `presence` (1 e 2 participantes);
  - pacote de áudio de 325 B de A → recebido por B em ~2 ms, `senderId`
    sobrescrito para o id de A (101) e **sem eco** para A;
  - `ping` → `pong`;
  - `/health` mostrou `rooms:1, clients:2` com os clientes conectados e
    `rooms:0, clients:0` após fechá-los.
- APK final verificado: assinatura v2 `CN=Radinho`; a URL padrão
  `radinho.168.138.247.146.sslip.io` está presente no `classes2.dex`; nenhum
  keystore/`local.properties`/`.env` no APK.

## 4. Como atualizar

- **Novo código do app/servidor:** commit e `git push origin main`. O Dokploy
  está configurado com trigger `push` para o relay. Para o APK, gerar release
  no GitHub com o novo `Radinho-<versão>.apk`.
- **Trocar o relay padrão do APK:** definir em `local.properties` (ignorado no
  Git) ou variável de ambiente:
  `RADINHO_DEFAULT_RELAY_URL=wss://seu-host/ws` e rodar
  `./gradlew assembleRelease`. Em builds locais, o override de `aapt2` deste
  sandbox é necessário (`-Pandroid.aapt2FromMavenOverride=/workspace/tools/aapt2`).
- **Trocar o domínio do relay:** adicionar o novo domínio na aplicação
  `radinho-relay` no Dokploy (porta 8080, HTTPS/Let's Encrypt), apontar o DNS
  correspondente e gerar um novo APK com a nova URL padrão.
- **Usar Cloudflare Tunnel/domínio próprio:** o relay fala HTTP/WS na 8080 e
  pode ficar atrás do túnel existente; nesse caso adicione o hostname no painel
  do túnel/Dokploy, use `wss://<hostname>/ws` e recompile o APK com essa URL.
  Nada disso foi alterado nesta publicação.

## 4.1 Publicação 1.1.0 (áudio direto, salas e DSP)

- Relay `radinho-relay` atualizado para a versão `1.1.0` (suporte a `dm` e
  pacotes `0x03`; mesmas rotas `/ws`, `/health` e porta interna 8080).
- APK 1.1.0 (`versionCode 2`) assinado v2 (`CN=Radinho`), 11.806.111 bytes,
  SHA-256 `8238de57a77faaa971b2f60d3356ed232b7b8dcf2f31dc8e9f550ce787c1a794`,
  publicado na release `v1.1.0` com o asset `Radinho-1.1.0.apk` e cópia em
  `/workspace/Radinho-1.1.0.apk`.
- Verificação pública em 30/12/2026: `GET /health` → `200` com
  `{"ok":true,"service":"radinho-relay","version":"1.1.0",...}`; E2E WSS com
  `dm`/`0x03` entre dois clientes reais (só o destino recebe o áudio direto,
  broadcast continua em `0x01`).

## 4.2 Publicação 1.2.0 (várias salas, Internet padrão e privado × todos)

- APK 1.2.0 (`versionCode 3`) assinado v2 (`CN=Radinho`), 11.822.499 bytes,
  SHA-256 `8238de57a77faaa971b2f60d3356ed232b7b8dcf2f31dc8e9f550ce787c1a794`, publicado na release `v1.2.0` com asset
  `Radinho-1.2.0.apk` e cópia em `/workspace/Radinho-1.2.0.apk`.
- Mudanças de app: várias salas ativas simultâneas em abas (todas conectadas,
  foco usa PTT/áudio), Internet como modo padrão quando há conexão (modos
  locais ocultos e sugeridos só offline), selo/textos/cores claros para “para
  todos” × “privado” e cartões de participantes maiores e animados.
- O protocolo e o relay não mudaram nesta versão (relay permanece `1.1.0`,
  39/39 testes); o healthcheck público continua respondendo `version: 1.1.0`.

## 4.3 Publicação 1.3.0 (visual minimalista, atualização in-app e proprietário da sala)

- Relay atualizado para `1.2.0` (presence com `owner`, `kick`/`block`/`delete`,
  bloqueio por id/nome em memória e transferência de proprietário); 42/42 testes.
- APK `1.3.0` (`versionCode 4`) assinado v2 (`CN=Radinho`), 11.839.447 bytes,
  SHA-256 `8238de57a77faaa971b2f60d3356ed232b7b8dcf2f31dc8e9f550ce787c1a794`, release `v1.3.0` com asset `Radinho-1.3.0.apk` e cópia em
  `/workspace/Radinho-1.3.0.apk`.
- Inclui visual minimalista repaginado, atualização in-app (GitHub latest +
  download/instalação via FileProvider) e controles do proprietário da sala.

## 4.4 Publicação 1.4.0 (nome obrigatório/ao vivo, Home unificada, barras inferiores e rede rápida)

- APK `1.4.0` (`versionCode 5`) assinado v2 (`CN=Radinho`), 11.855.835 bytes,
  SHA-256 `8238de57a77faaa971b2f60d3356ed232b7b8dcf2f31dc8e9f550ce787c1a794`, release `v1.4.0` com asset `Radinho-1.4.0.apk`.
- Fluxo de nome obrigatório na primeira entrada (sem nome genérico), edição do
  nome com atualização ao vivo (`{"t":"name"}`) em todas as salas ativas.
- Home unificada quando há sala ativa, ações/navegação em barras inferiores
  (Home, Configurações, abas no rodapé do canal) e detecção de internet mais
  rápida (~0,7 s + rechecagens em 150/550 ms), sugerindo modos locais quase
  imediatamente sem internet.
- Relay `1.2.0` redeployado com suporte a `{"t":"name"}` além de
  dono/kick/block/delete; healthcheck segue `version: 1.2.0`.

## 4.5 Publicação 1.4.3 (sons, cartões por sala, logo/ícone, servidor oculto e confirmações)

- APK `1.4.3` (`versionCode 8`) assinado v2 (`CN=Radinho`), 11.856.783 bytes,
  SHA-256 `8238de57a77faaa971b2f60d3356ed232b7b8dcf2f31dc8e9f550ce787c1a794`, release `v1.4.3` com asset `Radinho-1.4.3.apk`.
- Inclui: sons de interface personalizados e desligáveis, cartão por sala ativa
  com informações e Encerrar/Abrir dentro do cartão, confirmação ao sair e ao
  excluir/remover/bloquear, ícones de remover/bloquear só no participante
  selecionado, logo central maior com efeitos, ícone do app igual ao símbolo
  interno, Configurações compactas em uma tela, servidor único embutido oculto
  (sem opção de alterar), cartão de atualização imediato no topo da Home e
  botão Salvar nome com feedback.
- Relay `1.2.0` inalterado nesta publicação (42/42 testes, com `name` ao vivo).

## 4.6 Publicação 1.4.4 (correção do download da atualização)

- APK `1.4.4` (`versionCode 9`) assinado v2 (`CN=Radinho`), 11.856.783 bytes,
  SHA-256 `8238de57a77faaa971b2f60d3356ed232b7b8dcf2f31dc8e9f550ce787c1a794`, release `v1.4.4` com asset `Radinho-1.4.4.apk`.
- Correção no updater: adiciona `?download=1` à URL do asset para evitar cache
  404 de borda do GitHub logo após publicar; mesmas novidades da 1.4.3.

## 4.7 Publicação 1.4.5 (cartões/carrossel, mute por sala, Buscar canais e terminologia)

- APK `1.4.5` (`versionCode 10`) assinado v2 (`CN=Radinho`), 11.873.167 bytes,
  SHA-256 `8238de57a77faaa971b2f60d3356ed232b7b8dcf2f31dc8e9f550ce787c1a794`, release `v1.4.5` com asset `Radinho-1.4.5.apk`.
- Cartões de participantes fixos, carrossel horizontal com rolagem automática
  até o falante, efeitos de conversa ativa e mute por sala na Home; botões
  “Buscar canais” para Wi‑Fi/Bluetooth (Internet privado por código);
  terminologia unificada para canal/canais.
- Relay 1.2.0 redeployado com as mensagens de erro também em “canal”.

## 4.8 Publicação 1.4.6 (áudio mais limpo contra chiado)

- APK `1.4.6` (`versionCode 11`) assinado v2 (`CN=Radinho`), 11.873.167 bytes,
  SHA-256 `8238de57a77faaa971b2f60d3356ed232b7b8dcf2f31dc8e9f550ce787c1a794`, release `v1.4.6` com asset `Radinho-1.4.6.apk`.
- DSP de captura/reprodução reforçado contra chiado: fonte
  `VOICE_COMMUNICATION` (fallbacks), passa-baixas 6,8 kHz, high-shelf +0,5 dB,
  ganhos máximos 2,5×/2,0× e porta de ruído suave quadrática; mesmo tratamento
  em Wi‑Fi, Bluetooth, Automático e Internet (relay só encaminha).

## 4.9 Publicação 1.4.8 (notificação flutuante interativa e Contatos)

- APK `1.4.8` (`versionCode 13`) assinado v2 (`CN=Radinho`), 11.889.551 bytes,
  SHA-256 `8238de57a77faaa971b2f60d3356ed232b7b8dcf2f31dc8e9f550ce787c1a794`, release `v1.4.8` com asset `Radinho-1.4.8.apk`.
- Notificação flutuante interativa quando alguém fala (Responder/Parar/Cancelar
  sem abrir o app), página de Contatos local com Falar direto/Chamar, carrossel
  sem corte lateral, sons e DSP 1.4.6.

## 4.10 Publicação 1.4.9 (ajuste visual do canal e da Home)

- APK `1.4.9` (`versionCode 14`) assinado v2 (`CN=Radinho`), 11.889.551 bytes,
  SHA-256 `8238de57a77faaa971b2f60d3356ed232b7b8dcf2f31dc8e9f550ce787c1a794`, release `v1.4.9` com asset `Radinho-1.4.9.apk`.
- Canal sem sobreposição da barra inferior (conteúdo com weight + cartão de
  código/endereço visível), botões compactos (Excluir/Sair sem quebra), carrossel
  sem escala/corte à esquerda e Home com Contatos/Configurações rotulados lado a lado.

## 4.11 Publicação 1.4.10 (barra inferior no rodapé, Home e fallback do updater)

- APK `1.4.10` (`versionCode 15`) assinado v2 (`CN=Radinho`), 11.889.559 bytes,
  SHA-256 `8238de57a77faaa971b2f60d3356ed232b7b8dcf2f31dc8e9f550ce787c1a794`, release `v1.4.10` com asset `Radinho-1.4.10.apk`.
- Corrige a barra de ações do canal (estava sendo desenhada no topo por chave
  extra no Column), compacta ícones e evita quebra em Configurações na Home;
  fallback de atualização via redirect `/releases/latest` quando a API falha.

## 4.12 Publicação 1.4.11 (proprietário persistente, offline e restauração de canais)

- APK `1.4.11` (`versionCode 16`) assinado v2 (`CN=Radinho`), 11.889.563 bytes,
  SHA-256 `8238de57a77faaa971b2f60d3356ed232b7b8dcf2f31dc8e9f550ce787c1a794`, release `v1.4.11` com asset `Radinho-1.4.11.apk`.
- Relay 1.2.0 redeployado com `ownerKey`/tombstone (criador permanece dono ao
  sair/voltar; exclusão limpa reserva); app mantém participantes inativos como
  Offline e restaura canais ativos (Internet/Automático) ao reabrir/atualizar.

## 4.13 Publicação 1.4.12 (anti-cortes/jitter de áudio)

- APK `1.4.12` (`versionCode 17`) assinado v2 (`CN=Radinho`), 11.889.559 bytes,
  SHA-256 `8238de57a77faaa971b2f60d3356ed232b7b8dcf2f31dc8e9f550ce787c1a794`, release `v1.4.12` com asset `Radinho-1.4.12.apk`.
- Fila de reprodução 20 quadros (~400 ms), buffer de reprodução 6 quadros,
  hangover de fala 800 ms, queue WebSocket 8 KB e porta de ruído mais suave,
  mantendo streaming ao vivo sem gravação da frase.

## 4.14 Publicação 1.4.13 (compartilhar no WhatsApp e link estável Radinho-latest.apk)

- APK `1.4.13` (`versionCode 18`) assinado v2 (`CN=Radinho`), 11.889.563 bytes,
  SHA-256 `8238de57a77faaa971b2f60d3356ed232b7b8dcf2f31dc8e9f550ce787c1a794`, release `v1.4.13` com assets `Radinho-1.4.13.apk` e
  `Radinho-latest.apk`.
- Link estável sempre com a última versão:
  https://github.com/elizaelcezar/radinho/releases/latest/download/Radinho-latest.apk
  (cada nova release deve publicar o alias `Radinho-latest.apk`).
- Configurações → Compartilhar abre WhatsApp (ou seletor) com mensagem curta e link estável.

## 4.15 Publicação 1.4.14 (UI: barra do canal, bottom sheet, cartão compacto, compartilhar e update persistente; relay ownership)

- APK `1.4.14` (`versionCode 19`) assinado v2 (`CN=Radinho`), 11.933.739 bytes,
  SHA-256 `8238de57a77faaa971b2f60d3356ed232b7b8dcf2f31dc8e9f550ce787c1a794`, release `v1.4.14` com assets `Radinho-1.4.14.apk` e
  `Radinho-latest.apk`.
- Barra do canal com código + Copiar/Compartilhar e Voltar/Excluir; cartão de
  canal compacto com mutar/sair/entrar na mesma linha; paleta e atalhos da Home
  na barra inferior; criar/entrar em bottom sheet com colar inteligente e busca
  local Wi-Fi/Bluetooth; aviso de atualização persistente; share no topo da
  Home e seção Compartilhar nos ajustes.
- Relay `1.2.0` redeployado com `ownerKey` legada aceita na primeira entrada
  (recuperação de canal antigo pelo criador).

## 4.16 Publicação 1.4.15 (último a falar com horário)

- APK `1.4.15` (`versionCode 20`) assinado v2 (`CN=Radinho`), 11.933.739 bytes,
  SHA-256 `8238de57a77faaa971b2f60d3356ed232b7b8dcf2f31dc8e9f550ce787c1a794`, release `v1.4.15` com assets `Radinho-1.4.15.apk` e
  `Radinho-latest.apk`.
- `SessionState.lastSpeakerName`/`lastSpokeAt` registram o último turno (local ou
  remoto) e Home + tela do canal exibem “Último a falar: Nome às HH:mm”.

## 4.17 Publicação 1.4.16 (cartão do canal clicável e Salvar nome inline)

- APK `1.4.16` (`versionCode 21`) assinado v2 (`CN=Radinho`), 11.933.739 bytes,
  SHA-256 `8238de57a77faaa971b2f60d3356ed232b7b8dcf2f31dc8e9f550ce787c1a794`, release `v1.4.16` com assets `Radinho-1.4.16.apk` e
  `Radinho-latest.apk`.
- Cartão do canal na Home abre ao tocar; ficam só mutar e sair na linha do título.
- Botão Salvar dentro do campo Seu nome (trailingIcon), na mesma linha.

## 4.18 Relay 1.2.1 (proprietário fixo do canal 654321 = Elizael)

- `OWNER_NAME_OVERRIDES = { "654321": "Elizael" }` no relay: ao entrar no canal
  654321 com o nome Elizael, o serviço atribui a propriedade a ele e grava a
  `ownerKey` dele, mesmo que outra pessoa estivesse como dona; ao sair e voltar
  continua dono.
- Relay 1.2.1 com 44/44 testes; healthcheck `version: 1.2.1`; redeploy no Dokploy.

## 4.19 Relay 1.2.2 (log técnico automático dos turnos de fala)

- `audio_turn` em JSON no log do container (Dokploy): `roomRef`/`speakerRef`
  pseudônimos (hash), `startedAt`, `durationMs`, `frames`, `expectedFrames`,
  `coverage`, `lostFrames`, `seqGapEvents`, `outOfOrder`, `duplicates`,
  `maxGapMs`, `avgGapMs`, `cutSuspected` (lacuna de sequência >= 2 quadros,
  pausa > 220 ms ou cobertura < 85%).
- Sem gravação/armazenamento de áudio, sem nomes, salas ou IPs no log.
- 45/45 testes; healthcheck `version: 1.2.2`; redeploy no Dokploy.

## 4.20 Publicação 1.4.17 (busca local/compartilhar na barra, sons de comunicador, heads-up, cor da notificação)

- APK `1.4.17` (`versionCode 22`) assinado v2 (`CN=Radinho`), 11.933.783 bytes,
  SHA-256 `8238de57a77faaa971b2f60d3356ed232b7b8dcf2f31dc8e9f550ce787c1a794`, release `v1.4.17` com assets `Radinho-1.4.17.apk` e
  `Radinho-latest.apk`.
- Home: lupa individual de busca local + Criar canal/Entrar e linha “Indicar para um amigo”.
- Sons sintetizados estilo comunicador (PTT start + roger beep de fim local/remoto).
- Notificação flutuante com full-screen intent/categoria chamada e cor `#FF790D`.
- Relay 1.2.2 com log técnico `audio_turn` sem gravar áudio.

## 4.21 Relay 1.2.3 + app 1.4.18 (limite 16 por canal e log de lotação)

- Limite de participantes por sala elevado de 8 para 16 no app e no relay
  (`maxClientsPerRoom`, configurável; padrão 16).
- Novos logs no relay: `room_occupancy` e `room_full` com `roomRef` pseudônimo,
  `clients`, `peak`, `limit`, `fullRejected`; `audio_turn` inclui `listeners`,
  `roomPeak`, `roomLimit`, `backpressureSkips` para avaliar sobrecarga.
- App 1.4.18 (versionCode 23), 11.933.783 bytes, SHA-256 `8238de57a77faaa971b2f60d3356ed232b7b8dcf2f31dc8e9f550ce787c1a794`, release `v1.4.18`
  com assets `Radinho-1.4.18.apk` e `Radinho-latest.apk`; relay 1.2.3 com 46/46
  testes; redeploy Dokploy.

## 4.22 Publicação 1.4.19 (Home com botão único Hub/Menu)

- APK `1.4.19` (`versionCode 24`) assinado v2 (`CN=Radinho`), 11.933.783 bytes,
  SHA-256 `8238de57a77faaa971b2f60d3356ed232b7b8dcf2f31dc8e9f550ce787c1a794`, release `v1.4.19` com assets `Radinho-1.4.19.apk` e
  `Radinho-latest.apk`.
- Barra inferior da Home vira um único botão **Menu** que abre uma folha em
  lista com Buscar canais locais, Criar canal, Entrar em canal, Contatos,
  Configurações e Indicar para um amigo.

## 4.23 Publicação 1.4.20 (tela do canal clean, menus sem subtítulos e dica única de PTT)

- APK `1.4.20` (`versionCode 25`) assinado v2 (`CN=Radinho`), 11.933.783 bytes,
  SHA-256 `8238de57a77faaa971b2f60d3356ed232b7b8dcf2f31dc8e9f550ce787c1a794`, release `v1.4.20` com assets `Radinho-1.4.20.apk` e
  `Radinho-latest.apk`.
- Tela do canal com um botão **Menu** (Copiar código, Compartilhar, Voltar, Excluir);
  instruções de PTT só até a primeira fala (`pttHintSeen` persistente).
- Menus da Home e do canal sem frases de apoio (só ícone + título + seta).

## 4.24 Publicação 1.4.21 / relay 1.2.4 (criar entra direto, preview WhatsApp, barras escuras, bip PTT)

- APK `1.4.21` (`versionCode 26`) assinado v2 (`CN=Radinho`), 11.950.647 bytes,
  SHA-256 `8238de57a77faaa971b2f60d3356ed232b7b8dcf2f31dc8e9f550ce787c1a794`, release `v1.4.21` com assets `Radinho-1.4.21.apk` e
  `Radinho-latest.apk`.
- Criar canal entra direto; Entrar no canal detecta código no clipboard e abre
  o campo preenchido; folha de Menu sem subtítulos; barras escuras em
  diálogos/sheets; bip de PTT antes do microfone.
- Relay 1.2.4: página pública `/baixar` com Open Graph + `/radinho-icon.png`;
  WhatsApp compartilha link com preview de ícone pequeno + texto.

## 4.25 Publicação 1.4.22 / relay 1.2.5 (roster offline, leave e keepalive)

- APK `1.4.22` (`versionCode 27`) assinado v2 (`CN=Radinho`), 11.950.647 bytes,
  SHA-256 `8238de57a77faaa971b2f60d3356ed232b7b8dcf2f31dc8e9f550ce787c1a794`, release `v1.4.22` com assets `Radinho-1.4.22.apk` e
  `Radinho-latest.apk`.
- Relay 1.2.5: roster com offline, `leave` explícito (`removed`), reconexão
  mesma `ownerKey` sem duplicar; health OK.
- App: envia `leave` ao sair, respeita `online:false`/`removed`, serviço
  `START_STICKY` com ping silencioso de 45 s e wake lock renovado.

## 4.26 Publicação 1.4.23 / relay 1.2.6 (horário São Paulo)

- APK `1.4.23` (`versionCode 28`) assinado v2 (`CN=Radinho`), 11934263 bytes,
  SHA-256 `8238de57a77faaa971b2f60d3356ed232b7b8dcf2f31dc8e9f550ce787c1a794`, release `v1.4.23` com assets `Radinho-1.4.23.apk` e
  `Radinho-latest.apk`.
- “Último a falar” usa epoch real e formata em `America/Sao_Paulo`; relay 1.2.6
  loga `startedAt` em ISO `-03:00`; deploy Dokploy.

## 4.27 Relay 1.2.7 (canal 287829 também garantido para Elizael)

- `OWNER_NAME_OVERRIDES = { "654321": "Elizael", "287829": "Elizael" }`:
  ao entrar com nome Elizael nos canais 654321 ou 287829 o relay atribui a
  propriedade e atualiza a `ownerKey`, mesmo após reinício do celular/relay ou
  se outro participante entrou antes. 49/49 testes; health `1.2.7`.

## 4.28 Publicação 1.4.24 / relay 1.2.8 (reconexão limpa, sala com carência)

- APK `1.4.24` (`versionCode 29`) assinado v2 (`CN=Radinho`), 11934263 bytes,
  SHA-256 `8238de57a77faaa971b2f60d3356ed232b7b8dcf2f31dc8e9f550ce787c1a794`, release `v1.4.24` com assets `Radinho-1.4.24.apk` e
  `Radinho-latest.apk`.
- App sem sons de join/leave/roger beep durante reconexão/queda.
- Relay 1.2.8: sala vazia reservada 120 s; conexão substituída recebe `replaced`.

## 4.29 Publicação 1.4.26 (tipo de conexão por canal e Automático padrão)

- APK `1.4.26` (`versionCode 31`) assinado v2 (`CN=Radinho`), 11934263 bytes,
  SHA-256 `8238de57a77faaa971b2f60d3356ed232b7b8dcf2f31dc8e9f550ce787c1a794`, release `v1.4.26` com assets `Radinho-1.4.26.apk` e
  `Radinho-latest.apk`.
- Menu do canal: Tipo de conexão (Automático melhor conexão, Internet, Wi-Fi local, Bluetooth);
  criar canal já nasce em Automático.

## 4.30 Relay 1.3.0 (persistência permanente de salas/donos/roster)

- Estado gravado em JSON atômico via `RADINHO_STATE_FILE=/app/data/state.json`
  no volume Docker `radinho-state` montado em `/app/data` (Dokploy).
- Salas, `ownerKey`, bloqueios e roster offline sobrevivem a queda de todos os
  clientes, reinício do container e redeploy; sala só é apagada pelo dono.
- `keepEmptyRooms=true` por padrão; 50/50 testes; health `1.3.0`.

## 4.31 Publicação 1.4.28 (sem sons de entrar/sair, textos claros e Home leve)

- APK `1.4.28` (`versionCode 33`) assinado v2 (`CN=Radinho`), 11934263 bytes,
  SHA-256 `8238de57a77faaa971b2f60d3356ed232b7b8dcf2f31dc8e9f550ce787c1a794`, release `v1.4.31` com assets `Radinho-1.4.31.apk` e
  `Radinho-latest.apk`.
- Remove bipes PEER_JOIN/PEER_LEAVE; “Só você no canal”/“Aguardando alguém voltar”;
  pulso dos cartões só com fala ativa.

## 4.32 Publicação 1.4.30 (Seus canais automáticos e sem auto-conexão)

- APK `1.4.30` (`versionCode 36`): canais já participados aparecem em “Seus canais”
  sem reconectar/criar salas automaticamente; migração de `activeChannels`.

## 5. Segurança e operação

- Relay sem gravação, sem banco e sem logs de PII; salas em memória (instância
  única).
- Proteções embutidas: 8 participantes/sala, 4096 B de payload, rate limit por
  conexão, `Origin` recusado (`403`), `maxConnections=500`, `maxRooms=500`,
  `maxPendingHellos=100`, backpressure de áudio, logs agregados.
- O relay público está exposto diretamente via Traefik/Dokploy, sem WAF por IP
  dedicado; para uso crítico, coloque um hostname próprio atrás de Cloudflare
  com Rate Limiting/WAF.
- O APK publicado está assinado com a chave local `radinho.keystore` (não
  versionada). Guarde essa chave para conseguir atualizar o app mantendo a
  mesma assinatura.
