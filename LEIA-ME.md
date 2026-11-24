# GamePad Wi-Fi  (v1.1)

Um app só, para os dois aparelhos.

**Celular** → controle virtual estilo PS4 **e/ou** um controle de PS4 físico ligado por Bluetooth. Tudo vai por Wi-Fi para o TV Stick.
**TV Stick** → "Modo receptor": injeta no Android os botões, analógicos e o **mouse** (touchpad), com ponteiro desenhado na tela.

> ⚠️ Escrito sem poder compilar nem testar em aparelho. Se o build der erro ou algo não responder, me mande a mensagem/foto.

## Novidades da 1.1
- Controle físico (Bluetooth) no celular: botões, analógicos, gatilhos e direcional.
- Touchpad do controle externo vira **mouse** na TV, com ponteiro visível. Toque curto = clique; apertar o touchpad = clique; arrastar com o clique apertado = arrastar.
- **Modo automático**: serviço em segundo plano que detecta quando um controle conecta.
- **Tela apagada** (botão 🌙 no controle): tela preta no brilho mínimo, mas o app continua recebendo tudo. Toque 3 vezes para sair.
- Opção de **Acessibilidade** para os botões funcionarem até com a tela realmente desligada.

## Limites do Android (importante)
O Android só entrega analógicos e touchpad de um controle ao app que está **na tela**. Por isso:

| Situação | Botões | Analógicos / gatilhos | Touchpad (mouse) |
|---|---|---|---|
| Tela do controle aberta | ✅ | ✅ | ✅ |
| 🌙 Tela apagada (tela preta, app aberto) | ✅ | ✅ | ✅ |
| Outro app aberto / tela desligada de verdade | ✅ (com Acessibilidade ligada) | ❌ | ❌ |

Para jogar sem olhar o celular, use o modo 🌙.
Controles "falsos" de PS4 variam: se algum botão, analógico ou o touchpad não responder, o topo da tela do controle mostra a última tecla recebida; me diga o que aparece que eu ajusto o mapeamento.

## 1. Gerar o APK (sem instalar nada no PC)
1. Crie conta em github.com e um repositório novo.
2. Envie **todo o conteúdo desta pasta** (inclusive a pasta `.github`).
3. Aba **Actions → "Gerar APK" → Run workflow**. Em uns 5 min, baixe o artefato **GamepadWifi-apk**.

(Ou abra a pasta no Android Studio → Build APK.)

## 2. Instalar
O mesmo APK no celular e no stick (fontes desconhecidas permitidas). Android 8.0+ nos dois.
Se já tinha a 1.0, instale por cima.

## 3. Preparar o TV Stick
1. Opções do desenvolvedor → ligar **Depuração USB**.
2. O app precisa da **porta 5555 do ADB aberta** (veja o passo de cabo com o celular/PC combinado antes).
3. App no stick → **Modo receptor → ATIVAR RECEPTOR** → aceite o aviso na TV ("Sempre permitir").
   Isso também dá ao app a permissão de desenhar o ponteiro por cima de outros apps.
4. A tela mostra o **IP** e o **PIN**.

## 4. Usar no celular
1. Ligue o controle de PS4 no Bluetooth do celular.
2. App → digite IP e PIN → **Abrir controle**. No topo aparece "● Conectado" e o nome do controle.
3. Abra o app de Xbox Cloud Gaming no stick.

### Segundo plano
- **Ligar modo automático**: o app fica vigiando; ao conectar um controle, começa a enviar.
- **Botões com tela desligada**: ative o "GamePad Wi-Fi" em Acessibilidade.
- **Desativar economia de bateria** do app (evita o Android matar o serviço).

## Mapeamento
| PS4 | Enviado como (Xbox) |
|---|---|
| ✕ ○ □ △ | A B X Y |
| L1 / R1 | LB / RB |
| L2 / R2 | LT / RT |
| L3 / R3 | clique dos analógicos |
| Share / Options | View / Menu |
| PS | Guide |
| Touchpad | mouse + clique |

## Estrutura
- `Protocol.kt` – pacotes UDP (porta 9876; cursor 9877)
- `GamepadView.kt` – controle virtual
- `PhysicalInput.kt` – lê o controle físico (botões, eixos, touchpad)
- `Bridge.kt` / `BridgeService.kt` – envio por Wi-Fi e serviço em segundo plano (celular)
- `GamepadAccessibilityService.kt` – botões com tela desligada (opcional)
- `ReceiverActivity.kt` + `AdbLauncher.kt` – ativação no stick
- `InputServer.kt` – roda no stick com permissão shell e injeta gamepad + mouse
- `CursorOverlayService.kt` – desenha o ponteiro na TV
