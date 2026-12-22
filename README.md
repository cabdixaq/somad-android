# SomAd SDK for Android

SomAd Network ads in Android apps: a full-screen **pop-up when the app opens** (Skip after 5 seconds) and an optional banner. What the app shows, how often and on which screens follows the **Ad settings** in the SomAd dashboard, so changing them needs no new release. Android 6 (API 23) and newer.

## 1. Install

```kotlin
// settings.gradle.kts → dependencyResolutionManagement { repositories { … } }
maven { url = uri("https://jitpack.io") }

// app/build.gradle.kts → dependencies { … }
implementation("com.github.cabdixaq:somad-android:v1.0.0")
```

## 2. Your key

```xml
<!-- AndroidManifest.xml, inside <application> -->
<meta-data android:name="so.somad.APP_KEY" android:value="pk_app_…" />
```

That's all: no code. SomAd starts by itself (androidx.startup), fetches the app's ad settings and shows the pop-up when the app opens or comes back after 30 seconds away. Get the key in SomAd → Website & apps. It starts with `pk_app_`, is public and only works with your app's package name. **Never put a secret key (`sk_…`) in an app**: the SDK refuses it.

## Optional

```xml
<so.somad.sdk.SomAdBannerView
    android:id="@+id/somad_banner"
    android:layout_width="match_parent"
    android:layout_height="wrap_content" />
```

```kotlin
findViewById<so.somad.sdk.SomAdBannerView>(R.id.somad_banner).load() // the app's banner ad spot
```

| Manifest meta-data | Meaning |
| --- | --- |
| `so.somad.LANGUAGE` | Two-letter language for ads with language rules, e.g. `so` |
| `so.somad.AUTO_POPUP` = `false` | No automatic app-open pop-up (banners still work) |

- **Screens** ad setting: list activity class names, e.g. `MainActivity`.
- Views count only when at least half of the ad has been on screen for 1 second (2 for video).
- The device is a random install id, never a phone number, ANDROID_ID or advertising id.
- Dependencies: `androidx.startup` only. HTTP and JSON use the Android SDK.

This repository is a copy of `sdks/android` in the SomAd monorepo. JitPack builds each tag (`jitpack.yml`).
