# Protocolo do Radinho — v1

Contrato único usado pelo app Android (Bluetooth, Wi-Fi local e Internet) e pelo
servidor de retransmissão. Qualquer mudança precisa atualizar app, servidor,
testes e este documento.

## 1. Áudio

- Captura: PCM 16 bits com sinal, mono, **16 kHz**.
- Compressão: **G.711 µ-law** (8 bits por amostra), sem estado entre quadros.
- Quadro: 320 amostras = **20 ms** → 320 bytes comprimidos.
- Taxa durante a fala: **128 kbit/s** por transmissor (half-duplex).
- DSP de voz no app (sem estado entre quadros): na captura, passa-altas ~78 Hz,
  low-shelf +2,8 dB em 220 Hz, corte de -1,5 dB em 480 Hz, presença +3 dB em
  3 kHz, high-shelf +1,5 dB em 5,5 kHz e nivelador/limitador suave; na
  reprodução, EQ complementar (+1,8 dB em 200 Hz, -1 dB em 450 Hz, +2 dB em
  2,8 kHz, +1 dB em 6 kHz) e leveler/limiter. Captura em `VOICE_RECOGNITION`
  com fallback para `MIC`/`VOICE_COMMUNICATION`, sem efeitos de plataforma.

### Pacote de áudio (325 bytes)

| Offset | Tamanho | Conteúdo |
| --- | --- | --- |
| 0 | 1 | Tipo: `0x01` (áudio da sala) ou `0x03` (áudio direto/privado) |
| 1 | 2 | `senderId` uint16 big-endian (1..65535) |
| 3 | 2 | `seq` uint16 big-endian (incrementa a cada quadro, com wrap) |
| 5 | 320 | Amostras G.711 µ-law |

O cliente preenche `senderId` com o próprio id; o hub/servidor **sobrescreve**
esses dois bytes com o id autenticado da conexão antes de retransmitir, sem
alterar o tipo. O transmissor nunca recebe o próprio áudio de volta.

O tipo `0x03` (áudio direto) só é aceito quando o remetente definiu um destino
válido na mesma sala via `dm`. Se o destino não existir, tiver saído, for o
próprio remetente ou o comando `dm` estiver ausente/inválido, o quadro é
descartado e o destino é limpo — **nunca** há fallback para broadcast.

## 2. Mensagens de texto (JSON UTF-8)

### Cliente → hub/servidor

- `{"t":"hello","v":1,"id":1234,"name":"Ana"}` — primeira mensagem, obrigatória
  (na Internet, inclui também `"room":"123456"`). Pode incluir
  `"ownerKey":"<8..64 alfanum/_->"`, segredo local do criador para manter a
  propriedade do canal ao sair/voltar; a propriedade não é transferida para os
  demais enquanto o criador estiver ausente (fica reservada à chave).
- `{"t":"name","v":1,"name":"Ana"}` — atualiza o próprio nome na sala atual
  (1..24 caracteres após sanitização); o hub/servidor reenvia `presence` e o
  cliente passa a usar o novo nome também em reconexões.
- `{"t":"kick","v":1,"target":1234}` — **somente o proprietário** remove um
  participante da sala (o alvo recebe `error`/`kicked` e é fechado com 1008).
- `{"t":"block","v":1,"target":1234}` — **somente o proprietário** remove e
  bloqueia o participante na sala (alvo recebe `error`/`blocked`; nova entrada
  com o mesmo id ou nome na sala é recusada com `blocked`; vale em memória
  enquanto a sala existir).
- `{"t":"delete","v":1}` — **somente o proprietário** exclui a sala: todos
  recebem `error`/`room_deleted`, são fechados (1008) e a sala é apagada.
- `{"t":"dm","v":1,"to":1234}` — define o destinatário do áudio direto
  (`0x03`) na sala atual; `to:0` limpa e volta a falar para todos. O destino
  precisa estar presente na mesma sala e ser diferente do remetente; caso
  contrário (ou se o destino sair), o destino é limpo e novo `dm` é exigido.
- `{"t":"ping"}` — opcional; o hub/servidor responde `{"t":"pong","v":1}`.

### Hub/servidor → cliente

- `{"t":"welcome","v":1,"id":1234,"room":"123456"}` — confirma a entrada. O
  cliente deve adotar o `id` recebido (o servidor pode reatribuir em colisão).
- `{"t":"presence","v":1,"peers":[{"id":1234,"name":"Ana"}]}` — lista completa
  de participantes da sala, enviada a todos sempre que alguém entra ou sai.
- `{"t":"busy","v":1}` — o canal está ocupado por outro transmissor; o cliente
  deve parar de capturar e avisar o usuário.
- `{"t":"pong","v":1}` — resposta ao ping.
- `{"t":"error","v":1,"code":"bad_room","message":"..."}` — erro seguido de
  fechamento da conexão.

### Validação

- `room`: exatamente 6 dígitos (`^[0-9]{6}$`), obrigatório na Internet.
- `name`: texto aparado, sem caracteres de controle C0/C1 nem caracteres de
  formatação Unicode (categoria `Cf`, ex.: bidi/zero-width), 1..24 caracteres;
  fallback `"Convidado"`.
- `id`: inteiro 1..65535. Em colisão na sala, o servidor/hub atribui outro id
  livre e informa no `welcome`.
- Presença: participantes offline ficam no roster (`online:false`) até enviarem
  `{"t":"leave","v":1}`; a saída explícita gera `removed:[id]` na presença.
- Limite: **16 participantes por sala** (incluindo o host no modo local).
- `dm`: `v` precisa ser `1` e `to` inteiro em `0..65535`; inválido limpa o
  destino (fail-closed).
- `kick`/`block`: `v == 1` e `target` inteiro em `1..65535`, diferente do
  próprio remetente; não-proprietário recebe `error`/`not_owner` e continua na
  sala. `delete`: `v == 1`.
- `presence` inclui `owner` (id do proprietário). O primeiro participante da
  sala vira proprietário; se ele sair sem excluir, o próximo na ordem estável
  de entrada assume e um novo `presence` é enviado.
- Erros novos: `kicked`, `blocked`, `room_deleted`, `not_owner`.
- O hub/servidor ignora ou rejeita `hello` repetido e mensagens JSON
  desconhecidas de clientes.

## 3. Transportes

### 3.1 Internet — WebSocket

- URL configurada pelo usuário, por exemplo `wss://radio.exemplo.com.br/ws`.
  Se o usuário informar só `host` ou `https://host`, o app normaliza para
  `wss://host/ws`. Caminhos explícitos são preservados.
- Handshake WebSocket no caminho `/ws` do servidor.
- Texto = mensagens JSON acima. Binário = pacote de áudio de 325 bytes.
- Primeiro quadro em até **5 s** deve ser `hello`; caso contrário a conexão é
  fechada (código 1008).
- Tamanho máximo de mensagem: **4096 bytes**.
- Ping/pong WebSocket (controle) é responsabilidade da biblioteca; o app envia
  ping WebSocket a cada 20 s.
- TLS é obrigatório em produção (`wss://`). O app em release aceita `ws://`
  apenas para loopback, redes privadas/link-local ou nomes `.local` (aviso
  visível de “sem TLS”); `ws://` para host público é aceito somente em build
  de desenvolvimento.
- Upgrades WebSocket com cabeçalho HTTP `Origin` são recusados com `403`
  (`forbidden_origin`): o app nativo não envia `Origin`, e isso fecha o vetor
  de cross-site WebSocket hijacking em navegadores.

### 3.2 Wi-Fi local — TCP

- O host abre um `ServerSocket` em `0.0.0.0`, começando na porta **8989** e
  tentando as 10 próximas se estiver ocupada.
- Em cada conexão TCP, os quadros são delimitados por comprimento:

```text
[length: uint32 big-endian][payload: length bytes]
```

- `payload` é exatamente o que trafegaria no WebSocket: um pacote de áudio de
  325 bytes (primeiro byte `0x01` ou `0x03`) **ou** um JSON UTF-8 (primeiro
  byte `{`).
- `length` válido: 1..4096. Valor inválido encerra a conexão.
- O cliente TCP conecta com timeout de 8 s, envia `hello` e aguarda `welcome`
  por até 5 s.
- Descoberta na LAN: o host escuta UDP na porta **8988**. Ao receber o
  datagrama exato `RADINHO_DISCOVER_V1`, responde em unicast para a origem:

```json
{"app":"radinho","v":1,"port":8989,"name":"Celular da Ana"}
```

No modo Automático, o anúncio inclui `auto`, `node` e, quando há código de
sala, `room` (seção 7.1).

- O cliente de descoberta envia `RADINHO_DISCOVER_V1` para
  `255.255.255.255:8988` e para os endereços de broadcast das interfaces
  locais, coleta respostas por ~3 s e também oferece entrada manual de IP
  (porta padrão 8989, ou `IP:porta`).

### 3.3 Bluetooth — RFCOMM (Bluetooth clássico)

- UUID do serviço: `8b9c7a52-3f1e-4d7a-9b6f-2f5c1d8e4a10`
  (`listenUsingRfcommWithServiceRecord("Radinho", UUID)`).
- Mesmo enquadramento de comprimento do TCP (seção 3.2).
- Host: aceita conexões de celulares **já pareados** no sistema; cada conexão
  entra no mesmo hub (até 16 participantes no total).
- Cliente: escolhe um aparelho pareado na lista e conecta com timeout de 8 s;
  envia `hello` e aguarda `welcome` por até 5 s.
- Não é necessário scanner: a lista usa apenas aparelhos pareados. O pareamento
  é feito nos Ajustes de Bluetooth do Android.

## 4. Hub local (TCP e Bluetooth) e servidor Internet

Regras idênticas de sala e de fluxo:

1. Ao entrar, o cliente recebe `welcome` e depois `presence` com todos.
2. Toda entrada/saída gera novo `presence` para todos os conectados.
3. **Controle de fala (floor)**: só há um transmissor por vez.
   - O floor pertence ao último `senderId` aceito enquanto chegarem quadros de
     áudio dele em intervalos de até **350 ms**.
   - Quadros de outro participante nesse período são descartados e o remetente
     recebe `{"t":"busy","v":1}` (no máximo um aviso a cada 250 ms).
   - Depois de 350 ms sem áudio, o floor fica livre.
   - No host local, o áudio do próprio host passa pela mesma regra; se estiver
     ocupado, o app do host recebe o aviso de ocupado localmente.
4. O host/servidor nunca ecoa áudio para o remetente.
5. **Áudio direto (`0x03`)**: só é entregue ao destino escolhido via `dm` na
   mesma sala, respeitando o mesmo floor/controle de fala. Destino ausente ou
   inválido descarta o quadro (fail-closed). Quando o destino sai, o destino
   direto de quem falava com ele é limpo.
6. No Automático local, o hub pode ter um `room` (6 dígitos): `hello` com
   `room` diferente ou ausente recebe `error`/`bad_room` e é fechado.
   O `LocalHub` aplica as mesmas regras de proprietário (`kick`/`block`/
   `delete`), presença com `owner`, bloqueio por id/nome e transferência de
   proprietário ao sair.
7. Sem gravação, sem banco de dados e sem histórico de áudio. Salas vazias são
   descartadas imediatamente (Internet) ou encerradas com o canal (local).

## 5. Servidor Internet — HTTP

- `GET /health` → `200 application/json`:
  `{"ok":true,"service":"radinho-relay","version":"1.2.7","rooms":0,"clients":0}`
- `GET /` → `200 application/json` com nome, versão e endpoints (sem HTML).
- WebSocket em `/ws`; qualquer outro caminho → `404` JSON; upgrade com
  `Origin` → `403` JSON (`forbidden_origin`).
- Porta via `PORT` (padrão `8080`), host via `HOST` (padrão `0.0.0.0`).
- Limites globais de proteção (configuráveis em `createRelayServer`):
  `maxConnections` (padrão 500), `maxRooms` (padrão 500) e
  `maxPendingHellos` (padrão 100). Ao exceder: `503` JSON com
  `code:"server_busy"` no upgrade, ou `error`/`server_busy` (fechamento 1008)
  ao tentar criar sala além do limite. Salas existentes continuam aceitando
  até 16 participantes.
- Rate Limiting/WAF por IP no hostname público (Cloudflare) continua sendo a
  defesa recomendada contra abuso; os limites acima são a última barreira do
  processo.
- Logs mínimo necessário: sem gravar nomes, códigos de sala, áudio ou IPs.

## 6. Latência e fluidez (requisito de produto)

O Radinho precisa parecer **instantâneo**: a voz sai alguns quadros após o toque
no PTT e o botão reage no mesmo frame do toque.

- **Sem compressão extra**: `perMessageDeflate: false` no WebSocket (servidor e
  cliente). O payload já é G.711 µ-law de 128 kbit/s.
- **Sem buffering desnecessário**: cada quadro de 20 ms é enviado assim que é
  capturado; o relay repassa imediatamente, sem lotes, timers ou filas.
- **TCP sem Nagle**: `TCP_NODELAY` em todos os sockets TCP (servidor, cliente e
  hub local) e tráfego com baixa latência quando suportado.
- **Backpressure**: se o socket de um receptor acumular mais de ~8 KB
  (`bufferedAmount` no servidor / `queueSize` no OkHttp), quadros de áudio
  antigos são descartados em vez de enfileirar áudio atrasado. Mensagens de
  controle (`welcome`, `presence`, `busy`, `error`) nunca são descartadas.
- **Fluxo ao vivo (streaming), nunca gravação-e-envio**: enquanto o PTT estiver
  pressionado, o transmissor envia um quadro a cada 20 ms e o receptor reproduz
  os primeiros quadros **enquanto o outro ainda está falando**, sem esperar o
  fim da fala e sem arquivo temporário. O áudio termina alguns milissegundos
  depois de soltar o botão; o que já foi enviado continua tocando até o fim.
- **Playback ao vivo**: fila de reprodução curta; se o atraso acumulado passar
  de ~120 ms, descarte os quadros mais antigos para voltar ao tempo real.
  Inicie a reprodução no primeiro quadro recebido, sem pré-buffer de fala
  inteira; o buffer do `AudioTrack` deve ser apenas o mínimo estável.
- **Captura pronta**: `AudioRecord`/`AudioTrack` são preparados ao entrar no
  canal; o PTT apenas inicia/para a captura, sem recriar o motor de áudio.
- **Qualidade de voz**: DSP puro in-place por quadro (sem alocação) com EQ de
  captura e reprodução + leveler/soft-limiter descritos na seção 1, evitando
  timbre “de lata” e estouros; `AudioRecord` e `AudioTrack` rodam em threads
  `URGENT_AUDIO`, com buffer mínimo estável (`AudioBufferPolicy`).
- **UI desacoplada do áudio**: o caminho de cada quadro (20 ms) não atualiza o
  estado do Compose; só mudanças de estado (início/fim de fala, participantes,
  conexão) recompoem a tela. Animações rodam a 60 fps.
- **Hang time curto**: o floor expira em 350 ms, liberando o próximo falante
  rapidamente.

## 7. Modo Automático (extensão compatível do protocolo)

O modo **Automático** é o modo padrão e funciona **sem configuração** para
quem está perto. Ele escolhe e alterna o transporte sozinho, na ordem de
prioridade:

1. **Wi-Fi local** (mesma rede/hotspot; sinal bom ~50 m);
2. **Bluetooth** (aparelhos pareados por perto; sinal bom ~10 m);
3. **Internet** (relay `wss://`, qualquer distância), somente quando o usuário
   informar um código de 6 dígitos e houver servidor configurado.

A escolha é por disponibilidade/prioridade, não por medição de velocidade; a
troca de transporte faz uma reconexão breve e explícita (“Trocando para…”).

### 7.1 Wi-Fi local automático (sala opcional)

- Cada celular em Automático mantém um host local (TCP 8989..8998 + UDP 8988)
  e consulta a descoberta periodicamente.
- O anúncio UDP do host em Automático é o mesmo da seção 3.2, com campos
  opcionais a mais (`node` e, quando há código de sala, `room`):

```json
{"app":"radinho","v":1,"port":8989,"name":"Celular da Ana","auto":1,"node":"a1b2c3d4","room":"123456"}
```

  - `auto: 1` identifica um host de Automático; `node` é um id local aleatório
    persistente de 8 hexadecimais (não é o id de participante do protocolo).
  - `room` é o código de 6 dígitos quando a sala é fechada; sem código, o campo
    é omitido (sala aberta). Implementações antigas ignoram campos extras.
- O código isola a sala também no modo local: o cliente só considera hosts
  Automáticos com o **mesmo** `room` (ou ambos sem código); o `hello` local
  inclui o mesmo `room` quando há código e o `LocalHub` rejeita com
  `bad_room` qualquer `room` diferente/ausente. Sem código, a eleição continua
  aberta como antes.
- Dois aparelhos só se conectam se o `node` menor (comparação lexicográfica)
  for o host: o aparelho de `node` maior conecta ao host de menor `node` entre
  os descobertos da mesma sala; o de menor `node` apenas aceita. Isso evita
  conexões duplicadas quando ambos estão em Automático.

### 7.2 Bluetooth automático (sala opcional)

- Cada aparelho em Automático abre o servidor RFCOMM do Radinho (mesmo UUID),
  se o Bluetooth estiver ligado e permitido.
- Para evitar conexões duplicadas sem descobrir o outro antes, vale a ordem
  lexicográfica (case-insensitive) do **nome do adaptador Bluetooth**: o
  aparelho com nome maior tenta conectar aos aparelhos pareados com nome menor;
  o de nome menor apenas escuta. Nomes iguais não geram tentativa automática
  (fallback para Wi-Fi/Internet).
- O `hello` inclui o `room` do Automático quando há código; o host local só
  aceita o mesmo código (`bad_room` caso contrário). Sem código, qualquer
  aparelho Radinho em Automático pareado é aceito (o host pode aceitar vários
  clientes, até 8 no total). O cliente tenta os pareados elegíveis em
  sequência, com timeout curto por tentativa, e para ao encontrar o primeiro
  host válido.

### 7.3 Internet, salas e troca automática

- **Sem código informado** (ou sem servidor configurado), o Automático é
  somente local: mantém Wi-Fi e Bluetooth ativos na sala aberta e fica em
  “Procurando alguém por perto…” até encontrar um par. Nada de configuração é
  exigido para usar perto.
- **Com código de 6 dígitos**, o app isola a sala no local e usa o fallback
  Internet com esse `room` quando há servidor configurado. Ao detectar um par
  local elegível da mesma sala, troca para o transporte local de maior
  prioridade.
- O app guarda até 8 salas em `Minhas salas`, cada uma com o código e o
  **modo de criação** (`AUTO` ou `INTERNET`), sem códigos duplicados entre os
  modos; criar uma sala sorteia um código inédito e selecionar/entrar numa sala
  salva muda o app para o modo em que ela foi criada. No Automático, o código
  isola a sala em Wi‑Fi local/Bluetooth e no fallback Internet; no modo
  Internet, a sala é isolada no relay. Cada código é uma sala independente no
  mesmo relay (até 16 participantes por sala, várias salas simultâneas).
- O app pode manter **várias salas ativas simultaneamente** (uma sessão por
  sala, cada uma com seu próprio `hello`/`welcome` e `dm`); a sala em foco usa o
  PTT e reproduz áudio, enquanto as demais continuam conectadas com o áudio
  silenciado localmente e indicador de fala nas abas.
- Se o transporte local cair, volta ao próximo disponível (Bluetooth ou
  Internet) e retoma a busca local. Se não houver servidor nem par local, o
  canal fica em “Procurando alguém por perto…”, com o PTT desabilitado, sem
  encerrar o serviço em primeiro plano.
- Falhas no Internet em Automático não encerram o canal: o app continua
  tentando reconectar em segundo plano e buscando um par local.
- Limitação conhecida: aparelhos com o mesmo nome de adaptador Bluetooth não se
  auto-detectam por Bluetooth; usam Wi-Fi local ou Internet.
