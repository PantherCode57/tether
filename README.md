# Tether

Mensajes directos de móvil a móvil, sin servidor propio. Android nativo, en Kotlin.

## Cómo funciona

- Cada móvil lleva **Tor** dentro y se convierte en un servicio oculto: su dirección `.onion` es su identidad. No hay cuentas, teléfonos ni correos.
- La dirección sale de 12 palabras (BIP39 en español) que sirven para recuperarla.
- Los contactos se añaden con un código QR o con un enlace de un solo uso que caduca a las 24 horas.
- Tor cifra de punta a punta y asegura quién *contesta*, pero no quién *llama*. Por eso, al hacerse contactos, cada móvil manda a la dirección del otro la mitad de una clave, y con ella se firma cada mensaje. Está explicado en `Node.kt`.
- Las fotos y los archivos (hasta 100 MB) van por su propia conexión, con su huella firmada, y si se corta siguen por donde iban. Las fotos se reducen y pierden los datos ocultos, como el lugar.
- Las llamadas, el vídeo y la pantalla van con **WebRTC**, cifrados y directos entre los dos móviles. Los recados para organizarlas van por Tor y firmados. La otra persona puede ver tu IP, y también los servidores STUN de Google y Cloudflare. Sin servidor puente, algunas redes no dejan conectar.
- Si el otro está apagado, el mensaje espera en tu móvil y se reintenta solo.

## Instalar

En **Actions → Compilar → Tether-apk** está el APK de cada compilación:

| APK | Para |
|---|---|
| `Tether-armeabi-v7a` | móviles antiguos o de 32 bits |
| `Tether-arm64-v8a` | casi todos los actuales |
| `Tether-x86_64` | móviles virtuales |

## Archivos

| Archivo | Qué hace |
|---|---|
| `Node.kt` | el protocolo: añadirse, firmar, entregar |
| `Tor.kt` | arranca Tor y mueve las tramas |
| `App.kt` | reintentos, presencia y avisos |
| `Calls.kt`, `Peer.kt`, `Talking.kt` | llamadas: el orden, WebRTC y la pantalla |
| `Seed.kt` | las 12 palabras y la clave de la dirección |
| `Db.kt` | base de datos |
| `Pics.kt` | reducir fotos y fotos de perfil |
| `Start.kt`, `Talk.kt`, `Add.kt`, `Look.kt` | pantallas |

`./gradlew testPruebaUnitTest` prueba el protocolo. Lanzar **Compilar** a mano con la casilla `movil` lo prueba todo en un Android 10 virtual, con dos personas hablando por la red Tor de verdad.

## Lo que falta

- Un puente (TURN) para las llamadas entre redes que no dejan conectar directo.
- Bloqueo con huella.
- La base de datos no va cifrada aparte: se fía del cifrado del propio Android.
- `app/pruebas.keystore` es una clave de pruebas y está a la vista. **Cualquiera puede firmar con ella: hay que cambiarla por una privada antes de repartir la app.**
- Nadie externo ha revisado la seguridad. No la uses para nada delicado.
