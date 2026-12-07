# microG Cast Fix

An Xposed module (LSPosed / Vector) that stops microG (ReVanced GmsCore,
`app.revanced.android.gms`) from crashing with a "keeps stopping" dialog while
it looks for Cast devices.

## The crash

```
java.util.ConcurrentModificationException
    at java.util.HashMap$HashIterator.nextNode(HashMap.java:1604)
    at java.util.HashMap$ValueIterator.next(HashMap.java:1632)
    at org.microg.gms.cast.CastMediaRouteProvider.publishRoutes(CastMediaRouteProvider.java:329)
```

When an app such as YouTube looks for Cast targets, microG's
`CastMediaRouteProvider` runs network service discovery (NSD) for
`_googlecast._tcp`. NSD's resolve and lost callbacks add and remove devices in
two plain `HashMap`s on a background thread. At the same time `publishRoutes()`
iterates those devices on the main thread. If a device appears or disappears
during that iteration, the app crashes.

The more Cast devices and speaker groups on the network, and the more often
they sleep and wake up, the more often this happens. The code is the same in
upstream microG and ReVanced GmsCore, so updating microG doesn't fix it.

## What the module does

It runs only in `app.revanced.android.gms`. When the provider is created, it
replaces both maps (`castDevices`, `serviceCastIds`) with `ConcurrentHashMap`s.
Their iterators never throw, and every other use in the class behaves the same.
Casting is unaffected.

It hooks both the `CastMediaRouteProvider` constructor and the service method
that creates it (`CastMediaRouteProviderService.onCreateMediaRouteProvider`),
which it also deoptimizes. The constructor is small, and in microG's
ahead-of-time compiled code it is inlined into that method, so a constructor
hook alone never runs.

The LSPosed log shows `made Cast device maps thread-safe` each time the provider
is created.

## Requirements

Root with Zygisk and an Xposed framework that supports the modern
**libxposed API 101+** (LSPosed 2.x, Vector 2.1+). The hook depends on
microG's original class and field names, which ReVanced GmsCore keeps
(checked on 7.0.0).

## Install

1. Install `microg-cast-fix.apk` (and in the clone/work profile if microG runs
   there).
2. Enable it in LSPosed Manager. The scope (`app.revanced.android.gms`) is set
   by the module.
3. Force-stop microG, or reboot.

## Build

Requires the Android SDK (build-tools 37 and platform 36) and a JDK:

```sh
./build.sh
```

The first build downloads the libxposed API AAR (checked by SHA-256) and
creates `signing.keystore`. Keep that keystore so updates install in place.

## License

Copyright (C) 2026 Henry Tryban

microG Cast Fix is free software: you can redistribute it and/or modify it under the terms of the
[GNU General Public License, version 3](LICENSE). Anyone who shares this module or a version of it
must share its full source under the same license. Versions before this license change (commit
`3f5ca69` and earlier) were released under the MIT License.

### Name

The license covers the code, not the microG Cast Fix name. Use it only to refer to this module or
in unmodified builds of it. If you publish a modified version, give it a different name and
application ID so it isn't mistaken for this module.
