# ADB device testing on Xiaomi / MIUI

## Compose tests hang after starting

Observed on a Xiaomi M2102K1G running Android 14. The instrumentation runner
reported the first test as started, then stayed idle until Gradle reported:

```text
Instrumentation run failed due to Process crashed.
```

This was not an application crash. MIUI blocked the Compose test host activity:

```text
MIUI Permission Denied Activity
Abort background activity starts from dev.rlme.connect
cmp=dev.rlme.connect/androidx.activity.ComponentActivity
```

The corresponding MIUI application operation was:

```text
MIUIOP(10021): ignore
```

After temporarily setting that operation to `allow`, all four Compose
instrumentation tests passed on the physical device in 16.371 seconds.

## Safe test procedure

The permission must be temporary and restored even when Gradle fails:

```powershell
try {
    adb shell cmd appops set com.n4r.earpilot 10021 allow
    .\gradlew.bat connectedDebugAndroidTest
} finally {
    adb shell cmd appops set com.n4r.earpilot 10021 ignore
}
```

Verify the restored state:

```powershell
adb shell cmd appops get com.n4r.earpilot |
    Select-String 'MIUIOP\(10021\)'
```

Expected result:

```text
MIUIOP(10021): ignore
```

Do not request an additional production permission or leave this operation
enabled merely to support tests. It is a MIUI-specific restriction on the
instrumentation host activity, not a runtime requirement of RLME Connect.

## Developer options

Selecting RLME Connect under **Developer options > Select debug app** is not
required for ADB installation or instrumentation tests. Enabling **Wait for
debugger** without attaching a debugger stalls the test process.

Check the current state:

```powershell
adb shell settings get global debug_app
adb shell settings get global wait_for_debugger
```

Normal non-debugging values are:

```text
null
0
```

Reset both settings when needed:

```powershell
adb shell am clear-debug-app
```

## Post-test cleanup

If APKs were installed manually, remove only the test package and restore the
daily build without clearing application data:

```powershell
adb uninstall com.n4r.earpilot.test
adb install -r app\build\outputs\apk\daily\app-daily.apk
```

Confirm that the application starts, `HeadsetCompanionService` is foreground,
the headset notification contains fresh battery values, and the crash buffer
contains no RLME Connect fatal exception or ANR.
