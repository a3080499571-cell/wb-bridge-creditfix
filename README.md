# WB Bridge

[![build](https://github.com/lszyk26/wb-bridge/actions/workflows/build.yml/badge.svg)](https://github.com/lszyk26/wb-bridge/actions/workflows/build.yml)

An Android app that bridges your WorkBuddy (China / Global) account to any OpenAI-compatible client.

The app runs a forwarding endpoint bound to the loopback interface on your phone. Point your client's `baseUrl`
at it and you are done. No root, no desktop relay, no client modifications.

Latest version: 0.12.1

This is an unofficial project. It is not affiliated with Tencent or WorkBuddy. Read
[Compliance and disclaimer](#compliance-and-disclaimer) before use.

English | [简体中文](README.zh-CN.md) | [日本語](README.ja.md)

## Contents

- [Features](#features)
- [Requirements](#requirements)
- [Install](#install)
- [Usage](#usage)
- [Client configuration](#client-configuration)
- [Interface overview](#interface-overview)
- [Account JSON format](#account-json-format)
- [Troubleshooting](#troubleshooting)
- [Data and privacy](#data-and-privacy)
- [Known limitations](#known-limitations)
- [Build](#build)
- [Compliance and disclaimer](#compliance-and-disclaimer)
- [License](#license)
- [Donation](#donation)

## Features

- Account import: accepts any JSON structure; tokens are located recursively, no fixed schema required
- Sign-in: official authorization page for both realms, the account is stored when you return
- Multi-account: status (Available / Restricted / Signed out / No credits / Unverified), old or new account label
- Verify on import: every imported account is tested with a real request; the active account switches automatically when it becomes unusable
- Keep-alive: accounts are checked every 30 minutes
- Local endpoint: `/v1/models` and `/v1/chat/completions`; streams are passed through unchanged, non-stream requests are aggregated
- Call log: model, input and output tokens, latency, credits returned by upstream, failure reason, detail view
- Model filter: Pro-only models are hidden for free plans
- Interface: Material 3, six fixed accent colors, optional start on launch, Chinese (default) / English / Japanese

## Requirements

- Android 8.0 (API 26) or later
- The client runs on the same device; the endpoint listens on `127.0.0.1` only
- Network access on first use

## Install

Official downloads:

- <https://dl.0lt.top/wb-bridge.apk> (recommended; the saved file name carries the version)
- <https://github.com/lszyk26/wb-bridge/releases> (mirror, includes older builds)

The signing key is fixed, so a new build installs over the previous one. If Android reports a signature
mismatch, uninstall the old build first.

## Usage

### Step 1: Add an account

Choose one:

1. Import: tap Import, paste JSON or pick a file. Any structure is accepted; see [Account JSON format](#account-json-format).
2. Sign in: tap Sign in, choose China or Global, complete the login in the browser and return to the app.

Imported accounts are verified immediately: connectivity, session validity and plan type are determined at this
point, and the result is shown on the account card.

### Step 2: Select an account

Each card shows four things:

- Status: Available / Restricted / Signed out / No credits / Unverified
- Realm: China / Global
- Account age: old (30 days or more) / new / unknown
- Expiry: remaining days

Tap a card to make it the active account. If the active account is unusable, the app switches to another
usable account automatically.

### Step 3: Start the endpoint

Open the Endpoint tab and turn the switch on. A persistent notification confirms that the endpoint is running.

Enable "Start on launch" in Settings to have the endpoint ready every time the app starts.

### Step 4: Configure the client

Create an OpenAI-compatible provider in your client and fill in two fields:

| Field | Value |
| --- | --- |
| Base URL | `http://127.0.0.1:8765/v1` |
| API key | the `wb-` key shown on the Endpoint tab |

The model list is fetched from upstream and contains only the models your account can use.

### Step 5: Verify

Tap "Test connection" in the client. A model list means the chain works.

You can also verify with curl:

```bash
curl http://127.0.0.1:8765/v1/models \
  -H "Authorization: Bearer wb-your-key"
```

Send a message:

```bash
curl http://127.0.0.1:8765/v1/chat/completions \
  -H "Authorization: Bearer wb-your-key" \
  -H "Content-Type: application/json" \
  -d '{
    "model": "deepseek-v4.1-flash",
    "stream": false,
    "messages": [{"role": "user", "content": "Hello"}]
  }'
```

Python (official openai SDK):

```python
from openai import OpenAI

client = OpenAI(base_url="http://127.0.0.1:8765/v1", api_key="wb-your-key")
resp = client.chat.completions.create(
    model="deepseek-v4.1-flash",
    messages=[{"role": "user", "content": "Hello"}],
)
print(resp.choices[0].message.content)
```

### Step 6: Review the log

Every conversation adds a record to the Records tab: model, input and output tokens, latency, credits returned
by upstream and the account used. Tap a record for full details; failed calls include the complete error message.

## Client configuration

Cherry Studio, ChatBox, NextChat and similar clients are configured the same way:

1. Add a provider and choose OpenAI as the type
2. Base URL: `http://127.0.0.1:8765/v1`
3. API key: the key shown on the Endpoint tab
4. Refresh the model list and pick a model
5. Send a test message

The Base URL must include `/v1`. Some clients append `/v1` themselves; check the actual request path if the
connection test fails.

## Interface overview

- Accounts: account list, status, import, sign-in, active account
- Endpoint: switch, address, key, request counter
- Records: call log and summary
- Settings: language, start on launch, accent color, account export, version

## Account JSON format

No fixed format is required. The whole document is scanned recursively; any token found at any depth becomes
an account.

All of the following import correctly:

```json
{ "version": 1, "accounts": [ { "region": "cn", "nickname": "demo", "accessToken": "eyJhbGciOi..." } ] }
```

```json
[{ "accessToken": "...", "refreshToken": "...", "expiresAt": 1760000000 }]
```

```json
{ "data": { "list": [ { "token": "eyJ...", "domain": "www.workbuddy.ai" } ] } }
{ "cn": ["eyJ..."], "global": ["eyJ..."] }
{ "headers": { "Authorization": "Bearer eyJ..." } }
{ "10086": { "token": "eyJ..." } }
["eyJ...", "eyJ..."]
```

Recognition rules:

- Token field names: `accessToken` / `access_token` / `token` / `authorization` / `auth` / `credential`, case-insensitive, with an optional `Bearer ` prefix
- Raw JWTs, JSON escaped one level, NDJSON, and even a pasted `Authorization` header are recognized
- Realm: the `region` field wins, then `domain` / `baseUrl`, then the realm selected at import time
- Missing `uid` and expiry are read from the JWT payload; for maps like `{"10086": {...}}` the key is used as `uid`
- The same realm and `uid` updates the existing account instead of adding a duplicate

Exported files contain plaintext tokens. Keep them private and never commit them or paste them into chat.

## Troubleshooting

| Symptom | Cause | Fix |
| --- | --- | --- |
| Client reports `401 invalid api key` | Key mismatch | Copy the key from the Endpoint tab again; make sure there are no extra spaces |
| Client reports "Session expired. Sign in again." | Token expired or invalidated | Sign in again on the Accounts tab |
| `403 账号存在异常行为，已被限制使用` | The upstream risk system restricted the account | Cannot be lifted locally; switch accounts or appeal through official channels |
| `402` / "No credits" | The account is out of credits | Switch accounts, wait for the quota to reset, or upgrade the plan |
| `429` / "Too many requests" | Concurrency too high | Lower concurrency or retry later |
| `502` / "Upstream service error" | Upstream failure | Retry later |
| `502` / "Cannot reach upstream" | Network issue or a proxy intercepting traffic | Check the network, disable the proxy and retry |
| Model list is empty | No account selected, account unusable, or upstream changed | Confirm the account status is Available; update the app if it still fails |
| Client cannot connect to `127.0.0.1:8765` | Endpoint stopped, process killed, or port in use | Turn the endpoint on; allow background running in battery settings; restart the device |
| Install fails with "signature mismatch" | Different signing key than the installed build | Uninstall the old build, then install again |
| Credits show `—` in a record | Upstream did not return a credit value | Expected; it does not mean the call was free |
| Account status shows "Unverified" | No successful real request yet | Send a message, or import the account again |
| Streaming reply stops midway | Network switch or upstream timeout | Retry; keep the app in the foreground for long answers |

Suggested order: confirm the account status is Available, then check the client key, then read the error detail
in the record. The record detail contains the complete upstream error message, which is the fastest way to
identify the problem.

## Data and privacy

- Account tokens are stored only in the app's private directory (`filesDir/accounts/`) and are never uploaded
- The endpoint listens on `127.0.0.1` only and validates the `Host` header to block DNS rebinding
- Exported files contain plaintext tokens; handle them accordingly
- `dev-keystore.p12` in this repository is a development signing key with a public password, used only so that
  consecutive builds can install over each other
- Download the APK only from the official addresses listed above

## Known limitations

- Token refresh is not implemented; an expired session requires signing in again
- The endpoint is loopback-only; LAN access is not supported yet
- The app depends on the private WorkBuddy client API; upstream changes may break it
- Background survival depends on the system battery policy; consider whitelisting the app

## Build

Requirements:

- JDK 21
- Android SDK 35
- Gradle 8.9

```bash
gradle :app:assembleDebug
```

Continuous integration: pushing to `main` builds the APK, publishes a release, syncs the download server and
sends a build result email.

## Compliance and disclaimer

- This project only drives the user's own accounts. It does not provide accounts, credits, or any way to bypass payment
- It relies on the private WorkBuddy client API, not an official API, and comes with no stability guarantee
- Use may violate the terms of service; any restriction or ban is at your own risk
- Not affiliated with, endorsed by, or authorized by Tencent or WorkBuddy

## License

MIT. See [LICENSE](./LICENSE).

The protocol layer references and partially ports [xc3qaq/WorkBuddy-Hub-Android](https://github.com/xc3qaq/WorkBuddy-Hub-Android) (MIT).
See [NOTICE](./NOTICE).

## Donation

If this project helps you, you can support further development.

![Donation](https://www.langpan.cn/view.php/8b4fe2a556820ec78123e35a41a964d6.png)
