# Mesh ZTE (Z1320)

App Android simples para gerenciar o mesh **ZTE Z1320** (firmware Claro `V9.0.19P1_BCL`) direto pela rede de casa,
sem o ZLife e sem nuvem. Ele faz as mesmas chamadas da página `http://192.168.1.1`.

## Baixar
Vá em **Releases → latest** e baixe o `MeshZTE.apk`. Cada push na `main` recompila sozinho (aba *Actions*).

## O que faz
- **Início:** status da internet, pontos do mesh (Z1320 + H196A), hora e info do aparelho
- **Aparelhos:** lista de conectados (sinal, faixa, IP, ponto do mesh), renomear, **bloquear/desbloquear**
  (usa só *Lista negra*, nunca *White List*)
- **Wi-Fi:** ver senha, mudar nome/senha, ligar/desligar e ocultar cada rede (SSID1–8)
- **Ajustes:** canal e largura de cada rádio, servidores NTP, reiniciar

## Como funciona (resumo técnico)
- Login: `GET login_entry` (sess_token) → `GET login_token` (salt) → `POST login_entry` com `sha256(senha+salt)`
- Cada página (`menuView`) traz um `_sessionTmpToken`, enviado como `_sessionTOKEN` nos POSTs
- Header `Check` = RSA-PKCS1(sha256(corpo)) com a chave pública da página
- Campos sensíveis (senha do Wi-Fi): AES-256-CBC estilo CryptoJS, chave/iv aleatórios enviados em `encode` (RSA)

O código principal está em `app/src/main/java/com/drxok/meshzte/core/ZteClient.java`.
