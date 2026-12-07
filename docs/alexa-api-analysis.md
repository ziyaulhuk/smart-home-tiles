# Alexa Smart Home API Analysis for a Native Android Widget

**Status:** research complete, integration not yet proven against live hardware
**Analysis date:** 2026-12-05
**Target:** Amazon Basics smart dimmer, direct-to-Amazon APIs, Android/Kotlin PoC

---

## 1. Executive summary

A direct integration is technically possible, but it is **not currently a stable or supported integration path**.

What is known to work, based on the freshest open-source implementations:

1. Amazon account login can be performed as an OAuth authorization-code + PKCE flow that mimics the Alexa iOS/Android app. The authorization code is exchanged for an Amazon refresh token and Alexa website session cookies.
2. Smart-home endpoints can be discovered through `POST https://alexa.<marketplace>/nexus/v1/graphql` using the `CustomerSmartHome` query. This returns the modern `amzn1.alexa.endpoint.*` endpoint ID, the legacy `entityId`, display name, device identifiers, and legacy capability metadata.
3. State can be read through the GraphQL `getEndpointFeatures` query. It returns `Power`, `Brightness`, `ColorTemperature`, `Color`, `ToggleState`, etc., each with `timeOfSample` and `timeOfLastChange`.
4. Commands can be issued through the GraphQL `setEndpointFeatures` mutation. For a dimmer, the relevant requests are:
   - `featureName: "power"`, `featureOperationName: "turnOn"` / `"turnOff"`
   - `featureName: "brightness"`, `featureOperationName: "setBrightness"`, `payload: {"brightness": 0..100}`
5. The older `POST /api/phoenix/state` read path appears to still function in at least some accounts, but is deprecated.
6. The older `PUT /api/phoenix/state` command path has been reported to return **HTTP 403** since approximately **2026-11-27** in some regions. The GraphQL `setEndpointFeatures` mutation is the replacement path used by current community integrations.

The main risk is not authentication. The main risk is that Amazon is actively changing the private API surface, throttling it, blocking user agents, and deprecating the Phoenix endpoints. Any working integration must be treated as replaceable and monitored continuously.

**Recommendation:** proceed with the PoC, but do not build the widget UI or promise distribution until the PoC proves, on real hardware:

- login and token refresh,
- endpoint discovery,
- fresh state reads (not a stale cache),
- ON/OFF and brightness via `setEndpointFeatures`,
- state confirmation after a command,
- acceptable reliability over several days.

---

## 2. Sources inspected

| Source | Version / commit | What it contributed |
|---|---|---|
| `Apollon77/alexa-remote` (formerly `alexa-remote2`) | 8.1.1 | Original auth flow, endpoint discovery, Phoenix commands, GraphQL endpoint discovery |
| `Apollon77/alexa-cookie` (`alexa-cookie2`) | 5.0.6 | PKCE login URL, `deviceId`/`frc`/`map-md` generation, WebView-compatible login flow |
| `buddyh/alexa-cli` | current | Minimal Go implementation of register, token refresh, cookie exchange, Phoenix commands |
| `thorsten-gehrig/alexa-remote-control` | current | Historical reference for CSRF and API headers |
| `alandtse/alexa_media_player` | `dev` @ `7eb4c47` (5.24.1) | Current GraphQL Phase 2 integration; `setEndpointFeatures` usage; Phoenix 403 issue reports |
| `keatontaylor/alexapy` | GitLab `master` @ `795f835` (1.40.0) | Freshest and cleanest implementation of GraphQL discovery, `getEndpointFeatures`, `setEndpointFeatures`, CSRF, cookie refresh |

> **Note:** `context7` MCP was not available in this environment, so the library documentation was read directly from the cloned sources instead.

---

## 3. Authentication

### 3.1 Model

The integration must behave like an Amazon device client:

1. Generate a persistent pseudo-device identity (`deviceId`, `deviceSerial`) and PKCE values.
2. Open Amazon's web sign-in page in a WebView with an OAuth authorization request.
3. On success, Amazon redirects to `https://www.<marketplace>/ap/maplanding?openid.oa2.authorization_code=...`.
4. Exchange the authorization code at `POST https://api.<marketplace>/auth/register` for:
   - Amazon access token (bearer),
   - Amazon refresh token,
   - `mac_dms` data,
   - website cookies.
5. Exchange the refresh token for Alexa website cookies at `POST https://www.<marketplace>/ap/exchangetoken/cookies`.
6. Obtain a CSRF token/cookie from an Alexa web page, then call the Alexa website API with the cookies.

This avoids sending the Amazon password to any third party. The password is only entered into Amazon's own page inside the WebView.

### 3.2 Generated identity values

`deviceId` (92 characters):

```
random16 = 16 random bytes
uuid     = uppercase hex(random16)          // 32 chars
deviceId = hex(ascii(uuid))                 // 64 chars
         + "23413249564c5635564d32573831"   // 28 chars, fixed suffix
```

The 28-character suffix is already hex; decoded it is `#A2IVLV5VM2W81`. It must be appended literally, not hex-encoded again. alexapy's `tests/test_deviceid.py` pins the result at 92 characters.

`deviceSerial` = `uuid` (the 32-character uppercase hex string).

`frc` (cookie): base64 of 313 random bytes, `=` padding removed.

`map-md` (cookie): base64 of this JSON, `=` padding removed:

```json
{
  "device_user_dictionary": [],
  "device_registration_data": { "software_version": "1" },
  "app_identifier": {
    "app_version": "2.2.556530.0",
    "bundle_id": "com.amazon.echo"
  }
}
```

`code_verifier` = base64url(32 random bytes), no padding.
`code_challenge` = base64url(SHA-256(ASCII(code_verifier))), no padding.

### 3.3 Login URL

The known-good shape, derived from `alexa-cookie`'s WebView flow:

```
https://www.<marketplace>/ap/signin
  ?openid.return_to=https%3A%2F%2Fwww.<marketplace>%2Fap%2Fmaplanding
  &openid.assoc_handle=amzn_dp_project_dee_ios<handle>
  &openid.identity=http%3A%2F%2Fspecs.openid.net%2Fauth%2F2.0%2Fidentifier_select
  &pageId=amzn_dp_project_dee_ios<handle>
  &accountStatusPolicy=P1
  &openid.claimed_id=http%3A%2F%2Fspecs.openid.net%2Fauth%2F2.0%2Fidentifier_select
  &openid.mode=checkid_setup
  &openid.ns.oa2=http%3A%2F%2Fwww.<marketplace>%2Fap%2Fext%2Foauth%2F2
  &openid.oa2.client_id=device%3A<deviceId>
  &openid.ns.pape=http%3A%2F%2Fspecs.openid.net%2Fextensions%2Fpape%2F1.0
  &openid.oa2.response_type=code
  &openid.ns=http%3A%2F%2Fspecs.openid.net%2Fauth%2F2.0
  &openid.pape.max_auth_age=0
  &openid.oa2.scope=device_auth_access
  &openid.oa2.code_challenge_method=S256
  &openid.oa2.code_challenge=<challenge>
  &language=<locale>
```

`<handle>` is empty for `amazon.com` and `_<tld>` for most others (for example `_de`, `_co_uk`). The PoC uses the marketplace suffix mapping in `AlexaMarketplace`.

Before loading the URL, set the `frc` and `map-md` cookies for `https://www.<marketplace>`. This mirrors the cookie-proxy flow.

On success, capture:

- `openid.oa2.authorization_code` from the `maplanding` URL query,
- optionally `openid.oa2.access_token`,
- all WebView cookies for `www.<marketplace>` and `.<marketplace>`.

### 3.4 Register request

```
POST https://api.<marketplace>/auth/register
Content-Type: application/json
Cookie: <WebView session cookies>
```

Body (values abbreviated):

```json
{
  "requested_extensions": ["device_info", "customer_info"],
  "cookies": {
    "website_cookies": [],
    "domain": ".<marketplace>"
  },
  "registration_data": {
    "domain": "Device",
    "app_version": "2.2.556530.0",
    "device_type": "A2IVLV5VM2W81",
    "device_name": "%FIRST_NAME%'s%DUPE_STRATEGY_1ST%Alexa Home",
    "os_version": "16.6",
    "device_serial": "<uuid>",
    "device_model": "iPhone",
    "app_name": "Alexa Home",
    "software_version": "1"
  },
  "auth_data": {
    "client_id": "<deviceId>",
    "authorization_code": "<code>",
    "code_verifier": "<verifier>",
    "code_algorithm": "SHA-256",
    "client_domain": "DeviceLegacy"
  },
  "user_context_map": { "frc": "<frc>" },
  "requested_token_type": ["bearer", "mac_dms", "website_cookies"]
}
```

Response (only the fields the PoC needs):

```json
{
  "response": {
    "success": {
      "tokens": {
        "bearer": {
          "access_token": "...",
          "refresh_token": "...",
          "expires_in": 3600
        },
        "mac_dms": { "...": "..." },
        "website_cookies": [ ... ]
      },
      "extensions": {
        "device_info": { "device_name": "..." }
      }
    }
  }
}
```

The register call must use the same `deviceId`, `code_verifier`, and `authorization_code` from the login step.

### 3.5 Cookie exchange

```
POST https://www.<marketplace>/ap/exchangetoken/cookies
Content-Type: application/x-www-form-urlencoded
```

Form fields:

```
app_name=Alexa Home
app_version=2.2.556530.0
di.sdk.version=6.12.4
domain=.<marketplace>
source_token=<refresh_token>
package_name=com.amazon.echo
di.hw.version=iPhone
platform=iOS
requested_token_type=auth_cookies
source_token_type=refresh_token
di.os.name=iOS
di.os.version=16.6
current_version=6.12.4
previous_version=6.12.4
```

Response shape:

```json
{
  "response": {
    "tokens": {
      "cookies": {
        ".amazon.com": [
          {
            "Name": "session-id",
            "Value": "...",
            "Path": "/",
            "Secure": true,
            "Expires": 1234567890,
            "HttpOnly": true
          }
        ]
      }
    }
  }
}
```

These cookies authenticate the Alexa website API.

### 3.6 Access-token refresh

```
POST https://api.<marketplace>/auth/token
Content-Type: application/x-www-form-urlencoded
```

Form fields: same client identity fields as the cookie exchange, with:

```
requested_token_type=access_token
source_token_type=refresh_token
source_token=<refresh_token>
```

Response: `{ "access_token": "...", "expires_in": 3600 }`.

### 3.7 CSRF

Alexa website API calls require a CSRF token. It is available as the `csrf` cookie, typically set by requesting a light Alexa web page:

- `GET https://alexa.<marketplace>/api/language`
- fallbacks: `/spa/index.html`, `/api/devices-v2/device?cached=false`, `/templates/oobe/d-device-pick.handlebars`, `/api/strings`

Send it both as the `csrf` cookie and the `csrf` request header.

### 3.8 Session lifetime

- Access token: about 1 hour (`expires_in` from the register/token response).
- Alexa website cookies: roughly 14 days in practice; community libraries proactively refresh around day 4.
- Refresh token: long-lived, but Amazon can invalidate it.
- If cookie-authenticated requests return 401, re-run the cookie exchange with the refresh token. If that fails, force interactive login.

**Never log or persist the account password.** The PoC never sees it. Refresh tokens and cookies are stored with Android Keystore-backed AES-GCM encryption.

---

## 4. Marketplaces and hosts

| Marketplace | Login domain | Alexa web host | Regional API base (fallback) |
|---|---|---|---|
| US | `amazon.com` | `alexa.amazon.com` | `https://na-api-alexa.amazon.com` |
| Canada | `amazon.ca` | `alexa.amazon.ca` | `https://na-api-alexa.amazon.com` |
| Mexico | `amazon.com.mx` | `alexa.amazon.com.mx` | `https://na-api-alexa.amazon.com` |
| Brazil | `amazon.com.br` | `alexa.amazon.com.br` | `https://na-api-alexa.amazon.com` |
| UK | `amazon.co.uk` | `alexa.amazon.co.uk` | `https://eu-api-alexa.amazon.com` |
| Germany | `amazon.de` | `alexa.amazon.de` | `https://eu-api-alexa.amazon.com` |
| France | `amazon.fr` | `alexa.amazon.fr` | `https://eu-api-alexa.amazon.com` |
| Italy | `amazon.it` | `alexa.amazon.it` | `https://eu-api-alexa.amazon.com` |
| Spain | `amazon.es` | `alexa.amazon.es` | `https://eu-api-alexa.amazon.com` |
| India | `amazon.in` | `alexa.amazon.in` | `https://fe-api-alexa.amazon.com` |
| Japan | `amazon.co.jp` | `alexa.amazon.co.jp` | `https://fe-api-alexa.amazon.com` |
| Australia | `amazon.com.au` | `alexa.amazon.com.au` | `https://fe-api-alexa.amazon.com` |
| New Zealand | `amazon.co.nz` | `alexa.amazon.co.nz` | `https://fe-api-alexa.amazon.com` |

`GET https://alexa.<marketplace>/api/endpoints` returns a JSON object containing `websiteApiUrl`, which is the authoritative regional API base. The PoC records it but uses `https://alexa.<marketplace>` for `/nexus/v1/graphql`, matching current libraries.

---

## 5. Request identity

Current community clients send:

```
Cookie: <Alexa website cookies>
csrf: <csrf token>
Accept: application/json
Content-Type: application/json; charset=UTF-8
Origin: https://alexa.<marketplace>
Referer: https://alexa.<marketplace>/spa/index.html
User-Agent: AppleWebKit PitanguiBridge/2.2.785556.0-[HARDWARE=iPhone19_7][SOFTWARE=27.2.1][DEVICE=iPhone]
```

Important: user-agent values are a moving target. In late 2026 Amazon blocked older PitanguiBridge user agents on `/nexus/v1/graphql` (see `openhab/openhab-addons#22394`). The user agent must be kept current and made configurable in the app. The PoC exposes it in diagnostics so it can be changed without a full rewrite.

---

## 6. Device discovery

### 6.1 Primary: GraphQL

```
POST https://alexa.<marketplace>/nexus/v1/graphql
Content-Type: application/json
```

Body:

```json
{
  "query": "query CustomerSmartHome { endpoints(endpointsQueryParams: { paginationParams: { disablePagination: true } }) { items { id friendlyName model { type value { text locale } } dmsIdentifier { deviceType dsn } legacyAppliance { applianceId applianceTypes friendlyName friendlyDescription manufacturerName connectedVia modelName entityId aliases capabilities customerDefinedDeviceType alexaDeviceIdentifierList driverIdentity additionalApplianceDetails } } } }"
}
```

Response path: `data.endpoints.items[]`.

Useful fields for a dimmer:

- `id` — modern endpoint ID (`amzn1.alexa.endpoint...`). **Required for GraphQL state reads and commands.**
- `friendlyName` — name shown in the Alexa app.
- `legacyAppliance.entityId` — legacy entity ID (`amzn1.alexa.entity...`), used by Phoenix fallbacks and some older state calls.
- `legacyAppliance.applianceId` — legacy appliance ID.
- `legacyAppliance.applianceTypes` — e.g. `["LIGHT"]`.
- `legacyAppliance.capabilities` — capability names used to decide whether to show brightness controls.
- `dmsIdentifier.deviceType` / `dsn` — stable hardware identity.
- `model.type` / `model.value.text` — model description.

Amazon may reject the expanded query for some accounts/marketplaces. Current `alexapy` retries with a legacy-only query that omits `id`, `friendlyName`, `model`, and `dmsIdentifier`. The PoC implements the same fallback, but without `id` it cannot use GraphQL commands; it then falls back to Phoenix (if available) and reports the limitation.

### 6.2 Legacy fallback

```
GET https://alexa.<marketplace>/api/phoenix
```

Response contains `networkDetail[].applianceDetails` with `entityId`, `applianceId`, `friendlyName`, `applianceTypes`, `isReachable`. This provides no modern endpoint ID, so it is discovery-only and cannot drive `setEndpointFeatures`.

`GET /api/home` may contain a `favorites` array for the official app's Favorites view. This was **not confirmed** in the inspected sources. The PoC does not depend on it; the widget can use user-selected endpoints instead of Amazon's favorites.

---

## 7. State reads

### 7.1 Primary: `getEndpointFeatures`

```
POST https://alexa.<marketplace>/nexus/v1/graphql
```

```json
{
  "operationName": "getEndpointFeatures",
  "query": "query getEndpointFeatures($endpointIds: [String]!) { listEndpoints(listEndpointsInput: { latencyTolerance: LOW, endpointIds: $endpointIds, includeHouseholdDevices: true }) { endpoints { endpointId: id features { name instance properties { __typename ... on Power { powerStateValue timeOfSample timeOfLastChange } ... on Brightness { brightnessStateValue timeOfSample timeOfLastChange } ... on ColorTemperature { colorTemperatureInKelvinStateValue timeOfSample timeOfLastChange } ... on Color { colorStateValue { hue saturation brightness } timeOfSample timeOfLastChange } ... on ToggleState { toggleStateValue timeOfSample timeOfLastChange } ... on RangeValue { rangeValue { value } timeOfSample timeOfLastChange } ... on TemperatureSensor { value { value scale } timeOfSample timeOfLastChange } ... on DetectionState { detectionStateValue timeOfSample timeOfLastChange } } } } }",
  "variables": { "endpointIds": ["amzn1.alexa.endpoint..."] }
}
```

Response:

```json
{
  "data": {
    "listEndpoints": {
      "endpoints": [
        {
          "endpointId": "amzn1.alexa.endpoint...",
          "features": [
            {
              "name": "power",
              "properties": [
                {
                  "__typename": "Power",
                  "powerStateValue": "ON",
                  "timeOfSample": "2026-12-05T12:34:56.789Z",
                  "timeOfLastChange": "2026-12-05T12:34:50.000Z"
                }
              ]
            }
          ]
        }
      ]
    }
  },
  "errors": []
}
```

`latencyTolerance: LOW` asks for a low-latency read. There is no documented `cached=false` flag for this query. **Freshness must be measured, not assumed.** `timeOfSample` indicates when Amazon sampled the device. If it does not advance between reads after a physical switch change, the value is cached.

### 7.2 Legacy: Phoenix state read

```
POST https://alexa.<marketplace>/api/phoenix/state
```

```json
{
  "stateRequests": [
    { "entityId": "amzn1.alexa.entity...", "entityType": "ENTITY" }
  ]
}
```

Response contains `deviceStates[]` and `errors[]`. Current `alexapy` still supports this path, but Phoenix is being retired and its command side is already failing for some accounts.

### 7.3 Freshness experiment (must be done on hardware)

For one real dimmer:

1. Read state via GraphQL, record `powerStateValue`, `timeOfSample`, `timeOfLastChange`, and wall-clock time.
2. Change the device from the physical switch or the official Alexa app.
3. Read again immediately, then at +2 s, +5 s, +15 s, +30 s.
4. Record when the new value appears and whether `timeOfSample` changes.
5. Repeat with:
   - only the official app,
   - only the physical switch,
   - the PoC's own command followed by confirmation reads.

Acceptance for a widget: a state read taken when the widget refreshes should reflect a change made at least ~5 seconds earlier, with `timeOfSample` advancing. If reads are persistently stale, the widget cannot claim real-time state and must show "last updated" plus a manual refresh.

---

## 8. Commands

### 8.1 Primary: `setEndpointFeatures`

```
POST https://alexa.<marketplace>/nexus/v1/graphql
```

Power:

```json
{
  "operationName": "setEndpointFeatures",
  "query": "mutation setEndpointFeatures($setEndpointFeaturesInput: SetEndpointFeaturesInput!) { setEndpointFeatures(setEndpointFeaturesInput: $setEndpointFeaturesInput) { featureControlResponses { endpointId featureName instance featureOperationName code } errors { code message } } }",
  "variables": {
    "setEndpointFeaturesInput": {
      "featureControlRequests": [
        {
          "endpointId": "amzn1.alexa.endpoint...",
          "featureName": "power",
          "featureOperationName": "turnOn"
        }
      ]
    }
  }
}
```

Brightness (can be sent in the same mutation as power, or separately):

```json
{
  "endpointId": "amzn1.alexa.endpoint...",
  "featureName": "brightness",
  "featureOperationName": "setBrightness",
  "payload": { "brightness": 60 }
}
```

Response:

```json
{
  "data": {
    "setEndpointFeatures": {
      "featureControlResponses": [
        {
          "endpointId": "amzn1.alexa.endpoint...",
          "featureName": "power",
          "featureOperationName": "turnOn",
          "code": "SUCCESS"
        }
      ],
      "errors": []
    }
  },
  "errors": []
}
```

Rules:

- An HTTP 200 can still contain GraphQL `errors` or per-operation failure codes.
- Treat the command as accepted only when each requested operation has exactly one matching response with `code == "SUCCESS"`.
- Do not update the UI optimistically. Show "sending", then read state again and display the confirmed value.
- Partial application is possible. Reconcile with a state read.

### 8.2 Legacy: Phoenix command (diagnostic only)

```
PUT https://alexa.<marketplace>/api/phoenix/state
```

```json
{
  "controlRequests": [
    {
      "entityId": "amzn1.alexa.entity...",
      "entityType": "APPLIANCE",
      "parameters": { "action": "turnOn" }
    }
  ]
}
```

Brightness:

```json
{ "action": "setBrightness", "brightness": 60 }
```

As of late 2026, this path reportedly returns `403 Forbidden` for some accounts/regions. The PoC keeps it only as a diagnostic toggle and does not depend on it.

---

## 9. Current API risk register

| Risk | Evidence | Impact | Mitigation |
|---|---|---|---|
| Phoenix command endpoint blocked | `alandtse/alexa_media_player#3762` reports `PUT /api/phoenix/state` 403 since 2026-11-27 | ON/OFF fails if the app relies on Phoenix | Use GraphQL `setEndpointFeatures`; keep Phoenix only as a diagnostic fallback |
| User-agent blocking | `openhab/openhab-addons#22394` reports blocks on `/nexus/v1/graphql` for older user agents | All GraphQL calls fail with 403 | Keep UA current; make it a runtime setting; surface raw errors |
| GraphQL throttling | `TOO_MANY_REQUESTS` error codes observed by current clients | Widget refresh storms get rate-limited | Batch reads, back off, cache briefly, refresh at a sane interval |
| Private/undocumented API | All endpoints are reverse-engineered | Any release can break the app | Isolate transport behind an interface; remote-configurable endpoints; graceful degradation |
| Expanded query rejected | `alexapy` keeps a legacy-query fallback | Missing endpoint IDs disable GraphQL control | Detect and report; do not silently mis-map devices |
| Auth page changes (captcha/2FA/WebView block) | Amazon sign-in is a web page | Login can fail or need manual interaction | Interactive WebView, clear error messages, re-login flow |
| Cookie expiry | ~14 days typical | Background widget stops updating | Token/cookie refresh; WorkManager health check; prompt re-login |
| Multiple devices share a name | Discovery names are user-editable | Wrong device controlled | Key by endpoint ID, show model/room, require explicit selection |
| Capability differences | Not all dimmers expose brightness/color | UI sends unsupported operations | Derive controls from discovery capabilities and actual feature states |
| Legal/policy | Amazon ToS, trademark, Play Store policy | Distribution may be rejected | Independent branding; separate legal review before publishing; do not claim official support |

---

## 10. PoC scope

The PoC is a single Android app module with:

- Marketplace selection and an embedded WebView login.
- PKCE generation and `deviceId`/`frc`/`map-md` generation.
- `/auth/register`, token refresh, `/ap/exchangetoken/cookies`.
- CSRF acquisition.
- GraphQL endpoint discovery with the legacy-query fallback.
- Device list with capability-derived controls.
- Power ON/OFF and brightness via `setEndpointFeatures`.
- State reads via `getEndpointFeatures`, plus a Phoenix read comparison.
- Explicit command → confirmation flow with no optimistic state.
- Raw request/response diagnostics with secrets redacted.
- Keystore-encrypted session persistence.

Out of scope for the PoC: Glance widget, Room cache, WorkManager background refresh, multi-account support, favorites import, release signing, Play Store packaging.

---

## 11. Go/no-go criteria

Proceed to the widget only if all of the following hold on a real Amazon Basics dimmer:

1. Login succeeds without an on-device proxy or external service.
2. Token refresh works after the access token expires.
3. Discovery returns a stable `amzn1.alexa.endpoint.*` ID for the dimmer.
4. `getEndpointFeatures` returns power and brightness with advancing timestamps.
5. `setEndpointFeatures` returns `SUCCESS` for ON, OFF, and brightness.
6. A confirmation read reflects each command, and the UI never shows a state that was not read back.
7. External changes (official app / physical switch) appear within the chosen widget refresh interval.
8. The integration survives at least several days without a 403/429 storm, or failures are detected and surfaced clearly.

If (4) or (7) fails, a "real-time" widget is not honest; the design must fall back to a manual refresh plus explicit "last updated" timestamps. If (5) fails broadly, the direct-API approach is not viable at this time.

---

## 12. Legal and distribution note

This is an independent, unofficial integration. It must not use Amazon/Alexa branding in a way that implies endorsement, and it must not ship Amazon credentials or session tokens to any server. Public distribution requires a separate review of:

- Amazon's Conditions of Use and any applicable API terms,
- anti-circumvention / reverse-engineering rules in the target jurisdictions,
- trademark and trade-dress rules,
- Google Play's policies on impersonation, permissions, and sensitive data.

No Play Store approval is promised or implied.
