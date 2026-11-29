#!/usr/bin/env python3
"""Checks the results of the emulator test (bot against the fake game). Exit 1 = something is wrong."""
import re
import sys
from pathlib import Path

out = Path(sys.argv[1])
error = []
hints = []
# Nov 23: what the emulator cannot test (e.g. the volume keys) – neither passed nor failed, it needs a phone test.
limits = []


def read_file(name):
    p = out / name
    return p.read_text(encoding="utf-8", errors="replace") if p.exists() else ""


fake_log = read_file("fakegame.log").splitlines()
prot = read_file("log.txt")
logcat = read_file("logcat.txt")
flow = read_file("flow.txt").splitlines()


def time_since(marker):
    for z in flow:
        if marker in z:
            try:
                return int(z.split()[0])
            except ValueError:
                return None
    return None


def rows(kind):
    return [z for z in fake_log if re.match(r"^\d+ " + kind + r"\b", z)]


bids = rows("BID")
after = rows("REBID")
gone = rows("GONE")
limit7 = rows("LIMIT7")


def from_test(i):
    """
    Nov 23 (run 27): is the FORBIDDEN line fake_log[i] about a tap of the TEST itself? The fake game writes the tap right
    before it ("TAP x y ..." with the same time); the test taps with adb at x 2500, the bot never taps there.
    """
    for z in reversed(fake_log[max(0, i - 3):i]):
        m = re.match(r"^(\d+) TAP (\d+) (\d+)", z)
        if m:
            return m.group(1) == fake_log[i].split()[0] and abs(int(m.group(2)) - 2500) <= 15
    return False


# Run 27: the test's own touch passed the shield and landed on the fake game's loading screen – the fake game counts
# that as "forbidden", but it was no tap of the bot. Only the bot's forbidden taps are an error.
forbidden, forbidden_test = [], []
for i, z in enumerate(fake_log):
    if re.match(r"^\d+ FORBIDDEN\b", z):
        (forbidden_test if from_test(i) else forbidden).append(z)
print(f"Fake game: {len(fake_log)} lines, bids {len(bids)}, rebids {len(after)}, removed {len(gone)}, -7 {len(limit7)}, forbidden {len(forbidden)}")

if not any("READY" in z for z in fake_log):
    error.append("The fake game did not get ready (loading the atlas?)")
if len(bids) < 3:
    error.append(f"too few bids: {len(bids)}")
if forbidden:
    error.append("forbidden taps:\n  " + "\n  ".join(forbidden[:20]))
if forbidden_test:
    hints.append("a tap of the TEST (not of the bot) reached a place the fake game forbids:\n  " + "\n  ".join(forbidden_test[:5]))
if not any(re.match(r"^\d+ PASSWORD ok", z) for z in fake_log):
    error.append("The secondary password was not accepted (text input / Verify?)")
if not gone:
    error.append("no red X was tapped in My Biddings (tidying up?)")


def taps(x, y, since, until, tolerance=15):
    """Taps at the fake game near (x, y) between the times since..until (ms on the emulator)."""
    hits = []
    for z in fake_log:
        m = re.match(r"^(\d+) TAP (\d+) (\d+)", z)
        if m and abs(int(m.group(2)) - x) <= tolerance and abs(int(m.group(3)) - y) <= tolerance:
            t = int(m.group(1))
            if (since is None or t >= since) and (until is None or t <= until):
                hits.append(z)
    return hits


def actions(since, until):
    """What the bot did in the fake game (taps, swipes, bids) between since..until."""
    if since is None:
        return []
    return [z for z in fake_log if re.match(r"^(\d+) (TAP|SWIPE|BID|REBID)", z)
            and int(z.split()[0]) > since and (until is None or int(z.split()[0]) < until)]


k1, start, pocket, foreign_t = time_since("CHECK-1"), time_since("BOT START"), time_since("POCKET ON"), time_since("FOREIGN-POCKET")
emergencyStop, k2, start2 = time_since("EMERGENCY-STOP"), time_since("CHECK-2"), time_since("START-2")
# Nov 23: emergency stop through the debug test control (only if the volume keys did not arrive, see emulator-test.sh).
emergencyStop_test = time_since("TEST-CONTROL EMERGENCY STOP")
touch, k3, end = time_since("TOUCH"), time_since("CHECK-3"), time_since("TEST END")
anr = [z for z in flow if "ANR window" in z]
if anr:
    hints.append(f"{len(anr)} times \"System UI isn't responding\" removed in the emulator (not an error of the bot)")
back = [z for z in fake_log if " BACK" in z]
if back:
    hints.append(f"\"Back\" reached the fake game {len(back)} times (from the test or from the bot?)")
large = [z for z in fake_log if " SIZE " in z]
if large:
    print("Fake game:", large[-1].split(" ", 1)[1])

if k1 and not taps(2500, 650, k1, start):
    error.append("The check tap before the start did not arrive (tap positions shifted in the emulator?)")

# Nov 23 (runs 21 and 24): the bot stopped by itself in the middle of the test (emulator-test.sh then wakes the screen
# and starts it again, so that the later parts still test something). Always an error – with the bot's stop reason.
own_stops = [z.split("  ", 1)[-1] for z in prot.splitlines() if re.search(r"\bStop: ", z)]
for z in flow:
    if "BOT STOPPED BY ITSELF" in z:
        error.append("The bot stopped by itself " + z.split("BOT STOPPED BY ITSELF", 1)[1].strip()
                      + ("\n  " + "\n  ".join(own_stops[:5]) if own_stops else ""))
if "the list moved before the red X" in prot:
    hints.append(f"My Biddings: {prot.count('the list moved before the red X')} times the red X opened the Bid window "
                    "of another row (the list moved) – closed without a bid (new since Nov 23, before: stop)")

# 2. Pocket mode: 5 foreign taps. If one falls exactly into the strip the shield is opening for a tap of the bot right
# now, it gets through (chance). Without a shield all 5 would get through.
if foreign_t:
    foreign = taps(2500, 700, foreign_t, foreign_t + 12000)
    if len(foreign) >= 3:
        error.append("Pocket mode: foreign taps got through:\n  " + "\n  ".join(foreign))
    elif foreign:
        hints.append(f"Pocket mode: {len(foreign)} of 5 foreign taps got through (shield open for the bot just then?)")
    afterwards = actions(foreign_t + 8000, emergencyStop)
    print(f"Actions of the bot in pocket mode: {len(afterwards)}")
    if len(afterwards) < 5:
        error.append(f"Pocket mode: hardly any taps of the bot got through ({len(afterwards)})")

# 3. Emergency stop
if emergencyStop:
    if re.search(r"Emergency stop: (both volume keys|volume down 3 times)", prot):
        hints.append("Emergency stop: the volume keys reached the accessibility service in the emulator")
    elif emergencyStop_test and "Emergency stop: test control" in prot:
        # Nov 23: runs 9–24 never got the keys through to the accessibility service in the emulator (console and
        # sendevent tried). The emergency stop itself was triggered through the test control and is checked below.
        limits.append("Emergency stop with both volume keys: the emulator did not pass the keys to the accessibility "
                       "service (also not in runs 9–24) – NEEDS A PHONE TEST. The same emergency stop via the test "
                       "control was checked instead (bot stops, shield gone, the next tap arrives).")
    else:
        error.append("The emergency stop did not arrive (log)"
                      + (" – not even through the test control" if emergencyStop_test else " (both volume keys)"))
    # From when the bot must be still: the emergency stop that really happened (keys, or the test control after them).
    effective = emergencyStop_test or emergencyStop
    checkup = taps(2500, 650, k2, start2)
    still = [z for z in actions(effective + 3000, start2) if z not in checkup]
    if still:
        error.append("After the emergency stop the bot kept tapping:\n  " + "\n  ".join(still[:10]))
    if k2 and not taps(2500, 650, k2, start2):
        error.append("After the emergency stop a tap did not arrive (shield still there?)")

# 4. A touch stops the bot
if touch:
    if taps(2500, 720, touch, touch + 4000):
        error.append("The touch during the run reached the fake game (shield missing?)")
    if "Screen touched" not in prot:
        error.append("The touch did not stop the bot (log)")
    if k3 and not taps(2500, 650, k3, end):
        error.append("After the touch the next tap did not arrive (shield still there?)")
    if actions(touch + 3000, k3):
        error.append("After the touch the bot kept tapping")
# Only the one touch from step 4 may have stopped the bot – otherwise the bot stopped itself with one of its own taps
# (its tap landed on the shield instead of in the game).
if prot.count("Screen touched – stopping the bot") > 1:
    error.append("\"Screen touched\" more than once – did the bot stop itself with one of its own taps?")
for reason in ("Shield guard", "Shield could not be turned on", "could not be placed above the shield", "Idle Heroes was no longer in front"):
    if reason in prot:
        hints.append(f"Log: \"{reason}\"")

if "🎒 Pocket mode on" not in prot:
    error.append("Log: pocket mode did not turn on")
# Field test 1.30 (Android 16): taps of the bot got stuck on the shield – that is a bug of the app.
hang = prot.count("got stuck on the shield")
if hang:
    # Nov 23: known in the emulator since run 18 (it updates the shield's windows slowly); also seen once on Android 16.
    error.append(f"Shield: {hang} times a tap of the bot got stuck on the shield (known since emulator run 18)")
if "Bot started" not in prot:
    error.append("Log: bot not started")
if "Recognition error" in prot:
    error.append("Log: recognition error")
# The bot app and the fake game: emulator-test.sh passes their application ids (another build can have its own).
packages = sys.argv[2:] or ["io.github.hustlebot.ihauctionbot", "io.github.hustlebot.ihauctionbot.fakegame"]
for pkg in packages:
    # Only the whole name counts: the bot's id is the beginning of the fake game's id.
    if re.search(r"FATAL EXCEPTION[\s\S]{0,400}" + re.escape(pkg) + r"(?![\w.])", logcat):
        error.append(f"Crash in {pkg} (logcat)")

for h in hints:
    print("NOTE:", h)
for g in limits:
    print("EMULATOR LIMITATION – needs a phone test:", g)
for f in error:
    print("ERROR:", f)
limit_text = f" ({len(limits)} emulator limitation(s) – needs a phone test, see above)" if limits else ""
print("RESULT:", ("OK" if not error else f"{len(error)} errors") + limit_text)
sys.exit(1 if error else 0)
