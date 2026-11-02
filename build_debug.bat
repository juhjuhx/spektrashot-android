@echo off
set "JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-17.0.20.101-hotspot"
set "PATH=%JAVA_HOME%\bin;%PATH%"
set "ANDROID_HOME=F:\\Android\\Sdk"
call "F:\\tools\\gradle-8.13\\bin\\gradle.bat" -p "F:\\SpektraShot Android One-Shot MVP" :app:assembleDebug --no-daemon --stacktrace
