# Calendar Vault

یک وب‌اپلیکیشن تقویم و برنامه‌ریزی **Local-First** و **Zero-Knowledge (رمزنگاری سرتاسری با کلید اختصاصی کاربر)** که به‌عنوان عضو سوم اکوسیستم شخصی شما طراحی شده تا در آینده بدون نیاز به بازنویسی به ریپوهای **MEMOIR** و **Drive** متصل شود.

## ویژگی‌های پیاده‌سازی‌شده

- **معماری Zero-Knowledge واقعی (Web Crypto API، صفر وابستگی خارجی):**
  - مشتق‌سازی کلید ریشه (`Master Key`) با `PBKDF2-SHA256` (۶۰۰٬۰۰۰ دور) همراه با اینترفیس `MasterKdfProvider` برای جایگزینی مستقیم با **Argon2id** پروژه `MEMOIR`.
  - جداسازی دامنه (**HKDF-SHA256 Domain Separation**) برای تولید کلیدهای مستقل:
    - `ecosystem:calendar:data:v1` (رمزنگاری رویدادها و تسک‌ها)
    - `ecosystem:drive:sync:v1` (رمزنگاری مانیفست و تولید شناسه‌های کور HMAC-SHA256 روی Drive)
    - `ecosystem:memoir:bridge:v1` (کلید پل ارتباطی با MEMOIR)
    - `ecosystem:vault:verifier:v1` (تأیید صحت رمز بدون لو دادن کلید)
  - رمزنگاری **AES-256-GCM** با IV تصادفی ۹۶ بیتی و **AAD** (`v|namespace|id`) برای جلوگیری از دستکاری یا جابه‌جایی بسته‌ها روی سرور.
- **ذخیره محلی کاملاً رمزنگاری‌شده (`IndexedDB`):** حتی در مرورگر کاربر فقط `EncryptedEnvelope` ذخیره می‌شود و کلیدها صرفاً در RAM نگهداری می‌شوند.
- **موتور سینک با `Drive`:** پشتیبانی از Blinding نام فایل‌ها (`cal/<hmac>.enc`)، قفل خوش‌بینانه (`ETag` / `If-Match`)، حذف امن با Tombstone (`deletedAt`) و حل تعارض قطعی (Deterministic LWW).
- **پشتیبانی دوگانه از تقویم شمسی (جلالی) و میلادی:** الگوریتم دقیق بومی بدون کتابخانه خارجی، تغییر خودکار RTL/LTR، و ذخیره تمام داده‌ها به صورت استاندارد ISO-8601 / `DayKey (YYYY-MM-DD)`.
- **نماهای کامل تقویم و برنامه‌ریزی:** نمای ماهانه، هفتگی، فهرست (Agenda)، رویدادهای تکرارشونده (`DAILY`, `WEEKLY`, `MONTHLY`, `YEARLY`)، مدیریت تسک‌ها با اولویت، جستجوی رمزگشایی‌شده سمت کلاینت، و خروجی/ورودی پشتیبان رمزنگاری‌شده (`.zkcal.json`).
- **آماده اتصال به `Drive` و `MEMOIR`:** شامل آداپتورهای تستی (`LocalMockDriveAdapter` و `LocalMockMemoirAdapter`) به همراه قالب آماده HTTP برای اتصال به سرورهای واقعی (`HttpDriveAdapter` و `HttpMemoirAdapter`).

## اجرا

```bash
npm install
npm run dev
```

برنامه روی `http://localhost:5174` اجرا می‌شود. برای بررسی تایپ‌ها و بیلد نهایی:

```bash
npm run build
```

## نحوه اتصال به ریپوهای `Drive` و `MEMOIR` در آینده

1. **اتصال به Drive:** در فایل `src/bootstrap.ts` کافی است `LocalMockDriveAdapter` را با `HttpDriveAdapter` (موجود در `src/adapters/httpDriveAdapter.ts`) جایگزین کنید و آدرس API و توکن احراز هویت `jklqw/Drive` را بدهید.
2. **اتصال به MEMOIR:** در `src/bootstrap.ts` آداپتور `HttpMemoirAdapter` را فعال کنید و در صورت استفاده از Argon2id در `MEMOIR`، یک پیاده‌سازی از `MasterKdfProvider` (در `src/core/crypto/engine.ts`) به `VaultCryptoEngine` تزریق کنید تا هر دو اپلیکیشن از یک کلید ریشه واحد استفاده کنند.

جزئیات کامل پروتکل رمزنگاری و سینک در فایل `ARCHITECTURE.md` مستند شده است.
