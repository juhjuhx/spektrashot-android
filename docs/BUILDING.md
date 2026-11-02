# Building SpektraShot R6

## Prerequisites
- Windows or Linux
- JDK 17 (Temurin 17.0.20.101-hotspot recommended)
- Android SDK 36, build-tools 36.0.0
- NDK 29.0.14206865
- Gradle 8.13

## Environment
```
set JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-17.0.20.101-hotspot
set ANDROID_HOME=F:\Android\Sdk
set PATH=%JAVA_HOME%\bin;%PATH%
```

## Build Debug APK
```
cd "F:\SpektraShot Android One-Shot MVP"
gradle -p . :app:assembleDebug --no-daemon --stacktrace
```

## Native Build
Native code is compiled via CMake into `app/src/main/cpp/` and packaged as `libspektrafilm_engine.so` for arm64-v8a.

## Run JVM Tests
```
gradle -p . :app:testDebugUnitTest --no-daemon
```

## Lint
```
gradle -p . :app:lintDebug --no-daemon
```

## APK Output
`app/build/outputs/apk/debug/app-debug.apk`
