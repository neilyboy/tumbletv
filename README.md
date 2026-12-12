# TumbleTV

TumbleTV is a standalone IPTV player for Android TV and Google TV. It doesn't include channels; connect your own ChanMesh, Xtream Codes, or M3U source.

- Browse live channels in Classic, River, or Surf guides. Press OK to preview, OK again for fullscreen, Back to return to the guide, or hold Back to return fullscreen.
- Hold OK on a programme for available actions, including reminders, recording, or catch-up on supported feeds.
- Follow the source playlist's category order by default. Settings → **Sports category order** can promote sports only while games are live or always.
- Watch multiple channels with multiview, browse Movies & Series from supported providers, and customize the guide for each profile.
- Use catch-up, server recording, or source-quality controls only when your configured playlist/DVR service supports those optional integrations.

## Connect a source

Open TumbleTV and choose **Xtream Codes login** or **M3U playlist**. For ChanMesh, use the TV's device login rather than the server admin credentials. Use Xtream Codes for Movies & Series. With an M3U source, add its XMLTV URL separately if your provider supplies one.

## Build

Use JDK 17 and Android SDK Platform 34. Set `ANDROID_HOME` or set `sdk.dir` in your untracked `local.properties`.

```sh
./gradlew :livetv:testDebugUnitTest :livetv:assembleRelease
```

The APK is built under `livetv/build/outputs/apk/release/`. TumbleTV retains the package ID `tv.vanilla.live`; upgrades of existing installs must be signed with the same key. For a custom release key, create an untracked `keystore.properties` with `storeFile`, `storePassword`, `keyAlias`, and `keyPassword`. Without it, the build uses the local debug signing key.

## Releases

Tagged releases are built by `.github/workflows/release.yml` and signed with the maintainer-held release key stored in GitHub Actions secrets. Always use the same signing key for future releases: Android refuses to upgrade an existing install signed by another key, and changing keys requires uninstalling the app first.

The [TV banner](livetv/src/main/res/drawable-xhdpi/banner.png) and [launcher icon](livetv/src/main/res/mipmap-xxxhdpi/ic_launcher.png) use the supplied TumbleTV artwork.
