"""Puts the emulator's test results and small previews of the pictures into the build's check results."""
import base64
import glob
import re
import subprocess
import sys
import xml.etree.ElementTree as ET


def notice(title, text):
    text = text.replace("%", "%25").replace("\r", "").replace("\n", "%0A")
    print(f"::notice title={title}::{text}")


if len(sys.argv) > 1:     # a small picture, in pieces (one result holds 4096 characters)
    files = sorted(glob.glob("app/build/outputs/connected_android_test_additional_output/**/*.png", recursive=True)) + sorted(glob.glob("screens/*.png"))
    for p in files:
        if p.split("/")[-1].startswith(sys.argv[1]):
            subprocess.run(["cwebp", "-quiet", "-resize", "430", "0", "-size", "14000", "-pass", "6", p, "-o", "/tmp/s.webp"], check=True)
            data = base64.b64encode(open("/tmp/s.webp", "rb").read()).decode()
            for i in range(0, len(data), 4000):
                notice(f"{p.split('/')[-1]} {i // 4000}", data[i:i + 4000])
    sys.exit()

lines = []
for f in glob.glob("app/build/outputs/androidTest-results/**/*.xml", recursive=True):
    for c in ET.parse(f).getroot().iter("testcase"):
        bad = c.find("failure") if c.find("failure") is not None else c.find("error")
        lines.append(f"{'FAILED' if bad is not None else 'ok'}  {c.get('name')}  {c.get('time')} s" + (f"\n{(bad.text or '')[:1500]}" if bad is not None else ""))
log = "".join(open(f, encoding="utf-8", errors="replace").read() for f in glob.glob("app/build/outputs/androidTest-results/**/logcat-*.txt", recursive=True))
lines += sorted(set(re.findall(r"EngineTest\s*: (.*)", log)))
notice("Tests", "\n".join(lines) or "no results")
