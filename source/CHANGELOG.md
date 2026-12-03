# Changelog

Version numbers are `1.N`, where `N` is the number of the GitHub Actions run that built the release (tag `v1.N`).

## Update (3 Dec 2026)

- **Buyout works in the real game:** after "Buyout Price" the game asks "Starry Gems spent: N – Confirm purchasing
  directly?". Before, the bot stopped there ("unknown confirmation window"). Now it taps **Confirm** once – only if the
  amount (when readable) is exactly the buyout price it checked in the Bid window, the price is within the rule's max
  buyout and SG and budget are enough; otherwise it closes the window with the red X (never Cancel). If the game asks for
  the secondary password first, the bot enters it; the game then shows the Bid window again and the bot taps "Buyout
  Price" once more (all checks again, at most once more per copy) and confirms. Whether the buyout went through is still
  checked by the SG balance. **The public app now offers buyout too:** switch "Buyout (beta)" (off by default) and
  "Max buyout (SG)" per rule – see GUIDE section 7.
- Guide: first-run steps for the Pixel 10 and other phones 1080 pixels high (FAQ).
- Guide: the game gives the SG of lost bids back only with **Claim** in *Transaction Info* (live test) – until then they
  count toward the SG budget.
- **Faster bidding on several copies in a row:** copies at the same price have identical Bid and confirm windows, so the
  next copy's windows were held for up to 8 s as a possibly "old screenshot". Now, when the next copy's Bid window is
  opened (or "Bid" is tapped there), the previous Bid window (or confirm window) only counts as old
  for 0.8 s (in the test game the second bid took 7.4 s before, now at most 2.5 s).
- **Fewer "A window did not close" stops:** time on a screen the bot does not recognize (a pop-up, a dark image) no longer
  counts as "window still open" – like a loading screen. Before, a pop-up of 10–20 s while the bot waited after "Bid"
  stopped it (in 120 simulated 8-hour runs: 6 such stops before, none now).
- Secondary password and price fields: input fields are read fresh before typing (fixes "Could not enter the secondary
  password" on some devices/emulators).
- Log: one timing line per bid ("Bid → confirm window … → Confirm …").

## Update (1 Dec 2026)

- **Buyout only:** a rule with a max price below 10 (e.g. 1), a max buyout and "Buyout (beta)" on only buys out: the list
  is sorted by "Buyout Price ↑" (cheapest on top), the bot never bids, stops paging at the first row above the max
  buyout and refreshes every 5 s (the shortest gap the game allows).
- **Buyout close to the bid:** new rule field "buy out only if the buyout is at most … SG above the current bid" (e.g. 1:
  price 20, buyout 21 → buy out; buyout 22 → the bot bids instead). Empty = as before.

## Update (29 Nov 2026)

- Screens 1080 pixels high (e.g. **Pixel 10**, 2424 x 1080): the digits are now also learned at this size (from the
  test screenshots shrunk to it). Before, every screen was recognized there but only 18 of 42 test images were read
  completely (numbers unreadable, none wrong); now all of them, and the numbers of a screenshot that was not learned are
  read right or not at all - never wrong. The start warning now also looks at the number of pixels, not only the shape.
- SG balance: read correctly even when the green "+" next to it cuts off the last digit (six-digit balances).
- SG budget: the bot never stops while one of its bids is still in front – only copies it really wins count; outbid
  bids give their SG back and it bids on with them.
- Messages: "Bidding successful" toasts of every measured width are known again (no more 60 s pauses after each bid);
  the text of a message is read, and the bot can tap **Bid** at its learned position through a message band (only Bid,
  never Buyout or Confirm, only on a steady window).
- My Biddings: copies that were outbid when a pass began are checked again at its end; a stale list is refreshed once.
- The real game screenshots used by the recognition tests are no longer published (privacy); tests that need them are
  skipped in this repository. The app never contained any.
- The public repository is in English everywhere: code names, files and folders (`core/`, `fakegame-core/`,
  `fakegame-app/`). **Updating from v1.10:** the app's settings, your consent and the secondary password are stored
  under new names, so enter them again and switch the accessibility service on again.

## First public release

First public release of the open-source "oss" build.

- Bids in the Idle Heroes auction house (Bidding Market) following your rules (tier, min/max price, time left);
  only taps "Bid", never above rule max + 1 SG.
- Sets the game's filter and sorting, scrolls the list and measures every swipe.
- Handles the "-7" limit (50 active bids): My Biddings cleanup, rebids outbid rows if the price fits, dismisses the rest.
- Secondary password dialog (typed in the settings, stored encrypted with Android Keystore).
- Loading screens, toasts and pop-ups; SG budget, end time and target copy count.
- Safety: never taps the top bar, never acts on stale screenshots, taps nothing on unknown screens (stops after ~5 min).
- Respects the game's "Operated too frequently" rate limit (pauses 5 s, doubling up to 60 s, stops after 5 in a row) and
  refreshes the list at most every 5-15 s while there is nothing to bid.
- Review round 2: at most one list reload every 5 s, always; SG budget counted per run as net SG spent (top-ups and a misread start add nothing); an unknown message in the Bid or confirm window pauses the bot and is never tapped through; price fields that could not be filled in are tried again later, so a rank's list is no longer lost for the night.
- Touch modes: Nothing / Stop on touch (beta) / Pocket mode (beta); emergency stop with volume down 3x.
- Auto-reconnect after "Lost connection": waits 60 s, taps Confirm, waits up to 3 min for the auction house, then sets filter
  and sorting again (max 5 per run; the 6th loss stops the bot).
- Simple main screen with big START / STOP; power saving (dims the screen, checks less often while waiting); warnings
  before a start (charger, battery optimization, Do Not Disturb); pause when the phone is hotter than 45 degrees C, stop below
  15 % battery when not charging.
- Reports and flight recorder stay on the phone; share them manually. Reports, log and screenshots expire after 14 days
  and can be deleted with one button.
- Privacy and consent: the app explains the accessibility service and needs your **Agree** before the service does
  anything; the service is limited to Idle Heroes (`com.droidhang.ad`); screenshots are kept only while the game is alone
  in front and never go to the gallery; volume keys are watched only during a run; no key codes or other apps' names in
  the log; new installs start with a 500 SG budget.
- Instant buyout is prepared but not offered until it has been tested in the real game: this version only bids.
- Saved screenshots are blacked out outside the game; no tap under another app's window; the window check runs before
  every gesture; log lines older than 14 days are removed; "Share log only"; the saved secondary password is never shown
  again (Saved ✓ / Replace / Delete); warning when the screen is not about 20:9.
- **No internet permission**, no self-update, no uploads, no screen recording.
- English UI and documentation.
