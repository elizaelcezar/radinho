# Radinho — rádio comunicador para celulares

App Android nativo, minimalista, para conversar como em um **rádio comunicador
(PTT / push-to-talk)**: segure o botão, fale e solte. O outro celular ouve
**ao vivo, enquanto você fala**.

**Baixe, abra e toque em “Entrar”.** No modo padrão **Automático**, dois
celulares com o Radinho por perto se encontram sozinhos por Wi‑Fi local ou
Bluetooth. Para falar a longa distância, use o fallback Internet com um código
de 6 dígitos.

![Prévia do layout do Radinho](docs/preview/radinho-layout.png)

## Modos e alcance (com sinal bom)

| Modo | Alcance típico | Precisa de internet? | Como se encontram |
| --- | --- | --- | --- |
| **Automático** (padrão) | Melhor sinal disponível | Não (perto) / Sim (longe) | Wi‑Fi local (~50 m) → Bluetooth (~10 m) → Internet (qualquer distância) |
| **Wi‑Fi local** | **~50 m** (mesma rede ou hotspot) | Não | Descoberta automática na LAN ou IP manual |
| **Bluetooth** | **~10 m** (aparelhos pareados) | Não | Lista de aparelhos já pareados |
| **Internet** | **Qualquer distância** (Wi‑Fi ou 4G/5G) | Sim | Código de 6 dígitos + servidor de voz |

Os alcances são valores típicos com sinal bom e sem barreiras fortes; paredes,
obstáculos e interferência reduzem o alcance. A escolha do Automático é por
**disponibilidade e prioridade** (Wi‑Fi local > Bluetooth > Internet), não por
medição de velocidade em tempo real. Ao trocar de transporte, há uma
reconexão breve e explícita (“Trocando para…”).

## Recursos

- **Sem configuração para perto**: modo Automático com um único botão
  **Entrar**. Ele mantém Wi‑Fi local e Bluetooth ativos, encontra o outro
  celular sozinho e alterna automaticamente entre os transportes; se a conexão
  local cair e houver código + servidor, volta para a Internet.
- **PTT instantâneo e fluido**: quadros de 20 ms (16 kHz, G.711 µ-law,
  128 kbit/s durante a fala), streaming quadro a quadro — o receptor começa a
  ouvir antes de o transmissor soltar o botão. Sem gravar-e-enviar.
- **Voz clara, sem “som de lata” nem chiado**: captura em
  `VOICE_COMMUNICATION` (VoIP, com fallback `VOICE_RECOGNITION`/`MIC`), DSP de
  captura com passa-altas, EQ de corpo/presença, passa-baixas em 6,8 kHz,
  nivelador mais conservador (+8 dB máx.) e **porta de ruído suave**; na
  reprodução, EQ complementar, passa-baixas e nivelador (+6 dB máx.) com porta
  de ruído — reduzindo chiado/ruído de microfone em celulares ruidosos sem
  estourar nem abaixar demais a voz. O mesmo processamento roda em qualquer
  transporte (Wi‑Fi, Bluetooth, Automático e Internet); o relay só encaminha os
  pacotes, sem gravar nem decodificar áudio.
- **Salas ativas com efeito ao vivo**: na Home, o cartão da sala que está
  recebendo/transmitindo ganha brilho e borda menta pulsantes, ponto animado e
  barras de voz; as demais ficam discretas.
- **Terminologia “canal”**: toda a interface e mensagens usam **canal/canais**
  (criar canal, entrar no canal, meus canais, excluir canal, sair do canal).
- **Buscar canais (somente Wi‑Fi local/Bluetooth)**: botões explícitos
  **Buscar canais** (com lupa) na Home para Wi‑Fi local e Bluetooth, e dentro
  das telas de entrada locais para buscar/atualizar a lista sob demanda. Salas
  de Internet (código de 6 dígitos) são privadas e **não** aparecem em busca:
  só entram quem digitar o código.
- **Carrossel de participantes**: a fileira de usuários vira um carrossel
  horizontal de uma linha (altura fixa) — o layout nunca cresce nem esconde
  botões com até 8 pessoas, e o carrossel rola sozinho até quem está falando.
- **Cartões de participantes estáveis**: os cartões têm tamanho fixo; ao
  selecionar privado ou quando alguém fala, o conteúdo/ícones mudam no mesmo
  espaço sem redimensionar nem trocar de linha. **Áudio direto para uma
  pessoa**: na tela do canal, os participantes
  aparecem em botões maiores e animados; toque em um deles para falar **só com
  ele** (áudio `0x03` roteado apenas ao destino); toque em **Todos** para voltar
  à sala. Um selo e o botão de falar deixam explícito quando está “para todos”
  (laranja) ou “privado” (azul, com cadeado). Se a pessoa sair, o envio direto
  é limpo (nunca cai para broadcast por engano).
- **Home com um cartão por sala ativa**: depois de entrar, cada sala ativa
  aparece em seu próprio cartão com nome/código, modo/transporte, participantes
  presentes, quem está falando e selo de proprietário; **Encerrar** e
  **Abrir/Voltar ao canal** ficam dentro de cada cartão. A barra inferior fica
  só com **Criar ou entrar em outra sala**, e o campo de código abre sob
  demanda — sem repetir modo, código e painel.
- **Várias salas ativas ao mesmo tempo**: cada sala fica conectada em uma aba
  própria na tela do canal; dá para receber de diferentes pessoas, alternar de
  aba sem encerrar as outras e encerrar só a sala em foco. As salas em segundo
  plano continuam conectadas, mostram indicador animado quando alguém está
  falando e ficam com o áudio silenciado até você abrir a aba delas. Na Home,
  o cartão de salas ativas não esconde mais o painel: você pode criar/entrar em
  outra sala sem encerrar a atual.
- **Salas separadas, código + modo**: cada código de 6 dígitos é uma sala
  independente (até 8 pessoas por sala, várias salas ao mesmo tempo no relay).
  No Automático, o código também isola a sala no Wi‑Fi local/Bluetooth. O app
  guarda até 8 salas em **Minhas salas** (cada uma com o modo em que foi
  criada), nunca cria códigos duplicados entre Automático/local/Bluetooth e
  Internet, e ao selecionar/entrar numa sala já muda para o modo dela.
- **Conexão padrão inteligente**: com internet, o app usa o modo **Internet**
  e esconde os modos locais; sem internet, sugere automaticamente apenas as
  opções que funcionam offline (Automático/Wi‑Fi local/Bluetooth).
- **Contra cortes em redes móveis (jitter)**: fila de reprodução ampliada para
  ~400 ms (sem pré-buffer: o 1º quadro toca na hora), buffer de `AudioTrack`
  mínimo de ~120 ms, tolerância de 800 ms antes de encerrar o turno de fala
  (evita flush/“piscar” por rajadas de 4G) e fila de saída WebSocket de 8 KB;
  porta de ruído mais gradual para não picotar fala baixa. Continua ao vivo,
  sem gravar/reenviar a frase depois.
- **Baixa latência**: captura e reprodução em modo de baixa latência, buffers
  pequenos, `TCP_NODELAY`, WebSocket sem compressão extra, fila curta que
  descarta áudio atrasado, backpressure no hub local e liberação do canal em
  350 ms após o fim da fala (um falante por vez).
- **Funciona com o app fechado**: a sessão ativa vive em um **serviço em
  primeiro plano** com notificação silenciosa. Pode minimizar, bloquear a tela
  ou remover o Radinho dos recentes: o canal continua recebendo e tocando.
  - A notificação mostra o estado (“Ouvindo…”, “Ana está falando…”,
    “Trocando para Wi‑Fi local…”, “Procurando alguém por perto…”) e tem a ação
    **Encerrar**. Toque nela para voltar ao canal.
  - Na tela do canal, voltar/minimizar **não encerra**: a Home mostra o banner
    **Canal ativo** com **Voltar ao canal** e **Encerrar**.
  - No modo Internet, queda de rede (ex.: troca Wi‑Fi ↔ 4G) mantém o serviço e
    **reconecta automaticamente** à mesma sala, com backoff curto (0,8 s → 10 s).
  - Para falar com o app fechado é preciso abrir o Radinho (o recebimento é
    contínuo; a transcrição fica na tela do canal).
- **Interface mínima e inteligente**: com internet mostra só o modo
  **Internet** e o campo de sala (com **Criar sala** / **Criar outra** e
  **Minhas salas**); sem internet mostra as opções locais. Tema escuro, laranja
  para “para todos/falando”, menta para “recebendo”, azul para “privado”, botão
  gigante com ondas animadas, botões maiores e animados de participantes,
  abas de salas ativas, háptica e opção “Toque para falar” (acessibilidade).
- **Servidor de voz incluído** em [`server/`](server/README.md): Node.js 20+,
  dependência única `ws`, sem banco, sem gravação, logs sem PII, Dockerfile
  non-root com healthcheck.
- **Botões ao alcance do polegar**: as ações principais e a navegação ficam
  em uma **barra inferior fixa em todas as telas** — Home (Criar/Entrar,
  Encerrar/Voltar ao canal, + outra sala), Configurações (Voltar) e tela do
  canal (Voltar/minimizar, copiar código/endereço, Excluir para o proprietário
  e Encerrar com confirmação), além das abas de salas no rodapé; o topo do canal
  fica só com o título/estado e o PTT continua grande na região inferior central.
- **Último a falar com horário**: o canal mostra “Último a falar: Nome às
  HH:mm” no cartão da Home e na tela do canal, atualizado a cada novo turno
  (local ou remoto).
- **Aviso de atualização persistente**: a versão mais nova encontrada fica
  guardada no aparelho e o cartão **“Nova versão disponível”** continua na Home
  mesmo offline ou se a consulta ao GitHub falhar (rate limit/rede); só some
  depois de instalar a versão nova ou quando não há release mais recente.
- **Salvar nome inline**: o botão **Salvar** fica dentro do campo “Seu
  nome”, na mesma linha, em vez de abaixo do campo.
- **Cartão do canal compacto**: tocar no cartão **entra no canal**; na linha do
  título ficam só os ícones de **Silenciar** e **Sair** (porta saindo,
  vermelho). Os botões grandes “Encerrar/Abrir canal” foram removidos.
- **Barra inferior da Home**: **Contatos** e **Configurações** saíram do topo
  e ficaram na barra inferior, junto com **Criar canal**/**Entrar** (ou
  **Buscar canais**/**Abrir** nos modos locais), ao alcance do polegar.
- **Colar código inteligente**: o campo de código mostra **Colar código
  XXXXXX** quando o clipboard tem um código de 6 dígitos (inclusive extraído
  de mensagens do WhatsApp com link); o campo de IP local também detecta e
  cola endereços.
- **Buscar canais locais**: na folha de criar/entrar há **Buscar canais locais
  (Wi-Fi e Bluetooth)** com abas para ver canais Wi-Fi da rede/hotspot, campo
  para IP e aparelhos Bluetooth pareados.
- **Criar/entrar em outro canal em bottom sheet**: com canais ativos, o botão
  **Criar ou entrar em outro canal** abre uma folha deslizando de baixo (como a
  barra inferior), com campo de código e ações **Criar canal**/**Entrar**; o
  formulário não aparece mais como cartão no meio da Home.
- **Barra do canal**: mostra o **código do canal** com botões **Copiar** e
  **Compartilhar** (WhatsApp com código + link estável), e na linha inferior
  **Voltar** e **Excluir** (proprietário). **Sair/Encerrar** fica na Home e na
  notificação, fora da tela do canal.
- **Barra do canal com rótulos**: os botões inferiores do canal agora têm
  ícone + texto (**Voltar**, **Copiar**, **Excluir**, **Sair**) em blocos
  individuais, deixando claro o que cada um faz.
- **Home com ações claras**: **Contatos** e **Configurações** ficam em dois
  botões compactos rotulados lado a lado abaixo do logo (sem quebra de linha),
  e a barra inferior mantém **Criar ou entrar em outro canal**; no canal, a
  barra de ações fica sempre no rodapé, sem sobrepor o conteúdo.
- **Canal sem cortes**: os cartões do carrossel não usam mais escala que
  cortava a borda esquerda; “Todos” ficou mais largo e com texto curto, e o
  carrossel mantém altura fixa sem esconder o PTT ou a barra inferior.
- **Sem lista de histórico na Home**: o campo de canal não mostra mais chips
  “Meus canais”; os canais ativos são restaurados automaticamente e a criação
  usa código único.
- **Contatos**: a Home tem um botão de **Contatos** com as pessoas que já
  estiveram em canais com você (nome, último canal, disponível agora). Se a
  pessoa estiver em um canal ativo, **Falar direto** foca o canal e ativa o
  áudio privado nela sem criar canal novo; se não estiver, o botão reabre o
  último canal para chamar (a pessoa precisa estar nele). Tudo salvo apenas no
  aparelho (até 50 contatos).
- **Notificação flutuante interativa**: quando alguém está falando em
  qualquer canal ativo, o app mostra uma notificação heads-up com o nome de
  quem fala e o canal; o botão **Responder** arma a resposta e abre o microfone
  automaticamente quando o falante terminar (sem abrir o app), virando
  **Parar** durante a sua fala. Também há **Cancelar** enquanto aguarda e a
  notificação some quando a fala acaba.
- **Sons da interface**: tons curtos e distintos para ações e eventos —
  pressionar/soltar o PTT (agudo/grave), entrada de novo participante (chime
  ascendente), saída, criação de sala (sequência 0‑1‑2), entrada em sala,
  seleção de privado (duplo tom) × todos, sucesso/erro e toques de navegação.
  Pode ser desligado em **Configurações → Fala → Sons da interface** (padrão
  ligado); os sons usam `ToneGenerator` (sem arquivos extras).
- **Compartilhar em destaque**: botão de ícone no canto superior direito da
  Home e seção própria **Compartilhar** nas Configurações (fora de Privacidade
  e bateria) abrem o WhatsApp com o ícone e o link estável.
- **Indicar para um amigo**: em Configurações, o botão **Compartilhar** abre o
  WhatsApp (ou o seletor de apps, se não instalado) com uma mensagem curta e o
  **link estável da última versão**:
  `https://github.com/elizaelcezar/radinho/releases/latest/download/Radinho-latest.apk`.
  Vai junto uma miniatura com o **ícone do Radinho** (PNG em `res/raw`) como
  anexo/imagem com legenda no WhatsApp.
- **Configurações em uma tela**: nome, fala/sons, atualização e
  privacidade/bateria em cartões compactos (dois switches lado a lado,
  atualização em uma linha) para caber na tela sem precisar rolar. O servidor
  de internet é único, embutido no APK, e não aparece nem pode ser alterado
  pelo usuário.
- **Detecção rápida de internet**: além dos callbacks de conectividade, o app
  revalida a rede a cada ~0,7 s e logo após a perda (150 ms/550 ms), sugerindo
  os modos locais quase imediatamente ao desligar Wi‑Fi/dados.
- **Salvar nome com confirmação**: em Configurações o nome tem botão
  **Salvar nome** e mensagens claras — **“Alteração não salva”**, **“Nome
  salvo ✓”** / **“Salvo: Nome”** — para não deixar dúvida se a alteração foi
  aplicada.
- **Nome na primeira entrada**: no primeiro acesso o app pede **“Como você
  quer aparecer?”** antes de entrar em qualquer sala; sem nome válido o botão
  **Continuar** fica desabilitado e nenhum nome genérico é usado. O nome fica
  salvo e pode ser alterado em Configurações; ao editar com salas ativas, o
  novo nome é enviado na hora (`{"t":"name"}`) para todas as salas e atualiza
  os participantes sem precisar sair/entrar.
- **Canais restaurados ao reabrir/atualizar o app**: os canais ativos de
  Internet/Automático ficam salvos localmente (`activeChannels`); ao reabrir o
  app ou após atualizar o APK, eles são reconectados automaticamente (com a
  mesma `ownerKey`, mantendo a propriedade) e aparecem na Home; encerrar o
  canal remove da lista.
- **Participantes offline**: quando alguém fecha o app ou fica sem
  internet, ele **não some do canal** na tela de quem ficou: o cartão fica
  marcado como **Offline** (não clicável para privado) e volta ao normal se
  reconectar (mesmo nome/id). A sala/Home mostram quem está offline entre os
  participantes. Sair/remover/bloquear pelo proprietário remove o cartão.
- **Proprietário persistente do canal**: o criador guarda uma chave local
  determinística (Android ID + código do canal, sobrevive a limpar dados ou
  reinstalar o APK) enviada no `hello`; se sair/fechar o app, a propriedade fica
  reservada e não passa para outro participante. Ao voltar com a mesma chave,
  recupera o cargo de **PROPRIETÁRIO** e o botão **Excluir canal**. A exclusão
  definitiva limpa a reserva. Canais legados sem chave podem ser reivindicados
  pelo primeiro cliente atualizado que entrar com `ownerKey`.
- **Proprietário da sala**: o primeiro a entrar vira proprietário (o cargo
  transfere para o próximo ao sair). Na tela do canal ele vê **PROPRIETÁRIO** e
  pode **remover** um participante (kick), **bloquear** (não volta àquela sala
  com o mesmo id/nome, em memória) ou **excluir a sala** pelo botão vermelho
  explícito **“Excluir sala”** na parte inferior da tela do canal,
  desconectando todos. As ações pedem confirmação e funcionam no Automático
  local e na Internet. **Encerrar/Sair** também abre confirmação informando que
  você sairá da sala (e que ela continua para os demais, se houver).
- **Atualização dentro do app**: o Radinho consulta a última release pública
  no GitHub ao abrir, ao voltar para o app (com intervalo mínimo de 60 s) e
  quando a internet volta; assim que há um APK mais novo que o instalado,
  mostra imediatamente no topo da Home o cartão **“Nova versão X disponível”**
  (e também em **Configurações → Atualização**). Se a API do GitHub falhar/limitar,
  o app usa o redirecionamento da página `/releases/latest` como fallback para
  ainda descobrir a versão e montar o link do APK. O botão **Baixar e atualizar** baixa o APK para o
  armazenamento privado do app, mostra o progresso e abre o instalador do
  Android (o sistema pede a confirmação e, na primeira vez, a permissão para
  instalar apps desta origem). Também há o botão **Verificar atualização**.
- **Ícone do app igual ao símbolo interno**: o ícone da tela inicial/launcher
  agora usa o mesmo quadrado laranja em gradiente com as ondas de rádio
  escuras do símbolo interno do Radinho.
- **Logo central maior com brilho pulsante e botões grandes**: a Home abre
  com o símbolo do Radinho centralizado e efeito de brilho; botões principais
  têm 60 dp de altura, cartões de modo maiores e alvos de toque amplos em
  todas as telas.
- **Visual repaginado (minimalista)**: tema azul-escuro profundo com brilho
  radial laranja discreto, símbolo da marca com pulso suave, cartões de modo em
  gradiente, radar/órbitas animadas no botão de falar, barras de voz animadas e
  botões/abas com animações suaves, sem telas ou textos extras — mantendo a
  usabilidade e a acessibilidade.
- **Privacidade**: sem contas, rastreamento ou analytics. Bluetooth e Wi‑Fi
  local não saem da rede local. No modo Internet o áudio passa pelo servidor
  configurado, sem ser gravado. O áudio direto (`0x03`) continua restrito à
  mesma sala e só chega ao participante escolhido.

## Instalação

- **Link estável (sempre a última versão):**
  <https://github.com/elizaelcezar/radinho/releases/latest/download/Radinho-latest.apk>
- **Download desta versão:** [Radinho-1.4.16.apk](https://github.com/elizaelcezar/radinho/releases/download/v1.4.16/Radinho-1.4.16.apk)
  (também disponível em `/workspace/Radinho-1.4.16.apk` neste ambiente e em
  `app/build/outputs/apk/release/app-release.apk` após o build).
- SHA-256 do APK final: `fa0206a9f983ef1a88a116470b9087cc6028e6e324be4a6562c12cc25532672f`.
- **Servidor padrão já embutido:** `wss://radinho.168.138.247.146.sslip.io/ws`
  (HTTPS/WSS público com TLS Let's Encrypt, publicado no Dokploy; healthcheck
  `https://radinho.168.138.247.146.sslip.io/health`). Internet e Automático
  remoto funcionam sem configurar nada: basta combinar o código de 6 dígitos.
- Requisitos: **Android 8.0+ (API 26)**; `targetSdk 35`.
- Pacote: `app.radinho.ptt` · versão `1.4.16` (versionCode 21) · assinatura v2
  (`CN=Radinho`).
- Permissões: microfone, notificações (Android 13+), Bluetooth (modos
  Bluetooth/Automático), internet/Wi‑Fi, multicast Wi‑Fi, serviço em primeiro
  plano, wake lock e áudio.

Para instalar manualmente: copie o APK para o celular e abra (permita
“instalar apps desconhecidos” para o gerenciador de arquivos), ou use
`adb install Radinho-1.4.16.apk`.

## Como usar

### Automático — o jeito mais simples (sem configurar nada)

1. Sem internet, o app sugere o **Automático** (e os modos locais). Com
   internet, o padrão é o modo **Internet**; para falar por perto offline,
   desligue a internet ou use uma rede sem acesso externo. Conceda
   microfone/notificações; se o Bluetooth estiver disponível, o app pede
   permissão e pode solicitar que ele seja ativado.
2. No Automático, o app procura o outro celular por perto e conecta sozinho.
   - Na mesma rede Wi‑Fi/hotspot, usa **Wi‑Fi local** (~50 m).
   - Se não houver Wi‑Fi em comum, mas os aparelhos estiverem **pareados** e
     com Bluetooth ligado, usa **Bluetooth** (~10 m).
   - Se um par local cair, volta para a próxima opção disponível e continua
     procurando.
3. Para falar a longa distância, digite um código de 6 dígitos no campo
   **Sala** (ou toque em **Criar sala** para gerar um novo) e toque em **Entrar**
   nos dois celulares. Sem par local, o app usa a Internet; quando os aparelhos
   se aproximarem de novo, troca para Wi‑Fi local/Bluetooth.
4. Para usar **outra sala**, digite outro código ou toque em **Criar outra**;
   cada código vira uma sala independente e fica salvo em **Minhas salas**
   (até 8), sem duplicatas. O chip mostra o código e o modo de criação; ao
   tocar nele o app já muda para esse modo. Seus contatos precisam usar o mesmo
   código para se encontrar.
5. **Mais de uma sala ativa**: com uma sala aberta, volte/minimize: a Home
   continua mostrando o campo de sala; entre em outra sala. As duas ficam
   conectadas e aparecem como abas na tela do canal; toque na aba para alternar,
   ou encerre só a sala em foco.

Sem código, o Automático local fica na sala aberta: qualquer celular por perto
com o Radinho aberto em Automático (na mesma rede Wi‑Fi, ou já pareado no
Bluetooth) pode entrar no canal. Com código, até o modo local isola a sala. Use
os modos manuais se quiser controlar quem participa.

### Wi‑Fi local (manual)

1. Conecte os dois celulares na **mesma rede Wi‑Fi** (ou ative o hotspot de um
   e conecte o outro).
2. Celular A: **Wi‑Fi local → Abrir canal**. O topo e o cartão de espera mostram
   o endereço `IP:porta` (ex.: `192.168.0.10:8989`) com botão de copiar.
3. Celular B: **Wi‑Fi local → Entrar em um canal**. O app busca hosts Radinho
   na rede; toque no host encontrado ou digite `IP`/`IP:porta`.
4. Segure **Falar**. O host também fala e ouve; até 8 pessoas podem entrar.

> Alguns roteadores/hotspots isolam clientes (AP isolation) ou bloqueiam UDP.
> Nesse caso use a entrada manual de IP; se nem assim conectar, use Bluetooth
> ou Internet.

### Bluetooth (manual)

1. Pareie os dois celulares em **Ajustes › Bluetooth** do Android (uma vez).
2. Celular A: **Bluetooth → Abrir canal**. O app aguarda um aparelho pareado.
3. Celular B: **Bluetooth → Entrar em um canal**, toque no aparelho pareado.
4. Segure **Falar**. O botão **Abrir Ajustes de Bluetooth** na lista abre os
   Ajustes do sistema.

### Internet (grandes distâncias)

1. **O APK usa o servidor do Radinho já embutido** (relay público no Dokploy,
   TLS via Traefik). O endereço não é exibido nem editável no app; não é
   preciso configurar nada — basta digitar o código da sala e entrar.
2. No modo **Internet** (ou em **Automático**), digite um código de 6 dígitos
   (ou toque em **Criar sala** / **Criar outra**) e **Entrar**. A outra pessoa
   digita o mesmo código e entra. Cada código é uma sala separada; você pode
   manter várias salas salvas e trocar entre elas.
3. Segure **Falar** e fale; solte para ouvir.

**Como o servidor padrão é escolhido no build:** o Gradle lê
`RADINHO_DEFAULT_RELAY_URL` de `local.properties` ou do ambiente e gera
`BuildConfig.DEFAULT_RELAY_URL`; o app usa esse valor quando não há servidor
salvo pelo usuário. Neste APK o valor é
`wss://radinho.168.138.247.146.sslip.io/ws`. Para trocar o relay padrão, altere
a propriedade e gere um novo APK; para usar o seu próprio relay, publique
[`server/`](server/README.md) (Dockerfile pronto para Dokploy) e salve a URL em
Configurações ou embuta-a no build. O passo a passo do deploy feito está em
[`docs/DEPLOY.md`](docs/DEPLOY.md).

### Tela do canal

- **Segure Falar**: transmite enquanto pressiona; solte para ouvir. Com
  **Toque para falar** ativo (Configurações), um toque inicia e outro para.
- Enquanto alguém fala, o botão fica bloqueado e mostra o nome de quem fala.
- No Automático, o topo mostra o transporte atual (“via Wi‑Fi local”, “via
  Bluetooth”, “via Internet” ou “procurando…”).
- **Voltar/minimizar** mantém o canal ativo; **Encerrar** (ou **Encerrar** na
  notificação) encerra de verdade.
- O aviso “Canal ocupado — solte e tente novamente” aparece se você tentar
  falar junto com outra pessoa.
- **Falar só com uma pessoa**: toque no botão grande do participante na tela
  do canal. O botão anima, ganha cadeado/azul e o selo superior muda para
  **MODO PRIVADO · SÓ X OUVE**; o botão de falar também fica azul e mostra
  “Privado”. Toque em **Todos** (laranja, **MODO SALA · TODOS OUVEM**) para
  voltar à sala. Quem recebe vê que o áudio é direto. Se o destinatário sair,
  o app limpa o destino e avisa.
- **Várias abas**: com mais de uma sala ativa, abas no topo da tela do canal
  identificam cada sala; um ponto pulsante indica fala naquela sala. O PTT e o
  áudio reproduzido são sempre da aba selecionada; as outras continuam
  conectadas em segundo plano.

## Funcionamento em segundo plano — limites do Android

O canal continua recebendo com o app fechado porque o `RadioService` é um
serviço em primeiro plano com notificação persistente, `PARTIAL_WAKE_LOCK`,
`WifiLock` no Wi‑Fi local/Automático e foco de áudio com listener. Ainda assim:

- **“Forçar parada”** nos Ajustes do Android encerra o serviço e o canal; isso
  é uma regra do sistema e nenhum app consegue contornar.
- Fabricantes com economia de bateria muito agressiva podem matar o serviço
  mesmo com a notificação ativa. Em **Configurações → Bateria** há um atalho
  para as configurações de bateria do aparelho.
- Se a permissão de **notificações** for negada (Android 13+), o serviço tenta
  continuar, mas a notificação fica oculta na gaveta; o app avisa.
- Sem `RECORD_AUDIO` não é possível entrar em canais. Se a permissão for
  revogada com o canal ativo, a captura para e o app avisa.
- Após o processo ser encerrado à força, o canal não é restaurado
  automaticamente (`START_NOT_STICKY`): abra o app e entre novamente.
- No modo Internet, a reconexão automática cobre quedas após o canal já estar
  estabelecido. Se a primeira conexão falhar, o app mostra o erro e volta à
  tela inicial. No Automático com código+servidor, falhas de Internet não
  encerram o canal: o app segue buscando local e tenta a Internet de novo
  (3 s → 5 s → 10 s).

## Segurança e privacidade

- O áudio é transmitido em streaming e nunca gravado em arquivo pelo app ou
  pelo servidor.
- **Bluetooth e Wi‑Fi local**: tráfego direto entre os aparelhos na rede local
  (sem TLS); use em redes de confiança. No Wi‑Fi local manual, quem está na
  mesma rede e conhece o IP/porta pode entrar; no Automático local, qualquer
  celular com o Radinho em Automático na mesma rede (ou pareado no Bluetooth)
  pode entrar, sem código — e um terceiro na mesma rede poderia anunciar um
  `node` menor para atrair as conexões (a eleição por `node` não é
  autenticação). Use os modos manuais (ou Internet com código) quando precisar
  de controle de quem participa. No Bluetooth manual/automático é preciso estar
  pareado no sistema.
- **Internet**: use sempre `wss://` em produção. Em release, o app recusa
  `ws://` para host público (só aceita loopback/redes privadas/link-local/
  `.local`, com aviso “Sem TLS”). O código de 6 dígitos é o segredo de acesso à
  sala (máximo 8 pessoas) — compartilhe só com quem deve entrar. O servidor não
  decodifica nem grava o áudio, mas **não há E2EE**: o G.711 trafega legível
  dentro do túnel/rede interna e no processo do relay; a criptografia é a do
  TLS do edge (Cloudflare). Para produção, aplique Rate Limiting/WAF no
  hostname e nunca exponha a porta 8080 publicamente.
- **Notificação**: visibilidade `PRIVATE` — código da sala e nome do falante
  não aparecem com a tela bloqueada.
- **Servidor**: valida sala, nome (sem controles C0/C1 nem formatação Unicode
  `Cf`/bidi/zero-width), id, tamanho de mensagem (4096 B), pacote de áudio
  (325 B), limite de 8 participantes, rate limit por conexão, floor de um
  falante por vez, recusa upgrade com cabeçalho `Origin` (`403
  forbidden_origin`) e aplica limites globais (`maxConnections=500`,
  `maxRooms=500`, `maxPendingHellos=100`, configuráveis; excesso →
  `server_busy`). Logs apenas agregados (sem nomes, salas, áudio ou IPs).
  Detalhes e limites em [`server/README.md`](server/README.md).

## Arquitetura

```text
radinho/
├── app/                         # Android nativo (Kotlin + Compose)
│   └── src/main/java/app/radinho/ptt/
│       ├── protocol/            # G.711, pacote de áudio, JSON, mensagens, validação, URL/TLS, framing, descoberta
│       ├── audio/               # AudioCapture/AudioPlayer "quentes", fila curta, release sem bloquear a main
│       ├── transport/           # LocalHub (backpressure), Wi-Fi TCP/UDP, Bluetooth RFCOMM, WebSocket, ChannelSession, JoinHandshake
│       ├── service/             # RadioService (foreground), AutoController/AutoPolicy, notificação, wake locks, foco de áudio
│       ├── data/                # SharedPreferences, RelayConfig (DEFAULT_RELAY_URL), node id do Automático
│       └── ui/                  # Telas Compose, ViewModel, tema e componentes
├── server/                      # Relay Node.js + ws (Internet/4G), Dockerfile, testes
├── docs/
│   ├── PROTOCOLO.md             # Contrato v1 + seção 7 (Automático)
│   ├── TESTES.md                # Plano, execução e relatórios de QA
│   └── preview/                 # Prévia visual do layout (PNG)
└── README.md
```

Fluxo resumido:

1. A Home mostra 4 opções (Automático, Wi‑Fi local, Bluetooth, Internet) com o
   alcance. No Automático, o botão **Entrar** inicia o `RadioService` em
   primeiro plano e o `AutoController`.
2. O `AutoController` mantém hosts locais (Wi‑Fi TCP/UDP e Bluetooth RFCOMM) e
   faz a descoberta periódica. Regra de eleição no Wi‑Fi: o `node` maior conecta
   ao host de `node` menor; no Bluetooth, o nome de adaptador maior conecta ao
   pareado de nome menor. Assim só existe uma conexão por par.
3. O transporte escolhido vira uma `ChannelSession` (hub local + loopback no
   host, TCP/BT/WS no cliente) com captura/reprodução preparadas. No
   Automático, só há uma sessão de áudio ativa por vez; ao detectar uma opção
   melhor, a antiga é fechada sem aviso de erro e a nova é iniciada com
   “Trocando para…”.
4. Ao segurar o PTT, cada 320 amostras (20 ms) passam pelo DSP de voz, viram
   um pacote de 325 bytes (G.711 µ-law, tipo `0x01` para a sala ou `0x03` para
   um destino direto) e são enviados imediatamente; o hub/servidor valida o
   floor, sobrescreve o `senderId` e repassa aos demais sem eco (ou só ao
   destino no caso de `0x03`).
5. No receptor, o primeiro quadro já entra no `AudioPlayer` e toca; o estado
   “X está falando” só muda no início/fim da fala, nunca a cada quadro.
6. Ao minimizar/fechar, a Activity some, mas o serviço, a notificação e o canal
   continuam; só **Encerrar** ou uma falha fatal encerra o serviço.

O contrato completo de fio (pacote de 325 bytes, JSON, WebSocket, TCP, RFCOMM,
descobrimento UDP, floor de 350 ms, regras do Automático) está em
[`docs/PROTOCOLO.md`](docs/PROTOCOLO.md).

## Desenvolvimento e testes

Pré-requisitos: JDK 17, Android SDK (compileSdk 35) e Node.js 20+.

```bash
# App Android — testes unitários JVM, lint e APK release assinado
cd radinho
./gradlew testDebugUnitTest lintDebug assembleRelease --no-daemon

# Servidor — testes de integração
cd server
npm ci
npm test
npm start          # http://0.0.0.0:8080 (ou PORT/HOST)
```

- Assinatura release: lida de `local.properties` (`RADINHO_STORE_FILE`,
  `RADINHO_STORE_PASSWORD`, `RADINHO_KEY_ALIAS`, `RADINHO_KEY_PASSWORD`) ou das
  mesmas variáveis de ambiente. Keystore e senhas **não** são versionados.
- Servidor padrão de Internet: `RADINHO_DEFAULT_RELAY_URL` em
  `local.properties` ou no ambiente do build.
- Neste sandbox de desenvolvimento (aarch64 com SDK x86_64), o build precisa do
  override `-Pandroid.aapt2FromMavenOverride=/workspace/tools/aapt2`; isso é
  específico do ambiente e não fica no projeto.
- Resultados de testes, QA independente e limitações conhecidas:
  [`docs/TESTES.md`](docs/TESTES.md).

## Limitações conhecidas

- **Não validado em aparelhos físicos neste ambiente**: Bluetooth RFCOMM,
  descoberta UDP/MulticastLock em redes reais, microfone/alto-falante, tela
  apagada, swipe de recentes, handover Wi‑Fi ↔ 4G e a troca automática
  Wi‑Fi ↔ Bluetooth ↔ Internet foram cobertos por compilação, lint, testes JVM
  da lógica pura/hub e revisão de código, mas precisam de teste em dois
  celulares reais antes de uso crítico (roteiro em `docs/TESTES.md`).
- **Troca de transporte no Automático** faz uma reconexão breve (aviso
  “Trocando para…” por ~1,6 s); não é handoff sem interrupção. A lógica pura do
  Automático é testada em JVM; a orquestração Android (hosts, sockets,
  permissões de Bluetooth, tempos em OEMs) não tem teste instrumental.
- **Bluetooth automático** exige aparelhos já pareados e nomes de adaptador
  diferentes; nomes iguais não se auto-detectam (usam Wi‑Fi/Internet). Quando o
  Wi‑Fi local assume, conexões Bluetooth do host são encerradas de propósito
  (uma sessão ativa por vez).
- **Automático local** foi desenhado e revisado para o caso mais comum de
  **dois celulares**. Com três ou mais pessoas, use os modos manuais Wi‑Fi
  local ou Internet (até 8 participantes) para garantir que todos entrem no
  mesmo hub; em redes com descoberta parcial, um terceiro celular pode não
  convergir para o host de menor `node`.
- **Servidor padrão em `*.sslip.io`:** o hostname público atual é
  `radinho.168.138.247.146.sslip.io` (TLS Let's Encrypt no Traefik/Dokploy),
  não um domínio próprio sob `ecentra.com.br` nem uma rota do Cloudflare Tunnel.
  Para usar um domínio próprio, aponte-o no Dokploy/Cloudflare e gere um novo
  APK com `RADINHO_DEFAULT_RELAY_URL` atualizado.
- **Docker local:** não havia Docker neste sandbox, mas a imagem foi construída
  e implantada com sucesso no Dokploy (Node 22 Alpine, non-root, healthcheck
  `/health`).
- **Servidor em memória e instância única**: reiniciar o relay encerra as salas;
  múltiplas réplicas sem afinidade quebram o relay. O relay público não tem WAF
  por IP na frente; os limites por processo (8/sala, rate limit por conexão,
  `maxConnections=500`, `maxRooms=500`, `Origin` recusado) são a proteção
  embutida.
- **Wi‑Fi local** depende de a rede/hotspot permitir tráfego entre clientes,
  broadcast UDP e `MulticastLock`; se não permitir, use IP manual, Bluetooth ou
  Internet.
- **Sem E2EE** no modo Internet. O código de 6 dígitos não é autenticação
  forte; para uso público, proteja o hostname com WAF/rate limiting (ex.:
  Cloudflare na frente do relay) e não exponha a porta 8080 diretamente.
- **Sem reconexão automática** em Wi‑Fi local/Bluetooth manuais: se o host
  cair, o cliente encerra com aviso (o Automático faz fallback).

## Versão

`1.4.3` — sons personalizados de interface (PTT, entrada/saída, criar sala,
privado × todos, avisos) com opção em Configurações, botão explícito **Excluir sala** e confirmação ao **Encerrar/Sair**,
barra inferior de ações/navegação, detecção rápida de internet,
fluxo obrigatório de nome na primeira entrada (sem nome genérico),
proprietário da sala (remover/bloquear/excluir), visual minimalista repaginado com efeitos (fundo com brilho radial
discreto, símbolo com pulso suave, cartões em gradiente, radar/órbitas
animadas e barras de voz),
atualização in-app com verificação no GitHub, download do APK com progresso e
instalador do Android, além de várias salas ativas em abas, Internet como
padrão quando há conexão, privado × todos claros, áudio direto (`0x03`/`dm`),
salas isoladas e salvas sem duplicatas, DSP de voz, serviço em primeiro plano,
fallback Internet com reconexão e servidor relay `1.1.0`.
