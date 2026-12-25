# RespawnX 1.4.2 — O que mudou nesta versão

Atualização da versão definitiva só com a correção abaixo. Instala por
cima da versão anterior, preservando seus dados e saves.

## Correções

- **Jogo baixado da loja não diz mais que não é de Xbox:** a extração
  de arquivos .7z gravava a imagem ISO zerada, com o tamanho exato, e
  o jogo só falhava ao iniciar. Agora a extração grava os bytes certos
  e o RespawnX valida o volume Xbox (XDVDFS) ao terminar de extrair e
  no download direto, antes de marcar como concluído — imagem inválida
  é recusada com mensagem clara em português, nunca entregue quebrada.
  O jogo continua no formato original baixado (ISO), sem conversão
  invasiva. Jogos já baixados quebrados não têm conserto: apague o
  jogo e baixe novamente com esta versão.

---

RespawnX é um fork do HakuX com implementações e melhorias de
cleiltonBR. Créditos ao projeto HakuX, que serviu de base:
https://github.com/rfandango/hakuX
