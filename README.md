# Enviar para TV

App para Android TV (box Strong) que recebe ficheiros pela rede de casa.
Não precisa de app nenhuma no telemóvel nem no PC, basta o browser.

## Como funciona

1. Abres a app **Enviar para TV** na box. Aparece um endereço, ex. `http://192.168.1.50:8080`.
2. No telemóvel ou no PC (na mesma rede), abres esse endereço no browser.
3. Escolhes os ficheiros (ou arrastas no PC). Vês a barra de progresso.
4. Os ficheiros ficam em **Downloads/EnviarParaTV** na box e aparecem na lista da app.
5. Na box, seleciona um ficheiro com o comando e carrega em OK para o abrir.
   Se for um **.apk**, abre o instalador (da primeira vez pede para autorizares a instalação de apps).

## App do telemóvel (opcional)

O módulo `phone` é uma app para o telemóvel Android:

1. Escreves o IP da box (ex. `192.168.1.50`). Fica guardado e a porta 8080 é posta sozinha.
2. **Testar** confirma se a box responde.
3. **Escolher ficheiros e enviar**: escolhes um ou vários ficheiros e eles são enviados um a um, com percentagem.
4. Também aparece no menu **Partilhar** da galeria, do gestor de ficheiros, etc. → "Enviar para TV".

Para compilar: no Android Studio, escolhe o módulo **phone** na lista de configurações (ao lado do botão ▶) e faz Build APK(s).
O APK fica em `phone/build/outputs/apk/debug/phone-debug.apk`.

## Compilar

1. Abre a pasta `EnviarParaTV` no **Android Studio**.
2. Espera que o Gradle sincronize.
3. **Build → Build App Bundle(s) / APK(s) → Build APK(s)**.
4. O APK fica em `app/build/outputs/apk/debug/app-debug.apk`.

## Instalar na box da primeira vez

Como a transferência ainda não funciona, usa uma destas opções:

- **Pen USB**: copia o `app-debug.apk` para a pen, liga à box e abre-o com o gestor de ficheiros.
- **ADB pela rede** (Opções de programador → Depuração de rede/USB ativa na box):
  ```
  adb connect IP_DA_BOX:5555
  adb install app-debug.apk
  ```

Daí para a frente, as próximas versões da app podem ser enviadas por ela própria.

## Notas

- Porta 8080. Para mudar, altera `PORT` em `MainActivity.java`.
- Sem dependências externas, apenas a API do Android (minSdk 21, targetSdk 34).
- O servidor só funciona enquanto a app está aberta (o ecrã não se desliga enquanto ela estiver à frente).
