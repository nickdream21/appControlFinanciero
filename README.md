# Control Financiero

App Android personal para llevar el control del dinero en soles: gastos, ingresos, tarjeta de
crédito, pagos fijos, presupuestos y viajes. Kotlin + Jetpack Compose.

- **Privada por diseño.** Los datos viven solo en el celular, en una base cifrada (SQLCipher).
  No hay servidor ni cuenta. Este repositorio contiene únicamente el código.
- **Captura automática.** Lee los avisos de pago de las apps que el usuario elija, los SMS del
  banco y las constancias compartidas, y los deja "por revisar".
- **Consejos.** Reglas fijas calculadas en el celular sobre qué pagar, qué evitar y qué hacer.
- **Respaldo cifrado** con contraseña, manual o automático a una carpeta.

## Compilar

Requiere el JDK que trae Android Studio.

```
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

## Actualizaciones

Cada push a `main` ejecuta `.github/workflows/release.yml`: corre las pruebas y, solo si pasan,
compila la versión final, la firma y la publica como *Release* con su huella SHA-256.

La app instalada consulta el último Release (al abrirse y dos veces al día). Si hay una versión
más nueva avisa con una notificación; al tocar **Actualizar** descarga el APK, comprueba la
huella y lo entrega al instalador de Android, que además exige la misma firma.

La clave de firma no está en el repositorio: se guarda en los secretos `KEYSTORE_BASE64`,
`KEYSTORE_PASSWORD`, `KEY_ALIAS` y `KEY_PASSWORD`.
