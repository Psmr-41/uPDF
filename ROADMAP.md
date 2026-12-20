# uPDF — Yol Haritası

## Faz 1 — Hızlı Kazanımlar ve Düşük Risk
- [x] Dış uygulamalardan PDF "Birlikte Aç" desteği (`ACTION_VIEW` intent-filter + geçici URI izin yönetimi)
- [x] Dikey telefon ekranı panel düzeni (`PdfReaderScreen` üst çubuk sadeleştirme / taşma menüsü ve `HomeLibraryScreen` dar ekran uyumu)
- [x] Sonsuz Not Defteri uzaklaştırma (zoom-out, ~0.55f–0.65f alt sınır)

## Faz 2 — Ergonomi ve Girdi Desteği
- [x] Çizim modunda gizlenebilir üst araç paneli (Android bildirim çubuğuyla çakışmayan alt tutamaç + köşe kulakçığı)
- [x] Klavye ve mouse desteği (okuma modunda mouse sol tık sürükleme, çizim modunda mouse sağ tık = S-Pen yan tuşu silgisi, temel klavye kısayolları)

## Faz 3 — Büyük Özellikler
- [ ] Hayalet Notlar — Aşama 1: Sonsuz Not Defteri içinde numaralı slayt kartları (serbest numara atlama, isteğe bağlı silik referans görsel, ayrı sayfa PDF çıktısı)
- [ ] Hayalet Notlar — Aşama 2: Gerçek PDF ile eşleştirme (ek sayfa olarak gömme veya katman olarak aktarma) ve mevcut PDF sayfalarına bağlı hayalet not yaprağı
- [ ] Xodo tarzı çoklu sayfa sığdırma modu (önce yatay ekranlar için yan yana 2 sayfa, sonra çoklu sığdırma seçenekleri)
- [ ] Sonsuz Not Defteri için çoklu sayfa / bölüm önizleme ızgarası

## Faz 4 — Altyapı Temizliği ve Ekstralar
- [ ] Silinen görsel notlarının `pdf_overlay_images/` altından disk temizliği
- [ ] `AnnotationStore` dosya adlarında hash çakışmasına karşı geriye uyumlu SHA-256 geçişi
- [ ] Sayfa yer imleri ve kısa etiketleme (`PageGridOverlay` filtreli)
- [ ] Kalabalık slaytlarda kenar boşluğu genişletme (Margin Expansion)
- [ ] PDF notlarını tek paket olarak yedekleme/paylaşma dışa aktarma
- [ ] Kullanılmayan `NotebookCreatorDialog` / `NotebookPdfEngine` akışlarının değerlendirilmesi
