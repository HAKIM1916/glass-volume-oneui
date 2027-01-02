# Glass Volume OneUI · الصوت الزجاجي

لوحة صوت زجاجية منفصلة ومفتوحة المصدر تركز على **أنميشن الفيزياء (Spring Physics)** لهاتف **Samsung Galaxy S23 (`SM-S911B`)** على **One UI 9 (Android 17)**، مصممة كوحدة **LSPosed** آمنة للروت المؤقت.

Standalone open-source Glass Volume Panel LSPosed module focused on fluid spring-physics animations for **Samsung Galaxy S23** on **One UI 9 (Android 17)**. Built cleanly from scratch (no closed-source code copied).

## المميزات | Features
- **Spring Physics Animations:**
  - حركة دخول وخروج سلسة بنابض فيزيائي قابل للتخصيص (`سلس Fluid` / `سريع Snappy` / `مرن Bouncy`).
  - تمدد مرن (Elastic Rubber-band Stretch) عند السحب فوق 100% أو تحت 0%.
  - لمعة زجاجية (Specular Shimmer) تتبع حركة الإصبع.
  - عكس ذكي للون الأيقونة داخل السائل الأبيض تلقائياً.
  - اهتزازات لمسية (Haptic Ticks) مع درجات الصوت.
- **Glass UI & Live Blur:**
  - ضبابية حية (Live Blur) عبر `Window.setBackgroundBlurRadius` مع fallback زجاجي كثيف إذا رفض Samsung الـ blur.
  - تخصيص الجهة (يمين / يسار)، الارتفاع العمودي، الشفافية، ومدة الاختفاء التلقائي.
- **Multi-stream Volume:**
  - خمس حركات قابلة للاختيار لتوسيع اللوحة بين الصوت العادي وأربعة مسارات: **Liquid Morph** و**Ripple Cascade** و**Glass Accordion** و**Fan-Out** و**Soft Pop**.
  - تحكم بـ الوسائط، الرنين، التنبيهات، والمنبه عبر أربع كبسولات.
  - أزرار سريعة لوضع الرنين (صوت / اهتزاز / صامت) وعدم الإزعاج (DND).
- **آمن للروت المؤقت (Temp-Root Friendly):**
  - **حارس الانهيار (Crash Guard):** يعطّل الوحدة تلقائياً ويعيد لوحة Samsung الأصلية إذا تكررت 3 انهيارات خلال دقيقة.
  - زر **إعادة تشغيل SystemUI فقط** (`killall com.android.systemui`) بدون Reboot كامل حتى لا تفقد الروت المؤقت.
  - **معاينة حية تفاعلية** داخل التطبيق لتجربة الأنميشن مباشرةً.
  - واجهة كاملة باللغتين **العربية والإنجليزية**.

## التثبيت | Installation
1. حمّل أحدث ملف `GlassVolume-OneUI-*.apk` من صفحة **[Releases](https://github.com/HAKIM1916/glass-volume-oneui/releases/latest)**.
2. ثبّت التطبيق وفعّل **Glass Volume** داخل **LSPosed** بنطاق **`com.android.systemui` (System UI)** فقط.
3. افتح التطبيق واضغط **إعادة تشغيل SystemUI** (لا تحتاج إعادة تشغيل كاملة للجهاز مع الروت المؤقت).
4. ستتغير الحالة إلى **نشط داخل SystemUI**.

## البناء | Build
```bash
gradle assembleRelease
```
المخرج يكون في: `app/build/outputs/apk/release/app-release.apk`
الإصدار الحالي: **v1.4.1** (`versionCode 141`).

## الترخيص | License
MIT License — open-source standalone project by `HAKIM1916`.
