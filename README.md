# Lector Docs

Lector de documentos para Android, **sin anuncios, sin rastreadores y sin permiso de internet**: tus archivos nunca salen del teléfono.

## Formatos

| Tipo | Extensiones |
|---|---|
| PDF | `.pdf` (motor nativo de Android, con zoom e indicador de página) |
| Word | `.docx` (texto, títulos, negritas, listas, tablas, imágenes y enlaces) |
| Excel | `.xlsx` (todas las hojas, fechas y números) |
| PowerPoint | `.pptx` (texto, tablas e imágenes por diapositiva) |
| LibreOffice | `.odt` |
| Libros | `.epub` |
| Texto | `.txt`, `.md`, `.csv`, `.json`, `.xml`, `.html`, `.rtf`, código fuente |
| Imágenes | `.jpg`, `.png`, `.gif`, `.webp`, `.bmp`, `.svg` |

Los formatos antiguos `.doc`, `.xls` y `.ppt` (Office 97-2003) no son compatibles: guárdalos como `.docx`, `.xlsx` o `.pptx`.

## Funciones

- Botón **Abrir documento** y lista de **recientes** (mantén presionado para quitar uno).
- Aparece en **«Abrir con…»** y en **«Compartir»** desde el gestor de archivos, WhatsApp, Gmail, Drive, etc.
- **Modo noche** (también invierte las páginas de los PDF).
- **Buscar** texto (Word, Excel, PowerPoint, EPUB, texto).
- **Ir a la página** en PDF.
- Zoom con dos dedos y tamaño de letra ajustable.
- Recuerda en qué parte de cada documento te quedaste.

## Instalar en el celular

1. Entra a la pestaña **Releases** de este repositorio desde el navegador del celular.
2. Descarga el archivo `LectorDocs-v1.0.X.apk` de la versión más reciente.
3. Ábrelo. Si Android lo pide, permite **«Instalar apps desconocidas»** para tu navegador o gestor de archivos.

Cada vez que subes cambios a la rama `main`, GitHub Actions compila un APK nuevo y crea un Release automáticamente (pestaña **Actions** para ver el progreso, tarda ~3 minutos).

## Compilar en tu computadora

Abre la carpeta en Android Studio, o desde una terminal con el SDK de Android instalado:

```bash
./gradlew assembleRelease
# APK en app/build/outputs/apk/release/app-release.apk
```

## Firma del APK

Para que las actualizaciones se instalen encima de la versión anterior, todas las compilaciones se firman con la misma llave (`app/lector.keystore`, contraseña `lectordocs`). Está en el repo para que funcione sin configurar nada; como la app no se publica en Play Store, es suficiente para uso personal.

Si quieres una llave privada, crea estos *secrets* en **Settings → Secrets and variables → Actions**: `KEYSTORE_BASE64` (tu .keystore en base64), `KEYSTORE_PASSWORD`, `KEY_ALIAS` y `KEY_PASSWORD`. Ojo: al cambiar de llave tendrás que desinstalar la versión anterior una vez.

## Estructura

```
app/src/main/java/com/lectordocs/app/
  MainActivity.java    pantalla principal y recientes
  ViewerActivity.java  visor (WebView sin acceso a internet)
  DocLoader.java       detecta el tipo de archivo
  PdfPages.java        PDF con PdfRenderer
  DocxConverter.java   Word → HTML
  XlsxConverter.java   Excel → HTML
  PptxConverter.java   PowerPoint → HTML
  OdtConverter.java    OpenDocument → HTML
  EpubConverter.java   EPUB → HTML
  TextConverter.java   TXT, Markdown, CSV, JSON, HTML, RTF
```

Sin dependencias externas: solo el SDK de Android, por eso el APK es muy ligero.
