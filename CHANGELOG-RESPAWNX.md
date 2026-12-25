# RespawnX 1.4.3 — O que mudou nesta versão

Atualização da versão definitiva com as melhorias que estavam na versão
de testes. Instala por cima da versão anterior, preservando seus dados
e saves.

## Novidades

- **Menu rápido novo (redesign):** opções à esquerda e controles à
  direita, fundo totalmente transparente sobre o jogo em todos os temas,
  com **Salvar / SALVAR JOGO** para os save states.
- **Controles touch por gênero:** HUDs de tiro, luta e corrida fiéis à
  arte aprovada, ícones iguais em todas as cores (só o disco muda),
  selinho com o botão Xbox verdadeiro de cada jogo e do remapeamento,
  D-pad configurável nos três HUDs e editor de posições mostrando o
  HUD selecionado. Seletor Automático, Tradicional, Tiro, Luta e
  Corrida no menu rápido, nas configurações gerais e por jogo.
- **Câmera deslizando o dedo:** sensibilidade de 50% a 600% no menu
  rápido, geral e por jogo, suave em qualquer direção, com liga/desliga;
  Mira + Atirar juntos (multitouch) não soltam mais.
- **Texturas personalizadas em PNG e DDS:** suporte a DDS (DXT5 e
  outros formatos), mesmo nome do dump, DDS vence PNG da mesma textura;
  pasta **Custom Textures** separada do dump (que guarda só os
  originais), liga/desliga de texturas e de dump ao vivo no menu
  rápido, e sem popup de contagem por cima do jogo.
- **Preset "Realismo" do ReShade:** um toque no menu rápido
  (Pós-processamento) aplica o conjunto de efeitos dos pacotes já
  baixados, reversível pelo reset.
- **Formatos de jogo:** abertura direta de CCI, CSO e CHD, além de ISO
  e pasta; importador de patch IPS em Mods e cheats.
- **Biblioteca:** filtros por Favoritos, Recentes, NTSC, PAL e formato,
  com tempo jogado; sem campo de busca e sem botão de ordenar, para
  caber mais jogos na tela.
- **Atualização automática:** o RespawnX verifica e anuncia versão nova
  ao abrir o aplicativo.

## Correções

- **CAS acima de 2x:** o glitch gráfico ao ligar o Contrast Adaptive
  Sharpening em resoluções altas foi corrigido — a geometria não
  entorta mais em nenhuma escala.
- **Barras do menu rápido:** tocar numa barra para rolar o painel não
  muda mais o valor sozinho (a resolução não salta mais sem querer);
  só arrasto horizontal ou toque deliberado ajusta.
- **Captura do Lossless Scaling** limitada a 1280x960 nos quadros
  gerados, com o quadro real mantendo a escala cheia escolhida.
- **README e página de compilação** renomeados para RespawnX, mantendo
  o crédito ao projeto base.

---

RespawnX é um fork do HakuX com implementações e melhorias de
cleiltonBR. Créditos ao projeto HakuX, que serviu de base:
https://github.com/rfandango/hakuX
