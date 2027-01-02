# Alarm release checks

## Status

The JavaScript suite passes 43 tests. The user reported that one overnight alarm rang at its scheduled time. Broader overnight reliability remains unverified; these results do not establish a delivery guarantee.

## Current backup implementation

The primary alarm uses Android's alarm-clock API. A second alarm-clock request is due 15 seconds later. A pre-wake request can start a short foreground service that holds a bounded CPU wake lock and dispatches a local fallback at the 15-second deadline if the primary has not been delivered. The paths validate the occurrence and deduplicate delivery. Normal delivery or cancellation stops the guard and cancels the backup. Android may defer requests or terminate the process, so the fallbacks cannot guarantee recovery.

On the connected Vivo phone, an initial isolated local guard trial delivered 15,066 ms after the primary deadline. An initial standalone alarm-clock backup trial delivered 15,072 ms after the primary deadline. Battery Saver was enabled and the screen was switched off after scheduling. In a stricter repeat, the screen was confirmed asleep before the deadline. The local guard delivered at 15,057 ms, while the standalone alarm-clock backup remained pending for over two minutes in a further trial. An experimental additional idle-capable backup also missed in isolation and was removed to avoid consuming Android's idle wakeup quota.

A delayed guard-only trial scheduled four minutes ahead. The screen was asleep, Battery Saver was on, and Android reported deep IDLE at a pre-wake check. The guard started about 25 seconds after its requested pre-wake time and delivered 15,071 ms after the primary deadline. The device reported IDLE at later checks as well. These are sampled states from one device, and overnight operation remains unverified. Software speech callbacks do not establish audible volume.

The following observations describe earlier builds and experiments.

### Connected Vivo phone

- Earlier screen-off tests without CPU protection missed with Battery Saver on. A control with Saver off delivered in 54 ms.
- Earlier forced deep-idle tests missed with the original idle-capable backup, with Saver on and off. Android retained past-due wakeup requests. The precise vendor cause remains unproven.
- The current implementation schedules the primary and a 15-second backup using Android's alarm-clock API. The standalone backup still missed in a forced-idle test. The phone was asleep when inspected after the deadline, but its deep state had changed from IDLE to QUICK_DOZE_DELAY.
- With experimental CPU protection enabled, a screen-off Battery Saver test delivered in 70 ms and reported speech started in 1,113 ms. A forced-idle test with the primary canceled delivered through the local protected callback in 70 ms, with speech started in 147 ms. Deep idle had changed to QUICK_DOZE_DELAY after scheduling. This does not demonstrate delivery while remaining in deep IDLE.
- Three subsequent isolated protected trials delivered in 78, 86 and 108 ms. The screen was confirmed asleep at the pre-deadline check in trials 1 and 3, and awake in trial 2. Battery Saver was enabled during the run, but was not verified throughout every trial. An earlier repeated test using the same test ID missed one trial after protection stopped early. The cause was not conclusively established.
- In the final forced-idle attempt, Battery Saver was verified on and the screen was asleep before delivery. The protected callback delivered in 84 ms and speech started in 149 ms. Android refused deep idle and remained in QUICK_DOZE_DELAY, so deep-idle delivery remains unverified.
- Event times are software measurements and do not establish audible volume. An earlier native instrumentation run aborted after an emulator audio crash and provides no passing result.

## Before publishing

1. Sign the release with the production signing key and verify the installed release variant.
2. On dedicated physical devices from multiple manufacturers, grant exact alarm, notification and full-screen access as applicable. Check manufacturer background and auto-start settings.
3. Schedule alarms for the next morning. Leave each device unplugged with the screen off overnight. Test with Battery Saver on and off, with and without protection. Record audible onset and delivery history. Repeat across devices and Android versions.
4. Test reboot restoration, repeating alarms, snooze, multiple simultaneous alarms, missing speech engines and uploaded audio. Test permission revocation and restoration.
5. Resolve missed or late deliveries before release. Short screen-off and forced-idle tests do not establish overnight reliability.

## Debug-only forced idle test

The debug build includes a shell-only receiver. It schedules a test alarm 45 seconds ahead by default. The optional `--el delayMs 240000` sets a longer delay. The `schedule` operation cancels the primary, while `primary` retains all paths. The `guard_only` operation cancels the primary and system backup, and `backup_only` cancels the primary and pre-wake guard. The `hold` operation starts experimental protection, `release` stops it, and `cleanup` removes only the test alarm. Supply a unique `--es testId TEST_FORCED_DOZE_BACKUP_123456` per trial and use the same ID for cleanup. This receiver is absent from release builds.

On a dedicated test device with no upcoming alarms, use `adb shell am broadcast -n com.voiceclock.vc/.AlarmReliabilityTestReceiver --es operation primary` or use `schedule` for the backup. Android may refuse deep idle when an alarm-clock event is close. Check the actual idle state throughout the test.

Use `adb shell dumpsys deviceidle force-idle deep` to enter forced idle and `adb shell dumpsys deviceidle get deep` to inspect it. A plugged-in device may require battery simulation. Inspect the native health log or `shared_prefs/AlarmHealth.xml` with `adb shell run-as com.voiceclock.vc`. Restore with `adb shell dumpsys deviceidle unforce`, `adb shell dumpsys battery reset` if battery simulation was used, and the receiver's `release` and `cleanup` operations. These commands affect device-wide power behavior, so use a dedicated test device.
