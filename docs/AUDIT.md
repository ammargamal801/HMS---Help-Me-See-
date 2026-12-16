# HMS polish audit

Baseline `0780843` on `main`, reviewed 13 December 2026. References point to baseline lines. This is a static review. Device observations are listed separately.

## Accessibility

| Source | Severity | Finding and planned fix |
| --- | --- | --- |
| `LoginActivity.java:36`, `SignUpActivity.java:48` | High | Fixed pixel spacing and a non-scrolling form risk clipping at large font sizes. Fields lack autofill hints and password visibility. Use scrollable UiKit forms, stable field IDs, visible labels, and a password toggle. |
| `LoginActivity.java:131`, `SignUpActivity.java:129` | High | Raw service errors and silent validation produce inconsistent or sensitive feedback. Use short, spoken messages and focus the first invalid field. |
| `HomeActivity.java:29`, `FacesActivity.java:28`, `SettingsActivity.java:26`, `CaregiverActivity.java:96`, `UserCaregiversActivity.java:267` | Medium | Screen titles are present in the view hierarchy but guidance is inconsistently spoken. Add entry instructions and speak actionable failures. |
| `MainActivity.java:176`, `FindItemActivity.java:138`, `WhoIsThisActivity.java:119`, `activity_read_text.xml:22`, `activity_money.xml:96` | High | Fixed or weighted camera areas leave limited room for controls on small screens at maximum text size. Make controls and readable results scrollable and hide decorative preview surfaces from accessibility. |
| `MainActivity.java:476`, `FindItemActivity.java:394`, `activity_read_text.xml:59`, `activity_money.xml:104` | Medium | Camera buttons use differing minimum heights and lack consistent tactile feedback. Use a 72 dp minimum, preserve the 96 dp SOS target, and add action and detection feedback. |
| `ReadTextActivity.java:273`, `MoneyActivity.java:221` | Medium | Model and result changes need consistent live announcements and headings. Set heading semantics and use polite live regions for results. |
| `VoiceControl.java:166`, `VoiceControl.java:226`, `activity_read_text.xml:100` | Medium | The visible “Stop” control takes precedence over the voice command. Rename the control “Stop reading,” preserve “close,” and refresh vocabulary after a dynamic label or visibility change. |
| `VoiceControl.java:201`, `CaregiverActivity.java:509` | Medium | Voice matching depends on visible, enabled controls. Check scrolling, dynamic labels, Back and Home, and exceptions for signed-out screens and caregiver accounts. |
| `CaregiverActivity.java:110`, `CaregiverActivity.java:347`, `UserCaregiversActivity.java:115` | Medium | Errors and state changes can be visible only. Add spoken error handling and targeted live status feedback while avoiding repetitive location updates. |

## Security

| Source | Severity | Finding and planned fix |
| --- | --- | --- |
| Root, `FirestorePaths.java:10`, `PairingRepository.java:110`, `CaregiverMonitor.java:77`, `SignUpActivity.java:261` | High | The repository lacks deployable rules. Add deny-by-default rules compatible with existing document paths and queries. Restrict role and link-code changes, require owner approval for caregiver access, and make alerts create-only. Deployment state is unknown. |
| `PairingRepository.java:86`, `PairingRepository.java:225` | Medium | A successful pairing request reveals whether a short code exists. Owner approval is required before location or alerts can be read. The existing relation omits the request ID, so rules cannot require a specific request document on relation creation without a schema change. Restrict relationship writes to the monitored user and document both limitations. |
| `CaregiverMonitor.java:77`, `SignUpActivity.java:258` | Medium | Caregiver name lookup reads the complete paired-user profile, including its link code. Firestore rules authorize reads of whole documents. Preserve the current schema and restrict this read to active caregivers. |
| `AndroidManifest.xml:8`, `FaceStore.java:30`, `SosNotifier.java:55` | High | Make cleartext blocking explicit. Retain `allowBackup=false` and exclude face data from device transfer on supported Android versions. Hide caregiver alert detail on locked screens. Saved face names and embeddings are app-private and local. |
| `ReadTextActivity.java:217`, `VoiceControl.java:161`, `FaceStore.java:107`, `SosManager.java:136` | High | OCR output, microphone transcripts, and raw exception messages can enter Logcat. Remove sensitive payloads and use error categories or fixed messages. |
| `UserLocationSharer.java:146`, `VoiceControl.java:110`, `CaregiverActivity.java:369`, camera activities | Medium | Some permission prompts lack spoken rationale or denial feedback. Ask in the relevant feature and speak purpose and denial. |
| `.gitignore:6`, history `e9a4984`, `84f0421` | High | Firebase config is ignored and was absent from the tracked config and signing-file path history checked. The original currency training notebook exposed a Roboflow credential (removed from current source in `84f0421`). Saved execution output also retained the credential on baseline main. Clear the affected output and record redacted history locations. Leave Git history intact. |

## Bugs

| Source | Severity | Finding and planned fix |
| --- | --- | --- |
| `SosManager.java:55`, `Speaker.java:38`, `CaregiverMonitor.java:111`, `SosNotifier.java:98` | High | SOS logging starts after initial speech is queued and cannot distinguish TTS playback, write acknowledgment, snapshot delivery, or notification posting. Instrument stages with `HMS SOS` before proposing a latency fix. Keep the genuine server-acknowledgment gate. |
| `SosManager.java:51`, `SosManager.java:118` | High | After a write is queued offline, its eventual completion can clear the busy state and use the start time of a newer request. Keep timing and completion ownership per request. |
| `CaregiverMonitor.java:113`, `CaregiverMonitor.java:129` | High | A cached initial alert snapshot may not get a server confirmation event when only metadata changes. Listen for metadata changes so the listener can finish initial seeding. Preserve the suppression of old alerts on initial subscription. |
| `CameraFeed.java:156`, `ReadTextActivity.java:92`, `MoneyActivity.java:101`, `WhoIsThisActivity.java:132` | Medium | No torch controls. CameraX-backed screens can use camera controls and torch state. Around Me and Find My Item use a dedicated Camera2 feed, so CameraX torch requires migrating that feed or using its active Camera2 session. Validate the latter against the no-regression requirement before changing capture. |
| `WhoIsThisActivity.java:132`, `AddPersonActivity.java:221` | Medium | Face screens lack a lens switch. Use CameraX camera selection and guard in-progress enrollment from lens changes. |

## Code

| Source | Severity | Finding and planned fix |
| --- | --- | --- |
| `src/main/res/raw/`, `generate-english-speech.py` | Low | No Android raw-audio resource, dynamic lookup, or playback references were found. Remove obsolete WAVs and assess the obsolete generator separately from model assets. |
| `MainActivity.java:438`, `FindItemActivity.java:414`, `CameraFeed.java:299` | Medium | Feed analysis and ONNX shutdown use different workers. Review ownership and ensure the shared detector is closed after in-flight inference. |
| `AddPersonActivity.java:383`, `WhoIsThisActivity.java:285`, `MoneyActivity.java:299`, `ReadTextActivity.java:353` | Medium | Camera clients, background work, and ML callbacks have different lifetimes. Review in-flight work and late UI callbacks. Preserve CameraX lifecycle binding, frame ownership, and offline models. |
| `gradle/wrapper/gradle-wrapper.properties:1`, `build-apk.ps1:50` | Medium | Wrapper properties exist without tracked launchers or JAR. The older standalone PowerShell builder lacks the current app's library classpath. Find a usable Gradle 8.14.3 and Android SDK, and report any missing prerequisites. |

### SOS baseline and test limits

The owner reported about five seconds to perceived completion and one earlier trace with 39 ms for location and 537 ms to save. That trace does not establish TTS playback time, listener delivery, or a reproducible cause. Sender audio and receiver alert delivery require an instrumented run on two phones. Device logs should contain only stage names and durations.

Platform references for the implementation are [CameraX torch controls](https://developer.android.com/media/camera/camerax/configuration), [TTS progress callbacks](https://developer.android.com/reference/android/speech/tts/UtteranceProgressListener), and [Firestore rule conditions](https://firebase.google.com/docs/firestore/security/rules-conditions).

### Redacted history findings

- High severity. The currency training notebook introduced a Roboflow credential in `e9a4984`, source cell 26 (blob `c48646af0ebf`, line 570). Saved output in cell 23 also contained the same credential. Commit `84f0421` replaced the source literal with a Colab secret lookup, with two copies in saved output still present in blob `49c7bb0d5f73` at line 450 on baseline main. The polish branch clears only that output block. Treat the historical credential as exposed and revoke it in Roboflow.
- The history scan matched 54 distinct email strings in the ONNX Runtime third-party notices, including at lines 161, 176, 1737–1778, 1824, 3276, 4041, 4276, and 6005 in the original revision. The notices were retained. Git metadata contains 11 distinct author or committer email strings. This report omits the values.
- The pattern scan covered 169 historical text blobs in Java, XML, notebooks, configuration, and documentation. It detected no phone-number candidates. Tracked path history was also checked for Firebase config, common key containers, and environment files. Pattern-based scanning has gaps, including unrecognized credential formats and values embedded in binary files.

### Firestore and Android privacy notes

The rules keep the existing document paths. A caregiver can read a profile and its location or alerts only through an active relationship written by the monitored user. Profile role and code are immutable after creation, and a user account and its unique code are created atomically. The caregiver's link list requires a collection-group single-field index on `caregivers.caregiverUid`. Existing alert readers use an equality filter on `alerts.userUid`. Every SOS alert write requires the signed-in user's own UID, valid coordinate ranges, and a server timestamp. Alert updates and deletions are denied to clients.

The six-digit pairing code continues to serve as a request-routing code. Valid codes can be inferred from request success. Requests alone grant no read access. Existing Firestore records should be checked in staging before deployment. A caregiver can receive the full user profile when requesting a paired user's name because the profile fields share one Firestore document.

Android backup remains disabled because face embeddings and names are stored locally in app-private files. Android 12 and newer also receive explicit face database exclusions for cloud backup and device transfer. The main manifest opts out of cleartext connections and only the launcher activity is exported. Notifications carry a private lock-screen visibility setting.

### Findings from Android lint

| Source | Severity | Finding and disposition |
| --- | --- | --- |
| `AddPersonActivity.java`, `WhoIsThisActivity.java` | Medium | Lint requires the CameraX image-access opt-in. The analyzer methods now opt in at the access point and keep ownership of each frame until ML Kit completes. |
| `VoiceControl.java:33` | Medium | Lint identified an application-wide controller holding an activity. Its current activity and dialog are now weak references, and the set of started screens is weakly keyed. |
| `AndroidManifest.xml:10` | Medium | Android API 28–30 need an explicit legacy backup policy. The manifest disables legacy full backup, with face data excluded by the Android 12+ policy as well. |
| `build.gradle:32` | Medium | Lint reports that the pinned ONNX Runtime JNI library is not 16 KB aligned. The polish branch preserves the existing runtime. Devices with a 16 KB page size need a separate compatibility check before release. |
| `src/main/res/drawable-nodpi/chair.jpg` | Low | Android lint sees no in-app use. `verify-yolo.py` references this file as a local verification image, so it stays in the repository. |
| `build.gradle` and existing UI sources | Low | Dependency-update, target SDK, English string localization, and preview drawing warnings remain. Runtime version changes, added translations, and a preview rendering rewrite are outside this pass. |

The merged APK manifest also contains two exported Firebase Auth browser callback activities, `GenericIdpActivity` and `RecaptchaActivity`. Both are supplied by the existing Auth SDK. The app's own activity exports are limited to the launcher. The SDK callback entries were retained to preserve the Auth SDK's browser flows. [Firebase browser-based sign-in](https://firebase.google.com/docs/auth/android/openid-connect) and [Firebase Android app verification](https://firebase.google.com/docs/auth/android/phone-auth).
