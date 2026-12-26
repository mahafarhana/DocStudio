# Paperzo — PDF Scanner, Converter & Document Toolkit for Android

Package id on Google Play: `com.mahafarhana.paperzo` (the code uses `com.paperzo.app`). The repository keeps the project's first name, DocStudio.

Kotlin + XML (ViewBinding) · Material 3 · MVVM · Coroutines · minSdk 26 / targetSdk 36

## Screenshots

Version 1.1.0 on a real phone, with sample files. The *Allow file access* screen is not shown: it appears only on Android 8 and 9.

<table>
  <tr>
    <td align="center" width="25%"><img src="docs/screenshots/01-home.png" width="200" alt="Home screen"><br>Home</td>
    <td align="center" width="25%"><img src="docs/screenshots/02-home-tools.png" width="200" alt="Home: more tools screen"><br>Home: more tools</td>
    <td align="center" width="25%"><img src="docs/screenshots/03-home-recent.png" width="200" alt="Home: recent files screen"><br>Home: recent files</td>
    <td align="center" width="25%"><img src="docs/screenshots/04-my-files.png" width="200" alt="My Files screen"><br>My Files</td>
  </tr>
  <tr>
    <td align="center" width="25%"><img src="docs/screenshots/05-pdf-maker.png" width="200" alt="PDF Maker screen"><br>PDF Maker</td>
    <td align="center" width="25%"><img src="docs/screenshots/06-doc-maker.png" width="200" alt="Doc Maker screen"><br>Doc Maker</td>
    <td align="center" width="25%"><img src="docs/screenshots/07-pdf-to-images.png" width="200" alt="Image Maker: PDF to images screen"><br>Image Maker: PDF to images</td>
    <td align="center" width="25%"><img src="docs/screenshots/08-text-to-image.png" width="200" alt="Image Maker: text to image screen"><br>Image Maker: text to image</td>
  </tr>
  <tr>
    <td align="center" width="25%"><img src="docs/screenshots/09-pdf-to-word.png" width="200" alt="PDF to Word screen"><br>PDF to Word</td>
    <td align="center" width="25%"><img src="docs/screenshots/10-word-to-pdf.png" width="200" alt="Word to PDF screen"><br>Word to PDF</td>
    <td align="center" width="25%"><img src="docs/screenshots/11-scan-crop.png" width="200" alt="Scanning: crop and enhance screen"><br>Scanning: crop and enhance</td>
    <td align="center" width="25%"><img src="docs/screenshots/12-image-scanner.png" width="200" alt="Image Scanner screen"><br>Image Scanner</td>
  </tr>
  <tr>
    <td align="center" width="25%"><img src="docs/screenshots/13-extract-text.png" width="200" alt="Extract text (OCR) screen"><br>Extract text (OCR)</td>
    <td align="center" width="25%"><img src="docs/screenshots/14-pdf-scanner.png" width="200" alt="PDF Scanner screen"><br>PDF Scanner</td>
    <td align="center" width="25%"><img src="docs/screenshots/15-edit-word.png" width="200" alt="Edit Word screen"><br>Edit Word</td>
    <td align="center" width="25%"><img src="docs/screenshots/16-organize-pdf.png" width="200" alt="Organize PDF screen"><br>Organize PDF</td>
  </tr>
  <tr>
    <td align="center" width="25%"><img src="docs/screenshots/17-draw-signature.png" width="200" alt="Draw a signature screen"><br>Draw a signature</td>
    <td align="center" width="25%"><img src="docs/screenshots/18-sign-pdf.png" width="200" alt="Sign PDF screen"><br>Sign PDF</td>
    <td align="center" width="25%"><img src="docs/screenshots/19-compress-pdf.png" width="200" alt="Compress PDF screen"><br>Compress PDF</td>
    <td align="center" width="25%"><img src="docs/screenshots/20-protect-pdf.png" width="200" alt="Protect PDF screen"><br>Protect PDF</td>
  </tr>
  <tr>
    <td align="center" width="25%"><img src="docs/screenshots/21-watermark.png" width="200" alt="Watermark screen"><br>Watermark</td>
    <td align="center" width="25%"><img src="docs/screenshots/22-pdf-viewer.png" width="200" alt="PDF viewer screen"><br>PDF viewer</td>
    <td align="center" width="25%"><img src="docs/screenshots/23-save-file.png" width="200" alt="Save options screen"><br>Save options</td>
    <td align="center" width="25%"><img src="docs/screenshots/24-saved.png" width="200" alt="Saved message screen"><br>Saved message</td>
  </tr>
  <tr>
    <td align="center" width="25%"><img src="docs/screenshots/25-settings.png" width="200" alt="Settings screen"><br>Settings</td>
    <td align="center" width="25%"><img src="docs/screenshots/26-settings-more.png" width="200" alt="Settings: output and storage screen"><br>Settings: output and storage</td>
    <td align="center" width="25%"><img src="docs/screenshots/27-privacy-policy.png" width="200" alt="Privacy policy screen"><br>Privacy policy</td>
    <td align="center" width="25%"><img src="docs/screenshots/28-dark-home.png" width="200" alt="Dark theme: Home screen"><br>Dark theme: Home</td>
  </tr>
  <tr>
    <td align="center" width="25%"><img src="docs/screenshots/29-dark-my-files.png" width="200" alt="Dark theme: My Files screen"><br>Dark theme: My Files</td>
    <td align="center" width="25%"><img src="docs/screenshots/30-dark-settings.png" width="200" alt="Dark theme: Settings screen"><br>Dark theme: Settings</td>
    <td align="center" width="25%"><img src="docs/screenshots/31-dark-pdf-to-word.png" width="200" alt="Dark theme: PDF to Word screen"><br>Dark theme: PDF to Word</td>
  </tr>
</table>

## Requirement coverage

| # | Requirement | Where it lives |
|---|---|---|
| 1 | PDF maker | `ui/tools/PdfMakerActivity` + `engine/PdfBuilder.imagesToPdf` — gallery / files / camera, drag-to-reorder, A4 · Letter · Fit, quality, margins |
| 2 | Doc maker | `ui/tools/DocMakerActivity` + `engine/DocxWriter` — headings, bullets, bold, page breaks → **.docx / .pdf / .txt**, open existing .docx, draft autosave |
| 3 | Image maker | `ui/tools/ImageMakerActivity` — PDF pages → JPG/PNG (3 resolutions) and Text → designed image (3 sizes, 5 styles, live preview) |
| 4 | PDF to doc | `ui/tools/ConvertActivity` (PDF_TO_DOC) + `engine/PdfToWord` — text, icons, pictures and positions kept, ML Kit OCR for scanned pages |
| 5 | Doc to PDF | `ui/tools/ConvertActivity` (DOC_TO_PDF) + `engine/DocxReader` + `PdfBuilder.blocksToPdf` — .docx / .txt, paginated, page numbers |
| 6 | Image scanner | `ui/tools/ScannerActivity` (IMAGE) — ML Kit Document Scanner → JPG pages + **Extract text (OCR)** → copy or save as Word |
| 7 | Full PDF scanner | `ui/tools/ScannerActivity` (PDF) — multi-page scan with auto-edge detection, crop, rotate, filters → PDF |
| 8 | File permission | `ui/permission/PermissionActivity` + `permission/PermissionHelper` — no runtime permissions on Android 10+ (photo picker + SAF); storage-write prompt only on Android 8–9, permanent-denial → Settings |
| 9 | Saving option | `ui/base/SaveOptionsSheet` + `storage/FileSaver` — rename, Device storage (Documents/Paperzo or Pictures/Paperzo via MediaStore), **Choose location / folder** (SAF), share-after-save, Open/Share result dialog |
| 10 | Most-used UI | Bottom navigation (Home · My Files · Settings), tool grid, hero scan card — the layout pattern used by Adobe Scan, CamScanner, iLovePDF |
| 11 | Modern features | Material You dynamic color, dark mode, splash screen API, photo picker (no permission needed), on-device OCR, offline processing, live previews, search + filter chips, rotation-safe background work |
| 12 | User friendly | Empty states with actions, progress with page counters, clear error messages, undo-safe confirmations, autosaved drafts |
| 13 | Whole project + demo | This repository + the demo walkthrough below |

### Tools for existing files

| Tool | What it does | Where it lives |
|---|---|---|
| Edit Word | Changes the text of a .docx inside the app; pictures, fonts and layout stay | `ui/tools/EditWordActivity` + `engine/DocxEditor` |
| Organize PDF | Merge, reorder, rotate, delete pages, or save each page as its own PDF | `ui/tools/OrganizePdfActivity` + `engine/PdfEditor.assemble` |
| Sign PDF | Draw a signature, drag and resize it on a page or on every page | `ui/tools/SignPdfActivity` + `PdfEditor.placePicture` |
| Compress PDF | Shrinks the pictures, text stays text | `ui/tools/PdfToolActivity` + `PdfEditor.compress` |
| Protect PDF | Adds a password (AES-256) or removes a known one | `ui/tools/PdfToolActivity` + `PdfEditor.protect` / `removePassword` |
| Watermark | Text in any script across every page, page numbers | `ui/tools/PdfToolActivity` + `PdfEditor.stamp` |
| PDF viewer | Opens PDFs in the app or from other apps, zoom, password prompt | `ui/tools/PdfViewerActivity` |

## Run it

1. Open the project folder in a recent **Android Studio** (tested with 2026.1; the project uses AGP 9.3 and Gradle 9.5).
2. Let Gradle sync. Command line: `./gradlew assembleDebug` (Windows: `gradlew.bat assembleDebug`).
3. Run on a device or emulator **with Google Play services** (required for the document scanner; OCR works offline).

## Tests

- **On the PC** (no device needed, about 1–2 minutes): `./gradlew testDebugUnitTest` (Windows: `gradlew.bat testDebugUnitTest`). The first run downloads about 300 MB into `.gradle/`.
- **On a device or emulator:** `./gradlew connectedDebugAndroidTest`. This installs the app and changes its data, so avoid a phone where you use Paperzo.

## Publishing to Google Play

1. **Create an upload key** (once — back it up; losing it means contacting Play support):
   ```
   keytool -genkeypair -v -keystore upload-key.jks -alias upload -keyalg RSA -keysize 2048 -validity 10000
   ```
2. **Create `keystore.properties`** next to `settings.gradle.kts` (git-ignored, never commit it):
   ```
   storeFile=upload-key.jks
   storePassword=…
   keyAlias=upload
   keyPassword=…
   ```
3. **Build the bundle:** `./gradlew bundleRelease` → `app/build/outputs/bundle/release/app-release.aab`.
   Bump `versionCode` in `app/build.gradle.kts` for every upload.
4. **Play Console:** enable Play App Signing, upload the `.aab` to *Internal testing* first, then fill in:
   - **Privacy policy URL**: `https://github.com/mahafarhana/DocStudio/blob/main/PRIVACY.md` ([PRIVACY.md](PRIVACY.md)). The repository must stay public.
   - Listing text, Data safety answers, icon, feature graphic and screenshots: [store/listing.md](store/listing.md).
   - New personal developer accounts must run a closed test before they can publish to production.

## Demo walkthrough

1. **First launch** → splash → Home. (On Android 9 and older only, an *Allow file access* screen first asks for *Device storage*.)
2. **Home** → tap **Start scan** on the hero card → scan 2–3 pages → **Save PDF** → rename → *Device storage* → **Save** → **Open**.
3. **PDF Maker** → **Add images → From gallery** → pick 4 photos → long-press and drag to reorder → choose *A4 / Balanced* → **Create PDF**.
4. **Doc Maker** → type a title and:
   ```
   # Meeting notes
   - Budget approved
   - Launch on Friday
   **Action items**
   ---
   ## Appendix
   ```
   choose **Word (.docx)** → **Create** → open it in Word / Google Docs. Switch the chip to **PDF** and create again.
5. **PDF to Word** → choose a PDF (try a scanned one with OCR on) → **Convert** → save the `.docx`.
6. **Word to PDF** → choose the `.docx` from step 4 → **Convert**.
7. **Image Maker** → *PDF → Images* → choose a PDF → *High* → **Convert to images** → **Choose folder…** to save all pages. Then *Text → Image* → type a quote → pick *Ocean*, *Story 9:16* → **Create image**.
8. **Image Scanner** → scan a receipt → **Extract text** → **Copy** or **Save as Word**.
9. **My Files** → search, filter by PDF / Documents / Images, ⋮ menu → Share / Delete.
10. **Settings** → switch Dark theme, change JPG quality, default page size, default save location.

## Architecture

```
app/src/main/java/com/paperzo/app
├── PaperzoApp.kt            App init: prefs, theme, dynamic color, PDFBox, temp-file cleanup
├── data/                      AppPrefs, RecentFilesStore (StateFlow), Mime/FileKind
├── engine/                    PdfBuilder, DocxWriter, DocxReader, PdfToWord, PdfLayoutReader, PdfEditor, DocxEditor,
│                              LayoutDocxWriter, PdfTextExtractor, PdfPages,
│                              OcrEngine, DocScanner, TextImageRenderer, BitmapLoader
├── storage/                   FileSaver (MediaStore / legacy / SAF), FileActions, FileUtils
├── permission/                PermissionHelper
└── ui/
    ├── base/                  WorkViewModel (all heavy work on Dispatchers.IO), BaseToolActivity,
    │                          SaveOptionsSheet, CreateDocumentContract
    ├── main/                  MainActivity, Home/Files/Settings fragments, adapters
    ├── tools/                 PdfMaker, DocMaker, ImageMaker, Convert, Scanner,
    │                          EditWord, OrganizePdf, SignPdf, PdfTool, PdfViewer
    ├── permission/            PermissionActivity
    └── common/                Tool enum, view helpers
```

Every tool produces files into `cache/work`, then hands them to the shared save flow, so saving, renaming, sharing and "recent files" behave identically across all 13 tools. Work runs in `viewModelScope`, so rotating the device mid-conversion keeps the job and progress dialog alive.

## Known limits (honest notes)

- **PDF → Word** keeps text, icons, pictures and positions, but tables become aligned text over their drawn lines rather than Word tables, and fonts missing on the reader's device are substituted.
- **Legacy `.doc`** (Word 97–2003 binary) is not supported for Doc → PDF; the app detects it and tells the user to re-save as `.docx`.
- **Password-protected PDFs** open in the viewer; remove the password with Protect PDF before using them in the other tools.
- **Sign PDF** adds a picture of a signature, not a certificate-based digital signature.
- **Edit Word** changes existing text; it does not add pictures, tables or formatting.
- **OCR** uses ML Kit's Latin-script model; other scripts (e.g. Bengali, Arabic) are not recognised.
