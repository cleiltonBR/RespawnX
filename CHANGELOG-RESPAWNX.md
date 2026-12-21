# RespawnX 1.4.1 — O que mudou nesta versão

Atualização da versão definitiva com tudo que foi adicionado e
consertado desde o lançamento anterior. Instala por cima da versão
anterior, preservando seus dados e saves.

## Novidades

- **Detecção do aparelho e drivers recomendados:** o RespawnX detecta
  processador, GPU, memória, tela e Vulkan do celular e recomenda o
  driver ideal, com selos **Recomendado**, **Compatível**,
  **Experimental** e **Incompatível** (com o motivo). Vários drivers
  podem ficar baixados e guardados; um toque seleciona o ativo.
- **Configurações recomendadas:** configurações ideais para o seu
  aparelho, no geral e por jogo, com a opção **"Usar configurações
  recomendadas"** em cada jogo.
- **Configurações completas por jogo:** tudo que existe nas
  configurações principais agora existe por jogo, incluindo driver,
  Lossless Scaling, filtro anisotrópico e muito mais. O menu rápido
  grava no perfil do jogo.
- **Pasta de dados livre:** escolha onde os dados do RespawnX ficam —
  dados privados do sistema ou uma pasta personalizada fora da
  Android/data, escolhida ou criada no gerenciador de arquivos do
  celular, com migração segura dos dados.
- **11 temas completos:** Cristal lapidado, Cromado esmeralda, Dourado
  e preto luxo, Rubi, Safira azul, Ametista roxa, Prata platina,
  Carbono, Militar, Retrô Arcade e Oceano profundo. O tema transforma
  o emulador inteiro: tela inicial, biblioteca, loja, configurações,
  menu rápido, ícones, letras e botões touch transparentes — e pode
  ser trocado também pelo menu rápido durante o jogo.
- **Proporção de tela no menu rápido:** Automática, 4:3, 16:9 ou
  Esticar para a tela, aplicada na hora e salva por jogo.
- **Resolução e Lossless Scaling ao vivo:** mudar a resolução ou
  ligar/desligar o Lossless Scaling no menu rápido aplica na hora, sem
  recarregar o jogo nem o save state.
- **Preset "Cores vivas" do ReShade:** um toque no menu rápido aplica
  cores vívidas e realistas.
- **Texturas personalizadas carregam o pacote inteiro:** ao abrir o
  jogo, todas as texturas do pacote são pré-carregadas com progresso
  na tela e substituídas automaticamente na fase inteira, sem esperar
  você andar pelas regiões.

## Correções

- **Controles touch precisos:** analógicos fixos no lugar por padrão
  (centro onde o dedo pousa virou opção), sem salto inicial, zona
  morta corrigida e curva de mira — já configurado, sem precisar
  ajustar nada.
- **Save state não bloqueia mais** em jogos que mantêm o save aberto;
  mensagens de erro em português.
- **Driver personalizado aplicado de verdade:** o driver ativo fica na
  pasta privada do aplicativo (o Android não executa driver da pasta
  livre); a interface só diz "carregado" com confirmação real, com
  aviso em português se cair para o driver do sistema.
- **ReShade sem avisos falsos:** efeitos não mostram mais "textura
  ausente" indevidamente; o LUT funciona com a textura no lugar e,
  sem ela, o efeito é desativado com aviso em português em vez de
  deixar a tela preta.
- **Lossless Scaling sem realocar** os recursos a cada quadro abaixo
  de Flow Scale 100%.
- **Shaders do ReShade migram junto** com a pasta de dados.

---

RespawnX é um fork do HakuX com implementações e melhorias de
cleiltonBR. Créditos ao projeto HakuX, que serviu de base:
https://github.com/rfandango/hakuX
