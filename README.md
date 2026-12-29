<div align="center">
<img src="assets/logo.jpg" alt="VENOM TECH WRLD" width="160">
# 𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑
### WhatsApp Account Status — bot, Mini App, Android app, website and API in one repository
[![Check](https://img.shields.io/badge/CHECK_A_NUMBER-2563EB?style=for-the-badge)](https://check.venomtechwrld.name.ng)
[![Bot](https://img.shields.io/badge/TELEGRAM_BOT-26A5E4?style=for-the-badge&logo=telegram&logoColor=white)](https://t.me/venom_mod_bot)
[![Mini App](https://img.shields.io/badge/MINI_APP-7C3AED?style=for-the-badge&logo=telegram&logoColor=white)](https://t.me/venom_mod_bot/check)
[![App](https://img.shields.io/badge/ANDROID_APP-16A34A?style=for-the-badge&logo=android&logoColor=white)](https://app.venomtechwrld.name.ng)
[![API](https://img.shields.io/badge/BAN_CHECKER_API-0891B2?style=for-the-badge)](https://api.venomtechwrld.name.ng)
</div>

Check a WhatsApp number's account status in seconds — banned, temporarily banned, restricted or active — with history, live stats, favorites and unban notifications, in 21 languages. No WhatsApp password or verification code is ever asked for.

| Surface | Link |
|---|---|
| Website | [check.venomtechwrld.name.ng](https://check.venomtechwrld.name.ng) |
| Telegram bot | [@venom_mod_bot](https://t.me/venom_mod_bot) |
| Mini App | [Open Mini App](https://t.me/venom_mod_bot/check) |
| Android app | [app.venomtechwrld.name.ng](https://app.venomtechwrld.name.ng) · [Download](https://check.venomtechwrld.name.ng/download) |
| Ban Checker API | [api.venomtechwrld.name.ng](https://api.venomtechwrld.name.ng) |
| Channel | [@number_venom](https://t.me/number_venom) |
| Support | [support@venomtechwrld.name.ng](mailto:support@venomtechwrld.name.ng) |
| API contact | [api@venomtechwrld.name.ng](mailto:api@venomtechwrld.name.ng) |
| Privacy | [app.venomtechwrld.name.ng/privacy](https://app.venomtechwrld.name.ng/privacy/) |

## Repository structure
- `bot/` — Telegram bot (TG Cloud serverless modules, tests)
- `mini-app/` — Telegram Mini App readable source + built dist
- `android-app/` — native Android app source (Java), resources, build script
- `website/` — check website, app website, auth/sync Worker
- `api/` — Ban Checker API (docs, health, `/check/status`, free API key)
- `docs/` — product and sync documentation
- `assets/` — logo, bot avatar, screenshots, feature graphic
- `releases/` — release notes and checksums

## Ban Checker API
```bash
curl -X POST https://api.venomtechwrld.name.ng/check/status \
  -H "Authorization: Bearer YOUR_API_KEY" \
  -H "Content-Type: application/json" \
  -d '{"number":"+1234567890"}'
```
Free API key: 100 checks/day. Request access via [api@venomtechwrld.name.ng](mailto:api@venomtechwrld.name.ng).

## Configuration
Secrets are never committed. Copy the `.env.example` placeholders in each part and supply your own bot token, checker backend, API secrets and signing keystore locally.

*VENOM TECH WRLD — building bold ideas into useful tools. Not affiliated with WhatsApp or Meta.*
