# IH Auction Bot (Idle Heroes)

An open-source Android app that plays the **auction house** of the mobile game *Idle Heroes* for you:
you tell it which copies you want and how much you are willing to pay, and it bids for you, even while you sleep.

It runs **only on your phone**: no root, no emulator needed (checking the download before installing is easiest on a
computer, see below). The public build has **no internet permission at all**.

| | |
|---|---|
| 📱 **[Download the app](https://github.com/Hustle-Bot/idle-heroes-auction-bot/releases/latest)** | `IH-Auction-Bot.apk` from the latest release. Check its SHA-256 checksum before installing ([how](source/SECURITY.md#build-provenance)). |
| 🤖 **[Prompt for Claude](AI_PROMPT.md)** | Copy it into Claude (Code): it adapts the bot to your phone and installs it with you. A second prompt helps any AI chat with the setup. |
| 📖 **[Guide](GUIDE.md)** | Install, settings, start and stop, running overnight, troubleshooting, FAQ. |

> ## DISCLAIMER - please read this first
>
> - This is an **unofficial, fan-made** project. It is **not affiliated with, endorsed by or connected to** the
>   publisher or developer of Idle Heroes in any way. All game names and images belong to their owners.
> - **Using bots or automation tools very likely violates the game's Terms of Service.** Your account **can be
>   banned or penalised**, and you could lose items, currency and progress.
> - **Use it at your own risk.** The software is provided "as is", **without any warranty** (see [LICENSE](LICENSE)).
>   The authors are not responsible for lost accounts, lost in-game currency, or anything else.
> - The bot spends **Starry Gems (SG)**, the auction-house currency, when it bids or buys out. SG can come from purchases with real
>   money, so treat the **SG budget** as a spending limit (new installs start with 500 SG) and test with a small goal first.
> - **Under 18?** Only with a parent's or guardian's OK.
> - If you are not sure, **do not use it** on an account you care about.

## Quick start

1. **Download** the APK from the [Releases page](https://github.com/Hustle-Bot/idle-heroes-auction-bot/releases) and
   **check it** (SHA-256 and signing certificate, see [SECURITY.md](source/SECURITY.md#build-provenance)) before you install it.
   Android will ask you to allow installing from your browser or file manager. **Keep Play Protect on**; if it warns, read
   [GUIDE.md](GUIDE.md#1-install) first.
2. **Open the app.** It explains what the accessibility service does; tap **Agree** if you are fine with it.
3. **Switch on the accessibility service** from the app (**Open accessibility settings**) -> **IH Auction Bot**
   (on Android 13+ Android may first ask you to allow *restricted settings*, see the GUIDE). A round **IH** button appears
   over the game.
4. **Set your rules** (which copy tier, min/max price) and check the **SG budget** (500 SG on a new install), goal and end
   time.
5. **Open the game:** Auction House -> Auction Market -> **Bidding Market**. Do not set the filter yourself.
6. **Tap IH -> Start** (or the big **START** in the app). Stop it any time with **IH -> Stop**, the red **STOP** in the
   app, the power button, or volume down 3 times.

The full walk-through is in **[GUIDE.md](GUIDE.md)**.

**Your phone is neither 2712 x 1220 nor 2424 x 1080?** Give your AI assistant (for example Claude Code) prompt A from
[AI_PROMPT.md](AI_PROMPT.md): it adapts the bot to your phone and installs it with you.

## Requirements

- **Android 11 or newer** (earlier versions cannot take screenshots through an accessibility service).
- The game **Idle Heroes** from Google Play (`com.droidhang.ad`), with the game language set to **English** (the bot
  recognises the English screens and messages).
- **Screen size:** the image recognition is calibrated for a **2712 x 1220 pixel (20:9) phone at 440 dpi**. The digits
  are also learned for **2424 x 1080** (e.g. **Pixel 10**; also 2400 x 1080) - from shrunk screenshots, not yet on a
  real phone of that size, so watch the first bids. Other sizes or aspect ratios **may not work** (numbers unreadable -
  the bot then does not bid - or buttons missed). Tell us how it went if you try one.
- A phone you can leave **plugged in** if you want to run it for hours.

## For developers

Everything else is in **[source/](source/)**: the code, the tests and how to build it ([source/README.md](source/README.md)), the briefing for AI assistants ([AI_CONTEXT.md](source/AI_CONTEXT.md)), security and privacy ([SECURITY.md](source/SECURITY.md)) and the [changelog](source/CHANGELOG.md). License: [MIT](LICENSE).
