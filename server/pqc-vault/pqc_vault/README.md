# PQC Vault — Hybrid Post-Quantum Cryptography Suite

مجموعه کامل، استاندارد و آماده استفاده در محیط عملیاتی (Production) برای رمزنگاری پساکوانتوم ترکیبی، شامل:
- **کتابخانه پایتون قابل نصب (`pqc_vault`)** برای استفاده مستقیم در تمام پروژه‌ها
- **سرویس REST API کامل با FastAPI** (با مستندات تعاملی Swagger، احراز هویت `X-API-Key` و آپلود/دانلود جریانی فایل)
- **کلاینت SDK پایتون (`PQCVaultClient`)** برای اتصال سریع میکروسرویس‌ها به API
- **ابزار خط فرمان (`pqc-vault` CLI)** برای تولید کلید، رمزنگاری فایل و امضای دیجیتال
- **Dockerfile چندمرحله‌ای** با کامپایل خودکار کتابخانه C رسمی `liboqs`
- **تست‌های کامل واحد و یکپارچه‌سازی (`pytest`)**

---

## معماری امنیتی

| لایه | الگوریتم | استاندارد |
| :--- | :--- | :--- |
| تبادل کلید ترکیبی (Hybrid KEM) | `ML-KEM-1024` + `X25519` | NIST FIPS 203 + RFC 7748 |
| ترکیب کلید (KDF Combiner) | `HKDF-SHA3-256` (Transcript-Bound) | NIST SP 800-56C |
| رمزنگاری متقارن (AEAD) | `AES-256-GCM` (پیام + فایل Chunked) | NIST SP 800-38D |
| امضای دیجیتال ترکیبی | `ML-DSA-87` + `Ed25519` | NIST FIPS 204 + RFC 8032 |
| احراز هویت و رمزنگاری هم‌زمان | `seal()` / `open_sealed()` (Sign-then-Encrypt) | مقاوم در برابر بازپخش و جابه‌جایی AAD |
| ذخیره امن کلید خصوصی | `Scrypt` + `AES-256-GCM` | RFC 7914 |

---

## نصب سریع

### روش ۱: نصب مستقیم روی سیستم (پایتون ۳.۱۰ به بالا)
```bash
# نصب هسته + API + کلاینت SDK
pip install -e ".[all]"

# یا فقط هسته رمزنگاری برای استفاده در پروژه‌های دیگر:
pip install -e .
```
*(نکته: برای کامپایل خودکار `liboqs` در نصب محلی، وجود `cmake` و کامپایلر C روی سیستم نیاز است. اگر نمی‌خواهید روی سیستم کامپایل کنید، از روش Docker زیر استفاده کنید.)*

### روش ۲: اجرا با Docker (توصیه‌شده برای API)
```bash
cp .env.example .env
# مقدار PQC_VAULT_API_KEY را در فایل .env تنظیم کنید
docker compose up --build -d
```
پس از اجرا، مستندات تعاملی Swagger API در آدرس زیر در دسترس است:
- `http://127.0.0.1:8000/docs`

---

## استفاده از ابزار خط فرمان (CLI)

```bash
# 1. تولید جفت‌کلید رمزنگاری و ذخیره امن با رمز عبور
pqc-vault keygen --type enc --name alice --out-dir ./keys

# 2. رمزنگاری یک فایل حجیم
pqc-vault encrypt -i report.pdf -o report.pdf.pqc --pub ./keys/alice.pub.json

# 3. رمزگشایی فایل
pqc-vault decrypt -i report.pdf.pqc -o report_restored.pdf --key ./keys/alice.key.json

# 4. تولید کلید امضا، امضای فایل و بررسی اعتبار
pqc-vault keygen --type sign --name signer --out-dir ./keys
pqc-vault sign -i contract.pdf -o contract.sig --key ./keys/signer.key.json
pqc-vault verify -i contract.pdf --sig contract.sig --pub ./keys/signer.pub.json

# 5. اجرای سرور REST API
pqc-vault serve --host 0.0.0.0 --port 8000
```

---

## اندپوینت‌های REST API

در صورت تنظیم متغیر محیطی `PQC_VAULT_API_KEY`، ارسال هدر `X-API-Key` برای تمام مسیرهای `/v1/*` الزامی است.

| متد | مسیر | توضیح |
| :--- | :--- | :--- |
| `GET` | `/health` | وضعیت سرویس و الگوریتم‌های فعال |
| `POST` | `/v1/keys/encryption/generate` | تولید جفت‌کلید `ML-KEM-1024 + X25519` |
| `POST` | `/v1/keys/signing/generate` | تولید جفت‌کلید `ML-DSA-87 + Ed25519` |
| `POST` | `/v1/encrypt` | رمزنگاری پیام (Base64 + AAD اختیاری) |
| `POST` | `/v1/decrypt` | رمزگشایی پیام |
| `POST` | `/v1/sign` | امضای دیجیتال ترکیبی |
| `POST` | `/v1/verify` | بررسی اعتبار امضای ترکیبی |
| `POST` | `/v1/seal` | امضا و رمزنگاری هم‌زمان (Sign-then-Encrypt) |
| `POST` | `/v1/open` | رمزگشایی و تایید امضای فرستنده |
| `POST` | `/v1/files/encrypt` | آپلود و رمزنگاری جریانی فایل |
| `POST` | `/v1/files/decrypt` | آپلود و رمزگشایی جریانی فایل |

---

## اجرای تست‌ها

```bash
pip install -e ".[dev]"
pytest -v
```

---

## نمونه کدها
در پوشه `examples/` سه نمونه کامل قرار داده شده است:
1. `examples/local_usage.py`: استفاده مستقیم از کتابخانه در پروژه‌های پایتون
2. `examples/sign_then_encrypt.py`: ارسال پیام امضاشده و رمزنگاری‌شده (`seal` / `open_sealed`)
3. `examples/api_client_usage.py`: اتصال به سرویس REST API از طریق `PQCVaultClient`

---

## راهنمای ویژه Agentهای هوش مصنوعی (`AGENTS.md`)
برای آشنایی سریع Agentهای کدنویسی (مثل Claude Code، Codex، Cursor و غیره) با معماری، فرمت باینری پروتکل، قوانین امنیتی غیرقابل‌نقض، قرارداد API و راهنمای توسعه، فایل [`AGENTS.md`](./AGENTS.md) در ریشه پروژه قرار داده شده است.
