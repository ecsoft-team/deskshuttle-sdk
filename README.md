# DeskShuttle SDK

Kotlin Multiplatform SDK (Android · iOS · JVM) for [DeskShuttle](https://deskshuttle.com).
Your app hands a long edit to a desktop browser, the user finishes it on a full keyboard and screen,
and the result comes back to the app (and to your server through a signed webhook).

```
app ── create ──▶ DeskShuttle ── share link · email ──▶ desktop browser (edit page)
 ▲                                                          │ save and send back
 └──── watch / awaitResult ◀── completed ◀──────────────────┘
       apply result → ack
```

## Install

```kotlin
// Kotlin Multiplatform
commonMain.dependencies { implementation("com.deskshuttle:sdk:0.1.1") }

// Android only
dependencies { implementation("com.deskshuttle:sdk:0.1.1") }
```

Available on Maven Central. Android minSdk 23. For a Swift-only iOS app, build the XCFramework:
`./gradlew :sdk:assembleDeskShuttleReleaseXCFramework` → `sdk/build/XCFrameworks/release/DeskShuttle.xcframework`.

## Sign-in

**Tokens from your server (apps with accounts, recommended).** Your server calls
`POST /v1/user-tokens` with its secret key (`ds_sk_…`) and hands the returned `ds_ut_…` token to the app.
The secret key never goes inside the app.

```kotlin
val ds = DeskShuttle(DeskShuttleConfig(
    tokens = TokenProvider { refresh -> myApi.deskShuttleToken(forceNew = refresh) },
))
```

**Device sign-up (apps without accounts).** Only the publishable key (`ds_pk_…`) is in the app.

```kotlin
val ds = DeskShuttle(DeskShuttleConfig(device = DeviceAuth("ds_pk_…", AndroidTokenStore(context))))   // Android
val ds = DeskShuttle(DeskShuttleConfig(device = DeviceAuth("ds_pk_…", KeychainTokenStore())))          // iOS
```

## Form, request, result

```kotlin
val storyboard = form(note = t("Edit each panel's line.", "칸마다 대사를 고쳐 주세요.")) {
    text("title", t("Title", "제목"), required = true, max = 40)
    list("panels", fixed = true, itemLabel = t("Panel", "칸")) {
        hidden("pid")
        display("scene", t("Scene", "장면"))
        textarea("line", t("Line", "대사"), required = true, max = 80, lines = 2)
    }
    toggle("publish", t("Publish after drawing", "그린 뒤 바로 올리기"))
}

val task = ds.create(EditRequest(title = "Episode 3", form = storyboard, value = currentValue, target = "episode:3"))
startActivity(task.shareIntent())        // iOS: task.shareText() with UIActivityViewController

ds.watch(task.id, initial = task).collect { t ->
    when (t.status) {
        TaskStatus.COMPLETED -> { apply(t.result!!); ds.ack(t.id) }
        TaskStatus.CANCELLED, TaskStatus.EXPIRED -> showClosed()
        else -> {}
    }
}
```

Every error is a `DeskShuttleException(status, code, message)`; pick the user-facing text from `code`
(`NETWORK`, `AUTH_REQUIRED`, `PLAN_LIMIT`, `FORM_INVALID`, `TASK_CLOSED`, …).

## How the data is protected

- **In transit:** every call is HTTPS (TLS 1.2+). Webhooks to your server are signed with HMAC-SHA256 over `"<t>.<body>"`, and you should reject a signature older than 5 minutes. They go to HTTPS addresses only, never to private or loopback addresses (this is checked again at connect time), and redirects are not followed.
- **The link:** a one-time 256-bit key sits after `#k=`, which browsers never send to a server, so it stays out of server logs and `Referer`. The edit page removes it from the address bar and history once opened. Each route (share link, email) has its own key.
- **The session:** opening the link trades the key for a session key for that request only. It ends after 60 minutes unused, when the request ends, or when the user continues in another window (takeover).
- **At rest:** keys and tokens are stored only as SHA-256 hashes. Form, values, draft, result and metadata, including copies in webhook logs, are erased 7 days after the request ends.
- **The edit page:** strict CSP (no inline script, no framing), `no-referrer`, `no-store`. Values are drawn as text, never as HTML, and the server checks every result against your form.
- **On the device:** the device token is kept in the iOS Keychain (this device only) or, on Android, in app-private storage excluded from backups (0.1.1+).
- **Not end-to-end:** the server reads the content to check the form and deliver the result. Don't put passwords or card numbers in a form.

Details: [deskshuttle.com/developers.html#security](https://deskshuttle.com/developers.html#security)

## Keys and pricing

App keys are issued on request during early access — see the [developer guide](https://deskshuttle.com/developers.html).
Free: 100 edit requests a month per app. DeskShuttle Pro: one payment per app, no monthly limit —
see [pricing](https://deskshuttle.com/pricing.html).

## Tests

```bash
./gradlew :sdk:jvmTest :sdk:iosSimulatorArm64Test
```

## License

The SDK is licensed under the [Apache License 2.0](LICENSE). The DeskShuttle service itself is not open source.
Contact: support@deskshuttle.com
