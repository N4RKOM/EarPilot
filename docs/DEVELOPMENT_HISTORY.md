# EarPilot development history

EarPilot began in July 2026 as **RLME Connect**, an Android app for controlling and diagnosing realme earbuds. Development took place in a private repository. The public repository starts with a snapshot of the Android app shortly before the first release.

## Timeline

Dates use Almaty time (UTC+5). The commit IDs through the package rename refer to the private history.

| Date | Milestone | Record |
| --- | --- | --- |
| 15 July 2026 | The earliest preserved commit already contained 70 Kotlin files, including Bluetooth protocol handling, custom EQ and touch controls. | `711e6cdc` |
| 13 August 2026 | A push that included the July commit triggered the Android checks workflow. | `0b4e1ae4` |
| 6 September 2026 | The app gained more hearing and audio diagnostics. | `bc10e836` |
| 18 October 2026 | Updates addressed Bluetooth timeouts, reconnection, backups and battery estimates. | `8041dcf8` |
| 7 December 2026 | RLME Connect became EarPilot. Scenarios added automatic changes to earbud settings. | `f5f29083`, `060a1cec` |
| 20 December 2026 | The Android package changed from `dev.rlme.connect` to `com.n4r.earpilot`. | `b7816cf8` |
| 20 December 2026 | The Android app was published as open source, followed by the first release. | [Initial commit](https://github.com/N4RKOM/EarPilot/commit/b4b16c988c04eafe4c121fee9b0223db99b98b61) · [EarPilot 1.0.0](https://github.com/N4RKOM/EarPilot/releases/tag/v1.0.0) |

## What the dates establish

The first private commit, `711e6cdc1a593704fe7f01132c03eedcae67fde4`, records 15 July 2026 as both its author and committer date. Git lets authors set these dates, so this is the project's earliest recorded development date.

GitHub recorded the **Android checks** workflow run `31734912033` on 13 August 2026 at 19:15:20 UTC. The push that triggered it pointed to `0b4e1ae4fb74f7d98cfefc573c99058831d8a968`, whose direct parent is the July commit. The checks failed, but the run records that GitHub had received the earlier code by 13 August. Access to the private repository is required to inspect the run and its commit history.

## What you can verify publicly

The [original public README](https://github.com/N4RKOM/EarPilot/blob/b4b16c988c04eafe4c121fee9b0223db99b98b61/README.md#L5) documents the former name, the package change and how to migrate settings from RLME Connect.

The final private snapshot (`e1834d1371e8aae5e297c8594d5ec472dc652b1e`) and the first public commit have the same Git tree ID for `app/`. All 368 files in that directory match. To check the public snapshot, run these commands from a clone of EarPilot that includes its full history.

```sh
first=b4b16c988c04eafe4c121fee9b0223db99b98b61
git rev-parse "$first:app"
git ls-tree -r "$first" app | wc -l
```

The expected tree ID is `6baf1c8ae14f4ff163c0a00fb08f381476d8c478` and the file count is `368`.

Three protocol files also match their July versions after restoring the original package name. Run this in the same shell to reproduce their Git blob IDs from the public source.

```sh
dir=app/src/main/java/com/n4r/earpilot/protocol
for file in CustomEqCodec.kt TlPacket.kt TouchControl.kt; do
  printf '%s  ' "$file"
  git show "$first:$dir/$file" |
    sed 's/com\.n4r\.earpilot/dev.rlme.connect/g' |
    git hash-object --stdin
done
```

| File | Git blob ID recorded in the July snapshot |
| --- | --- |
| `CustomEqCodec.kt` | `b9e1125420167f5c75fb4acfaf40821ce1a3e994` |
| `TlPacket.kt` | `bd94d66b091bb9d2ad8ad49e7bd67a49239d5a04` |
| `TouchControl.kt` | `7c9395898c85961def931d536b2bfa9abfdfc6d4` |

These checks let anyone compare public code with the identifiers recorded here. They cannot independently establish when the private files were written.
