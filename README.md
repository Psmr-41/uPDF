# uPDF

**Öğrenciler ve yoğun PDF kullanıcıları için geliştirilmiş; tamamen ücretsiz, reklamsız ve çevrimdışı Android PDF okuyucu ve sonsuz tuval not alma uygulaması.**

[![Son Sürüm](https://img.shields.io/github/v/release/Psmr-41/uPDF?label=Son%20S%C3%BCr%C3%BCm&color=blue)](https://github.com/Psmr-41/uPDF/releases/latest)
[![Lisans: GPL v3](https://img.shields.io/badge/Lisans-GPLv3-green.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/Platform-Android-3DDC84.svg)](https://github.com/Psmr-41/uPDF/releases/latest)
[![Teknoloji](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF.svg)](https://developer.android.com/jetpack/compose)

---

## Ekran Görüntüleri

### Ana Ekran ve Okuma Modları
| Ana Ekran | Aydınlık Mod | Anatomi Modu |
| :---: | :---: | :---: |
| ![Ana Ekran](docs/screenshots/home-page.png) | ![Aydınlık Mod](docs/screenshots/reading-mode-light.png) | ![Anatomi Modu](docs/screenshots/reading-mode-anatomy.png) |

### Not Alma, Özelleştirme ve Sonsuz Defter
| Hayalet Notlar | Kenar Genişletme | Görüntüleme Ayarları | Sonsuz Defter |
| :---: | :---: | :---: | :---: |
| ![Hayalet Notlar](docs/screenshots/annotation-ghost.png) | ![Kenar Genişletme](docs/screenshots/annotation-add-edge.png) | ![Görüntüleme Ayarları](docs/screenshots/annotation-settings.png) | ![Sonsuz Defter](docs/screenshots/infinite-canvas.png) |

---

## Öne Çıkan Özellikler

* **%100 Çevrimdışı ve Gizlilik Odaklı:** Hesap, bulut zorunluluğu, takipçi (tracker), reklam veya abonelik yoktur. Tüm PDF ve notların yalnızca kendi cihazında kalır.
* **Gelişmiş Çizim ve S Pen Desteği:** Dolma kalem, karartmayan fosforlu kalem, özelleştirilebilir kalem kalınlıkları, şekil düzeltme (basılı tutarak), çizgi/alan silgisi, basılı tutarak silme ve kapatma bandı (tape) opaklık kontrolü.
* **Hayalet Notlar (Ghost Notes):** Slaytların veya yoğun sayfaların üzerine açılıp kapanabilen not katmanlarıyla çalışma ekranını sadeleştirme.
* **Kenar Boşluğu Genişletme:** Dar kenar boşluklu PDF sayfalarına ekstra yazma alanı ekleyerek notları sayfa dışına rahatça alma.
* **Sonsuz Defter (Infinite Notebook):** Sınırsız tuval üzerinde görsel, metin ve çizimlerle serbest çalışma; A4 sayfa kılavuzu ve PDF olarak dışa aktarma.
* **Görünüm Modları:** Aydınlık, Karanlık ve düşük göz yorgunluğu için özel **Anatomi Modu**; yan yana, alt alta ve 2x2 çoklu sayfa düzenleri.
* **Sayfa Yer İmleri:** Uzun ders kaynaklarında ve kitaplarda hızlı gezinme.
* **Tek Paket Yedekleme ve Paylaşma:** Notlarını, çizimlerini ve yer imlerini tek bir taşınabilir paket halinde yedekleme veya başka cihaza aktarma.

---

## Kurulum

### 1. Doğrudan İndirme (Önerilen)
1. [Releases (Sürümler)](https://github.com/Psmr-41/uPDF/releases/latest) sayfasından en güncel `.apk` dosyasını indir.
2. İndirilen dosyaya dokun ve Android'in **"Bilinmeyen kaynaklardan uygulama yükle"** iznini onayla.

### 2. Otomatik Güncelleme (Obtainium)
Yeni sürümleri mağaza olmadan otomatik takip etmek için açık kaynaklı [Obtainium](https://github.com/ImranR98/Obtainium) uygulamasına bu GitHub repo adresini eklemen yeterlidir.

> **Önemli Güncelleme Uyarısı:**
> Yeni bir sürüme geçerken **eski uPDF uygulamasını kesinlikle silme.** Yeni APK dosyasını doğrudan mevcut uygulamanın üzerine kur. Eski sürümü kaldırırsan cihazdaki notların silinebilir. Büyük güncellemeler öncesinde uygulama içindeki **Tek Paket Yedekleme** özelliğini kullanman önerilir.

---

## Kaynak Koddan Derleme

Projeyi kendi bilgisayarında derlemek için:

```bash
git clone [https://github.com/Psmr-41/uPDF.git](https://github.com/Psmr-41/uPDF.git)
cd uPDF
./gradlew assembleDebug
```

* **Dil:** Kotlin
* **Arayüz:** Jetpack Compose
* **Mimari:** Tamamen yerel depolama tabanlı Android uygulaması

---

## Hata Bildirimi ve Katkı

Bir hata bulduysan veya yeni özellik önerin varsa [Issues](https://github.com/Psmr-41/uPDF/issues) sekmesinden bildirebilirsin. Hata bildirirken mümkünse şu bilgileri ekle:

* Cihaz modeli ve Android sürümü (örn. Galaxy Tab S10 FE, Android 16)
* Kullandığın uPDF sürümü (örn. v3.01)
* Sorunun tekrar adımları veya ekran görüntüsü

---

## Lisans

Bu proje **GNU General Public License v3.0 (GPLv3)** altında lisanslanmıştır. Ayrıntılar için [LICENSE](LICENSE) dosyasına bakabilirsin.
