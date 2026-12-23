# Tether

Mensajes directos de móvil a móvil, sin servidor propio. Android nativo, en Kotlin.

## Cómo funciona

- Cada móvil lleva **Tor** dentro y se convierte en un servicio oculto: su dirección `.onion` es su identidad. No hay cuentas, teléfonos ni correos.
- La dirección sale de 12 palabras (BIP39 en español) que sirven para recuperarla.
- Los contactos se añaden con un código QR o con un enlace de un solo uso que caduca a las 24 horas.
- Tor cifra de punta a punta y asegura quién *contesta*, pero no quién *llama*. Por eso, al hacerse contactos, cada móvil manda a la dirección del otro la mitad de una clave, y con ella se firma cada mensaje. Está explicado en `Node.kt`.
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
| `Seed.kt` | las 12 palabras y la clave de la dirección |
| `Db.kt` | base de datos |
| `Start.kt`, `Talk.kt`, `Add.kt` | pantallas |

`./gradlew testDebugUnitTest` prueba el protocolo. Lanzar **Compilar** a mano con la casilla `movil` lo prueba todo en un Android 10 virtual, con dos personas hablando por la red Tor de verdad.

## Lo que falta

- Llamadas, videollamadas y compartir pantalla (WebRTC, conexión directa).
- Fotos y archivos, foto de perfil, bloqueo con huella.
- La base de datos no va cifrada aparte: se fía del cifrado del propio Android.
- `app/pruebas.keystore` es una clave de pruebas y está a la vista. **Hay que cambiarla antes de publicar la app o de hacer público el repo.**
- Nadie externo ha revisado la seguridad. No la uses para nada delicado.
