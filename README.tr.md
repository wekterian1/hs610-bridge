[English](README.md) | **Türkçe**

# HS610 Bridge — Krita İçin Huion HS610 Android Sürücüsü

**Huion HS610** (`256c:0064` / `256c:006d`) grafik tableti için Android USB → `/dev/uinput` köprüsü. Android tabletlerde (16:10 ekranlı Redmi Pad 2 ve Krita için tasarlanmıştır) **0°/90°/180°/270° döndürme**, **8192 seviye basınç**, **±60° eğim (tilt)**, **12 programlanabilir yan tuş**, **dokunmatik halka** ve **ekran üstü kayan kısayol çubuğu** sağlar.

## İndir

- **[APK İndir — Son Sürüm (`hs610-bridge.apk`)](https://github.com/wekterian1/hs610-bridge/releases/latest/download/hs610-bridge.apk)**
- **[Sürümler (Releases) Sayfası](https://github.com/wekterian1/hs610-bridge/releases)**

> **Gereksinimler:**
> - Android 10+ (API 29+), `arm64-v8a`
> - USB OTG / Host desteği
> - Arka planda çalışan **[Shizuku](https://shizuku.rikka.app/)** (Kablosuz Hata Ayıklama veya ADB ile bir kez başlatılır; root gerekmez)

## Neden Shizuku Gerekiyor?

Standart Android uygulamaları SELinux ve sistem izinleri nedeniyle `/dev/uinput` aygıtını doğrudan açamaz. HS610 Bridge, yalnızca **başlatma anında** Shizuku (`uid=2000`) üzerinden `libhs610_uinputd.so` daemon'ını başlatır; ardından kalem verisi doğrudan sıfır tahsisli 20-bayt ikili boru (`pipe`) üzerinden akar. Çizim yaparken Shizuku'yu ekranda açık tutmanız gerekmez; yalnızca cihaz yeniden başlatıldığında Shizuku'yu bir kez yeniden açmanız yeterlidir.

## Özellikler

- **Tam HS610 Desteği (`256c:0064` ve `256c:006d`):** Çekirdek `usbhid` sürücüsünü devralır (`claimInterface(..., force=true)`), UC-Logic başlatma descriptor'larını (`0xC8`, `0x64`, `0xC9`) okur ve 12-baytlık kalem, yan tuş ve dokunmatik halka raporlarını ayrıştırır.
- **Döndürme ve Çalışma Alanı:** Saat yönünde `0°`, `90°`, `180°`, `270°` döndürme (eğim vektörü dahil), **Tam Alan (Full Area)** veya **En-Boy Oranı Korumalı (16:10 / 10:16)** modları.
- **Kalem ve Eğim Ayarları:**
  - Basınç açma/kapama ve basınç eğrisi (`Soft γ=0.7`, `Linear γ=1.0`, `Firm γ=1.4`)
  - Eğim (tilt) açma/kapama ve ayrı `Eğim X Ters Çevir` / `Eğim Y Ters Çevir`
  - Kalem yan tuşları (`Btn 1 / Btn 2`) için `Native Stylus`, `Silgi (E)`, `Renk Seçici (Ctrl)`, `Geri Al (Ctrl+Z)` veya `Kaydır (Space)` ataması
- **Krita Kısayolları ve Kayan Dokunmatik Çubuk:**
  - `K1–K12` yan tuşları ve dokunmatik halka (`Fırça Boyutu [ / ]` veya `Yakınlaştırma Ctrl+ / Ctrl-`) uygulama içinden düzenlenebilir ve kalıcı olarak saklanır.
  - Krita üzerinde durabilen, sürüklenebilir ve daraltılabilir **Kayan Dokunmatik Çubuk** (`SYSTEM_ALERT_WINDOW`).
- **Çift Dil Desteği:** Uygulama içinden tek dokunuşla **Türkçe / English** geçişi.
- **Düşük Gecikmeli Mimari:** Sıfır kopyalı USB okuma, 20-bayt ikili boru (`uinput_daemon.c` içinde `O(1)` okuma), özdeş kare eleme ve ayrı sanal kalem (`INPUT_PROP_POINTER`, `BUS_USB`) + sanal klavye `/dev/uinput` aygıtları.

## Hızlı Kurulum

1. **Shizuku** uygulamasını kurup başlatın (Kablosuz Hata Ayıklama veya ADB ile).
2. **[hs610-bridge.apk](releases/hs610-bridge.apk)** dosyasını kurun ve Huion HS610'u USB OTG ile bağlayın.
3. **HS610 Bridge**'i açın; istendiğinde **Shizuku** ve **USB** izinlerini onaylayın.
4. *(İsteğe bağlı)* **Kayan Dokunmatik Çubuk** anahtarını açıp "Diğer uygulamaların üzerinde göster" iznini verin.
5. **Başlat** düğmesine basın, **Krita**'ya geçip çizmeye başlayın.

## Kaynaktan Derleme (Termux / Android)

```bash
# arm64 native ikililerin derlenebilmesi için normal Termux oturumunda (PRoot dışında) çalıştırın:
bash scripts/build-native.sh
bash scripts/termux-build.sh
```

Derlenen APK `app/build/outputs/apk/debug/app-debug.apk` konumunda oluşur.
