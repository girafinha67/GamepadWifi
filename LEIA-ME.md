# GamePad Wi-Fi

Um app só, para os dois aparelhos:

- **No celular** → "Modo controle": gamepad virtual estilo PS4 (2 analógicos, direcional, ✕ ○ □ △, L1/R1, L2/R2, L3/R3, Share, Options, PS).
- **No TV Stick** → "Modo receptor": recebe os comandos por Wi-Fi e os injeta no Android como se fosse um controle de verdade (botões + analógicos), para o app de Xbox Cloud Gaming usar.

> ⚠️ Este projeto foi escrito sem poder compilar nem testar em aparelho real. Se o build acusar erro, me mande a mensagem que eu corrijo.

---

## 1. Gerar o APK (sem instalar nada no PC)

### Opção A — GitHub (grátis, só pelo navegador)
1. Crie uma conta em github.com e um repositório novo (pode ser privado).
2. Envie **todo o conteúdo desta pasta** para o repositório (botão *Add file → Upload files*; arraste inclusive a pasta `.github`).
3. Abra a aba **Actions → "Gerar APK" → Run workflow** (ou espere rodar sozinho após o envio).
4. Quando ficar verde (uns 3–5 min), abra a execução e baixe o arquivo **GamepadWifi-apk** (dentro vem o `app-debug.apk`).

### Opção B — Android Studio
Abra esta pasta no Android Studio e use *Build → Build APK(s)*. O arquivo fica em `app/build/outputs/apk/debug/app-debug.apk`.

## 2. Instalar
Mande o mesmo APK para o celular e para o TV Stick (pendrive, Send Files to TV, etc.) e instale nos dois (permitir "fontes desconhecidas"). Requer Android 8.0 ou mais novo nos dois.

## 3. Preparar o TV Stick (uma vez só)
1. Configurações → Sobre → toque 7 vezes em "Número da versão" para liberar **Opções do desenvolvedor**.
2. Ligue **Depuração USB** e a **depuração ADB por rede / ADB over network** (porta 5555).
3. Abra o app no stick → **Modo receptor** → **ATIVAR RECEPTOR**.
4. Na primeira vez aparece "Permitir depuração?" na TV: marque **Sempre permitir** e confirme com o controle remoto.
5. A tela mostra o **IP** e o **PIN**.

## 4. Usar
1. No celular (mesmo Wi-Fi do stick): **Modo controle** → digite IP e PIN → **Abrir controle**. O topo mostra "● Conectado".
2. Abra o app de Xbox Cloud Gaming no stick e jogue.

Depois de reiniciar o stick, repita só o passo 3.3 (ATIVAR RECEPTOR).

## Mapeamento
| PS4 | Enviado como (Xbox) |
|---|---|
| ✕ ○ □ △ | A B X Y |
| L1 / R1 | LB / RB |
| L2 / R2 | LT / RT |
| L3 / R3 | clique dos analógicos |
| Share / Options | View / Menu |
| PS | Guide |

## Limitações
- O app de nuvem precisa aceitar eventos de controle vindos do sistema. Se ele só enxerga controles "físicos" detectados, pode ignorar. Se for esse o caso, me diga qual app é e ajustamos.
- Se o stick for Android 11 ou mais novo com "Depuração sem fio" (porta aleatória + pareamento), o ativador automático pode não conectar. Nesse caso dá para iniciar com um PC: `adb tcpip 5555` e depois ATIVAR RECEPTOR.
- Segurança: o PIN impede que outros aparelhos na rede mandem comandos.
- O servidor para sozinho ao reiniciar o stick; os logs ficam em `/data/local/tmp/gamepadwifi.log`.

## Estrutura
- `Protocol.kt` – formato dos pacotes UDP (porta 9876)
- `GamepadView.kt` – desenho e multitoque do controle
- `ControllerActivity.kt` – envio dos comandos (celular)
- `ReceiverActivity.kt` + `AdbLauncher.kt` – ativação no stick
- `InputServer.kt` – roda no stick com permissão shell e injeta os eventos
