<div align="center">
  <img src="docs/assets/urban_nightmare_icon.jpg" width="160" height="160" alt="Urban Nightmare" />

# Urban Nightmare

**Traducciones de la historia de _Limbus Company_ en Android, dibujadas directamente sobre el texto del juego.**

<sub>[English](README.md) · [Русский](README.ru.md) · **Español** · [简体中文](README.zh-CN.md)</sub>

[Descargar el APK](../../releases/latest) · [Instalación](#instalación) · [Qué se traduce](#qué-se-traduce)
</div>

Urban Nightmare lee la pantalla del juego y pinta la traducción sobre el texto en inglés, en el mismo sitio, con el mismo color y casi el mismo tamaño, de modo que parece una localización integrada. Funciona con cualquier paquete de traducción de la comunidad del catálogo compartido (español, ruso, chino, francés y otros). Los archivos del juego no se modifican: no hace falta root ni un cliente modificado.

## Qué se traduce

- **Historia:** Cantos, Intervallos e historias de Identidades: diálogos, narración, nombres de quien habla, sus títulos y los rótulos de lugar.
- **Parte RPG del Canto 10:** la ventana de diálogo inferior y los bocadillos sobre el mapa.
- **Notas de Dante:** la lista de temas y las páginas de notas.
- **Registro (Log)** de la historia.

El menú principal, el combate, las habilidades, los objetos, las pantallas de eventos y las líneas con números se quedan como los muestra el juego.

## Cómo funciona

1. Un servicio de accesibilidad (Android 11+) captura la ventana del juego. Las capturas nunca salen del teléfono.
2. ML Kit reconoce el texto en inglés en el propio dispositivo.
3. Cada línea se compara con el texto inglés del juego; su lugar en los archivos de localización da la línea traducida del paquete instalado.
4. El inglés se tapa con un parche del color del fondo y encima se dibuja la traducción.

Los capítulos nuevos no requieren actualizar la app:
- la referencia en inglés se actualiza sola desde GitHub cada 6 horas;
- la nueva versión del paquete de traducción activo se instala automáticamente.

## Instalación

1. Descarga `UrbanNightmare-<versión>.apk` desde [Releases](../../releases/latest) e instálalo. Si Play Protect avisa: «Más detalles» → «Instalar de todos modos».
2. Abre **Urban Nightmare** → **Library** → elige un paquete en tu idioma → **Install** → **Set active**.
3. Pulsa **«Play translated»**. La primera vez, la app te pedirá activar el servicio **Urban Nightmare** en Accesibilidad.
   - Si el interruptor está en gris: Ajustes de Android → Aplicaciones → **Urban Nightmare** → ⋮ → «Permitir ajustes restringidos».
4. Vuelve a pulsar «Play translated»: se abrirá el juego. En el primer uso, el servicio tarda alrededor de un minuto en preparar la referencia en inglés.

La interfaz de la app está en inglés y ruso.

Requisitos: Android 11 o superior, arm64. Funciona mejor en Android 14+; en 11–13 la traducción parpadea un instante al releer la pantalla.

## Compilación

JDK 21 y Android SDK (platform 36.1, build-tools 36.1.0).

```bash
./gradlew assembleDebug testDebugUnitTest
# la firma de release se toma de variables de entorno
KEYSTORE_FILE=... KEYSTORE_PASSWORD=... KEY_ALIAS=... KEY_PASSWORD=... ./gradlew assembleRelease
```

La traducción en pantalla está en `app/src/main/java/com/kimght/limbusscreentranslator/seamless/`. La referencia en inglés incluida se genera con `scripts/build_en_reference.py`.

## Créditos y licencias

- Basado en [kimght/LimbusScreenTranslator](https://github.com/kimght/LimbusScreenTranslator) (GPL-3.0). Es una obra derivada y se distribuye con la misma licencia GPL-3.0 (ver [LICENSE](LICENSE)). El README original está en [docs/readme/upstream_en.md](docs/readme/upstream_en.md).
- Las traducciones no van incluidas: se descargan de paquetes de la comunidad a través del catálogo de [Limbus Localization Manager](https://github.com/kimght/LimbusLocalizationManager) y pertenecen a sus autores bajo sus propias licencias (por ejemplo, [kimght/LimbusCompanyRuMTL](https://github.com/kimght/LimbusCompanyRuMTL), CC BY-NC-SA 4.0).
- Referencia en inglés: [x1bViolet/Limbus-Localization-Files](https://github.com/x1bViolet/Limbus-Localization-Files), rama English. Solo sirve para reconocer la línea en pantalla y nunca se muestra al jugador.
- *Limbus Company* y sus textos son © Project Moon. Es un proyecto de fans no oficial, sin relación con Project Moon.
- Reconocimiento de texto: Google ML Kit.

---

<sub>Hecho con algo de ayuda de una IA (Claude de Anthropic).</sub>
