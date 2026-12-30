# نزّلها — Nazzilha

**مدير تحميل عربي لأندرويد: ملفك يصل كاملًا ويستكمل مهما انقطع**
**An Arabic Android download manager: your file arrives whole and resumes**

> **نسخة معدّلة (fork) غير رسمية من زاجِل.** نزّلها مبني على سورس
> [زاجِل لإدارة التحميل](https://github.com/motalim-ai/zajil-download-manager)
> المفتوح بترخيص GPL-3.0، مع تعديلات: اسم وأيقونة وحزمة جديدة
> (`com.defha.nazzilha`)، أسلوب بصري خاص، مجلدات حسب النوع، متصفح
> داخل التطبيق مع حماية وقوائم حجب، وحالات واتساب. هذه النسخة ليست
> من فريق زاجِل ولا تمثّله، وتوقيعها مختلف: لا تُثبّت كتحديث فوق
> زاجِل الرسمي ولا العكس. السورس الكامل هنا بترخيص GPL-3.0 كما يلزم.
>
> **Unofficial modified fork of Zajil.** Nazzilha is built on the
> open-source [Zajil Download Manager](https://github.com/motalim-ai/zajil-download-manager)
> (GPL-3.0) with modifications: a new name, icon and package
> (`com.defha.nazzilha`), its own visual style, type folders, an in-app
> browser with protection and blocklists, and WhatsApp statuses. This
> build is not made by or affiliated with the Zajil project, and it is
> signed with a different key: it does not update over an official Zajil
> install, or vice versa. The complete source is here under GPL-3.0, as
> required.

## المزايا / Features

- **تحميل مجزّأ واستكمال حقيقي**: أجزاء متوازية، والاستكمال يحتفظ
  بالبايتات المنزّلة ولا يبدأ من الصفر.
- **Segmented downloads with true resume**: parallel parts, and resume
  keeps downloaded bytes instead of starting over.
- **فيديو**: جودات وصوت وترجمات وقوائم تشغيل عبر yt-dlp داخل
  التطبيق، بلا تجاوز DRM.
- **Video**: qualities, audio, subtitles and playlists via in-app
  yt-dlp, with no DRM circumvention.
- **متصفح داخل التطبيق** مع حماية من الإعلانات والمتتبعات والمواقع
  الضارة والمحتوى البالغ (قوائم محلية على جهازك).
- **In-app browser** with ad, tracker, malware and adult-site
  protection (lists stay on your device).
- **تنظيم**: قوائم انتظار وجدولة وحد سرعة ومجلدات حسب نوع الملف.
- **Organisation**: queues, scheduling, speed limits, type folders.
- **خصوصية**: لا حساب ولا تتبع ولا إعلانات؛ تسجيلات الدخول بجلساتك
  أنت داخل التطبيق فقط.
- **Privacy**: no account, no tracking, no ads; sign-ins use your own
  in-app sessions only.
- **قسم «معلوماتي»** في الإعدادات: المطور Dev Mishari وروابطه.
- **«My info» section** in Settings: developer Dev Mishari and links.

## بنية المستودع / Repository layout

هذا المستودع هو مونو-ريبو زاجِل كاملًا كما بُنيت منه نزّلها:
`android/` تطبيق أندرويد (Kotlin/Compose)، و`crates/` محرك Rust
المشترك، و`apps/` سطح المكتب والإضافة، و`docs/` القرارات والتوثيق.
الثنائيات غير مرفوعة (خطوط وقوائم حجب وصور) — تُجلب أو تُولَّد وقت
البناء؛ انظر [BINARY-ASSETS.md](BINARY-ASSETS.md).

This repository is the full Zajil monorepo Nazzilha was built from:
`android/` (Kotlin/Compose app), `crates/` (shared Rust engine),
`apps/` (desktop and extension), `docs/` (decisions and documentation).
Binaries are not committed (fonts, blocklists, images) — they are
fetched or generated at build time; see
[BINARY-ASSETS.md](BINARY-ASSETS.md).

## البناء / Building

المتطلبات: JDK 17، Android SDK (platform 37، build-tools 37،
NDK 29.0.14206865)، وRust بهدف `aarch64-linux-android` مع
`cargo-ndk` 4.1.2:

Requirements: JDK 17, Android SDK (platform 37, build-tools 37,
NDK 29.0.14206865), and Rust with the `aarch64-linux-android` target
plus `cargo-ndk` 4.1.2:

```sh
rustup target add aarch64-linux-android
cargo install cargo-ndk --version 4.1.2 --locked
export ANDROID_HOME="$HOME/Android/Sdk"
./build.sh            # ينتج Nazzilha.apk / produces Nazzilha.apk
```

يجلب السكربت Gradle 9.8.2 وخط IBM Plex Sans Arabic من مصادرهما
الرسمية مع فحص البصمات، ويولّد قوائم الحجب من مصادرها، وعند أول
بناء يولّد مفتاح توقيع خاصًا بك (`nazzilha-release.p12`
و`signing.properties`) — احتفظ بهما خارج Git ولا تشاركهما.

The script fetches Gradle 9.8.2 and the IBM Plex Sans Arabic font from
their official sources with hash verification, regenerates the
blocklists from their sources, and on first build generates your own
signing key (`nazzilha-release.p12` and `signing.properties`) — keep
both out of Git and never share them.

## النسب والتراخيص / Attribution and licenses

- زاجِل الأصلي: https://github.com/motalim-ai/zajil-download-manager
  — GPL-3.0. تعديلات نزّلها: Dev Mishari، GPL-3.0 أيضًا.
- Upstream Zajil: https://github.com/motalim-ai/zajil-download-manager
  — GPL-3.0. Nazzilha modifications: Dev Mishari, also GPL-3.0.
- مكونات الطرف الثالث وتراخيصها موثقة في
  [docs/DEPENDENCIES.md](docs/DEPENDENCIES.md) وإشعارات التطبيق في
  `android/app/src/main/assets/notices.txt`.
- Third-party components and licenses are documented in
  [docs/DEPENDENCIES.md](docs/DEPENDENCIES.md) and in the in-app
  notices at `android/app/src/main/assets/notices.txt`.

## الرخصة / License

GPL-3.0 — انظر [LICENSE](LICENSE). لا MIT هنا: الأصل GPL-3.0
والتعديلات تلزم بنفس الرخصة مع السورس الكامل.

GPL-3.0 — see [LICENSE](LICENSE). Not MIT: the upstream is GPL-3.0 and
modifications must stay under the same license with complete source.
