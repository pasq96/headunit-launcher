"""Drives the launcher on a 1024x600 emulator and saves one PNG per screen. Usage: screens.py app.apk outdir"""
import os, re, subprocess, sys, time, xml.etree.ElementTree as ET

APK, OUT = sys.argv[1], sys.argv[2]
PKG = "com.pasq96.headunit"
os.makedirs(OUT, exist_ok=True)


def adb(*args, check=False, binary=False):
    r = subprocess.run(["adb", *args], capture_output=True, timeout=180)
    if check and r.returncode:
        raise SystemExit(f"adb {args}: {r.stderr.decode(errors='replace')}")
    return r.stdout if binary else r.stdout.decode(errors="replace")


def sh(cmd):
    return adb("shell", cmd)


def shot(name, wait=2.0):
    time.sleep(wait)
    with open(f"{OUT}/{name}.png", "wb") as f:
        f.write(adb("exec-out", "screencap", "-p", binary=True))
    print("shot", name, flush=True)


def nodes():
    for _ in range(4):   # the dump fails while something animates
        sh("rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml")
        xml = sh("cat /sdcard/ui.xml")
        if "<hierarchy" in xml:
            return list(ET.fromstring(xml[xml.index("<?xml"):]).iter("node"))
        time.sleep(1.5)
    return []


# dock buttons of the default bottom dock at 1024x600: taken by position, they are icon only
DOCK = {("Impostazioni", "Settings"): (797, 508), ("Applicazioni", "Applications", "Apps"): (861, 508)}
misses = []


def tap(*labels, last=False, wait=1.5, long=False):
    """Taps the node whose text or description is one of [labels] (Italian or English)."""
    if labels in DOCK:
        sh("input tap %d %d" % DOCK[labels])
        time.sleep(wait)
        return True
    hits = [n for n in nodes() if n.get("text") in labels or n.get("content-desc") in labels]
    if not hits:
        print("NOT FOUND", labels, flush=True)
        misses.append(labels)
        with open(f"{OUT}/miss-{len(misses):02d}.txt", "w") as f:
            f.write(repr(labels) + "\n" + repr([(n.get("text"), n.get("content-desc"), n.get("package")) for n in nodes() if n.get("text") or n.get("content-desc")]))
        return False
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", hits[-1 if last else 0].get("bounds")))
    x, y = (x1 + x2) // 2, (y1 + y2) // 2
    sh(f"input swipe {x} {y} {x} {y} 900" if long else f"input tap {x} {y}")
    time.sleep(wait)
    return True


def home():
    sh("input keyevent KEYCODE_HOME")
    time.sleep(2)


def back():
    sh("input keyevent KEYCODE_BACK")
    time.sleep(1.5)


def boot():
    adb("wait-for-device")
    for _ in range(120):
        if sh("getprop sys.boot_completed").strip() == "1":
            break
        time.sleep(3)
    time.sleep(15)
    sh("input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard")


def settings_page(*label):
    return tap(*label)


adb("root")
time.sleep(5)
boot()
sh("wm density 160")   # the display itself is 1024x600 (emulator -skin)
sh("settings put global window_animation_scale 0; settings put global transition_animation_scale 0")
sh("settings put system accelerometer_rotation 0; settings put system user_rotation 0")
adb("install", "-r", "-g", APK, check=True)
sh(f"cmd notification allow_listener {PKG}/{PKG}.media.MediaListener")
sh(f"appops set {PKG} WRITE_SETTINGS allow; appops set {PKG} GET_USAGE_STATS allow")
sh(f"cmd package set-home-activity {PKG}/.MainActivity")
sh("logcat -c")

# ---- phase 1: no overlay permission, so every window belongs to the activity and can be driven by label ----
home()
shot("01-home-dark", 6)
if tap("Tocca per scegliere un'app", "Tap to choose an app", "Navigatore", "Navigation", "Navigator"):
    shot("02-app-picker")
    back()
if tap("Applicazioni", "Applications", "Apps"):
    shot("03-drawer", 3)
    for i, labels in enumerate((("Musica", "Music"), ("File", "Files"), ("Equalizzatore", "Equalizer"), ("Telefono", "Phone"), ("Musica Bluetooth", "Bluetooth music"), ("Car Tools", "Strumenti auto", "Car tools"))):
        if tap(*labels):
            shot(f"04-screen-{i}-{labels[-1].replace(' ', '-').lower()}", 3)
            back()
            if not tap("Applicazioni", "Applications", "Apps"):
                home(); tap("Applicazioni", "Applications", "Apps")
    back()
home()


def settings_tour(prefix):
    if not tap("Impostazioni", "Settings"):
        return
    for i, labels in enumerate((("Aspetto", "Look", "Appearance"), ("Layout",), ("Drawer app", "App drawer"), ("Media",), ("Sistema", "System"), ("Permessi", "Permissions"))):
        if tap(*labels):
            shot(f"{prefix}-{i}-{labels[0].split()[0].lower()}")
    tap("Chiudi", "Close")


settings_tour("05-settings-dark")
# radio tile in the media panel, then full radio
if tap("Impostazioni", "Settings"):
    tap("Media")
    tap("Radio FM")
    tap("Chiudi", "Close")
home()
shot("06-home-radio", 4)
if tap("FM"):
    shot("07-radio-full", 3)
    back()
sh("input tap 968 508")   # the dock clock opens the full-screen clock
shot("07b-clock", 3)
back()
# light theme
if tap("Impostazioni", "Settings"):
    tap("Aspetto", "Look", "Appearance")
    tap("Chiaro", "Light")
    shot("08-settings-light")
    tap("Chiudi", "Close")
home()
shot("09-home-light", 4)
if tap("Applicazioni", "Applications", "Apps"):
    shot("10-drawer-light", 3)
    back()

# ---- phase 2: the real set-up: overlay dock + freeform, navigator live in its panel ----
if tap("Impostazioni", "Settings"):
    tap("Aspetto", "Look", "Appearance")
    tap("Scuro", "Dark")
    tap("Chiudi", "Close")
home()
if tap("Tocca per scegliere un'app", "Tap to choose an app", "Navigatore", "Navigation", "Navigator"):
    if not tap("Maps"):
        tap("Settings", "Impostazioni", last=True)
home()
sh(f"appops set {PKG} SYSTEM_ALERT_WINDOW allow; pm grant {PKG} android.permission.WRITE_SECURE_SETTINGS")
sh("settings put global enable_freeform_support 1; settings put global force_resizable_activities 1")
adb("reboot")
time.sleep(10)
boot()
adb("root")
time.sleep(5)
sh("wm density 160")
home()
shot("11-navigator-in-panel", 20)
sh("input swipe 300 300 180 260 300")   # drag the map: must move the hosted app, not open it full screen
shot("12-navigator-after-drag", 5)
sh("input swipe 320 420 320 150 400")   # the hosted app must scroll inside its panel
shot("12b-navigator-after-scroll", 4)
sh("input tap 850 300")                 # touch our own panel: the hosted window has to stay on top of the launcher
shot("13-after-touching-launcher", 5)
home()
shot("14-home-again", 8)

with open(f"{OUT}/windows.txt", "w") as f:
    f.write(sh("wm size; wm density") + sh("dumpsys activity activities | grep -E 'mWindowingMode|windowingMode|ResumedActivity|bounds=' | head -60"))
crash = sh("logcat -d -b crash")
log = sh("logcat -d | grep -E 'HU[A-Za-z]+|AndroidRuntime' | tail -300")
open(f"{OUT}/crash.txt", "w").write(crash)
open(f"{OUT}/app-log.txt", "w").write(log)
if PKG in crash:
    print(crash[-6000:])
    raise SystemExit("the launcher crashed")
