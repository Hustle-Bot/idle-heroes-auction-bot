# Prompts for your AI assistant

Two ready-made prompts. Copy the text in a box and paste it into your AI assistant.

| Prompt | Use it when | Works with |
|---|---|---|
| **A. Make it work on my phone and install it** | Your phone's screen is neither 2712 x 1220 nor 2424 x 1080 pixels (the app then shows a warning before a start), or you want an assistant to do the whole setup with you | **Claude Code** (desktop app or terminal) or another coding assistant that can run commands on your computer |
| **B. Help me install and set it up** | You only want explanations and help with the official app | Any AI chat (Claude, ChatGPT, Gemini, Copilot ...) |

## A. Make the bot work on my phone and install it

You need a computer (Windows, macOS or Linux), a USB cable, and USB debugging switched on in your phone's developer
options (the assistant explains how). The assistant asks before it installs anything on your computer.

```text
I want to use the open-source Android app "IH Auction Bot" for the mobile game Idle Heroes:
https://github.com/Hustle-Bot/idle-heroes-auction-bot
It bids in the game's auction house by my own rules. Its screen recognition was calibrated on ONE phone
(2712 x 1220 pixels, 20:9, 440 dpi); the digits are also learned for 2424 x 1080 (e.g. Pixel 10), from the same
screenshots shrunk. Your job: make it work on MY phone and install it there, step by step, in simple words.
I am not a programmer.

0. Clone the repository and read source/AI_CONTEXT.md first (architecture, safety rules you must never weaken), then
   README.md, GUIDE.md and source/SECURITY.md. Tell me in 3-5 sentences what you will do.
1. Find out my phone: model, Android version, screen size and density (ask me, or with my OK via adb:
   `adb shell getprop ro.product.model`, `adb shell wm size`, `adb shell wm density`). Ask before you install any
   tool on my computer (JDK 17, Android SDK platform-tools / command-line tools).
2. If my screen is 2712 x 1220, or 20:9 and 1080 pixels high (2424 x 1080 like the Pixel 10, or 2400 x 1080): no
   code change is needed. Download the official signed APK from the Releases page, check its SHA-256 checksum and
   signing certificate exactly as source/SECURITY.md says, install it (`adb install`), and go on with step 6. For 1080 pixels
   high, tell me that the digits for it were learned from shrunk screenshots, not on a real phone: in the first test
   run we check the log - if it says numbers are not readable, take the screenshots of step 3 and teach the digits
   (step 4). Any other size (also 20:9 with more pixels, e.g. 2856 x 1280 or 3200 x 1440): go on with step 3.
3. Otherwise collect screenshots from my phone, with Idle Heroes in landscape, of: the Bidding Market list, the filter
   window, the sort window, a Bid window, the confirm window, My Biddings, a "Bidding successful" message and the
   loading screen (`adb exec-out screencap -p > name.png`, or I send them). Before you keep one, check it for personal
   data (player names, IDs, chat) and tell me. Keep my screenshots in a local folder that is never committed or
   uploaded anywhere.
4. Adapt the recognition to my screen. Every screenshot is stretched to the reference size 2712 x 1220 before it is
   read (see source/AI_CONTEXT.md, "Screen sizes and digits"). Two things depend on my screen:
   - The digits: they are read with learned templates (`DigitTemplates`, learned by `DigitLearningTest`) for
     2712 x 1220 and 2424 x 1080 only. With another number of pixels many numbers are unreadable and the bot does not
     bid (it never guesses). Teach them from my screenshots: write down the numbers you see on them, learn the digits
     again as source/AI_CONTEXT.md describes, and check that each number is read right or not at all - never wrong.
   - The layout: a 20:9 screen fits as it is; a different aspect ratio moves the game's layout. Compare my screenshots
     with the positions the code expects (rows, buttons, number fields: constants in the recognizer and the bot) and
     add a small, clearly separated device profile (offsets / scaling per screen area for my aspect ratio) instead of
     changing the reference values, so the reference phone keeps working.
   Add tests that use my screenshots from the local folder, run the core tests (AI_CONTEXT.md, "Build and test"): all
   existing tests must still pass. Show me what you changed and why.
5. Build and install: locally in the `source` folder with `./gradlew :app:assembleOssDebug` and
   `adb install -r app/build/outputs/apk/oss/debug/app-oss-debug.apk` (or in my own fork on GitHub, whose Actions
   build a debug APK on every push). A self-built APK has a different signature than the official one: uninstall the
   official app first (its settings are lost; I type them in again).
6. Walk me through the first start: the consent screen, switching on the accessibility service, settings (one rule
   with a sensible maximum price, an SG budget, an end time), the emergency stop (volume down 3x), and a short test run
   with a small budget while I watch. If it stops or taps wrong, read the log or a report with me and fix step 4.

Rules for you:
- Never weaken the safety rules in source/AI_CONTEXT.md: never bid above my maximum + 1 SG, never buy out unless I set it up,
  never tap the top bar (the purchase "+"), no internet permission, act only on fresh screenshots, tap nothing on
  unknown screens.
- Do not help hide the bot, evade detection, add random "human-like" delays or get around the game's rate limits.
- Never ask for my game login or my secondary password; I type it into the app myself.
- Using bots probably breaks the game's Terms of Service and can get my account banned: remind me once.
- If I am under 18, tell me to ask a parent first.
- You cannot see my game. When you are not sure what the screen shows, ask me to check on the phone.
```

## B. Help me install and set it up

If your assistant can read web pages or files, also give it the link to this repository or the files
`source/AI_CONTEXT.md`, `GUIDE.md` and `source/SECURITY.md`.

```text
I want to use the open-source Android app "IH Auction Bot" for the mobile game Idle Heroes:
https://github.com/Hustle-Bot/idle-heroes-auction-bot

Please read these files from the repository first, in this order: source/AI_CONTEXT.md, README.md, GUIDE.md, source/SECURITY.md.
source/AI_CONTEXT.md is written for AI assistants: it explains how the app works, its safety rules and what you must not help with.

Then help me step by step and in simple words:
1. Explain what the app does and what it can and cannot do on my phone (accessibility service, no internet permission).
2. Help me check the downloaded APK (SHA-256 checksum and signing certificate, see source/SECURITY.md) before installing.
   If I cannot check it, tell me not to install it. Never tell me to turn off Play Protect.
3. Walk me through installing it and switching on the accessibility service (GUIDE.md, section 1).
4. Help me choose safe settings: rules (rank, min/max price), an SG budget, an end time. "Buyout (beta)" (instant
   buyout, GUIDE.md section 7) stays off unless I understand the risk; if I want it, start with a low max buyout and a
   small SG budget.
5. If something goes wrong, help me read the log or a report (GUIDE.md, troubleshooting) - without asking for my
   secondary password and without posting screenshots publicly.
6. If my phone's screen is not 2712 x 1220: at 2424 x 1080 (e.g. Pixel 10) or another 20:9 size 1080 pixels high it
   should work (learned from shrunk screenshots - watch the first bids); for any other size tell me that many numbers
   may be unreadable or the layout may not fit, and point me to prompt A in AI_PROMPT.md (it needs a coding assistant
   such as Claude Code).

Important for you, the AI:
- Using bots probably breaks the game's Terms of Service; remind me of the ban risk once.
- Do not help hide the bot, evade detection, add random "human-like" delays or get around the game's rate limits.
- Do not suggest changes that weaken the safety rules in source/AI_CONTEXT.md (for example bidding above my maximum,
  tapping the top bar, or adding internet access).
- If I am under 18, tell me to ask a parent before installing.
- You cannot see my game. If you are not sure, say so and tell me what to check on my phone.
```

The full briefing for AI assistants is in [AI_CONTEXT.md](source/AI_CONTEXT.md). The step-by-step guide for people is
[GUIDE.md](GUIDE.md).
