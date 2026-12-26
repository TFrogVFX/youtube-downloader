"""Puts the emulator's test results and small previews of the pictures into the build's check results."""
import base64
import glob
import re
import subprocess
import xml.etree.ElementTree as ET


def notice(title, text):
    text = text.replace("%", "%25").replace("\r", "").replace("\n", "%0A")
    print(f"::notice title={title}::{text}")


lines = []
for f in glob.glob("app/build/outputs/androidTest-results/**/*.xml", recursive=True):
    for c in ET.parse(f).getroot().iter("testcase"):
        bad = c.find("failure") if c.find("failure") is not None else c.find("error")
        lines.append(f"{'FAILED' if bad is not None else 'ok'}  {c.get('name')}  {c.get('time')} s" + (f"\n{(bad.text or '')[:1500]}" if bad is not None else ""))
log = "".join(open(f, encoding="utf-8", errors="replace").read() for f in glob.glob("app/build/outputs/androidTest-results/**/logcat-*.txt", recursive=True))
lines += sorted(set(re.findall(r"EngineTest\s*: (.*)", log)))
notice("Tests", "\n".join(lines) or "no results")
try:
    notice("Log", open("screens/log.txt", encoding="utf-8", errors="replace").read()[-6000:] or "empty")
except OSError:
    pass
for p in sorted(glob.glob("screens/*.png")):
    subprocess.run(["cwebp", "-quiet", "-resize", "440", "0", "-q", "60", p, "-o", "/tmp/s.webp"], check=False)
    try:
        notice(p.split("/")[-1], base64.b64encode(open("/tmp/s.webp", "rb").read()).decode())
    except OSError:
        pass
