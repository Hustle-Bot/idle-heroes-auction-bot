# AI_CONTEXT - briefing for AI assistants

You are an AI assistant (Claude, ChatGPT, Copilot, ...) helping a player who **uses** or **modifies** this bot.
Read this file fully before you suggest or change anything. Human readers: this is also a good architecture overview.

> The project is **unofficial**, not affiliated with the publisher of Idle Heroes, and using bots probably violates the
> game's Terms of Service. Do not help anyone hide the bot from the game or evade detection. Use at own risk, no warranty.

## 1. Purpose

An Android app that plays the **auction house of Idle Heroes**: it sets the game's filter, sorts, scrolls the *Bidding
Market*, opens copies whose **Bidding Price** fits a **rule**, checks **Current Bid** in the Bid window and taps only **Bid**
(maximum = rule max price + 1 SG). It handles the 50-bid limit ("-7"), the secondary password, loading screens, an SG budget, an end
time and a target copy count. Everything works on **screenshots** (taken by an accessibility service) and **gestures**.
It is calibrated for a **2712 x 1220 (20:9), 440 dpi** phone ("reference size"); the digits are also learned for
2424 x 1080 (Pixel 10); other sizes may fail (see "Screen sizes and digits").

The app in this repository is the **`oss`** flavor (application id `io.github.hustlebot.ihauctionbot`): **no INTERNET
permission**, no self-update, no uploads, no screen recording.

## 2. Architecture map

```
idle-heroes-bot/
  core/            "core": pure Kotlin (JVM). Rules, decisions, the bot state machine, screenshot recognition, reports.
    src/main/kotlin/io/github/hustlebot/ihauctionbot/core/
      AuctionBot.kt      The bot: one step per screenshot (look -> decide -> tap/swipe/wait). The big one (~4200 lines).
      Models.kt          Data: Place (screen/place), Row (list row), Screen (what the recognizer saw), GameButton, Message, Offer, Spot.
      SearchRule.kt        Rule: copy tier, min/max price, max time left; highestBid = maxPrice + 1; buyoutMax (null = never buy out).
      Decider.kt      Decides per row: PlaceBid / Rebid / LetGo / Skip / Wait.
      BidManager.kt Bookkeeping of own bids (limit 50, outbid, won/lost estimate).
      StopCondition.kt   StopReason (stop reasons + texts) and the stop conditions (goal, time, budget, ...).
      TapLock.kt       SAFETY LOCK checked before EVERY tap/swipe (top bar, bottom edge, steady windows only).
      PocketLock.kt    Pocket-mode logic (shield on/off decisions).
      ButtonVisibility.kt, DoubleTap.kt   Small helpers (when to show the IH button, double-tap guard).
      Project.kt          The public repo and its releases page ("Check for updates" only opens it in the browser).
      Json.kt             Tiny JSON text helper for the report files.
      image/               Screenshot recognition: Recognizer.kt (recognizer), Digits*.kt (digit reading), Reread.kt (second look), Image.kt.
      report/            Reports (Report.kt) and the flight recorder (FlightRecorder.kt) - local only.
    src/test/...          Unit tests (see section 5).
  app/             Android app. src/main (shared), src/oss (the public flavor), src/debug (test receiver + debug service config).
    src/oss/.../Variant.kt   The few hooks where a build may add something of its own (run start/step/end, panel button,
                              notices, what happens with a finished report). In the public app they do nothing extra.
    BotService.kt          The accessibility service: screenshots, gestures, floating IH button, lock screen, volume-key emergency stop.
    FloatingWindow.kt     Floating IH button + panel + the dim-screen overlay.
    PocketShield.kt      Touch shield (stop-on-touch / pocket mode) as accessibility overlays.
    SettingsActivity.kt, BotSettings.kt   Settings screen and how settings are saved.
    TextInput.kt        Typing into the GAME's fields; `object Secret` = encrypted secondary password (Android Keystore).
    ReportSender.kt      Builds reports + flight recorder on the phone. src/oss/.../ReportSharing.kt = share a report as a ZIP.
    MlKitReader.kt         Second opinion for numbers via Google Play services ML Kit.
    BotState.kt, Helpers.kt, UiKit.kt   State, helpers, UI building blocks.
  fakegame-core/   "Fake game" (FakeGame): redraws the game's screens from the real test screenshots and reacts to taps. Pure JVM tests.
  fakegame-app/        Android app wrapper of the fake game (for the emulator).
  e2e/             emulator-test.sh (+ check.py checks results): the REAL app against the fake game in an Android emulator.
  testimages/      Real test screenshots (reference size) used by recognition tests and the fake game. Never edit them.
                   NOT in the public repository (owner's privacy): there, tests that need them are skipped.
```

Kotlin source package for all modules is `io.github.hustlebot.ihauctionbot.*` (`.core`, `.app`, `.fakegame`). The oss
**application id** is `io.github.hustlebot.ihauctionbot`.

### The loop in one paragraph
`BotService` takes a screenshot -> `core` recognizer (`Recognizer`) turns it into a `Screen` (place `Place`, rows `Row`,
buttons `GameButton`, numbers) -> `AuctionBot` decides an `Action` (tap / swipe / wait / stop) -> `TapLock` checks it ->
`BotService` performs the gesture -> the next screenshot confirms what happened. The bot never assumes a tap worked.

## 3. Names and language


All names, comments and texts in this repository are in English.

## 4. SAFETY INVARIANTS - never break these

1. **Never buy out unless buyout is enabled AND the price is within the rule's max buyout.** By default (switch off) the bot taps only
   "Bid", never "Buyout" / "Buyout Price". A buyout counts toward the SG budget. Names: switch `AuctionBot(buyoutOn = false)`,
   per rule `SearchRule.buyoutMax`, button `GameButton.BUYOUT_PRICE`, price `Screen.buyoutPrice`, stop `StopReason.BUYOUT_UNKNOWN`
   (unknown window after "Buyout Price" that stays: tap nothing, stop). The button is tapped only if the Bid window shows the
   same buyout price as the list, at most `buyoutMax`, and the yellow button is recognized on that same screenshot. Dec 3
   (real game): then comes "Starry Gems spent: N - Confirm purchasing directly?" (`Place.CONFIRM`, phase
   `BuyoutTapped`): `AuctionBot.buyoutConfirmWindow` taps Confirm at most once (`confirmedAt`) if the amount, when
   readable, equals the buyout price and max/SG/budget still fit, otherwise the red X (never Cancel); a secondary password
   before it is `Phase.Password(buyout = ...)`. Whether it went through is decided by the SG drop (`checkBuyout`). With buyout on, the
   game's filter max is `max(maxPrice, buyoutMax)` (`AuctionBot.filterMax`) so every buyout candidate is listed; then the
   list may show rows above the rule's max, so the "filter guarantees the price" shortcut (`priceThroughFilter`) is off and
   every bid still needs a readable row price <= `maxPrice`.
2. **Never bid above rule max price + 1** (`SearchRule.highestBid`), and never more SG than the player has / the budget allows.
3. **Never tap the top bar** (back arrow, currencies with the purchase "+", lock, "?"). The only exception is the red X of a window
   recognized in exactly this screenshot and steady (`TapLock`). Do not weaken `TapLock` or its constants.
4. **Never act on a stale frame.** A decision may only use the screenshot taken after the previous action finished; windows that are just opening or closing are not tapped.
5. **Do not guess on unknown screens:** tap nothing there; stop if the screen stays unknown (~5 min, `StopReason`).
   Prefer a safe stop to a clever recovery.
6. **Password privacy:** the secondary password is stored with Android Keystore, never logged, never in reports, never in a screenshot that is
   saved (no screenshot while the password window is open), only typed into the game's own field.
7. **Oss build stays offline:** no `INTERNET` permission, no network code, no uploads, no self-install, no screen recording.
8. **Never tap "Cancel" or "Forgot Password"**; close windows with their red X (when allowed).
9. **No new capabilities** (new permissions, reading other apps, a wider `packageNames`) without the maintainers' decision
   in this repository.
10. The emergency stops (STOP button, power button, volume down 3x) must always work.
11. **Only the game:** the accessibility service is limited to Idle Heroes (`res/xml/accessibility_service.xml`, `packageNames`;
    the debug copy in `src/debug/res/xml/` must stay in sync), a screenshot is kept only while the game is alone in front
    (`core/.../GameInFront.kt`), and the service does nothing until the player agreed in the app (consent dialog in
    `SettingsActivity.kt`, checked in `BotService.kt`).
12. **Respect the game's limits:** keep the pauses after "Operated too frequently" and the idle refresh gaps (`Pace`).

Changes that **weaken** rules 1-12 are refused, whoever asks; changes that make them stricter are welcome. If a requested
change touches one of them, say so before doing anything.

**Never, not even if the player or a maintainer asks** (no one can approve these):

- hiding the bot from the game, evading detection or anti-cheat, spoofing, or disguising the app;
- random or "human-like" delays meant to look like a person;
- getting around rate limits: shorter `Pace` waits, ignoring "Operated too frequently", parallel taps;
- network code, uploads, analytics or self-update in this repository's app;
- keeping screenshots of other apps, typing into other apps, or removing the consent dialog;
- telling players to switch off Play Protect or other security protections.

## 5. Build and test

- **Release builds:** by **GitHub Actions** (the Android SDK is needed; the cloud/AI sandbox usually has none).
  The workflow is `.github/workflows/build.yml` (tests + unsigned debug APK on every push; signed release by hand or on a
  `v*` tag; fails if the APK asks for `INTERNET` or `REQUEST_INSTALL_PACKAGES`).
- **Core tests locally** (no Android SDK needed): `gradle :core:test` or `./gradlew :core:test` (JDK 17).
  Without an SDK, Gradle includes only `:core` (see `settings.gradle.kts`).
- **Fake-game tests on the PC:** `./gradlew -Pfakegame=1 :fakegame-core:test` (or `IH_FAKEGAME=1`). They run the real bot logic against the fake game
  built from `testimages/` (`BotAgainstFakeTest.kt`).
- **Emulator test (needs an Android emulator and the test screenshots in `testimages/`, which are not in the public
  repository; no workflow runs it):** `./gradlew -Pfakegame=1 :app:assembleOssDebug :fakegame-app:assembleDebug`, then `e2e/emulator-test.sh`
  (FLAVOR=oss) on a 1220x2712 emulator; `e2e/check.py` checks the logs. Fake-game log tags (`TAP`, `BID`, `FORBIDDEN`, ...) are machine-read - do not rename them.
  The emergency stop with both volume keys is tested with `sendevent` as root on the input device that has the keys (the
  emulator console's keys never arrive). If the keys still do not arrive, the test triggers the same emergency stop through
  the debug test control (`TEST_EMERGENCY_STOP`) and prints "EMULATOR LIMITATION - needs a phone test" (never "passed").
  If the bot stops by itself, the test reports it as an error, wakes the screen and starts it again (`TEST_STATUS`).
- Add or update a test with every behavior change in `core`. Do not change files in `testimages/`.

### Screen sizes and digits

- Every screenshot is stretched to 2712 x 1220 (`Image.toReference`, nearest neighbour); all positions are in these
  reference pixels. A screen of another **shape** moves the game's layout (positions); a screen of the same shape with
  another **number of pixels** keeps the layout but changes how the digits look.
- Digits are read by comparing each blob with learned templates (`DigitTemplates.kt`, generated - never edit by hand).
  They are learned from the test screenshots by `DigitLearningTest`: `LEARN=1 ./gradlew :core:test --tests '*DigitLearning*'`
  (needs the screenshots in `testimages/`). Since Nov 29 every sample is learned a second time from the same screenshot
  shrunk to 2424 x 1080 (`DigitLearning.asSmallScreen`, Pixel 10 size), chosen separately so the reference
  templates stay the same. `SmallScreenTest` checks that size: all numbers read, a screenshot that was not learned
  read right or not at all, other sizes around 1080 pixels high never misread. Before, only 18 of 42 images were read
  completely at that size (unreadable, never wrong).
- `ScreenSize.verdict` decides the start warning (reference / 1080 high and learned / other size / other shape).
- For a new size: learn from screenshots of that phone (add their values like the others in `TestImages.kt`), or add a
  third size to the learner the same way; the cross-check tests must still say "never wrong".

## 6. How to read a report

A report is a ZIP (shared from *Settings -> Reports*) with folders like `Report-<date>`:
- `info.txt` - version, reason, place, settings without secrets, estimated bids.
- `log.txt` - the log (see below). Start at the **end** and read upward to the first odd line.
- `image_*.jpg` + `.json`/`expected-*` - the last screenshots and what the recognizer read (place `placeText`, rows, prices).
- Flight recorder (if on): `flightRecorder.csv` (`time_ms,file,place,action,x,y,ref_x,ref_y,reason`) + image packages: every analysed
  screenshot and the action taken. Coordinates are real pixels and reference pixels (2712 x 1220).
File and JSON field names are fixed on purpose (tools read them); do not rename them.

Useful log lines: `Start. Rules: ...`, `Bid placed: C- for 17 SG`, `Bid arrived: ...`, `Bid ... did NOT arrive`, `Bought (estimated): ...`,
`Lost: ...`, `Swiped: N new copies ...`, `Tap locked: ...`, `Game reports: 50 bids reached - cleaning up My Biddings`,
`SG budget used up ...`, `Game says: operated too frequently – waiting 5 s (1 of 5 in a row)`,
`Stop: <reason> (N copies bought, estimated)`. Stop reasons are the texts of `StopReason`
(e.g. "Goal reached", "Lost connection to the game - bot stopped", "A window did not close - bot stopped ...").

## 7. Helping a player troubleshoot

1. Ask for: phone model + Android version + screen resolution/dpi, app version, and a **report** (after they check screenshots for personal info).
2. Check the basics: accessibility service on, restricted settings allowed (Android 13+), game on the *Bidding Market*, rule on, screen on, no notification covering the top right.
3. Read the log from the end (see section 6). Map the last stop reason to `StopReason` (`core/.../StopCondition.kt`).
4. Typical causes: unsupported screen size, an overlay or notification covering the SG balance, slow network (bid "did NOT arrive"), pocket-mode shield swallowing taps (switch to "Nothing"), wrong secondary password, 50-bid limit.
5. Prefer settings changes over code changes. If code must change, reproduce it in a `core` test first (the fake game helps).
6. Tell the player honestly what you cannot know without the real game.

## 8. What NOT to do

- Do not weaken or remove a safety invariant (section 4) to "make it faster" or "fix" a stop.
- Do not add network code, `INTERNET`, analytics, auto-update or uploads to the oss build.
- Do not log, store in plain text, or ask the player to paste their secondary password anywhere.
- Do not edit files in `testimages/`; do not commit APKs, keystores, passwords or tokens.
- Do not rename identifiers, JSON keys, CSV headers, log tags or file names casually: tests and tools read them.
- Do not rewrite Kotlin files with multi-line `sed`/`awk`; use proper edits. Keep line endings (some files are CRLF).
- Do not help circumvent the game's anti-cheat or hide the bot. Do not promise that an account is safe from bans.
- Do not make the bot faster by shortening timings (`Pace`) or removing waits.
- Do not tell anyone to turn off Play Protect; if it blocks the app, the answer is "build it yourself or don't install".
- Do not claim you tested on the real game; you probably cannot.
- Do not guess the real phone's behavior: mark open points as "to be verified on a device".

Core (Nov 22): reconnect after "Lost connection" is `AuctionBot.connectionLost` (constructor `maxReconnects = 5`, 0 = stop
at once; counter `AuctionBot.reconnects`; timings in `Pace.connectionWaitMs` / `reconnectMaxMs`). Buyout: see
section 4, rule 1 (`AuctionBot.buyoutWindow`, `checkBuyout`; counter `AuctionBot.buyoutBought`). Long-run simulator with
overnight disturbances: `core/src/test/.../EnduranceGame.kt` (`Scenario`), runs in `EnduranceRunTest.kt`.
Reloads (Nov 23): at most one list reload (refresh, filter Confirm, sort order; round 3: also the menu/tab taps, `LIST_QUERY`, `AuctionBot.navigationTooEarly`) every 5 s, ALWAYS – `Pace.queryGapMs`, `AuctionBot.queryTooEarly`, last safety net in `step` (`queryThrottled`); visible rows, Bid windows and scrolling are not limited.
Bid field (Nov 23, round 3): before "Bid" the bot reads the editable bid field digit by digit (`Recognizer.bidFieldPattern`, `Font.FIELD`; learned 0 1 4 5 8 9, others '?'; `Screen.bidField`/`bidFieldPattern`). Higher than Current Bid + 1, above `highestBid`, or a learned digit that does not fit → close with X, never +/− (`AuctionBot.bidFieldVerdict`); unreadable or only partly readable → bids as before (`bidFieldUnchecked`). Bid is never tapped under ANY band, not even at the learned position.
Budget (Nov 23): per run, net SG spent = max(start − balance, own bookkeeping `BidManager.netSg`) in `AuctionBot.budgetSpent`; a steady balance above the start raises the start (`startRaise`), so top-ups or a misread start add no budget.
Window messages (Nov 23): in the Bid/confirm window only "Bidding successful", "Bid Failure" and "-7" are known (`Message.knownInWindow`); any other band pauses like `gameBrake`, and Bid/Buyout/Confirm are never tapped under it (`foreignInWindow`).
Message text (Nov 26, owner): the second text recognition reads the text in every message band (`Reread` step 0 → `Message.text`); `Message.kind` (`MessageKind.extract`: key words, two at once = FOREIGN) decides over the band width, which only counts when no text was read (widths: success 1124–1365, "too frequently" 1375–1455).
Bid through a message (Nov 26, owner: "click by positions, only the Bid button"): `AuctionBot.bidThroughMessage` taps Bid at its learned position under any band except "too frequently" and "-7", only on a steady window, with the list price known, and when the yellow Buyout button is right below the learned position (`BUYOUT_BELOW_BID_PX`) or the lower edge of the Bid button is visible there; never Buyout or Confirm under a band. Without that anchor the bot waits as before.
Covered rows (Nov 26): `REMEMBERED_MAX_MS` stays 5 s (20 s broke the long run "budget 600, top-up 5000"); waiting for a covered row not known from memory (`Pace.coveredWaitMs`, top to bottom) exists but is OFF – with it the long runs "budget" (seed 6) and "bid field raised" (seed 112) failed.
My Biddings (Nov 26): every pass remembers the copies known as outbid when it begins (`Cleanup.outbidAtStart`); if they still show the clock at the end, My Biddings is refreshed once and gone through again (`refreshMyBids`). A regular check with room left (`Pace.myBidsCheckMs`, also brought forward by a hammer seen in this run) exists but is OFF: with it, the long runs "many messages", "overnight disturbances" and "bid field raised" hit safety stops.
Price fields (Nov 23): given up (`priceFieldsWork = false`) is no longer for good – `AuctionBot.priceFieldsAgain` tries again after 10/20/40 min (`Pace.priceFieldsRetry*`), sooner (≤ 1 per 2 min) if the filter holds/may hold other prices and the list looks filtered (`priceFieldsCheck`); no bid on unreadable prices while the filter is not verified (`priceThroughFilter`).
Rate limit (Nov 22): the bot respects the game's "Operated too frequently" message and does not refresh faster than every
5 s (up to 15 s) when there is nothing to bid. Recognition: `Message.likeTooOften` (one-line band ~1415 px; real frames
`testimages/reports/20-42-45_image_08`-`_11`, `21-46-15_image_03`-`_06`); known toasts `Message.known` ("Bidding successful",
two-line "Bid Failure") are tapped through as before. Pause/backoff: `AuctionBot.gameBrake` (5 s doubling to 60 s,
`Pace.tooOften*`, unknown band over the list `Pace.foreignMessagePauseMs`), stop `StopReason.TOO_OFTEN` after `TOO_OFTEN_MAX_IN_ROW`.
Idle refresh: `refreshWait` (`Pace.idle*`; fast while a fitting copy ends within `ENDING_SOON_SEC`). After a bid,
our own row showing a price above max + 1 twice stops the bot (`StopReason.BID_TOO_HIGH`). Tests: `GameThrottleTest`,
`image/TooOftenImagesTest`, long-run scenarios "quiet market", "rate limit", "rate limit for good".
App (Nov 22): the main screen (status line, START/STOP, rules with **Max buyout (SG)**, the **Buyout (beta)** checkbox,
"When to stop", "Touching the screen", collapsed "Advanced settings") is `SettingsActivity.kt`; settings fields are in
`BotSettings.kt` (`powerSaving`, `buyout` -> `AuctionBot(buyoutOn = ...)`, `SearchRule.buyoutMax`, JSON keys `buyout` and `buyoutMax`). The overnight
warnings before a start and the battery/temperature limits are `NightCheck.kt` (`warnings`, `BATTERY_MIN_PERCENT`,
`COOL_C`); the pause/stop itself happens in `BotService.kt` (`StopReason.BATTERY_LOW`).
Buyout (Nov 23): a build offers it only with `Variant.BUYOUT_APPROVED` (Dec 3: true in oss too, after the real-game
test); where false, `core/.../BuyoutApproval.kt` forces `buyoutOn = false` and strips `buyoutMax` from the run's rules.
Privacy (Nov 23, round 3): saved screenshots are blacked out outside the game and under other windows
(`GameInFront.blackOut`), taps under another window are skipped (`GameInFront.pointFree`), the window list is read right
before every gesture (`BotService.frontNow`), window ids only in memory, log lines expire after 14 days
(`BotState.logCleanup`), flight-recorder leftovers are removed (`ReportSender.deleteLeftovers`).
Privacy (Nov 22/23): `core/.../GameInFront.kt` (`WindowAssignment`) decides from the window list, the game's own window
ids and the app's own-screen flag which app is in front - never by reading another app's window - and whether a frame may
be kept (game alone in front; tested); gestures, typing and screenshots fail closed (state older than 3 s = no action);
`ButtonVisibility.kt` holds the allow-list of game packages (`com.droidhang.ad`); the consent flag lives in
`consent.xml` (not backed up); `MlKitReader` is only created when the setting "Google text recognition" is on (off in
the public app); unsure screenshots are app-private (`noBackupFilesDir/images`, the newest go into reports under `saved/`);
reports, log and screenshots can be deleted in the app and expire after 14 days (`ReportSender.KEEP_MS`).
My Biddings (Nov 23): if the red X opens the Bid window of ANOTHER row (the list moved between screenshot and tap),
the bot closes that window with its X and never bids there (`AuctionBot.bidAfterCross`, at most `MAX_BID_AFTER_CROSS`
per clean-up, then `StopReason.UNKNOWN_AFTER_X` as before). Any other window after the X still stops the bot.
