# RespawnX — Changelog completo (PT-BR)

Fork do HakuX mantido por cleiltonBR (`cleiltonBR/hakuX`, branch
`RespawnX-FSR1-LosslessScaling`), renomeado para **RespawnX** em 2026-12-20.
Este documento reúne tudo que foi implementado, consertado ou mudado —
desde as releases antigas da base (época do FSR1) até **2026-12-20** —
agrupado por tema.

## Como ler este changelog (honestidade de fontes)

- **Base upstream:** o `CHANGELOG.md` do repositório registra as releases
  **v0.1.0 → v1.3.0** do HakuX original (rfandango), **sem datas** no
  arquivo. Elas estão resumidas na seção final, sem inventar datas.
- **Fork do Cleilton:** o histórico git disponível no clone local
  (`~/hakux2`) cobre **2026-12-05 → 2026-12-20** (138 commits, head anterior ao pacote final). **Não há tags** no clone, então não há releases nomeadas do
  fork para listar — o marco é a data/commit.
- **Gráficos (FSR1/CAS/NIS/SGSR1/LSFG):** esse conjunto **já existia** no
  fork quando o histórico disponível começa; ele está documentado em
  2026-12-07 (menu rápido "HakuX FSR", filtro Bilinear/SGSR1/FidelityFX
  FSR 1.0). Não há commit de introdução no histórico acessível, então
  nenhuma data de estreia é afirmada aqui — só as mudanças registradas.
- **"SGSR2" é só o nome da build/branch** ("HakuX FSR · Build 420
  SGSR2"). O filtro de upscale no código é o **SGSR1** (Snapdragon Game
  Super Resolution 1). Não existe tecnologia SGSR2 no projeto — correção
  registrada em 2026-12-07.
- **Validação:** cada item indica, quando a fonte permite, se foi
  **validado no aparelho** (Red Magic 11 Air do Cleilton), se só passou
  no **CI**, ou se **aguarda teste**. CI verde não é prova no aparelho.

---

## 1. Identidade RespawnX (2026-12-20)

Aprovada pelo Cleilton a partir de prévia (v10, "Pode enviar") e aplicada
no mesmo dia; regra dele desde então: nenhuma mudança visual é enviada
sem prévia aprovada.

- **Nome RespawnX** no app e em toda a interface (rótulo do app
  standard/debug/release/testes, títulos, menus, notificações, textos
  PT-BR; menu rápido nativo virou "RespawnX FSR • Menu rápido").
  `applicationId`, dados, saves, assinatura e `versionCode=1000000`
  intactos — **instala por cima**, sem perder nada. URLs do GitHub e a
  pasta "HakuX - Arquivos Torrent" foram preservadas de propósito
  (links/dados existentes); classes e pacotes internos não foram
  renomeados. (commits `ba7c664`…`fdaa409`, em lotes)
- **Pacote definitivo `com.cleiltonbr.respawnx`** a partir da 1.4.0
  (aprovado pelo Cleilton): instala como aplicativo novo uma única vez
  (saves importáveis); daí em diante, mesma assinatura permanente e
  `versionCode` só crescente — toda versão futura instala por cima
  preservando dados. A variante debug continua existindo ao lado
  (`com.cleiltonbr.respawnx.debug`); builds debug anteriores preservados.
- **Ícone novo** (opção 7 aprovada: X metálico com circuitos) — mipmaps
  mdpi–xxxhdpi, adaptive foreground/background/monochrome e round.
- **Banner fixo animado** na tela inicial: fora da lista rolável — ao
  deslizar, só a grade da biblioteca rola; o banner não sobe nem some.
  Vídeo v10 em loop mudo (TextureView + MediaPlayer, pausa ao sair da
  home), imagem v10 como fallback, proporção 16:9. Heróis clássicos
  estáticos flanqueando a esfera X central (ninja de katana erguida,
  homem de capacete em pose de vitória — nenhum dos dois com arma de
  fogo; homem de terno preto atirando); só clarões de tiro, projéteis e
  partículas verdes se movem. Título "RespawnX" em letras metálicas
  cromadas/circuito, com "Emulador de Xbox Clássico • por cleiltonBR"
  numa linha alinhada abaixo, nessa ordem.
- **YouTube/@emulatudo clicável** no banner (área de toque sobre ícone +
  nome na arte) abre o canal `youtube.com/@emulatudo`, com a assinatura
  em metal combinando com o nome. Sem "RX" no banner.
- **Opção "Banner estático"** em Configurações (persistida): imagem
  parada em vez do vídeo.
- **Topo limpo + esfera do dashboard** (`d6a15b7`, prévia v2 aprovada,
  "perfeita"): removidos da tela inicial os ícones de Wi-Fi, seta
  circular de atualizar e casa; deslizar para atualizar
  (pull-to-refresh) mantido. A função dashboard continua na home como
  **esfera metálica 3D com circuitos e X verde** no canto direito,
  alinhada ao nome RespawnX — tocar abre o dashboard do Xbox clássico
  (ou o diálogo de instalar, se ainda não houver dashboard); agora
  também aparece em paisagem. Banner subido para mostrar mais jogos.
- **CI verde** nas duas entregas: identidade (run 50657083951, APK
  25,8 MB) e topo/esfera (run 50659719463, APK 25,9 MB), ambas na
  primeira tentativa. **Aguardando teste no aparelho** (ver seção final).

## 2. Gráficos — FSR1, CAS, NIS, SGSR1, LSFG

Conjunto preservado em todas as versões do fork; nada dele foi removido
(inclusive na remoção neural de 2026-12-20).

- **Filtro de imagem:** Bilinear / **SGSR1** / **FidelityFX FSR 1.0**,
  com escala de resolução interna de 0,5× a 8,0× (passos de 0,5) —
  documentado em 2026-12-07 no menu rápido, nas configurações globais e
  nas opções por jogo.
- **CAS (RCAS):** interruptor + intensidade 0,0–2,0 (padrão 0,2),
  aplicado ao vivo durante o ajuste. Em 2026-12-07 (`a769cfa`) o RCAS
  passou a ser aplicado **depois** do upscale AREA/SGSR (ordem correta
  da cadeia), e PNGs personalizados ganharam cadeias de mipmaps
  completas.
- **NIS:** interruptor + nitidez 0–100% (padrão 50%), aplicado ao vivo.
- **Filtro anisotrópico:** interruptor + nível discreto
  1×/2×/4×/8×/16× (padrão 16×); aplica ao reiniciar o jogo (limitação
  verificada: não há caminho ao vivo no núcleo; o menu avisa).
- **LSFG (geração de quadros interna):** o LSFG foi a **base** usada
  para implementar o sistema de geração de quadros **dentro** do
  emulador — não é um app por cima do jogo (correção do Cleilton,
  2026-12-20; a implementação interna funciona perfeitamente no
  aparelho dele). Multiplicador 2×–4×, modo Qualidade/Desempenho e
  Flow Scale 25%/50%/75%/100%, no menu rápido e por jogo.
  - 2026-12-11 (`e1a24fc`): LSFG ganhou controles também nas
    **configurações globais** (antes só existiam na tela inicial; o
    interruptor liga/desliga não tinha UI em lugar nenhum) e as
    **opções por jogo voltaram a responder ao toque**.
  - Sessão registrada em 2026-12-07/08: LSFG 4× levando ~28 FPS reais a
    ~116 FPS exibidos (escala interna 2,5×, 1600×1200).
  - **Tremor na imagem** relatado em 2026-12-07: hipótese principal é o
    LSFG 4× a partir de ~25–30 FPS com tempos irregulares (3 de cada 4
    quadros interpolados oscilando em torno do caminho da câmera);
    teste decisivo (LSFG desligado/2× na mesma cena) segue pendente —
    não é flicker de textura.
- **Auditorias de desempenho/memória** (2026-12-08, só diagnóstico, sem
  mudança de comportamento): LSFG 4× custa mais que o jogo (~232
  dispatches + ~750 barreiras por quadro real; ~140 MB de GPU);
  recomendações registradas (2×/Flow Scale 50% como padrão) **não**
  foram aplicadas como mudança silenciosa.
- **HLE GPU (correções vindas do xemu, 2026-12-07):** iluminação
  two-sided (`b540a74`, xemu v0.8.140 PR #3204); carry do `oFog` do
  vertex program entre draws (`46d945e`, v0.8.139 PR #3088); RCP/RCC do
  VSH arredondando para zero como o hardware (`f378771`, v0.8.140
  PR #3213).

## 3. Compatibilidade e crashes

Meta declarada em 2026-12-11 (prioridade máxima): compatibilidade com
**toda a biblioteca do Xbox clássico** por correções genéricas de causa
raiz, nunca hack por jogo.

### Fork (2026-12-08 → 2026-12-11)

- **Cadeia SEH do jogo reconstruída** (crashes pré-existentes de Rainbow
  Six/Brothers in Arms/Beat Down, também no HakuX oficial/X1 BOX — não
  eram regressão do fork):
  - page faults do guest não tratados são entregues à cadeia SEH do
    título, com diagnóstico dos rejeitados (`4aa30f2`, 2026-12-08);
  - `DispatcherContext` real a partir do diretório de exceções do XBE
    (`9c80905`); lookup do diretório corrigido com teste MZ de verdade
    + log por passo e registro SEH logado no despacho (`706643f`,
    2026-12-09);
  - diagnóstico P4: no Rainbow Six os handlers declinam legitimamente —
    o gatilho era arquivo de disco faltante na imagem (`6faf638` +
    `ab65d25`, que lista `last_disc_missing` no `kernel.def`).
- **XDVDFS sem teto de profundidade** (`40789f6`, 2026-12-11): a
  travessia parava em profundidade >64 e arquivos além da 65ª entrada
  da pasta eram invisíveis; virou travessia iterativa sem teto.
  **Validado:** Rainbow Six rodando normal (2.491 frames) após o fix.
- **Beat Down** (`f2fb205`, 2026-12-11): a sondagem de heap com
  `VirtualAlloc` vazava reservas e enchia o espaço de endereços;
  commit recusado não deixa mais reserva vazada. **Validado no
  aparelho em 2026-12-11** (11.471 frames, sem crash). Regressão no
  MOH EA ainda pendente de confirmação.
- **Commit atômico** (`b0b8d2a`, 2026-12-09): `commit()` falha sem
  drenar o pool físico.
- **Operation Flashpoint: Elite** (`aa5b005`, 2026-12-11):
  `NtWriteFileGather` implementado — o jogo parava no `kunimpl 237`
  após 1 frame.
- **Brothers in Arms / diagnóstico de idioma** (`c0b75fa`, `87cf097`,
  `ba79018`, 2026-12-11): log nomeia toda abertura de arquivo que falha
  (caminho + status + frames, com dedupe); diagnóstico quando falta
  arquivo de disco por idioma (ex.: `LEGAL.lte` com idioma 9) e aviso
  PT-BR no ajuste Idioma. Conclusão registrada: `LEGAL_EN` abre,
  `LEGAL.lte` ausente na imagem — não era só idioma.
- **ReShade destroy** (`d5448ac`, 2026-12-08): valida o private data da
  imagem da swapchain antes do delete — corrige SIGABRT ao destruir
  após perda de surface.

### Base upstream (releases antigas, ver seção 11)

Correções por jogo já vinham da base: v1.3.0 (Fable, Morrowind, Halo 2,
Munch's Oddysee, Project Zero II PAL, Amped 2, Mortal Kombat: Shaolin
Monks em Mali-G57, Burnout 2, Def Jam: Fight for NY, Double-S.T.E.A.L,
Soldier of Fortune II, Touge R) e v1.2.0 (Sega GT 2002, Doom 3, Fatal
Frame II, AirForce Delta Storm, Silent Hill 2, Splinter Cell: Double
Agent, Super Monkey Ball Deluxe, Ultimate Spider-Man, GTA III, Project
Gotham Racing 2, Dungeons & Dragons Heroes, vozes de som que
congelavam). Detalhes na seção 11.

## 4. Loja e downloads

A Loja foi construída/reformada no fork entre 2026-12-07 e 2026-12-13.
Uso pessoal; o Cleilton não vai publicar o emulador.

- **Redesign da Loja** (2026-12-07 `34f3280`/`99e507f`; compacto
  aprovado em 2026-12-10 `6427435`, CI #1130 verde): cabeçalho de 1
  linha, fontes em pills, busca sem botão "Buscar", filtros numa linha,
  cartões com capa em cima; grade de **3 colunas em retrato / 5 em
  paisagem** com capas **3:4 inteiras**, coração flutuante de favorito
  e botão **"Baixar"** em pílula verde com brilho (`92eadee`,
  2026-12-10). Ícone da aba virou sacola de compras (era lupa,
  `96df4ee`). "Importar link" presente; toque abre a ficha do jogo.
- **Capas 3D para todo o catálogo** (`4af85b6`, 2026-12-10; base
  `a50ee72`, 2026-12-08): casamento de título genérico em tiers
  (normalização + retry com título canônico MobCat), sem apelido por
  jogo — 270/277 com capa 3D; sem 3D na época: Brothers in Arms, Colin
  McRae Rally 2003/2004, Conflict: Global Storm, FIFA 2007, The Red
  Star, VRally 3.
- **CoolROM substitui o Vimm** (pedido do Cleilton, 2026-12-10
  `6a42574`): primeiro via WebView com captura de download, com fix do
  HTTP 403 (cookies + UA da WebView + Referer da página do jogo,
  `2adbbe0`). Em 2026-12-11 (`8a016b4`, CI #1141 verde) virou **aba
  nativa** igual à do archive.org: grade 3/5 só com capa, letras
  # A–Z + busca, "Baixar" no cartão, link tokenizado resolvido em
  WebView invisível, contagem de 20 s cancelável, timeout de 45 s.
  Correção de destino/progresso/nome do arquivo (`0e7f0a8`, CI #1144)
  **confirmada funcionando no aparelho em 2026-12-11**.
  - **Favoritos CoolROM visíveis** (`ebab178` + `a3f10c0`,
    2026-12-11): chip Favoritos, metadados persistidos, migração e
    reparo automático dos ids antigos (título de listagem rejeitado e
    reidentificado).
  - **Premium do CoolROM:** correção registrada em 2026-12-13 — o
    Premium funciona sem login pelo vai-e-volta do botão Premium +
    voltar (38,33 MB/s no 1DM no print do Cleilton). Esse desvio do
    plano pago **não foi embutido** no app; o método manual com 1DM
    segue sendo dele. (Arquivos órfãos do Vimm no remoto ficaram para
    apagar manualmente no github.com.)
- **Linha de download estilo Xbox** (`64cabb1`, 2026-12-10; arredondada
  estilo Xbox Series X em `8116ac1`, 2026-12-13): linha fina acima da
  navegação, só durante o download, toque abre Downloads. **Regra do
  Cleilton:** só some se concluído/removido/cancelado — **pausar não
  some** (estado PAUSED, `35d3f1f`). Correções: parcial completo
  finaliza sem erro 416 ao voltar da tela Downloads e extraído fica na
  lista como "Concluído" (`0bfb593`); literal 416 no lugar da constante
  inexistente na API do build (`66705c9`).
- **Pasta de destino dos jogos** movida para Configurações → Jogos
  (`bf43065`, 2026-12-10; saiu da tela Downloads).
- **Download em partes estilo 1DM** (`1e2a0fc` + correção `321f705`,
  2026-12-13, CI #1155 verde): arquivos >32 MiB em 4/8 conexões
  paralelas com Range, partes em disco, pausa/retomada sem esconder a
  linha, fallback para conexão única, link expirado preserva as partes,
  junção + extração automática sem resíduos. **Validado no aparelho em
  2026-12-13** (6,8 MB/s no print, picos de 25 MB/s, ~12 MB/s típico —
  melhora considerável confirmada pelo Cleilton).
- **Ficha do jogo completa, só Xbox Clássico** (`601517c`, 2026-12-13):
  descrição/capa/capturas do artigo da Wikipedia (PT→EN), desenvolvedora/
  publicadora/gênero/data do Wikidata preferindo o lançamento Xbox,
  capturas com marca de outra plataforma excluídas, plataforma fixa
  "Xbox Clássico", aba Gameplay com cartão que abre busca no YouTube
  (vídeos de PC removidos), casamento de título com score que rejeita
  jogo errado (ex.: "Black" ≠ "Black Myth: Wukong"), cache de 30 dias.
  **Baixar e Favoritos na ficha**, ao lado de capturas/vídeos, nas duas
  lojas; favoritar na ficha faz o jogo aparecer nos favoritos da loja de
  origem.
- **Estado de navegação preservado em todas as lojas** (`cae6afe`,
  2026-12-13): aba, letra, busca, filtros, rolagem e WebViews — voltar
  da ficha ou de um download nunca recarrega do zero. Correções de
  visibilidade do repositório da ficha/estado CoolROM para os testes
  (`8451895`, `e297ac1`, `8c7f703`).
- **Extração cooperativa** (`094ddd2`, 2026-12-13, CI #1162 verde):
  corrige a extração infinita que travava cancelar/pausar/remover —
  extrator com checagem de cancelamento a cada bloco (zip/7z/rar),
  progresso real em %, watchdog de 3 min sem avanço, pausar/cancelar/
  remover funcionam em qualquer estado, retomada reaproveita o arquivo
  já baixado sem baixar de novo.
- O pacote com ficha completa + barra arredondada + navegação
  preservada (CI #1161 verde, `8c7f703`) e a extração (CI #1162) foram
  entregues juntos a pedido do Cleilton; **teste no aparelho pendente**
  (ver seção final).

## 5. Biblioteca e jogos em pasta (`default.xbe`)

- **Home nova** (2026-12-08, `471da7c`/`9ba9766`): banner fixo do
  console + grade "Biblioteca" de capas 3D, sem carrossel/herói;
  toque lança o jogo, "Mais Opções" no toque longo; gráficos/FPS só em
  Configurações/opções por jogo; sem engrenagem no topo. Biblioteca em
  grade compacta de 3 colunas, capas sem moldura verde (`408a46e`,
  2026-12-07). Launcher segue a rotação automática do sistema
  (`44956a8`); jogo travado em paisagem; rolagem sobrevive à rotação.
- **Excluir jogo** (`9e68b95`, 2026-12-13; correção de sintaxe
  `a6183db`, 2026-12-14, CI #1164 verde): toque longo na capa exclui do
  armazenamento local sem gerenciador externo, com confirmação mostrando
  o espaço a liberar; apaga só os arquivos do jogo (incl. par ISO/XISO)
  e **preserva saves, save states e texturas**. **Aguardando teste** com
  jogo descartável.
- **Jogos em pasta com `default.xbe`** (`1f1f57a`, 2026-12-18, CI #1165
  verde): a pasta do jogo (com `default.xbe` + arquivos de dados) é
  lida e executada direto, **sem copiar nem converter** o jogo inteiro
  e sem quebrar ISO/XISO. Scan reconhece a pasta como um jogo (inclusive
  a raiz da pasta de jogos sendo o próprio jogo), metadados vêm do
  certificado do XBE solto, manifesto SAF interno e disco lógico no
  núcleo abrem cada arquivo sob demanda. **Nenhuma opção nova de pasta
  foi criada** — reutilizou a "Pasta de jogos" existente
  (`gamesFolders`), só os textos de ajuda passaram a nomear os formatos.
  - Correção (`1a41096`, CI #1166 verde): o primeiro teste falhou com
    diálogo genérico em inglês — o log provou que o manifesto estava
    perfeito (396 arquivos) e o `default.xbe` nunca era lido porque o
    **R8 removeu a ponte JNI** `FolderDiscBridge.openDocument` (só
    chamada pelo nativo, pelo nome). Fix: regra keep exata + `@Keep`,
    aborto cedo com erro PT-BR próprio se a ponte não registrar, motivo
    específico em PT-BR ao falhar o XBE, mensagens de boot/save state
    traduzidas. **Validado no aparelho em 2026-12-18** com o Medal of
    Honor: European Assault em formato pasta.
  - Contexto: o suporte a pasta foi pedido para testar se esse formato
    causava o estalo de áudio do XRecomp; testando no HakuX, o Cleilton
    concluiu que **não é o formato** — o problema é do XRecomp.

## 6. Texturas personalizadas (PNG)

Objetivo do fork: carregamento/exportação estáveis de PNGs
personalizados, associação correta por objeto, compatibilidade com Load
State, dump sem duplicatas, ajustes globais + por jogo. O Cleilton
escolhe as pastas de armazenamento e de dump, liga/desliga por jogo e
globalmente, e usa PNG com **o mesmo nome do original** (packs HD da
comunidade do mesmo jeito). Imagens refeitas: ultra-realistas e com
cara de **novas** (madeira envernizada, metal polido/brilhante) —
versões gastas/envelhecidas rejeitadas.

- **Dump sem duplicatas** (`f1cb23c`, 2026-12-05): correção das chaves
  da função de deduplicação do dump.
- **Fallback ambíguo bloqueado** (`6b19255`, 2026-12-05): ID reutilizado
  não casa mais com a textura errada.
- **Invalidação após Load State** (`c7fb8b2`, 2026-12-05): texturas em
  cache são invalidadas ao restaurar um save state.
- **Aliases do dump: tentados e revertidos** (`9cf5f38` → `c7cce0c`,
  2026-12-07): ler aliases da pasta de dump congelava texturas em dumps
  velhos; revertido no mesmo dia.
- **Verificação por hash de conteúdo** (`f4292ed`, 2026-12-07): a
  substituição é conferida pelo hash do original (corrige textura de
  chão aparecendo na parede). Depois, por decisão registrada, o
  **content-hash ficou DESLIGADO** (casamento só por nome).
- **Nome por endereço guest** (`0ed6d3c`, 2026-12-07): nomes de
  dump/PNG chaveados pelo endereço da textura no guest — corrige o Load
  State (a mesma textura mantém a identidade entre sessões).
- **Desempenho T0+T1+T2** (2026-12-09): o diagnóstico mediu ~430 ms por
  textura 1254×1254 (12 somavam ~4,6 s no primeiro quadro de 5,0 s;
  risco real com packs de 5.000+ texturas, sem cache de PNG).
  - T0 (`935e282`): instrumentação por fase (resolve/hash/decode/mips)
    + contadores no log.
  - T1 (`f69e51c`): índice em memória do diretório de texturas (sem
    varrer a pasta a cada textura).
  - T2 (`27d1744`): NEON no unfilter e nos mipmaps do decode PNG —
    **confirmado funcionando no aparelho** (log de 2026-12-09).
  - Contador visível (`c6eb490` + correção de Toast `466b6a8`, CI #1128
    verde): mensagem transitória + contador fixo no overlay +
    interruptor no menu rápido. No teste do Cleilton (MOH EA, pasta com
    363 PNGs): **241 carregadas**, 3 rejeitadas pela arena (PNG grande
    demais, ex. 4096×2048), 119 nunca casadas porque o jogo não pediu
    aquelas texturas na sessão — conta fechada pelo log, sem rejeição
    por hash/dimensão/decode.
  - T3–T9 do plano **não foram implementados** (não autorizados; o T4
    aguarda decisão do Cleilton: pop-in vs freeze).
- **Texturas listradas do menu** (`a26c5e6`, 2026-12-09, CI #1129):
  marca os pousos LAND_ROWS como pousados (texturas readback-fed
  velhas). **Não resolveu** o menu listrado: o diagnóstico concluiu que
  a listra nasce no dump (PNGs fiéis de conteúdo obsoleto capturado
  antes de o jogo terminar de preencher a textura, congelados porque
  sessões posteriores não re-dumparam). Pendente do Cleilton: confirmar
  o APK #1129, checar as 7 texturas do menu por nome e enviar os nomes
  dos 9 PNGs listrados.
- As 4 texturas de pedra refeitas e aprovadas (versão cinzenta,
  1254×1254) ficam guardadas e não são tocadas sem aprovação.

## 7. ReShade (pós-processamento)

- **v1 nativa** (`95a6ab1`, 2026-12-07): cadeia de pós-processamento
  GLSL própria (bloom, vibrance, cor, vinheta) com download automático
  de shaders. **Validada no aparelho em 2026-12-08** (efeitos de cor).
  Correções: caminho do marcador SweetFX e motivo real da falha no
  download (`90fda6c`); tela preta + freeze com fail-safe, log e
  contabilidade de pausa (`6c4f31d`); descriptor set dedicado por draw
  de pós (`8194131`, 2026-12-08).
- **Runtime FX de verdade** (2026-12-08): rodada 1 vendoriza o runtime
  FX + CMake (`056f06e`); rodada 2 liga o runtime no present com UI
  dinâmica (`e04209a`) e uma série de correções de CI/link/JNI
  (`fe22afd`, `cbdae96`, `cd0ec0b`), menu de pós-processamento com
  atualizar/re-baixar, status do runtime e log da lista (`a72a4b2`).
- **Crash de inicialização do runtime FX** corrigido em camadas
  (2026-12-08): registrar imagens da swapchain no device impl e mostrar
  o motivo da falha (`1bf5c23`); fallback de instância nula no loader
  glad (`fb70f6c`); exceção C++ nunca escapa da ponte (`edd150c`);
  varredura com `opendir/readdir` no lugar de `std::filesystem`
  (`12218a1`); nunca chamar o `vkGetSwapchainImagesKHR` nulo
  (`3a70957` — **validado no aparelho em 2026-12-08**).
- **Lista de efeitos vazia** (`f32ddb1`, CI verde): `on_present()` roda
  já no carregamento/com zero técnicas, então os efeitos `.fx` carregam.
  **Aguardando teste:** lista `.fx` aparece em Pós-processamento e um
  `.fx` muda a imagem (log `reshade list status=pronto effects=N`).
- Exclusividade pós-nativa × ReShade mantida; efeitos que dependem de
  depth ficavam escondidos da UI (o depth não chegava ao presenter —
  fato auditado no protótipo de relighting, seção 10).

## 8. Cheats e mods

- **Sistema de mods/cheats** já vinha da base (v1.0.0: patches de XBE e
  arquivos de disco substituídos por jogo, mods de 60/120 fps para 13
  jogos; "Mods & cheats" no toque longo da biblioteca).
- **Correções do fork** (`05b86f3`, 2026-12-08):
  - bug `once` + `if`: cheat `once` com guarda falsa era marcado como
    feito sem nunca escrever; agora só marca quando realmente escreveu
    e tenta de novo no próximo frame até a condição valer;
  - fallback de chave: resolve a pasta do jogo por `<TitleID>.<versão>`
    exata ou, faltando, pela versão de certificado mais próxima (resolve
    revisões/regiões sem duplicar pastas; download continua na chave
    exata);
  - download do catálogo: branch corrigida para
    `feature/sgsr2-build420` e erros distinguidos em PT-BR (sem
    conteúdo, rate limit, rede, falha) em vez de mensagem única.
- **Primeiros cheats do catálogo** (`6e06897`, 2026-12-08; endereços
  extraídos de trainers da cena desmontados, nada inventado, todos
  `once` com guarda de build):
  - **Medal of Honor: European Assault** — munição infinita, kits
    médicos infinitos, revives infinitos;
  - **Medal of Honor: Frontline** — munição infinita (PAL e NTSC, um
    cheat com os dois blocos de build).

## 9. Interface e português brasileiro

- **Regra de idioma** (Cleilton, 2026-12-07): o emulador inteiro em
  **português brasileiro** — configurações, menus, menu rápido durante a
  gameplay, diálogos — em todas as versões futuras. Nomes próprios
  (títulos de jogos, Xbox) e siglas técnicas (FSR, NIS, CAS, SGSR1,
  LSFG) ficam como estão. Implementação começou no mesmo dia (redesign
  de diálogos + auditoria completa de textos).
- **Redesign aprovado** (2026-12-07/08, `34f3280`): identidade mantida
  (console + controle Xbox, Terra com brilho verde, esfera X verde,
  logo, slogan "Reviva os clássicos. Com qualidade ainda maior.");
  home só com banner fixo + grade de capas 3D; configurações em tom
  azulado (sidebar em paisagem/barra inferior em retrato); sem
  engrenagem no topo. Direções rejeitadas e não reutilizadas:
  glassmorphism, dashboard de console, biblioteca simples, pilha
  cinematográfica de cartões, blades do Xbox, console moderno,
  holográfico futurista.
- **Menu rápido de dois painéis** (`fa86914`, 2026-12-07, após teste do
  painel único rolável ser revertido por ficar bagunçado): esquerda =
  menu principal, direita = submenu do item (Imagem e gráficos, LSFG,
  Informações na tela…); translúcido, transparente ao arrastar slider;
  ícones conforme a imagem de referência (`a680d50`); salvar/carregar
  estado com a mesma seta em direções opostas (`8cd9bbb`).
- **Save/Load state redesenhado** (`e867408`, 2026-12-07): PT-BR
  completo, barra inferior acima da navegação do sistema.
- **`versionCode` fixo** (`6df8c23`, 2026-12-07): qualquer build de CI
  instala por cima de qualquer outra (1000000), sem desinstalar.
- Correções de compilação do menu rápido/Loja (CI #1082–#1085,
  `c7c706b`).

## 10. Renderização neural e relighting — implementados e depois REMOVIDOS

Registrado para o histórico ficar completo e honesto: os dois grupos
existiram por dois dias e **não estão mais no app**.

- **Protótipo neural** (2026-12-19, `1a8c69d`, CI #1167 verde, 80,2 MB):
  renderização neural com modelo do usuário (ONNX Runtime + QNN HTP),
  liga/desliga global e por jogo (desligado por padrão), intensidade,
  grade, benchmark, overlay assíncrono, PT-BR. Objetivo declarado do
  Cleilton: realismo tipo DLSS 5. Limites honestos registrados: o DLSS 5
  em si não roda no aparelho; pesos da NVIDIA nunca são embutidos,
  extraídos ou redistribuídos — importação de DLL era só
  reconhecimento/validação/armazenamento privado.
- **Modelos livres embutidos** (2026-12-19, `b528e35`…`f1aba25`, CI
  #1172 verde, 90,1 MB): luz/cor LUTwithBGrid FiveK (Apache-2.0) e
  detalhe Real-ESRGAN x4v3 (BSD-3) em grades 320×180/384×216, modo
  combinado, importação `.onnx`, reconhecimento de DLL, seletor
  global/por jogo/menu rápido. No aparelho: imagem brevemente bonita e
  depois posterizada/invertida; combinado caiu para CPU (QNN recusou),
  1779,1 ms/quadro.
- **Rodadas de correção** (2026-12-19/20): plumbing QNN no Android,
  limitador de correção e teto duro (`0384600`, CI #1177 verde);
  alimentador de entradas auxiliares para `.onnx` importados
  (`6ebfc97`, CI #1179 verde) e depois nos padrões HexEn (`d5536b6`, CI
  #1180 verde); híbrido NPU+CPU com cache de contexto QNN e grade 320
  (`0d2ad3c`, CI #1181 verde) — recusado no aparelho na finalização;
  modo 3 + VTCM 8 (`7da9375`, CI #1182 verde); correções visuais de
  overlay preto do detalhe, pixelação do luz/cor e escurecimento
  (`96c626e`, `1d92b22`, `f0ebd14`, `a27b9c3`, CI #1186 verde). A NPU foi
  provada funcionando (combinado embutido 297,6 ms em 640 — lento
  demais); o modelo importado foi recusado pelo QNN (nós rank-5/6).
- **Relighting por profundidade** (2026-12-20, `393f3d7`): AO, sombra de
  contato e bloom seletivo em espaço de tela com depth real exposto ao
  presenter (normais reconstruídas do depth; sem rotular de ray
  tracing), opções PT-BR global/por jogo/menu rápido, teto de custo de
  6 ms com recuo automático de qualidade. Harness sintético 9/9;
  **nada provado no aparelho**.
- **Remoção completa** (aprovada pelo Cleilton em 2026-12-20, "Remover
  os dois grupos"; `45f9cbf` + deleções até `eb36699`): revert dos 21
  commits neurais/relighting — árvore resultante **idêntica** à de
  `1a41096` (jogo em pasta validado), 33 arquivos e 124.104 linhas
  removidas; dependências ONNX Runtime/QNN fora; APK de volta de
  ~90,1 MB para **24,3 MB** (CI verde na primeira tentativa, run
  50645995074). Limpeza única na abertura do app apaga `filesDir/neural`
  (cópias importadas `.onnx`/DLL, modelos decodificados, cache QNN) e
  as chaves órfãs `neural_*`/`relight_*` — originais do usuário, saves,
  save states, texturas e demais configurações intocados. FSR/CAS/NIS/
  SGSR1/LSFG, ReShade, texturas, loja/download, excluir jogo, pasta
  `default.xbe`, cheats e save state intactos. Histórico preservado:
  voltar é reverter a remoção. **Limpeza/menus/jogo após a remoção
  aguardam o teste curto no aparelho.**

## 11. Base upstream — releases antigas do HakuX (sem datas no arquivo)

Resumo fiel do `CHANGELOG.md` do repositório (HakuX original, rfandango).
É sobre essa base que o fork do Cleilton construiu tudo acima.

### v1.3.0 — Xbox Live via Insignia e correções de jogos
- **Insignia:** Configurações → Rede → Conexão → Xbox Live: Insignia
  conecta ao revival do Xbox Live original (login, partidas, online);
  DNS alternativo via insigniaDNS se o provedor bloquear.
- **Assistente de configuração do Xbox Live** passo a passo (conexão,
  dashboard, registro no Setup Assistant da Insignia baixado pelo app,
  criar/recuperar conta no dashboard).
- **Dashboard** pelo botão da biblioteca (canto superior esquerdo):
  inicia o dashboard do Xbox do disco rígido do console; na primeira
  vez instala de um ZIP fornecido pelo usuário (dashboard 5960) — o app
  não inclui um.
- **Title updates** baixados iniciam com o jogo (mods de 60/120 fps do
  Forza Motorsport cobrem o update dele).
- **Jogos:** Fable: The Lost Chapters (rosto/braços do herói não ficam
  mais pretos/ruído); Morrowind (não congela ao sair de prédio — leituras
  levam um tempinho como no console; personagem do inventário correto);
  Halo 2 (névoa sem listras que seguem a câmera; mira com linhas pretas,
  não azul-claro); Munch's Oddysee (sem caixa escura sob as sombras);
  Project Zero II PAL (não trava no primeiro frame); Amped 2 (não
  crasha ao carregar a primeira fase); Mortal Kombat: Shaolin Monks
  (modelos não explodem em Mali-G57); Burnout 2 (não crasha ao iniciar);
  Def Jam: Fight for NY (não congela na cutscene — o relógio do jogo
  espera junto quando o emulador segura o jogo, ex. compilando shaders);
  Double-S.T.E.A.L (não para na primeira cena, tela não fica preta, nem
  após load state); Soldier of Fortune II (não crasha ao pular filme);
  Touge R (corridas não ficam pretas sob o HUD).
- **Rede:** com rede ligada (system link/XLink Kai), o console não ocupa
  mais a maior parte de um núcleo de CPU.
- **App:** editor de controles na tela quebra a barra em mais linhas em
  telas estreitas (ex. portáteis 4:3) em vez de empurrar botões para
  fora.

### v1.2.0 — System link, estabilidade e compatibilidade
- **System link na rede local** (mesmo Wi-Fi; aparelhos fora do alcance
  dos broadcasts — outra sub-rede/VPN como ZeroTier/Tailscale — entram
  por endereço em "Outros consoles"); **XLink Kai** pela internet com
  engine num computador da rede; **identidade do console** própria
  (serial, endereço de rede, chave online; disco copiado de outro
  aparelho oferece nova identidade).
- **Jogos:** Sega GT 2002 (pintura/reflexos/brilho do sol nos carros);
  Doom 3 (não crasha no menu); Fatal Frame II (inicia e lê o disco na
  ordem que pede); AirForce Delta Storm (responde ao controle e ao
  toque — ignorava tudo); Silent Hill 2 (não crasha ao carregar sala);
  Splinter Cell: Double Agent (não fecha no boot); Super Monkey Ball
  Deluxe (filme de título toca, filmes não ficam pretos); Ultimate
  Spider-Man (não crasha 1 s após o boot); GTA III (sem tela de disco
  ruim); Project Gotham Racing 2 (replay de atração não fica preto);
  Dungeons & Dragons Heroes (prompts do tutorial aparecem); som (jogos
  que seguram/param vozes durante a atualização não congelam nem tocam
  voz parada).
- **Turnip:** menos travadinhas — quadros chegam à tela sem espera de
  CPU na frente de cada um.
- **Controles:** só jogadores com controle ficam plugados (jogador 1
  sempre, pelos controles na tela); plugar/desplugar/trocar de jogador
  sem reiniciar o jogo.

### v1.1.0 — GPUs além da Adreno (experimental)
- **Mali, Xclipse e PowerVR (experimental):** recursos que faltam são
  substituídos (texturas BC/4444 decodificadas antes, cores de borda
  padrão, push block em buffer, depth D32S8) e bugs de driver conhecidos
  contornados; Burnout 3 e Mercenaries limpos num Pixel 8 (Mali-G715).
- **Drivers Vulkan 1.1** rodam por camada de compatibilidade; **GPUs
  antigas sem descriptor indexing (experimental)** — Bifrost Mali
  (G71/G72/G76/G52) e PowerVR Rogue, cada draw liga as próprias
  texturas. Adreno inalterada.
- **App:** tela própria de driver de GPU (sistema + pacotes guardados,
  versões/autores, pacotes conferidos ao adicionar e apagáveis);
  sugestão única de Turnip em Qualcomm com driver próprio anterior ao
  Vulkan 1.3; tecla voltar do aparelho abre o menu no jogo; tema escuro
  (do aparelho/claro/escuro, menus no verde do app); navegação completa
  por controle (foco destacado, A seleciona, B volta, Y/Select abre o
  menu do jogo, X apaga save state na lista).

### v1.0.0 — Núcleo novo no lugar do baseado em QEMU do xemu
- **CPU:** x86 do Xbox num JIT FEX (fork do FEXCore) e kernel do Xbox
  reimplementado nativamente — sem QEMU. **GPU:** push buffer do NV2A
  decodificado para Vulkan (HLE); drivers personalizados (Turnip) via
  adrenotools. **Áudio:** APU do MCPX nos serviços do próprio núcleo,
  saída por AAudio. **Save states** por jogo, em slots, com os arquivos
  do disco rígido. **Mods e cheats** por jogo (patches de XBE, arquivos
  substituídos; 60/120 fps em 13 jogos). **Controles** roteados por
  jogador com mapeamento próprio; controle na tela soma no jogador 1.
- **Novidades:** verificação de atualização no GitHub ao iniciar e sob
  demanda (notas + instalação dali); jogo lançado de frontend (ES-DE)
  volta para ele ao fechar; relógio do console segue o do aparelho ou
  manual; erro de início diz o motivo e volta à biblioteca; mod 60 fps
  do Halo 2 desenha personagens/veículos/objetos a 60; mod 120 fps do
  DOA2 mantém a legenda da tela de seleção.
- **Desempenho:** sem travadinha de cache de pipeline (cache por jogo,
  escrito só após compilações novas — o compartilhado congelava a imagem
  por 0,2–0,8 s); áudio ~32 ms de latência (era 128 ms) e menos CPU;
  decodificação de push buffer, unswizzle NEON e hashing mais rápidos;
  save states comprimidos em várias threads (Halo 2: 9,6 s → 3,9 s);
  tela não redesenha sem mudança; leitura grande de disco espera só a
  própria thread; biblioteca varrida numa passada (38 jogos: 270 ms →
  63 ms).
- **App:** botão de menu do controle na tela é um ponto verde; Android 16
  mantém a trava de paisagem (app declarado jogo); mapas de símbolos JIT
  de builds antigas (gigabytes em alguns aparelhos) apagados ao iniciar;
  dados fora de backup em nuvem/transferência do Android; miniaturas de
  save state e ZIPs de driver fora da thread principal.

### v0.3.1
- Captura de log persistente por sessão, com rotação.
- S3TC decodificado em várias threads; texturas 3D sem BC nativo
  (corrompia BC3); eviction de surface preguiçosa, sem finish de GPU por
  eviction e sem baixar VRAM nunca lida; cache de texturas sem thrashing
  por orçamento de memória agressivo; instrumentação atrás de
  `NV2A_PERF_LOG` (desligada por padrão); conversão XISO com
  extract-xiso no lugar do conversor Rust (sem dependência de
  Rust/Cargo).

### v0.3.0
- Configurações por jogo; dashboard do Xbox, ferramentas de HDD, rede
  Insignia (NAT); **dump e substituição de texturas**; quirks de
  compatibilidade por jogo (cycle-breaker do Fable); exportação de log
  de depuração; interruptor de pular a animação de boot.
- Vulkan: upload BC nativo quando a GPU tem, sync de render em lote,
  blits NEON, descritores sem bindless; stub de vertex shader
  substituído e uploads de uniform otimizados; áudio alinhado ao
  x1_box; processo do emulador separado de novo (`:xemu`); ISO original
  mantido após conversão XISO.
- Correções: corrupção de VRAM na eviction e amostragem de textura
  velha; exaustão de pipelines Vulkan e crashes de eviction; crash em
  reinício rápido (RCU); a armadilha dos 30 fps; conversão XISO
  lançando o arquivo original quando o SAF renomeava a saída.

### v0.2.1
- Correções: corrupção de HDD (flush do block device ao encerrar/ir para
  segundo plano; limpeza da partição de cache síncrona); congelamento
  no flush de TB (rewarm pós-flush desligado no Android); crash do
  prewarm de TB (desligado; hash de build no `tb_cache.bin` invalida
  sozinho em build nova); controle na tela escondido em alguns aparelhos
  (dispositivos virtuais/internos que se diziam gamepads filtrados).
- Overlay de FPS simplificado (só o contador); tags de log unificadas
  com prefixo hakuX; limpeza de cache do HDD em thread de fundo (sem
  ANR em imagens grandes).

### v0.2.0
- Renderizador **OpenGL ES** experimental alternativo ao Vulkan;
  editor de EEPROM (idioma, padrão de vídeo, resoluções, proporção,
  taxa de atualização); configurações reorganizadas em 4 seções;
  seletores de arquivo do sistema (MCPX ROM, Flash ROM, imagem de HDD);
  exportação do HDD; pasta de jogos nas configurações; busca na
  biblioteca com filtro ao vivo; deslizar para reexaminar; barra de
  progresso real da conversão XISO; conferência de integridade do XISO
  antes de lançar (reconstrói do ISO se corrompido).
- Controle na tela reposicionado (D-pad/stick, LS/RS separados, botão de
  menu, gesto de deslizar para cima, eixo de gatilho corrigido,
  rastreio por ponteiro); menu de pausa pausa de verdade e simplificado;
  NEON em S3TC e swizzle (dois renderizadores); conversão XISO em pasta
  temporária com limpeza em interrupção e checagem de permissão; overlay
  de FPS com driver/"OpenGL ES", frame pacing e estatísticas de shader;
  botão de limpar cache de código; LRU de texturas Vulkan gracioso (pula
  em vez de crashar).
- Correções: crash de TB cache ao mudar FP entre sessões; pausa/retomada
  do menu no jogo; crash de geometry shader no GLES; detecção de versão
  de shader GLES (era fixa em 320); crash em falha de link de shader
  (fallback gracioso); mudanças de GLSL compartilhado quebrando o Vulkan
  (protegidas por checagem de renderizador).
- Pacote renomeado para `com.rfandango.haku_x`; debug instala ao lado do
  release.

### v0.1.0
- Lançamento inicial.

---

## Aguardando teste no aparelho (nota honesta, 2026-12-20)

Nada abaixo foi declarado funcionando sem a prova do Cleilton no
aparelho. CI verde ≠ validado.

1. **Identidade RespawnX + topo limpo/esfera** (CI verde, APK 25,9 MB,
   head `d6a15b7`): instalar por cima → ícone/nome RespawnX → banner
   animado fixo ao deslizar (só a grade rola) → topo sem Wi-Fi/seta/casa
   e banner alto → tocar na esfera abre o dashboard (ou o diálogo de
   instalar) → tocar no YouTube/@emulatudo abre o canal → "Banner
   estático" vira imagem parada → puxar para baixo atualiza. Junto vai o
   lembrete dele: pedir ajustes na qualidade do controle por touch.
2. **Remoção neural/relighting** (CI verde, APK 24,3 MB): instalar por
   cima, abrir uma vez (limpeza roda), conferir espaço liberado,
   menus sem "Renderização neural"/"Iluminação por profundidade",
   jogar ~1 minuto com imagem/desempenho como antes dos experimentos.
3. **Loja completa** (CI #1161/#1162/#1164 verdes): ficha com
   Baixar/Favoritos ao lado de capturas/vídeos nas duas lojas,
   favoritar na ficha aparece nos favoritos da loja de origem, voltar
   preserva letra/busca/filtro/rolagem, barra de download arredondada,
   extração com % real e pausar/cancelar/remover respondendo na hora,
   e **excluir jogo** testado com um jogo descartável.
4. **ReShade `.fx`:** lista de efeitos aparece em Pós-processamento e um
   `.fx` muda a imagem de verdade.
5. **Texturas:** confirmar o APK #1129, checar as 7 texturas do menu por
   nome, enviar os nomes dos 9 PNGs listrados (menu listrado segue
   aberto; packs de 5.000+ seguem com risco de lentidão, plano T3–T9
   parado aguardando decisão no T4).
6. **Compatibilidade:** regressão do MOH EA após o fix do Beat Down;
   teste decisivo do tremor (LSFG desligado/2× na mesma cena).
7. **Capas 3D da Loja:** conferir no aparelho que o coração de favorito
   não abre a ficha e o ícone da Loja na sidebar em paisagem.

Já **validados no aparelho** pelo Cleilton, para contraste: Beat Down
sem crash (2026-12-11), Rainbow Six rodando após o fix XDVDFS, download
CoolROM funcionando (2026-12-11), download em partes com melhora
considerável (2026-12-13), jogo em pasta `default.xbe` com o MOH
European Assault (2026-12-18), ReShade v1 de cor e fim do crash do
runtime FX (2026-12-08), contador de texturas e NEON do decode
(2026-12-09).

## Fontes usadas

- `git log` do clone `~/hakux2` (branch `feature/sgsr2-build420`,
  2026-12-05 → 2026-12-20, 138 commits, sem tags; head `d6a15b7`).
- `CHANGELOG.md`, `README.md` e `HANDOFF.md` do repositório (releases
  v0.1.0–v1.3.0 da base, sem datas).
- Relatórios em `~/workspace/hakux-ui-redesign/*.md` (loja, CoolROM,
  download em partes, ficha, extração, excluir jogo, LSFG, redesign,
  RespawnX, topo/esfera, CIs), `~/workspace/hakux-neural/*.md`
  (protótipo, relighting, remoção e CI), `~/workspace/hakux-seh-fix/`,
  `~/workspace/hakux-crash-analysis/`, `~/workspace/hakux-texture-perf/`,
  `~/workspace/hakux-pasta-xbe/`, `~/workspace/hakux-cheats-implementation/`
  e as auditorias `hakux-perf-audit-report.md`/`hakux-mem-audit-report.md`.
- Memória do projeto (`~/memory/topics/hakux.md` e `~/MEMORY.md`) para
  validações no aparelho, decisões e correções registradas.
