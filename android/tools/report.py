"""Puts the emulator's test results into the build's check results."""
import glob
import re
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
