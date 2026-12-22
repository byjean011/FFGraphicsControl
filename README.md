# FF Graphics Control

Projeto Android inicial (Kotlin + Jetpack Compose) para controlar os ajustes ANGLE/Texture LOD do pacote `com.dts.freefireth` através do Shizuku.

## Importante
- Este repositório contém o **código-fonte**, não um APK já compilado.
- O ambiente onde este projeto foi preparado não possui Android SDK/Gradle instalados; por isso não foi possível compilar ou testar o APK aqui.
- O app usa reflexão para acessar `Shizuku.newProcess`, pois o método não é API pública estável em todas as versões. Se a versão instalada do Shizuku-API mudar, essa parte pode precisar de adaptação.
- O comando `setprop` pode ser bloqueado pela política de propriedades/SELinux do aparelho, mesmo com Shizuku autorizado.
- O botão de remover a seleção ANGLE apaga as duas listas globais; pode afetar outros apps que as utilizem. Use com cautela.
- O retorno de código 0 confirma apenas que o processo terminou sem erro reportado; não comprova ganho de FPS nem alteração visual.

## Como gerar o APK
1. Envie esta pasta para um repositório GitHub.
2. Abra **Actions** no repositório.
3. Execute o workflow **Build Android APK**.
4. Baixe o artefato `FFGraphicsControl-debug-apk` gerado pela execução.
5. Instale o `app-debug.apk` no Android.

Também é possível abrir a pasta no Android Studio em um computador com Android SDK e executar `assembleDebug`.

## Shizuku
Instale o Shizuku pelo site oficial https://shizuku.rikka.app/ e inicie o serviço. Em aparelhos sem root, o Shizuku precisa ser reiniciado após reinicializações do Android, normalmente usando Depuração sem fio.
