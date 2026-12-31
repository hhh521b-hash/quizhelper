import zipfile, sys
apk = sys.argv[1]
z = zipfile.ZipFile(apk)
d = z.read("classes.dex")
t = d.decode("utf-8", "ignore")
for s in ["pauseAutoMonitor", "continuousMode", "CONTINUOUS_INTERVAL_MS", "scanFrame",
          "btnContinuous", "doScanFrame", "IDENTIFY_COOLDOWN_MS", "btnAuto",
          "自动答题（开）", "自动答题（关）", "未识别到题目文字", "扫描框"]:
    print("dex 含", repr(s), ":", s in t)
