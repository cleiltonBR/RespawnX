# RespawnX

RespawnX é um emulador de Xbox clássico para Android (arm64), criado por
cleiltonBR. Reviva os clássicos. Com qualidade ainda maior.

Seu núcleo executa o código x86 do jogo em um JIT (fork do FEX) sob uma
reimplementação do kernel do Xbox e desenha decodificando o push buffer que o
Direct3D do próprio jogo envia ao NV2A, traduzindo-o para Vulkan. O áudio é a
APU MCPX, portada do xemu.

## RespawnX é gratuito

O RespawnX é gratuito e sempre será. O download oficial da versão definitiva
fica nas [releases do RespawnX no GitHub](https://github.com/cleiltonBR/RespawnX/releases)
e no site [cleiltonbr.github.io/RespawnX](https://cleiltonbr.github.io/RespawnX/).

Se você pagou pelo RespawnX de qualquer forma, foi enganado. Isso inclui compra
em loja, assinatura, desbloqueio dentro do aplicativo, uma versão "premium" ou
um aplicativo que o reempacote. Peça reembolso onde pagou e baixe o RespawnX
gratuitamente pelos links oficiais acima.

## Requisitos

- Aparelho Android arm64 com Vulkan 1.1 ou superior. Drivers Turnip
  personalizados podem ser carregados em GPUs Adreno compatíveis.
- Suas próprias imagens de jogos (ISO ou XISO), extraídas de discos que você
  possui, ou pastas de jogo com `default.xbe`.

Nenhuma BIOS, ROM MCPX ou imagem de disco rígido é necessária. O RespawnX não
inclui nenhum software protegido por direitos autorais do Xbox.

## Compilação

Veja [android/README.md](android/README.md).

## Licença

O RespawnX é software livre sob a GNU General Public License, versão 3 ou
posterior ([COPYING](COPYING)): quem o distribuir, ou distribuir um trabalho
baseado nele, deve disponibilizar o código-fonte completo sob a mesma licença.
O código portado do xemu (a APU MCPX) e os componentes de terceiros mantêm suas
próprias licenças, listadas em [LICENSE](LICENSE) e [licenses/](licenses/).

## Observações

- O RespawnX não é afiliado à Microsoft.

---

O RespawnX é um fork do HakuX, que serviu de base para este projeto. Créditos
ao projeto original: [rfandango/hakuX](https://github.com/rfandango/hakuX).
