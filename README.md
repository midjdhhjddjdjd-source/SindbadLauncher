# Sindbad Launcher

> **This repository is archived.** Sindbad Launcher 10.8.11 is the last release on this line. Development continues in [SindbadLauncher-Next](https://github.com/midjdhhjddjdjd-source/SindbadLauncher-Next), the same project under the same name, rebuilt from scratch with a new interface. Every APK on this releases page still downloads and still works.
>
> **هذا المستودع مؤرشف.** الإصدار 10.8.11 هو آخر إصدار على هذا الخط. التطوير مستمر في [SindbadLauncher-Next](https://github.com/midjdhhjddjdjd-source/SindbadLauncher-Next)، نفس المشروع بنفس الاسم، مكتوب من جديد بواجهة جديدة. كل ملفات APK في صفحة الإصدارات ما زالت تُحمَّل وتعمل.


**Minecraft: Java Edition on Android** — an open-source launcher, in full Arabic, tuned for 3 GB phones.

[Download the latest release](https://github.com/midjdhhjddjdjd-source/SindbadLauncher/releases/latest) · [All releases](https://github.com/midjdhhjddjdjd-source/SindbadLauncher/releases) · [Report a bug](https://github.com/midjdhhjddjdjd-source/SindbadLauncher/issues) · [العربية](#العربية)

---

## العربية

### ما هو سندباد لانشر؟

سندباد لانشر تطبيق أندرويد يشغّل **Minecraft: Java Edition** — نسخة الكمبيوتر، بموداتها وباكدجاتها — على الهاتف. يعتمد على نواة التشغيل التي يستخدمها PojavLauncher، وهو نسخة معدّلة من Zalith Launcher 2، أُعيد بناؤها لتعمل على هواتف ضعيفة الذاكرة، وبواجهة عربية كاملة.

### التحميل

1. افتح [صفحة آخر إصدار](https://github.com/midjdhhjddjdjd-source/SindbadLauncher/releases/latest).
2. اختر معمارية جهازك:

   | المعمارية | لمن |
   | --- | --- |
   | `arm64-v8a` | أغلب هواتف أندرويد المصنوعة من 2017 حتى الآن |
   | `armeabi-v7a` | أجهزة 32-بت الأقدم |
   | `x86` / `x86_64` | المحاكيات والأجهزة اللوحية |
   | بدون اسم معمارية | نسخة واحدة تعمل على كل المعماريات (أكبر حجماً) |

3. اختر نوع النسخة:

   | النوع | الحجم (arm64-v8a، إصدار 10.7.3) | ماذا يعني |
   | --- | --- | --- |
   | **light** | 74.3 MB | أصغر. تنزّل جافا وحزمة LWJGL عند الحاجة، فتحتاج اتصالاً بالإنترنت مرة واحدة على الأقل |
   | **offline** | 184.9 MB | كل شيء داخل التطبيق، تعمل بدون إنترنت إطلاقاً |

4. ثبّت الملف. ستحتاج السماح بالتثبيت من المتصفح أو مدير الملفات أول مرة. التطبيق موقّع بمفتاح سندباد وليس منشوراً على Google Play، لذلك سيظهر تحذير «مطوّر غير معروف» — هذا متوقع.

### لقطات من التطبيق

![الواجهة الرئيسية بالعربية](docs/screenshots/home-arabic.png)

الواجهة الرئيسية بالعربية: الشريط العلوي على اليمين والأيقونات معكوسة، وزر «إضافة حساب»، وسطر الإصدارات فارغ لأن لا شيء مثبّت على هذا الجهاز.

هذه اللقطات من نسخة 10.5.0 المنشورة، تعمل على محاكي أندرويد 11 وليست من هاتف حقيقي. لا يوجد أي إصدار لعبة مثبّت على المحاكي، وليست لقطات من داخل اللعبة.

### المميزات

- **واجهة عربية كاملة**، مكتوبة ومراجعة، لا ترجمة آلية، والعربية لغة أساسية لا احتياطية.
- **ملف تعريفي لهواتف 3 جيجا رام**: إعدادات فيديو منخفضة تُطبّق مرة واحدة عند أول تشغيل، وزر «منخفض» لكل إصدار يعيد كتابة `options.txt` مع نسخة احتياطية تُرجَع بضغطة.
- **جافا عند الحاجة**: النسخ light تنزّل وقت التشغيل المطلوب، مع استكمال التنزيل بعد انقطاع الاتصال، والتحقق من الملف قبل فكّه.
- **إصدارات متعددة جنباً إلى جنب**، ولكل إصدار موداته وباكدجاته وشيدراته وعوالمه وسيرفراته.
- **تحليل الانهيار يسمّي المود**: يقرأ تقرير الانهيار واللوج ويطابقهما مع مجلد المودات، فيخبرك أي مود كان السبب بدل جدار من السطور.
- **تسجيل الشاشة** من قائمة اللعبة، مع خدمة أمامية تُبقي التسجيل شغّالاً.
- **كيب محلية** لحسابات offline و ely.by من معرض الهاتف. حسابات مايكروسوفت تحتفظ بكيب موجانج.
- **تصدير من صندوق التطبيق**: إرسال ملف أو مجلد كامل إلى مكان تختاره من مدير ملفات النظام.
- **نسخ احتياطي واسترجاع** للإعدادات والحسابات والسكينات والكيب.
- **استيراد وتصدير باكدجات**: تثبيت ملف `.mrpack` كإصدار جديد، وتصدير أي إصدار كملف `.mrpack` يقرأه لانشر آخر أو كمجلد كامل.
- **مسار Rust لبصمات المودات** (SHA-1 و MurmurHash2 الخاص بـ CurseForge) مع تنفيذ Kotlin كبديل واختبار تطابق في CI.

### ما يعمل وما لا يعمل بعد

هذا الجزء مقصود أن يكون صريحاً:

- **26.1 و26.2 يعملان** على LWJGL 3.4.3 الذي نبنيه بأنفسنا ونشحنه.
- **26.4 صار قابلاً للاختيار** إذا اخترت العارض **LTW** (منذ 10.7.3): LTW هو غلاف MojoLauncher الذي يترجم OpenGL المكتبي إلى GLES. يحتاج درايفر يدعم GLES 3.2 أو إضافة `GL_EXT_texture_buffer`، وإن لم يدعمه يقول المشغّل ذلك قبل التشغيل ويقترح عارضاً آخر. لم نُثبت 26.4 على هاتف حقيقي.
- **26.3** لا نتيجة موثّقة لنا عليه: ما نُشر هو أن 26.4 يصبح قابلاً للاختيار مع LTW، ولا ندّعي أن 26.3 يقلع.
- **الإصدار 10.7.3 لم يُجرَّب على جهاز ARM64 حقيقي بعد.** ما تحققنا منه: أن النسخ العشر تُبنى وتُوقَّع بنفس المفتاح، وأن مسار تنزيل حزم LWJGL والتحقق منها وفكّها يعمل في بيئة الاختبار.
- **نسخة light** تحتاج اتصالاً واحداً لتنزيل حزمة LWJGL 3.3.3 إن لم تكن قد نُزّلت قبل ذلك؛ الإصدارات القديمة التي تعمل على LWJGL 3.3 لن تُقلع قبل ذلك.
- **مُجرَّب على**: itel A70، أندرويد 13 Go، ذاكرة 3 جيجا رام — بنسختي 6.0 و10.1 التجريبية؛ ما بعدهما لم يُجرَّب على هاتف.

### المتطلبات

- أندرويد 8.0 (API 26) أو أحدث
- جهاز ARM 64-بت (يُوصى به بشدة؛ 32-بت يعمل لكن اللعبة ستكون بطيئة)
- جافا 25 ليس لها حزمة لمعمارية x86 (32-بت): الإصدارات التي تحتاجها تحتاج جهازاً 64-بت
- حساب Minecraft: Java Edition (مايكروسوفت)، أو حساب offline / ely.by للعب بدون إنترنت

### الإبلاغ عن مشكلة

افتح [issue جديدة](https://github.com/midjdhhjddjdjd-source/SindbadLauncher/issues) واذكر: موديل الجهاز، نسخة أندرويد، حجم الذاكرة، نسخة Minecraft، ونسخة سندباد. أرفق اللوج أو ملف الانهيار إن أمكن. تقارير النسخ الأصلية (Zalith Launcher 2) مكانها المستودع الأصلي لا هنا.

### البناء من المصدر

تحتاج JDK 21، وAndroid SDK مع NDK 27، وRust للأجزاء الأصلية.

```bash
git clone https://github.com/midjdhhjddjdjd-source/SindbadLauncher.git
cd SindbadLauncher
ci/build-ltw.sh all   # libltw.so لعرض LTW
./gradlew :ZalithLauncher:assembleDebug
```

عارض LTW يعتمد على `libltw.so`، وهذا الملف لا يبنيه gradle: يبنيه `ci/build-ltw.sh` من نسخة MojoLauncher/LTW المثبتة (يحتاج NDK واتصالاً بالشبكة). لو بنيت التطبيق من غير تشغيله، رفض المشغّل تشغيل LTW برسالة تسمّي الملف الناقص بدل أن يتوقف عند بدء اللعبة.

نسخ الإصدار لكل المعماريات تُبنى بواسطة مسار `Build CI` على فرع `release-dual-apk`، وتُنشر بواسطة `Fork Release`.

مسار البناء المدعوم هو CI (`.github/workflows/build.yml`)، وهو الذي يثبّت الأدوات ويبني كل المعماريات. البناء المحلي قد يختلف عنه: ملف Gradle يطلب NDK 25.2.9519653 بينما CI يستخدم 27.0.12077973، فإن فشل بناء محلي فالثابت هو CI، أو ثبّت 25.2.9519653 محلياً.

### الرخصة والانتساب

GNU General Public License v3.0 — انظر [LICENSE](LICENSE). سندباد لانشر نسخة معدّلة من Zalith Launcher 2 ويُوزَّع بنفس الرخصة، مع الالتزام بالشروط الإضافية للمادة السابعة: اسم مختلف، ومعرّف تطبيق مختلف، وإشعار بأنه معدّل، والانتساب في [NOTICE.md](NOTICE.md).

---

## English

### What it is

Sindbad Launcher runs **Minecraft: Java Edition** — the desktop game, with its mods and modpacks — on an Android phone. It uses PojavLauncher's launch core, is a modified build of Zalith Launcher 2, and is reworked to run on low-memory phones with a complete Arabic interface.

### Download

1. Open the [latest release](https://github.com/midjdhhjddjdjd-source/SindbadLauncher/releases/latest).
2. Pick your phone's CPU architecture:

   | ABI | For |
   | --- | --- |
   | `arm64-v8a` | almost every phone made since 2017 |
   | `armeabi-v7a` | older 32-bit devices |
   | `x86` / `x86_64` | emulators and x86 tablets |
   | no ABI in the name | one build for every architecture (largest) |

3. Pick a variant:

   | Variant | Size (arm64-v8a, 10.7.3) | What it means |
   | --- | --- | --- |
   | **light** | 74.3 MB | smaller; downloads Java and the LWJGL pack when first needed, so it needs a connection at least once |
   | **offline** | 184.9 MB | everything inside the APK, works with no connection at all |

4. Install it. You will need to allow installs from your browser or file manager the first time. The APK is signed with the Sindbad key and is not on Google Play, so Android will warn that it is from an unknown developer. That is expected.

### Screenshots

![Home screen](docs/screenshots/home-clean.png)

The home screen after the first-run tour: the title bar with the folder, accounts, download and settings icons, the "Add Account" card, and an empty "No installed versions" row.

![Settings, Renderer section](docs/screenshots/settings-renderer.png)

Settings, Renderer section: the Renderer/Game/Controls/Gamepad sidebar, Global Renderer set to Krypton Wrapper, the SFPEW compatibility layer and Relaxed Context.

![Account list](docs/screenshots/account-list.png)

The account manager: no accounts added yet, with the Add Account button.

![Version list](docs/screenshots/version-list.png)

The version list: a default game folder, Refresh and Install New, the All/Vanilla filters, and no installed versions.

These come from the published 10.5.0 build running on an Android 11 emulator, not a real phone. Nothing is installed on that emulator, so the version and account lists are empty, and none of these is a gameplay screenshot.

### Features

- **Full Arabic UI**, written and reviewed rather than machine-translated, treated as a first-class language.
- **A profile for 3 GB phones**: a low-end video profile applied once on first launch, plus a per-version low-end button that rewrites that version's `options.txt` with a backup you can restore in one tap.
- **Java runtimes on demand**: light builds fetch the runtime the first time it is needed, resume a dropped download, and validate the file before unpacking it.
- **Several versions side by side**, each with its own mods, resource packs, shaders, worlds and servers.
- **Crash analysis that names the mod**: the launcher reads the crash report and the log, matches what the exception names against your mods folder, and tells you which mod caused it.
- **Screen recorder** from the in-game menu, with a foreground service so recording survives the game window.
- **Local capes** for offline and ely.by accounts, picked from the gallery. Microsoft accounts keep their Mojang cape.
- **Export out of the sandbox**: send single files or a whole folder to a location you choose in the system file picker.
- **Backup and restore** of settings, accounts, skins and capes.
- **Modpack import and export**: install a `.mrpack` as a new instance, and export any instance as a `.mrpack` another launcher can read or as a plain folder.
- **A Rust fingerprint path** for mod hashing (SHA-1 and CurseForge's MurmurHash2) with the Kotlin implementation kept as a fallback and a parity test in CI.

### What works and what does not

This part is deliberately blunt:

- **26.1 and 26.2 run**, on a LWJGL 3.4.3 that we build and ship ourselves.
- **26.4 is selectable now** when you pick the **LTW** renderer (since 10.7.3): LTW is MojoLauncher's desktop OpenGL to OpenGL ES wrapper. It needs a driver with GLES 3.2 or `GL_EXT_texture_buffer`; when the device does not offer that, the launcher says so before the launch and suggests another renderer. 26.4 is not proven on a real phone.
- **26.3** has no verified result from us: what we published is that 26.4 becomes selectable with LTW, and we do not claim that 26.3 boots.
- **10.7.3 has not been run on a real ARM64 device yet.** What is verified: all ten APKs build and are signed with the same key, and the LWJGL pack download, verification and unpack path works in the test harness.
- **Light builds** need one connection to fetch the LWJGL 3.3.3 pack if it is not already on the device; older versions that need LWJGL 3.3 will not start before that.
- **Tested on**: itel A70, Android 13 Go, 3 GB RAM, with 6.0 and a 10.1 debug build; nothing since has been run on a phone.

### Requirements

- Android 8.0 (API 26) or newer
- A 64-bit ARM device is strongly recommended; 32-bit works but the game will be slow
- Java 25 has no 32-bit x86 pack; versions that need it need a 64-bit device
- A Minecraft: Java Edition account (Microsoft), or an offline / ely.by account for offline play

### Reporting a bug

Open an [issue](https://github.com/midjdhhjddjdjd-source/SindbadLauncher/issues) with your device model, Android version, RAM, Minecraft version and launcher version, plus the log or crash file if you can. Reports about upstream belong in the upstream repository, not here.

### Before you add a feature here

Search for what already does it. This codebase is a fork of a complete launcher, and the thing you are
about to write very often exists already: an exporter, an importer, a downloader, a settings screen.
Two duplicate implementations were written into it in a single afternoon - a mrpack writer beside the
existing exporter, and a modpack import path beside `ModpackImporter` - and both times the existing
code was better than the new one, because it was the code that had actually been run.

`grep` for the format name, the file extension and the user-facing verb before opening a new file.

### Build it yourself

You need JDK 21, the Android SDK with NDK 27, and Rust for the native parts.

```bash
git clone https://github.com/midjdhhjddjdjd-source/SindbadLauncher.git
cd SindbadLauncher
ci/build-ltw.sh all   # libltw.so, for the LTW renderer
./gradlew :ZalithLauncher:assembleDebug
```

The LTW renderer needs `libltw.so`, and Gradle does not build it: `ci/build-ltw.sh` compiles it from the pinned MojoLauncher/LTW commit (it needs the NDK and a network connection). If you build the app without running it, the launcher refuses to start LTW with a message naming the missing file instead of dying when the game starts.

Release APKs for all five architectures are built by the `Build CI` workflow on `release-dual-apk` and published by `Fork Release`.

The supported build path is CI (`.github/workflows/build.yml`); it is what installs the toolchain and produces every architecture. A local build can differ from it: Gradle pins NDK 25.2.9519653 while CI builds with 27.0.12077973, so if a local build fails, CI is the reference, or install 25.2.9519653 locally.

### Licence and attribution

GNU General Public License v3.0 — see [LICENSE](LICENSE). Sindbad Launcher is a modified version of Zalith Launcher 2 and is distributed under the same licence, with the additional terms of section 7 honoured: a different name, a different application id, a notice that it has been modified, and the attribution in [NOTICE.md](NOTICE.md).

---

### Not official, not affiliated

Sindbad Launcher is not affiliated with, endorsed by or supported by the Zalith Launcher 2 project, Mojang Studios or Microsoft. Minecraft is a trademark of Mojang Synergies AB. You need to own a copy of Minecraft: Java Edition to play. This launcher does not download the game for you and does not include it.

Upstream: [ZalithLauncher/ZalithLauncher2](https://github.com/ZalithLauncher/ZalithLauncher2). Launch core: [PojavLauncher](https://github.com/PojavLauncherTeam/PojavLauncher).
