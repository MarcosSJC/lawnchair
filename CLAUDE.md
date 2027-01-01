# Lawnchair (fork): manual do projeto

Launcher Android de código aberto, fork do Lawnchair 16 (`16-dev`), com recursos ao estilo One UI e Nova: widgets de tamanho livre, seleção múltipla, pastas redesenhadas, dock com várias páginas.
Roda num Galaxy S26 Ultra (SM-S948B), como `app.lawnchair.debug`.
O que o launcher original faz está no README.md (ele não descreve as mudanças do fork). Aqui está como trabalhar nele.

**Este arquivo é público (GitHub).** Nada de IP, serial do aparelho, nome de pessoa, e-mail ou senha aqui. O que é particular fica em `CLAUDE.local.md`, que o git ignora. Leia os dois.

## Onde fica cada coisa

A base é o Launcher3 (`src/`) com a camada do Lawnchair (`lawnchair/`). As mudanças do fork levam um comentário `Fork:`.

- `src/com/android/launcher3/AppWidgetResizeFrame.java`: redimensionar widget livremente; botões "Margem" e "Proporcional".
- `ShortcutAndWidgetContainer.java` (mesma pasta): desenho dos widgets que passam das células e escala "Proporcional".
- `model/data/LauncherAppWidgetInfo.java`: como a margem e os recuos de cada widget são gravados no campo `options`.
- `Workspace.java` e `CellLayout.java`: arrastar, empurrar ícones, criar e apagar páginas (`fork_pages`).
- `ForkSelection.java`: seleção múltipla na tela inicial, nas pastas e na gaveta.
- `lawnchair/src/app/lawnchair/ForkDrawerActions.kt` e `data/folder/`: pastas da gaveta.
- `folder/` (em `src/com/android/launcher3/`): pasta aberta no formato One UI.
- `BubbleTextView.java`: nomes longos (uma linha, duas linhas, encolher) e marca de seleção.
- `lawnchair/src/app/lawnchair/hotseat/HotseatPagedView.kt` e `PagedView.java`: páginas da dock (até 8, cíclica opcional).
- `lawnchair/src/app/lawnchair/views/EditModePageStrip.kt`: faixa de páginas do modo de edição.
- `lawnchair/src/app/lawnchair/wallpaper/WallpaperManagerCompatVS.kt`: cor automática do texto pelo papel de parede.
- `Launcher.java`: pinça para entrar no modo de edição.
- `lawnchair/res/values-pt-rBR/strings.xml`: textos em português.
- Opções novas: `preferences/PreferenceManager.kt`, `preferences2/PreferenceManager2.kt` e `ui/preferences/destinations/` (tela inicial e dock).

## Compilar, instalar e testar

Precisa do submódulo `platform_frameworks_libs_systemui` e do JDK 21. O `JAVA_HOME` padrão do PC é o 17: troque só no comando.

```powershell
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'
.\gradlew.bat assembleLawnWithQuickstepGithubDebug
```

**Se mexeu em preferências** (`PreferenceManager.kt` etc.), use o comando abaixo. A compilação incremental já gerou um APK em que as configurações fechavam (`NoSuchFieldError: $stable`).

```powershell
.\gradlew.bat compileLawnWithQuickstepGithubDebugKotlin --rerun assembleLawnWithQuickstepGithubDebug
```

Tempos já vistos nos logs: perto de 10 min a primeira compilação, 7 min numa incremental lenta, menos de 1 min numa pequena. Para guardar o log, redirecione para `_rascunho/build-<assunto>.log`.

APK: `build/outputs/apk/lawnWithQuickstepGithub/debug/`, com o hash do commit no nome (`Lawnchair.16.Dev.(<hash>).github.debug.apk`). Confira que o hash é o esperado antes de instalar.

Instalar: `adb -s <serial> install -r "<apk>"` (o serial está no `CLAUDE.local.md`). Se a porta do ADB sem fio mudou, `adb mdns services` e procurar `_adb-tls-connect._tcp`. Há mais de um aparelho Android na rede: confira `ro.product.model` = `SM-S948B`.

Testar: não há testes automáticos próprios do fork; o teste é no celular. No redimensionamento de widget, testar antes de entregar: toque longo, `input swipe` na alça e conferir o banco do launcher (a cópia de segurança em `_rascunho/` mostra o nome `launcher_7_5_6.db`). Avise antes de mexer na tela do celular (toques, deslizes, HOME).

Prints, logs e bancos de teste vão em `_rascunho/` (regra de `C:\Dev\CLAUDE.md`).

## Decisões tomadas e o que não mexer

- **Formato dos recuos do widget** (`options`): o bit 2 marca o formato novo; por lado, 1 bit de sinal e 6 bits em passos de 6 px. O formato antigo (3 px, sem sinal) ainda é lido. Mudar isso estraga os widgets já posicionados.
- **"Proporcional"** fica nas preferências próprias (`proportional_widget_<id>`), fora de `options`, e é apagado junto com o widget.
- **Widgets livres:** ficam onde são soltos e não passam das laterais da página; só os sem margem usam o recuo lateral. Mínimo de 3/5 de célula. Não liberar automaticamente células quase vazias (desfazia ajustes pequenos).
- **Já tentado e revertido, não refazer sem pedido:** reservar só as células cobertas pelo widget (resultado ruim no celular) e o modo "widgets de vidro" (removido).
- A dock só mostra os apps escolhidos: as sugestões automáticas estão desligadas.
- Pastas: medidas e desenho copiados do One UI (3x4, título à esquerda, pontos embaixo); o modo de capa está desativado. Pastas da gaveta sempre em ordem de nome.
- O menu de toque longo é uma lista única com rótulos; não voltar para a fileira de ícones.
- LeakCanary foi tirado da compilação debug.
- Nova Launcher é só referência de recursos: é fechado, não copiar nada dele.
- Responder e escrever textos do app em português.

## Git

- "Antes de alterar, confira que o git está limpo; ao terminar uma alteração que funcionou, faça commit com mensagem curta em português."
- Os commits antigos do fork começam com `Fork:` e estão quase todos em inglês; daqui em diante, português.
- Branch local `16-dev`; envia para `meu` (o fork no GitHub): `git push meu 16-dev:meu-launcher`.
- **Nunca enviar para `origin`** (Lawnchair oficial). Sem force push sem pedir.
- O repositório é público: usar a identidade de commit do `CLAUDE.local.md` e conferir o diff antes de enviar.
- Enviar sem perguntar: há um pedido antigo anotado para isso. A CONFIRMAR se continua valendo; até lá, perguntar.
- Instalar no celular sem perguntar: também há uma autorização antiga anotada. A CONFIRMAR.

## Pendências conhecidas

- Widget com recuo gravado no formato antigo pode aparecer esticado; mexer na alça e soltar normaliza.
