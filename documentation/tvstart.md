# Run Lite TV on the Android TV emulator (Ubuntu)

The project includes the `LiteTV_API28_TV_1080p_1GB` Android TV virtual device.
The commands below assume the Android SDK is at `$HOME/Android/Sdk`; set
`ANDROID_HOME` to your SDK directory if it is installed elsewhere.

## 1. Start the emulator

From the project directory, run this in a terminal and leave it open:

```bash
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export PATH="$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$PATH"

emulator -avd LiteTV_API28_TV_1080p_1GB -no-snapshot-load -gpu host
```

If the emulator is already open, skip this step.

## 2. Install and launch Lite TV

In a second terminal, from the project directory:

```bash
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export PATH="$ANDROID_HOME/platform-tools:$PATH"

adb wait-for-device
until [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ]; do
  sleep 2
done

./gradlew :app:installDebug
adb shell am start -n com.litetv.app.debug/com.litetv.app.MainActivity
```

The Android TV home screen and app support keyboard arrow keys and Enter for
remote-control navigation. To shut down the emulator, run `adb emu kill`.
