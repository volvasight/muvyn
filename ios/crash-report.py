# prints the crashing thread of the newest simulator crash report; used by ios.yml when the app closes by itself
import glob, json, os
f = sorted(glob.glob(os.path.expanduser("~/Library/Logs/DiagnosticReports/MUVYN*.ips")))[-1]
d = json.loads(open(f).read().split("\n", 1)[1])
for fr in d["threads"][d["faultingThread"]]["frames"][:30]:
    print(fr.get("symbol"), fr.get("sourceFile"), fr.get("sourceLine"))
print([fr.get("symbol") for fr in d.get("lastExceptionBacktrace", [])[:30]])
