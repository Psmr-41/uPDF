# uPDF — Proje Bağlam ve Çalışma Rehberi

## 1. Proje Özeti
- **uPDF** (kök proje: `TipPDF`, paket/uygulama kimliği: `com.example.tippdf`), tamamen yerel ve gizlilik odaklı bir Android PDF okuma, işaretleme ve not alma uygulamasıdır.
- `AndroidManifest.xml` içinde `INTERNET` dahil hiçbir ağ veya çalışma zamanı izni bulunmaz; tüm PDF okuma, not saklama, görsel/font ekleme ve dönüştürme işlemleri cihaz içinde çalışır.
- Ana kullanım senaryosu tıp ve ders çalışma akışıdır:
  - Ders slaytlarını sürekli kaydırma veya tek sayfa modunda okuma.
  - S-Pen ve dokunma ile çizim, fosforlu vurgulama, metin/görsel notu ekleme ve şekil tamamlama.
  - Anatomi görsellerini koruyan karanlık mod ve aktif hatırlama için çalışma bantları (study tape).
  - Sonsuz akışlı not defteri ve cihaz içi PDF araçları (Foto→PDF, PDF→Galeri/ZIP, Birleştir, Ayır, Metin→PDF).

## 2. Teknoloji Yığını ve Derleme Ortamı
- **Dil ve Build Araçları:**
  - Kotlin `2.2.10` (`org.jetbrains.kotlin.plugin.compose`), Android Gradle Plugin `9.5.3`.
  - Gradle Wrapper `9.6.0`, Gradle Daemon JVM Toolchain `25`, Java uyumluluğu `JavaVersion.VERSION_11`.
  - Release build'de R8 optimizasyonu kapalıdır (`app/build.gradle.kts` → `release.optimization.enable = false`).
- **Android SDK Sürümleri:** `minSdk = 26`, `targetSdk = 37`, `compileSdk = 37` (`release(37)`), `versionCode = 1`, `versionName = "1.0"`.
- **Arayüz Bağımlılıkları:**
  - Jetpack Compose BOM `2026.02.01` (`ui`, `ui-graphics`, `material3`, `ui-tooling-preview`).
  - `androidx.activity:activity-compose:1.8.0`, `androidx.core:core-ktx:1.10.1`, `androidx.lifecycle:lifecycle-runtime-ktx:2.6.1`.
  - Test bağımlılıkları: `junit:4.13.2`, `androidx.test.ext:junit:1.1.5`, `espresso-core:3.5.1`, `ui-test-junit4`.
- **PDF ve Depolama Motoru:**
  - Üçüncü parti PDF, JSON veya veritabanı kütüphanesi yoktur.
  - Android yerleşik `android.graphics.pdf.PdfRenderer`, `PdfDocument`, `ImageDecoder`/`BitmapFactory`, `org.json`, `java.util.zip`, SAF (`ActivityResultContracts`) ve Android 10+ `MediaStore` (`Downloads/uPDF`, `Pictures/uPDF`) kullanılır.
- **Derleme ve Kontrol Komutları:**
  - `./gradlew assembleDebug` — Debug APK derleme ve derleme hatası doğrulama.
  - `./gradlew testDebugUnitTest` — Yerel birim testlerini çalıştırma.
  - `./gradlew lintDebug` — Lint denetimi.

## 3. Klasör Yapısı ve Mimari Harita
Tek `:app` modülü; tüm ana kaynaklar `app/src/main/java/com/example/tippdf/` altındadır (~13.8K satır):
- `MainActivity.kt` (~3086 satır): `MainActivity` (S-Pen yan tuş dinleme, immersive mod), `PdfController` (`PdfRenderer` + çift `LruCache`), anatomi karanlık mod algoritması, `TipPdfApp` ekran yönlendirmesi, `HomeLibraryScreen`, `PdfReaderScreen`, `ContinuousPdfViewer`, `SinglePagePdfViewer`, `PdfPageItem`, `PageGridOverlay`, `ViewerSettingsSheet`, `RecentPdfStore`, `ViewerSettingsStore`.
- `AnnotationLayer.kt` (~1889 satır): `DrawingTool`, `InkStroke`, `DocumentAnnotations`, `AnnotationStore` (JSON v5), `PdfAnnotationState` (150 adımlı undo/redo + 160 ms debounced kayıt), çift modlu silgi motoru (`applyEraserToStrokes`, `clipStrokeWithCircle`), `PageAnnotationCanvas`, `AnnotatedPdfExporter` ve Android Canvas çizim yardımcıları.
- `PageOverlays.kt` (~2073 satır): `TextNoteItem`, `ImageNoteItem`, `StudyTapeItem`, `OverlayImageStore`, `OverlayGestureState`, bağımsız katmanlar (`PageImageOverlayLayer`, `PageTextOverlayLayer`, `PageTapeOverlayLayer`), 2 parmak zoom/döndürme, manyetik kenar çekişiyle sayfalar arası taşıma, `ImageCropAndAdjustDialog`, `TextNoteEditorDialog`.
- `InfiniteNotebook.kt` (~2192 satır): `InfiniteNotebookStore`, `InfiniteNotebookScreen` (sonsuz dikey tuval + 150 adımlı undo/redo), sonsuz tuval görsel/metin kutuları ve `InfiniteNotebookPdfExporter` (içerik bölmeden akıllı A4 sayfa kesimi).
- `DrawingToolbar.kt` (~773 satır): PDF okuyucu ve sonsuz defterin ortak 2 satırlı yatay kaydırılabilir araç çubuğu (`DrawingToolbar`), kaydırma kenar göstergeleri ve `ExportAnnotatedPdfDialog`.
- `DrawingPresets.kt` (~614 satır): `PenStyle` (Tükenmez, Dolma, Kurşun, Kesikli), `EraserMode`, `ContentLayer`, `DrawingConfig`, `DrawingConfigStore`, `LayerOrderDialog`, `ColorWheelDialog` (HSV renk çemberi), `StrokeSizeDialog`.
- `ShapeRecognizer.kt` (~523 satır): `LINE`, `CIRCLE`, `ELLIPSE`, `RECTANGLE`, `TRIANGLE` için PCA ve RDP tabanlı şekil tanıma.
- `PdfTools.kt` (~1848 satır): `PdfToolEngine` (Foto→PDF, PDF→Galeri, PDF→ZIP, PDF Birleştirme, Sayfa Ayırma, Metin→PDF), `PhotoToPdfDialog`, `PdfConverterSheet`, `writeToDownloads`.
- `FontAndNotebookTools.kt` (~744 satır): `CustomFontStore` (`.ttf`/`.otf` doğrulama ve önbellekleme), kağıt şablonları (`NotebookTemplate`, `NotebookPaperTheme`), `NotebookPdfEngine`, `NotebookCreatorDialog`.
- `ui/theme/` (`Color.kt`, `Theme.kt`, `Type.kt`): Varsayılan Material 3 tema şablonu (`MainActivity` şu an doğrudan `MaterialTheme(colorScheme = darkColorScheme())` kullanır).

**State Yönetimi, Veri Saklama ve Ekran Akışı:**
- ViewModel veya Navigation kütüphanesi yoktur; `TipPdfApp` içinde `rememberSaveable` tabanlı 3 ekranlı akış çalışır:
  - `activeNotebookId != null` → `InfiniteNotebookScreen`
  - `activeUriString != null` → `PdfReaderScreen`
  - Aksi hâlde → `HomeLibraryScreen`
- **Kalıcı Depolama:**
  - `SharedPreferences`: `tip_pdf_library` (son 30 PDF), `tip_pdf_viewer_settings`, `tip_pdf_drawing_config`.
  - `context.filesDir`: `pdf_annotations/ink_<hash>.json`, `infinite_notebooks/` (`index.json`, `nb_<id>.json`), `pdf_overlay_images/`, `pdf_thumbs/`, `custom_fonts/`. JSON yazımları atomik `.tmp`→rename ile yapılır.

## 4. Kritik Özellikler ve Hassas Kod Alanları
- **Çizim ve Katman Sırası (`PdfPageItem`, `InfiniteNotebookScreen`):**
  - Sayfa/tuval kutusu `CompositingStrategy.Offscreen` kullanır; fosforlu kalemin doğru harmanlanması buna bağlıdır.
  - `drawingConfig.layerOrder` (`IMAGE`, `INK`, `TEXT`) sırasıyla katmanlar dinamik çizilir; PDF'de `PageTapeOverlayLayer` her zaman en üstte yer alır.
- **S-Pen, Avuç İçi Reddi ve Yakınlaştırma Jestleri:**
  - `MainActivity.dispatchTouchEvent` / `dispatchGenericMotionEvent`, S-Pen yan tuşunu (`StylusHardwareState.isSideButtonPressed`) global takip eder; basılı tutunca veya `PointerType.Eraser` ile anlık silgiye geçer (ilk 5 noktada geç basım algılama dahil).
  - `ContinuousPdfViewer`, `SinglePagePdfViewer` ve `InfiniteNotebookScreen` iki aşamalı `pointerInput` kullanır:
    - `PointerEventPass.Initial`: Stylus takibi, 450 ms avuç içi reddi (palm rejection), 2 parmak zoom/pan ve `SinglePagePdfViewer`'da `SwipeDirection.BOTH` için özel dikey kaydırma animasyonu + `verticalHandoffPage`.
    - `PointerEventPass.Final`: Yakınlaştırılmışken tek parmak pan (`Continuous`'da taşmayı `listState.dispatchRawDelta` ile aktarır) ve boşluğa dokununca overlay seçimini temizleme.
  - Seçili overlay üzerinde 2 parmak jestinin sayfa zoom'uyla çakışmaması `OverlayGestureState.selectedItemBoundsInRoot` ile koordine edilir.
- **Silgi, Fosforlu Kalem ve Şekil Tamamlama (`AnnotationLayer.kt`, `ShapeRecognizer.kt`):**
  - Silgi `STROKE` (tüm çizgiyi siler) ve `AREA` (çember-segment kesişimiyle `clipStrokeWithCircle` parçalama) modlarına sahiptir; tek silme hamlesi `sessionId` ile tek undo adımında birleşir.
  - Fosforlu kalem açık sayfada `BlendMode.Darken`, koyu sayfada `BlendMode.Lighten` (PDF dışa aktarmada `PorterDuff.Mode.DARKEN`/`LIGHTEN`) kullanır.
  - Çizim bitiminde 500 ms sabit beklenince `ShapeRecognizer` tetiklenir (`LINE` tanındığında uç nokta canlı uzatılabilir).
- **Çalışma Bantları (`PageOverlays.kt`, `MainActivity.kt`):**
  - Okuma modunda (`READ_ONLY`) tek dokunuşla aç/kapa yapar; `lastTapeToggleMs` (350 ms) koruması üst menünün yanlışlıkla açılmasını engeller.
  - %35–%100 opaklık, serbest döndürme ve manyetik kenar çekişiyle sayfalar arası taşıma destekler; PDF dışa aktarmada isteğe bağlı dahil edilir.
- **Görüntüleme ve Karanlık Mod Filtreleri (`MainActivity.kt`):**
  - `LIGHT`, `SMART_HUE` (`ColorMatrix` GPU filtresi) ve `ANATOMY_PRESERVE` (CPU tabanlı hücre/BFS görsel bölgesi tespiti + HSL parlaklık tersleme; `_ANATOMY_V2` anahtarıyla `LruCache`'te önbelleklenir).
- **Sonsuz Not Defteri ve PDF Dışa Aktarma (`InfiniteNotebook.kt`, `AnnotationLayer.kt`):**
  - Sonsuz tuval genişliğe (`sheetW`) göre normalize koordinat kullanır; `InfiniteNotebookPdfExporter` dikey içerik aralıklarını (`VerticalSpan`) tarayıp kesim noktasını boşluğa kaydırarak içerik bölmeden A4 PDF üretir.
  - `AnnotatedPdfExporter` tüm katmanları `layerOrder` sırasıyla bitmap üzerine işleyip `PdfDocument` ile `Downloads/uPDF` klasörüne yazar.
- **Bozulma Riski Yüksek Hassas Noktalar:**
  - `PointerEventPass.Initial`/`Final` tüketim sırası ve `OverlayGestureState.selectedItemBoundsInRoot` temizliği.
  - `CompositingStrategy.Offscreen` katmanının kaldırılması veya taşınması (fosforlu harmanlamasını bozar).
  - `SinglePagePdfViewer`'daki `SwipeDirection.BOTH` dikey sürükleme/handoff akışı ve `ViewportPageLocator` merkez hesabı.
  - `AnnotationStore` / `InfiniteNotebookStore` JSON anahtarlarıyla geriye dönük uyumluluk.

## 5. Ajan Çalışma Kuralları (Her Oturumda Uyulacaklar)
- Kullanıcıyla her zaman **Türkçe**, sade ve anlaşılır bir dille iletişim kur; gereksiz teknik jargondan kaçın.
- Birden fazla dosyayı etkileyen veya mimari karar içeren değişikliklerden önce kısa bir plan sun ve kullanıcının onayını al.
- Yalnızca istenen göreve odaklan; çalışan mevcut özellikleri (özellikle jest, S-Pen/kalem ve katman davranışlarını) talep edilmedikçe yeniden yazma veya refaktör etme.
- Kod değişikliği yaptıktan sonra derleme hatası kalmadığını doğrulamak için `./gradlew assembleDebug` komutunu çalıştır; hata çıkarsa kendin düzelt.
- Belirsiz bir nokta olduğunda tahminde bulunmak yerine kullanıcıya sor.
- Kullanıcı açıkça istemedikçe `applicationId` (`com.example.tippdf`) ve paket adını kesinlikle değiştirme.
- Kullanıcı açıkça istemedikçe `release` build içindeki R8/optimizasyon ayarını (`release.optimization.enable = false`) değiştirme.
- Küçük görevler sırasında talep edilmedikçe büyük dosyaları (`MainActivity.kt`, `InfiniteNotebook.kt` vb.) bölme veya yeniden yapılandırma.

## 6. Bilinen Sınırlılıklar ve Odak Alanları
- **Dikey Telefon Ekranı ve Arayüz Yoğunluğu:**
  - `PdfReaderScreen` içindeki `TopAppBar` `actions` alanı çok sayıda metin/ikon butonu (`✎ Çiz`, `⊞`, görünüm, sığdır, koyu mod, `%100`, `⚙`, `PDF Aç`) tek satıra sığdırır; dar dikey telefon ekranlarında başlığı sıkıştırma veya taşma riski yüksektir.
  - `HomeLibraryScreen` içindeki `QuickToolsRow` 3 kartı `weight(1f)` ile yan yana koyar; dar ekranlarda alt başlıklar erken kırpılabilir.
- **Büyük Dosyalar ve Kod Tekrarı:**
  - `MainActivity.kt` (~3086 satır) ve `InfiniteNotebook.kt` (~2192 satır) çok sayıda sorumluluğu bir arada tutar.
  - PDF okuyucu ve sonsuz defter arasında overlay kutuları, avuç içi reddi/zoom jest döngüleri ve JSON serileştirme kodları büyük ölçüde tekrarlıdır.
- **Raster Tabanlı PDF Çıktısı:**
  - `AnnotatedPdfExporter` ve `PdfToolEngine` (`mergePdfs`, `extractPagesToNewPdf`) sayfaları bitmap'e render edip `PdfDocument`'a gömer; çıktı PDF'lerde metin seçilebilirliği kaybolur ve dosya boyutu büyür.
- **Depolama Kenar Durumları:**
  - `AnnotationStore` dosya adını `uriString.hashCode()` ile üretir (teorik hash çakışması riski).
  - Silinen görsel notların `pdf_overlay_images/` altındaki dosyaları diskten temizlenmez.
- **Harici Açma, Kullanılmayan Kodlar ve Testler:**
  - `AndroidManifest.xml`'de dış uygulamalardan PDF açmak için `ACTION_VIEW` intent-filter yoktur.
  - `ui/theme/` (`uPDFTheme`) ve `FontAndNotebookTools.kt` içindeki `NotebookCreatorDialog`/`NotebookPdfEngine` aktif akışa bağlı değildir; testler yalnızca varsayılan şablon düzeyindedir.
