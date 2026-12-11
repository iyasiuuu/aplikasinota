# Nota Lunas

Aplikasi web untuk menyalin nota tulis tangan yang sudah lunas ke nota digital lewat HP.

Unduh [Nota-Lunas.apk](https://github.com/iyasiuuu/aplikasinota/releases/latest/download/Nota-Lunas.apk) di Android. APK memuat aplikasi secara offline. Di pratinjau, gunakan **Simpan PDF** untuk menyimpan file atau **Cetak Nota** untuk membuka dialog cetak Android.

Untuk printer thermal 58 mm yang mendukung ESC/POS melalui Bluetooth Classic (SPP), buka **Cetak Bluetooth (58 mm)**. Izinkan akses Bluetooth, lalu pilih printer yang sudah dipasangkan atau ketuk **Cari printer** untuk memasangkan dari aplikasi.

- Tanggal nota otomatis mengikuti tanggal perangkat. Pilih tanggal sendiri atau ketuk **Hari ini** untuk mengembalikan tanggal otomatis.
- Isi nama toko, alamat, dan rincian barang untuk menghitung total.
- Isi **Uang awal belanja** jika ingin menghitung kembalian dan mencantumkannya di nota.
- Lihat pratinjau, simpan ke riwayat, atau cetak nota.
- Pindai QR pada nota untuk membaca rincian transaksi.
- Riwayat disimpan di perangkat yang dipakai. Gunakan **Hapus** di samping nota untuk menghapusnya setelah konfirmasi.

## Jalankan di komputer

Jalankan perintah berikut dari folder repo.

```sh
python -m http.server 8000
```

Buka [aplikasi](http://localhost:8000/) atau [contoh pratinjau](http://localhost:8000/?contoh=1).

## Rilis Android

Alur GitHub Actions membangun APK dengan Android SDK 35, menandatanganinya dengan secret `NOTA_ANDROID_SIGNING`, lalu menerbitkannya sebagai aset GitHub Release. Naikkan kode dan nama versi di `android/version.env` untuk membuat rilis berikutnya. Gunakan kunci yang sama agar pemasangan pembaruan mempertahankan data aplikasi.
