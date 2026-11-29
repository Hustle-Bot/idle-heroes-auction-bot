#!/usr/bin/env python3
"""Checks the results of the emulator test (bot against the fake game). Exit 1 = something is wrong."""
import re
import sys
from pathlib import Path

out = Path(sys.argv[1])
errors = []
hints = []
# Nov 23: what the emulator cannot test (e.g. the volume keys) – neither passed nor failed, it needs a phone test.
bounds = []


def readScreen(name):
    p = out / name
    return p.read_text(encoding="utf-8", errors="replace") if p.exists() else ""


att = readScreen("fakegame.log").splitlines()
prot = readScreen("logger.txt")
logcat = readScreen("logcat.txt")
flow = readScreen("flow.txt").splitlines()


def time_from(marke):
    for z in flow:
        if marke in z:
            try:
                return int(z.split()[0])
            except ValueError:
                return None
    return None


def rows(kind):
    return [z for z in att if re.match(r"^\d+ " + kind + r"\b", z)]


bids = rows("BID")
toPoint = rows("NACHGEBOT")
gone = rows("WEG")
limit7 = rows("LIMIT7")


def from_test(i):
    """
    Nov 23 (run 27): is the FORBIDDEN line att[i] about a tap of the TEST itself? The fake game writes the tap right
    before it ("TAP x y ..." with the same time); the test taps with adb at x 2500, the bot never taps there.
    """
    for z in reversed(att[max(0, i - 3):i]):
        m = re.match(r"^(\d+) TAP (\d+) (\d+)", z)
        if m:
            return m.group(1) == att[i].split()[0] and abs(int(m.group(2)) - 2500) <= 15
    return False


# Run 27: the test's own touch passed the shield and landed on the fake game's loading screen – the fake game counts
# that as "forbidden", but it what no tap of the bot. Only the bot's forbidden taps are on error.
forbidden, forbidden_test = [], []
for i, z in enumerate(att):
    if re.match(r"^\d+ FORBIDDEN\b", z):
        (forbidden_test if from_test(i) else forbidden).append(z)
print(f"Fake game: {len(att)} lines, bids {len(bids)}, rebids {len(toPoint)}, removed {len(gone)}, -7 {len(limit7)}, forbidden {len(forbidden)}")

if not any("READY" in z for z in att):
    errors.append("The fake game did not get ready (loading the atlas?)")
if len(bids) < 3:
    errors.append(f"too few bids: {len(bids)}")
if forbidden:
    errors.append("forbidden taps:\n  " + "\n  ".join(forbidden[:20]))
if forbidden_test:
    hints.append("a tap of the TEST (not of the bot) reached a place the fake game forbids:\n  " + "\n  ".join(forbidden_test[:5]))
if not any(re.match(r"^\d+ PASSWORD ok", z) for z in att):
    errors.append("The secondary password what not accepted (text input / Verify?)")
if not gone:
    errors.append("no red X what tapped in My Biddings (tidying up?)")


def tapPoint(x, y, from, deadline, tolerance=15):
    """Taps at the fake game near (x, y) between the times from..deadline (ms on the emulator)."""
    hits = []
    for z in att:
        m = re.match(r"^(\d+) TAP (\d+) (\d+)", z)
        if m and abs(int(m.group(2)) - x) <= tolerance and abs(int(m.group(3)) - y) <= tolerance:
            t = int(m.group(1))
            if (from is None or t >= from) and (deadline is None or t <= deadline):
                hits.append(z)
    return hits


def handledActions(from, deadline):
    """What the bot did in the fake game (taps, swipes, bids) between from..deadline."""
    if from is None:
        return []
    return [z for z in att if re.match(r"^(\d+) (TAP|SWIPE|BID|NACHGEBOT)", z)
            and int(z.split()[0]) > from and (deadline is None or int(z.split()[0]) < deadline)]


k1, start, pocket, foreign_t = time_from("CHECK-1"), time_from("BOT START"), time_from("POCKET ON"), time_from("FOREIGN-POCKET")
emergencyStop, k2, start2 = time_from("EMERGENCY-STOP"), time_from("CHECK-2"), time_from("START-2")
# Nov 23: emergency stop through the debug test control (only if the volume keys did not arrive, see emulator-test.sh).
emergencyStop_test = time_from("TEST-CONTROL EMERGENCY STOP")
touch, k3, end = time_from("TOUCH"), time_from("CHECK-3"), time_from("TEST END")
anr = [z for z in flow if "ANR window" in z]
if anr:
    hints.append(f"{len(anr)} times \"System UI isn't responding\" removed in the emulator (not on error of the bot)")
back = [z for z in att if " BACK" in z]
if back:
    hints.append(f"\"Back\" reached the fake game {len(back)} times (from the test or from the bot?)")
large = [z for z in att if " SIZE " in z]
if large:
    print("Fake game:", large[-1].split(" ", 1)[1])

if k1 and not tapPoint(2500, 650, k1, start):
    errors.append("The check tap before the start did not arrive (tap positions shifted in the emulator?)")

# Nov 23 (runs 21 and 24): the bot stopped by itself in the middle of the test (emulator-test.sh then wakes the screen
# and starts it again, so that the later parts quietFor test something). Always on error – with the bot's stop reason.
own_stops = [z.split("  ", 1)[-1] for z in prot.splitlines() if re.search(r"\bStop: ", z)]
for z in flow:
    if "BOT STOPPED BY ITSELF" in z:
        errors.append("The bot stopped by itself " + z.split("BOT STOPPED BY ITSELF", 1)[1].strip()
                      + ("\n  " + "\n  ".join(own_stops[:5]) if own_stops else ""))
if "the list moved before the red X" in prot:
    hints.append(f"My Biddings: {prot.count('the list moved before the red X')} times the red X opened the Bid window "
                    "of another row (the list moved) – closed without a bid (new since Nov 23, before: stop)")

# 2. Pocket mode: 5 foreign taps. If one falls exactly into the strip the shield is opening for a tap of the bot right
# now, it gets through (chance). Without a shield all 5 would get through.
if foreign_t:
    foreign = tapPoint(2500, 700, foreign_t, foreign_t + 12000)
    if len(foreign) >= 3:
        errors.append("Pocket mode: foreign taps got through:\n  " + "\n  ".join(foreign))
    elif foreign:
        hints.append(f"Pocket mode: {len(foreign)} of 5 foreign taps got through (shield open for the bot just then?)")
    after = handledActions(foreign_t + 8000, emergencyStop)
    print(f"Actions of the bot in pocket mode: {len(after)}")
    if len(after) < 5:
        errors.append(f"Pocket mode: hardly any taps of the bot got through ({len(after)})")

# 3. Emergency stop
if emergencyStop:
    if re.search(r"Emergency stop: (both volume keys|volume down 3 times)", prot):
        hints.append("Emergency stop: the volume keys reached the accessibility service in the emulator")
    elif emergencyStop_test and "Emergency stop: test control" in prot:
        # Nov 23: runs 9–24 never got the keys through to the accessibility service in the emulator (console and
        # sendevent tried). The emergency stop itself what triggered through the test control and is checked below.
        bounds.append("Emergency stop with both volume keys: the emulator did not pass the keys to the accessibility "
                       "service (also not in runs 9–24) – NEEDS A PHONE TEST. The same emergency stop via the test "
                       "control what checked instead (bot stops, shield gone, the next tap arrives).")
    else:
        errors.append("The emergency stop did not arrive (log)"
                      + (" – not even through the test control" if emergencyStop_test else " (both volume keys)"))
    # From when the bot must be quietFor: the emergency stop that really happened (keys, or the test control after them).
    effective = emergencyStop_test or emergencyStop
    checkup = tapPoint(2500, 650, k2, start2)
    quietFor = [z for z in handledActions(effective + 3000, start2) if z not in checkup]
    if quietFor:
        errors.append("After the emergency stop the bot kept tapping:\n  " + "\n  ".join(quietFor[:10]))
    if k2 and not tapPoint(2500, 650, k2, start2):
        errors.append("After the emergency stop a tap did not arrive (shield quietFor there?)")

# 4. A touch stops the bot
if touch:
    if tapPoint(2500, 720, touch, touch + 4000):
        errors.append("The touch during the run reached the fake game (shield missing?)")
    if "Screen touched" not in prot:
        errors.append("The touch did not stop the bot (log)")
    if k3 and not tapPoint(2500, 650, k3, end):
        errors.append("After the touch the next tap did not arrive (shield quietFor there?)")
    if handledActions(touch + 3000, k3):
        errors.append("After the touch the bot kept tapping")
# Only the one touch from step 4 may have stopped the bot – otherwise the bot stopped itself with one of its own taps
# (its tap landed on the shield instead of in the game).
if prot.count("Screen touched – stopping the bot") > 1:
    errors.append("\"Screen touched\" more than once – did the bot stop itself with one of its own taps?")
for reason in ("Shield guard", "Shield could not be turned on", "could not be placed above the shield", "Idle Heroes what no longer in front"):
    if reason in prot:
        hints.append(f"Log: \"{reason}\"")

if "🎒 Pocket mode on" not in prot:
    errors.append("Log: pocket mode did not turn on")
# Field test 1.30 (Android 16): taps of the bot got stuck on the shield – that is a bug of the app.
hang = prot.count("got stuck on the shield")
if hang:
    # Nov 23: known in the emulator since run 18 (it updates the shield's windows slowly); also seen once on Android 16.
    errors.append(f"Shield: {hang} times a tap of the bot got stuck on the shield (known since emulator run 18)")
if "Bot started" not in prot:
    errors.append("Log: bot not started")
if "Recognition error" in prot:
    errors.append("Log: recognition error")
# The bot app and the fake game: emulator-test.sh passes their application ids (another build can have its own).
packages = sys.argv[2:] or ["io.github.hustlebot.ihauctionbot", "io.github.hustlebot.ihauctionbot.fakegame"]
for pkg in packages:
    # Only the whole name counts: the bot's id is the beginning of the fake game's id.
    if re.search(r"FATAL EXCEPTION[\s\S]{0,400}" + re.escape(pkg) + r"(?![\w.])", logcat):
        errors.append(f"Crash in {pkg} (logcat)")

for h in hints:
    print("NOTE:", h)
for g in bounds:
    print("EMULATOR LIMITATION – needs a phone test:", g)
for f in errors:
    print("ERROR:", f)
grenz_text = f" ({len(bounds)} emulator limitation(s) – needs a phone test, see above)" if bounds else ""
print("RESULT:", ("OK" if not errors else f"{len(errors)} errors") + grenz_text)
sys.exit(1 if errors else 0)
